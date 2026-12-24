use std::path::PathBuf;

#[derive(Clone, Default, Debug, PartialEq)]
pub struct Meta {
    pub etag: String,
    pub last_modified: String,
    pub content_type: String,
}

#[derive(Clone, Copy, Debug, PartialEq)]
pub enum Source {
    Hit,
    Revalidated,
    Downloaded,
    Head,
}

impl Source {
    pub fn as_str(self) -> &'static str {
        match self {
            Source::Hit => "hit",
            Source::Revalidated => "revalidated",
            Source::Downloaded => "downloaded",
            Source::Head => "head",
        }
    }
}

#[derive(Debug)]
pub struct Fetched {
    pub path: PathBuf,
    pub size: u64,
    pub source: Source,
    pub meta: Meta,
}

#[derive(Debug)]
pub struct FetchError {
    pub missing: bool,
    pub message: String,
}

impl FetchError {
    pub(super) fn failure(message: impl Into<String>) -> FetchError {
        FetchError { missing: false, message: message.into() }
    }
}
