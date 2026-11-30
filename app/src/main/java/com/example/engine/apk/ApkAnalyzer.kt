package com.example.engine.apk

import com.example.data.model.ApkInspectionReport
import com.example.data.model.ApkStrategy
import com.example.data.model.DexSummary
import com.example.data.model.ElfLibraryInfo
import com.example.data.model.ManifestSummary
import java.io.File

object ApkAnalyzer {

  fun analyzeExtractedApk(rootDir: File, hasSourceTree: Boolean = false): ApkInspectionReport {
    var manifest: ManifestSummary? = null
    val dexFiles = mutableListOf<DexSummary>()
    val nativeLibs = mutableListOf<ElfLibraryInfo>()
    var resourceCount = 0
    var assetCount = 0
    var hasResourcesArsc = false
    val signatures = mutableListOf<String>()
    val notes = mutableListOf<String>()

    rootDir.walkTopDown().forEach { file ->
      if (!file.isFile) return@forEach
      val rel = file.relativeTo(rootDir).path.replace('\\', '/')
      when {
        rel.equals("AndroidManifest.xml", ignoreCase = true) ||
          rel.endsWith("/AndroidManifest.xml", ignoreCase = true) -> {
          if (manifest == null) {
            val bytes = runCatching { file.readBytes() }.getOrNull()
            if (bytes != null) {
              manifest = BinaryXmlParser.parseManifest(bytes)
            }
          }
        }
        rel.endsWith(".dex", ignoreCase = true) -> {
          if (file.length() <= 32L * 1024L * 1024L) {
            val bytes = runCatching { file.readBytes() }.getOrNull()
            if (bytes != null) {
              DexInspector.inspect(rel, bytes)?.let { dexFiles.add(it) }
            }
          } else {
            notes.add("Skipped oversized DEX file ($rel) to protect mobile RAM.")
          }
        }
        rel.startsWith("lib/") && rel.endsWith(".so", ignoreCase = true) -> {
          if (file.length() <= 32L * 1024L * 1024L) {
            val bytes = runCatching { file.readBytes() }.getOrNull()
            if (bytes != null) {
              ElfInspector.inspect(rel, bytes)?.let { nativeLibs.add(it) }
            }
          } else {
            nativeLibs.add(
              ElfLibraryInfo(
                pathInApk = rel,
                abi = rel.substringAfter("lib/").substringBefore('/'),
                is64Bit = rel.contains("64"),
                isLittleEndian = true,
                machine = "Large ELF (>32MB header skipped)",
                sizeBytes = file.length(),
                jniSymbols = emptyList(),
                isAlreadyRust = false,
              )
            )
          }
        }
        rel == "resources.arsc" -> hasResourcesArsc = true
        rel.startsWith("res/") -> resourceCount++
        rel.startsWith("assets/") -> assetCount++
        rel.startsWith("META-INF/") &&
          (rel.endsWith(".SF") || rel.endsWith(".RSA") || rel.endsWith(".EC")) -> {
          signatures.add(rel)
        }
      }
    }

    val hasKotlin = dexFiles.any { it.hasKotlinMetadata }
    val hasJavaOrDex = dexFiles.isNotEmpty()
    val hasNative = nativeLibs.isNotEmpty()

    val originClassification =
      when {
        hasKotlin && hasNative -> "Mixed Kotlin + Native C/C++ Application"
        hasJavaOrDex && hasNative -> "Mixed Java + Native C/C++ Application"
        hasKotlin -> "Kotlin-Origin Android Application"
        hasJavaOrDex -> "Java-Origin Android Application"
        hasNative -> "Native C/C++ Android Application"
        else -> "Resource / Bundle Container"
      }

    val recommendedStrategy =
      when {
        hasSourceTree -> ApkStrategy.STRATEGY_A_SOURCE_AVAILABLE
        hasNative && !hasJavaOrDex -> ApkStrategy.STRATEGY_C_NATIVE_LIBRARY
        hasJavaOrDex -> ApkStrategy.STRATEGY_B_DEX_BASED
        else -> ApkStrategy.STRATEGY_D_RESOURCE_ONLY
      }

    if (!hasSourceTree && hasJavaOrDex) {
      notes.add(
        "DEX bytecode reconstruction generates documented Rust equivalents and JNI stubs; reconstructed output is not identical to original source."
      )
    }
    if (nativeLibs.any { it.isAlreadyRust }) {
      notes.add("One or more .so binaries already contain Rust runtime symbols.")
    }
    if (nativeLibs.any { it.jniSymbols.isNotEmpty() }) {
      notes.add(
        "Detected JNI Java_* entrypoints in native libraries; Strategy C will map these to Rust `#[no_mangle] pub extern \"system\"` bindings."
      )
    }
    if (hasResourcesArsc) {
      notes.add(
        "Compiled resources.arsc detected; resource IDs and non-compiled res/assets are preserved with original attribution."
      )
    }

    return ApkInspectionReport(
      manifest = manifest,
      dexFiles = dexFiles,
      nativeLibraries = nativeLibs,
      resourceFileCount = resourceCount,
      assetFileCount = assetCount,
      hasResourcesArsc = hasResourcesArsc,
      signatureFiles = signatures,
      originClassification = originClassification,
      recommendedStrategy = recommendedStrategy,
      compatibilityNotes = notes,
    )
  }
}
