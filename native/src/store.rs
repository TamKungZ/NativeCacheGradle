use sha2::{Digest, Sha256};
use std::collections::{HashMap, HashSet};
use std::fs::{self, File};
use std::io::{Read, Write};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicU64, AtomicUsize, Ordering};
use std::sync::{Condvar, Mutex};
use std::thread;
use std::time::{Duration, SystemTime, UNIX_EPOCH};
use url::Url;
use crate::network::{Agents, Network};

const ATTEMPTS: u32 = 3;
const USER_AGENT: &str = "native-cache/0.1";
const MAX_REDIRECTS: u32 = 5;
const TOUCH_INTERVAL: Duration = Duration::from_secs(3600);
const OBJECT_GRACE: Duration = Duration::from_secs(600);
const TMP_GRACE: Duration = Duration::from_secs(3600);
static TMP_SEQ: AtomicU64 = AtomicU64::new(0);

#[derive(Clone, Default, Debug)]
pub struct Options {
    pub head: bool,
    pub revalidate: bool,
    pub offline: bool,
    pub max_age: Option<u64>,
    pub missing_ttl: u64,
    pub auth: Option<(String, String)>,
}

pub struct Request {
    pub url: String,
    pub sha256: Option<String>,
    pub options: Options,
}

impl Request {
    pub fn get(url: impl Into<String>) -> Request {
        Request { url: url.into(), sha256: None, options: Options::default() }
    }
}

#[derive(Clone, Default, Debug, PartialEq)]
pub struct Meta {
    pub etag: String,
    pub last_modified: String,
    pub content_type: String,
}

#[derive(Clone, Copy, Debug, PartialEq)]
pub enum Source {
    Hit,
    Revalidated,
    Downloaded,
    Head,
}

impl Source {
    pub fn as_str(self) -> &'static str {
        match self {
            Source::Hit => "hit",
            Source::Revalidated => "revalidated",
            Source::Downloaded => "downloaded",
            Source::Head => "head",
        }
    }
}

#[derive(Debug)]
pub struct Fetched {
    pub path: PathBuf,
    pub size: u64,
    pub source: Source,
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
    pub revalidated: u64,
}

#[derive(Default, Debug, PartialEq)]
pub struct PruneReport {
    pub entries_removed: u64,
    pub objects_removed: u64,
    pub bytes_freed: u64,
    pub errors: u64,
}

#[derive(Default, Debug, PartialEq)]
pub struct Usage {
    pub entries: u64,
    pub objects: u64,
    pub bytes: u64,
}

enum Failure {
    Missing(String),
    Permanent(String),
    Transient(String),
}

enum Downloaded {
    Fresh(Fetched),
    NotModified(Meta),
}

struct Entry {
    hash: Option<String>,
    meta: Meta,
    fetched_at: u64,
}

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

struct Slot<'a> {
    store: &'a Store,
    url: String,
}

impl Drop for Slot<'_> {
    fn drop(&mut self) {
        let mut set = self.store.inflight.lock().unwrap_or_else(|e| e.into_inner());
        set.remove(&self.url);
        self.store.inflight_done.notify_all();
    }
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

fn now_secs() -> u64 {
    SystemTime::now().duration_since(UNIX_EPOCH).map(|d| d.as_secs()).unwrap_or(0)
}

fn same_origin(a: &str, b: &str) -> bool {
    match (Url::parse(a), Url::parse(b)) {
        (Ok(a), Ok(b)) => a.origin() == b.origin(),
        _ => false,
    }
}

fn same_validators(a: &Meta, b: &Meta) -> bool {
    if !a.etag.is_empty() || !b.etag.is_empty() {
        return a.etag == b.etag;
    }
    !a.last_modified.is_empty() && a.last_modified == b.last_modified
}

