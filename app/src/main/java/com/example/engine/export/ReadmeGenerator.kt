package com.example.engine.export

import com.example.data.local.BuildRunEntity
import com.example.data.local.FileEntryEntity
import com.example.data.local.ProjectEntity
import com.example.data.model.ApkInspectionReport
import com.example.data.model.ApkStrategy
import com.example.data.model.DependencyMapping
import com.example.data.model.ProjectFormat
import com.example.data.model.SourceLanguage

object ReadmeGenerator {

  fun generateReadme(
    project: ProjectEntity,
    files: List<FileEntryEntity>,
    dependencies: List<DependencyMapping>,
    apkReport: ApkInspectionReport?,
    latestBuild: BuildRunEntity?,
    warnings: List<String>,
  ): String {
    val formatLabel =
      runCatching { ProjectFormat.valueOf(project.originalFormat).displayName }
        .getOrDefault(project.originalFormat)
    val langs =
      project.detectedLanguages
        .split(',')
        .filter { it.isNotBlank() }
        .mapNotNull { runCatching { SourceLanguage.valueOf(it).displayName }.getOrNull() }
        .joinToString(", ")
        .ifBlank { "Mixed / Binary" }
    val strategy =
      runCatching { ApkStrategy.valueOf(project.strategy) }.getOrDefault(ApkStrategy.NON_APK_SOURCE)

    val convertedCount = files.count { it.conversionStatus == "CONVERTED" }
    val aiCount = files.count { it.usedAi }
    val generatedModules = files.mapNotNull { it.rustTargetPath }.distinct().sorted()
    val crateName =
      project.name.lowercase().replace(Regex("[^a-z0-9_]"), "_").trim('_').ifBlank { "migrated_app" }

    return buildString {
      appendLine("# ${project.name}")
      appendLine()
      appendLine("> Migrated using **Rust Anything But in Mobile** (`Anything In. Rust Out.`)")
      appendLine("> **Created by:** emailsforileglwebs-cyber")
      appendLine()
      appendLine("## Overview")
      appendLine("- **Original Project Format:** $formatLabel")
      appendLine("- **Detected Languages:** $langs")
      appendLine("- **Original Build System:** ${project.buildSystem}")
      appendLine("- **Transformation Strategy:** ${strategy.code} — ${strategy.title}")
      appendLine("- **Estimated Complexity:** ${project.estimatedComplexity}")
      appendLine("- **Total Imported Files:** ${project.fileCount}")
      appendLine()
      appendLine("## Conversion Summary")
      appendLine("- **Modules Lowered to Rust:** $convertedCount / ${files.size}")
      appendLine("- **AI-Assisted Semantic Migrations:** $aiCount")
      appendLine("- **Architecture Summary:** ${project.architectureSummary}")
      appendLine()
      appendLine("## Rust Architecture & Generated Modules")
      appendLine("- `Cargo.toml` — Crate manifest (`cdylib` + `rlib` for Android JNI & library reuse)")
      appendLine("- `src/lib.rs` — Root module exports")
      appendLine("- `src/jni_bridge.rs` — Android JNI C-ABI bindings")
      generatedModules.forEach { mod -> appendLine("- `$mod`") }
      appendLine()
      appendLine("## Dependencies")
      if (dependencies.isEmpty()) {
        appendLine("No external manifest dependencies detected; core uses `anyhow`, `serde`, `serde_json`, and `jni`.")
      } else {
        appendLine("| Ecosystem | Original Dependency | Suggested Rust Crate | Version | Notes |")
        appendLine("|---|---|---|---|---|")
        dependencies.forEach { d ->
          appendLine(
            "| ${d.sourceEcosystem} | `${d.originalDependency}` | `${d.suggestedCrate}` | ${d.crateVersion} | ${d.notes} |"
          )
        }
      }
      appendLine()
      appendLine("## Build Instructions")
      appendLine("### Host Verification")
      appendLine("```bash")
      appendLine("cargo check")
      appendLine("cargo test")
      appendLine("```")
      appendLine()
      appendLine("### Android ARM64 NDK Cross-Compilation")
      appendLine("```bash")
      appendLine("rustup target add aarch64-linux-android armv7-linux-androideabi")
      appendLine("cargo install cargo-ndk")
      appendLine("cargo ndk -t arm64-v8a -o ./android-shell/app/src/main/jniLibs build --release")
      appendLine("```")
      appendLine()
      appendLine("## Android Integration")
      appendLine(
        "When building for Android, `android-shell/app/src/main/java/.../RustBridge.kt` loads `lib$crateName.so` via `System.loadLibrary(\"$crateName\")` and exposes JNI entrypoints from `src/jni_bridge.rs`."
      )
      if (apkReport != null) {
        appendLine()
        appendLine("### APK Inspection Metadata")
        appendLine("- **Original Package:** `${apkReport.manifest?.packageName ?: "unknown"}`")
        appendLine("- **Origin Classification:** ${apkReport.originClassification}")
        appendLine("- **DEX Files:** ${apkReport.dexFiles.size}")
        appendLine("- **Native Libraries:** ${apkReport.nativeLibraries.size}")
        appendLine("- **Preserved Resources:** ${apkReport.resourceFileCount} res files, ${apkReport.assetFileCount} assets")
      }
      appendLine()
      appendLine("## Known Limitations & Unsupported Functionality")
      appendLine("- Platform-specific UI frameworks (Jetpack Compose, XML views, UIKit) remain in the native shell; business logic is migrated to Rust.")
      appendLine("- Any `// TODO(manual-review)` or `todo!()` annotations indicate behaviors requiring developer verification before production deployment.")
      if (apkReport != null) {
        appendLine("- Reconstructed APK/DEX skeletons are derived from binary metadata and are **not identical** to original upstream source code.")
      }
      warnings.forEach { w -> appendLine("- $w") }
      appendLine()
      appendLine("## Testing & Build Results")
      if (latestBuild == null) {
        appendLine("No build run executed yet. Run `cargo test` or use the Build tab to verify.")
      } else {
        appendLine("- **Latest Status:** ${latestBuild.status} (Target: `${latestBuild.targetTriple}`, Profile: `${latestBuild.profile}`)")
        appendLine("- **Duration:** ${latestBuild.durationMs} ms")
        if (latestBuild.exitCode != null) {
          appendLine("- **Exit Code:** ${latestBuild.exitCode}")
        }
      }
      appendLine()
      appendLine("## Original Attribution & Credits")
      appendLine("- Original imported project attribution and license notices are preserved where present in the imported workspace.")
      appendLine("- Transformed with **Rust Anything But in Mobile** (`Anything In. Rust Out.`)")
      appendLine("- **Created by:** emailsforileglwebs-cyber")
    }
  }
}
