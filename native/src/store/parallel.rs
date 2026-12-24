use super::options::Request;
use super::outcome::{FetchError, Fetched};
use super::Store;
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::Mutex;
use std::thread;

impl Store {
    pub fn fetch_many(&self, requests: &[Request]) -> Vec<Result<Fetched, FetchError>> {
        let next = AtomicUsize::new(0);
        let results: Mutex<Vec<Option<Result<Fetched, FetchError>>>> =
            Mutex::new((0..requests.len()).map(|_| None).collect());
        let workers = self.concurrency.min(requests.len());
        thread::scope(|scope| {
            for _ in 0..workers {
                scope.spawn(|| loop {
                    let i = next.fetch_add(1, Ordering::Relaxed);
                    let Some(request) = requests.get(i) else { break };
                    let outcome = self.fetch(&request.url, request.sha256.as_deref(), &request.options);
                    results.lock().unwrap()[i] = Some(outcome);
                });
            }
        });
        results
            .into_inner()
            .unwrap()
            .into_iter()
            .map(|r| r.unwrap_or_else(|| Err(FetchError::failure("not processed"))))
            .collect()
    }
}
