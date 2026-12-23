use native_cache::network::Network;
use native_cache::store::{Options, Store};
use std::io::{Read, Write};
use std::net::TcpListener;
use std::path::PathBuf;
use std::sync::mpsc::{channel, Receiver};
use std::thread;
use std::time::{SystemTime, UNIX_EPOCH};

fn proxy() -> (String, Receiver<String>) {
    let listener = TcpListener::bind("127.0.0.1:0").unwrap();
    let address = listener.local_addr().unwrap().to_string();
    let (seen, requests) = channel();
    thread::spawn(move || {
        for stream in listener.incoming() {
            let mut stream = stream.unwrap();
            let read_head = |stream: &mut std::net::TcpStream| {
                let mut head = Vec::new();
                let mut byte = [0u8];
                while !head.ends_with(b"\r\n\r\n") && stream.read(&mut byte).unwrap_or(0) == 1 {
                    head.push(byte[0]);
                }
                String::from_utf8_lossy(&head).into_owned()
            };
            let head = read_head(&mut stream);
            if head.starts_with("CONNECT") {
                stream.write_all(b"HTTP/1.1 200 Connection Established\r\n\r\n").unwrap();
                seen.send(head).unwrap();
                continue;
            }
            seen.send(head).unwrap();
            let _ = stream.write_all(b"HTTP/1.1 200 OK\r\nContent-Length: 7\r\nConnection: close\r\n\r\nproxied");
        }
    });
    (address, requests)
}

fn temp_root(name: &str) -> PathBuf {
    let nanos = SystemTime::now().duration_since(UNIX_EPOCH).unwrap().as_nanos();
    std::env::temp_dir().join(format!("native-cache-net-{name}-{}-{nanos}", std::process::id()))
}

#[test]
fn requests_go_through_the_proxy_with_its_credentials() {
    let (address, requests) = proxy();
    let network = Network::parse(&format!("http\tuser:pw@{address}\n")).unwrap();
    let store = Store::open_with(&temp_root("auth"), 1, &network).unwrap();
    let got = store.fetch("http://repo.invalid/a.jar", None, &Options::default()).unwrap();
    assert_eq!(std::fs::read_to_string(got.path).unwrap(), "proxied");
    let head = requests.recv().unwrap();
    assert!(head.contains("repo.invalid"), "{head}");
    assert!(head.contains("dXNlcjpwdw=="), "proxy credentials are missing:\n{head}");
}

#[test]
fn hosts_excluded_from_the_proxy_are_reached_directly() {
    let (server, direct) = proxy();
    let (address, proxied) = proxy();
    let network = Network::parse(&format!("http\t{address}\nnonproxy\tlocalhost|127.*\n")).unwrap();
    let store = Store::open_with(&temp_root("direct"), 1, &network).unwrap();
    store.fetch(&format!("http://{server}/a.jar"), None, &Options::default()).unwrap();
    assert!(direct.try_recv().is_ok());
    assert!(proxied.try_recv().is_err());
}

#[test]
fn https_is_tunnelled_through_the_proxy_with_its_credentials() {
    let (address, requests) = proxy();
    let network = Network::parse(&format!("https\tuser:pw@{address}\n")).unwrap();
    let store = Store::open_with(&temp_root("tunnel"), 1, &network).unwrap();
    thread::spawn(move || {
        let _ = store.fetch("https://repo.invalid/a.jar", None, &Options::default());
    });
    let head = requests.recv_timeout(std::time::Duration::from_secs(20)).unwrap();
    assert!(head.starts_with("CONNECT repo.invalid:443"), "{head}");
    assert!(head.contains("dXNlcjpwdw=="), "proxy credentials are missing:\n{head}");
}

#[test]
fn a_proxy_password_may_contain_an_at_sign() {
    let (address, requests) = proxy();
    let network = Network::parse(&format!("http\tuser:p@ss@{address}\n")).unwrap();
    let store = Store::open_with(&temp_root("at"), 1, &network).unwrap();
    store.fetch("http://repo.invalid/a.jar", None, &Options::default()).unwrap();
    let head = requests.recv().unwrap();
    assert!(head.contains("dXNlcjpwQHNz"), "{head}");
}
