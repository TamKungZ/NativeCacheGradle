use super::Store;

pub(super) struct Slot<'a> {
    store: &'a Store,
    url: String,
}

impl Drop for Slot<'_> {
    fn drop(&mut self) {
        let mut set = self.store.inflight.lock().unwrap_or_else(|e| e.into_inner());
        set.remove(&self.url);
        self.store.inflight_done.notify_all();
    }
}

impl Store {
    pub(super) fn acquire(&self, url: &str) -> Slot<'_> {
        let mut set = self.inflight.lock().unwrap_or_else(|e| e.into_inner());
        while set.contains(url) {
            set = self.inflight_done.wait(set).unwrap_or_else(|e| e.into_inner());
        }
        set.insert(url.to_string());
        Slot { store: self, url: url.to_string() }
    }
}
