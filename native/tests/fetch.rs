use native_cache::store::{Options, Request, Source, Store};
use sha2::{Digest, Sha256};
use std::io::{Read, Write};
use std::net::TcpListener;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::{Arc, Mutex};
use std::thread;
use std::time::{Duration, SystemTime, UNIX_EPOCH};

struct Server {
    base: String,
    count: Arc<AtomicUsize>,
    log: Arc<Mutex<Vec<String>>>,
}

fn serve() -> Server {
    serve_with(None)
}

fn serve_with(cross_target: Option<String>) -> Server {
    let listener = TcpListener::bind("127.0.0.1:0").unwrap();
    let base = format!("http://{}", listener.local_addr().unwrap());
    let count = Arc::new(AtomicUsize::new(0));
    let log = Arc::new(Mutex::new(Vec::new()));
    let (seen, recorded, own_base) = (Arc::clone(&count), Arc::clone(&log), base.clone());
    let changing = Arc::new(AtomicUsize::new(0));
    thread::spawn(move || {
        for stream in listener.incoming() {
            let (seen, recorded, own_base, cross_target, changing) =
                (Arc::clone(&seen), Arc::clone(&recorded), own_base.clone(), cross_target.clone(), Arc::clone(&changing));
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
                let mut parts = text.split_whitespace();
                let method = parts.next().unwrap_or("GET").to_string();
                let path = parts.next().unwrap_or("/").to_string();
                let header = |name: &str| {
                    text.lines()
                        .find_map(|l| l.to_ascii_lowercase().starts_with(&format!("{name}:")).then(|| l[name.len() + 1..].trim().to_string()))
                };
                let auth = header("authorization").unwrap_or_default();
                recorded.lock().unwrap().push(format!("{method} {path} auth={auth}"));

                let redirect = |location: &str| {
                    format!("HTTP/1.1 302 Found\r\nLocation: {location}\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
                };
                let reply = match path.as_str() {
                    "/redirect-rel" => Some(redirect("/a.jar")),
                    "/loop" => Some(redirect("/loop")),
                    "/same-origin" => Some(redirect(&format!("{own_base}/a.jar"))),
                    "/cross-origin" => cross_target.as_ref().map(|t| redirect(&format!("{t}/a.jar"))),
                    "/missing" => Some("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".to_string()),
                    "/forbidden" => Some("HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".to_string()),
                    "/broken" => Some("HTTP/1.1 500 Internal Server Error\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".to_string()),
                    _ => None,
                };
                if let Some(reply) = reply {
                    stream.write_all(reply.as_bytes()).unwrap();
                    return;
                }

                if path == "/slow.jar" {
                    thread::sleep(Duration::from_millis(300));
                }
                if path == "/meta.jar" && header("if-none-match").as_deref() == Some("\"abc123\"") {
                    stream
                        .write_all(b"HTTP/1.1 304 Not Modified\r\nETag: \"abc123\"\r\nConnection: close\r\n\r\n")
                        .unwrap();
                    return;
                }
                let body = if path == "/changing.jar" {
                    format!("version {}", changing.fetch_add(1, Ordering::SeqCst))
                } else {
                    format!("body of {path}")
                };
                let extra = if path == "/meta.jar" {
                    "ETag: \"abc123\"\r\nLast-Modified: Wed, 21 Oct 2015 07:28:00 GMT\r\nContent-Type: application/java-archive\r\n"
                } else {
                    ""
                };
                let head = format!("HTTP/1.1 200 OK\r\nContent-Length: {}\r\n{extra}Connection: close\r\n\r\n", body.len());
                stream.write_all(head.as_bytes()).unwrap();
                if method != "HEAD" {
                    stream.write_all(body.as_bytes()).unwrap();
                }
            });
        }
    });
    Server { base, count, log }
}

fn temp_root(name: &str) -> PathBuf {
    let nanos = SystemTime::now().duration_since(UNIX_EPOCH).unwrap().as_nanos();
    std::env::temp_dir().join(format!("native-cache-{name}-{}-{nanos}", std::process::id()))
}

fn sha_of(text: &str) -> String {
    Sha256::digest(text.as_bytes()).iter().map(|b| format!("{:02x}", b)).collect()
}

fn plain() -> Options {
    Options::default()
}

