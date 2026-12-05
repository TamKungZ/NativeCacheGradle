use native_cache::store::{Request, Store};
use sha2::{Digest, Sha256};
use std::io::{Read, Write};
use std::net::TcpListener;
use std::path::PathBuf;
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::Arc;
use std::thread;
use std::time::{Duration, SystemTime, UNIX_EPOCH};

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
                if path == "/redirect-rel" || path == "/loop" {
                    let target = if path == "/loop" { "/loop" } else { "/a.jar" };
                    let head = format!("HTTP/1.1 302 Found\r\nLocation: {target}\r\nContent-Length: 0\r\nConnection: close\r\n\r\n");
                    stream.write_all(head.as_bytes()).unwrap();
                    return;
                }
                let status = match path.as_str() {
                    "/missing" => "404 Not Found",
                    "/forbidden" => "403 Forbidden",
                    "/broken" => "500 Internal Server Error",
                    _ => "200 OK",
                };
                if status != "200 OK" {
                    let head = format!("HTTP/1.1 {status}\r\nContent-Length: 0\r\nConnection: close\r\n\r\n");
                    stream.write_all(head.as_bytes()).unwrap();
                    return;
                }
                if path == "/slow.jar" {
                    thread::sleep(Duration::from_millis(300));
                }
                let body = format!("body of {path}");
                let extra = if path == "/meta.jar" {
                    "ETag: \"abc123\"\r\nLast-Modified: Wed, 21 Oct 2015 07:28:00 GMT\r\nContent-Type: application/java-archive\r\n"
                } else {
                    ""
                };
                let head = format!(
                    "HTTP/1.1 200 OK\r\nContent-Length: {}\r\n{extra}Connection: close\r\n\r\n",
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
    assert_eq!(first.path, second.path);
    assert!(!first.from_cache);
    assert!(second.from_cache);
    assert_eq!(second.size, "body of /a.jar".len() as u64);
    assert_eq!(std::fs::read_to_string(&first.path).unwrap(), "body of /a.jar");
    assert_eq!(count.load(Ordering::SeqCst), 1);
    let stats = store.stats();
    assert_eq!((stats.hits, stats.misses), (1, 1));
}

#[test]
fn response_metadata_is_kept_across_cache_hits() {
    let (base, _) = serve();
    let root = temp_root("meta");
    let url = format!("{base}/meta.jar");
    let first = Store::open(&root, 2).unwrap().fetch(&url, None).unwrap();
    assert_eq!(first.meta.etag, "\"abc123\"");
    assert_eq!(first.meta.last_modified, "Wed, 21 Oct 2015 07:28:00 GMT");
    assert_eq!(first.meta.content_type, "application/java-archive");
    let reopened = Store::open(&root, 2).unwrap().fetch(&url, None).unwrap();
    assert!(reopened.from_cache);
    assert_eq!(reopened.meta, first.meta);
}

#[test]
fn known_hash_skips_download_for_a_new_url() {
    let (base, count) = serve();
    let store = Store::open(&temp_root("dedup"), 4).unwrap();
    store.fetch(&format!("{base}/a.jar"), None).unwrap();
    let sha = sha_of("body of /a.jar");
    let mirrored = store.fetch(&format!("{base}/mirror/a.jar"), Some(&sha)).unwrap();
    assert!(mirrored.from_cache);
    assert_eq!(count.load(Ordering::SeqCst), 1);
}

#[test]
fn hash_mismatch_is_rejected_and_not_cached() {
    let (base, _) = serve();
    let store = Store::open(&temp_root("mismatch"), 4).unwrap();
    let url = format!("{base}/a.jar");
    let wrong = sha_of("something else");
    let error = store.fetch(&url, Some(&wrong)).unwrap_err();
    assert!(error.message.contains("mismatch"));
    assert!(!error.missing);
    assert!(store.fetch(&url, None).is_ok());
    assert_eq!(store.stats().misses, 1);
}

#[test]
fn malformed_hash_is_rejected() {
    let (base, count) = serve();
    let store = Store::open(&temp_root("badhash"), 4).unwrap();
    let error = store.fetch(&format!("{base}/a.jar"), Some("../../etc/passwd")).unwrap_err();
    assert!(error.message.contains("invalid sha256"));
    assert_eq!(count.load(Ordering::SeqCst), 0);
}

#[test]
fn not_found_is_reported_as_missing_without_retry() {
    let (base, count) = serve();
    let store = Store::open(&temp_root("404"), 4).unwrap();
    let error = store.fetch(&format!("{base}/missing"), None).unwrap_err();
    assert!(error.missing);
    assert!(error.message.contains("404"));
    assert_eq!(count.load(Ordering::SeqCst), 1);
}

#[test]
fn other_client_errors_are_failures_without_retry() {
    let (base, count) = serve();
    let store = Store::open(&temp_root("403"), 4).unwrap();
    let error = store.fetch(&format!("{base}/forbidden"), None).unwrap_err();
    assert!(!error.missing);
    assert!(error.message.contains("403"));
    assert_eq!(count.load(Ordering::SeqCst), 1);
}

#[test]
fn server_errors_are_retried_then_reported_as_failures() {
    let (base, count) = serve();
    let store = Store::open(&temp_root("500"), 4).unwrap();
    let error = store.fetch(&format!("{base}/broken"), None).unwrap_err();
    assert!(!error.missing);
    assert_eq!(count.load(Ordering::SeqCst), 3);
}

#[test]
fn concurrent_requests_for_one_url_download_once() {
    let (base, count) = serve();
    let store = Store::open(&temp_root("inflight"), 6).unwrap();
    let requests: Vec<Request> = (0..6)
        .map(|_| Request { url: format!("{base}/slow.jar"), sha256: None })
        .collect();
    let results = store.fetch_many(&requests);
    assert!(results.iter().all(|r| r.is_ok()));
    assert_eq!(count.load(Ordering::SeqCst), 1);
    let stats = store.stats();
    assert_eq!((stats.hits, stats.misses), (5, 1));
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
            4 => assert!(result.as_ref().unwrap_err().missing),
            _ => {
                let n = if i < 4 { i } else { i - 1 };
                let text = std::fs::read_to_string(&result.as_ref().unwrap().path).unwrap();
                assert_eq!(text, format!("body of /f{n}.jar"));
            }
        }
    }
}

#[test]
fn redirects_are_followed() {
    let (base, count) = serve();
    let store = Store::open(&temp_root("redirect"), 2).unwrap();
    let fetched = store.fetch(&format!("{base}/redirect-rel"), None).unwrap();
    assert_eq!(std::fs::read_to_string(&fetched.path).unwrap(), "body of /a.jar");
    assert_eq!(count.load(Ordering::SeqCst), 2);
}

#[test]
fn redirect_loops_fail_without_retry() {
    let (base, count) = serve();
    let store = Store::open(&temp_root("loop"), 2).unwrap();
    let error = store.fetch(&format!("{base}/loop"), None).unwrap_err();
    assert!(error.message.contains("too many redirects"));
    assert_eq!(count.load(Ordering::SeqCst), 6);
}
