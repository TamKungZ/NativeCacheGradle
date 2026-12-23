
use base64::engine::general_purpose::STANDARD;
use base64::Engine;
use rustls::pki_types::pem::PemObject;
use rustls::pki_types::CertificateDer;
use rustls::client::danger::{HandshakeSignatureValid, ServerCertVerified, ServerCertVerifier};
use rustls::client::{verify_server_name, WebPkiServerVerifier};
use rustls::pki_types::{ServerName, UnixTime};
use rustls::server::ParsedCertificate;
use rustls::{DigitallySignedStruct, SignatureScheme};
use std::sync::Arc;
use std::time::Duration;
use url::Url;

#[derive(Default, Debug, Clone)]
pub struct Network {
    pub http_proxy: Option<String>,
    pub https_proxy: Option<String>,
    pub non_proxy_hosts: Vec<String>,
    pub ca_pem: String,
}

impl Network {
    pub fn parse(text: &str) -> Result<Network, String> {
        let mut network = Network::default();
        let (settings, pem) = match text.find("-----BEGIN") {
            Some(at) => text.split_at(at),
            None => (text, ""),
        };
        network.ca_pem = pem.to_string();
        for line in settings.lines().filter(|line| !line.is_empty()) {
            let (key, value) = line.split_once('\t').ok_or("malformed network setting")?;
            match key {
                "http" => network.http_proxy = Some(value.to_string()),
                "https" => network.https_proxy = Some(value.to_string()),
                "nonproxy" => network.non_proxy_hosts = value.split('|').map(str::to_string).collect(),
                _ => return Err(format!("unknown network setting '{key}'")),
            }
        }
        Ok(network)
    }
}

fn matches(pattern: &str, host: &str) -> bool {
    let (pattern, host) = (pattern.trim().trim_start_matches('[').trim_end_matches(']').to_ascii_lowercase(), host.to_ascii_lowercase());
    let mut parts = pattern.split('*');
    let first = parts.next().unwrap_or("");
    let Some(mut rest) = host.strip_prefix(first) else { return false };
    let mut parts: Vec<&str> = parts.collect();
    let Some(last) = parts.pop() else { return rest.is_empty() };
    for part in parts {
        match rest.find(part) {
            Some(at) => rest = &rest[at + part.len()..],
            None => return false,
        }
    }
    rest.ends_with(last)
}

pub(crate) struct Agents {
    direct: ureq::Agent,
    http: Option<ureq::Agent>,
    https: Option<ureq::Agent>,
    http_authorization: Option<String>,
    non_proxy_hosts: Vec<String>,
}

impl Agents {
    pub(crate) fn new(network: &Network, user_agent: &str) -> Result<Agents, String> {
        let tls = tls_config(&network.ca_pem)?;
        let builder = || {
            let builder = ureq::AgentBuilder::new()
                .user_agent(user_agent)
                .redirects(0)
                .timeout_connect(Duration::from_secs(15))
                .timeout_read(Duration::from_secs(60));
            match &tls {
                Some(config) => builder.tls_config(Arc::clone(config)),
                None => builder,
            }
        };
        let proxied = |proxy: &Option<String>| -> Result<Option<ureq::Agent>, String> {
            proxy
                .as_ref()
                .map(|p| ureq::Proxy::new(p).map(|p| builder().proxy(p).build()).map_err(|e| format!("invalid proxy setting: {e}")))
                .transpose()
        };
        Ok(Agents {
            direct: builder().build(),
            http: proxied(&network.http_proxy)?,
            https: proxied(&network.https_proxy)?,
            http_authorization: network
                .http_proxy
                .as_deref()
                .and_then(|proxy| proxy.rsplit_once('@'))
                .map(|(credentials, _)| format!("Basic {}", STANDARD.encode(credentials))),
            non_proxy_hosts: network.non_proxy_hosts.clone(),
        })
    }

