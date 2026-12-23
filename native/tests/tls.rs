use native_cache::network::Network;
use native_cache::store::{Options, Store};
use rustls::pki_types::pem::PemObject;
use rustls::pki_types::{CertificateDer, PrivateKeyDer};
use std::io::{Read, Write};
use std::net::TcpListener;
use std::sync::{Arc, LazyLock};
use std::thread;
use std::time::{SystemTime, UNIX_EPOCH};

static PEM: LazyLock<(String, String)> = LazyLock::new(|| {
    let key = rcgen::KeyPair::generate().unwrap();
    let mut params = rcgen::CertificateParams::new(vec!["localhost".to_string()]).unwrap();
    params.is_ca = rcgen::IsCa::Ca(rcgen::BasicConstraints::Unconstrained);
    (params.self_signed(&key).unwrap().pem(), key.serialize_pem())
});

#[allow(deprecated)]
fn server() -> u16 {
    let provider = Arc::new(rustls::crypto::ring::default_provider());
    let config = rustls::ServerConfig::builder_with_provider(provider)
        .with_safe_default_protocol_versions()
        .unwrap()
        .with_no_client_auth()
        .with_single_cert(
            vec![CertificateDer::from_pem_slice(PEM.0.as_bytes()).unwrap()],
            PrivateKeyDer::from_pem_slice(PEM.1.as_bytes()).unwrap(),
        )
        .unwrap();
    let config = Arc::new(config);
    let listener = TcpListener::bind("127.0.0.1:0").unwrap();
    let port = listener.local_addr().unwrap().port();
    thread::spawn(move || {
        for tcp in listener.incoming() {
            let connection = rustls::ServerConnection::new(Arc::clone(&config)).unwrap();
            let mut tls = rustls::StreamOwned::new(connection, tcp.unwrap());
            let mut buffer = [0u8; 2048];
            if tls.read(&mut buffer).is_ok() {
                let _ = tls.write_all(b"HTTP/1.1 200 OK\r\nContent-Length: 6\r\nConnection: close\r\n\r\nsecure");
                tls.conn.send_close_notify();
                let _ = tls.flush();
            }
        }
    });
    port
}

fn store(name: &str, ca_pem: &str) -> Store {
    let nanos = SystemTime::now().duration_since(UNIX_EPOCH).unwrap().as_nanos();
    let root = std::env::temp_dir().join(format!("native-cache-tls-{name}-{}-{nanos}", std::process::id()));
    let network = Network { ca_pem: ca_pem.to_string(), ..Network::default() };
    Store::open_with(&root, 1, &network).unwrap()
}

#[test]
fn a_trusted_self_signed_server_certificate_is_accepted() {
    let got = store("pinned", &PEM.0).fetch(&format!("https://localhost:{}/a.jar", server()), None, &Options::default()).unwrap();
    assert_eq!(std::fs::read_to_string(got.path).unwrap(), "secure");
}

#[test]
fn a_trusted_certificate_is_still_refused_for_another_name() {
    let url = format!("https://127.0.0.1:{}/a.jar", server());
    assert!(store("name", &PEM.0).fetch(&url, None, &Options::default()).is_err());
}

#[test]
fn an_untrusted_self_signed_certificate_is_refused() {
    let url = format!("https://localhost:{}/a.jar", server());
    assert!(store("untrusted", "").fetch(&url, None, &Options::default()).is_err());
}
