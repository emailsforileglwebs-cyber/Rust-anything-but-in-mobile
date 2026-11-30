package com.example.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.BuildRunEntity
import com.example.data.local.DiagnosticEntity
import com.example.data.local.FileEntryEntity
import com.example.data.local.ProjectEntity
import com.example.data.local.TransformRunEntity
import com.example.data.local.UserPreferencesRepository
import com.example.data.model.AiActivityEntry
import com.example.data.model.AiProviderMode
import com.example.data.model.ApkInspectionReport
import com.example.data.model.BuildProfile
import com.example.data.model.DependencyMapping
import com.example.data.model.DeviceResources
import com.example.data.model.DiffLine
import com.example.data.model.GeminiModelOption
import com.example.data.model.ImportFailureState
import com.example.data.model.ImportProgressState
import com.example.data.model.ImportStage
import com.example.data.model.MigrationScope
import com.example.data.model.ProjectFilter
import com.example.data.model.ProjectSortOrder
import com.example.data.model.RustTarget
import com.example.data.model.ThemeMode
import com.example.data.model.ToolchainStatus
import com.example.data.model.UserPreferences
import com.example.data.repository.ProjectRepository
import com.example.engine.ai.AiOrchestrator
import com.example.engine.converter.ConversionPipeline
import com.example.engine.converter.DiffEngine
import com.example.engine.converter.PipelineProgress
import com.example.engine.export.ExportManager
import com.example.engine.export.ReadmeGenerator
import com.example.engine.importer.CorruptedArchiveException
import com.example.engine.importer.InsufficientStorageException
import com.example.engine.importer.UniversalImporter
import com.example.engine.importer.ZipBombDetectedException
import com.example.engine.toolchain.ToolchainManager
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class AppTab(val route: String, val label: String) {
  HOME("home", "Home"),
  PROJECTS("projects", "Projects"),
  TRANSFORM("transform", "Transform"),
  BUILD("build", "Build"),
  SETTINGS("settings", "Settings"),
}

data class PendingAiApproval(
  val scope: MigrationScope,
  val fileCount: Int,
  val customInstructions: String,
  val retryFailedOnly: Boolean,
)

data class PendingBuildApproval(
  val profile: BuildProfile,
  val target: RustTarget,
)

@OptIn(ExperimentalCoroutinesApi::class)
class MainViewModel(application: Application) : AndroidViewModel(application) {
  private val repository = ProjectRepository(application)
  private val prefsRepo = UserPreferencesRepository(application)
  private val aiOrchestrator = AiOrchestrator()
  private val toolchainManager = ToolchainManager(application)
  private val conversionPipeline = ConversionPipeline(aiOrchestrator, toolchainManager)
  private val exportManager = ExportManager(application)

  val userPreferences: StateFlow<UserPreferences> =
    prefsRepo.preferencesFlow.stateIn(
      viewModelScope,
      SharingStarted.WhileSubscribed(5000),
      UserPreferences(),
    )

  val allProjects: StateFlow<List<ProjectEntity>> =
    repository.allProjects.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val recentRuns: StateFlow<List<TransformRunEntity>> =
    repository.recentRuns.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val allBuilds: StateFlow<List<BuildRunEntity>> =
    repository.allBuilds.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val aiActivityLog: StateFlow<List<AiActivityEntry>> = aiOrchestrator.activityLog

  private val _selectedProjectId = MutableStateFlow<String?>(null)
  val selectedProjectId: StateFlow<String?> = _selectedProjectId.asStateFlow()

  val activeProject: StateFlow<ProjectEntity?> =
    _selectedProjectId
      .flatMapLatest { id -> if (id == null) flowOf(null) else repository.observeProject(id) }
      .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

  val activeProjectFiles: StateFlow<List<FileEntryEntity>> =
    _selectedProjectId
      .flatMapLatest { id -> if (id == null) flowOf(emptyList()) else repository.observeFiles(id) }
      .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val activeProjectRuns: StateFlow<List<TransformRunEntity>> =
    _selectedProjectId
      .flatMapLatest { id -> if (id == null) flowOf(emptyList()) else repository.observeRuns(id) }
      .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val activeProjectBuilds: StateFlow<List<BuildRunEntity>> =
    _selectedProjectId
      .flatMapLatest { id -> if (id == null) flowOf(emptyList()) else repository.observeBuilds(id) }
      .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val activeProjectDiagnostics: StateFlow<List<DiagnosticEntity>> =
    _selectedProjectId
      .flatMapLatest { id ->
        if (id == null) flowOf(emptyList()) else repository.observeDiagnostics(id)
      }
      .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  // Search, Filter, Sort state for Projects tab
  private val _searchQuery = MutableStateFlow("")
  val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

