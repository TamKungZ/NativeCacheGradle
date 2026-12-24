use super::hash::hex;
use super::Store;
use sha2::{Digest, Sha256};
use std::path::PathBuf;
use std::sync::atomic::{AtomicU64, Ordering};
use std::time::{SystemTime, UNIX_EPOCH};

static TMP_SEQ: AtomicU64 = AtomicU64::new(0);

impl Store {
    pub(super) fn object_path(&self, hash: &str) -> PathBuf {
        self.root.join("objects").join(&hash[..2]).join(&hash[2..])
    }

    pub(super) fn index_path(&self, url: &str) -> PathBuf {
        self.root.join("index").join(hex(&Sha256::digest(url.as_bytes())))
    }

    pub(super) fn tmp_path(&self) -> PathBuf {
        let seq = TMP_SEQ.fetch_add(1, Ordering::Relaxed);
        let nanos = SystemTime::now().duration_since(UNIX_EPOCH).map(|d| d.as_nanos()).unwrap_or(0);
        self.root.join("tmp").join(format!("{}-{}-{}", std::process::id(), nanos, seq))
    }
}
