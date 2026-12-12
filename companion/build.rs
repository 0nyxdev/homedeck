fn main() {
    let config = slint_build::CompilerConfiguration::new().with_style("fluent-dark".into());
    slint_build::compile_with_config("ui/app.slint", config).unwrap();
    // Explorer, the taskbar and the Start-with-Windows entry show the exe's own icon.
    let mut res = winresource::WindowsResource::new();
    res.set_icon("assets/icon.ico");
    // Code signing checks these: same product name and version as the release.
    println!("cargo:rerun-if-env-changed=HOMEDECK_VERSION");
    let version = std::env::var("HOMEDECK_VERSION").unwrap_or_else(|_| "dev".into());
    res.set("ProductName", "HomeDeck Companion").set("FileDescription", "HomeDeck Companion").set("ProductVersion", &version).set("FileVersion", &version);
    res.compile().unwrap();
}
