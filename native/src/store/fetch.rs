use super::entry::{now_secs, Entry};
use super::hash::normalize_sha;
use super::options::Options;
use super::outcome::{FetchError, Fetched, Meta, Source};
use super::Store;
use std::fs;
use std::sync::atomic::Ordering;

impl Store {
    pub fn fetch(&self, url: &str, expected: Option<&str>, opts: &Options) -> Result<Fetched, FetchError> {
        let expected = expected.map(normalize_sha).transpose().map_err(FetchError::failure)?;
        let _slot = self.acquire(url);
        let now = now_secs();
        let entry = self.read_entry(url);

        if let Some(hash) = &expected {
            if Self::intact(&self.object_path(hash), hash) {
                let meta = match &entry {
                    Some(e) if e.hash.as_deref() == Some(hash.as_str()) => e.meta.clone(),
                    _ => {
                        let adopted = Entry { hash: Some(hash.clone()), meta: Meta::default(), fetched_at: now };
                        self.write_entry(url, &adopted).map_err(FetchError::failure)?;
                        Meta::default()
                    }
                };
                return Ok(self.served(url, hash, meta, Source::Hit));
            }
        }

        if opts.offline {
            return match &entry {
                Some(Entry { hash: Some(h), meta, .. }) if self.object_path(h).is_file() => {
                    Ok(self.served(url, h, meta.clone(), Source::Hit))
                }
                Some(Entry { hash: None, .. }) => Err(Self::cached_missing(url)),
                _ => Err(FetchError::failure(format!("{url}: not in the native cache and offline mode is on"))),
            };
        }

        if let Some(e) = &entry {
            let age = now.saturating_sub(e.fetched_at);
            match &e.hash {
                Some(h) if self.object_path(h).is_file() => {
                    let fresh = !opts.revalidate && e.fetched_at > 0 && opts.max_age.map_or(true, |max| age < max);
                    if fresh {
                        return Ok(self.served(url, h, e.meta.clone(), Source::Hit));
                    }
                }
                None if !opts.revalidate && opts.auth.is_none() && age < opts.missing_ttl => return Err(Self::cached_missing(url)),
                _ => {}
            }
        }

        if opts.head {
            self.head(url, entry.as_ref(), opts, now)
        } else {
            self.get(url, expected.as_deref(), entry.as_ref(), opts, now)
        }
    }

    pub(super) fn served(&self, url: &str, hash: &str, meta: Meta, source: Source) -> Fetched {
        self.hits.fetch_add(1, Ordering::Relaxed);
        if source == Source::Revalidated {
            self.revalidated.fetch_add(1, Ordering::Relaxed);
        }
        self.touch(url);
        let object = self.object_path(hash);
        let size = fs::metadata(&object).map(|m| m.len()).unwrap_or(0);
        Fetched { path: object, size, source, meta }
    }

    fn cached_missing(url: &str) -> FetchError {
        FetchError { missing: true, message: format!("{url}: HTTP 404 (cached)") }
    }

    pub(super) fn mark_missing(&self, url: &str) -> Result<(), FetchError> {
        let entry = Entry { hash: None, meta: Meta::default(), fetched_at: now_secs() };
        self.write_entry(url, &entry)
            .map_err(|e| FetchError::failure(format!("{url}: HTTP 404, and recording that in the cache failed: {e}")))
    }
}