  private val _projectFilter = MutableStateFlow(ProjectFilter.ALL)
  val projectFilter: StateFlow<ProjectFilter> = _projectFilter.asStateFlow()

  private val _projectSort = MutableStateFlow(ProjectSortOrder.RECENT)
  val projectSort: StateFlow<ProjectSortOrder> = _projectSort.asStateFlow()

  val filteredProjects: StateFlow<List<ProjectEntity>> =
    combine(allProjects, _searchQuery, _projectFilter, _projectSort) {
        projects,
        query,
        filter,
        sort ->
        projects
          .filter { p ->
            val matchQuery =
              query.isBlank() ||
                p.name.contains(query, ignoreCase = true) ||
                p.detectedLanguages.contains(query, ignoreCase = true) ||
                p.originalFormat.contains(query, ignoreCase = true)
            val matchFilter =
              when (filter) {
                ProjectFilter.ALL -> true
                ProjectFilter.ACTIVE -> !p.isArchived
                ProjectFilter.ARCHIVED -> p.isArchived
                ProjectFilter.APK_ONLY ->
                  p.originalFormat == "APK" || p.originalFormat == "AAB"
                ProjectFilter.SOURCE_ONLY ->
                  p.originalFormat != "APK" && p.originalFormat != "AAB"
              }
            matchQuery && matchFilter
          }
          .let { list ->
            when (sort) {
              ProjectSortOrder.RECENT -> list.sortedByDescending { it.updatedAt }
              ProjectSortOrder.NAME -> list.sortedBy { it.name.lowercase() }
              ProjectSortOrder.COMPLEXITY -> list.sortedByDescending { it.estimatedComplexity }
              ProjectSortOrder.SIZE -> list.sortedByDescending { it.totalBytes }
            }
          }
      }
      .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  // Workspace explorer & code preview state
  private val _selectedSourceFile = MutableStateFlow<FileEntryEntity?>(null)
  val selectedSourceFile: StateFlow<FileEntryEntity?> = _selectedSourceFile.asStateFlow()

  private val _selectedRustPath = MutableStateFlow<String?>(null)
  val selectedRustPath: StateFlow<String?> = _selectedRustPath.asStateFlow()

  private val _sourcePreviewText = MutableStateFlow("")
  val sourcePreviewText: StateFlow<String> = _sourcePreviewText.asStateFlow()

  private val _rustPreviewText = MutableStateFlow("")
  val rustPreviewText: StateFlow<String> = _rustPreviewText.asStateFlow()

  private val _diffLines = MutableStateFlow<List<DiffLine>>(emptyList())
  val diffLines: StateFlow<List<DiffLine>> = _diffLines.asStateFlow()

  private val _generatedRustTree = MutableStateFlow<List<String>>(emptyList())
  val generatedRustTree: StateFlow<List<String>> = _generatedRustTree.asStateFlow()

  // Operation state
  private val _isImporting = MutableStateFlow(false)
  val isImporting: StateFlow<Boolean> = _isImporting.asStateFlow()

  private val _importStatusMessage = MutableStateFlow("")
  val importStatusMessage: StateFlow<String> = _importStatusMessage.asStateFlow()

  private val _importProgressState = MutableStateFlow<ImportProgressState?>(null)
  val importProgressState: StateFlow<ImportProgressState?> = _importProgressState.asStateFlow()

  private val _importFailureState = MutableStateFlow<ImportFailureState?>(null)
  val importFailureState: StateFlow<ImportFailureState?> = _importFailureState.asStateFlow()

  private var lastImportUris: List<Uri> = emptyList()
  private var lastImportTreeUri: Uri? = null

  private val _conversionProgress = MutableStateFlow<PipelineProgress?>(null)
  val conversionProgress: StateFlow<PipelineProgress?> = _conversionProgress.asStateFlow()

  private val _isConverting = MutableStateFlow(false)
  val isConverting: StateFlow<Boolean> = _isConverting.asStateFlow()

