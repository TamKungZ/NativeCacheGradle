use super::report::PruneReport;
use super::Store;
use std::collections::HashMap;
use std::fs;
use std::path::Path;
use std::time::{Duration, SystemTime};

const OBJECT_GRACE: Duration = Duration::from_secs(600);

const TMP_GRACE: Duration = Duration::from_secs(3600);

impl Store {
    pub fn prune(&self, max_age: Option<Duration>, max_bytes: Option<u64>) -> PruneReport {
        fn remove(path: &Path, errors: &mut u64) -> bool {
            match fs::remove_file(path) {
                Ok(()) => true,
                Err(e) if e.kind() == std::io::ErrorKind::NotFound => false,
                Err(_) => {
                    *errors += 1;
                    false
                }
            }
        }

        let mut report = PruneReport::default();
        let mut entries = self.index_entries();

        if let Some(age) = max_age {
            if let Some(cutoff) = SystemTime::now().checked_sub(age) {
                entries.retain(|(path, modified, _)| {
                    if *modified < cutoff {
                        if remove(path, &mut report.errors) {
                            report.entries_removed += 1;
                        }
                        false
                    } else {
                        true
                    }
                });
            }
        }

        let objects = self.object_table();
        let mut refs: HashMap<String, usize> = HashMap::new();
        for (_, _, hash) in &entries {
            if let Some(h) = hash {
                *refs.entry(h.clone()).or_default() += 1;
            }
        }

        if let Some(limit) = max_bytes {
            let mut total: u64 = refs.keys().filter_map(|h| objects.get(h)).map(|(_, size, _)| *size).sum();
            entries.sort_by_key(|(_, modified, _)| *modified);
            for (path, _, hash) in &entries {
                if total <= limit {
                    break;
                }
                if remove(path, &mut report.errors) {
                    report.entries_removed += 1;
                }
                if let Some(h) = hash {
                    if let Some(count) = refs.get_mut(h) {
                        *count -= 1;
                        if *count == 0 {
                            total = total.saturating_sub(objects.get(h).map(|(_, s, _)| *s).unwrap_or(0));
                        }
                    }
                }
            }
        }

        for (hash, (path, size, modified)) in &objects {
            let referenced = refs.get(hash).copied().unwrap_or(0) > 0;
            let settled = modified.elapsed().map_or(false, |age| age > OBJECT_GRACE);
            if !referenced && settled && remove(path, &mut report.errors) {
                report.objects_removed += 1;
                report.bytes_freed += size;
                if let Some(parent) = path.parent() {
                    let _ = fs::remove_dir(parent);
                }
            }
        }

        if let Ok(files) = fs::read_dir(self.root.join("tmp")) {
            for file in files.flatten() {
                let old = file.metadata().and_then(|m| m.modified()).ok().and_then(|t| t.elapsed().ok()).map_or(false, |age| age > TMP_GRACE);
                if old {
                    remove(&file.path(), &mut report.errors);
                }
            }
        }
        report
    }
}
