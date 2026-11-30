package com.example.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Transform
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.BuildRunEntity
import com.example.data.local.ProjectEntity
import com.example.data.model.DeviceResources
import com.example.data.model.ImportFailureState
import com.example.data.model.ImportProgressState
import com.example.data.model.ProjectFormat
import com.example.data.model.ToolchainStatus
import com.example.data.model.UserPreferences
import com.example.ui.components.BadgeTone
import com.example.ui.components.CrabBrandAvatar
import com.example.ui.components.EditorialCard
import com.example.ui.components.EmptyWorkspacePrompt
import com.example.ui.components.StatusPill
import com.example.ui.components.formatByteSize

@Composable
fun HomeScreen(
  projects: List<ProjectEntity>,
  recentBuilds: List<BuildRunEntity>,
  toolchainStatus: ToolchainStatus?,
  deviceResources: DeviceResources?,
  preferences: UserPreferences,
  isImporting: Boolean,
  importStatusMessage: String,
  importProgress: ImportProgressState? = null,
  importFailure: ImportFailureState? = null,
  onImportArchiveOrApk: () -> Unit,
  onImportSourceFiles: () -> Unit,
  onImportFolder: () -> Unit,
  onCancelImport: () -> Unit,
  onRetryImport: () -> Unit = {},
  onClearCacheForRecovery: () -> Unit = {},
  onDismissImportError: () -> Unit = {},
  onOpenProject: (String) -> Unit,
  onNavigateToProjects: () -> Unit,
  onNavigateToBuild: () -> Unit,
) {
  val activeProjects = projects.filter { !it.isArchived }

  LazyColumn(
    modifier = Modifier.fillMaxSize().testTag("home_screen"),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(16.dp),
  ) {
    // Header & Brand Identity
    item {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          CrabBrandAvatar(size = 44.dp)
          Spacer(modifier = Modifier.width(12.dp))
          Column {
            Text(
              text = "RUST ANYTHING",
              style = MaterialTheme.typography.titleLarge,
              color = MaterialTheme.colorScheme.onBackground,
            )
            Text(
              text = stringResource(R.string.app_tagline),
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.primary,
            )
          }
        }
        StatusPill(
          text = preferences.aiProviderMode.label.substringBefore(" ("),
          tone = BadgeTone.CORAL,
        )
      }
    }

    // Workbench Hero Banner Card
    item {
      EditorialCard {
        Image(
          painter = painterResource(id = R.drawable.img_workbench_banner),
          contentDescription = stringResource(R.string.cd_workbench_banner),
          modifier =
            Modifier.fillMaxWidth()
              .height(132.dp)
              .clip(MaterialTheme.shapes.small),
          contentScale = ContentScale.Crop,
        )
        Spacer(modifier = Modifier.height(12.dp))
        Text(
          text = "Mobile Software Transformation Platform",
          style = MaterialTheme.typography.titleMedium,
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
          text =
            "Import APKs, archives, repositories, or source files via Android SAF. Inspect DEX/ELF binaries, lower to shared IR, migrate to idiomatic Rust, and export Cargo + JNI workspaces.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.height(14.dp))

        if (isImporting) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text(
              text = importProgress?.stage?.label ?: "Importing Workspace",
              style = MaterialTheme.typography.labelMedium,
              color = MaterialTheme.colorScheme.primary,
              modifier = Modifier.weight(1f),
            )
            StatusPill(
              text = if (importProgress?.isLargeApkMode == true) "Large APK Mode" else "Standard Mode",
              tone = BadgeTone.CORAL,
            )
          }
          if (importProgress != null && importProgress.fileName.isNotBlank()) {
            Spacer(modifier = Modifier.height(4.dp))
            val sizeText =
              if (importProgress.fileSizeBytes > 0L) " • ${formatByteSize(importProgress.fileSizeBytes)}"
              else ""
            Text(
              text = "${importProgress.fileName}$sizeText",
              style = MaterialTheme.typography.bodySmall,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
          Spacer(modifier = Modifier.height(4.dp))
          Text(
            text = importStatusMessage.ifBlank { "Importing workspace..." },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Spacer(modifier = Modifier.height(8.dp))
          Text(
            text = "Extraction (${importProgress?.extractionPercent ?: 0}%)",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Spacer(modifier = Modifier.height(2.dp))
          if (importProgress != null && importProgress.extractionPercent > 0) {
            LinearProgressIndicator(
              progress = { importProgress.extractionPercent / 100f },
              modifier = Modifier.fillMaxWidth(),
            )
          } else {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
          }
          Spacer(modifier = Modifier.height(6.dp))
          Text(
            text = "Analysis (${importProgress?.analysisPercent ?: 0}%)",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Spacer(modifier = Modifier.height(2.dp))
          LinearProgressIndicator(
            progress = { (importProgress?.analysisPercent ?: 0) / 100f },
            modifier = Modifier.fillMaxWidth(),
          )
          if (importProgress != null && (importProgress.totalRamMb > 0L || importProgress.availableStorageMb > 0L)) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
              text =
                "RAM: ${importProgress.usedRamMb} / ${importProgress.totalRamMb} MB • Free Storage: ${importProgress.availableStorageMb} MB",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          Spacer(modifier = Modifier.height(10.dp))
          OutlinedButton(
            onClick = onCancelImport,
            modifier = Modifier.fillMaxWidth().testTag("cancel_import_button"),
          ) {
            Text("Cancel Import")
          }
        } else {
          if (importFailure != null) {
            EditorialCard(modifier = Modifier.testTag("import_error_card")) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Text(
                  text = importFailure.title,
                  style = MaterialTheme.typography.titleSmall,
                  color = MaterialTheme.colorScheme.error,
                  modifier = Modifier.weight(1f),
                )
                StatusPill(
                  text =
                    when {
                      importFailure.isZipBomb -> "Blocked"
                      importFailure.isStorageError -> "Storage"
                      else -> "Error"
                    },
                  tone = BadgeTone.WARNING,
                )
              }
              Spacer(modifier = Modifier.height(4.dp))
              Text(
                text = importFailure.message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
              Spacer(modifier = Modifier.height(8.dp))
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                if (importFailure.canRetry) {
                  OutlinedButton(
                    onClick = onRetryImport,
                    modifier = Modifier.weight(1f),
                  ) {
                    Text("Retry", maxLines = 1)
                  }
                }
                if (importFailure.isStorageError) {
                  OutlinedButton(
                    onClick = onClearCacheForRecovery,
                    modifier = Modifier.weight(1f),
                  ) {
                    Text("Free Cache", maxLines = 1)
                  }
                }
                TextButton(onClick = onDismissImportError) {
                  Text("Dismiss", maxLines = 1)
                }
              }
            }
            Spacer(modifier = Modifier.height(10.dp))
          }
          Button(
            onClick = onImportArchiveOrApk,
            modifier = Modifier.fillMaxWidth().testTag("import_apk_archive_button"),
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
          ) {
            Icon(Icons.Default.Android, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Text("Import APK, AAB, ZIP or TAR")
          }
          Spacer(modifier = Modifier.height(8.dp))
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            FilledTonalButton(
              onClick = onImportFolder,
              modifier = Modifier.weight(1f).testTag("import_folder_button"),
            ) {
              Icon(
                Icons.Default.CreateNewFolder,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
              )
              Spacer(modifier = Modifier.width(6.dp))
              Text("Folder", maxLines = 1)
            }
            OutlinedButton(
              onClick = onImportSourceFiles,
              modifier = Modifier.weight(1f).testTag("import_source_files_button"),
            ) {
              Icon(
                Icons.Default.Description,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
              )
              Spacer(modifier = Modifier.width(6.dp))
              Text("Source File(s)", maxLines = 1)
            }
          }
        }
      }
    }

    // Platform Telemetry Strip
    item {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        EditorialCard(modifier = Modifier.weight(1f)) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
              Icons.Default.Transform,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.primary,
              modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text("Projects", style = MaterialTheme.typography.labelMedium)
          }
          Spacer(modifier = Modifier.height(6.dp))
          Text("${activeProjects.size}", style = MaterialTheme.typography.headlineSmall)
          Text(
            text = "${projects.count { it.status == "TRANSFORMED" }} migrated",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }

        EditorialCard(modifier = Modifier.weight(1f)) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
              Icons.Default.Build,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.primary,
              modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text("Toolchain", style = MaterialTheme.typography.labelMedium)
          }
          Spacer(modifier = Modifier.height(6.dp))
          Text(
            text = if (toolchainStatus?.cargoAvailable == true) "Cargo Ready" else "Static Verifier",
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          Text(
            text =
              toolchainStatus?.deviceAbis?.firstOrNull()?.let { "ABI: $it" }
                ?: "Probing device...",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    }

    // Device Resources & AI Routing Summary
    item {
      EditorialCard(
        modifier = Modifier.clickable(onClick = onNavigateToBuild).testTag("device_telemetry_card")
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
              Icons.Default.Memory,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text("Device & Engine Status", style = MaterialTheme.typography.titleSmall)
          }
          Icon(
            Icons.AutoMirrored.Filled.ArrowForward,
            contentDescription = "Open Build Console",
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
          )
        }
        Spacer(modifier = Modifier.height(8.dp))
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Text(
            text =
              "RAM: ${deviceResources?.availableRamMb ?: 0} / ${deviceResources?.totalRamMb ?: 0} MB",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Text(
            text = "Free Storage: ${deviceResources?.freeStorageMb ?: 0} MB",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
          Icon(
            Icons.Default.Psychology,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(16.dp),
          )
          Spacer(modifier = Modifier.width(6.dp))
          Text(
            text =
              "Hybrid AI: ${preferences.selectedModel.label} • ${if (preferences.localFirstEnabled) "Local-first routing" else "AI-assisted"}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    }

    // Recent Projects Section
    item {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text("Recent Projects", style = MaterialTheme.typography.titleMedium)
        if (projects.isNotEmpty()) {
          TextButton(onClick = onNavigateToProjects) { Text("View All") }
        }
      }
    }

    if (activeProjects.isEmpty()) {
      item {
        EmptyWorkspacePrompt(
          icon = Icons.Default.Code,
          title = "No Imported Projects Yet",
          subtitle =
            "Tap \"Import APK, AAB, ZIP or TAR\", \"Folder\", or \"Source File(s)\" above to inspect and transform real software.",
        )
      }
    } else {
      items(activeProjects.take(5), key = { it.id }) { proj ->
        val fmt =
          runCatching { ProjectFormat.valueOf(proj.originalFormat).displayName }
            .getOrDefault(proj.originalFormat)
        EditorialCard(
          modifier =
            Modifier.clickable { onOpenProject(proj.id) }.testTag("recent_project_${proj.id}")
        ) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = proj.name,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
              Spacer(modifier = Modifier.height(2.dp))
              Text(
                text = "$fmt • ${proj.fileCount} files • ${formatByteSize(proj.totalBytes)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            StatusPill(
              text = proj.status,
              tone =
                when (proj.status) {
                  "TRANSFORMED" -> BadgeTone.SUCCESS
                  "PARTIAL" -> BadgeTone.WARNING
                  else -> BadgeTone.INFO
                },
            )
          }
          Spacer(modifier = Modifier.height(6.dp))
          Text(
            text = proj.architectureSummary,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
    }

    if (recentBuilds.isNotEmpty()) {
      item {
        Text("Latest Build / Verification", style = MaterialTheme.typography.titleMedium)
        Spacer(modifier = Modifier.height(6.dp))
        val b = recentBuilds.first()
        EditorialCard {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
              Icon(Icons.Default.Archive, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(modifier = Modifier.width(8.dp))
              Text("${b.profile} (${b.targetTriple})", style = MaterialTheme.typography.titleSmall)
            }
            StatusPill(
              text = b.status,
              tone = if (b.status == "SUCCEEDED") BadgeTone.SUCCESS else BadgeTone.WARNING,
            )
          }
        }
      }
    }
  }
}