  private val _isBuilding = MutableStateFlow(false)
  val isBuilding: StateFlow<Boolean> = _isBuilding.asStateFlow()

  private val _liveBuildLogs = MutableStateFlow("")
  val liveBuildLogs: StateFlow<String> = _liveBuildLogs.asStateFlow()

  private val _aiDiagnosticAnalysis = MutableStateFlow<String?>(null)
  val aiDiagnosticAnalysis: StateFlow<String?> = _aiDiagnosticAnalysis.asStateFlow()

  private val _isAnalyzingLogs = MutableStateFlow(false)
  val isAnalyzingLogs: StateFlow<Boolean> = _isAnalyzingLogs.asStateFlow()

  private val _toolchainStatus = MutableStateFlow<ToolchainStatus?>(null)
  val toolchainStatus: StateFlow<ToolchainStatus?> = _toolchainStatus.asStateFlow()

  private val _deviceResources = MutableStateFlow<DeviceResources?>(null)
  val deviceResources: StateFlow<DeviceResources?> = _deviceResources.asStateFlow()

  private val _bannerNotice = MutableStateFlow<String?>(null)
  val bannerNotice: StateFlow<String?> = _bannerNotice.asStateFlow()

  private val _pendingAiApproval = MutableStateFlow<PendingAiApproval?>(null)
  val pendingAiApproval: StateFlow<PendingAiApproval?> = _pendingAiApproval.asStateFlow()

  private val _pendingBuildApproval = MutableStateFlow<PendingBuildApproval?>(null)
  val pendingBuildApproval: StateFlow<PendingBuildApproval?> = _pendingBuildApproval.asStateFlow()

  private val _readmePreview = MutableStateFlow("")
  val readmePreview: StateFlow<String> = _readmePreview.asStateFlow()

  private var importJob: Job? = null
  private var transformJob: Job? = null
  private var buildJob: Job? = null

  init {
    refreshSystemStatus()
    // Auto-select most recent project if none selected
    viewModelScope.launch {
      allProjects.collect { list ->
        if (_selectedProjectId.value == null && list.isNotEmpty()) {
          selectProject(list.first().id)
        }
      }
    }
  }

  fun dismissBannerNotice() {
    _bannerNotice.value = null
  }

  fun refreshSystemStatus() {
    viewModelScope.launch {
      val prefs = userPreferences.value
      _toolchainStatus.value = toolchainManager.probeToolchain(prefs.customToolchainPath)
      _deviceResources.value = toolchainManager.queryDeviceResources()
    }
  }

  fun selectProject(projectId: String) {
    _selectedProjectId.value = projectId
    _selectedSourceFile.value = null
    _selectedRustPath.value = null
    _sourcePreviewText.value = ""
    _rustPreviewText.value = ""
    _diffLines.value = emptyList()
    viewModelScope.launch {
      val proj = allProjects.value.firstOrNull { it.id == projectId } ?: return@launch
      refreshGeneratedRustTree(proj)
    }
  }

  private suspend fun refreshGeneratedRustTree(project: ProjectEntity) {
    val tree = repository.listGeneratedRustFiles(project.rustOutputPath)
    _generatedRustTree.value = tree
    val files = activeProjectFiles.value
    val deps = UniversalImporter.decodeDependenciesJson(project.dependenciesJson)
    val apk = UniversalImporter.decodeApkReportJson(project.apkReportJson)
    val warnings = decodeWarnings(project.warningsJson)
    _readmePreview.value =
      ReadmeGenerator.generateReadme(
        project = project,
        files = files,
        dependencies = deps,
        apkReport = apk,
        latestBuild = activeProjectBuilds.value.firstOrNull(),
        warnings = warnings,
      )
  }

  fun selectSourceFile(entry: FileEntryEntity) {
    _selectedSourceFile.value = entry
    val proj = activeProject.value ?: return
    viewModelScope.launch {
      val srcText =
        if (entry.isBinary) {
          "// Binary file (${entry.detectedLanguage}, ${entry.sizeBytes} bytes): ${entry.relativePath}\n// Inspect binary metadata in the APK & Deps tab."
        } else {
          repository.readTextFilePreview(proj.sourceRootPath, entry.relativePath)
        }
      _sourcePreviewText.value = srcText

      val rustPath = entry.rustTargetPath
      if (rustPath != null) {
        _selectedRustPath.value = rustPath
        val rustText = repository.readTextFilePreview(proj.rustOutputPath, rustPath)
        _rustPreviewText.value = rustText
        _diffLines.value = DiffEngine.computeDiff(srcText, rustText)
      } else {
        _diffLines.value = emptyList()
      }
    }
  }

