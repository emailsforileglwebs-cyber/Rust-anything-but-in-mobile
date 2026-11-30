package com.example.engine.apk

import com.example.data.model.ApkInspectionReport
import com.example.data.model.ApkStrategy
import com.example.data.model.DexSummary
import com.example.data.model.ElfLibraryInfo
import com.example.data.model.ImportStage
import com.example.data.model.ManifestSummary
import java.io.File
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive

data class SelectiveApkStats(
  val largeApkMode: Boolean = false,
  val originalArchiveBytes: Long = 0L,
  val extractedWorkspaceBytes: Long = 0L,
  val skippedResourceCount: Int = 0,
  val skippedResourceBytes: Long = 0L,
  val skippedAssetCount: Int = 0,
  val skippedAssetBytes: Long = 0L,
  val skippedHasResourcesArsc: Boolean = false,
  val skippedSignatures: List<String> = emptyList(),
  val skippedHeavyEntryCount: Int = 0,
)

object ApkAnalyzer {

  private const val MAX_MANIFEST_BYTES = 8L * 1024L * 1024L

  suspend fun analyzeExtractedApk(
    rootDir: File,
    hasSourceTree: Boolean = false,
    selectiveStats: SelectiveApkStats? = null,
    onProgress: (ImportStage, Int, String) -> Unit = { _, _, _ -> },
  ): ApkInspectionReport {
    var manifest: ManifestSummary? = null
    val dexFilesToInspect = mutableListOf<Pair<String, File>>()
    val elfFilesToInspect = mutableListOf<Pair<String, File>>()
    val versionMetadataFiles = mutableListOf<Pair<String, File>>()
    var resourceCount = selectiveStats?.skippedResourceCount ?: 0
    var resourceBytes = selectiveStats?.skippedResourceBytes ?: 0L
    var assetCount = selectiveStats?.skippedAssetCount ?: 0
    var assetBytes = selectiveStats?.skippedAssetBytes ?: 0L
    var hasResourcesArsc = selectiveStats?.skippedHasResourcesArsc ?: false
    val signatures = (selectiveStats?.skippedSignatures ?: emptyList()).toMutableSet()
    val notes = mutableListOf<String>()
    var manifestFile: Pair<String, File>? = null
    var extractedBytes = 0L

    rootDir.walkTopDown().forEach { file ->
      coroutineContext.ensureActive()
      if (!file.isFile) return@forEach
      val len = file.length()
      extractedBytes += len
      val rel = file.relativeTo(rootDir).path.replace('\\', '/')
      when {
        rel.equals("AndroidManifest.xml", ignoreCase = true) ||
          rel.endsWith("/AndroidManifest.xml", ignoreCase = true) -> {
          if (manifestFile == null) manifestFile = rel to file
        }
        rel.endsWith(".dex", ignoreCase = true) -> {
          dexFilesToInspect.add(rel to file)
        }
        (rel.startsWith("lib/") || rel.contains("/lib/")) && rel.endsWith(".so", ignoreCase = true) -> {
          elfFilesToInspect.add(rel to file)
        }
        rel == "resources.arsc" || rel.endsWith("/resources.arsc") -> {
          hasResourcesArsc = true
        }
        rel.startsWith("res/") || rel.startsWith("r/") -> {
          resourceCount++
          resourceBytes += len
        }
        rel.startsWith("assets/") -> {
          assetCount++
          assetBytes += len
        }
        rel.startsWith("META-INF/") &&
          (rel.endsWith(".SF") ||
            rel.endsWith(".RSA") ||
            rel.endsWith(".EC") ||
            rel.endsWith(".DSA")) -> {
          signatures.add(rel)
        }
        rel.startsWith("META-INF/") &&
          (rel.endsWith(".version") || rel.startsWith("META-INF/services/")) -> {
          versionMetadataFiles.add(rel to file)
        }
      }
    }

    // 1. Inspect AndroidManifest.xml
    manifestFile?.let { (rel, file) ->
      onProgress(ImportStage.ANALYZING_MANIFEST, 15, rel)
      if (file.length() <= MAX_MANIFEST_BYTES) {
        val bytes = runCatching { file.readBytes() }.getOrNull()
        if (bytes != null) {
          manifest = BinaryXmlParser.parseManifest(bytes)
        }
      } else {
        notes.add("AndroidManifest.xml exceeded 8 MB bound ($rel); skipped full XML load.")
      }
    }

    // 2. Inspect ALL DEX files independently (supports multi-DEX & >32MB DEX via RandomAccessFile)
    val dexFiles = mutableListOf<DexSummary>()
    dexFilesToInspect.sortedBy { it.first }.forEachIndexed { idx, (rel, file) ->
      coroutineContext.ensureActive()
      val pct = 20 + (((idx + 1).toFloat() / maxOf(dexFilesToInspect.size, 1)) * 35f).toInt()
      onProgress(ImportStage.ANALYZING_DEX, pct, rel)
      DexInspector.inspectFile(rel, file)?.let { dexFiles.add(it) }
    }

    // 3. Inspect ALL Native ELF (.so) libraries independently via 32KB chunked stream
    val nativeLibs = mutableListOf<ElfLibraryInfo>()
    elfFilesToInspect.sortedBy { it.first }.forEachIndexed { idx, (rel, file) ->
      coroutineContext.ensureActive()
      val pct = 55 + (((idx + 1).toFloat() / maxOf(elfFilesToInspect.size, 1)) * 30f).toInt()
      onProgress(ImportStage.ANALYZING_ELF, pct, rel)
      ElfInspector.inspectFile(rel, file)?.let { nativeLibs.add(it) }
    }

    // 4. Detect genuine dependencies from META-INF/*.version, services, and DEX classes
    onProgress(ImportStage.ANALYZING_DEPS, 90, "Dependencies & ABI compatibility")
    val detectedDeps = linkedSetOf<String>()
    versionMetadataFiles.take(150).forEach { (rel, file) ->
      coroutineContext.ensureActive()
      if (rel.endsWith(".version") && file.length() <= 4096L) {
        val artifact = rel.substringAfter("META-INF/").removeSuffix(".version")
        val ver = runCatching { file.readText().trim() }.getOrDefault("")
        if (artifact.isNotBlank()) {
          detectedDeps.add(if (ver.isNotBlank()) "$artifact:$ver" else artifact)
        }
      } else if (rel.startsWith("META-INF/services/")) {
        val svc = rel.substringAfter("META-INF/services/")
        if (svc.isNotBlank()) detectedDeps.add("SPI: $svc")
      }
    }
    DexInspector.detectDependenciesFromDex(dexFiles).forEach { dep ->
      detectedDeps.add(dep.originalDependency)
    }

    val distinctAbis = nativeLibs.map { it.abi }.distinct().sorted()
    val has64BitAbi = distinctAbis.any { it.contains("64") }
    val abiSummary =
      when {
        distinctAbis.isEmpty() -> "Architecture-independent (pure DEX / no native .so)"
        has64BitAbi -> "ABIs: ${distinctAbis.joinToString(", ")} (64-bit compliant)"
        else -> "ABIs: ${distinctAbis.joinToString(", ")} (32-bit only; missing arm64-v8a)"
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

    if (selectiveStats?.largeApkMode == true) {
      notes.add(
        "Large APK Mode active: selective extraction inspected manifest, ${dexFiles.size} DEX file(s), and ${nativeLibs.size} ELF library/libraries while skipping ${selectiveStats.skippedHeavyEntryCount} heavy media/resource blobs."
      )
    }
    if (dexFiles.size > 1) {
      notes.add("Multi-DEX archive detected (${dexFiles.size} DEX files inspected independently).")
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

    onProgress(ImportStage.ANALYZING_DEPS, 100, "Inspection complete")

    return ApkInspectionReport(
      manifest = manifest,
      dexFiles = dexFiles,
      nativeLibraries = nativeLibs,
      resourceFileCount = resourceCount,
      assetFileCount = assetCount,
      hasResourcesArsc = hasResourcesArsc,
      signatureFiles = signatures.sorted(),
      originClassification = originClassification,
      recommendedStrategy = recommendedStrategy,
      compatibilityNotes = notes,
      largeApkMode = selectiveStats?.largeApkMode ?: false,
      originalArchiveBytes = selectiveStats?.originalArchiveBytes ?: 0L,
      extractedWorkspaceBytes = selectiveStats?.extractedWorkspaceBytes ?: extractedBytes,
      resourceTotalBytes = resourceBytes,
      assetTotalBytes = assetBytes,
      skippedHeavyEntryCount = selectiveStats?.skippedHeavyEntryCount ?: 0,
      abiCompatibilitySummary = abiSummary,
      detectedDependencies = detectedDeps.take(60),
    )
  }
}
