use super::entry::{now_secs, one_line, Entry};
use super::options::Options;
use super::outcome::{FetchError, Fetched, Meta, Source};
use super::retry::Failure;
use super::Store;
use std::fs;
use std::sync::atomic::Ordering;

enum Downloaded {
    Fresh(Fetched),
    NotModified(Meta),
}

pub(super) fn meta_of(response: &ureq::Response) -> Meta {
    Meta {
        etag: one_line(response.header("etag").unwrap_or("")),
        last_modified: one_line(response.header("last-modified").unwrap_or("")),
        content_type: one_line(response.header("content-type").unwrap_or("")),
    }
}

impl Store {
    pub(super) fn get(&self, url: &str, expected: Option<&str>, entry: Option<&Entry>, opts: &Options, now: u64) -> Result<Fetched, FetchError> {
        let conditional = entry.filter(|e| e.hash.as_ref().map_or(false, |h| Self::intact(&self.object_path(h), h)));
        let outcome = self.retry(url, || self.download(url, expected, conditional, opts));
        match outcome {
            Ok(Downloaded::Fresh(fetched)) => {
                self.misses.fetch_add(1, Ordering::Relaxed);
                Ok(fetched)
            }
            Ok(Downloaded::NotModified(fresh_meta)) => {
                let current = conditional.expect("304 without a conditional request");
                let hash = current.hash.clone().expect("conditional entry has a hash");
                let meta = Meta {
                    etag: if fresh_meta.etag.is_empty() { current.meta.etag.clone() } else { fresh_meta.etag },
                    last_modified: if fresh_meta.last_modified.is_empty() { current.meta.last_modified.clone() } else { fresh_meta.last_modified },
                    content_type: current.meta.content_type.clone(),
                };
                let renewed = Entry { hash: Some(hash.clone()), meta: meta.clone(), fetched_at: now };
                self.write_entry(url, &renewed).map_err(FetchError::failure)?;
                Ok(self.served(url, &hash, meta, Source::Revalidated))
            }
            Err(error) => {
                if error.missing {
                    self.mark_missing(url)?;
                }
                Err(error)
            }
        }
    }

    fn download(&self, url: &str, expected: Option<&str>, conditional: Option<&Entry>, opts: &Options) -> Result<Downloaded, Failure> {
        let mut headers: Vec<(&str, &str)> = Vec::new();
        if let Some(e) = conditional {
            if !e.meta.etag.is_empty() {
                headers.push(("If-None-Match", e.meta.etag.as_str()));
            } else if !e.meta.last_modified.is_empty() {
                headers.push(("If-Modified-Since", e.meta.last_modified.as_str()));
            }
        }
        let response = self.connect("GET", url, &headers, opts.auth.as_ref())?;
        let meta = meta_of(&response);
        if response.status() == 304 {
            if headers.is_empty() {
                return Err(Failure::Permanent(format!("{url}: HTTP 304 to a request that had no condition")));
            }
            return Ok(Downloaded::NotModified(meta));
        }

        let tmp = self.tmp_path();
        let (hash, size) = match Self::stream_to(&tmp, response.into_reader()) {
            Ok(v) => v,
            Err(e) => {
                let _ = fs::remove_file(&tmp);
                return Err(Failure::Transient(e.to_string()));
            }
        };

        if let Some(exp) = expected {
            if exp != hash {
                let _ = fs::remove_file(&tmp);
                return Err(Failure::Permanent(format!("{url}: sha256 mismatch, expected {exp}, got {hash}")));
            }
        }

        let object = self.object_path(&hash);
        if let Some(parent) = object.parent() {
            fs::create_dir_all(parent).map_err(|e| Failure::Transient(e.to_string()))?;
        }
        Self::place(&tmp, &object, &hash).map_err(|e| Failure::Transient(e.to_string()))?;

        self.bytes.fetch_add(size, Ordering::Relaxed);
        let entry = Entry { hash: Some(hash), meta: meta.clone(), fetched_at: now_secs() };
        self.write_entry(url, &entry).map_err(Failure::Transient)?;
        Ok(Downloaded::Fresh(Fetched { path: object, size, source: Source::Downloaded, meta }))
    }
}
