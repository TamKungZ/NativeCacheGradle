use super::outcome::FetchError;
use super::Store;
use std::thread;
use std::time::Duration;

const ATTEMPTS: u32 = 3;

pub(super) enum Failure {
    Missing(String),
    Permanent(String),
    Transient(String),
}

impl Store {
    pub(super) fn retry<T>(&self, url: &str, mut operation: impl FnMut() -> Result<T, Failure>) -> Result<T, FetchError> {
        let mut last = String::new();
        for attempt in 1..=ATTEMPTS {
            match operation() {
                Ok(value) => return Ok(value),
                Err(Failure::Missing(message)) => return Err(FetchError { missing: true, message }),
                Err(Failure::Permanent(message)) => return Err(FetchError::failure(message)),
                Err(Failure::Transient(message)) => {
                    last = message;
                    if attempt < ATTEMPTS {
                        thread::sleep(Duration::from_millis(250 * u64::from(attempt)));
                    }
                }
            }
        }
        Err(FetchError::failure(format!("{url}: {last}")))
    }
}
