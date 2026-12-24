use super::strings::into_c_string;
use crate::store::Store;
use std::ffi::c_char;
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::ptr::null_mut;
use std::time::Duration;

#[no_mangle]
pub unsafe extern "C" fn nc_stats(handle: *const Store) -> *mut c_char {
    match handle.as_ref() {
        Some(store) => {
            let s = store.stats();
            into_c_string(format!("{}\t{}\t{}\t{}", s.hits, s.misses, s.bytes, s.revalidated))
        }
        None => null_mut(),
    }
}

#[no_mangle]
pub unsafe extern "C" fn nc_usage(handle: *const Store) -> *mut c_char {
    catch_unwind(AssertUnwindSafe(|| match handle.as_ref() {
        Some(store) => {
            let u = store.usage();
            into_c_string(format!("{}\t{}\t{}", u.entries, u.objects, u.bytes))
        }
        None => null_mut(),
    }))
    .unwrap_or(null_mut())
}

#[no_mangle]
pub unsafe extern "C" fn nc_prune(handle: *const Store, max_age_secs: u64, max_bytes: u64) -> *mut c_char {
    catch_unwind(AssertUnwindSafe(|| match handle.as_ref() {
        Some(store) => {
            let report = store.prune(
                (max_age_secs > 0).then(|| Duration::from_secs(max_age_secs)),
                (max_bytes > 0).then_some(max_bytes),
            );
            into_c_string(format!(
                "{}\t{}\t{}\t{}",
                report.entries_removed, report.objects_removed, report.bytes_freed, report.errors
            ))
        }
        None => null_mut(),
    }))
    .unwrap_or(null_mut())
}
