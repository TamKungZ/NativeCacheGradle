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
