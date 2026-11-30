package com.example.engine.ai

import android.util.Log
import com.example.data.model.AiActivityEntry
import com.example.data.model.AiProviderMode
import com.example.data.model.ApkInspectionReport
import com.example.data.model.DependencyMapping
import com.example.data.model.SourceLanguage
import com.example.data.model.UserPreferences
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.generationConfig
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

private const val TAG = "AiOrchestrator"

data class AiMigrationResult(
  val rustCode: String,
  val notes: List<String>,
  val suggestedDependencies: List<String>,
)

class AiOrchestrator {

  private val _activityLog = MutableStateFlow<List<AiActivityEntry>>(emptyList())
  val activityLog: StateFlow<List<AiActivityEntry>> = _activityLog.asStateFlow()

  private val sessionRequests = AtomicInteger(0)

  fun sessionRequestCount(): Int = sessionRequests.get()

  private val httpClient by lazy {
    OkHttpClient.Builder()
      .connectTimeout(20, TimeUnit.SECONDS)
      .readTimeout(60, TimeUnit.SECONDS)
      .build()
  }

  /**
   * Task-based routing: decides whether to refine a module via Gemini or rely purely on local IR.
   */
  fun shouldEscalateToCloudAi(
    prefs: UserPreferences,
    language: SourceLanguage,
    sourceText: String,
  ): Boolean {
    if (prefs.aiProviderMode == AiProviderMode.LOCAL_ONLY) return false
    if (!prefs.localFirstEnabled) return true
    if (language == SourceLanguage.RUST) return false
    return sourceText.lines().size > 15 ||
      sourceText.contains("class ") ||
      sourceText.contains("async") ||
      sourceText.contains("JNIEnv") ||
      language in setOf(SourceLanguage.CPP, SourceLanguage.C, SourceLanguage.SWIFT, SourceLanguage.PYTHON)
  }

  suspend fun convertModuleWithGemini(
    prefs: UserPreferences,
    relativePath: String,
    language: SourceLanguage,
    sourceCode: String,
    localDraftRust: String,
    dependencies: List<DependencyMapping>,
    customInstructions: String,
  ): AiMigrationResult {
    enforceQuotaAndPrivacy(prefs, relativePath)
    val sanitizedSource = sanitizeSecrets(sourceCode, prefs.excludeSecretsFromAi).take(9000)
    val depContext =
      dependencies.take(12).joinToString("\n") {
        "- ${it.originalDependency} -> ${it.suggestedCrate} (${it.crateVersion})"
      }

    val prompt = buildString {
      appendLine("You are a senior Rust systems and Android NDK engineer.")
      appendLine("Convert the following ${language.displayName} source file into idiomatic, safe Rust.")
      appendLine("Preserve business logic, data structures, control flow, and error handling (use anyhow::Result).")
      appendLine("Include #[cfg(test)] unit tests where meaningful. Mark untranslatable Android/UI/OS hooks with `// TODO(manual-review): ...`.")
      if (customInstructions.isNotBlank()) {
        appendLine("Custom instructions: $customInstructions")
      }
      if (depContext.isNotBlank()) {
        appendLine("Mapped project dependencies:\n$depContext")
      }
      appendLine("\nFile: $relativePath")
      appendLine("```\n$sanitizedSource\n```")
      appendLine("\nLocal AST/IR draft for reference:\n```rust\n${localDraftRust.take(4000)}\n```")
    }

    val schema =
      Schema.obj(
        properties =
          mapOf(
            "rustCode" to Schema.string("Complete Rust module source code"),
            "notes" to
              Schema.array(
                items = Schema.string(),
                description = "Key migration notes and manual review warnings",
              ),
            "suggestedDependencies" to
              Schema.array(
                items = Schema.string(),
                description = "Crate names used in this module",
              ),
          )
      )

    val start = System.currentTimeMillis()
    return try {
      val jsonText =
        executeWithRetry(prefs) {
          invokeGemini(
            prefs = prefs,
            prompt = prompt,
            schema = schema,
            jsonSchemaSpec =
              """{"type":"OBJECT","properties":{"rustCode":{"type":"STRING"},"notes":{"type":"ARRAY","items":{"type":"STRING"}},"suggestedDependencies":{"type":"ARRAY","items":{"type":"STRING"}}},"required":["rustCode","notes","suggestedDependencies"]}""",
          )
        }
      val json = JSONObject(jsonText)
      val rustCode = json.optString("rustCode").ifBlank { localDraftRust }
      val notesArr = json.optJSONArray("notes") ?: JSONArray()
      val notes = (0 until notesArr.length()).map { notesArr.optString(it) }
      val depsArr = json.optJSONArray("suggestedDependencies") ?: JSONArray()
      val deps = (0 until depsArr.length()).map { depsArr.optString(it) }

      recordActivity(
        taskTitle = "Semantic Rust Migration: $relativePath",
        prefs = prefs,
        contextSummary = "${sanitizedSource.length} chars + ${dependencies.size} deps",
        status = "Success",
        durationMs = System.currentTimeMillis() - start,
        detail = "Generated ${rustCode.lines().size} lines of Rust.",
      )
      AiMigrationResult(rustCode, notes, deps)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      recordActivity(
        taskTitle = "Semantic Rust Migration: $relativePath",
        prefs = prefs,
        contextSummary = "${sanitizedSource.length} chars",
        status = "Error",
        durationMs = System.currentTimeMillis() - start,
        detail = e.localizedMessage ?: "AI call failed",
      )
      throw e
    }
  }

