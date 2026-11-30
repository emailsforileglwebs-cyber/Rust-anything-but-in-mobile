package com.example.engine.importer

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import com.example.data.local.FileEntryEntity
import com.example.data.local.ProjectEntity
import com.example.data.model.ApkInspectionReport
import com.example.data.model.ApkStrategy
import com.example.data.model.ConversionComplexity
import com.example.data.model.DependencyMapping
import com.example.data.model.ProjectFormat
import com.example.data.model.SourceLanguage
import com.example.engine.apk.ApkAnalyzer
import com.example.engine.converter.DependencyMapper
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

data class ImportedProjectBundle(
  val project: ProjectEntity,
  val files: List<FileEntryEntity>,
  val dependencies: List<DependencyMapping>,
  val warnings: List<String>,
  val apkReport: ApkInspectionReport?,
)

class UniversalImporter(private val context: Context) {

  suspend fun importFromUris(
    uris: List<Uri>,
    onProgress: (String) -> Unit = {},
  ): ImportedProjectBundle =
    withContext(Dispatchers.IO) {
      require(uris.isNotEmpty()) { "No files selected for import." }
      val projectId = UUID.randomUUID().toString()
      val workspacesRoot = File(context.filesDir, "workspaces").apply { mkdirs() }
      val projectRoot = File(workspacesRoot, projectId)
      val sourceDir = File(projectRoot, "original").apply { mkdirs() }
      val rustDir = File(projectRoot, "rust_out").apply { mkdirs() }

      ArchiveExtractor.checkStorageAvailable(projectRoot, 24L * 1024L * 1024L)

      val warnings = mutableListOf<String>()
      var inferredName = ""
      var detectedFormat = ProjectFormat.SINGLE_FILE

      if (uris.size == 1) {
        val uri = uris.first()
        val displayName = resolveDisplayName(uri) ?: "imported_project"
        inferredName = displayName.substringBeforeLast('.').ifBlank { displayName }
        onProgress("Inspecting $displayName...")

        val header = readHeaderBytes(uri)
        val sig = FileIdentifier.sniffSignature(header)
        val lower = displayName.lowercase()

        when {
          sig == FileIdentifier.ContainerSignature.ZIP_ARCHIVE ||
            lower.endsWith(".apk") ||
            lower.endsWith(".aab") ||
            lower.endsWith(".zip") ||
            lower.endsWith(".jar") -> {
            detectedFormat =
              when {
                lower.endsWith(".apk") -> ProjectFormat.APK
                lower.endsWith(".aab") -> ProjectFormat.AAB
                else -> ProjectFormat.ARCHIVE_ZIP
              }
            onProgress("Streaming extraction of $displayName...")
            context.contentResolver.openInputStream(uri)?.use { stream ->
              val report =
                ArchiveExtractor.extractZipStream(stream, sourceDir) { count, entryName ->
                  onProgress("Extracted $count entries ($entryName)...")
                }
              warnings.addAll(report.rejectedEntries)
            } ?: throw IllegalStateException("Unable to open input stream for $displayName")
          }
          sig == FileIdentifier.ContainerSignature.GZIP_ARCHIVE ||
            lower.endsWith(".tar.gz") ||
            lower.endsWith(".tgz") ||
            lower.endsWith(".gz") -> {
            val isTarGz = lower.endsWith(".tar.gz") || lower.endsWith(".tgz")
            detectedFormat = if (isTarGz) ProjectFormat.ARCHIVE_TGZ else ProjectFormat.SINGLE_FILE
            onProgress("Streaming GZIP decompression...")
            context.contentResolver.openInputStream(uri)?.use { stream ->
              val report =
                if (isTarGz) {
                  ArchiveExtractor.extractTarStream(stream, sourceDir, gzipped = true) { c, n ->
                    onProgress("Extracted $c TAR entries ($n)...")
                  }
                } else {
                  ArchiveExtractor.extractSingleGzip(
                    stream,
                    sourceDir,
                    displayName.removeSuffix(".gz").ifBlank { "decompressed_file" },
                  )
                }
              warnings.addAll(report.rejectedEntries)
            } ?: throw IllegalStateException("Unable to read GZIP stream for $displayName")
          }
          sig == FileIdentifier.ContainerSignature.TAR_ARCHIVE || lower.endsWith(".tar") -> {
            detectedFormat = ProjectFormat.ARCHIVE_TAR
            onProgress("Streaming TAR archive extraction...")
            context.contentResolver.openInputStream(uri)?.use { stream ->
              val report =
                ArchiveExtractor.extractTarStream(stream, sourceDir, gzipped = false) { c, n ->
                  onProgress("Extracted $c TAR entries ($n)...")
                }
              warnings.addAll(report.rejectedEntries)
            } ?: throw IllegalStateException("Unable to read TAR stream for $displayName")
          }
          else -> {
            detectedFormat = ProjectFormat.SINGLE_FILE
            copyUriToFile(uri, ArchiveExtractor.resolveSafeChild(sourceDir, displayName))
          }
        }
      } else {
        detectedFormat = ProjectFormat.MIXED_PROJECT
        inferredName = "Imported_${uris.size}_Files"
        uris.forEachIndexed { idx, uri ->
          coroutineContext.ensureActive()
          val name = resolveDisplayName(uri) ?: "file_$idx"
          onProgress("Copying $name (${idx + 1}/${uris.size})...")
          copyUriToFile(uri, ArchiveExtractor.resolveSafeChild(sourceDir, name))
        }
      }

      finalizeImportAnalysis(
        projectId = projectId,
        projectName = inferredName,
        initialFormat = detectedFormat,
        sourceDir = sourceDir,
        rustDir = rustDir,
        initialWarnings = warnings,
        onProgress = onProgress,
      )
    }