fn age_files(dir: &Path, seconds: u64) {
    let when = SystemTime::now() - Duration::from_secs(seconds);
    for entry in std::fs::read_dir(dir).unwrap().flatten() {
        let path = entry.path();
        if path.is_dir() {
            age_files(&path, seconds);
        } else {
            std::fs::OpenOptions::new().write(true).open(&path).unwrap().set_modified(when).unwrap();
        }
    }
}

#[test]
fn second_fetch_is_served_from_cache() {
    let s = serve();
    let store = Store::open(&temp_root("hit"), 4).unwrap();
    let url = format!("{}/a.jar", s.base);
    let first = store.fetch(&url, None, &plain()).unwrap();
    let second = store.fetch(&url, None, &plain()).unwrap();
    assert_eq!(first.path, second.path);
    assert_eq!(first.source, Source::Downloaded);
    assert_eq!(second.source, Source::Hit);
    assert_eq!(second.size, "body of /a.jar".len() as u64);
    assert_eq!(std::fs::read_to_string(&first.path).unwrap(), "body of /a.jar");
    assert_eq!(s.count.load(Ordering::SeqCst), 1);
    let stats = store.stats();
    assert_eq!((stats.hits, stats.misses), (1, 1));
}

#[test]
fn response_metadata_is_kept_across_cache_hits() {
    let s = serve();
    let root = temp_root("meta");
    let url = format!("{}/meta.jar", s.base);
    let first = Store::open(&root, 2).unwrap().fetch(&url, None, &plain()).unwrap();
    assert_eq!(first.meta.etag, "\"abc123\"");
    assert_eq!(first.meta.last_modified, "Wed, 21 Oct 2015 07:28:00 GMT");
    assert_eq!(first.meta.content_type, "application/java-archive");
    let reopened = Store::open(&root, 2).unwrap().fetch(&url, None, &plain()).unwrap();
    assert_eq!(reopened.source, Source::Hit);
    assert_eq!(reopened.meta, first.meta);
}

#[test]
fn known_hash_skips_download_for_a_new_url() {
    let s = serve();
    let store = Store::open(&temp_root("dedup"), 4).unwrap();
    store.fetch(&format!("{}/a.jar", s.base), None, &plain()).unwrap();
    let sha = sha_of("body of /a.jar");
    let mirrored = store.fetch(&format!("{}/mirror/a.jar", s.base), Some(&sha), &plain()).unwrap();
    assert_eq!(mirrored.source, Source::Hit);
    assert_eq!(s.count.load(Ordering::SeqCst), 1);
}

#[test]
fn hash_mismatch_is_rejected_and_not_cached() {
    let s = serve();
    let store = Store::open(&temp_root("mismatch"), 4).unwrap();
    let url = format!("{}/a.jar", s.base);
    let error = store.fetch(&url, Some(&sha_of("something else")), &plain()).unwrap_err();
    assert!(error.message.contains("mismatch"));
    assert!(!error.missing);
    assert!(store.fetch(&url, None, &plain()).is_ok());
    assert_eq!(store.stats().misses, 1);
}

#[test]
fn malformed_hash_is_rejected() {
    let s = serve();
    let store = Store::open(&temp_root("badhash"), 4).unwrap();
    let error = store.fetch(&format!("{}/a.jar", s.base), Some("../../etc/passwd"), &plain()).unwrap_err();
    assert!(error.message.contains("invalid sha256"));
    assert_eq!(s.count.load(Ordering::SeqCst), 0);
}

#[test]
fn not_found_is_reported_as_missing_without_retry() {
    let s = serve();
    let store = Store::open(&temp_root("404"), 4).unwrap();
    let error = store.fetch(&format!("{}/missing", s.base), None, &plain()).unwrap_err();
    assert!(error.missing);
    assert!(error.message.contains("404"));
    assert_eq!(s.count.load(Ordering::SeqCst), 1);
}

#[test]
fn other_client_errors_are_failures_without_retry() {
    let s = serve();
    let store = Store::open(&temp_root("403"), 4).unwrap();
    let error = store.fetch(&format!("{}/forbidden", s.base), None, &plain()).unwrap_err();
    assert!(!error.missing);
    assert!(error.message.contains("403"));
    assert_eq!(s.count.load(Ordering::SeqCst), 1);
}

