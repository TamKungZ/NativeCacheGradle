pub mod store;

use std::ffi::{c_char, CStr, CString};
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::path::Path;
use std::ptr::null_mut;
use store::{Request, Store};

fn into_c_string(value: String) -> *mut c_char {
    CString::new(value.replace('\0', ""))
        .map(CString::into_raw)
        .unwrap_or(null_mut())
}

unsafe fn read_str<'a>(ptr: *const c_char) -> Option<&'a str> {
    if ptr.is_null() {
        return None;
    }
    CStr::from_ptr(ptr).to_str().ok()
}

fn single_line(message: &str) -> String {
    message.replace(['\t', '\n', '\r'], " ")
}

#[no_mangle]
pub unsafe extern "C" fn nc_open(root: *const c_char, concurrency: u32) -> *mut Store {
    catch_unwind(AssertUnwindSafe(|| {
        let Some(root) = read_str(root) else {
            return null_mut();
        };
        match Store::open(Path::new(root), concurrency as usize) {
            Ok(store) => Box::into_raw(Box::new(store)),
            Err(_) => null_mut(),
        }
    }))
    .unwrap_or(null_mut())
}

#[no_mangle]
pub unsafe extern "C" fn nc_close(handle: *mut Store) {
    if !handle.is_null() {
        drop(Box::from_raw(handle));
    }
}

#[no_mangle]
pub unsafe extern "C" fn nc_free_string(value: *mut c_char) {
    if !value.is_null() {
        drop(CString::from_raw(value));
    }
}
