# Building from source

[Back to the README](../README.md)

## Android

Initialize submodules before building:

```bash
git submodule update --init --recursive
```

Open the project root in Android Studio, or build it on Windows with:

```powershell
.\gradlew.bat assembleDebug
```

On macOS or Linux:

```bash
./gradlew assembleDebug
```

The build downloads the pinned AndroidLibXrayLite AAR, builds the native submodules, and produces an APK for 64-bit ARM phones.

Debug builds carry the application id `org.asterisk.zcc.ang.debug` and a DEV-badged launcher icon (`app/src/debug/res`), so a debug build installs alongside a release build.

The keep-alive daemon in `rust_keepalive` is compiled as part of the build, so you also need [Rust](https://rustup.rs). The right version installs itself.

Release builds (`assembleRelease`) come out unsigned. Sign them with your own key before you install or share them.

The Android NDK version is pinned by `ProjectConfig.NDK_VERSION` in [`buildSrc/src/main/kotlin/BuildConfig.kt`](../buildSrc/src/main/kotlin/BuildConfig.kt). Install that version through SDK Manager.

## Windows, macOS and Linux

`desktop/` is a VLESS client for Windows, macOS and Linux. It shares the server, link and Xray config code with the Android app and runs the official Xray program. While connected it changes the computer's proxy setting, so apps that ignore that setting are not covered.

```sh
./gradlew :desktop:test :desktop:stage
pip install -r desktop/packaging/requirements.txt
python3 desktop/packaging/package.py --mac-signer /path/to/rcodesign
```

`package.py` needs `jlink` from JDK 25 and `dpkg-deb`, and builds the downloads for every system in `desktop/build/downloads`. Mac builds also need [rcodesign](https://github.com/indygreg/apple-platform-rs/releases). The downloads are not signed by a registered developer, so Windows and macOS warn when they are first opened.

## Website

The website is in `website`. Texts for every language are in `texts.json`. To see it on your computer, build it into a new folder and open `index.html`:

```bash
python3 website/build.py site-preview
```

Changes on `main` are published automatically.
