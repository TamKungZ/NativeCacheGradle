use crate::store::{Options, Request};

fn number(name: &str, value: &str) -> Result<Option<u64>, String> {
    if value.is_empty() {
        return Ok(None);
    }
    value.parse().map(Some).map_err(|_| format!("invalid {name} '{value}' in the request"))
}

pub(super) fn parse_request(line: &str) -> Result<Request, String> {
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
