package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.data.model.AiProviderMode
import com.example.data.model.BuildProfile
import com.example.data.model.GeminiModelOption
import com.example.data.model.RustTarget
import com.example.data.model.ThemeMode
import com.example.data.model.UserPreferences
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by
  preferencesDataStore(name = "rust_anything_prefs")

class UserPreferencesRepository(private val context: Context) {
  private object Keys {
    val THEME_MODE = stringPreferencesKey("theme_mode")
    val AI_PROVIDER = stringPreferencesKey("ai_provider")
    val GEMINI_MODEL = stringPreferencesKey("gemini_model")
    val CUSTOM_API_KEY = stringPreferencesKey("custom_gemini_api_key")
    val REQUIRE_PRIVACY_APPROVAL = booleanPreferencesKey("require_privacy_approval")
    val LOCAL_FIRST = booleanPreferencesKey("local_first")
    val EXCLUDE_SECRETS = booleanPreferencesKey("exclude_secrets")
    val MAX_AI_REQUESTS = intPreferencesKey("max_ai_requests")
    val BUILD_PROFILE = stringPreferencesKey("build_profile")
    val RUST_TARGET = stringPreferencesKey("rust_target")
    val CUSTOM_TOOLCHAIN_PATH = stringPreferencesKey("custom_toolchain_path")
    val AUTO_GENERATE_TESTS = booleanPreferencesKey("auto_generate_tests")
    val AUTO_GENERATE_README = booleanPreferencesKey("auto_generate_readme")
    val REQUIRE_BUILD_APPROVAL = booleanPreferencesKey("require_build_approval")
  }

  val preferencesFlow: Flow<UserPreferences> =
    context.dataStore.data.map { prefs ->
      UserPreferences(
        themeMode =
          prefs[Keys.THEME_MODE]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() }
            ?: ThemeMode.LIGHT,
        aiProviderMode =
          prefs[Keys.AI_PROVIDER]?.let { runCatching { AiProviderMode.valueOf(it) }.getOrNull() }
            ?: AiProviderMode.FIREBASE_AI_LOGIC,
        selectedModel =
          prefs[Keys.GEMINI_MODEL]?.let { runCatching { GeminiModelOption.valueOf(it) }.getOrNull() }
            ?: GeminiModelOption.FLASH_3_8,
        customGeminiApiKey = prefs[Keys.CUSTOM_API_KEY].orEmpty(),
        requirePrivacyApproval = prefs[Keys.REQUIRE_PRIVACY_APPROVAL] ?: true,
        localFirstEnabled = prefs[Keys.LOCAL_FIRST] ?: true,
        excludeSecretsFromAi = prefs[Keys.EXCLUDE_SECRETS] ?: true,
        maxAiRequestsPerSession = prefs[Keys.MAX_AI_REQUESTS] ?: 25,
        defaultBuildProfile =
          prefs[Keys.BUILD_PROFILE]?.let { runCatching { BuildProfile.valueOf(it) }.getOrNull() }
            ?: BuildProfile.DEBUG,
        defaultTarget =
          prefs[Keys.RUST_TARGET]?.let { runCatching { RustTarget.valueOf(it) }.getOrNull() }
            ?: RustTarget.AARCH64_ANDROID,
        customToolchainPath = prefs[Keys.CUSTOM_TOOLCHAIN_PATH].orEmpty(),
        autoGenerateTests = prefs[Keys.AUTO_GENERATE_TESTS] ?: true,
        autoGenerateReadme = prefs[Keys.AUTO_GENERATE_README] ?: true,
        requireBuildApproval = prefs[Keys.REQUIRE_BUILD_APPROVAL] ?: true,
      )
    }

  suspend fun updateThemeMode(mode: ThemeMode) {
    context.dataStore.edit { it[Keys.THEME_MODE] = mode.name }
  }

  suspend fun updateAiProvider(mode: AiProviderMode) {
    context.dataStore.edit { it[Keys.AI_PROVIDER] = mode.name }
  }

  suspend fun updateSelectedModel(model: GeminiModelOption) {
    context.dataStore.edit { it[Keys.GEMINI_MODEL] = model.name }
  }

  suspend fun updateCustomApiKey(apiKey: String) {
    context.dataStore.edit { it[Keys.CUSTOM_API_KEY] = apiKey.trim() }
  }

  suspend fun updatePrivacyApproval(required: Boolean) {
    context.dataStore.edit { it[Keys.REQUIRE_PRIVACY_APPROVAL] = required }
  }

  suspend fun updateLocalFirst(enabled: Boolean) {
    context.dataStore.edit { it[Keys.LOCAL_FIRST] = enabled }
  }

  suspend fun updateExcludeSecrets(enabled: Boolean) {
    context.dataStore.edit { it[Keys.EXCLUDE_SECRETS] = enabled }
  }

  suspend fun updateMaxAiRequests(limit: Int) {
    context.dataStore.edit { it[Keys.MAX_AI_REQUESTS] = limit.coerceIn(1, 200) }
  }

  suspend fun updateDefaultBuildProfile(profile: BuildProfile) {
    context.dataStore.edit { it[Keys.BUILD_PROFILE] = profile.name }
  }

  suspend fun updateDefaultTarget(target: RustTarget) {
    context.dataStore.edit { it[Keys.RUST_TARGET] = target.name }
  }

  suspend fun updateCustomToolchainPath(path: String) {
    context.dataStore.edit { it[Keys.CUSTOM_TOOLCHAIN_PATH] = path.trim() }
  }

  suspend fun updateAutoGenerateTests(enabled: Boolean) {
    context.dataStore.edit { it[Keys.AUTO_GENERATE_TESTS] = enabled }
  }

  suspend fun updateAutoGenerateReadme(enabled: Boolean) {
    context.dataStore.edit { it[Keys.AUTO_GENERATE_README] = enabled }
  }

  suspend fun updateRequireBuildApproval(required: Boolean) {
    context.dataStore.edit { it[Keys.REQUIRE_BUILD_APPROVAL] = required }
  }
}
