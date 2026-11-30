# Rust Anything But in Mobile (`RUST ANYTHING`)

> **Tagline:** Anything In. Rust Out.  
> **Created by:** emailsforileglwebs-cyber

A native Android software analysis, APK binary inspection, and multi-language Rust transformation platform built with Kotlin, Jetpack Compose (Material 3 Expressive), Room, DataStore, Firebase AI Logic, and an optional Rust NDK/JNI engine (`rust-core`).

## Features
- **Universal SAF Project Importer:** Imports APKs, AABs, ZIP, TAR, TAR.GZ/GZIP, individual source files, and directory trees via Android Storage Access Framework with magic-byte + content inspection and Zip-Slip path traversal protection.
- **Deep APK & Binary Inspector:** Pure-Kotlin parsers for Android Binary XML (`AndroidManifest.xml`), Dalvik `.dex` headers & class/string tables (`DexInspector`), and ELF32/ELF64 `.so` shared libraries (`ElfInspector`), classifying projects into Strategies A, B, C, or D.
- **12-Stage Shared-IR Conversion Engine:** Modular language adapters (Kotlin, Java, C, C++, Python, JavaScript, TypeScript, Go, Swift, C#, Rust) lowering into a shared IR and generating Cargo crates (`Cargo.toml`, `src/lib.rs`, `src/jni_bridge.rs`, unit tests, and Android Studio JNI shell).
- **Hybrid AI Intelligence:** Local-first deterministic parsing paired with configurable Gemini orchestration (built-in Firebase AI Logic with App Check, or optional user-supplied Gemini REST key) with privacy confirmation and secret redaction.
- **Rust Toolchain & Build System:** Live probing of `cargo`, `rustc`, `rustup`, Android targets, device ABIs, memory/storage telemetry, real `ProcessBuilder` execution when available, and a pure-Kotlin Static Rust & Cargo Pre-Flight Verifier when no host toolchain is installed on the Android device.
- **Automatic Documentation & Export:** Streams complete Cargo + Android reconstruction workspaces with auto-generated `README.md` into `.zip` files via SAF or Android Share Sheet.

## Building the Android App
```bash
gradle :app:assembleDebug
gradle :app:testDebugUnitTest
```

## Optional: Cross-Compiling the Native Rust JNI Core (`rust-core/`)
The Android app safely probes `librust_anything_core.so` at runtime and operates seamlessly with the Kotlin/JVM engine when NDK binaries are not bundled. To build and bundle the native Rust JNI library:

```bash
cd rust-core
cargo test
rustup target add aarch64-linux-android armv7-linux-androideabi x86_64-linux-android
cargo install cargo-ndk
cargo ndk -t arm64-v8a -t armeabi-v7a -o ../app/src/main/jniLibs build --release
```
