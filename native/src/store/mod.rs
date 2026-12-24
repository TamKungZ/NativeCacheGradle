mod connect;
mod download;
mod entry;
mod fetch;
mod hash;
mod head;
mod inflight;
mod layout;
mod objects;
mod options;
mod outcome;
mod parallel;
mod prune;
mod put;
mod report;
mod retry;
mod usage;

pub use options::{Options, Request};
pub use outcome::{FetchError, Fetched, Meta, Source};
pub use report::{PruneReport, Stats, Usage};

use crate::network::{Agents, Network};
use std::collections::HashSet;
use std::fs;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Condvar, Mutex};

const USER_AGENT: &str = "native-cache/0.1";

pub struct Store {
    root: PathBuf,
    concurrency: usize,
    agents: Agents,
    hits: AtomicU64,
    misses: AtomicU64,
    bytes: AtomicU64,
    revalidated: AtomicU64,
    inflight: Mutex<HashSet<String>>,
    inflight_done: Condvar,
}

impl Store {
    pub fn open(root: &Path, concurrency: usize) -> std::io::Result<Store> {
        Self::open_with(root, concurrency, &Network::default())
    }

    pub fn open_with(root: &Path, concurrency: usize, network: &Network) -> std::io::Result<Store> {
        for dir in ["objects", "index", "tmp"] {
            fs::create_dir_all(root.join(dir))?;
        }
        let agents = Agents::new(network, USER_AGENT).map_err(std::io::Error::other)?;
        Ok(Store {
            root: root.to_path_buf(),
            concurrency: concurrency.max(1),
            agents,
            hits: AtomicU64::new(0),
            misses: AtomicU64::new(0),
            bytes: AtomicU64::new(0),
            revalidated: AtomicU64::new(0),
            inflight: Mutex::new(HashSet::new()),
            inflight_done: Condvar::new(),
        })
    }

    pub fn stats(&self) -> Stats {
        Stats {
            hits: self.hits.load(Ordering::Relaxed),
            misses: self.misses.load(Ordering::Relaxed),
            bytes: self.bytes.load(Ordering::Relaxed),
            revalidated: self.revalidated.load(Ordering::Relaxed),
        }
    }
}
