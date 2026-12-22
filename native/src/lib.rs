pub mod store;

use std::any::Any;
use std::cell::RefCell;
use std::ffi::{c_char, CStr, CString};
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::path::Path;
use std::ptr::null_mut;
use std::time::Duration;
use store::{Options, Request, Store};

thread_local! {
    static LAST_ERROR: RefCell<String> = RefCell::new(String::new());
}

fn set_error(message: impl Into<String>) {
    LAST_ERROR.with(|slot| *slot.borrow_mut() = message.into());
}

fn panic_message(payload: &(dyn Any + Send)) -> String {
    if let Some(text) = payload.downcast_ref::<&str>() {
        (*text).to_string()
    } else if let Some(text) = payload.downcast_ref::<String>() {
        text.clone()
    } else {
        "unknown panic".to_string()
    }
}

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
            set_error("the cache directory is not valid UTF-8 text");
            return null_mut();
        };
        match Store::open(Path::new(root), concurrency as usize) {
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

#[no_mangle]
pub unsafe extern "C" fn nc_fetch_many(handle: *const Store, requests: *const c_char) -> *mut c_char {
    catch_unwind(AssertUnwindSafe(|| {
        let (Some(store), Some(text)) = (handle.as_ref(), read_str(requests)) else {
            return null_mut();
        };
        let parsed: Vec<Request> = text
            .lines()
            .filter(|line| !line.is_empty())
            .map(|line| {
                let (url, sha) = line.split_once('\t').unwrap_or((line, ""));
                Request {
                    url: url.to_string(),
                    sha256: (!sha.is_empty()).then(|| sha.to_string()),
                }
            })
            .collect();
        let lines: Vec<String> = store
            .fetch_many(&parsed)
            .into_iter()
            .map(|outcome| match outcome {
                Ok(f) => format!(
                    "ok\t{}\t{}\t{}\t{}\t{}\t{}",
                    single_line(&f.path.display().to_string()),
                    f.size,
                    u8::from(f.from_cache),
                    single_line(&f.meta.etag),
                    single_line(&f.meta.last_modified),
                    single_line(&f.meta.content_type)
                ),
                Err(e) if e.missing => format!("miss\t{}", single_line(&e.message)),
                Err(e) => format!("err\t{}", single_line(&e.message)),
            })
            .collect();
        into_c_string(lines.join("\n"))
    })) {
        Ok(response) => response,
        Err(payload) => into_c_string(format!("panic\t{}", single_line(&panic_message(payload.as_ref())))),
    }
}

#[no_mangle]
pub unsafe extern "C" fn nc_stats(handle: *const Store) -> *mut c_char {
    match handle.as_ref() {
        Some(store) => {
            let s = store.stats();
            into_c_string(format!("{}\t{}\t{}", s.hits, s.misses, s.bytes))
        }
        None => null_mut(),
    }
}

#[no_mangle]
pub unsafe extern "C" fn nc_free_string(value: *mut c_char) {
    if !value.is_null() {
        drop(CString::from_raw(value));
    }
}