  fun selectRustFile(relativeRustPath: String) {
    _selectedRustPath.value = relativeRustPath
    val proj = activeProject.value ?: return
    viewModelScope.launch {
      val rustText = repository.readTextFilePreview(proj.rustOutputPath, relativeRustPath)
      _rustPreviewText.value = rustText
      if (_sourcePreviewText.value.isNotEmpty()) {
        _diffLines.value = DiffEngine.computeDiff(_sourcePreviewText.value, rustText)
      }
    }
  }

  fun importFiles(uris: List<Uri>, onNavigateToTransform: () -> Unit) {
    if (uris.isEmpty()) return
    lastImportUris = uris
    lastImportTreeUri = null
    _importFailureState.value = null
    importJob?.cancel()
    importJob =
      viewModelScope.launch {
        _isImporting.value = true
        _importStatusMessage.value = "Preparing import..."
        _importProgressState.value =
          ImportProgressState(
            stage = ImportStage.PREFLIGHT,
            statusMessage = "Preparing import...",
          )
        try {
          val proj =
            repository.importUrisDetailed(uris) { state ->
              _importProgressState.value = state
              _importStatusMessage.value = state.statusMessage
            }
          selectProject(proj.id)
          refreshSystemStatus()
          _bannerNotice.value = "Imported ${proj.name} (${proj.fileCount} files)."
          onNavigateToTransform()
        } catch (e: CancellationException) {
          _importFailureState.value = null
          _bannerNotice.value = "Import cancelled and temporary files cleaned."
        } catch (e: Exception) {
          val failure = mapImportFailure(e)
          _importFailureState.value = failure
          _bannerNotice.value = "${failure.title}: ${failure.message}"
        } finally {
          _isImporting.value = false
          _importStatusMessage.value = ""
          _importProgressState.value = null
        }
      }
  }

  fun importDirectoryTree(treeUri: Uri, onNavigateToTransform: () -> Unit) {
    lastImportTreeUri = treeUri
    lastImportUris = emptyList()
    _importFailureState.value = null
    importJob?.cancel()
    importJob =
      viewModelScope.launch {
        _isImporting.value = true
        _importStatusMessage.value = "Scanning directory tree..."
        _importProgressState.value =
          ImportProgressState(
            stage = ImportStage.PREFLIGHT,
            statusMessage = "Scanning directory tree...",
          )
        try {
          val proj =
            repository.importTreeDetailed(treeUri) { state ->
              _importProgressState.value = state
              _importStatusMessage.value = state.statusMessage
            }
          selectProject(proj.id)
          refreshSystemStatus()
          _bannerNotice.value = "Imported directory ${proj.name} (${proj.fileCount} files)."
          onNavigateToTransform()
        } catch (e: CancellationException) {
          _importFailureState.value = null
          _bannerNotice.value = "Directory import cancelled."
        } catch (e: Exception) {
          val failure = mapImportFailure(e)
          _importFailureState.value = failure
          _bannerNotice.value = "${failure.title}: ${failure.message}"
        } finally {
          _isImporting.value = false
          _importStatusMessage.value = ""
          _importProgressState.value = null
        }
      }
  }

  fun retryLastImport(onNavigateToTransform: () -> Unit) {
    when {
      lastImportUris.isNotEmpty() -> importFiles(lastImportUris, onNavigateToTransform)
      lastImportTreeUri != null -> importDirectoryTree(lastImportTreeUri!!, onNavigateToTransform)
      else -> _importFailureState.value = null
    }
  }

  fun dismissImportError() {
    _importFailureState.value = null
  }

  fun clearCacheForImportRecovery() {
    viewModelScope.launch {
      val freed = repository.clearExportCache()
      refreshSystemStatus()
      _bannerNotice.value = "Freed ${freed / 1024} KB from export cache."
    }
  }