#[test]
fn server_errors_are_retried_then_reported_as_failures() {
    let s = serve();
    let store = Store::open(&temp_root("500"), 4).unwrap();
    let error = store.fetch(&format!("{}/broken", s.base), None, &plain()).unwrap_err();
    assert!(!error.missing);
    assert_eq!(s.count.load(Ordering::SeqCst), 3);
}

#[test]
fn concurrent_requests_for_one_url_download_once() {
    let s = serve();
    let store = Store::open(&temp_root("inflight"), 6).unwrap();
    let requests: Vec<Request> = (0..6).map(|_| Request::get(format!("{}/slow.jar", s.base))).collect();
    let results = store.fetch_many(&requests);
    assert!(results.iter().all(|r| r.is_ok()));
    assert_eq!(s.count.load(Ordering::SeqCst), 1);
    let stats = store.stats();
    assert_eq!((stats.hits, stats.misses), (5, 1));
}

#[test]
fn fetch_many_keeps_order_and_reports_each_failure() {
    let s = serve();
    let store = Store::open(&temp_root("many"), 3).unwrap();
    let mut requests: Vec<Request> = (0..10).map(|i| Request::get(format!("{}/f{i}.jar", s.base))).collect();
    requests.insert(4, Request::get(format!("{}/missing", s.base)));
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
    let s = serve();
    let store = Store::open(&temp_root("redirect"), 2).unwrap();
    let fetched = store.fetch(&format!("{}/redirect-rel", s.base), None, &plain()).unwrap();
    assert_eq!(std::fs::read_to_string(&fetched.path).unwrap(), "body of /a.jar");
    assert_eq!(s.count.load(Ordering::SeqCst), 2);
}

#[test]
fn redirect_loops_fail_without_retry() {
    let s = serve();
    let store = Store::open(&temp_root("loop"), 2).unwrap();
    let error = store.fetch(&format!("{}/loop", s.base), None, &plain()).unwrap_err();
    assert!(error.message.contains("too many redirects"));
    assert_eq!(s.count.load(Ordering::SeqCst), 6);
}

#[test]
fn revalidation_uses_a_conditional_request_and_keeps_the_object() {
    let s = serve();
    let store = Store::open(&temp_root("reval"), 2).unwrap();
    let url = format!("{}/meta.jar", s.base);
    let first = store.fetch(&url, None, &plain()).unwrap();
    let again = store.fetch(&url, None, &Options { revalidate: true, ..plain() }).unwrap();
    assert_eq!(again.source, Source::Revalidated);
    assert_eq!(again.path, first.path);
    assert_eq!(s.count.load(Ordering::SeqCst), 2);
    let stats = store.stats();
    assert_eq!((stats.misses, stats.revalidated, stats.bytes), (1, 1, first.size));
}

#[test]
fn max_age_decides_between_hit_and_revalidation() {
    let s = serve();
    let store = Store::open(&temp_root("ttl"), 2).unwrap();
    let url = format!("{}/meta.jar", s.base);
    store.fetch(&url, None, &plain()).unwrap();
    let fresh = store.fetch(&url, None, &Options { max_age: Some(3600), ..plain() }).unwrap();
    assert_eq!(fresh.source, Source::Hit);
    assert_eq!(s.count.load(Ordering::SeqCst), 1);
    let stale = store.fetch(&url, None, &Options { max_age: Some(0), ..plain() }).unwrap();
    assert_eq!(stale.source, Source::Revalidated);
    assert_eq!(s.count.load(Ordering::SeqCst), 2);
}

#[test]
fn changed_content_is_downloaded_again_on_revalidation() {
    let s = serve();
    let store = Store::open(&temp_root("changed"), 2).unwrap();
    let url = format!("{}/changing.jar", s.base);
    let first = store.fetch(&url, None, &plain()).unwrap();
    let second = store.fetch(&url, None, &Options { revalidate: true, ..plain() }).unwrap();
    assert_eq!(second.source, Source::Downloaded);
    assert_ne!(first.path, second.path);
    assert_eq!(std::fs::read_to_string(&second.path).unwrap(), "version 1");
    let third = store.fetch(&url, None, &Options { max_age: Some(3600), ..plain() }).unwrap();
    assert_eq!(third.path, second.path);
}

