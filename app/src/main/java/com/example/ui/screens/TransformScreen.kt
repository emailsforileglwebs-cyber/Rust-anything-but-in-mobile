package com.example.ui.screens

import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.automirrored.filled.CompareArrows
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.local.DiagnosticEntity
import com.example.data.local.FileEntryEntity
import com.example.data.local.ProjectEntity
import com.example.data.local.TransformRunEntity
import com.example.data.model.AiActivityEntry
import com.example.data.model.AiProviderMode
import com.example.data.model.ApkInspectionReport
import com.example.data.model.ApkStrategy
import com.example.data.model.DependencyMapping
import com.example.data.model.DiffLine
import com.example.data.model.MigrationScope
import com.example.data.model.PipelineStage
import com.example.data.model.UserPreferences
import com.example.engine.converter.PipelineProgress
import com.example.ui.components.BadgeTone
import com.example.ui.components.CodeEditorPanel
import com.example.ui.components.DiffViewerPanel
import com.example.ui.components.EditorialCard
import com.example.ui.components.EmptyWorkspacePrompt
import com.example.ui.components.StatusPill
import com.example.ui.components.formatByteSize

@Composable
fun TransformScreen(
  project: ProjectEntity?,
  files: List<FileEntryEntity>,
  generatedRustTree: List<String>,
  dependencies: List<DependencyMapping>,
  apkReport: ApkInspectionReport?,
  warnings: List<String>,
  runs: List<TransformRunEntity>,
  diagnostics: List<DiagnosticEntity>,
  aiActivityLog: List<AiActivityEntry>,
  selectedSourceFile: FileEntryEntity?,
  selectedRustPath: String?,
  sourcePreview: String,
  rustPreview: String,
  diffLines: List<DiffLine>,
  isConverting: Boolean,
  conversionProgress: PipelineProgress?,
  preferences: UserPreferences,
  onSelectSourceFile: (FileEntryEntity) -> Unit,
  onSelectRustFile: (String) -> Unit,
  onRunConversion: (MigrationScope, String, Boolean, Boolean) -> Unit,
  onCancelConversion: () -> Unit,
  onRevertConversion: () -> Unit,
) {
  var subTab by remember { mutableIntStateOf(0) }
  var scope by remember { mutableStateOf(MigrationScope.FULL_PROJECT) }
  var customInstructions by remember { mutableStateOf("") }
  var useCloudAi by remember(preferences.aiProviderMode) {
    mutableStateOf(preferences.aiProviderMode != AiProviderMode.LOCAL_ONLY)
  }
  var codeViewMode by remember { mutableIntStateOf(0) } // 0=Rust, 1=Original, 2=Diff

  if (project == null) {
    Column(
      modifier = Modifier.fillMaxSize().padding(16.dp).testTag("transform_empty_screen"),
      verticalArrangement = Arrangement.Center,
    ) {
      EmptyWorkspacePrompt(
        icon = Icons.Default.Code,
        title = "No Active Project Selected",
        subtitle = "Import a project from Home or select one in Projects to open the Transformation Workspace.",
      )
    }
    return
  }

  Column(modifier = Modifier.fillMaxSize().testTag("transform_screen")) {
    // Active Project Workspace Bar
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = project.name,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          Text(
            text = "${project.detectedLanguages.replace(',', ' ')} • ${project.fileCount} files",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        val strat =
          runCatching { ApkStrategy.valueOf(project.strategy).code }.getOrDefault("Standard IR")
        StatusPill(text = strat, tone = BadgeTone.CORAL)
      }

      if (isConverting && conversionProgress != null) {
        Spacer(modifier = Modifier.height(8.dp))
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            text =
              "Stage ${conversionProgress.stage.stepNumber}/12: ${conversionProgress.stage.title} (${conversionProgress.currentFile})",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
          )
          Text(
            text = "${conversionProgress.percent}%",
            style = MaterialTheme.typography.labelSmall,
          )
        }
        Spacer(modifier = Modifier.height(4.dp))
        LinearProgressIndicator(
          progress = { conversionProgress.percent / 100f },
          modifier = Modifier.fillMaxWidth(),
        )
      }
    }

    val subTabs = listOf("Plan & Run", "Explorer", "Code & Diff", "APK & Deps", "AI & History")
    TabRow(selectedTabIndex = subTab, containerColor = MaterialTheme.colorScheme.background) {
      subTabs.forEachIndexed { idx, label ->
        Tab(
          selected = subTab == idx,
          onClick = { subTab = idx },
          text = { Text(label, maxLines = 1, style = MaterialTheme.typography.labelMedium) },
          modifier = Modifier.testTag("transform_subtab_$idx"),
        )
      }
    }

    when (subTab) {
      0 -> {
        // PLAN & RUN
        LazyColumn(
          modifier = Modifier.fillMaxSize(),
          contentPadding = PaddingValues(16.dp),
          verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          item {
            EditorialCard {
              Text("Transformation Scope & Controls", style = MaterialTheme.typography.titleMedium)
              Spacer(modifier = Modifier.height(8.dp))
              Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                MigrationScope.entries.forEach { s ->
                  FilterChip(
                    selected = scope == s,
                    onClick = { scope = s },
                    label = { Text(s.label) },
                    modifier = Modifier.testTag("scope_chip_${s.name.lowercase()}"),
                  )
                }
              }
              if (scope == MigrationScope.SINGLE_FILE) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                  text =
                    "Target file: ${selectedSourceFile?.relativePath ?: "Select a file in Explorer tab"}",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.primary,
                )
              }

              Spacer(modifier = Modifier.height(10.dp))
              OutlinedTextField(
                value = customInstructions,
                onValueChange = { customInstructions = it },
                label = { Text("Custom Migration Instructions (optional)") },
                placeholder = {
                  Text("e.g., Prefer zero-copy slices, generate async Tokio traits...")
                },
                minLines = 2,
                maxLines = 4,
                modifier = Modifier.fillMaxWidth().testTag("custom_instructions_input"),
              )

              Spacer(modifier = Modifier.height(10.dp))
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Column(modifier = Modifier.weight(1f)) {
                  Text("Hybrid Gemini AI Refinement", style = MaterialTheme.typography.titleSmall)
                  Text(
                    text =
                      if (preferences.aiProviderMode == AiProviderMode.LOCAL_ONLY)
                        "Disabled in Settings (Offline Local Engine Only)"
                      else "Escalates complex modules via ${preferences.selectedModel.label}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                }
                Switch(
                  checked = useCloudAi && preferences.aiProviderMode != AiProviderMode.LOCAL_ONLY,
                  onCheckedChange = { useCloudAi = it },
                  enabled = preferences.aiProviderMode != AiProviderMode.LOCAL_ONLY,
                  modifier = Modifier.testTag("toggle_hybrid_ai"),
                )
              }

              Spacer(modifier = Modifier.height(14.dp))
              if (isConverting) {
                OutlinedButton(
                  onClick = onCancelConversion,
                  modifier = Modifier.fillMaxWidth().testTag("cancel_conversion_button"),
                ) {
                  Icon(Icons.Default.Close, contentDescription = null)
                  Spacer(modifier = Modifier.width(6.dp))
                  Text("Cancel Transformation")
                }
              } else {
                Button(
                  onClick = { onRunConversion(scope, customInstructions, useCloudAi, false) },
                  modifier = Modifier.fillMaxWidth().testTag("run_conversion_button"),
                  colors =
                    ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                ) {
                  Icon(Icons.Default.PlayArrow, contentDescription = null)
                  Spacer(modifier = Modifier.width(8.dp))
                  Text("Run 12-Stage Rust Pipeline")
                }
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                  val failedCount = files.count { it.conversionStatus == "FAILED" }
                  OutlinedButton(
                    onClick = { onRunConversion(scope, customInstructions, useCloudAi, true) },
                    enabled = failedCount > 0,
                    modifier = Modifier.weight(1f).testTag("retry_failed_button"),
                  ) {
                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Retry Failed ($failedCount)", maxLines = 1)
                  }
                  OutlinedButton(
                    onClick = onRevertConversion,
                    modifier = Modifier.weight(1f).testTag("revert_changes_button"),
                  ) {
                    Icon(Icons.Default.Restore, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Revert", maxLines = 1)
                  }
                }
              }
            }
          }

          // 12-stage checklist view
          item {
            EditorialCard {
              Text("12-Stage Transformation Pipeline", style = MaterialTheme.typography.titleMedium)
              Spacer(modifier = Modifier.height(8.dp))
              val currentStep = conversionProgress?.stage?.stepNumber ?: if (project.status == "TRANSFORMED") 12 else 4
              PipelineStage.entries.forEach { st ->
                val done = st.stepNumber <= currentStep
                Row(
                  modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                  verticalAlignment = Alignment.CenterVertically,
                ) {
                  Icon(
                    imageVector = Icons.Default.CheckCircle,
                    contentDescription = null,
                    tint =
                      if (done) MaterialTheme.colorScheme.primary
                      else MaterialTheme.colorScheme.outlineVariant,
                    modifier = Modifier.size(16.dp),
                  )
                  Spacer(modifier = Modifier.width(8.dp))
                  Text(
                    text = "${st.stepNumber}. ${st.title}",
                    style = MaterialTheme.typography.bodySmall,
                    color =
                      if (done) MaterialTheme.colorScheme.onSurface
                      else MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                }
              }
            }
          }

          if (diagnostics.isNotEmpty()) {
            item {
              Text("Compatibility & Validation Diagnostics", style = MaterialTheme.typography.titleMedium)
            }
            items(diagnostics) { diag ->
              EditorialCard {
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                  Text(diag.filePath, style = MaterialTheme.typography.titleSmall)
                  StatusPill(
                    text = diag.severity,
                    tone =
                      when (diag.severity) {
                        "ERROR" -> BadgeTone.ERROR
                        "WARNING" -> BadgeTone.WARNING
                        else -> BadgeTone.INFO
                      },
                  )
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(diag.message, style = MaterialTheme.typography.bodySmall)
                Text(
                  diag.suggestion,
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
            }
          }
        }
      }

      1 -> {
        // EXPLORER (Original + Generated Rust)
        LazyColumn(
          modifier = Modifier.fillMaxSize(),
          contentPadding = PaddingValues(16.dp),
          verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          item {
            Text(
              text = "Generated Rust Crate (${generatedRustTree.size} files)",
              style = MaterialTheme.typography.titleMedium,
            )
          }
          if (generatedRustTree.isEmpty()) {
            item {
              Text(
                text = "Run the 12-stage transformation pipeline to generate Cargo.toml, src/*.rs, and JNI bridges.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          } else {
            items(generatedRustTree) { rustRel ->
              EditorialCard(
                containerColor =
                  if (rustRel == selectedRustPath) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
                  else MaterialTheme.colorScheme.surface,
                modifier =
                  Modifier.clickable {
                    onSelectRustFile(rustRel)
                    subTab = 2
                    codeViewMode = 0
                  },
              ) {
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.SpaceBetween,
                  verticalAlignment = Alignment.CenterVertically,
                ) {
                  Text(rustRel, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                  StatusPill("RS", BadgeTone.CORAL)
                }
              }
            }
          }

          item {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
              text = "Original Imported Files (${files.size})",
              style = MaterialTheme.typography.titleMedium,
            )
          }
          items(files, key = { it.id }) { entry ->
            val isSelected = entry.relativePath == selectedSourceFile?.relativePath
            EditorialCard(
              containerColor =
                if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.2f)
                else MaterialTheme.colorScheme.surface,
              modifier =
                Modifier.clickable {
                  onSelectSourceFile(entry)
                  subTab = 2
                },
            ) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Column(modifier = Modifier.weight(1f)) {
                  Text(
                    text = entry.relativePath,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                  )
                  Text(
                    text = "${entry.detectedLanguage} • ${formatByteSize(entry.sizeBytes)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                  if (entry.usedAi) StatusPill("AI", BadgeTone.CORAL)
                  StatusPill(
                    text = entry.conversionStatus,
                    tone =
                      when (entry.conversionStatus) {
                        "CONVERTED" -> BadgeTone.SUCCESS
                        "FAILED" -> BadgeTone.ERROR
                        else -> BadgeTone.NEUTRAL
                      },
                  )
                }
              }
              entry.irSummary?.let { ir ->
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                  text = "IR: $ir",
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.primary,
                )
              }
            }
          }
        }
      }

      2 -> {
        // CODE & DIFF
        LazyColumn(
          modifier = Modifier.fillMaxSize(),
          contentPadding = PaddingValues(16.dp),
          verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          item {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              FilterChip(
                selected = codeViewMode == 0,
                onClick = { codeViewMode = 0 },
                label = { Text("Rust Output") },
                leadingIcon = { Icon(Icons.Default.AutoFixHigh, contentDescription = null, modifier = Modifier.size(16.dp)) },
              )
              FilterChip(
                selected = codeViewMode == 1,
                onClick = { codeViewMode = 1 },
                label = { Text("Original") },
                leadingIcon = { Icon(Icons.Default.Code, contentDescription = null, modifier = Modifier.size(16.dp)) },
              )
              FilterChip(
                selected = codeViewMode == 2,
                onClick = { codeViewMode = 2 },
                label = { Text("Diff") },
                leadingIcon = { Icon(Icons.AutoMirrored.Filled.CompareArrows, contentDescription = null, modifier = Modifier.size(16.dp)) },
              )
            }
          }
          item {
            when (codeViewMode) {
              0 ->
                CodeEditorPanel(
                  title = selectedRustPath ?: "No Rust file selected",
                  code = rustPreview,
                  badge = "RUST",
                )
              1 ->
                CodeEditorPanel(
                  title = selectedSourceFile?.relativePath ?: "No source file selected",
                  code = sourcePreview,
                  badge = selectedSourceFile?.detectedLanguage,
                )
              else -> DiffViewerPanel(diffLines = diffLines)
            }
          }
          selectedSourceFile?.conversionNotes?.let { notes ->
            item {
              EditorialCard {
                Text("Module Conversion Notes", style = MaterialTheme.typography.titleSmall)
                Spacer(modifier = Modifier.height(4.dp))
                Text(notes, style = MaterialTheme.typography.bodySmall)
              }
            }
          }
        }
      }

      3 -> {
        // APK & DEPS
        LazyColumn(
          modifier = Modifier.fillMaxSize(),
          contentPadding = PaddingValues(16.dp),
          verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          if (apkReport != null) {
            item {
              EditorialCard {
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                  Text("APK Deep Inspection", style = MaterialTheme.typography.titleMedium)
                  StatusPill(apkReport.recommendedStrategy.code, BadgeTone.CORAL)
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                  text = apkReport.originClassification,
                  style = MaterialTheme.typography.bodyMedium,
                )
                if (apkReport.largeApkMode) {
                  Spacer(modifier = Modifier.height(4.dp))
                  StatusPill(
                    "Large APK Mode (${formatByteSize(apkReport.originalArchiveBytes)})",
                    BadgeTone.INFO,
                  )
                }
                apkReport.manifest?.let { m ->
                  Spacer(modifier = Modifier.height(8.dp))
                  Text(
                    "Package: ${m.packageName} (v${m.versionName} / code ${m.versionCode})",
                    style = MaterialTheme.typography.bodySmall,
                  )
                  Text(
                    "SDK: min ${m.minSdk} / target ${m.targetSdk} • Debuggable: ${m.debuggable}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                  Text(
                    "Components: ${m.activities.size} activities, ${m.services.size} services, ${m.permissions.size} permissions",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                }
                if (apkReport.abiCompatibilitySummary.isNotBlank()) {
                  Spacer(modifier = Modifier.height(4.dp))
                  Text(
                    text = apkReport.abiCompatibilitySummary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                  text =
                    "Resources: ${apkReport.resourceFileCount} (${formatByteSize(apkReport.resourceTotalBytes)}) • Assets: ${apkReport.assetFileCount} (${formatByteSize(apkReport.assetTotalBytes)})",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
            }

            if (apkReport.dexFiles.isNotEmpty()) {
              item { Text("DEX Bytecode Analysis", style = MaterialTheme.typography.titleMedium) }
              items(apkReport.dexFiles) { dex ->
                EditorialCard {
                  Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                  ) {
                    Text("${dex.fileName} (v${dex.version})", style = MaterialTheme.typography.titleSmall)
                    StatusPill(
                      if (dex.hasKotlinMetadata) "Kotlin + JVM" else "Java / Dalvik",
                      BadgeTone.INFO,
                    )
                  }
                  Spacer(modifier = Modifier.height(4.dp))
                  Text(
                    "${dex.classCount} classes • ${dex.methodCount} methods • ${dex.stringCount} strings",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                  if (dex.topPackages.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                      "Packages: ${dex.topPackages.take(5).joinToString(", ")}",
                      style = MaterialTheme.typography.bodySmall,
                    )
                  }
                }
              }
            }

            if (apkReport.nativeLibraries.isNotEmpty()) {
              item { Text("Native ELF (.so) Libraries", style = MaterialTheme.typography.titleMedium) }
              items(apkReport.nativeLibraries) { elf ->
                EditorialCard {
                  Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                  ) {
                    Text(elf.pathInApk, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    StatusPill(if (elf.isAlreadyRust) "Rust ELF" else elf.abi, BadgeTone.CORAL)
                  }
                  Text(
                    "${elf.machine} • ${formatByteSize(elf.sizeBytes)} • ${elf.jniSymbols.size} JNI Java_* symbols",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                }
              }
            }
          }

          item {
            Text("Dependency Mapping (${dependencies.size})", style = MaterialTheme.typography.titleMedium)
          }
          if (dependencies.isEmpty()) {
            item {
              EditorialCard {
                Text(
                  "No external build manifest dependencies detected. Generated crate defaults to anyhow, serde, serde_json, and jni.",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
            }
          } else {
            items(dependencies) { dep ->
              EditorialCard {
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                  Text(dep.originalDependency, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                  StatusPill("${dep.suggestedCrate} ${dep.crateVersion}", BadgeTone.CORAL)
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                  "${dep.sourceEcosystem} • Confidence: ${dep.confidence} — ${dep.notes}",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
            }
          }

          if (warnings.isNotEmpty()) {
            item { Text("Security & Compatibility Warnings", style = MaterialTheme.typography.titleMedium) }
            items(warnings) { warn ->
              EditorialCard {
                Row(verticalAlignment = Alignment.Top) {
                  Icon(
                    Icons.Default.Security,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                  )
                  Spacer(modifier = Modifier.width(8.dp))
                  Text(warn, style = MaterialTheme.typography.bodySmall)
                }
              }
            }
          }
        }
      }

      else -> {
        // AI & HISTORY
        LazyColumn(
          modifier = Modifier.fillMaxSize(),
          contentPadding = PaddingValues(16.dp),
          verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          item {
            Row(verticalAlignment = Alignment.CenterVertically) {
              Icon(Icons.Default.History, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
              Spacer(modifier = Modifier.width(8.dp))
              Text("Conversion Runs (${runs.size})", style = MaterialTheme.typography.titleMedium)
            }
          }
          if (runs.isEmpty()) {
            item {
              EditorialCard {
                Text(
                  "No transformation runs recorded yet for ${project.name}.",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
            }
          } else {
            items(runs, key = { it.id }) { run ->
              EditorialCard {
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                  Text("${run.scope} • ${run.filesProcessed} file(s)", style = MaterialTheme.typography.titleSmall)
                  StatusPill(
                    run.status,
                    if (run.status == "COMPLETED") BadgeTone.SUCCESS else BadgeTone.WARNING,
                  )
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                  "AI-assisted: ${run.aiAssistedCount} • ${run.currentStage}",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
            }
          }

          item {
            Row(verticalAlignment = Alignment.CenterVertically) {
              Icon(Icons.Default.Psychology, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
              Spacer(modifier = Modifier.width(8.dp))
              Text("AI Activity Log (${aiActivityLog.size})", style = MaterialTheme.typography.titleMedium)
            }
          }
          if (aiActivityLog.isEmpty()) {
            item {
              EditorialCard {
                Text(
                  "No cloud Gemini calls executed yet. Simple structures run locally first.",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
            }
          } else {
            items(aiActivityLog, key = { it.id }) { act ->
              EditorialCard {
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                  Text(act.taskTitle, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                  StatusPill(
                    act.status,
                    if (act.status == "Success") BadgeTone.SUCCESS else BadgeTone.ERROR,
                  )
                }
                Text(
                  "${act.model} • ${act.contextSummary} • ${act.durationMs} ms",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(act.detail, style = MaterialTheme.typography.bodySmall)
              }
            }
          }
        }
      }
    }
  }
}