  private fun mapImportFailure(e: Exception): ImportFailureState {
    val msg = e.localizedMessage ?: "Unknown import failure."
    return when (e) {
      is InsufficientStorageException ->
        ImportFailureState(
          title = "Insufficient Storage Space",
          message = msg,
          isStorageError = true,
          canRetry = true,
        )
      is ZipBombDetectedException ->
        ImportFailureState(
          title = "Suspicious Archive Blocked",
          message = msg,
          isZipBomb = true,
          canRetry = false,
        )
      is CorruptedArchiveException ->
        ImportFailureState(
          title = "Corrupted or Truncated Archive",
          message = msg,
          isCorruptedArchive = true,
          canRetry = true,
        )
      else ->
        ImportFailureState(
          title = "Import Failed",
          message = msg,
          canRetry = lastImportUris.isNotEmpty() || lastImportTreeUri != null,
        )
    }
  }

  fun cancelImport() {
    importJob?.cancel()
  }

  fun requestTransformation(
    scope: MigrationScope,
    customInstructions: String,
    useCloudAi: Boolean,
    retryFailedOnly: Boolean = false,
  ) {
    val prefs = userPreferences.value
    val files = activeProjectFiles.value
    if (useCloudAi && prefs.aiProviderMode != AiProviderMode.LOCAL_ONLY && prefs.requirePrivacyApproval) {
      val count =
        when (scope) {
          MigrationScope.FULL_PROJECT -> files.count { !it.isBinary }
          MigrationScope.SINGLE_FILE -> if (_selectedSourceFile.value != null) 1 else 0
          MigrationScope.SELECTED_DIRECTORY -> files.count { !it.isBinary }
        }
      _pendingAiApproval.value =
        PendingAiApproval(scope, count, customInstructions, retryFailedOnly)
    } else {
      executeTransformation(scope, customInstructions, useCloudAi, retryFailedOnly)
    }
  }

  fun confirmAiApproval(useCloudAi: Boolean) {
    val req = _pendingAiApproval.value ?: return
    _pendingAiApproval.value = null
    executeTransformation(req.scope, req.customInstructions, useCloudAi, req.retryFailedOnly)
  }

  fun dismissAiApproval() {
    _pendingAiApproval.value = null
  }

  private fun executeTransformation(
    scope: MigrationScope,
    customInstructions: String,
    useCloudAi: Boolean,
    retryFailedOnly: Boolean,
  ) {
    val project = activeProject.value ?: return
    val files = activeProjectFiles.value
    val deps = UniversalImporter.decodeDependenciesJson(project.dependenciesJson)
    val apkReport = UniversalImporter.decodeApkReportJson(project.apkReportJson)
    val selectedPath = _selectedSourceFile.value?.relativePath
    val selectedDirPrefix = selectedPath?.substringBeforeLast('/', "")?.let { if (it.isEmpty()) "" else "$it/" }

    transformJob?.cancel()
    transformJob =
      viewModelScope.launch {
        _isConverting.value = true
        try {
          val result =
            conversionPipeline.runConversion(
              project = project,
              allFiles = files,
              dependencies = deps,
              apkReport = apkReport,
              scope = scope,
              selectedFilePath = selectedPath,
              selectedDirectoryPrefix = selectedDirPrefix,
              customInstructions = customInstructions,
              useCloudAi = useCloudAi,
              retryFailedOnly = retryFailedOnly,
              prefs = userPreferences.value,
            ) { progress ->
              _conversionProgress.value = progress
            }
          repository.saveConversionResult(
            project = project,
            run = result.run,
            updatedFiles = result.updatedFiles,
            diagnostics = result.diagnostics,
          )
          refreshGeneratedRustTree(project)
          _selectedSourceFile.value?.let { current ->
            result.updatedFiles.firstOrNull { it.relativePath == current.relativePath }?.let {
              selectSourceFile(it)
            }
          }
          _bannerNotice.value = "Transformation finished (${result.run.status})."
        } catch (e: CancellationException) {
          _bannerNotice.value = "Transformation cancelled."
        } catch (e: Exception) {
          _bannerNotice.value = "Transformation failed: ${e.localizedMessage}"
        } finally {
          _isConverting.value = false
        }
      }
  }

  fun cancelTransformation() {
    transformJob?.cancel()
  }

