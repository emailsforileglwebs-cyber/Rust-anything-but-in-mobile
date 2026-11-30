package com.example.rust

/**
 * JNI bridge for the native `rust_anything_core` Rust crate located in `/rust-core/`.
 *
 * If the precompiled `librust_anything_core.so` is packaged in `jniLibs/<abi>/`, native calls
 * execute directly in compiled Rust via JNI. When running without NDK-compiled `.so` binaries,
 * [NativeLibraryStatus] truthfully reports the missing native binary and callers use the pure-JVM
 * transformation engine seamlessly.
 */
object NativeRustEngine {
  sealed interface NativeLibraryStatus {
    data class Loaded(val version: String) : NativeLibraryStatus

    data class NotLoaded(val reason: String) : NativeLibraryStatus
  }

  @Volatile private var cachedStatus: NativeLibraryStatus? = null

  fun probe(): NativeLibraryStatus {
    cachedStatus?.let {
      return it
    }
    val status =
      try {
        System.loadLibrary("rust_anything_core")
        val ver = nativeEngineVersion()
        NativeLibraryStatus.Loaded(ver)
      } catch (e: UnsatisfiedLinkError) {
        NativeLibraryStatus.NotLoaded(
          "librust_anything_core.so not bundled for device ABI (${e.message ?: "UnsatisfiedLinkError"}). Build rust-core with cargo-ndk to enable JNI acceleration."
        )
      } catch (t: Throwable) {
        NativeLibraryStatus.NotLoaded(t.message ?: "Native Rust JNI bridge unavailable.")
      }
    cachedStatus = status
    return status
  }

  external fun nativeEngineVersion(): String

  external fun nativeAnalyzeSnippet(languageCode: String, sourceCode: String): String

  external fun nativeLowerIrToRust(irJson: String): String
}