#[test]
fn missing_results_are_cached_for_the_configured_time() {
    let s = serve();
    let store = Store::open(&temp_root("negative"), 2).unwrap();
    let url = format!("{}/missing", s.base);
    let cached = Options { missing_ttl: 60, ..plain() };
    assert!(store.fetch(&url, None, &cached).unwrap_err().missing);
    let second = store.fetch(&url, None, &cached).unwrap_err();
    assert!(second.missing);
    assert!(second.message.contains("cached"));
    assert_eq!(s.count.load(Ordering::SeqCst), 1);
    assert!(store.fetch(&url, None, &Options { revalidate: true, ..cached.clone() }).unwrap_err().missing);
    assert_eq!(s.count.load(Ordering::SeqCst), 2);
    assert!(store.fetch(&url, None, &plain()).unwrap_err().missing);
    assert_eq!(s.count.load(Ordering::SeqCst), 3);
}

#[test]
fn offline_serves_cache_and_never_touches_the_network() {
    let s = serve();
    let store = Store::open(&temp_root("offline"), 2).unwrap();
    let cached = format!("{}/meta.jar", s.base);
    store.fetch(&cached, None, &plain()).unwrap();
    store.fetch(&format!("{}/missing", s.base), None, &plain()).unwrap_err();
    let before = s.count.load(Ordering::SeqCst);
    let offline = Options { offline: true, max_age: Some(0), revalidate: true, ..plain() };
    assert_eq!(store.fetch(&cached, None, &offline).unwrap().source, Source::Hit);
    assert!(store.fetch(&format!("{}/missing", s.base), None, &offline).unwrap_err().missing);
    let unknown = store.fetch(&format!("{}/never.jar", s.base), None, &offline).unwrap_err();
    assert!(!unknown.missing);
    assert!(unknown.message.contains("offline"));
    assert_eq!(s.count.load(Ordering::SeqCst), before);
}

#[test]
fn head_reads_metadata_without_storing_content() {
    let s = serve();
    let store = Store::open(&temp_root("head"), 2).unwrap();
    let url = format!("{}/meta.jar", s.base);
    let head = Options { head: true, ..plain() };
    let cold = store.fetch(&url, None, &head).unwrap();
    assert_eq!(cold.source, Source::Head);
    assert_eq!(cold.size, "body of /meta.jar".len() as u64);
    assert_eq!(cold.meta.etag, "\"abc123\"");
    assert_eq!(store.usage().objects, 0);
    assert_eq!(s.log.lock().unwrap()[0], "HEAD /meta.jar auth=");

    store.fetch(&url, None, &plain()).unwrap();
    let revalidated = store.fetch(&url, None, &Options { head: true, max_age: Some(0), ..plain() }).unwrap();
    assert_eq!(revalidated.source, Source::Revalidated);
    let cached = store.fetch(&url, None, &Options { head: true, max_age: Some(3600), ..plain() }).unwrap();
    assert_eq!(cached.source, Source::Hit);
    assert!(store.fetch(&format!("{}/missing", s.base), None, &head).unwrap_err().missing);
}

#[test]
fn credentials_go_to_the_origin_only() {
    let other = serve();
    let s = serve_with(Some(other.base.clone()));
    let store = Store::open(&temp_root("auth"), 2).unwrap();
    let auth = Some(("Authorization".to_string(), "Basic dXNlcjpwdw==".to_string()));
    let options = Options { auth, ..plain() };

    store.fetch(&format!("{}/a.jar", s.base), None, &options).unwrap();
    assert_eq!(s.log.lock().unwrap()[0], "GET /a.jar auth=Basic dXNlcjpwdw==");

    store.fetch(&format!("{}/same-origin", s.base), None, &options).unwrap();
    assert!(s.log.lock().unwrap().iter().any(|l| l == "GET /a.jar auth=Basic dXNlcjpwdw=="));

    store.fetch(&format!("{}/cross-origin", s.base), None, &options).unwrap();
    let leaked = other.log.lock().unwrap().iter().any(|l| l.contains("Basic"));
    assert!(!leaked, "credentials were forwarded to another origin");
    assert_eq!(other.log.lock().unwrap().len(), 1);
}

