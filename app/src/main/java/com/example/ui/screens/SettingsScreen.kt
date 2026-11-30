package com.example.ui.screens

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.model.AiProviderMode
import com.example.data.model.BuildProfile
import com.example.data.model.DeviceResources
import com.example.data.model.GeminiModelOption
import com.example.data.model.ThemeMode
import com.example.data.model.ToolchainStatus
import com.example.data.model.UserPreferences
import com.example.ui.components.BadgeTone
import com.example.ui.components.CrabBrandAvatar
import com.example.ui.components.EditorialCard
import com.example.ui.components.StatusPill

@Composable
fun SettingsScreen(
  preferences: UserPreferences,
  toolchainStatus: ToolchainStatus?,
  deviceResources: DeviceResources?,
  sessionAiRequests: Int,
  onSetThemeMode: (ThemeMode) -> Unit,
  onSetAiProvider: (AiProviderMode) -> Unit,
  onSetGeminiModel: (GeminiModelOption) -> Unit,
  onSetCustomApiKey: (String) -> Unit,
  onSetPrivacyApproval: (Boolean) -> Unit,
  onSetLocalFirst: (Boolean) -> Unit,
  onSetExcludeSecrets: (Boolean) -> Unit,
  onSetMaxAiRequests: (Int) -> Unit,
  onSetDefaultBuildProfile: (BuildProfile) -> Unit,
  onSetCustomToolchainPath: (String) -> Unit,
  onSetAutoGenerateTests: (Boolean) -> Unit,
  onSetRequireBuildApproval: (Boolean) -> Unit,
  onClearCache: () -> Unit,
  onRefreshDiagnostics: () -> Unit,
) {
  var apiKeyInput by remember(preferences.customGeminiApiKey) {
    mutableStateOf(preferences.customGeminiApiKey)
  }
  var showApiKey by remember { mutableStateOf(false) }
  var toolchainPathInput by remember(preferences.customToolchainPath) {
    mutableStateOf(preferences.customToolchainPath)
  }
  var showLicensesDialog by remember { mutableStateOf(false) }

  LazyColumn(
    modifier = Modifier.fillMaxSize().testTag("settings_screen"),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp),
  ) {
    item {
      Text("Settings & Diagnostics", style = MaterialTheme.typography.headlineSmall)
      Text(
        text = "AI routing, privacy controls, Rust toolchain & theme",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }

    // 1. AI Provider & Gemini Configuration
    item {
      EditorialCard {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text("AI Provider & Gemini", style = MaterialTheme.typography.titleMedium)
          StatusPill("$sessionAiRequests/${preferences.maxAiRequestsPerSession} reqs", BadgeTone.CORAL)
        }
        Spacer(modifier = Modifier.height(8.dp))

        AiProviderMode.entries.forEach { mode ->
          Row(
            modifier =
              Modifier.fillMaxWidth()
                .clickable { onSetAiProvider(mode) }
                .padding(vertical = 6.dp)
                .testTag("ai_provider_${mode.name.lowercase()}"),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            RadioButton(
              selected = preferences.aiProviderMode == mode,
              onClick = { onSetAiProvider(mode) },
            )
            Spacer(modifier = Modifier.width(6.dp))
            Column {
              Text(mode.label, style = MaterialTheme.typography.bodyMedium)
              Text(
                mode.subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        }

        if (preferences.aiProviderMode == AiProviderMode.CUSTOM_GEMINI_KEY) {
          Spacer(modifier = Modifier.height(8.dp))
          OutlinedTextField(
            value = apiKeyInput,
            onValueChange = { apiKeyInput = it },
            label = { Text("Custom Gemini API Key") },
            visualTransformation =
              if (showApiKey) VisualTransformation.None else PasswordVisualTransformation(),
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("custom_gemini_key_input"),
          )
          Spacer(modifier = Modifier.height(6.dp))
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
              onClick = { onSetCustomApiKey(apiKeyInput) },
              modifier = Modifier.testTag("save_api_key_button"),
            ) {
              Text("Save Key Locally")
            }
            TextButton(onClick = { showApiKey = !showApiKey }) {
              Text(if (showApiKey) "Hide" else "Reveal")
            }
          }
        }

        Spacer(modifier = Modifier.height(10.dp))
        Text("Gemini Model", style = MaterialTheme.typography.labelLarge)
        Spacer(modifier = Modifier.height(6.dp))
        GeminiModelOption.entries.forEach { model ->
          Row(
            modifier =
              Modifier.fillMaxWidth()
                .clickable { onSetGeminiModel(model) }
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            RadioButton(
              selected = preferences.selectedModel == model,
              onClick = { onSetGeminiModel(model) },
            )
            Spacer(modifier = Modifier.width(6.dp))
            Column {
              Text(model.label, style = MaterialTheme.typography.bodyMedium)
              Text(
                model.summary,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        }
      }
    }

    // 2. Privacy & Processing Preferences
    item {
      EditorialCard {
        Text("Privacy & Processing Preferences", style = MaterialTheme.typography.titleMedium)
        Spacer(modifier = Modifier.height(8.dp))

        SettingSwitchRow(
          title = "Local-First Routing",
          subtitle = "Run deterministic AST/IR lowering locally before escalating complex modules.",
          checked = preferences.localFirstEnabled,
          onCheckedChange = onSetLocalFirst,
          tag = "switch_local_first",
        )
        HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))
        SettingSwitchRow(
          title = "Confirm Before Sending Source to AI",
          subtitle = "Prompt for approval before transmitting selective code context to Gemini.",
          checked = preferences.requirePrivacyApproval,
          onCheckedChange = onSetPrivacyApproval,
          tag = "switch_privacy_approval",
        )
        HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))
        SettingSwitchRow(
          title = "Exclude Secrets & .env Files",
          subtitle = "Redact credential patterns and block .env / keystores from AI prompts.",
          checked = preferences.excludeSecretsFromAi,
          onCheckedChange = onSetExcludeSecrets,
          tag = "switch_exclude_secrets",
        )
        HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text("Session Request Cap", style = MaterialTheme.typography.bodyMedium)
          Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(10, 25, 50, 100).forEach { cap ->
              FilterChip(
                selected = preferences.maxAiRequestsPerSession == cap,
                onClick = { onSetMaxAiRequests(cap) },
                label = { Text("$cap") },
              )
            }
          }
        }
      }
    }

    // 3. Build & Rust Toolchain Settings
    item {
      EditorialCard {
        Text("Build & Rust Toolchain", style = MaterialTheme.typography.titleMedium)
        Spacer(modifier = Modifier.height(8.dp))
        SettingSwitchRow(
          title = "Require Approval Before Executing Builds",
          subtitle = "Security gate before running Cargo or native build commands.",
          checked = preferences.requireBuildApproval,
          onCheckedChange = onSetRequireBuildApproval,
          tag = "switch_build_approval",
        )
        HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))
        SettingSwitchRow(
          title = "Auto-Generate Rust Unit Tests",
          subtitle = "Emit #[cfg(test)] test modules for converted crates.",
          checked = preferences.autoGenerateTests,
          onCheckedChange = onSetAutoGenerateTests,
          tag = "switch_auto_tests",
        )
        Spacer(modifier = Modifier.height(10.dp))
        Text("Default Build Profile", style = MaterialTheme.typography.labelMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          BuildProfile.entries.forEach { p ->
            FilterChip(
              selected = preferences.defaultBuildProfile == p,
              onClick = { onSetDefaultBuildProfile(p) },
              label = { Text(p.label) },
            )
          }
        }
        Spacer(modifier = Modifier.height(8.dp))
        OutlinedTextField(
          value = toolchainPathInput,
          onValueChange = { toolchainPathInput = it },
          label = { Text("Custom Cargo/Rustc Bin Directory (optional)") },
          placeholder = { Text("/data/data/com.termux/files/usr/bin") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("custom_toolchain_path_input"),
        )
        Spacer(modifier = Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedButton(onClick = { onSetCustomToolchainPath(toolchainPathInput) }) {
            Text("Apply & Probe")
          }
          OutlinedButton(onClick = onRefreshDiagnostics) { Text("Refresh Diagnostics") }
        }
      }
    }

    // 4. Appearance & Storage
    item {
      EditorialCard {
        Text("Appearance & Storage", style = MaterialTheme.typography.titleMedium)
        Spacer(modifier = Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          ThemeMode.entries.forEach { mode ->
            FilterChip(
              selected = preferences.themeMode == mode,
              onClick = { onSetThemeMode(mode) },
              label = { Text(mode.label) },
              modifier = Modifier.testTag("theme_chip_${mode.name.lowercase()}"),
            )
          }
        }
        Spacer(modifier = Modifier.height(10.dp))
        Text(
          text =
            "Workspaces Used: ${String.format("%.2f", deviceResources?.workspaceSizeMb ?: 0.0)} MB • Free Storage: ${deviceResources?.freeStorageMb ?: 0} MB",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.height(8.dp))
        OutlinedButton(
          onClick = onClearCache,
          modifier = Modifier.testTag("clear_export_cache_button"),
        ) {
          Text("Clear Export ZIP Cache")
        }
      }
    }

    // 5. Diagnostics & About / Credits
    item {
      EditorialCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
          CrabBrandAvatar(size = 44.dp)
          Spacer(modifier = Modifier.width(12.dp))
          Column {
            Text(stringResource(R.string.product_full_name), style = MaterialTheme.typography.titleMedium)
            Text(
              stringResource(R.string.app_tagline),
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.primary,
            )
          }
        }
        Spacer(modifier = Modifier.height(10.dp))
        Text(
          text = stringResource(R.string.author_credit),
          style = MaterialTheme.typography.titleSmall,
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
          text =
            "Native JNI Status: ${toolchainStatus?.jniNativeLibMessage ?: "Not probed"}\nSupported ABIs: ${toolchainStatus?.deviceAbis?.joinToString(", ") ?: "-"}",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.height(10.dp))
        OutlinedButton(
          onClick = { showLicensesDialog = true },
          modifier = Modifier.testTag("open_licenses_button"),
        ) {
          Text("Open-Source Licenses & Attribution")
        }
      }
    }
  }

  if (showLicensesDialog) {
    AlertDialog(
      onDismissRequest = { showLicensesDialog = false },
      title = { Text("Licenses & Attribution") },
      text = {
        Text(
          "• Rust Anything But in Mobile — Created by: emailsforileglwebs-cyber\n" +
            "• AndroidX Jetpack Compose, Material 3, Room, DataStore, Navigation (Apache 2.0)\n" +
            "• Firebase AI Logic & App Check SDK (Apache 2.0)\n" +
            "• OkHttp, Retrofit, Moshi (Apache 2.0)\n" +
            "• Rust `jni`, `serde`, `anyhow` crates (MIT / Apache 2.0)\n" +
            "• Pure-Kotlin AXML, DEX, ELF, TAR, and IR inspectors built natively."
        )
      },
      confirmButton = {
        TextButton(onClick = { showLicensesDialog = false }) { Text("Close") }
      },
    )
  }
}

@Composable
private fun SettingSwitchRow(
  title: String,
  subtitle: String,
  checked: Boolean,
  onCheckedChange: (Boolean) -> Unit,
  tag: String,
) {
  Row(
    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
      Text(title, style = MaterialTheme.typography.bodyMedium)
      Text(
        subtitle,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    Switch(
      checked = checked,
      onCheckedChange = onCheckedChange,
      modifier = Modifier.testTag(tag),
    )
  }
}
