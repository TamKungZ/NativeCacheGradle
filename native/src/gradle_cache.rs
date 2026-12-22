use std::fs;
use std::path::{Path, PathBuf};
use std::time::{SystemTime, UNIX_EPOCH};

#[derive(Debug, PartialEq)]
pub struct ClearReport {
    pub path: PathBuf,
    pub files: u64,
    pub bytes: u64,
    pub removed: bool,
}

pub fn modules_cache(gradle_home: &Path) -> PathBuf {
    gradle_home.join("caches").join("modules-2")
}

fn measure(path: &Path) -> (u64, u64) {
    let mut files = 0;
    let mut bytes = 0;
    let Ok(entries) = fs::read_dir(path) else { return (0, 0) };
    for entry in entries.flatten() {
        let Ok(kind) = entry.file_type() else { continue };
        if kind.is_dir() {
            let (f, b) = measure(&entry.path());
            files += f;
            bytes += b;
        } else if let Ok(meta) = entry.metadata() {
            files += 1;
            bytes += meta.len();
        }
    }
    (files, bytes)
}

pub fn clear_modules_cache(gradle_home: &Path, apply: bool) -> Result<ClearReport, String> {
    let target = modules_cache(gradle_home);
    if !target.is_dir() {
        return Ok(ClearReport { path: target, files: 0, bytes: 0, removed: false });
    }
    let (files, bytes) = measure(&target);
    if !apply {
        return Ok(ClearReport { path: target, files, bytes, removed: false });
    }

    let seconds = SystemTime::now().duration_since(UNIX_EPOCH).map(|d| d.as_secs()).unwrap_or(0);
    let parked = target.with_file_name(format!("modules-2.cleared-{}-{}", std::process::id(), seconds));
    fs::rename(&target, &parked).map_err(|e| {
        format!(
            "cannot move {} aside, a Gradle daemon is probably still using it. Run `gradle --stop` and try again ({e})",
            target.display()
        )
    })?;
    fs::remove_dir_all(&parked).map_err(|e| format!("moved the cache to {} but could not delete it ({e})", parked.display()))?;
    Ok(ClearReport { path: target, files, bytes, removed: true })
}
