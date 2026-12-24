use super::download::meta_of;
use super::entry::Entry;
use super::options::Options;
use super::outcome::{FetchError, Fetched, Meta, Source};
use super::Store;
use std::path::PathBuf;

fn same_validators(a: &Meta, b: &Meta) -> bool {
    if !a.etag.is_empty() || !b.etag.is_empty() {
        return a.etag == b.etag;
    }
    !a.last_modified.is_empty() && a.last_modified == b.last_modified
}

impl Store {
    pub(super) fn head(&self, url: &str, entry: Option<&Entry>, opts: &Options, now: u64) -> Result<Fetched, FetchError> {
        let response = self.retry(url, || self.connect("HEAD", url, &[], opts.auth.as_ref()));
        let response = match response {
            Ok(r) => r,
            Err(error) => {
                if error.missing {
                    self.mark_missing(url)?;
                }
                return Err(error);
            }
        };
        let meta = meta_of(&response);
        let size = response.header("content-length").and_then(|v| v.trim().parse().ok()).unwrap_or(0);
        if let Some(e) = entry {
            if let Some(hash) = &e.hash {
                if self.object_path(hash).is_file() && same_validators(&e.meta, &meta) {
                    let renewed = Entry { hash: Some(hash.clone()), meta: e.meta.clone(), fetched_at: now };
                    self.write_entry(url, &renewed).map_err(FetchError::failure)?;
                    return Ok(self.served(url, hash, e.meta.clone(), Source::Revalidated));
                }
                let comparable = (!e.meta.etag.is_empty() && !meta.etag.is_empty())
                    || (!e.meta.last_modified.is_empty() && !meta.last_modified.is_empty());
                if comparable && !same_validators(&e.meta, &meta) {
                    let outdated = Entry { hash: Some(hash.clone()), meta: e.meta.clone(), fetched_at: 0 };
                    self.write_entry(url, &outdated).map_err(FetchError::failure)?;
                }
            }
        }
        Ok(Fetched { path: PathBuf::new(), size, source: Source::Head, meta })
    }
}
