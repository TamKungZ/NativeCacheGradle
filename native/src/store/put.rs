use super::entry::{now_secs, Entry};
use super::hash::hex;
use super::outcome::Meta;
use super::Store;
use sha2::{Digest, Sha256};
use std::fs::{self, File};
use std::path::{Path, PathBuf};

impl Store {
    pub fn put(&self, key: &str, source: &Path) -> Result<PathBuf, String> {
        let _slot = self.acquire(key);
        let fail = |e: std::io::Error| format!("cannot store {}: {e}", source.display());
        let mut hasher = Sha256::new();
        std::io::copy(&mut File::open(source).map_err(fail)?, &mut hasher).map_err(fail)?;
        let hash = hex(&hasher.finalize());
        let object = self.object_path(&hash);
        if let Some(parent) = object.parent() {
            fs::create_dir_all(parent).map_err(fail)?;
        }
        fs::OpenOptions::new().write(true).open(source).and_then(|file| file.sync_all()).map_err(fail)?;
        Self::place(source, &object, &hash).map_err(fail)?;
        let entry = Entry { hash: Some(hash), meta: Meta::default(), fetched_at: now_secs() };
        self.write_entry(key, &entry)?;
        Ok(object)
    }

    pub fn lookup(&self, key: &str) -> Option<PathBuf> {
        let object = self.object_path(&self.read_entry(key)?.hash?);
        object.is_file().then(|| {
            self.touch(key);
            object
        })
    }
}
