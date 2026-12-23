pub mod gradle_cache;
pub mod network;
pub mod store;

use network::Network;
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

fn number(name: &str, value: &str) -> Result<Option<u64>, String> {
    if value.is_empty() {
        return Ok(None);
    }
    value.parse().map(Some).map_err(|_| format!("invalid {name} '{value}' in the request"))
}

fn parse_request(line: &str) -> Result<Request, String> {
    let fields: Vec<&str> = line.split('\t').collect();
    let field = |i: usize| fields.get(i).copied().unwrap_or("");
    let flags = field(3);
    if let Some(unknown) = flags.chars().find(|c| !matches!(c, 'r' | 'o')) {
        return Err(format!("unknown flag '{unknown}' in the request for {}", field(0)));
    }
    if !matches!(field(2), "" | "head") {
        return Err(format!("unknown operation '{}' in the request for {}", field(2), field(0)));
    }
    let auth = match (field(6).is_empty(), field(7).is_empty()) {
        (true, true) => None,
        (false, false) => Some((field(6).to_string(), field(7).to_string())),
        _ => return Err(format!("the request for {} has a header name or a header value, but not both", field(0))),
    };
    Ok(Request {
        url: field(0).to_string(),
        sha256: (!field(1).is_empty()).then(|| field(1).to_string()),
        options: Options {
            head: field(2) == "head",
            revalidate: flags.contains('r'),
            offline: flags.contains('o'),
            max_age: number("max age", field(4))?,
            missing_ttl: number("missing ttl", field(5))?.unwrap_or(0),
            auth,
        },
    })
}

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

#[no_mangle]
pub unsafe extern "C" fn nc_fetch_many(handle: *const Store, requests: *const c_char) -> *mut c_char {
    match catch_unwind(AssertUnwindSafe(|| {
        let (Some(store), Some(text)) = (handle.as_ref(), read_str(requests)) else {
            return null_mut();
        };
        let parsed: Vec<Result<Request, String>> = text
            .lines()
            .filter(|line| !line.is_empty())
            .map(parse_request)
            .collect();
        let valid: Vec<Request> = parsed.iter().filter_map(|r| r.as_ref().ok()).map(|r| Request {
            url: r.url.clone(),
            sha256: r.sha256.clone(),
            options: r.options.clone(),
        }).collect();
        let mut fetched = store.fetch_many(&valid).into_iter();
        let lines: Vec<String> = parsed
            .iter()
            .map(|request| match request {
                Err(message) => format!("err\t{}", single_line(message)),
                Ok(_) => match fetched.next().expect("one result per valid request") {
                    Ok(f) => format!(
                        "ok\t{}\t{}\t{}\t{}\t{}\t{}",
                        single_line(&f.path.display().to_string()),
                        f.size,
                        f.source.as_str(),
                        single_line(&f.meta.etag),
                        single_line(&f.meta.last_modified),
                        single_line(&f.meta.content_type)
                    ),
                    Err(e) if e.missing => format!("miss\t{}", single_line(&e.message)),
                    Err(e) => format!("err\t{}", single_line(&e.message)),
                },
            })
            .collect();
        into_c_string(lines.join("\n"))
    })) {
        Ok(response) => response,
        Err(payload) => into_c_string(format!("panic\t{}", single_line(&panic_message(payload.as_ref())))),
    }
}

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

#[no_mangle]
pub unsafe extern "C" fn nc_free_string(value: *mut c_char) {
    if !value.is_null() {
        drop(CString::from_raw(value));
    }
}
