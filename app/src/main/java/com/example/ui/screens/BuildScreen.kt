package com.example.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.local.BuildRunEntity
import com.example.data.local.ProjectEntity
import com.example.data.model.BuildProfile
import com.example.data.model.DeviceResources
import com.example.data.model.RustTarget
import com.example.data.model.ToolchainStatus
import com.example.data.model.UserPreferences
import com.example.ui.components.BadgeTone
import com.example.ui.components.CodeEditorPanel
import com.example.ui.components.EditorialCard
import com.example.ui.components.EmptyWorkspacePrompt
import com.example.ui.components.StatusPill

@Composable
fun BuildScreen(
  project: ProjectEntity?,
  buildHistory: List<BuildRunEntity>,
  toolchainStatus: ToolchainStatus?,
  deviceResources: DeviceResources?,
  preferences: UserPreferences,
  isBuilding: Boolean,
  liveLogs: String,
  readmePreview: String,
  aiDiagnosticAnalysis: String?,
  isAnalyzingLogs: Boolean,
  onRefreshToolchain: () -> Unit,
  onRunBuild: (BuildProfile, RustTarget) -> Unit,
  onCancelBuild: () -> Unit,
  onAnalyzeLogsWithAi: () -> Unit,
  onExportZip: () -> Unit,
  onShareZip: () -> Unit,
) {
  var selectedProfile by remember(preferences.defaultBuildProfile) {
    mutableStateOf(preferences.defaultBuildProfile)
  }
  var selectedTarget by remember(preferences.defaultTarget) {
    mutableStateOf(preferences.defaultTarget)
  }
  var showReadme by remember { mutableStateOf(false) }

  LazyColumn(
    modifier = Modifier.fillMaxSize().testTag("build_screen"),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp),
  ) {
    item {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column {
          Text("Rust Toolchain & Build", style = MaterialTheme.typography.headlineSmall)
          Text(
            text = "Cargo runner, Android NDK targets & ZIP export",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        IconButton(
          onClick = onRefreshToolchain,
          modifier = Modifier.testTag("refresh_toolchain_button"),
        ) {
          Icon(Icons.Default.Refresh, contentDescription = "Refresh toolchain status")
        }
      }
    }

    // Toolchain & Device Hardware Status
    item {
      EditorialCard {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text("Toolchain Status", style = MaterialTheme.typography.titleMedium)
          StatusPill(
            text =
              if (toolchainStatus?.cargoAvailable == true) "Cargo Detected"
              else "Toolchain Missing",
            tone =
              if (toolchainStatus?.cargoAvailable == true) BadgeTone.SUCCESS else BadgeTone.WARNING,
          )
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(
          text =
            "Cargo: ${toolchainStatus?.cargoVersion ?: "Not installed in sandbox PATH"}",
          style = MaterialTheme.typography.bodySmall,
        )
        Text(
          text =
            "Rustc: ${toolchainStatus?.rustcVersion ?: "Not installed in sandbox PATH"}",
          style = MaterialTheme.typography.bodySmall,
        )
        Text(
          text =
            "JNI Core (.so): ${toolchainStatus?.jniNativeLibMessage ?: "Not probed"}",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
          text =
            "Device ABIs: ${toolchainStatus?.deviceAbis?.joinToString(", ") ?: "-"} • RAM Free: ${deviceResources?.availableRamMb ?: 0} MB • Free Disk: ${deviceResources?.freeStorageMb ?: 0} MB",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (toolchainStatus?.installedTargets?.isNotEmpty() == true) {
          Spacer(modifier = Modifier.height(4.dp))
          Text(
            text = "Installed targets: ${toolchainStatus.installedTargets.joinToString(", ")}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
          )
        }
      }
    }

    if (project == null) {
      item {
        EmptyWorkspacePrompt(
          icon = Icons.Default.Build,
          title = "No Project Selected",
          subtitle = "Import and transform a project first to run Cargo builds, static verification, and ZIP export.",
        )
      }
      return@LazyColumn
    }

    // Build Profile & Target Configuration
    item {
      EditorialCard {
        Text("Target & Profile (${project.name})", style = MaterialTheme.typography.titleMedium)
        Spacer(modifier = Modifier.height(8.dp))

        Text("Build Profile", style = MaterialTheme.typography.labelMedium)
        Spacer(modifier = Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          BuildProfile.entries.forEach { profile ->
            FilterChip(
              selected = selectedProfile == profile,
              onClick = { selectedProfile = profile },
              label = { Text(profile.label) },
              modifier = Modifier.testTag("build_profile_${profile.name.lowercase()}"),
            )
          }
        }

        Spacer(modifier = Modifier.height(8.dp))
        Text("Target Architecture", style = MaterialTheme.typography.labelMedium)
        Spacer(modifier = Modifier.height(4.dp))
        Row(
          modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          RustTarget.entries.forEach { target ->
            val supported =
              target == RustTarget.HOST_CHECK ||
                toolchainStatus?.installedTargets?.contains(target.triple) == true
            FilterChip(
              selected = selectedTarget == target,
              onClick = { selectedTarget = target },
              label = {
                Text(
                  if (supported) target.triple else "${target.triple} (probe)",
                  maxLines = 1,
                )
              },
              modifier = Modifier.testTag("rust_target_${target.name.lowercase()}"),
            )
          }
        }

        Spacer(modifier = Modifier.height(12.dp))
        if (isBuilding) {
          LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
          Spacer(modifier = Modifier.height(8.dp))
          OutlinedButton(
            onClick = onCancelBuild,
            modifier = Modifier.fillMaxWidth().testTag("cancel_build_button"),
          ) {
            Icon(Icons.Default.Close, contentDescription = null)
            Spacer(modifier = Modifier.width(6.dp))
            Text("Cancel Build")
          }
        } else {
          Button(
            onClick = { onRunBuild(selectedProfile, selectedTarget) },
            modifier = Modifier.fillMaxWidth().testTag("run_build_button"),
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
          ) {
            Icon(Icons.Default.PlayArrow, contentDescription = null)
            Spacer(modifier = Modifier.width(8.dp))
            Text(
              if (toolchainStatus?.cargoAvailable == true) "Run Cargo Build"
              else "Run Build Probe & Static Verifier"
            )
          }
        }

        Spacer(modifier = Modifier.height(8.dp))
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          OutlinedButton(
            onClick = onExportZip,
            modifier = Modifier.weight(1f).testTag("export_zip_button"),
          ) {
            Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text("Save ZIP", maxLines = 1)
          }
          OutlinedButton(
            onClick = onShareZip,
            modifier = Modifier.weight(1f).testTag("share_zip_button"),
          ) {
            Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text("Share ZIP", maxLines = 1)
          }
        }
      }
    }

    // Live Output / Log Console + AI Log Analyzer
    item {
      val shownLogs = liveLogs.ifBlank { buildHistory.firstOrNull()?.logs.orEmpty() }
      CodeEditorPanel(
        title = "Compiler & Verifier Output",
        code = shownLogs.ifBlank { "// Run Cargo Build or Static Verifier to inspect output logs." },
        badge = buildHistory.firstOrNull()?.status,
      )
      Spacer(modifier = Modifier.height(8.dp))
      OutlinedButton(
        onClick = onAnalyzeLogsWithAi,
        enabled = !isAnalyzingLogs && shownLogs.isNotBlank(),
        modifier = Modifier.fillMaxWidth().testTag("analyze_logs_ai_button"),
      ) {
        Icon(Icons.Default.Psychology, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(modifier = Modifier.width(8.dp))
        Text(if (isAnalyzingLogs) "Analyzing Logs with Gemini..." else "Analyze Diagnostics with Gemini")
      }
    }

    if (!aiDiagnosticAnalysis.isNullOrBlank()) {
      item {
        EditorialCard {
          Text("Gemini Compiler Diagnostic Guidance", style = MaterialTheme.typography.titleMedium)
          Spacer(modifier = Modifier.height(6.dp))
          Text(aiDiagnosticAnalysis, style = MaterialTheme.typography.bodySmall)
        }
      }
    }

    // Toggle Generated README.md Preview
    item {
      OutlinedButton(
        onClick = { showReadme = !showReadme },
        modifier = Modifier.fillMaxWidth().testTag("toggle_readme_preview_button"),
      ) {
        Text(if (showReadme) "Hide Generated README.md" else "Preview Generated README.md")
      }
      if (showReadme) {
        Spacer(modifier = Modifier.height(8.dp))
        CodeEditorPanel(title = "README.md", code = readmePreview, badge = "AUTO DOCS")
      }
    }

    // Build History Queue
    if (buildHistory.isNotEmpty()) {
      item { Text("Build & Verification History", style = MaterialTheme.typography.titleMedium) }
      items(buildHistory, key = { it.id }) { b ->
        EditorialCard {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text("${b.profile} • ${b.targetTriple}", style = MaterialTheme.typography.titleSmall)
            StatusPill(
              text = b.status,
              tone = if (b.status == "SUCCEEDED") BadgeTone.SUCCESS else BadgeTone.WARNING,
            )
          }
          Text(
            text =
              "Duration: ${b.durationMs} ms" +
                (b.exitCode?.let { " • Exit code: $it" } ?: " • Static verifier"),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    }
  }
}