  fun revertLastTransformation() {
    val project = activeProject.value ?: return
    viewModelScope.launch {
      val reverted = conversionPipeline.revertLastConversion(project)
      if (reverted) {
        refreshGeneratedRustTree(project)
        _selectedRustPath.value?.let { selectRustFile(it) }
        _bannerNotice.value = "Reverted Rust output to previous snapshot."
      } else {
        _bannerNotice.value = "No previous conversion snapshot available to revert."
      }
    }
  }

  fun requestBuild(profile: BuildProfile, target: RustTarget) {
    val prefs = userPreferences.value
    if (prefs.requireBuildApproval) {
      _pendingBuildApproval.value = PendingBuildApproval(profile, target)
    } else {
      executeBuild(profile, target)
    }
  }

  fun confirmBuildApproval() {
    val pending = _pendingBuildApproval.value ?: return
    _pendingBuildApproval.value = null
    executeBuild(pending.profile, pending.target)
  }

  fun dismissBuildApproval() {
    _pendingBuildApproval.value = null
  }

  private fun executeBuild(profile: BuildProfile, target: RustTarget) {
    val project = activeProject.value ?: return
    buildJob?.cancel()
    buildJob =
      viewModelScope.launch {
        _isBuilding.value = true
        _liveBuildLogs.value = ""
        _aiDiagnosticAnalysis.value = null
        try {
          val result =
            toolchainManager.runBuildOrStaticVerify(
              rustDir = File(project.rustOutputPath),
              profile = profile,
              target = target,
              customBinDir = userPreferences.value.customToolchainPath,
            ) { line ->
              _liveBuildLogs.value = _liveBuildLogs.value + line + "\n"
            }
          val buildEntity =
            BuildRunEntity(
              id = UUID.randomUUID().toString(),
              projectId = project.id,
              profile = profile.label,
              targetTriple = target.triple,
              status = result.status,
              exitCode = result.exitCode,
              durationMs = result.durationMs,
              logs = result.logs,
              outputArtifactPath = result.artifactPath,
              createdAt = System.currentTimeMillis(),
            )
          repository.saveBuildRun(buildEntity)
          refreshGeneratedRustTree(project)
          _bannerNotice.value = "Build / Verification finished: ${result.status}"
        } catch (e: CancellationException) {
          toolchainManager.cancelActiveBuild()
          _liveBuildLogs.value += "\n[Cancelled by user]\n"
        } catch (e: Exception) {
          _liveBuildLogs.value += "\n[Build error] ${e.localizedMessage}\n"
        } finally {
          _isBuilding.value = false
        }
      }
  }

  fun cancelBuild() {
    toolchainManager.cancelActiveBuild()
    buildJob?.cancel()
  }

  fun analyzeBuildLogsWithAi() {
    val project = activeProject.value ?: return
    val logs = _liveBuildLogs.value.ifBlank { activeProjectBuilds.value.firstOrNull()?.logs.orEmpty() }
    if (logs.isBlank()) {
      _bannerNotice.value = "Run a Cargo build or static check first to analyze logs."
      return
    }
    viewModelScope.launch {
      _isAnalyzingLogs.value = true
      try {
        val cargoToml = repository.readTextFilePreview(project.rustOutputPath, "Cargo.toml")
        _aiDiagnosticAnalysis.value =
          aiOrchestrator.analyzeBuildDiagnostics(userPreferences.value, logs, cargoToml)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        _aiDiagnosticAnalysis.value = "Diagnostic AI error: ${e.localizedMessage}"
      } finally {
        _isAnalyzingLogs.value = false
      }
    }
  }

  fun exportProjectToUri(uri: Uri) {
    val project = activeProject.value ?: return
    viewModelScope.launch {
      try {
        val count =
          exportManager.exportProjectToUri(
            destinationUri = uri,
            project = project,
            files = activeProjectFiles.value,
            dependencies = UniversalImporter.decodeDependenciesJson(project.dependenciesJson),
            apkReport = UniversalImporter.decodeApkReportJson(project.apkReportJson),
            latestBuild = activeProjectBuilds.value.firstOrNull(),
            warnings = decodeWarnings(project.warningsJson),
          )
        _bannerNotice.value = "Exported $count files (including README.md) to ZIP."
      } catch (e: Exception) {
        _bannerNotice.value = "Export failed: ${e.localizedMessage}"
      }
    }
  }

