use super::hash::hex;
use super::Store;
use sha2::{Digest, Sha256};
use std::fs::{self, File};
use std::io::{Read, Write};
use std::path::Path;

impl Store {
    pub(super) fn place(source: &Path, object: &Path, hash: &str) -> std::io::Result<()> {
        let Err(error) = fs::rename(source, object) else { return Ok(()) };
        let _ = fs::remove_file(source);
        if Self::intact(object, hash) {
            Ok(())
        } else {
            Err(error)
        }
    }

    pub(super) fn intact(object: &Path, hash: &str) -> bool {
        let mut hasher = Sha256::new();
        File::open(object).and_then(|mut file| std::io::copy(&mut file, &mut hasher)).is_ok() && hex(&hasher.finalize()) == hash
    }

    pub(super) fn stream_to(path: &Path, mut reader: impl Read) -> std::io::Result<(String, u64)> {
        let mut file = File::create(path)?;
        let mut hasher = Sha256::new();
        let mut buffer = [0u8; 64 * 1024];
        let mut size = 0u64;
        loop {
            let n = reader.read(&mut buffer)?;
            if n == 0 {
                break;
            }
            hasher.update(&buffer[..n]);
            file.write_all(&buffer[..n])?;
            size += n as u64;
        }
        file.sync_all()?;
        Ok((hex(&hasher.finalize()), size))
    }
}
