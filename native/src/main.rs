use native_cache::gradle_cache;
use native_cache::store::Store;
use std::env;
use std::path::PathBuf;
use std::process::ExitCode;
use std::time::Duration;

const USAGE: &str = "usage:
  native-cache stats [--cache-dir DIR]
  native-cache prune [--cache-dir DIR] [--max-age-days N] [--max-size-mb N]
  native-cache clear-gradle [--gradle-user-home DIR] [--yes]

clear-gradle only reports what it would delete unless --yes is given.
Stop Gradle daemons first with `gradle --stop`.";

fn check_args(args: &[String], valued: &[&str], switches: &[&str]) -> Result<(), String> {
    let mut rest = args.iter().skip(1);
    while let Some(arg) = rest.next() {
        if valued.contains(&arg.as_str()) {
            match rest.next() {
                Some(value) if !value.starts_with("--") && !value.is_empty() => {}
                _ => return Err(format!("{arg} needs a value")),
            }
        } else if !switches.contains(&arg.as_str()) {
            return Err(format!("unknown argument '{arg}'\n{USAGE}"));
        }
    }
    Ok(())
}

fn flag(args: &[String], name: &str) -> Option<String> {
    args.iter().position(|a| a == name).and_then(|i| args.get(i + 1)).cloned()
}

fn home() -> Option<PathBuf> {
    env::var_os("HOME").or_else(|| env::var_os("USERPROFILE")).map(PathBuf::from)
}

fn cache_dir(args: &[String]) -> Result<PathBuf, String> {
    if let Some(dir) = flag(args, "--cache-dir").or_else(|| env::var("NATIVE_CACHE_DIR").ok()) {
        return Ok(PathBuf::from(dir));
    }
    home().map(|h| h.join(".native-cache")).ok_or_else(|| "cannot find the home directory, pass --cache-dir".to_string())
}

fn gradle_home(args: &[String]) -> Result<PathBuf, String> {
    if let Some(dir) = flag(args, "--gradle-user-home").or_else(|| env::var("GRADLE_USER_HOME").ok()) {
        return Ok(PathBuf::from(dir));
    }
    home().map(|h| h.join(".gradle")).ok_or_else(|| "cannot find the home directory, pass --gradle-user-home".to_string())
}

fn human(bytes: u64) -> String {
    const UNITS: [&str; 4] = ["B", "KB", "MB", "GB"];
    let mut value = bytes as f64;
    let mut unit = 0;
    while value >= 1024.0 && unit < UNITS.len() - 1 {
        value /= 1024.0;
        unit += 1;
    }
    format!("{value:.1} {}", UNITS[unit])
}

fn run(args: &[String]) -> Result<(), String> {
    match args.first().map(String::as_str) {
        Some("stats") => {
            check_args(args, &["--cache-dir"], &[])?;
            let dir = cache_dir(args)?;
            let store = Store::open(&dir, 1).map_err(|e| format!("cannot open {}: {e}", dir.display()))?;
            let usage = store.usage();
            println!("cache:   {}", dir.display());
            println!("entries: {}", usage.entries);
            println!("objects: {}", usage.objects);
            println!("size:    {}", human(usage.bytes));
            Ok(())
        }
        Some("prune") => {
            check_args(args, &["--cache-dir", "--max-age-days", "--max-size-mb"], &[])?;
            let days: Option<u64> = flag(args, "--max-age-days").map(|v| v.parse().map_err(|_| "--max-age-days needs a number".to_string())).transpose()?;
            let megabytes: Option<u64> = flag(args, "--max-size-mb").map(|v| v.parse().map_err(|_| "--max-size-mb needs a number".to_string())).transpose()?;
            if days.is_none() && megabytes.is_none() {
                return Err("give --max-age-days and/or --max-size-mb".to_string());
            }
            let dir = cache_dir(args)?;
            let store = Store::open(&dir, 1).map_err(|e| format!("cannot open {}: {e}", dir.display()))?;
            let report = store.prune(
                days.map(|d| Duration::from_secs(d.saturating_mul(86_400))),
                megabytes.map(|m| m.saturating_mul(1024 * 1024)),
            );
            println!(
                "removed {} entries and {} objects, freed {}",
                report.entries_removed,
                report.objects_removed,
                human(report.bytes_freed)
            );
            if report.errors > 0 {
                return Err(format!("{} cache files could not be removed", report.errors));
            }
            Ok(())
        }
        Some("clear-gradle") => {
            check_args(args, &["--gradle-user-home"], &["--yes"])?;
            let home = gradle_home(args)?;
            let apply = args.iter().any(|a| a == "--yes");
            let report = gradle_cache::clear_modules_cache(&home, apply)?;
            if report.files == 0 && !report.removed {
                println!("nothing to clear at {}", report.path.display());
            } else if report.removed {
                println!("removed {} ({} files, {})", report.path.display(), report.files, human(report.bytes));
            } else {
                println!("would remove {} ({} files, {})", report.path.display(), report.files, human(report.bytes));
                println!("run `gradle --stop`, then repeat with --yes");
            }
            Ok(())
        }
        _ => Err(USAGE.to_string()),
    }
}

fn main() -> ExitCode {
    let args: Vec<String> = env::args().skip(1).collect();
    match run(&args) {
        Ok(()) => ExitCode::SUCCESS,
        Err(message) => {
            eprintln!("{message}");
            ExitCode::FAILURE
        }
    }
}