fn meta_of(response: &ureq::Response) -> Meta {
    Meta {
        etag: one_line(response.header("etag").unwrap_or("")),
        last_modified: one_line(response.header("last-modified").unwrap_or("")),
        content_type: one_line(response.header("content-type").unwrap_or("")),
    }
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

    fn object_path(&self, hash: &str) -> PathBuf {
        self.root.join("objects").join(&hash[..2]).join(&hash[2..])
    }

    fn index_path(&self, url: &str) -> PathBuf {
        self.root.join("index").join(hex(&Sha256::digest(url.as_bytes())))
    }

    fn tmp_path(&self) -> PathBuf {
        let seq = TMP_SEQ.fetch_add(1, Ordering::Relaxed);
        let nanos = SystemTime::now().duration_since(UNIX_EPOCH).map(|d| d.as_nanos()).unwrap_or(0);
        self.root.join("tmp").join(format!("{}-{}-{}", std::process::id(), nanos, seq))
    }

    fn acquire(&self, url: &str) -> Slot<'_> {
        let mut set = self.inflight.lock().unwrap_or_else(|e| e.into_inner());
        while set.contains(url) {
            set = self.inflight_done.wait(set).unwrap_or_else(|e| e.into_inner());
        }
        set.insert(url.to_string());
        Slot { store: self, url: url.to_string() }
    }

    fn read_entry(&self, url: &str) -> Option<Entry> {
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

    fn write_entry(&self, url: &str, entry: &Entry) -> Result<(), String> {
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

    fn touch(&self, url: &str) {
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

    fn served(&self, url: &str, hash: &str, meta: Meta, source: Source) -> Fetched {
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

    fn mark_missing(&self, url: &str) -> Result<(), FetchError> {
        let entry = Entry { hash: None, meta: Meta::default(), fetched_at: now_secs() };
        self.write_entry(url, &entry)
            .map_err(|e| FetchError::failure(format!("{url}: HTTP 404, and recording that in the cache failed: {e}")))
    }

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

    fn retry<T>(&self, url: &str, mut operation: impl FnMut() -> Result<T, Failure>) -> Result<T, FetchError> {
        let mut last = String::new();
        for attempt in 1..=ATTEMPTS {
            match operation() {
                Ok(value) => return Ok(value),
                Err(Failure::Missing(message)) => return Err(FetchError { missing: true, message }),
                Err(Failure::Permanent(message)) => return Err(FetchError::failure(message)),
                Err(Failure::Transient(message)) => {
                    last = message;
                    if attempt < ATTEMPTS {
                        thread::sleep(Duration::from_millis(250 * u64::from(attempt)));
                    }
                }
            }
        }
        Err(FetchError::failure(format!("{url}: {last}")))
    }

    fn get(&self, url: &str, expected: Option<&str>, entry: Option<&Entry>, opts: &Options, now: u64) -> Result<Fetched, FetchError> {
        let conditional = entry.filter(|e| e.hash.as_ref().map_or(false, |h| Self::intact(&self.object_path(h), h)));
        let outcome = self.retry(url, || self.download(url, expected, conditional, opts));
        match outcome {
            Ok(Downloaded::Fresh(fetched)) => {
                self.misses.fetch_add(1, Ordering::Relaxed);
                Ok(fetched)
            }
            Ok(Downloaded::NotModified(fresh_meta)) => {
                let current = conditional.expect("304 without a conditional request");
                let hash = current.hash.clone().expect("conditional entry has a hash");
                let meta = Meta {
                    etag: if fresh_meta.etag.is_empty() { current.meta.etag.clone() } else { fresh_meta.etag },
                    last_modified: if fresh_meta.last_modified.is_empty() { current.meta.last_modified.clone() } else { fresh_meta.last_modified },
                    content_type: current.meta.content_type.clone(),
                };
                let renewed = Entry { hash: Some(hash.clone()), meta: meta.clone(), fetched_at: now };
                self.write_entry(url, &renewed).map_err(FetchError::failure)?;
                Ok(self.served(url, &hash, meta, Source::Revalidated))
            }
            Err(error) => {
                if error.missing {
                    self.mark_missing(url)?;
                }
                Err(error)
            }
        }
    }

    fn head(&self, url: &str, entry: Option<&Entry>, opts: &Options, now: u64) -> Result<Fetched, FetchError> {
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

    fn connect(&self, method: &str, url: &str, headers: &[(&str, &str)], auth: Option<&(String, String)>) -> Result<ureq::Response, Failure> {
        let mut current = url.to_string();
        for _ in 0..=MAX_REDIRECTS {
            let mut request = self.agents.request(method, &current);
            for (name, value) in headers {
                request = request.set(name, value);
            }
            if let Some((name, value)) = auth {
                if same_origin(url, &current) {
                    request = request.set(name, value);
                }
            }
            let response = request.call().map_err(|e| match e {
                ureq::Error::Status(404, _) => Failure::Missing(format!("{url}: HTTP 404")),
                ureq::Error::Status(code, _) if code < 500 && code != 408 && code != 429 => {
                    Failure::Permanent(format!("{url}: HTTP {code}"))
                }
                other => Failure::Transient(other.to_string()),
            })?;
            let status = response.status();
            if !(300..400).contains(&status) || status == 304 {
                return Ok(response);
            }
            if !matches!(status, 301 | 302 | 303 | 307 | 308) {
                return Err(Failure::Permanent(format!("{url}: unexpected HTTP {status}")));
            }
            let location = response
                .header("location")
                .ok_or_else(|| Failure::Permanent(format!("{url}: redirect without location")))?;
            current = Self::redirect_target(&current, location).map_err(Failure::Permanent)?;
        }
        Err(Failure::Permanent(format!("{url}: too many redirects")))
    }

    fn redirect_target(current: &str, location: &str) -> Result<String, String> {
        let base = Url::parse(current).map_err(|e| format!("{current}: invalid URL: {e}"))?;
        let target = base.join(location).map_err(|e| format!("{current}: invalid redirect to {location}: {e}"))?;
        match target.scheme() {
            "https" => {}
            "http" if base.scheme() == "http" => {}
            "http" => return Err(format!("{current}: redirect from https to http refused")),
            _ => return Err(format!("{current}: unsupported redirect to {location}")),
        }
        Ok(target.into())
    }

    fn download(&self, url: &str, expected: Option<&str>, conditional: Option<&Entry>, opts: &Options) -> Result<Downloaded, Failure> {
        let mut headers: Vec<(&str, &str)> = Vec::new();
        if let Some(e) = conditional {
            if !e.meta.etag.is_empty() {
                headers.push(("If-None-Match", e.meta.etag.as_str()));
            } else if !e.meta.last_modified.is_empty() {
                headers.push(("If-Modified-Since", e.meta.last_modified.as_str()));
            }
        }
        let response = self.connect("GET", url, &headers, opts.auth.as_ref())?;
        let meta = meta_of(&response);
        if response.status() == 304 {
            if headers.is_empty() {
                return Err(Failure::Permanent(format!("{url}: HTTP 304 to a request that had no condition")));
            }
            return Ok(Downloaded::NotModified(meta));
        }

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
                return Err(Failure::Permanent(format!("{url}: sha256 mismatch, expected {exp}, got {hash}")));
            }
        }

        let object = self.object_path(&hash);
        if let Some(parent) = object.parent() {
            fs::create_dir_all(parent).map_err(|e| Failure::Transient(e.to_string()))?;
        }
        Self::place(&tmp, &object, &hash).map_err(|e| Failure::Transient(e.to_string()))?;

        self.bytes.fetch_add(size, Ordering::Relaxed);
        let entry = Entry { hash: Some(hash), meta: meta.clone(), fetched_at: now_secs() };
        self.write_entry(url, &entry).map_err(Failure::Transient)?;
        Ok(Downloaded::Fresh(Fetched { path: object, size, source: Source::Downloaded, meta }))
    }

    fn place(source: &Path, object: &Path, hash: &str) -> std::io::Result<()> {
        let Err(error) = fs::rename(source, object) else { return Ok(()) };
        let _ = fs::remove_file(source);
        if Self::intact(object, hash) {
            Ok(())
        } else {
            Err(error)
        }
    }

    fn intact(object: &Path, hash: &str) -> bool {
        let mut hasher = Sha256::new();
        File::open(object).and_then(|mut file| std::io::copy(&mut file, &mut hasher)).is_ok() && hex(&hasher.finalize()) == hash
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
        file.sync_all()?;
        Ok((hex(&hasher.finalize()), size))
    }

    pub fn fetch_many(&self, requests: &[Request]) -> Vec<Result<Fetched, FetchError>> {
        let next = AtomicUsize::new(0);
        let results: Mutex<Vec<Option<Result<Fetched, FetchError>>>> =
            Mutex::new((0..requests.len()).map(|_| None).collect());
        let workers = self.concurrency.min(requests.len());
        thread::scope(|scope| {
            for _ in 0..workers {
                scope.spawn(|| loop {
                    let i = next.fetch_add(1, Ordering::Relaxed);
                    let Some(request) = requests.get(i) else { break };
                    let outcome = self.fetch(&request.url, request.sha256.as_deref(), &request.options);
                    results.lock().unwrap()[i] = Some(outcome);
                });
            }
        });
        results
            .into_inner()
            .unwrap()
            .into_iter()
            .map(|r| r.unwrap_or_else(|| Err(FetchError::failure("not processed"))))
            .collect()
    }

    fn index_entries(&self) -> Vec<(PathBuf, SystemTime, Option<String>)> {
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

    fn object_table(&self) -> HashMap<String, (PathBuf, u64, SystemTime)> {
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
