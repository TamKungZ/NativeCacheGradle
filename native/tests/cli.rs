use std::process::Command;

fn run(args: &[&str], home: &std::path::Path) -> (bool, String) {
    let out = Command::new(env!("CARGO_BIN_EXE_native-cache")).args(args).env("GRADLE_USER_HOME", home).output().unwrap();
    (out.status.success(), String::from_utf8_lossy(&out.stderr).into_owned())
}

#[test]
fn a_mistyped_clear_gradle_deletes_nothing() {
    let home = std::env::temp_dir().join(format!("native-cache-cli-{}", std::process::id()));
    let modules = home.join("caches/modules-2");
    std::fs::create_dir_all(&modules).unwrap();
    for args in [&["clear-gradle", "--yes", "--gradle-user-home"][..], &["clear-gradle", "--yes", "--dry-run"][..]] {
        let (success, error) = run(args, &home);
        assert!(!success, "{args:?} was accepted");
        assert!(error.contains("needs a value") || error.contains("unknown argument"), "{error}");
        assert!(modules.is_dir());
    }
}
