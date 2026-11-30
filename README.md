<p align="center">
  <img src="docs/assets/rust-anything-logo.png" alt="Rust Anything Logo" width="160" />
</p>

<h1 align="center">Rust Anything But in Mobile</h1>

<p align="center">
  <strong>Anything In. Rust Out.</strong><br/>
  A native Android software analysis, APK binary inspection, and multi-language Rust transformation platform.<br/>
  <em>Created by: emailsforileglwebs-cyber</em>
</p>

<p align="center">
  <img src="https://img.shields.io/badge/CI-Android%20APK%20Build%20%26%20Release-D97757?style=flat-square" alt="Android APK Build and Release" />
  <img src="https://img.shields.io/badge/Kotlin-Jetpack%20Compose%20M3-242424?style=flat-square" alt="Kotlin Jetpack Compose" />
  <img src="https://img.shields.io/badge/Target-Android%20SDK%2036-B85C43?style=flat-square" alt="Android SDK 36" />
</p>

---

## Overview

**Rust Anything** (`RUST ANYTHING`) brings structured software migration, APK binary inspection, intermediate representation (IR) lowering, Cargo project reconstruction, and hybrid Gemini-assisted refactoring directly to Android.

### Key Features
- **Universal SAF Project Importer:** Imports APKs, AABs, ZIP, TAR, TAR.GZ/GZIP, individual source files, and project folders via the Android Storage Access Framework with magic-byte/content identification and Zip-Slip path traversal protection.
- **Deep APK & Binary Inspector:** Pure-Kotlin parsers for Android Binary XML (`AndroidManifest.xml`), Dalvik `.dex` headers and class/string tables (`DexInspector`), and ELF32/ELF64 `.so` native libraries (`ElfInspector`), classifying apps into **Strategy A** (Source-Available), **Strategy B** (DEX Reconstruction), **Strategy C** (Native ELF Migration), or **Strategy D** (Resource Shell).
- **12-Stage Shared-IR Conversion Engine:** Modular language adapters for **Kotlin, Java, C, C++, Python, JavaScript, TypeScript, Go, Swift, C#, and Rust** lowering into a shared IR (`IrModule`) and generating Cargo workspaces (`Cargo.toml`, `src/lib.rs`, `src/jni_bridge.rs`, `#[cfg(test)]` tests, and Android Studio JNI shells).
- **Hybrid AI Intelligence:** Local-first deterministic parsing paired with Google Gemini orchestration via **Firebase AI Logic** (App Check authenticated) or an optional user-configured Gemini API key in Settings, complete with privacy consent dialogs and secret redaction.
- **Rust Toolchain & Static Verifier:** Live probing of `cargo`, `rustc`, `rustup` targets, `librust_anything_core.so` JNI status, device ABIs, memory/storage telemetry, real `ProcessBuilder` builds when a local toolchain is configured, and a built-in pure-Kotlin static Rust pre-flight verifier.
- **Automatic Documentation & Export:** Streams complete Rust + Android reconstruction workspaces with auto-generated `README.md` into `.zip` packages via SAF or the Android Share Sheet.

---

## Automated APK Build & GitHub Releases

This repository includes `.github/workflows/android-build-release.yml`, which automatically:
1. Runs `cargo test` on the companion [`rust-core/`](rust-core) crate.
2. Installs **JDK 21**, **Android SDK Platform `android-36.1`**, **Build-Tools `36.0.0`**, and **Gradle `9.3.1`** (no `gradlew` wrapper jar required).
3. Decodes `debug.keystore.base64` into `debug.keystore` and runs `gradle :app:testDebugUnitTest :app:assembleDebug :app:assembleRelease`.
4. Publishes a **GitHub Release** on pushes to `main`/`master`, `v*` tags, or manual workflow dispatch (`workflow_dispatch`) with:
   - `RustAnything-<tag>-release.apk`
   - `RustAnything-<tag>-debug.apk`
   - `SHA256SUMS.txt`

### Optional Production Release Signing Secrets
The workflow runs out-of-the-box using an ephemeral upload keystore if no secrets are configured. To sign releases with your own upload key, add these **Repository Secrets** in GitHub (**Settings → Secrets and variables → Actions**):
- `RELEASE_KEYSTORE_BASE64`: Base64-encoded `.jks` keystore containing key alias `upload`
- `STORE_PASSWORD`: Keystore password
- `KEY_PASSWORD`: Key password for alias `upload`

---

## Building Locally

### Android App
```bash
# Decode debug keystore if not already present
base64 -d debug.keystore.base64 > debug.keystore

# Run unit & Robolectric tests
gradle :app:testDebugUnitTest

# Build Debug & Release APKs
gradle :app:assembleDebug :app:assembleRelease
```

### Companion Native Rust JNI Library (`rust-core/`)
The Android app safely probes `librust_anything_core.so` at runtime and operates seamlessly via the Kotlin/JVM engine when NDK binaries are not bundled. To build and bundle the native Rust JNI library:

```bash
cd rust-core
cargo test
rustup target add aarch64-linux-android armv7-linux-androideabi x86_64-linux-android
cargo install cargo-ndk
cargo ndk -t arm64-v8a -t armeabi-v7a -o ../app/src/main/jniLibs build --release
```

---

## Credits
**Created by:** `emailsforileglwebs-cyber`
