use native_cache::store::{Options, Source, Store};
use std::io::{Read, Write};
use std::net::TcpListener;
use std::path::PathBuf;
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::Arc;
use std::thread;
use std::time::{SystemTime, UNIX_EPOCH};

fn serve(reply: fn(&str, &str, usize) -> String) -> String {
    let listener = TcpListener::bind("127.0.0.1:0").unwrap();
    let base = format!("http://{}", listener.local_addr().unwrap());
    let count = Arc::new(AtomicUsize::new(0));
    thread::spawn(move || {
        for stream in listener.incoming() {
            let count = Arc::clone(&count);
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
                let text = String::from_utf8_lossy(&request).to_string();
                let mut words = text.split_whitespace();
                let method = words.next().unwrap_or("").to_string();
                let path = words.next().unwrap_or("").to_string();
                let answer = reply(&method, &path, count.fetch_add(1, Ordering::SeqCst));
                let _ = stream.write_all(answer.as_bytes());
            });
        }
    });
    base
}

fn ok(extra: &str, body: &str) -> String {
    format!("HTTP/1.1 200 OK\r\nContent-Length: {}\r\n{extra}Connection: close\r\n\r\n{body}", body.len())
}

fn redirect(location: &str) -> String {
    format!("HTTP/1.1 302 Found\r\nLocation: {location}\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
}

fn temp_root(name: &str) -> PathBuf {
    let nanos = SystemTime::now().duration_since(UNIX_EPOCH).unwrap().as_nanos();
    std::env::temp_dir().join(format!("native-cache-reg-{name}-{}-{nanos}", std::process::id()))
}

#[test]
fn a_redirect_relative_to_the_current_directory_is_followed() {
    let base = serve(|_, path, _| match path {
        "/repo/a/link.jar" => redirect("real.jar"),
        "/repo/a/real.jar" => ok("", "real"),
        _ => ok("", "wrong"),
    });
    let store = Store::open(&temp_root("relative"), 1).unwrap();
    let got = store.fetch(&format!("{base}/repo/a/link.jar"), None, &Options::default()).unwrap();
    assert_eq!(std::fs::read_to_string(got.path).unwrap(), "real");
}

#[test]
fn a_protocol_relative_redirect_goes_to_the_named_host() {
    static OTHER: std::sync::OnceLock<String> = std::sync::OnceLock::new();
    let other = serve(|_, _, _| ok("", "from the mirror"));
    OTHER.set(other.trim_start_matches("http:").to_string()).unwrap();
    let base = serve(|_, _, _| redirect(&format!("{}/a.jar", OTHER.get().unwrap())));
    let store = Store::open(&temp_root("protocol-relative"), 1).unwrap();
    let got = store.fetch(&format!("{base}/a.jar"), None, &Options::default()).unwrap();
    assert_eq!(std::fs::read_to_string(got.path).unwrap(), "from the mirror");
}

#[test]
fn a_truncated_download_is_never_cached() {
    let base = serve(|_, _, _| "HTTP/1.1 200 OK\r\nContent-Length: 100\r\nConnection: close\r\n\r\nshort".to_string());
    let store = Store::open(&temp_root("truncated"), 1).unwrap();
    assert!(store.fetch(&format!("{base}/a.jar"), None, &Options::default()).is_err());
    assert_eq!(store.usage().objects, 0);
}

#[test]
fn an_unasked_304_is_an_error_not_a_panic() {
    let base = serve(|_, _, _| "HTTP/1.1 304 Not Modified\r\nConnection: close\r\n\r\n".to_string());
    let store = Store::open(&temp_root("304"), 1).unwrap();
    let error = store.fetch(&format!("{base}/a.jar"), None, &Options::default()).unwrap_err();
    assert!(error.message.contains("304"), "{}", error.message);
}
