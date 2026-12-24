pub struct Stats {
    pub hits: u64,
    pub misses: u64,
    pub bytes: u64,
    pub revalidated: u64,
}

#[derive(Default, Debug, PartialEq)]
pub struct PruneReport {
    pub entries_removed: u64,
    pub objects_removed: u64,
    pub bytes_freed: u64,
    pub errors: u64,
}

#[derive(Default, Debug, PartialEq)]
pub struct Usage {
    pub entries: u64,
    pub objects: u64,
    pub bytes: u64,
}