  suspend fun importFromTreeUri(
    treeUri: Uri,
    onProgress: (String) -> Unit = {},
  ): ImportedProjectBundle =
    withContext(Dispatchers.IO) {
      val projectId = UUID.randomUUID().toString()
      val workspacesRoot = File(context.filesDir, "workspaces").apply { mkdirs() }
      val projectRoot = File(workspacesRoot, projectId)
      val sourceDir = File(projectRoot, "original").apply { mkdirs() }
      val rustDir = File(projectRoot, "rust_out").apply { mkdirs() }

      ArchiveExtractor.checkStorageAvailable(projectRoot, 24L * 1024L * 1024L)

      val docId = DocumentsContract.getTreeDocumentId(treeUri)
      val folderName = docId.substringAfterLast('/').substringAfterLast(':').ifBlank { "FolderProject" }
      onProgress("Scanning directory tree $folderName...")

      val warnings = mutableListOf<String>()
      var copiedCount = 0

      fun traverseTree(parentDocId: String, relativePrefix: String) {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val projection =
          arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
          )
        context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
          val idCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
          val nameCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
          val mimeCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
          while (cursor.moveToNext()) {
            if (copiedCount >= 5000) {
              warnings.add("Directory import capped at 5,000 files for mobile responsiveness.")
              break
            }
            val childId = cursor.getString(idCol)
            val childName = cursor.getString(nameCol) ?: "unknown"
            val mime = cursor.getString(mimeCol) ?: ""
            // Skip heavyweight build/VCS caches automatically
            if (
              childName in setOf(".git", ".gradle", "build", "target", "node_modules", "__pycache__")
            ) {
              continue
            }
            val relPath = if (relativePrefix.isEmpty()) childName else "$relativePrefix/$childName"
            if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
              traverseTree(childId, relPath)
            } else {
              val childUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, childId)
              val destFile =
                try {
                  ArchiveExtractor.resolveSafeChild(sourceDir, relPath)
                } catch (se: SecurityException) {
                  warnings.add(se.message ?: "Skipped unsafe path $relPath")
                  continue
                }
              destFile.parentFile?.mkdirs()
              copyUriToFile(childUri, destFile)
              copiedCount++
              if (copiedCount % 25 == 0) {
                onProgress("Imported $copiedCount files ($relPath)...")
              }
            }
          }
        }
      }

      traverseTree(docId, "")

      finalizeImportAnalysis(
        projectId = projectId,
        projectName = folderName,
        initialFormat = ProjectFormat.SOURCE_DIRECTORY,
        sourceDir = sourceDir,
        rustDir = rustDir,
        initialWarnings = warnings,
        onProgress = onProgress,
      )
    }

  private suspend fun finalizeImportAnalysis(
    projectId: String,
    projectName: String,
    initialFormat: ProjectFormat,
    sourceDir: File,
    rustDir: File,
    initialWarnings: MutableList<String>,
    onProgress: (String) -> Unit,
  ): ImportedProjectBundle {
    onProgress("Identifying files by signature and content...")
    val fileEntries = mutableListOf<FileEntryEntity>()
    val languageCounts = mutableMapOf<SourceLanguage, Int>()
    var totalBytes = 0L
    val relPaths = mutableListOf<String>()

    sourceDir.walkTopDown().forEach { file ->
      coroutineContext.ensureActive()
      if (!file.isFile) return@forEach
      val rel = file.relativeTo(sourceDir).path.replace('\\', '/')
      relPaths.add(rel)
      totalBytes += file.length()
      val (lang, isBinary) = FileIdentifier.identifyFile(file, rel)
      languageCounts[lang] = (languageCounts[lang] ?: 0) + 1

      fileEntries.add(
        FileEntryEntity(
          projectId = projectId,
          relativePath = rel,
          rustTargetPath = null,
          detectedLanguage = lang.name,
          sizeBytes = file.length(),
          isBinary = isBinary,
          conversionStatus = "PENDING",
          irSummary = null,
          conversionNotes = null,
          usedAi = false,
        )
      )
    }

    onProgress("Analyzing dependencies & build system...")
    val (buildSystem, dependencies) = DependencyMapper.analyzeProjectDependencies(sourceDir)

    val hasManifest = relPaths.any { it.endsWith("AndroidManifest.xml", ignoreCase = true) }
    val hasDex = relPaths.any { it.endsWith(".dex", ignoreCase = true) }
    val hasSource =
      languageCounts.keys.any {
        it in
          setOf(
            SourceLanguage.KOTLIN,
            SourceLanguage.JAVA,
            SourceLanguage.C,
            SourceLanguage.CPP,
            SourceLanguage.PYTHON,
            SourceLanguage.JAVASCRIPT,
            SourceLanguage.TYPESCRIPT,
            SourceLanguage.GO,
            SourceLanguage.SWIFT,
            SourceLanguage.CSHARP,
          )
      }

    val isApkOrAab =
      initialFormat == ProjectFormat.APK ||
        initialFormat == ProjectFormat.AAB ||
        (hasDex && hasManifest)

    val resolvedFormat =
      when {
        initialFormat == ProjectFormat.APK || initialFormat == ProjectFormat.AAB -> initialFormat
        hasDex && hasManifest -> ProjectFormat.APK
        buildSystem.contains("Gradle") && hasManifest -> ProjectFormat.ANDROID_STUDIO
        buildSystem.contains("Cargo") -> ProjectFormat.CARGO_RUST
        initialFormat == ProjectFormat.SINGLE_FILE -> ProjectFormat.SINGLE_FILE
        else -> initialFormat
      }

    var apkReport: ApkInspectionReport? = null
    if (isApkOrAab) {
      onProgress("Inspecting APK manifest, DEX tables, and native ELF libraries...")
      apkReport = ApkAnalyzer.analyzeExtractedApk(sourceDir, hasSourceTree = hasSource)
      initialWarnings.addAll(apkReport.compatibilityNotes)
    }

    val strategy = apkReport?.recommendedStrategy ?: ApkStrategy.NON_APK_SOURCE

    if (buildSystem.contains("Gradle") || buildSystem.contains("npm") || buildSystem.contains("CMake")) {
      initialWarnings.add(
        "Untrusted project security policy: imported build scripts are never auto-executed without explicit user approval."
      )
    }
    if (fileEntries.any { it.relativePath.endsWith(".env") || it.relativePath.endsWith(".keystore") }) {
      initialWarnings.add(
        "Sensitive files (.env / .keystore) detected in import; excluded from cloud AI context by default."
      )
    }

    val primaryLangs =
      languageCounts.entries
        .filter { it.key != SourceLanguage.RESOURCE && it.key != SourceLanguage.UNKNOWN }
        .sortedByDescending { it.value }
        .map { it.key }
        .ifEmpty { languageCounts.keys.toList() }

    val complexity =
      when {
        isApkOrAab && !hasSource -> ConversionComplexity.VERY_HIGH
        fileEntries.size > 120 || dependencies.size > 15 -> ConversionComplexity.HIGH
        fileEntries.size > 20 || primaryLangs.size > 2 -> ConversionComplexity.MODERATE
        else -> ConversionComplexity.LOW
      }

    val archSummary =
      when {
        apkReport != null ->
          "${apkReport.originClassification} | ${apkReport.dexFiles.size} DEX, ${apkReport.nativeLibraries.size} .so libs, ${apkReport.resourceFileCount} resources"
        buildSystem.contains("Gradle") -> "Android / JVM Gradle Project ($buildSystem)"
        buildSystem.contains("Cargo") -> "Existing Rust / Cargo Workspace"
        else ->
          "Multi-module ${primaryLangs.firstOrNull()?.displayName ?: "Source"} Project ($buildSystem)"
      }

    val now = System.currentTimeMillis()
    val entity =
      ProjectEntity(
        id = projectId,
        name = projectName.ifBlank { "Untitled_Import" },
        originalFormat = resolvedFormat.name,
        detectedLanguages = primaryLangs.joinToString(",") { it.name },
        fileCount = fileEntries.size,
        totalBytes = totalBytes,
        buildSystem = buildSystem,
        estimatedComplexity = complexity.name,
        strategy = strategy.name,
        sourceRootPath = sourceDir.absolutePath,
        rustOutputPath = rustDir.absolutePath,
        architectureSummary = archSummary,
        directoryTreePreview = buildDirectoryTreePreview(relPaths),
        dependenciesJson = encodeDependenciesJson(dependencies),
        warningsJson = JSONArray(initialWarnings.distinct()).toString(),
        apkReportJson = apkReport?.let { encodeApkReportJson(it) },
        status = "ANALYZED",
        isArchived = false,
        createdAt = now,
        updatedAt = now,
      )

    return ImportedProjectBundle(
      project = entity,
      files = fileEntries,
      dependencies = dependencies,
      warnings = initialWarnings.distinct(),
      apkReport = apkReport,
    )
  }

  private fun buildDirectoryTreePreview(paths: List<String>): String {
    return paths.sorted().take(80).joinToString("\n")
  }

  private fun readHeaderBytes(uri: Uri): ByteArray {
    return runCatching {
        context.contentResolver.openInputStream(uri)?.use { stream ->
          val buf = ByteArray(512)
          val n = BufferedInputStream(stream).read(buf)
          if (n > 0) buf.copyOf(n) else ByteArray(0)
        } ?: ByteArray(0)
      }
      .getOrDefault(ByteArray(0))
  }

  private fun copyUriToFile(uri: Uri, dest: File) {
    dest.parentFile?.mkdirs()
    val buf = ByteArray(16 * 1024)
    context.contentResolver.openInputStream(uri)?.use { input ->
      FileOutputStream(dest).use { output ->
        while (true) {
          val n = input.read(buf)
          if (n <= 0) break
          output.write(buf, 0, n)
        }
      }
    }
  }

  private fun resolveDisplayName(uri: Uri): String? {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
      cursor ->
      if (cursor.moveToFirst()) {
        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (idx >= 0) return cursor.getString(idx)
      }
    }
    return uri.lastPathSegment?.substringAfterLast('/')
  }

  companion object {
    fun encodeDependenciesJson(deps: List<DependencyMapping>): String {
      val arr = JSONArray()
      deps.forEach { d ->
        arr.put(
          JSONObject()
            .put("ecosystem", d.sourceEcosystem)
            .put("original", d.originalDependency)
            .put("crate", d.suggestedCrate)
            .put("version", d.crateVersion)
            .put("confidence", d.confidence)
            .put("notes", d.notes)
        )
      }
      return arr.toString()
    }

    fun decodeDependenciesJson(json: String): List<DependencyMapping> {
      return runCatching {
          val arr = JSONArray(json)
          (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            DependencyMapping(
              sourceEcosystem = o.optString("ecosystem"),
              originalDependency = o.optString("original"),
              suggestedCrate = o.optString("crate"),
              crateVersion = o.optString("version"),
              confidence = o.optString("confidence"),
              notes = o.optString("notes"),
            )
          }
        }
        .getOrDefault(emptyList())
    }

    fun encodeApkReportJson(report: ApkInspectionReport): String {
      val root = JSONObject()
      root.put("origin", report.originClassification)
      root.put("strategy", report.recommendedStrategy.name)
      root.put("resourceFileCount", report.resourceFileCount)
      root.put("assetFileCount", report.assetFileCount)
      root.put("hasResourcesArsc", report.hasResourcesArsc)
      root.put("signatures", JSONArray(report.signatureFiles))
      root.put("notes", JSONArray(report.compatibilityNotes))

      report.manifest?.let { m ->
        root.put(
          "manifest",
          JSONObject()
            .put("packageName", m.packageName)
            .put("versionCode", m.versionCode)
            .put("versionName", m.versionName)
            .put("minSdk", m.minSdk)
            .put("targetSdk", m.targetSdk)
            .put("debuggable", m.debuggable)
            .put("permissions", JSONArray(m.permissions))
            .put("activities", JSONArray(m.activities))
            .put("services", JSONArray(m.services))
            .put("receivers", JSONArray(m.receivers))
            .put("providers", JSONArray(m.providers)),
        )
      }

      val dexArr = JSONArray()
      report.dexFiles.forEach { d ->
        dexArr.put(
          JSONObject()
            .put("fileName", d.fileName)
            .put("version", d.version)
            .put("fileSizeBytes", d.fileSizeBytes)
            .put("stringCount", d.stringCount)
            .put("typeCount", d.typeCount)
            .put("methodCount", d.methodCount)
            .put("classCount", d.classCount)
            .put("hasKotlinMetadata", d.hasKotlinMetadata)
            .put("topPackages", JSONArray(d.topPackages))
            .put("sampleClasses", JSONArray(d.sampleClasses))
            .put("interestingStrings", JSONArray(d.interestingStrings))
        )
      }
      root.put("dexFiles", dexArr)

      val elfArr = JSONArray()
      report.nativeLibraries.forEach { lib ->
        elfArr.put(
          JSONObject()
            .put("pathInApk", lib.pathInApk)
            .put("abi", lib.abi)
            .put("is64Bit", lib.is64Bit)
            .put("isLittleEndian", lib.isLittleEndian)
            .put("machine", lib.machine)
            .put("sizeBytes", lib.sizeBytes)
            .put("jniSymbols", JSONArray(lib.jniSymbols))
            .put("isAlreadyRust", lib.isAlreadyRust)
        )
      }
      root.put("nativeLibraries", elfArr)
      return root.toString()
    }

    fun decodeApkReportJson(json: String?): ApkInspectionReport? {
      if (json.isNullOrBlank()) return null
      return runCatching {
          val root = JSONObject(json)
          val mObj = root.optJSONObject("manifest")
          val manifest =
            mObj?.let { m ->
              com.example.data.model.ManifestSummary(
                packageName = m.optString("packageName"),
                versionCode = m.optString("versionCode"),
                versionName = m.optString("versionName"),
                minSdk = m.optString("minSdk"),
                targetSdk = m.optString("targetSdk"),
                permissions = jsonArrayToList(m.optJSONArray("permissions")),
                activities = jsonArrayToList(m.optJSONArray("activities")),
                services = jsonArrayToList(m.optJSONArray("services")),
                receivers = jsonArrayToList(m.optJSONArray("receivers")),
                providers = jsonArrayToList(m.optJSONArray("providers")),
                debuggable = m.optBoolean("debuggable"),
              )
            }
          val dexArr = root.optJSONArray("dexFiles") ?: JSONArray()
          val dexList =
            (0 until dexArr.length()).map { i ->
              val d = dexArr.getJSONObject(i)
              com.example.data.model.DexSummary(
                fileName = d.optString("fileName"),
                version = d.optString("version"),
                fileSizeBytes = d.optInt("fileSizeBytes"),
                stringCount = d.optInt("stringCount"),
                typeCount = d.optInt("typeCount"),
                methodCount = d.optInt("methodCount"),
                classCount = d.optInt("classCount"),
                hasKotlinMetadata = d.optBoolean("hasKotlinMetadata"),
                topPackages = jsonArrayToList(d.optJSONArray("topPackages")),
                sampleClasses = jsonArrayToList(d.optJSONArray("sampleClasses")),
                interestingStrings = jsonArrayToList(d.optJSONArray("interestingStrings")),
              )
            }
          val elfArr = root.optJSONArray("nativeLibraries") ?: JSONArray()
          val elfList =
            (0 until elfArr.length()).map { i ->
              val e = elfArr.getJSONObject(i)
              com.example.data.model.ElfLibraryInfo(
                pathInApk = e.optString("pathInApk"),
                abi = e.optString("abi"),
                is64Bit = e.optBoolean("is64Bit"),
                isLittleEndian = e.optBoolean("isLittleEndian"),
                machine = e.optString("machine"),
                sizeBytes = e.optLong("sizeBytes"),
                jniSymbols = jsonArrayToList(e.optJSONArray("jniSymbols")),
                isAlreadyRust = e.optBoolean("isAlreadyRust"),
              )
            }
          ApkInspectionReport(
            manifest = manifest,
            dexFiles = dexList,
            nativeLibraries = elfList,
            resourceFileCount = root.optInt("resourceFileCount"),
            assetFileCount = root.optInt("assetFileCount"),
            hasResourcesArsc = root.optBoolean("hasResourcesArsc"),
            signatureFiles = jsonArrayToList(root.optJSONArray("signatures")),
            originClassification = root.optString("origin"),
            recommendedStrategy =
              runCatching { ApkStrategy.valueOf(root.optString("strategy")) }
                .getOrDefault(ApkStrategy.STRATEGY_B_DEX_BASED),
            compatibilityNotes = jsonArrayToList(root.optJSONArray("notes")),
          )
        }
        .getOrNull()
    }

    private fun jsonArrayToList(arr: JSONArray?): List<String> {
      if (arr == null) return emptyList()
      return (0 until arr.length()).map { arr.optString(it) }
    }
  }
}
