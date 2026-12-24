use super::error::panic_message;
use super::protocol::parse_request;
use super::strings::{into_c_string, read_str, single_line};
use crate::store::{Request, Store};
use std::ffi::c_char;
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::ptr::null_mut;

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
