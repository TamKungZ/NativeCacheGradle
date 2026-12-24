use super::error::{panic_message, set_error, LAST_ERROR};
use super::strings::{into_c_string, read_str};
use crate::network::Network;
use crate::store::Store;
use std::ffi::c_char;
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::path::Path;
use std::ptr::null_mut;

#[no_mangle]
pub unsafe extern "C" fn nc_open(root: *const c_char, concurrency: u32) -> *mut Store {
    nc_open_with(root, concurrency, std::ptr::null())
}

#[no_mangle]
pub unsafe extern "C" fn nc_open_with(root: *const c_char, concurrency: u32, network: *const c_char) -> *mut Store {
    match catch_unwind(AssertUnwindSafe(|| {
        let Some(root) = read_str(root) else {
            set_error("the cache directory is not valid UTF-8 text");
            return null_mut();
        };
        let network = match read_str(network).map(Network::parse).transpose() {
            Ok(network) => network.unwrap_or_default(),
            Err(message) => {
                set_error(message);
                return null_mut();
            }
        };
        match Store::open_with(Path::new(root), concurrency as usize, &network) {
            Ok(store) => Box::into_raw(Box::new(store)),
            Err(e) => {
                set_error(format!("cannot open the cache directory {root}: {e}"));
                null_mut()
            }
        }
    })) {
        Ok(handle) => handle,
        Err(payload) => {
            set_error(format!("internal error: {}", panic_message(payload.as_ref())));
            null_mut()
        }
    }
}

#[no_mangle]
pub extern "C" fn nc_last_error() -> *mut c_char {
    let message = LAST_ERROR.with(|slot| slot.borrow().clone());
    if message.is_empty() {
        null_mut()
    } else {
        into_c_string(message)
    }
}

#[no_mangle]
pub unsafe extern "C" fn nc_close(handle: *mut Store) {
    if !handle.is_null() {
        drop(Box::from_raw(handle));
    }
}
