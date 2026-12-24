use super::retry::Failure;
use super::Store;
use url::Url;

const MAX_REDIRECTS: u32 = 5;

fn same_origin(a: &str, b: &str) -> bool {
    match (Url::parse(a), Url::parse(b)) {
        (Ok(a), Ok(b)) => a.origin() == b.origin(),
        _ => false,
    }
}

impl Store {
    pub(super) fn connect(&self, method: &str, url: &str, headers: &[(&str, &str)], auth: Option<&(String, String)>) -> Result<ureq::Response, Failure> {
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
}