  suspend fun createShareableExportZip(): File? {
    val project = activeProject.value ?: return null
    return runCatching {
        exportManager.exportProjectToShareCache(
          project = project,
          files = activeProjectFiles.value,
          dependencies = UniversalImporter.decodeDependenciesJson(project.dependenciesJson),
          apkReport = UniversalImporter.decodeApkReportJson(project.apkReportJson),
          latestBuild = activeProjectBuilds.value.firstOrNull(),
          warnings = decodeWarnings(project.warningsJson),
        )
      }
      .getOrNull()
  }

  // Project Manager actions
  fun setSearchQuery(q: String) {
    _searchQuery.value = q
  }

  fun setProjectFilter(f: ProjectFilter) {
    _projectFilter.value = f
  }

  fun setProjectSort(s: ProjectSortOrder) {
    _projectSort.value = s
  }

  fun renameProject(id: String, name: String) {
    viewModelScope.launch { repository.renameProject(id, name) }
  }

  fun duplicateProject(id: String) {
    viewModelScope.launch {
      val copy = repository.duplicateProject(id)
      if (copy != null) {
        _bannerNotice.value = "Duplicated project as ${copy.name}."
      }
    }
  }

  fun toggleArchiveProject(id: String, archived: Boolean) {
    viewModelScope.launch { repository.setArchived(id, archived) }
  }

  fun deleteProject(id: String) {
    viewModelScope.launch {
      repository.deleteProject(id)
      if (_selectedProjectId.value == id) {
        _selectedProjectId.value = null
      }
      refreshSystemStatus()
      _bannerNotice.value = "Deleted project and isolated workspace."
    }
  }

  // Settings mutations
  fun setThemeMode(mode: ThemeMode) = viewModelScope.launch { prefsRepo.updateThemeMode(mode) }

  fun setAiProvider(mode: AiProviderMode) =
    viewModelScope.launch { prefsRepo.updateAiProvider(mode) }

  fun setGeminiModel(model: GeminiModelOption) =
    viewModelScope.launch { prefsRepo.updateSelectedModel(model) }

  fun setCustomApiKey(key: String) = viewModelScope.launch { prefsRepo.updateCustomApiKey(key) }

  fun setPrivacyApproval(required: Boolean) =
    viewModelScope.launch { prefsRepo.updatePrivacyApproval(required) }

  fun setLocalFirst(enabled: Boolean) = viewModelScope.launch { prefsRepo.updateLocalFirst(enabled) }

  fun setExcludeSecrets(enabled: Boolean) =
    viewModelScope.launch { prefsRepo.updateExcludeSecrets(enabled) }

  fun setMaxAiRequests(limit: Int) = viewModelScope.launch { prefsRepo.updateMaxAiRequests(limit) }

  fun setDefaultBuildProfile(profile: BuildProfile) =
    viewModelScope.launch { prefsRepo.updateDefaultBuildProfile(profile) }

  fun setDefaultTarget(target: RustTarget) =
    viewModelScope.launch { prefsRepo.updateDefaultTarget(target) }

  fun setCustomToolchainPath(path: String) =
    viewModelScope.launch {
      prefsRepo.updateCustomToolchainPath(path)
      refreshSystemStatus()
    }

  fun setAutoGenerateTests(enabled: Boolean) =
    viewModelScope.launch { prefsRepo.updateAutoGenerateTests(enabled) }

  fun setAutoGenerateReadme(enabled: Boolean) =
    viewModelScope.launch { prefsRepo.updateAutoGenerateReadme(enabled) }

  fun setRequireBuildApproval(required: Boolean) =
    viewModelScope.launch { prefsRepo.updateRequireBuildApproval(required) }

  fun clearExportCache() {
    viewModelScope.launch {
      val freed = repository.clearExportCache()
      refreshSystemStatus()
      _bannerNotice.value = "Cleared ${freed / 1024} KB from export cache."
    }
  }

  fun sessionAiCount(): Int = aiOrchestrator.sessionRequestCount()

  fun decodeDependencies(json: String): List<DependencyMapping> =
    UniversalImporter.decodeDependenciesJson(json)

  fun decodeApkReport(json: String?): ApkInspectionReport? =
    UniversalImporter.decodeApkReportJson(json)

  fun decodeWarnings(json: String): List<String> {
    return runCatching {
        val arr = org.json.JSONArray(json)
        (0 until arr.length()).map { arr.optString(it) }
      }
      .getOrDefault(emptyList())
  }
}