#[test]
fn prune_removes_entries_older_than_the_limit_and_their_objects() {
    let s = serve();
    let root = temp_root("prune-age");
    let store = Store::open(&root, 2).unwrap();
    store.fetch(&format!("{}/old.jar", s.base), None, &plain()).unwrap();
    age_files(&root.join("index"), 3 * 86_400);
    age_files(&root.join("objects"), 3 * 86_400);
    store.fetch(&format!("{}/new.jar", s.base), None, &plain()).unwrap();
    assert_eq!(store.usage().entries, 2);

    let report = store.prune(Some(Duration::from_secs(86_400)), None);
    assert_eq!((report.entries_removed, report.objects_removed), (1, 1));
    assert_eq!(report.bytes_freed, "body of /old.jar".len() as u64);
    let usage = store.usage();
    assert_eq!((usage.entries, usage.objects), (1, 1));
    assert_eq!(store.fetch(&format!("{}/new.jar", s.base), None, &plain()).unwrap().source, Source::Hit);
}

#[test]
fn prune_keeps_recent_unreferenced_objects_for_in_flight_downloads() {
    let s = serve();
    let root = temp_root("prune-grace");
    let store = Store::open(&root, 2).unwrap();
    store.fetch(&format!("{}/a.jar", s.base), None, &plain()).unwrap();
    age_files(&root.join("index"), 3 * 86_400);
    let report = store.prune(Some(Duration::from_secs(86_400)), None);
    assert_eq!((report.entries_removed, report.objects_removed), (1, 0));
}

#[test]
fn prune_by_size_drops_least_recently_used_first() {
    let s = serve();
    let root = temp_root("prune-size");
    let store = Store::open(&root, 2).unwrap();
    let names = ["one.jar", "two.jar", "three.jar"];
    for (i, name) in names.iter().enumerate() {
        store.fetch(&format!("{}/{name}", s.base), None, &plain()).unwrap();
        for entry in std::fs::read_dir(root.join("index")).unwrap().flatten() {
            let text = std::fs::read_to_string(entry.path()).unwrap();
            if text.starts_with(&sha_of(&format!("body of /{name}"))) {
                let when = SystemTime::now() - Duration::from_secs(1000 * (10 - i as u64));
                std::fs::OpenOptions::new().write(true).open(entry.path()).unwrap().set_modified(when).unwrap();
            }
        }
    }
    age_files(&root.join("objects"), 3600);
    let each = "body of /one.jar".len() as u64;
    let report = store.prune(None, Some(each * 2 + 2));
    assert_eq!(report.entries_removed, 1);
    assert_eq!(report.objects_removed, 1);
    let remaining = store.usage();
    assert_eq!((remaining.entries, remaining.objects), (2, 2));
    assert_eq!(store.fetch(&format!("{}/one.jar", s.base), None, &Options { offline: true, ..plain() }).is_err(), true);
    assert!(store.fetch(&format!("{}/three.jar", s.base), None, &Options { offline: true, ..plain() }).is_ok());
}

#[test]
fn clearing_the_gradle_cache_is_dry_run_first_and_touches_only_modules() {
    use native_cache::gradle_cache::{clear_modules_cache, modules_cache};
    let home = temp_root("gradle-home");
    let artifact = modules_cache(&home).join("files-2.1/org.example/lib/1.0/abc");
    std::fs::create_dir_all(&artifact).unwrap();
    std::fs::write(artifact.join("lib-1.0.jar"), b"12345").unwrap();
    std::fs::write(modules_cache(&home).join("modules-2.lock"), b"").unwrap();
    let other = home.join("caches/jars-9");
    std::fs::create_dir_all(&other).unwrap();
    std::fs::write(other.join("keep.txt"), b"keep").unwrap();

    let dry = clear_modules_cache(&home, false).unwrap();
    assert_eq!((dry.files, dry.bytes, dry.removed), (2, 5, false));
    assert!(modules_cache(&home).is_dir());

    let applied = clear_modules_cache(&home, true).unwrap();
    assert!(applied.removed);
    assert!(!modules_cache(&home).exists());
    assert!(other.join("keep.txt").is_file());
    let leftovers: Vec<_> = std::fs::read_dir(home.join("caches")).unwrap().flatten().map(|e| e.file_name().to_string_lossy().to_string()).collect();
    assert_eq!(leftovers, vec!["jars-9".to_string()]);

    let nothing = clear_modules_cache(&home, true).unwrap();
    assert_eq!((nothing.files, nothing.removed), (0, false));
}
