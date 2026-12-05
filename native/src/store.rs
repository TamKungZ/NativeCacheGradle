use sha2::{Digest, Sha256};
use std::fs::{self, File};
use std::io::{Read, Write};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicU64, AtomicUsize, Ordering};
use std::sync::Mutex;
use std::thread;
use std::time::Duration;

const ATTEMPTS: u32 = 3;

pub struct Request {
    pub url: String,
    pub sha256: Option<String>,
}

#[derive(Clone, Default, Debug, PartialEq)]
pub struct Meta {
    pub etag: String,
    pub last_modified: String,
    pub content_type: String,
}

#[derive(Debug)]
pub struct Fetched {
    pub path: PathBuf,
    pub size: u64,
    pub from_cache: bool,
    pub meta: Meta,
}

#[derive(Debug)]
pub struct FetchError {
    pub missing: bool,
    pub message: String,
}

impl FetchError {
    fn failure(message: impl Into<String>) -> FetchError {
        FetchError { missing: false, message: message.into() }
    }
}

pub struct Stats {
    pub hits: u64,
    pub misses: u64,
    pub bytes: u64,
}

enum Failure {
    Missing(String),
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

fn one_line(value: &str) -> String {
    value.replace(['\n', '\r'], " ").trim().to_string()
}

impl Store {
    pub fn open(root: &Path, concurrency: usize) -> std::io::Result<Store> {
        for dir in ["objects", "index", "tmp"] {
            fs::create_dir_all(root.join(dir))?;
        }
        let agent = ureq::AgentBuilder::new()
            .user_agent(USER_AGENT)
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

    fn indexed_object(&self, url: &str) -> Option<PathBuf> {
        let recorded = fs::read_to_string(self.index_path(url)).ok()?;
        let hash = normalize_sha(&recorded).ok()?;
        let object = self.object_path(&hash);
        object.is_file().then_some(object)
    }

    fn write_index(&self, url: &str, hash: &str) -> Result<(), String> {
        let tmp = self.tmp_path();
        fs::write(&tmp, hash).map_err(|e| e.to_string())?;
        fs::rename(&tmp, self.index_path(url)).map_err(|e| {
            let _ = fs::remove_file(&tmp);
            e.to_string()
        })
    }

    pub fn fetch(&self, url: &str, expected: Option<&str>) -> Result<PathBuf, String> {
        let expected = expected.map(normalize_sha).transpose()?;
        match &expected {
            Some(hash) => {
                let object = self.object_path(hash);
                if object.is_file() {
                    self.write_index(url, hash)?;
                    self.hits.fetch_add(1, Ordering::Relaxed);
                    return Ok(object);
                }
            }
            None => {
                if let Some(object) = self.indexed_object(url) {
                    self.hits.fetch_add(1, Ordering::Relaxed);
                    return Ok(object);
                }
            }
        }

        let mut last = String::new();
        for attempt in 1..=ATTEMPTS {
            match self.download(url, expected.as_deref()) {
                Ok(path) => {
                    self.misses.fetch_add(1, Ordering::Relaxed);
                    return Ok(path);
                }
                Err(Failure::Permanent(message)) => return Err(message),
                Err(Failure::Transient(message)) => {
                    last = message;
                    if attempt < ATTEMPTS {
                        thread::sleep(Duration::from_millis(250 * u64::from(attempt)));
                    }
                }
            }
        }
        Err(format!("{url}: {last}"))
    }

    fn download(&self, url: &str, expected: Option<&str>) -> Result<PathBuf, Failure> {
        let response = self.agent.get(url).call().map_err(|e| match e {
            ureq::Error::Status(code, _) if code < 500 && code != 408 && code != 429 => {
                Failure::Permanent(format!("{url}: HTTP {code}"))
            }
            other => Failure::Transient(other.to_string()),
        })?;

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
                return Err(Failure::Permanent(format!(
                    "{url}: sha256 mismatch, expected {exp}, got {hash}"
                )));
            }
        }

        let object = self.object_path(&hash);
        if let Some(parent) = object.parent() {
            fs::create_dir_all(parent).map_err(|e| Failure::Transient(e.to_string()))?;
        }
        if object.is_file() {
            let _ = fs::remove_file(&tmp);
        } else if let Err(e) = fs::rename(&tmp, &object) {
            let _ = fs::remove_file(&tmp);
            if !object.is_file() {
                return Err(Failure::Transient(e.to_string()));
            }
        }

        self.bytes.fetch_add(size, Ordering::Relaxed);
        self.write_index(url, &hash).map_err(Failure::Transient)?;
        Ok(object)
    }

    fn stream_to(path: &Path, mut reader: impl Read) -> std::io::Result<(String, u64)> {
        let mut file = File::create(path)?;
        let mut hasher = Sha256::new();
        let mut buffer = [0u8; 64 * 1024];
        let mut size = 0u64;
        loop {
            let n = reader.read(&mut buffer)?;
            if n == 0 {
                break;
            }
            hasher.update(&buffer[..n]);
            file.write_all(&buffer[..n])?;
            size += n as u64;
        }
        file.flush()?;
        Ok((hex(&hasher.finalize()), size))
    }

    pub fn fetch_many(&self, requests: &[Request]) -> Vec<Result<PathBuf, String>> {
        let next = AtomicUsize::new(0);
        let results: Mutex<Vec<Option<Result<PathBuf, String>>>> =
            Mutex::new((0..requests.len()).map(|_| None).collect());
        let workers = self.concurrency.min(requests.len());
        thread::scope(|scope| {
            for _ in 0..workers {
                scope.spawn(|| loop {
                    let i = next.fetch_add(1, Ordering::Relaxed);
                    let Some(request) = requests.get(i) else { break };
                    let outcome = self.fetch(&request.url, request.sha256.as_deref());
                    results.lock().unwrap()[i] = Some(outcome);
                });
            }
        });
        results
            .into_inner()
            .unwrap()
            .into_iter()
            .map(|r| r.unwrap_or_else(|| Err("not processed".to_string())))
            .collect()
    }
}
