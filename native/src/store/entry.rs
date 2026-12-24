use super::hash::normalize_sha;
use super::outcome::Meta;
use super::Store;
use std::fs;
use std::time::{Duration, SystemTime, UNIX_EPOCH};

const TOUCH_INTERVAL: Duration = Duration::from_secs(3600);

pub(super) struct Entry {
    pub(super) hash: Option<String>,
    pub(super) meta: Meta,
    pub(super) fetched_at: u64,
}

pub(super) fn one_line(value: &str) -> String {
    value.replace(['\n', '\r'], " ").trim().to_string()
}

pub(super) fn now_secs() -> u64 {
    SystemTime::now().duration_since(UNIX_EPOCH).map(|d| d.as_secs()).unwrap_or(0)
}

impl Store {
    pub(super) fn read_entry(&self, url: &str) -> Option<Entry> {
        let path = self.index_path(url);
        let text = fs::read_to_string(&path).ok()?;
        let mut lines = text.lines();
        let first = lines.next()?;
        let hash = if first == "-" { None } else { Some(normalize_sha(first).ok()?) };
        let meta = Meta {
            etag: lines.next().unwrap_or("").to_string(),
            last_modified: lines.next().unwrap_or("").to_string(),
            content_type: lines.next().unwrap_or("").to_string(),
        };
        let fetched_at = lines.next().and_then(|l| l.parse().ok()).unwrap_or_else(|| {
            fs::metadata(&path)
                .and_then(|m| m.modified())
                .ok()
                .and_then(|t| t.duration_since(UNIX_EPOCH).ok())
                .map(|d| d.as_secs())
                .unwrap_or(0)
        });
        Some(Entry { hash, meta, fetched_at })
    }

    pub(super) fn write_entry(&self, url: &str, entry: &Entry) -> Result<(), String> {
        let tmp = self.tmp_path();
        let body = format!(
            "{}\n{}\n{}\n{}\n{}\n",
            entry.hash.as_deref().unwrap_or("-"),
            one_line(&entry.meta.etag),
            one_line(&entry.meta.last_modified),
            one_line(&entry.meta.content_type),
            entry.fetched_at
        );
        fs::write(&tmp, body).map_err(|e| e.to_string())?;
        fs::rename(&tmp, self.index_path(url)).map_err(|e| {
            let _ = fs::remove_file(&tmp);
            e.to_string()
        })
    }

    pub(super) fn touch(&self, url: &str) {
        let path = self.index_path(url);
        let stale = fs::metadata(&path)
            .and_then(|m| m.modified())
            .ok()
            .and_then(|t| t.elapsed().ok())
            .map_or(false, |age| age > TOUCH_INTERVAL);
        if stale {
            if let Ok(file) = fs::OpenOptions::new().write(true).open(&path) {
                let _ = file.set_modified(SystemTime::now());
            }
        }
    }
}
