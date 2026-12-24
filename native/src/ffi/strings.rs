use std::ffi::{c_char, CStr, CString};
use std::ptr::null_mut;

pub(super) fn into_c_string(value: String) -> *mut c_char {
    CString::new(value.replace('\0', ""))
        .map(CString::into_raw)
        .unwrap_or(null_mut())
}

pub(super) unsafe fn read_str<'a>(ptr: *const c_char) -> Option<&'a str> {
    if ptr.is_null() {
        return None;
    }
    CStr::from_ptr(ptr).to_str().ok()
}

pub(super) fn single_line(message: &str) -> String {
    message.replace(['\t', '\n', '\r'], " ")
}

#[no_mangle]
pub unsafe extern "C" fn nc_free_string(value: *mut c_char) {
    if !value.is_null() {
        drop(CString::from_raw(value));
    }
}