  suspend fun reconstructApkToRust(
    prefs: UserPreferences,
    projectName: String,
    report: ApkInspectionReport,
    customInstructions: String,
  ): String {
    enforceQuotaAndPrivacy(prefs, "APK:$projectName")
    val summary = buildString {
      appendLine("Project: $projectName")
      appendLine("Package: ${report.manifest?.packageName ?: "unknown"}")
      appendLine("Origin: ${report.originClassification}")
      appendLine("Strategy: ${report.recommendedStrategy.title}")
      appendLine("Permissions: ${report.manifest?.permissions?.take(15)?.joinToString(", ")}")
      appendLine("Activities: ${report.manifest?.activities?.take(10)?.joinToString(", ")}")
      appendLine(
        "DEX Classes (sample): ${report.dexFiles.flatMap { it.sampleClasses }.take(25).joinToString(", ")}"
      )
      appendLine(
        "Native JNI Symbols: ${report.nativeLibraries.flatMap { it.jniSymbols }.take(15).joinToString(", ")}"
      )
    }

    val prompt = buildString {
      appendLine("Generate a documented Rust architecture & reconstruction module (`src/apk_architecture.rs`) for this analyzed APK.")
      appendLine("Do NOT claim reconstructed stubs are identical to original source; explicitly document unrecoverable bytecode logic.")
      if (customInstructions.isNotBlank()) appendLine("Instructions: $customInstructions")
      appendLine("\nAPK Summary:\n$summary")
    }

    val start = System.currentTimeMillis()
    return try {
      val result = executeWithRetry(prefs) { invokeGemini(prefs, prompt, null, null) }
      recordActivity(
        taskTitle = "APK Reconstruction Synthesis",
        prefs = prefs,
        contextSummary = "${report.dexFiles.size} DEX, ${report.nativeLibraries.size} ELF",
        status = "Success",
        durationMs = System.currentTimeMillis() - start,
        detail = "Synthesized ${result.lines().size} lines.",
      )
      result
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      recordActivity(
        taskTitle = "APK Reconstruction Synthesis",
        prefs = prefs,
        contextSummary = "APK metadata",
        status = "Error",
        durationMs = System.currentTimeMillis() - start,
        detail = e.localizedMessage ?: "Failed",
      )
      throw e
    }
  }

  suspend fun analyzeBuildDiagnostics(
    prefs: UserPreferences,
    cargoLogs: String,
    cargoToml: String,
  ): String {
    enforceQuotaAndPrivacy(prefs, "CargoBuildLogs")
    val prompt = buildString {
      appendLine("Analyze the following Cargo / rustc build diagnostics and Cargo.toml.")
      appendLine("Provide concrete, actionable fixes for compiler errors, missing Android NDK targets, or crate incompatibilities.")
      appendLine("\nCargo.toml:\n```\n${cargoToml.take(2500)}\n```")
      appendLine("\nBuild Output:\n```\n${cargoLogs.take(6000)}\n```")
    }
    val start = System.currentTimeMillis()
    return try {
      val answer = executeWithRetry(prefs) { invokeGemini(prefs, prompt, null, null) }
      recordActivity(
        taskTitle = "Compiler Log Analysis",
        prefs = prefs,
        contextSummary = "${cargoLogs.lines().size} log lines",
        status = "Success",
        durationMs = System.currentTimeMillis() - start,
        detail = "Diagnostic guidance ready.",
      )
      answer
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      recordActivity(
        taskTitle = "Compiler Log Analysis",
        prefs = prefs,
        contextSummary = "Cargo logs",
        status = "Error",
        durationMs = System.currentTimeMillis() - start,
        detail = e.localizedMessage ?: "Failed",
      )
      throw e
    }
  }

  private fun enforceQuotaAndPrivacy(prefs: UserPreferences, targetLabel: String) {
    if (prefs.aiProviderMode == AiProviderMode.LOCAL_ONLY) {
      throw IllegalStateException("Cloud AI is disabled in Settings (Offline Local Engine Only).")
    }
    if (
      prefs.excludeSecretsFromAi &&
        (targetLabel.endsWith(".env") ||
          targetLabel.contains("keystore", ignoreCase = true) ||
          targetLabel.contains("secret", ignoreCase = true))
    ) {
      throw SecurityException("Blocked sending sensitive file ($targetLabel) to Cloud AI.")
    }
    val used = sessionRequests.incrementAndGet()
    if (used > prefs.maxAiRequestsPerSession) {
      sessionRequests.decrementAndGet()
      throw IllegalStateException(
        "Session AI request limit reached (${prefs.maxAiRequestsPerSession}). Raise limit in Settings."
      )
    }
  }

