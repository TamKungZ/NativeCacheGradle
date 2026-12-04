use native_cache::store::{Request, Store};
use sha2::{Digest, Sha256};
use std::io::{Read, Write};
use std::net::TcpListener;
use std::path::PathBuf;
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::Arc;
use std::thread;
use std::time::{SystemTime, UNIX_EPOCH};

fn serve() -> (String, Arc<AtomicUsize>) {
    let listener = TcpListener::bind("127.0.0.1:0").unwrap();
    let base = format!("http://{}", listener.local_addr().unwrap());
    let count = Arc::new(AtomicUsize::new(0));
    let seen = Arc::clone(&count);
    thread::spawn(move || {
        for stream in listener.incoming() {
            let seen = Arc::clone(&seen);
            thread::spawn(move || {
                let mut stream = stream.unwrap();
                let mut request = Vec::new();
                let mut chunk = [0u8; 1024];
                while !request.windows(4).any(|w| w == b"\r\n\r\n") {
                    let n = stream.read(&mut chunk).unwrap();
                    if n == 0 {
                        return;
                    }
                    request.extend_from_slice(&chunk[..n]);
                }
                seen.fetch_add(1, Ordering::SeqCst);
                let text = String::from_utf8_lossy(&request).to_string();
                let path = text.split_whitespace().nth(1).unwrap_or("/").to_string();
                if path == "/missing" {
                    stream
                        .write_all(b"HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
                        .unwrap();
                    return;
                }
                let body = format!("body of {path}");
                let head = format!(
                    "HTTP/1.1 200 OK\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",
                    body.len()
                );
                stream.write_all(head.as_bytes()).unwrap();
                stream.write_all(body.as_bytes()).unwrap();
            });
        }
    });
    (base, count)
}

fn temp_root(name: &str) -> PathBuf {
    let nanos = SystemTime::now().duration_since(UNIX_EPOCH).unwrap().as_nanos();
    std::env::temp_dir().join(format!("native-cache-{name}-{}-{nanos}", std::process::id()))
}

fn sha_of(text: &str) -> String {
    Sha256::digest(text.as_bytes()).iter().map(|b| format!("{:02x}", b)).collect()
}

#[test]
fn second_fetch_is_served_from_cache() {
    let (base, count) = serve();
    let store = Store::open(&temp_root("hit"), 4).unwrap();
    let url = format!("{base}/a.jar");
    let first = store.fetch(&url, None).unwrap();
    let second = store.fetch(&url, None).unwrap();
    assert_eq!(first, second);
    assert_eq!(std::fs::read_to_string(&first).unwrap(), "body of /a.jar");
    assert_eq!(count.load(Ordering::SeqCst), 1);
    let stats = store.stats();
    assert_eq!((stats.hits, stats.misses), (1, 1));
}

#[test]
fn known_hash_skips_download_for_a_new_url() {
    let (base, count) = serve();
    let store = Store::open(&temp_root("dedup"), 4).unwrap();
    store.fetch(&format!("{base}/a.jar"), None).unwrap();
    let sha = sha_of("body of /a.jar");
    store.fetch(&format!("{base}/mirror/a.jar"), Some(&sha)).unwrap();
    assert_eq!(count.load(Ordering::SeqCst), 1);
}

#[test]
fn hash_mismatch_is_rejected_and_not_cached() {
    let (base, _) = serve();
    let store = Store::open(&temp_root("mismatch"), 4).unwrap();
    let url = format!("{base}/a.jar");
    let wrong = sha_of("something else");
    let error = store.fetch(&url, Some(&wrong)).unwrap_err();
    assert!(error.contains("mismatch"));
    assert!(store.fetch(&url, None).is_ok());
    assert_eq!(store.stats().misses, 1);
}

#[test]
fn malformed_hash_is_rejected() {
    let (base, count) = serve();
    let store = Store::open(&temp_root("badhash"), 4).unwrap();
    let error = store.fetch(&format!("{base}/a.jar"), Some("../../etc/passwd")).unwrap_err();
    assert!(error.contains("invalid sha256"));
    assert_eq!(count.load(Ordering::SeqCst), 0);
}

#[test]
fn client_errors_are_not_retried() {
    let (base, count) = serve();
    let store = Store::open(&temp_root("404"), 4).unwrap();
    let error = store.fetch(&format!("{base}/missing"), None).unwrap_err();
    assert!(error.contains("404"));
    assert_eq!(count.load(Ordering::SeqCst), 1);
}

#[test]
fn fetch_many_keeps_order_and_reports_each_failure() {
    let (base, _) = serve();
    let store = Store::open(&temp_root("many"), 3).unwrap();
    let mut requests: Vec<Request> = (0..10)
        .map(|i| Request { url: format!("{base}/f{i}.jar"), sha256: None })
        .collect();
    requests.insert(4, Request { url: format!("{base}/missing"), sha256: None });
    let results = store.fetch_many(&requests);
    assert_eq!(results.len(), 11);
    for (i, result) in results.iter().enumerate() {
        match i {
            4 => assert!(result.is_err()),
            _ => {
                let n = if i < 4 { i } else { i - 1 };
                let text = std::fs::read_to_string(result.as_ref().unwrap()).unwrap();
                assert_eq!(text, format!("body of /f{n}.jar"));
            }
        }
    }
}
