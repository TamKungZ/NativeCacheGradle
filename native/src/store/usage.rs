use super::hash::normalize_sha;
use super::report::Usage;
use super::Store;
use std::collections::HashMap;
use std::fs;
use std::path::PathBuf;
use std::time::{SystemTime, UNIX_EPOCH};

impl Store {
    pub(super) fn index_entries(&self) -> Vec<(PathBuf, SystemTime, Option<String>)> {
        let mut found = Vec::new();
        let Ok(dir) = fs::read_dir(self.root.join("index")) else { return found };
        for item in dir.flatten() {
            let path = item.path();
            let Ok(meta) = item.metadata() else { continue };
            if !meta.is_file() {
                continue;
            }
            let modified = meta.modified().unwrap_or(UNIX_EPOCH);
            let hash = fs::read_to_string(&path)
                .ok()
                .and_then(|text| text.lines().next().and_then(|l| normalize_sha(l).ok()));
            found.push((path, modified, hash));
        }
        found
    }

    pub(super) fn object_table(&self) -> HashMap<String, (PathBuf, u64, SystemTime)> {
        let mut table = HashMap::new();
        let Ok(prefixes) = fs::read_dir(self.root.join("objects")) else { return table };
        for prefix in prefixes.flatten() {
            let prefix_name = prefix.file_name().to_string_lossy().to_string();
            let Ok(files) = fs::read_dir(prefix.path()) else { continue };
            for file in files.flatten() {
                let Ok(meta) = file.metadata() else { continue };
                if meta.is_file() {
                    let hash = format!("{}{}", prefix_name, file.file_name().to_string_lossy());
                    table.insert(hash, (file.path(), meta.len(), meta.modified().unwrap_or(UNIX_EPOCH)));
                }
            }
        }
        table
    }

    pub fn usage(&self) -> Usage {
        let objects = self.object_table();
        Usage {
            entries: self.index_entries().len() as u64,
            objects: objects.len() as u64,
            bytes: objects.values().map(|(_, size, _)| *size).sum(),
        }
    }
}
