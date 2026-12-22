use native_cache::{nc_close, nc_fetch_many, nc_free_string, nc_last_error, nc_open, nc_prune, nc_stats, nc_usage};
use std::ffi::{CStr, CString};
use std::io::{Read, Write};
use std::net::TcpListener;
use std::path::PathBuf;
use std::thread;
use std::time::{SystemTime, UNIX_EPOCH};

fn serve() -> String {
    let listener = TcpListener::bind("127.0.0.1:0").unwrap();
    let base = format!("http://{}", listener.local_addr().unwrap());
    thread::spawn(move || {
        for stream in listener.incoming() {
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
                let path = text.split_whitespace().nth(1).unwrap_or("/").to_string();
                let reply = match path.as_str() {
                    "/missing" => "HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".to_string(),
                    "/forbidden" => "HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".to_string(),
                    _ => "HTTP/1.1 200 OK\r\nContent-Length: 4\r\nConnection: close\r\n\r\nbody".to_string(),
                };
                stream.write_all(reply.as_bytes()).unwrap();
            });
        }
    });
    base
}

fn temp_root(name: &str) -> PathBuf {
    let nanos = SystemTime::now().duration_since(UNIX_EPOCH).unwrap().as_nanos();
    std::env::temp_dir().join(format!("native-cache-ffi-{name}-{}-{nanos}", std::process::id()))
}

unsafe fn take(pointer: *mut std::ffi::c_char) -> String {
    assert!(!pointer.is_null(), "native call returned null");
    let text = CStr::from_ptr(pointer).to_string_lossy().to_string();
    nc_free_string(pointer);
    text
}

#[test]
fn request_lines_become_ok_miss_and_err_lines() {
    unsafe {
        let base = serve();
        let root = CString::new(temp_root("lines").to_str().unwrap()).unwrap();
        let handle = nc_open(root.as_ptr(), 2);
        assert!(!handle.is_null());

        let requests = format!("{base}/a.jar\n{base}/missing\n{base}/forbidden\n{base}/a.jar");
        let response = take(nc_fetch_many(handle, CString::new(requests).unwrap().as_ptr()));
        let lines: Vec<&str> = response.split('\n').collect();
        assert_eq!(lines.len(), 4);
        let ok: Vec<&str> = lines[0].split('\t').collect();
        assert_eq!((ok[0], ok[2], ok[3]), ("ok", "4", "downloaded"));
        assert!(lines[1].starts_with("miss\t") && lines[1].contains("404"));
        assert!(lines[2].starts_with("err\t") && lines[2].contains("403"));
        assert!(lines[3].starts_with("ok\t"));

        let stats = take(nc_stats(handle));
        assert_eq!(stats.split('\t').count(), 4);
        let usage = take(nc_usage(handle));
        assert_eq!(usage.split('\t').collect::<Vec<_>>()[1], "1");
        let pruned = take(nc_prune(handle, 86_400, 0));
        assert_eq!(pruned, "0\t0\t0\t0");
        nc_close(handle);
    }
}

#[test]
fn head_flag_and_credentials_travel_through_the_request_line() {
    unsafe {
        let base = serve();
        let root = CString::new(temp_root("flags").to_str().unwrap()).unwrap();
        let handle = nc_open(root.as_ptr(), 1);
        let line = format!("{base}/a.jar\t\thead\t\t\t\tAuthorization\tBasic abc");
        let response = take(nc_fetch_many(handle, CString::new(line).unwrap().as_ptr()));
        let parts: Vec<&str> = response.split('\t').collect();
        assert_eq!((parts[0], parts[3]), ("ok", "head"));
        nc_close(handle);
    }
}

#[test]
fn a_cache_directory_that_cannot_be_created_reports_why() {
    unsafe {
        let blocker = temp_root("blocker");
        std::fs::write(&blocker, b"a file, not a directory").unwrap();
        let inside = CString::new(blocker.join("cache").to_str().unwrap()).unwrap();
        let handle = nc_open(inside.as_ptr(), 1);
        assert!(handle.is_null());
        let reason = take(nc_last_error());
        assert!(reason.contains("cannot open the cache directory"), "{reason}");
        assert!(reason.contains("cache"), "{reason}");
    }
}

#[test]
fn malformed_request_fields_are_errors_not_defaults() {
    unsafe {
        let base = serve();
        let root = CString::new(temp_root("strict").to_str().unwrap()).unwrap();
        let handle = nc_open(root.as_ptr(), 2);
        let requests = [
            format!("{base}/a.jar\t\t\t\tsoon"),
            format!("{base}/a.jar\t\t\tx"),
            format!("{base}/a.jar\t\tput"),
            format!("{base}/a.jar\t\t\t\t\t\tAuthorization"),
            format!("{base}/a.jar\t\t\t\t\tlater"),
            format!("{base}/a.jar"),
        ]
        .join("\n");
        let response = take(nc_fetch_many(handle, CString::new(requests).unwrap().as_ptr()));
        let lines: Vec<&str> = response.split('\n').collect();
        assert_eq!(lines.len(), 6);
        assert!(lines[0].starts_with("err\t") && lines[0].contains("invalid max age"), "{}", lines[0]);
        assert!(lines[1].starts_with("err\t") && lines[1].contains("unknown flag"), "{}", lines[1]);
        assert!(lines[2].starts_with("err\t") && lines[2].contains("unknown operation"), "{}", lines[2]);
        assert!(lines[3].starts_with("err\t") && lines[3].contains("not both"), "{}", lines[3]);
        assert!(lines[4].starts_with("err\t") && lines[4].contains("invalid missing ttl"), "{}", lines[4]);
        assert!(lines[5].starts_with("ok\t"), "{}", lines[5]);
        nc_close(handle);
    }
}
