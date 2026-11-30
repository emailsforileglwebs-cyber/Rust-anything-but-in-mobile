package com.example

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Transform
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Transform
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.engine.ai.configureAppCheck
import com.example.ui.AppTab
import com.example.ui.MainViewModel
import com.example.ui.components.BrandSplashOverlay
import com.example.ui.screens.BuildScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.ProjectsScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.TransformScreen
import com.example.ui.theme.RustAnythingTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)

    // Mandatory Step 1: Configure Firebase App Check with launch intent before UI/ViewModels
    configureAppCheck(this, intent)

    enableEdgeToEdge()
    setContent {
      val vm: MainViewModel = viewModel()
      val prefs by vm.userPreferences.collectAsStateWithLifecycle()

      RustAnythingTheme(themeMode = prefs.themeMode) {
        RustAnythingAppShell(vm = vm)
      }
    }
  }
}

@Composable
fun RustAnythingAppShell(vm: MainViewModel) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val navController = rememberNavController()
  val snackbarHostState = remember { SnackbarHostState() }

  var showSplash by remember { mutableStateOf(true) }
  var showImportChooser by remember { mutableStateOf(false) }

  LaunchedEffect(Unit) {
    delay(850L)
    showSplash = false
  }

  val prefs by vm.userPreferences.collectAsStateWithLifecycle()
  val allProjects by vm.allProjects.collectAsStateWithLifecycle()
  val filteredProjects by vm.filteredProjects.collectAsStateWithLifecycle()
  val activeProject by vm.activeProject.collectAsStateWithLifecycle()
  val activeFiles by vm.activeProjectFiles.collectAsStateWithLifecycle()
  val activeRuns by vm.activeProjectRuns.collectAsStateWithLifecycle()
  val activeBuilds by vm.activeProjectBuilds.collectAsStateWithLifecycle()
  val recentBuilds by vm.allBuilds.collectAsStateWithLifecycle()
  val diagnostics by vm.activeProjectDiagnostics.collectAsStateWithLifecycle()
  val aiActivity by vm.aiActivityLog.collectAsStateWithLifecycle()

  val selectedSourceFile by vm.selectedSourceFile.collectAsStateWithLifecycle()
  val selectedRustPath by vm.selectedRustPath.collectAsStateWithLifecycle()
  val sourcePreview by vm.sourcePreviewText.collectAsStateWithLifecycle()
  val rustPreview by vm.rustPreviewText.collectAsStateWithLifecycle()
  val diffLines by vm.diffLines.collectAsStateWithLifecycle()
  val generatedRustTree by vm.generatedRustTree.collectAsStateWithLifecycle()

  val isImporting by vm.isImporting.collectAsStateWithLifecycle()
  val importStatus by vm.importStatusMessage.collectAsStateWithLifecycle()
  val importProgressState by vm.importProgressState.collectAsStateWithLifecycle()
  val importFailureState by vm.importFailureState.collectAsStateWithLifecycle()
  val isConverting by vm.isConverting.collectAsStateWithLifecycle()
  val conversionProgress by vm.conversionProgress.collectAsStateWithLifecycle()
  val isBuilding by vm.isBuilding.collectAsStateWithLifecycle()
  val liveBuildLogs by vm.liveBuildLogs.collectAsStateWithLifecycle()
  val aiDiagAnalysis by vm.aiDiagnosticAnalysis.collectAsStateWithLifecycle()
  val isAnalyzingLogs by vm.isAnalyzingLogs.collectAsStateWithLifecycle()
  val toolchainStatus by vm.toolchainStatus.collectAsStateWithLifecycle()
  val deviceResources by vm.deviceResources.collectAsStateWithLifecycle()
  val readmePreview by vm.readmePreview.collectAsStateWithLifecycle()
  val bannerNotice by vm.bannerNotice.collectAsStateWithLifecycle()
  val pendingAiApproval by vm.pendingAiApproval.collectAsStateWithLifecycle()
  val pendingBuildApproval by vm.pendingBuildApproval.collectAsStateWithLifecycle()

  val searchQuery by vm.searchQuery.collectAsStateWithLifecycle()
  val projectFilter by vm.projectFilter.collectAsStateWithLifecycle()
  val projectSort by vm.projectSort.collectAsStateWithLifecycle()

  LaunchedEffect(bannerNotice) {
    val msg = bannerNotice ?: return@LaunchedEffect
    snackbarHostState.showSnackbar(msg)
    vm.dismissBannerNotice()
  }

  fun navigateToTab(tab: AppTab) {
    navController.navigate(tab.route) {
      popUpTo(navController.graph.findStartDestination().id) { saveState = true }
      launchSingleTop = true
      restoreState = true
    }
  }

  // Android Storage Access Framework Launchers (Zero-permission)
  val archiveLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
      if (uri != null) {
        vm.importFiles(listOf(uri)) { navigateToTab(AppTab.TRANSFORM) }
      }
    }

  val sourceFilesLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
      if (uris.isNotEmpty()) {
        vm.importFiles(uris) { navigateToTab(AppTab.TRANSFORM) }
      }
    }

  val folderLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { treeUri ->
      if (treeUri != null) {
        vm.importDirectoryTree(treeUri) { navigateToTab(AppTab.TRANSFORM) }
      }
    }

  val exportZipLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) {
      uri ->
      if (uri != null) {
        vm.exportProjectToUri(uri)
      }
    }

  val backStackEntry by navController.currentBackStackEntryAsState()
  val currentRoute = backStackEntry?.destination?.route ?: AppTab.HOME.route

  Box(modifier = Modifier.fillMaxSize()) {
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
      val useNavRail = maxWidth >= 700.dp

      Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        bottomBar = {
          if (!useNavRail) {
            NavigationBar(
              containerColor = MaterialTheme.colorScheme.surface,
              tonalElevation = 0.dp,
            ) {
              AppTab.entries.forEach { tab ->
                val selected = currentRoute == tab.route
                NavigationBarItem(
                  selected = selected,
                  onClick = { navigateToTab(tab) },
                  icon = {
                    Icon(
                      imageVector = tabIcon(tab, selected),
                      contentDescription = tab.label,
                    )
                  },
                  label = { Text(tab.label, maxLines = 1) },
                  colors =
                    NavigationBarItemDefaults.colors(
                      selectedIconColor = MaterialTheme.colorScheme.primary,
                      selectedTextColor = MaterialTheme.colorScheme.primary,
                      indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                    ),
                  modifier = Modifier.testTag("nav_tab_${tab.route}"),
                )
              }
            }
          }
        },
      ) { innerPadding ->
        Row(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
          if (useNavRail) {
            NavigationRail(containerColor = MaterialTheme.colorScheme.surface) {
              AppTab.entries.forEach { tab ->
                val selected = currentRoute == tab.route
                NavigationRailItem(
                  selected = selected,
                  onClick = { navigateToTab(tab) },
                  icon = {
                    Icon(
                      imageVector = tabIcon(tab, selected),
                      contentDescription = tab.label,
                    )
                  },
                  label = { Text(tab.label) },
                  modifier = Modifier.testTag("rail_tab_${tab.route}"),
                )
              }
            }
          }

          NavHost(
            navController = navController,
            startDestination = AppTab.HOME.route,
            modifier = Modifier.weight(1f).fillMaxSize(),
          ) {
            composable(AppTab.HOME.route) {
              HomeScreen(
                projects = allProjects,
                recentBuilds = recentBuilds,
                toolchainStatus = toolchainStatus,
                deviceResources = deviceResources,
                preferences = prefs,
                isImporting = isImporting,
                importStatusMessage = importStatus,
                importProgress = importProgressState,
                importFailure = importFailureState,
                onImportArchiveOrApk = {
                  archiveLauncher.launch(
                    arrayOf(
                      "application/vnd.android.package-archive",
                      "application/zip",
                      "application/x-tar",
                      "application/gzip",
                      "application/octet-stream",
                      "*/*",
                    )
                  )
                },
                onImportSourceFiles = { sourceFilesLauncher.launch(arrayOf("*/*")) },
                onImportFolder = { folderLauncher.launch(null) },
                onCancelImport = { vm.cancelImport() },
                onRetryImport = { vm.retryLastImport { navigateToTab(AppTab.TRANSFORM) } },
                onClearCacheForRecovery = { vm.clearCacheForImportRecovery() },
                onDismissImportError = { vm.dismissImportError() },
                onOpenProject = { id ->
                  vm.selectProject(id)
                  navigateToTab(AppTab.TRANSFORM)
                },
                onNavigateToProjects = { navigateToTab(AppTab.PROJECTS) },
                onNavigateToBuild = { navigateToTab(AppTab.BUILD) },
              )
            }

            composable(AppTab.PROJECTS.route) {
              ProjectsScreen(
                projects = filteredProjects,
                activeProjectId = activeProject?.id,
                searchQuery = searchQuery,
                filter = projectFilter,
                sortOrder = projectSort,
                onSearchChange = vm::setSearchQuery,
                onFilterChange = vm::setProjectFilter,
                onSortChange = vm::setProjectSort,
                onImportClick = { showImportChooser = true },
                onSelectProject = { id ->
                  vm.selectProject(id)
                  navigateToTab(AppTab.TRANSFORM)
                },
                onRenameProject = vm::renameProject,
                onDuplicateProject = vm::duplicateProject,
                onArchiveProject = vm::toggleArchiveProject,
                onExportProject = { id ->
                  vm.selectProject(id)
                  val name =
                    allProjects.firstOrNull { it.id == id }?.name?.replace(' ', '_') ?: "rust_export"
                  exportZipLauncher.launch("${name}_rust.zip")
                },
                onDeleteProject = vm::deleteProject,
              )
            }

            composable(AppTab.TRANSFORM.route) {
              val deps =
                activeProject?.let { vm.decodeDependencies(it.dependenciesJson) } ?: emptyList()
              val apkReport = activeProject?.let { vm.decodeApkReport(it.apkReportJson) }
              val warnings =
                activeProject?.let { vm.decodeWarnings(it.warningsJson) } ?: emptyList()

              TransformScreen(
                project = activeProject,
                files = activeFiles,
                generatedRustTree = generatedRustTree,
                dependencies = deps,
                apkReport = apkReport,
                warnings = warnings,
                runs = activeRuns,
                diagnostics = diagnostics,
                aiActivityLog = aiActivity,
                selectedSourceFile = selectedSourceFile,
                selectedRustPath = selectedRustPath,
                sourcePreview = sourcePreview,
                rustPreview = rustPreview,
                diffLines = diffLines,
                isConverting = isConverting,
                conversionProgress = conversionProgress,
                preferences = prefs,
                onSelectSourceFile = vm::selectSourceFile,
                onSelectRustFile = vm::selectRustFile,
                onRunConversion = vm::requestTransformation,
                onCancelConversion = vm::cancelTransformation,
                onRevertConversion = vm::revertLastTransformation,
              )
            }

            composable(AppTab.BUILD.route) {
              BuildScreen(
                project = activeProject,
                buildHistory = activeBuilds,
                toolchainStatus = toolchainStatus,
                deviceResources = deviceResources,
                preferences = prefs,
                isBuilding = isBuilding,
                liveLogs = liveBuildLogs,
                readmePreview = readmePreview,
                aiDiagnosticAnalysis = aiDiagAnalysis,
                isAnalyzingLogs = isAnalyzingLogs,
                onRefreshToolchain = vm::refreshSystemStatus,
                onRunBuild = vm::requestBuild,
                onCancelBuild = vm::cancelBuild,
                onAnalyzeLogsWithAi = vm::analyzeBuildLogsWithAi,
                onExportZip = {
                  val name = activeProject?.name?.replace(' ', '_') ?: "rust_export"
                  exportZipLauncher.launch("${name}_rust.zip")
                },
                onShareZip = {
                  scope.launch {
                    val zipFile = vm.createShareableExportZip()
                    if (zipFile != null) {
                      val uri =
                        FileProvider.getUriForFile(
                          context,
                          "${context.packageName}.fileprovider",
                          zipFile,
                        )
                      val shareIntent =
                        Intent(Intent.ACTION_SEND).apply {
                          type = "application/zip"
                          putExtra(Intent.EXTRA_STREAM, uri)
                          addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                      context.startActivity(Intent.createChooser(shareIntent, "Share Rust Workspace"))
                    }
                  }
                },
              )
            }

            composable(AppTab.SETTINGS.route) {
              SettingsScreen(
                preferences = prefs,
                toolchainStatus = toolchainStatus,
                deviceResources = deviceResources,
                sessionAiRequests = vm.sessionAiCount(),
                onSetThemeMode = vm::setThemeMode,
                onSetAiProvider = vm::setAiProvider,
                onSetGeminiModel = vm::setGeminiModel,
                onSetCustomApiKey = vm::setCustomApiKey,
                onSetPrivacyApproval = vm::setPrivacyApproval,
                onSetLocalFirst = vm::setLocalFirst,
                onSetExcludeSecrets = vm::setExcludeSecrets,
                onSetMaxAiRequests = vm::setMaxAiRequests,
                onSetDefaultBuildProfile = vm::setDefaultBuildProfile,
                onSetCustomToolchainPath = vm::setCustomToolchainPath,
                onSetAutoGenerateTests = vm::setAutoGenerateTests,
                onSetRequireBuildApproval = vm::setRequireBuildApproval,
                onClearCache = vm::clearExportCache,
                onRefreshDiagnostics = vm::refreshSystemStatus,
              )
            }
          }
        }
      }
    }

    BrandSplashOverlay(visible = showSplash)
  }

  // Import Type Picker Dialog from Projects FAB
  if (showImportChooser) {
    AlertDialog(
      onDismissRequest = { showImportChooser = false },
      title = { Text("Import Software Project") },
      text = {
        Column {
          Button(
            onClick = {
              showImportChooser = false
              archiveLauncher.launch(arrayOf("*/*"))
            },
            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
          ) {
            Text("APK, AAB, ZIP or TAR Archive")
          }
          OutlinedButton(
            onClick = {
              showImportChooser = false
              folderLauncher.launch(null)
            },
            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
          ) {
            Text("Project Directory (SAF)")
          }
          OutlinedButton(
            onClick = {
              showImportChooser = false
              sourceFilesLauncher.launch(arrayOf("*/*"))
            },
            modifier = Modifier.fillMaxWidth(),
          ) {
            Text("Individual Source Files")
          }
        }
      },
      confirmButton = {},
      dismissButton = {
        TextButton(onClick = { showImportChooser = false }) { Text("Cancel") }
      },
    )
  }

  // AI Privacy Confirmation Dialog
  pendingAiApproval?.let { req ->
    AlertDialog(
      onDismissRequest = vm::dismissAiApproval,
      title = { Text("Cloud AI Privacy Approval") },
      text = {
        Text(
          "Hybrid AI (${prefs.selectedModel.label}) will receive selective context from complex modules in ${req.scope.label} (${req.fileCount} candidate files). Secrets and .env files are ${if (prefs.excludeSecretsFromAi) "redacted/blocked" else "not filtered"}."
        )
      },
      confirmButton = {
        Button(onClick = { vm.confirmAiApproval(useCloudAi = true) }) {
          Text("Approve & Run")
        }
      },
      dismissButton = {
        Row {
          TextButton(onClick = { vm.confirmAiApproval(useCloudAi = false) }) {
            Text("Local Only")
          }
          TextButton(onClick = vm::dismissAiApproval) { Text("Cancel") }
        }
      },
    )
  }

  // Build Execution Approval Dialog (Untrusted Script Protection)
  pendingBuildApproval?.let { req ->
    AlertDialog(
      onDismissRequest = vm::dismissBuildApproval,
      title = { Text("Confirm Build Execution") },
      text = {
        Text(
          "Execute ${req.profile.label} Cargo build / static verifier for target `${req.target.triple}`? Imported upstream build scripts remain isolated."
        )
      },
      confirmButton = {
        Button(onClick = vm::confirmBuildApproval) { Text("Run Build") }
      },
      dismissButton = {
        TextButton(onClick = vm::dismissBuildApproval) { Text("Cancel") }
      },
    )
  }
}

private fun tabIcon(tab: AppTab, selected: Boolean) =
  when (tab) {
    AppTab.HOME -> if (selected) Icons.Filled.Home else Icons.Outlined.Home
    AppTab.PROJECTS -> if (selected) Icons.Filled.Folder else Icons.Outlined.Folder
    AppTab.TRANSFORM -> if (selected) Icons.Filled.Transform else Icons.Outlined.Transform
    AppTab.BUILD -> if (selected) Icons.Filled.Build else Icons.Outlined.Build
    AppTab.SETTINGS -> if (selected) Icons.Filled.Settings else Icons.Outlined.Settings
  }
