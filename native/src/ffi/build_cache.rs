use super::error::{panic_message, set_error};
use super::strings::{into_c_string, read_str};
use crate::store::Store;
use std::ffi::c_char;
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::path::Path;
use std::ptr::null_mut;

#[no_mangle]
pub unsafe extern "C" fn nc_put(handle: *const Store, key: *const c_char, source: *const c_char) -> i32 {
    let outcome = catch_unwind(AssertUnwindSafe(|| match (handle.as_ref(), read_str(key), read_str(source)) {
        (Some(store), Some(key), Some(source)) => store.put(key, Path::new(source)).map(drop),
        _ => Err("invalid arguments".to_string()),
    }))
    .unwrap_or_else(|payload| Err(format!("internal error: {}", panic_message(payload.as_ref()))));
    match outcome {
        Ok(()) => 0,
        Err(message) => {
            set_error(message);
            -1
        }
    }
}

#[no_mangle]
pub unsafe extern "C" fn nc_get(handle: *const Store, key: *const c_char) -> *mut c_char {
    catch_unwind(AssertUnwindSafe(|| match (handle.as_ref(), read_str(key)) {
        (Some(store), Some(key)) => store.lookup(key).map_or(null_mut(), |path| into_c_string(path.display().to_string())),
        _ => null_mut(),
    }))
    .unwrap_or(null_mut())
}