  private suspend fun <T> executeWithRetry(
    prefs: UserPreferences,
    block: suspend () -> T,
  ): T {
    var lastError: Exception? = null
    for (attempt in 0..1) {
      try {
        return withTimeout(60_000L) { block() }
      } catch (e: TimeoutCancellationException) {
        Log.e(TAG, "AI request timed out on attempt ${attempt + 1}", e)
        throw IllegalStateException("Gemini request timed out after 60 seconds. Please retry.", e)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.e(TAG, "AI request failed (provider=${prefs.aiProviderMode})", e)
        lastError = e
        if (attempt == 0) delay(1200L)
      }
    }
    throw lastError ?: IllegalStateException("Gemini inference failed.")
  }

  private suspend fun invokeGemini(
    prefs: UserPreferences,
    prompt: String,
    schema: Schema?,
    jsonSchemaSpec: String?,
  ): String {
    return when (prefs.aiProviderMode) {
      AiProviderMode.FIREBASE_AI_LOGIC -> {
        val model =
          if (schema != null) {
            Firebase.ai.generativeModel(
              modelName = prefs.selectedModel.modelId,
              generationConfig =
                generationConfig {
                  responseMimeType = "application/json"
                  responseSchema = schema
                },
            )
          } else {
            Firebase.ai.generativeModel(modelName = prefs.selectedModel.modelId)
          }
        val response = model.generateContent(prompt)
        response.text?.takeIf { it.isNotBlank() }
          ?: throw IllegalStateException("Firebase AI Logic returned an empty response.")
      }
      AiProviderMode.CUSTOM_GEMINI_KEY -> {
        val key = prefs.customGeminiApiKey.trim()
        require(key.isNotBlank()) {
          "Custom Gemini API key is empty. Enter your key in Settings or switch to Firebase AI Logic."
        }
        callGeminiRest(prefs.selectedModel.modelId, key, prompt, jsonSchemaSpec)
      }
      AiProviderMode.LOCAL_ONLY -> {
        throw IllegalStateException("Local-only mode active.")
      }
    }
  }

  private suspend fun callGeminiRest(
    modelId: String,
    apiKey: String,
    prompt: String,
    jsonSchemaSpec: String?,
  ): String =
    withContext(Dispatchers.IO) {
      val url =
        "https://generativelanguage.googleapis.com/v1beta/models/$modelId:generateContent?key=$apiKey"
      val bodyJson =
        JSONObject().apply {
          put(
            "contents",
            JSONArray().put(JSONObject().put("parts", JSONArray().put(JSONObject().put("text", prompt)))),
          )
          if (jsonSchemaSpec != null) {
            put(
              "generationConfig",
              JSONObject()
                .put("responseMimeType", "application/json")
                .put("responseSchema", JSONObject(jsonSchemaSpec)),
            )
          }
        }
      val req =
        Request.Builder()
          .url(url)
          .post(bodyJson.toString().toRequestBody("application/json".toMediaType()))
          .build()

      httpClient.newCall(req).execute().use { resp ->
        val raw = resp.body?.string().orEmpty()
        if (!resp.isSuccessful) {
          throw IllegalStateException("Gemini REST HTTP ${resp.code}: ${raw.take(240)}")
        }
        val parsed = JSONObject(raw)
        val text =
          parsed
            .optJSONArray("candidates")
            ?.optJSONObject(0)
            ?.optJSONObject("content")
            ?.optJSONArray("parts")
            ?.optJSONObject(0)
            ?.optString("text")
            .orEmpty()
        if (text.isBlank()) throw IllegalStateException("Gemini REST returned empty text.")
        text
      }
    }

  private fun sanitizeSecrets(source: String, excludeSecrets: Boolean): String {
    if (!excludeSecrets) return source
    return source
      .replace(Regex("""AIza[0-9A-Za-z\-_]{35}"""), "<REDACTED_API_KEY>")
      .replace(Regex("""(?i)(api[_-]?key|secret|password|token)\s*=\s*"[^"]+""""), "$1 = \"<REDACTED>\"")
  }

  private fun recordActivity(
    taskTitle: String,
    prefs: UserPreferences,
    contextSummary: String,
    status: String,
    durationMs: Long,
    detail: String,
  ) {
    val entry =
      AiActivityEntry(
        id = UUID.randomUUID().toString(),
        timestamp = System.currentTimeMillis(),
        taskTitle = taskTitle,
        provider = prefs.aiProviderMode.label,
        model = prefs.selectedModel.modelId,
        contextSummary = contextSummary,
        status = status,
        durationMs = durationMs,
        detail = detail,
      )
    _activityLog.value = listOf(entry) + _activityLog.value.take(49)
  }
}
