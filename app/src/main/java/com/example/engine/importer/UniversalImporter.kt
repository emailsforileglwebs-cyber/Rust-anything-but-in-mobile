package com.example.engine.importer

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import com.example.data.local.FileEntryEntity
import com.example.data.local.ProjectEntity
import com.example.data.model.ApkInspectionReport
import com.example.data.model.ApkStrategy
import com.example.data.model.ConversionComplexity
import com.example.data.model.DependencyMapping
import com.example.data.model.ImportProgressState
import com.example.data.model.ImportStage
import com.example.data.model.ProjectFormat
import com.example.data.model.SourceLanguage
import com.example.engine.apk.ApkAnalyzer
import com.example.engine.apk.DexInspector
import com.example.engine.apk.SelectiveApkStats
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

  private fun buildProgressSnapshot(
    baseDir: File,
    isLargeApkMode: Boolean,
    fileName: String,
    fileSizeBytes: Long,
    stage: ImportStage,
    extractionPercent: Int,
    analysisPercent: Int,
    processedEntries: Int = 0,
    extractedEntries: Int = 0,
    skippedHeavyEntries: Int = 0,
    currentEntry: String = "",
    statusMessage: String,
  ): ImportProgressState {
    val storageStats = ArchiveExtractor.queryStorageAndMemory(baseDir)
    val (usedRamMb, totalRamMb) = querySystemRamMb()
    return ImportProgressState(
      isLargeApkMode = isLargeApkMode,
      fileName = fileName,
      fileSizeBytes = fileSizeBytes,
      stage = stage,
      extractionPercent = extractionPercent.coerceIn(0, 100),
      analysisPercent = analysisPercent.coerceIn(0, 100),
      processedEntries = processedEntries,
      extractedEntries = extractedEntries,
      skippedHeavyEntries = skippedHeavyEntries,
      currentEntry = currentEntry,
      statusMessage = statusMessage,
      usedRamMb = usedRamMb,
      totalRamMb = totalRamMb,
      availableStorageMb = storageStats.availableStorageBytes / (1024L * 1024L),
    )
  }

  private fun querySystemRamMb(): Pair<Long, Long> {
    val am = runCatching { context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager }.getOrNull()
    if (am != null) {
      val info = ActivityManager.MemoryInfo()
      runCatching { am.getMemoryInfo(info) }
      if (info.totalMem > 0L) {
        val totalMb = info.totalMem / (1024L * 1024L)
        val usedMb = ((info.totalMem - info.availMem).coerceAtLeast(0L)) / (1024L * 1024L)
        return usedMb to totalMb
      }
    }
    val rt = Runtime.getRuntime()
    val totalMb = rt.maxMemory() / (1024L * 1024L)
    val usedMb = (rt.totalMemory() - rt.freeMemory()).coerceAtLeast(0L) / (1024L * 1024L)
    return usedMb to totalMb
  }

  suspend fun importFromUris(
    uris: List<Uri>,
    onProgress: (String) -> Unit = {},
  ): ImportedProjectBundle {
    return importFromUrisDetailed(uris) { state -> onProgress(state.statusMessage) }
  }

  suspend fun importFromUrisDetailed(
    uris: List<Uri>,
    onDetailedProgress: (ImportProgressState) -> Unit = {},
  ): ImportedProjectBundle =
    withContext(Dispatchers.IO) {
      require(uris.isNotEmpty()) { "No files selected for import." }
      val projectId = UUID.randomUUID().toString()
      val workspacesRoot = File(context.filesDir, "workspaces").apply { mkdirs() }
      val projectRoot = File(workspacesRoot, projectId)
      val sourceDir = File(projectRoot, "original").apply { mkdirs() }
      val rustDir = File(projectRoot, "rust_out").apply { mkdirs() }
      val tempStagingDir = File(context.cacheDir, "import_staging/$projectId").apply { mkdirs() }

      try {
        val warnings = mutableListOf<String>()
        var inferredName = ""
        var detectedFormat = ProjectFormat.SINGLE_FILE
        var selectiveStats: SelectiveApkStats? = null
        var isLargeApkMode = false
        var actualFileSizeBytes = 0L
        var displayNameForUi = ""

        if (uris.size == 1) {
          val uri = uris.first()
          runCatching {
            context.contentResolver.takePersistableUriPermission(
              uri,
              Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
          }

          val (resolvedName, resolvedSize) = resolveDisplayNameAndSize(uri)
          val displayName = resolvedName ?: "imported_project"
          displayNameForUi = displayName
          actualFileSizeBytes = resolvedSize
          inferredName = displayName.substringBeforeLast('.').ifBlank { displayName }

          val lower = displayName.lowercase()
          val isApkOrAabName = lower.endsWith(".apk") || lower.endsWith(".aab")
          isLargeApkMode =
            isApkOrAabName && actualFileSizeBytes >= ArchiveExtractor.LARGE_APK_THRESHOLD_BYTES

          onDetailedProgress(
            buildProgressSnapshot(
              baseDir = projectRoot,
              isLargeApkMode = isLargeApkMode,
              fileName = displayName,
              fileSizeBytes = actualFileSizeBytes,
              stage = ImportStage.PREFLIGHT,
              extractionPercent = 0,
              analysisPercent = 0,
              statusMessage = "Checking storage and container signature for $displayName...",
            )
          )

          ArchiveExtractor.checkStorageAvailable(
            targetDir = projectRoot,
            requiredBytesEstimate =
              if (isLargeApkMode) 48L * 1024L * 1024L else 24L * 1024L * 1024L,
          )

          val header = readHeaderBytes(uri)
          val sig = FileIdentifier.sniffSignature(header)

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
              val useSelectiveApkMode =
                (detectedFormat == ProjectFormat.APK || detectedFormat == ProjectFormat.AAB) &&
                  (actualFileSizeBytes >= ArchiveExtractor.LARGE_APK_THRESHOLD_BYTES ||
                    actualFileSizeBytes < 0L)
              if (useSelectiveApkMode && actualFileSizeBytes >= ArchiveExtractor.LARGE_APK_THRESHOLD_BYTES) {
                isLargeApkMode = true
              }

              val localFile =
                if (uri.scheme == "file" && uri.path != null) File(uri.path!!).takeIf { it.exists() }
                else null

              val report =
                if (localFile != null && (detectedFormat == ProjectFormat.APK || detectedFormat == ProjectFormat.AAB)) {
                  if (localFile.length() > 0L) actualFileSizeBytes = localFile.length()
                  isLargeApkMode = actualFileSizeBytes >= ArchiveExtractor.LARGE_APK_THRESHOLD_BYTES
                  ArchiveExtractor.extractLargeApkFile(
                    apkFile = localFile,
                    destDir = sourceDir,
                    selectiveApkMode = isLargeApkMode,
                  ) { prog ->
                    onDetailedProgress(
                      buildProgressSnapshot(
                        baseDir = projectRoot,
                        isLargeApkMode = isLargeApkMode,
                        fileName = displayName,
                        fileSizeBytes = actualFileSizeBytes,
                        stage = ImportStage.EXTRACTING,
                        extractionPercent = prog.percent,
                        analysisPercent = 0,
                        processedEntries = prog.processedEntries,
                        extractedEntries = prog.extractedEntries,
                        skippedHeavyEntries = prog.skippedEntries,
                        currentEntry = prog.currentEntry,
                        statusMessage =
                          if (isLargeApkMode)
                            "Large APK selective extraction: ${prog.extractedEntries} kept, ${prog.skippedEntries} media skipped"
                          else "Extracting ${prog.extractedEntries} entries (${prog.currentEntry})...",
                      )
                    )
                  }
                } else {
                  context.contentResolver.openInputStream(uri)?.use { stream ->
                    ArchiveExtractor.extractZipStream(
                      inputStream = stream,
                      destDir = sourceDir,
                      archiveSizeHintBytes = actualFileSizeBytes,
                      selectiveApkMode = useSelectiveApkMode,
                    ) { prog ->
                      onDetailedProgress(
                        buildProgressSnapshot(
                          baseDir = projectRoot,
                          isLargeApkMode = isLargeApkMode || useSelectiveApkMode,
                          fileName = displayName,
                          fileSizeBytes = actualFileSizeBytes,
                          stage = ImportStage.EXTRACTING,
                          extractionPercent = prog.percent,
                          analysisPercent = 0,
                          processedEntries = prog.processedEntries,
                          extractedEntries = prog.extractedEntries,
                          skippedHeavyEntries = prog.skippedEntries,
                          currentEntry = prog.currentEntry,
                          statusMessage =
                            if (isLargeApkMode || useSelectiveApkMode)
                              "Streaming Large APK: ${prog.extractedEntries} core files, ${prog.skippedEntries} media skipped"
                            else "Extracted ${prog.extractedEntries} entries (${prog.currentEntry})...",
                        )
                      )
                    }
                  } ?: throw IllegalStateException("Unable to open input stream for $displayName")
                }

              warnings.addAll(report.rejectedEntries)
              selectiveStats = report.selectiveStats
              if (selectiveStats != null && selectiveStats.originalArchiveBytes > 0L) {
                actualFileSizeBytes = selectiveStats.originalArchiveBytes
              }
            }
            sig == FileIdentifier.ContainerSignature.GZIP_ARCHIVE ||
              lower.endsWith(".tar.gz") ||
              lower.endsWith(".tgz") ||
              lower.endsWith(".gz") -> {
              val isTarGz = lower.endsWith(".tar.gz") || lower.endsWith(".tgz")
              detectedFormat = if (isTarGz) ProjectFormat.ARCHIVE_TGZ else ProjectFormat.SINGLE_FILE
              ArchiveExtractor.checkStorageAvailable(projectRoot, 24L * 1024L * 1024L)
              onDetailedProgress(
                buildProgressSnapshot(
                  baseDir = projectRoot,
                  isLargeApkMode = false,
                  fileName = displayName,
                  fileSizeBytes = actualFileSizeBytes,
                  stage = ImportStage.EXTRACTING,
                  extractionPercent = 10,
                  analysisPercent = 0,
                  statusMessage = "Streaming GZIP decompression...",
                )
              )
              context.contentResolver.openInputStream(uri)?.use { stream ->
                val report =
                  if (isTarGz) {
                    ArchiveExtractor.extractTarStream(stream, sourceDir, gzipped = true) { c, n ->
                      onDetailedProgress(
                        buildProgressSnapshot(
                          baseDir = projectRoot,
                          isLargeApkMode = false,
                          fileName = displayName,
                          fileSizeBytes = actualFileSizeBytes,
                          stage = ImportStage.EXTRACTING,
                          extractionPercent = 50,
                          analysisPercent = 0,
                          extractedEntries = c,
                          currentEntry = n,
                          statusMessage = "Extracted $c TAR entries ($n)...",
                        )
                      )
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
              ArchiveExtractor.checkStorageAvailable(projectRoot, 24L * 1024L * 1024L)
              context.contentResolver.openInputStream(uri)?.use { stream ->
                val report =
                  ArchiveExtractor.extractTarStream(stream, sourceDir, gzipped = false) { c, n ->
                    onDetailedProgress(
                      buildProgressSnapshot(
                        baseDir = projectRoot,
                        isLargeApkMode = false,
                        fileName = displayName,
                        fileSizeBytes = actualFileSizeBytes,
                        stage = ImportStage.EXTRACTING,
                        extractionPercent = 50,
                        analysisPercent = 0,
                        extractedEntries = c,
                        currentEntry = n,
                        statusMessage = "Extracted $c TAR entries ($n)...",
                      )
                    )
                  }
                warnings.addAll(report.rejectedEntries)
              } ?: throw IllegalStateException("Unable to read TAR stream for $displayName")
            }
            else -> {
              detectedFormat = ProjectFormat.SINGLE_FILE
              ArchiveExtractor.checkStorageAvailable(projectRoot, 16L * 1024L * 1024L)
              copyUriToFile(uri, ArchiveExtractor.resolveSafeChild(sourceDir, displayName))
            }
          }
        } else {
          detectedFormat = ProjectFormat.MIXED_PROJECT
          inferredName = "Imported_${uris.size}_Files"
          displayNameForUi = inferredName
          ArchiveExtractor.checkStorageAvailable(projectRoot, 24L * 1024L * 1024L)
          uris.forEachIndexed { idx, uri ->
            coroutineContext.ensureActive()
            val name = resolveDisplayName(uri) ?: "file_$idx"
            val pct = (((idx + 1).toFloat() / uris.size) * 100f).toInt()
            onDetailedProgress(
              buildProgressSnapshot(
                baseDir = projectRoot,
                isLargeApkMode = false,
                fileName = name,
                fileSizeBytes = 0L,
                stage = ImportStage.EXTRACTING,
                extractionPercent = pct,
                analysisPercent = 0,
                extractedEntries = idx + 1,
                currentEntry = name,
                statusMessage = "Copying $name (${idx + 1}/${uris.size})...",
              )
            )
            copyUriToFile(uri, ArchiveExtractor.resolveSafeChild(sourceDir, name))
          }
        }

        finalizeImportAnalysis(
          projectId = projectId,
          projectName = inferredName,
          displayFileName = displayNameForUi.ifBlank { inferredName },
          archiveSizeBytes = actualFileSizeBytes,
          isLargeApkMode = isLargeApkMode,
          selectiveStats = selectiveStats,
          initialFormat = detectedFormat,
          sourceDir = sourceDir,
          rustDir = rustDir,
          initialWarnings = warnings,
          onDetailedProgress = onDetailedProgress,
        )
      } catch (t: Throwable) {
        onDetailedProgress(
          buildProgressSnapshot(
            baseDir = workspacesRoot,
            isLargeApkMode = false,
            fileName = "",
            fileSizeBytes = 0L,
            stage = ImportStage.CLEANUP,
            extractionPercent = 0,
            analysisPercent = 0,
            statusMessage = "Cleaning up temporary files...",
          )
        )
        runCatching { projectRoot.deleteRecursively() }
        throw t
      } finally {
        runCatching { tempStagingDir.deleteRecursively() }
      }
    }

  /**
   * Direct local APK file import entrypoint used for local file testing and CLI/unit verification
   * without duplicating large APK archives.
   */
  suspend fun importLocalApkFile(
    apkFile: File,
    availableStorageOverrideBytes: Long? = null,
    onDetailedProgress: (ImportProgressState) -> Unit = {},
  ): ImportedProjectBundle =
    withContext(Dispatchers.IO) {
      val projectId = UUID.randomUUID().toString()
      val workspacesRoot = File(context.filesDir, "workspaces").apply { mkdirs() }
      val projectRoot = File(workspacesRoot, projectId)
      val sourceDir = File(projectRoot, "original").apply { mkdirs() }
      val rustDir = File(projectRoot, "rust_out").apply { mkdirs() }

      try {
        val archiveBytes = apkFile.length()
        val isLargeApkMode = archiveBytes >= ArchiveExtractor.LARGE_APK_THRESHOLD_BYTES
        val report =
          ArchiveExtractor.extractLargeApkFile(
            apkFile = apkFile,
            destDir = sourceDir,
            selectiveApkMode = true,
            availableStorageOverrideBytes = availableStorageOverrideBytes,
          ) { prog ->
            onDetailedProgress(
              buildProgressSnapshot(
                baseDir = projectRoot,
                isLargeApkMode = isLargeApkMode,
                fileName = apkFile.name,
                fileSizeBytes = archiveBytes,
                stage = ImportStage.EXTRACTING,
                extractionPercent = prog.percent,
                analysisPercent = 0,
                processedEntries = prog.processedEntries,
                extractedEntries = prog.extractedEntries,
                skippedHeavyEntries = prog.skippedEntries,
                currentEntry = prog.currentEntry,
                statusMessage = "Extracting ${prog.currentEntry}...",
              )
            )
          }

        val format =
          if (apkFile.name.endsWith(".aab", ignoreCase = true)) ProjectFormat.AAB
          else ProjectFormat.APK

        finalizeImportAnalysis(
          projectId = projectId,
          projectName = apkFile.nameWithoutExtension.ifBlank { apkFile.name },
          displayFileName = apkFile.name,
          archiveSizeBytes = archiveBytes,
          isLargeApkMode = isLargeApkMode,
          selectiveStats = report.selectiveStats,
          initialFormat = format,
          sourceDir = sourceDir,
          rustDir = rustDir,
          initialWarnings = report.rejectedEntries.toMutableList(),
          onDetailedProgress = onDetailedProgress,
        )
      } catch (t: Throwable) {
        runCatching { projectRoot.deleteRecursively() }
        throw t
      }
    }

  suspend fun importFromTreeUri(
    treeUri: Uri,
    onProgress: (String) -> Unit = {},
  ): ImportedProjectBundle {
    return importFromTreeUriDetailed(treeUri) { onProgress(it.statusMessage) }
  }

  suspend fun importFromTreeUriDetailed(
    treeUri: Uri,
    onDetailedProgress: (ImportProgressState) -> Unit = {},
  ): ImportedProjectBundle =
    withContext(Dispatchers.IO) {
      val projectId = UUID.randomUUID().toString()
      val workspacesRoot = File(context.filesDir, "workspaces").apply { mkdirs() }
      val projectRoot = File(workspacesRoot, projectId)
      val sourceDir = File(projectRoot, "original").apply { mkdirs() }
      val rustDir = File(projectRoot, "rust_out").apply { mkdirs() }

      try {
        ArchiveExtractor.checkStorageAvailable(projectRoot, 24L * 1024L * 1024L)

        val docId = DocumentsContract.getTreeDocumentId(treeUri)
        val folderName =
          docId.substringAfterLast('/').substringAfterLast(':').ifBlank { "FolderProject" }
        onDetailedProgress(
          buildProgressSnapshot(
            baseDir = projectRoot,
            isLargeApkMode = false,
            fileName = folderName,
            fileSizeBytes = 0L,
            stage = ImportStage.EXTRACTING,
            extractionPercent = 5,
            analysisPercent = 0,
            statusMessage = "Scanning directory tree $folderName...",
          )
        )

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
            val nameCol =
              cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
            while (cursor.moveToNext()) {
              if (copiedCount >= 5000) {
                warnings.add("Directory import capped at 5,000 files for mobile responsiveness.")
                break
              }
              val childId = cursor.getString(idCol)
              val childName = cursor.getString(nameCol) ?: "unknown"
              val mime = cursor.getString(mimeCol) ?: ""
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
                  onDetailedProgress(
                    buildProgressSnapshot(
                      baseDir = projectRoot,
                      isLargeApkMode = false,
                      fileName = folderName,
                      fileSizeBytes = 0L,
                      stage = ImportStage.EXTRACTING,
                      extractionPercent = (copiedCount.coerceAtMost(500) * 100 / 500).coerceIn(5, 95),
                      analysisPercent = 0,
                      extractedEntries = copiedCount,
                      currentEntry = relPath,
                      statusMessage = "Imported $copiedCount files ($relPath)...",
                    )
                  )
                }
              }
            }
          }
        }

        traverseTree(docId, "")

        finalizeImportAnalysis(
          projectId = projectId,
          projectName = folderName,
          displayFileName = folderName,
          archiveSizeBytes = 0L,
          isLargeApkMode = false,
          selectiveStats = null,
          initialFormat = ProjectFormat.SOURCE_DIRECTORY,
          sourceDir = sourceDir,
          rustDir = rustDir,
          initialWarnings = warnings,
          onDetailedProgress = onDetailedProgress,
        )
      } catch (t: Throwable) {
        runCatching { projectRoot.deleteRecursively() }
        throw t
      }
    }

  private suspend fun finalizeImportAnalysis(
    projectId: String,
    projectName: String,
    displayFileName: String,
    archiveSizeBytes: Long,
    isLargeApkMode: Boolean,
    selectiveStats: SelectiveApkStats?,
    initialFormat: ProjectFormat,
    sourceDir: File,
    rustDir: File,
    initialWarnings: MutableList<String>,
    onDetailedProgress: (ImportProgressState) -> Unit,
  ): ImportedProjectBundle {
    onDetailedProgress(
      buildProgressSnapshot(
        baseDir = sourceDir,
        isLargeApkMode = isLargeApkMode,
        fileName = displayFileName,
        fileSizeBytes = archiveSizeBytes,
        stage = ImportStage.ANALYZING_MANIFEST,
        extractionPercent = 100,
        analysisPercent = 10,
        skippedHeavyEntries = selectiveStats?.skippedHeavyEntryCount ?: 0,
        statusMessage = "Identifying extracted files by magic signature...",
      )
    )

    val fileEntries = mutableListOf<FileEntryEntity>()
    val languageCounts = mutableMapOf<SourceLanguage, Int>()
    var extractedTotalBytes = 0L
    val relPaths = mutableListOf<String>()

    sourceDir.walkTopDown().forEach { file ->
      coroutineContext.ensureActive()
      if (!file.isFile) return@forEach
      val rel = file.relativeTo(sourceDir).path.replace('\\', '/')
      relPaths.add(rel)
      extractedTotalBytes += file.length()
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

    val (buildSystem, manifestDependencies) = DependencyMapper.analyzeProjectDependencies(sourceDir)
    val dependencies = manifestDependencies.toMutableList()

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
      apkReport =
        ApkAnalyzer.analyzeExtractedApk(
          rootDir = sourceDir,
          hasSourceTree = hasSource,
          selectiveStats = selectiveStats,
        ) { stage, pct, entry ->
          onDetailedProgress(
            buildProgressSnapshot(
              baseDir = sourceDir,
              isLargeApkMode = isLargeApkMode || (selectiveStats?.largeApkMode == true),
              fileName = displayFileName,
              fileSizeBytes = archiveSizeBytes,
              stage = stage,
              extractionPercent = 100,
              analysisPercent = pct,
              extractedEntries = fileEntries.size,
              skippedHeavyEntries = selectiveStats?.skippedHeavyEntryCount ?: 0,
              currentEntry = entry,
              statusMessage = "${stage.label}: $entry",
            )
          )
        }
      initialWarnings.addAll(apkReport.compatibilityNotes)
      DexInspector.detectDependenciesFromDex(apkReport.dexFiles).forEach { dexDep ->
        if (dependencies.none { it.originalDependency == dexDep.originalDependency }) {
          dependencies.add(dexDep)
        }
      }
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
          buildString {
            if (apkReport.largeApkMode) append("Large APK Mode • ")
            append(
              "${apkReport.originClassification} | ${apkReport.dexFiles.size} DEX, ${apkReport.nativeLibraries.size} .so libs, ${apkReport.resourceFileCount} resources"
            )
          }
        buildSystem.contains("Gradle") -> "Android / JVM Gradle Project ($buildSystem)"
        buildSystem.contains("Cargo") -> "Existing Rust / Cargo Workspace"
        else ->
          "Multi-module ${primaryLangs.firstOrNull()?.displayName ?: "Source"} Project ($buildSystem)"
      }

    val reportedTotalBytes =
      maxOf(extractedTotalBytes, archiveSizeBytes, apkReport?.originalArchiveBytes ?: 0L)

    val now = System.currentTimeMillis()
    val entity =
      ProjectEntity(
        id = projectId,
        name = projectName.ifBlank { "Untitled_Import" },
        originalFormat = resolvedFormat.name,
        detectedLanguages = primaryLangs.joinToString(",") { it.name },
        fileCount = fileEntries.size,
        totalBytes = reportedTotalBytes,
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

    onDetailedProgress(
      buildProgressSnapshot(
        baseDir = sourceDir,
        isLargeApkMode = isLargeApkMode || (apkReport?.largeApkMode == true),
        fileName = displayFileName,
        fileSizeBytes = reportedTotalBytes,
        stage = ImportStage.COMPLETED,
        extractionPercent = 100,
        analysisPercent = 100,
        extractedEntries = fileEntries.size,
        skippedHeavyEntries = apkReport?.skippedHeavyEntryCount ?: 0,
        statusMessage = "Analysis complete (${fileEntries.size} extracted workspace entries).",
      )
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
    val buf = ByteArray(32 * 1024)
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

  private fun resolveDisplayName(uri: Uri): String? = resolveDisplayNameAndSize(uri).first

  private fun resolveDisplayNameAndSize(uri: Uri): Pair<String?, Long> {
    var name: String? = null
    var size = -1L
    runCatching {
      context.contentResolver.query(
        uri,
        arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
        null,
        null,
        null,
      )?.use { cursor ->
        if (cursor.moveToFirst()) {
          val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
          if (nameIdx >= 0) name = cursor.getString(nameIdx)
          val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
          if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) size = cursor.getLong(sizeIdx)
        }
      }
    }
    if (size < 0L && uri.scheme == "file" && uri.path != null) {
      size = File(uri.path!!).takeIf { it.exists() }?.length() ?: -1L
    }
    if (size < 0L) {
      size =
        runCatching {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
          }
          .getOrDefault(-1L)
    }
    if (name == null) name = uri.lastPathSegment?.substringAfterLast('/')
    return name to size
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
      root.put("largeApkMode", report.largeApkMode)
      root.put("originalArchiveBytes", report.originalArchiveBytes)
      root.put("extractedWorkspaceBytes", report.extractedWorkspaceBytes)
      root.put("resourceTotalBytes", report.resourceTotalBytes)
      root.put("assetTotalBytes", report.assetTotalBytes)
      root.put("skippedHeavyEntryCount", report.skippedHeavyEntryCount)
      root.put("abiCompatibilitySummary", report.abiCompatibilitySummary)
      root.put("detectedDependencies", JSONArray(report.detectedDependencies))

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
            largeApkMode = root.optBoolean("largeApkMode", false),
            originalArchiveBytes = root.optLong("originalArchiveBytes", 0L),
            extractedWorkspaceBytes = root.optLong("extractedWorkspaceBytes", 0L),
            resourceTotalBytes = root.optLong("resourceTotalBytes", 0L),
            assetTotalBytes = root.optLong("assetTotalBytes", 0L),
            skippedHeavyEntryCount = root.optInt("skippedHeavyEntryCount", 0),
            abiCompatibilitySummary = root.optString("abiCompatibilitySummary", ""),
            detectedDependencies = jsonArrayToList(root.optJSONArray("detectedDependencies")),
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