    pub(crate) fn request(&self, method: &str, url: &str) -> ureq::Request {
        let Ok(parsed) = Url::parse(url) else { return self.direct.request(method, url) };
        let host = parsed.host_str().unwrap_or("").trim_start_matches('[').trim_end_matches(']');
        if self.non_proxy_hosts.iter().any(|p| matches(p, host)) {
            return self.direct.request(method, url);
        }
        if parsed.scheme() == "https" {
            return self.https.as_ref().unwrap_or(&self.direct).request(method, url);
        }
        match (&self.http, &self.http_authorization) {
            (Some(agent), Some(authorization)) => agent.request(method, url).set("Proxy-Authorization", authorization),
            (agent, _) => agent.as_ref().unwrap_or(&self.direct).request(method, url),
        }
    }
}

fn tls_config(pem: &str) -> Result<Option<Arc<rustls::ClientConfig>>, String> {
    if pem.is_empty() {
        return Ok(None);
    }
    let mut roots = rustls::RootCertStore::empty();
    let certificates: Vec<CertificateDer> = CertificateDer::pem_slice_iter(pem.as_bytes()).filter_map(Result::ok).collect();
    let (added, _) = roots.add_parsable_certificates(certificates.iter().cloned());
    if added == 0 {
        return Err("none of the certificates in the JVM trust store could be read".to_string());
    }
    #[allow(deprecated)]
    let provider = Arc::new(rustls::crypto::ring::default_provider());
    let inner = WebPkiServerVerifier::builder_with_provider(Arc::new(roots), Arc::clone(&provider))
        .build()
        .map_err(|e| e.to_string())?;
    let config = rustls::ClientConfig::builder_with_provider(provider)
        .with_safe_default_protocol_versions()
        .map_err(|e| e.to_string())?
        .dangerous()
        .with_custom_certificate_verifier(Arc::new(PinnedOrSigned { inner, trusted: certificates }))
        .with_no_client_auth();
    Ok(Some(Arc::new(config)))
}

#[derive(Debug)]
struct PinnedOrSigned {
    inner: Arc<WebPkiServerVerifier>,
    trusted: Vec<CertificateDer<'static>>,
}

impl ServerCertVerifier for PinnedOrSigned {
    fn verify_server_cert(
        &self,
        end_entity: &CertificateDer<'_>,
        intermediates: &[CertificateDer<'_>],
        server_name: &ServerName<'_>,
        ocsp_response: &[u8],
        now: UnixTime,
    ) -> Result<ServerCertVerified, rustls::Error> {
        match self.inner.verify_server_cert(end_entity, intermediates, server_name, ocsp_response, now) {
            Err(error) if format!("{error:?}").contains("CaUsedAsEndEntity") && self.trusted.iter().any(|c| c == end_entity) => {
                verify_server_name(&ParsedCertificate::try_from(end_entity)?, server_name)?;
                Ok(ServerCertVerified::assertion())
            }
            outcome => outcome,
        }
    }

    fn verify_tls12_signature(&self, message: &[u8], cert: &CertificateDer<'_>, dss: &DigitallySignedStruct) -> Result<HandshakeSignatureValid, rustls::Error> {
        self.inner.verify_tls12_signature(message, cert, dss)
    }

    fn verify_tls13_signature(&self, message: &[u8], cert: &CertificateDer<'_>, dss: &DigitallySignedStruct) -> Result<HandshakeSignatureValid, rustls::Error> {
        self.inner.verify_tls13_signature(message, cert, dss)
    }

    fn supported_verify_schemes(&self) -> Vec<SignatureScheme> {
        self.inner.supported_verify_schemes()
    }
}

#[cfg(test)]
mod tests {
    use super::matches;

    #[test]
    fn non_proxy_patterns_follow_the_jvm_rules() {
        assert!(matches("localhost", "LocalHost"));
        assert!(matches("*.corp.example", "repo.corp.example"));
        assert!(!matches("*.corp.example", "corp.example.org"));
        assert!(matches("10.*", "10.1.2.3"));
        assert!(!matches("repo", "repo.example"));
        assert!(matches("*", "anything"));
    }
}
