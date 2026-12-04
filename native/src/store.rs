use sha2::{Digest, Sha256};
use std::fs::{self, File};
use std::io::{Read, Write};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicU64, Ordering};
use std::thread;
use std::time::Duration;

const ATTEMPTS: u32 = 3;

pub struct Request {
    pub url: String,
    pub sha256: Option<String>,
}

pub struct Stats {
    pub hits: u64,
    pub misses: u64,
    pub bytes: u64,
}

enum Failure {
    Permanent(String),
    Transient(String),
}

pub struct Store {
    root: PathBuf,
    concurrency: usize,
    agent: ureq::Agent,
    hits: AtomicU64,
    misses: AtomicU64,
    bytes: AtomicU64,
    tmp_seq: AtomicU64,
}

fn hex(bytes: &[u8]) -> String {
    let mut out = String::with_capacity(bytes.len() * 2);
    for b in bytes {
        out.push_str(&format!("{:02x}", b));
    }
    out
}

fn normalize_sha(value: &str) -> Result<String, String> {
    let v = value.trim().to_ascii_lowercase();
    if v.len() == 64 && v.bytes().all(|b| b.is_ascii_hexdigit()) {
        Ok(v)
    } else {
        Err(format!("invalid sha256: {value}"))
    }
}

impl Store {
    pub fn open(root: &Path, concurrency: usize) -> std::io::Result<Store> {
        for dir in ["objects", "index", "tmp"] {
            fs::create_dir_all(root.join(dir))?;
        }
        let agent = ureq::AgentBuilder::new()
            .timeout_connect(Duration::from_secs(15))
            .timeout_read(Duration::from_secs(60))
            .build();
        Ok(Store {
            root: root.to_path_buf(),
            concurrency: concurrency.max(1),
            agent,
            hits: AtomicU64::new(0),
            misses: AtomicU64::new(0),
            bytes: AtomicU64::new(0),
            tmp_seq: AtomicU64::new(0),
        })
    }

    pub fn stats(&self) -> Stats {
        Stats {
            hits: self.hits.load(Ordering::Relaxed),
            misses: self.misses.load(Ordering::Relaxed),
            bytes: self.bytes.load(Ordering::Relaxed),
        }
    }

    fn object_path(&self, hash: &str) -> PathBuf {
        self.root.join("objects").join(&hash[..2]).join(&hash[2..])
    }

    fn index_path(&self, url: &str) -> PathBuf {
        self.root.join("index").join(hex(&Sha256::digest(url.as_bytes())))
    }

    fn tmp_path(&self) -> PathBuf {
        let seq = self.tmp_seq.fetch_add(1, Ordering::Relaxed);
        self.root.join("tmp").join(format!("{}-{}", std::process::id(), seq))
    }
}
