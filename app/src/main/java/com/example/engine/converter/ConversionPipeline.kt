package com.example.engine.converter

import com.example.data.local.DiagnosticEntity
import com.example.data.local.FileEntryEntity
import com.example.data.local.ProjectEntity
import com.example.data.local.TransformRunEntity
import com.example.data.model.ApkInspectionReport
import com.example.data.model.DependencyMapping
import com.example.data.model.MigrationScope
import com.example.data.model.PipelineStage
import com.example.data.model.ProjectFormat
import com.example.data.model.SourceLanguage
import com.example.data.model.UserPreferences
import com.example.engine.ai.AiOrchestrator
import com.example.engine.toolchain.ToolchainManager
import java.io.File
import java.util.UUID
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

data class PipelineProgress(
  val stage: PipelineStage,
  val percent: Int,
  val currentFile: String,
  val filesProcessed: Int,
  val totalFiles: Int,
)

data class PipelineResult(
  val run: TransformRunEntity,
  val updatedFiles: List<FileEntryEntity>,
  val diagnostics: List<DiagnosticEntity>,
)

class ConversionPipeline(
  private val aiOrchestrator: AiOrchestrator,
  private val toolchainManager: ToolchainManager,
) {

  suspend fun runConversion(
    project: ProjectEntity,
    allFiles: List<FileEntryEntity>,
    dependencies: List<DependencyMapping>,
    apkReport: ApkInspectionReport?,
    scope: MigrationScope,
    selectedFilePath: String?,
    selectedDirectoryPrefix: String?,
    customInstructions: String,
    useCloudAi: Boolean,
    retryFailedOnly: Boolean,
    prefs: UserPreferences,
    onProgress: (PipelineProgress) -> Unit,
  ): PipelineResult =
    withContext(Dispatchers.IO) {
      val runId = UUID.randomUUID().toString()
      val startedAt = System.currentTimeMillis()
      val sourceRoot = File(project.sourceRootPath)
      val rustOutDir = File(project.rustOutputPath).apply { mkdirs() }
      val rustSrcDir = File(rustOutDir, "src").apply { mkdirs() }
      val backupDir = File(rustOutDir.parentFile, "rust_backup").apply { mkdirs() }

      // Snapshot existing Rust files so user can revert cleanly
      if (rustSrcDir.exists()) {
        backupDir.deleteRecursively()
        rustOutDir.copyRecursively(backupDir, overwrite = true)
      }

      val targetFiles =
        allFiles.filter { entry ->
          val convertible = !entry.isBinary && entry.detectedLanguage != SourceLanguage.RESOURCE.name
          val scopeMatch =
            when (scope) {
              MigrationScope.FULL_PROJECT -> true
              MigrationScope.SINGLE_FILE -> entry.relativePath == selectedFilePath
              MigrationScope.SELECTED_DIRECTORY ->
                selectedDirectoryPrefix.isNullOrBlank() ||
                  entry.relativePath.startsWith(selectedDirectoryPrefix)
            }
          val retryMatch = !retryFailedOnly || entry.conversionStatus == "FAILED"
          convertible && scopeMatch && retryMatch
        }

      val totalTarget = maxOf(targetFiles.size, 1)
      val updatedMap = allFiles.associateBy { it.relativePath }.toMutableMap()
      val diagnostics = mutableListOf<DiagnosticEntity>()
      val moduleNames = mutableListOf<String>()
      var aiAssisted = 0

      fun emit(stage: PipelineStage, pct: Int, file: String, done: Int) {
        onProgress(PipelineProgress(stage, pct.coerceIn(0, 100), file, done, totalTarget))
      }

      emit(PipelineStage.INPUT_IDENTIFICATION, 8, project.name, 0)
      emit(PipelineStage.PROJECT_PARSING, 15, "${targetFiles.size} source file(s)", 0)
      emit(PipelineStage.DEPENDENCY_ANALYSIS, 22, "${dependencies.size} dependencies", 0)
      emit(PipelineStage.ARCHITECTURE_DETECTION, 28, project.architectureSummary, 0)

      // Handle APK binary reconstruction modules (Strategies B/C/D)
      if (apkReport != null) {
        emit(PipelineStage.IR_GENERATION, 35, "APK Metadata & DEX/ELF IR", 0)
        val apkRustFiles = RustCodeGenerator.generateApkRustReconstruction(project.name, apkReport)
        apkRustFiles.forEach { (relRustPath, code) ->
          val outFile = File(rustOutDir, relRustPath)
          outFile.parentFile?.mkdirs()
          outFile.writeText(code)
          val modName = relRustPath.substringAfter("src/").substringBefore(".rs")
          if (modName.isNotBlank()) moduleNames.add(modName)
        }
        if (useCloudAi && prefs.aiProviderMode.name != "LOCAL_ONLY") {
          runCatching {
            val aiArch =
              aiOrchestrator.reconstructApkToRust(
                prefs = prefs,
                projectName = project.name,
                report = apkReport,
                customInstructions = customInstructions,
              )
            File(rustSrcDir, "apk_ai_synthesis.rs").writeText(aiArch)
            moduleNames.add("apk_ai_synthesis")
            aiAssisted++
          }.onFailure { err ->
            if (err is CancellationException) throw err
            diagnostics.add(
              DiagnosticEntity(
                projectId = project.id,
                filePath = "AndroidManifest.xml",
                severity = "WARNING",
                category = "AI Synthesis",
                message = err.localizedMessage ?: "APK AI synthesis skipped",
                suggestion = "Local deterministic DEX/ELF reconstruction stubs were still generated.",
                createdAt = System.currentTimeMillis(),
              )
            )
          }
        }
      }

      emit(PipelineStage.CONVERSION_PLANNING, 40, "Planning ${targetFiles.size} modules", 0)

      targetFiles.forEachIndexed { index, entry ->
        coroutineContext.ensureActive()
        val lang =
          runCatching { SourceLanguage.valueOf(entry.detectedLanguage) }
            .getOrDefault(SourceLanguage.UNKNOWN)
        val srcFile = File(sourceRoot, entry.relativePath)
        val pct = 42 + ((index.toFloat() / totalTarget) * 38f).toInt()
        emit(PipelineStage.RUST_CODE_GENERATION, pct, entry.relativePath, index)

        try {
          val sourceText =
            if (srcFile.exists() && srcFile.length() <= 1_500_000L) srcFile.readText() else ""
          val ir =
            LanguageAdapters.parseToIr(
              relativePath = entry.relativePath,
              language = lang,
              sourceText = sourceText,
              customInstructions = customInstructions,
            )

          var generatedRust =
            RustCodeGenerator.generateRustModule(
              ir = ir,
              originalSource = sourceText,
              includeTests = prefs.autoGenerateTests,
            )
          var usedAi = false
          val notes = ir.manualReviewNotes.toMutableList()

          if (useCloudAi && aiOrchestrator.shouldEscalateToCloudAi(prefs, lang, sourceText)) {
            runCatching {
              val aiRes =
                aiOrchestrator.convertModuleWithGemini(
                  prefs = prefs,
                  relativePath = entry.relativePath,
                  language = lang,
                  sourceCode = sourceText,
                  localDraftRust = generatedRust,
                  dependencies = dependencies,
                  customInstructions = customInstructions,
                )
              generatedRust = aiRes.rustCode
              notes.addAll(aiRes.notes)
              usedAi = true
              aiAssisted++
            }.onFailure { err ->
              if (err is CancellationException) throw err
              notes.add("AI refinement skipped (${err.localizedMessage}); deterministic IR output retained.")
            }
          }

          val rustRelPath = "src/${ir.moduleName}.rs"
          File(rustOutDir, rustRelPath).writeText(generatedRust)
          moduleNames.add(ir.moduleName)

          val irSummary =
            "${ir.types.size} type(s), ${ir.functions.size} fn(s), ${ir.imports.size} import(s)"
          updatedMap[entry.relativePath] =
            entry.copy(
              rustTargetPath = rustRelPath,
              conversionStatus = "CONVERTED",
              irSummary = irSummary,
              conversionNotes = notes.distinct().joinToString(" | ").ifBlank { null },
              usedAi = usedAi,
            )

          if (generatedRust.contains("todo!(") || generatedRust.contains("TODO(manual-review)")) {
            diagnostics.add(
              DiagnosticEntity(
                projectId = project.id,
                filePath = rustRelPath,
                severity = "INFO",
                category = "Manual Review",
                message = "Contains manual-review markers for platform-specific or partial logic.",
                suggestion = "Inspect `$rustRelPath` in Code & Diff before production release.",
                createdAt = System.currentTimeMillis(),
              )
            )
          }
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          updatedMap[entry.relativePath] =
            entry.copy(
              conversionStatus = "FAILED",
              conversionNotes = e.localizedMessage ?: "Conversion failed",
            )
          diagnostics.add(
            DiagnosticEntity(
              projectId = project.id,
              filePath = entry.relativePath,
              severity = "ERROR",
              category = "Conversion Error",
              message = e.localizedMessage ?: "Failed to convert ${entry.relativePath}",
              suggestion = "Retry with Gemini AI refinement or inspect source encoding.",
              createdAt = System.currentTimeMillis(),
            )
          )
        }
      }

      // Collect existing converted modules so lib.rs remains consistent on partial/file runs
      rustSrcDir.listFiles { f -> f.isFile && f.extension == "rs" && f.name !in setOf("lib.rs", "jni_bridge.rs") }
        ?.forEach { moduleNames.add(it.nameWithoutExtension) }

      emit(PipelineStage.COMPATIBILITY_ADAPTATION, 84, "Cargo.toml & JNI Bridge", totalTarget)
      val includeAndroidShell =
        project.originalFormat in
          listOf(ProjectFormat.APK.name, ProjectFormat.AAB.name, ProjectFormat.ANDROID_STUDIO.name) ||
          apkReport != null
      AndroidReconstructor.reconstructWorkspace(
        projectName = project.name,
        rustOutputDir = rustOutDir,
        moduleNames = moduleNames,
        dependencies = dependencies,
        apkReport = apkReport,
        includeAndroidShell = includeAndroidShell,
      )

      emit(PipelineStage.COMPILATION, 90, "Static Rust Verifier", totalTarget)
      val staticReport = toolchainManager.runStaticRustVerifier(rustOutDir)

      emit(PipelineStage.TESTING, 94, "Unit test scaffolding", totalTarget)
      emit(PipelineStage.VALIDATION, 97, "Workspace integrity check", totalTarget)
      if (staticReport.contains("[ERROR]")) {
        diagnostics.add(
          DiagnosticEntity(
            projectId = project.id,
            filePath = "Cargo.toml",
            severity = "ERROR",
            category = "Static Validation",
            message = staticReport.lines().firstOrNull { it.contains("[ERROR]") } ?: "Static check error",
            suggestion = "Open Build tab to review static verification details.",
            createdAt = System.currentTimeMillis(),
          )
        )
      }

      emit(PipelineStage.EXPORT_READY, 100, "Complete", totalTarget)
      val convertedCount = updatedMap.values.count { it.conversionStatus == "CONVERTED" }
      val failedCount = updatedMap.values.count { it.conversionStatus == "FAILED" }

      val summaryMd = buildString {
        appendLine("### Run Summary (${scope.label})")
        appendLine("- Converted: $convertedCount file(s)")
        appendLine("- Failed: $failedCount file(s)")
        appendLine("- AI-assisted modules: $aiAssisted")
        appendLine("- Generated Cargo modules: ${moduleNames.distinct().size}")
        appendLine()
        appendLine(staticReport)
      }

      val run =
        TransformRunEntity(
          id = runId,
          projectId = project.id,
          scope = scope.name,
          status = if (failedCount > 0) "PARTIAL" else "COMPLETED",
          currentStage = PipelineStage.EXPORT_READY.title,
          progressPercent = 100,
          filesProcessed = targetFiles.size,
          totalFiles = targetFiles.size,
          aiAssistedCount = aiAssisted,
          customInstructions = customInstructions,
          summaryMarkdown = summaryMd,
          startedAt = startedAt,
          completedAt = System.currentTimeMillis(),
        )

      PipelineResult(
        run = run,
        updatedFiles = updatedMap.values.toList(),
        diagnostics = diagnostics,
      )
    }

  suspend fun revertLastConversion(project: ProjectEntity): Boolean =
    withContext(Dispatchers.IO) {
      val rustOutDir = File(project.rustOutputPath)
      val backupDir = File(rustOutDir.parentFile, "rust_backup")
      if (!backupDir.exists()) return@withContext false
      rustOutDir.deleteRecursively()
      backupDir.copyRecursively(rustOutDir, overwrite = true)
      true
    }
}
