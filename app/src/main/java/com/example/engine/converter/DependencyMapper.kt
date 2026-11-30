package com.example.engine.converter

import com.example.data.model.DependencyMapping
import java.io.File

object DependencyMapper {

  private data class CrateRule(
    val crate: String,
    val version: String,
    val confidence: String,
    val notes: String,
  )

  private val knownMappings: Map<String, CrateRule> =
    mapOf(
      "okhttp" to CrateRule("reqwest", "0.12", "High", "Async HTTP client with rustls"),
      "retrofit" to CrateRule("reqwest", "0.12", "High", "Typed REST client via reqwest + serde"),
      "ktor" to CrateRule("reqwest", "0.12", "High", "Async HTTP / axum server equivalent"),
      "moshi" to CrateRule("serde_json", "1.0", "High", "Derive Serialize/Deserialize"),
      "gson" to CrateRule("serde_json", "1.0", "High", "JSON serialization via serde"),
      "kotlinx-serialization" to
        CrateRule("serde", "1.0", "High", "Zero-copy struct serialization"),
      "coroutines" to CrateRule("tokio", "1.43", "High", "Async runtime & structured tasks"),
      "asyncio" to CrateRule("tokio", "1.43", "High", "Async event loop & channels"),
      "room" to CrateRule("rusqlite", "0.33", "Medium", "Embedded SQLite; queries need SQL"),
      "sqlite" to CrateRule("rusqlite", "0.33", "High", "Bundled SQLite3 bindings"),
      "compose" to
        CrateRule("jni", "0.21", "Partial", "UI remains in Jetpack Compose; logic moves to Rust"),
      "hilt" to
        CrateRule("std::sync::Arc", "std", "High", "Compile-time constructor injection"),
      "dagger" to
        CrateRule("std::sync::Arc", "std", "High", "Explicit dependency wiring in Rust"),
      "timber" to CrateRule("tracing", "0.1", "High", "Structured diagnostics & logging"),
      "slf4j" to CrateRule("tracing", "0.1", "High", "Structured logging facade"),
      "log4j" to CrateRule("tracing", "0.1", "High", "Structured logging facade"),
      "junit" to CrateRule("built-in #[test]", "std", "High", "Native cargo test runner"),
      "pytest" to CrateRule("built-in #[test]", "std", "High", "Native cargo test runner"),
      "requests" to CrateRule("reqwest", "0.12", "High", "Blocking/async HTTP client"),
      "numpy" to CrateRule("ndarray", "0.16", "Medium", "N-dimensional array math"),
      "pandas" to CrateRule("polars", "0.46", "Medium", "DataFrame & CSV/Parquet processing"),
      "fastapi" to CrateRule("axum", "0.8", "High", "Typed async HTTP router"),
      "flask" to CrateRule("axum", "0.8", "High", "HTTP web framework"),
      "express" to CrateRule("axum", "0.8", "High", "HTTP web server"),
      "axios" to CrateRule("reqwest", "0.12", "High", "HTTP client"),
      "zod" to CrateRule("serde + validator", "1.0", "Medium", "Schema validation"),
      "gin" to CrateRule("axum", "0.8", "High", "Go Gin -> Rust Axum HTTP router"),
      "openssl" to CrateRule("rustls", "0.23", "High", "Pure-Rust TLS avoiding C OpenSSL"),
      "zlib" to CrateRule("flate2", "1.0", "High", "Streaming deflate/gzip"),
      "pthread" to CrateRule("std::thread / rayon", "1.10", "High", "Safe thread & work-stealing"),
    )

  fun analyzeProjectDependencies(rootDir: File): Pair<String, List<DependencyMapping>> {
    val mappings = mutableListOf<DependencyMapping>()
    val detectedBuildSystems = linkedSetOf<String>()

    rootDir.walkTopDown().forEach { file ->
      if (!file.isFile || file.length() > 1_000_000L) return@forEach
      val name = file.name.lowercase()
      when {
        name == "build.gradle.kts" || name == "build.gradle" || name == "libs.versions.toml" -> {
          detectedBuildSystems.add("Gradle")
          val text = runCatching { file.readText() }.getOrDefault("")
          extractGradleDeps(text, mappings)
        }
        name == "cargo.toml" -> {
          detectedBuildSystems.add("Cargo")
          val text = runCatching { file.readText() }.getOrDefault("")
          extractCargoDeps(text, mappings)
        }
        name == "package.json" -> {
          detectedBuildSystems.add("npm / Node")
          val text = runCatching { file.readText() }.getOrDefault("")
          extractPackageJsonDeps(text, mappings)
        }
        name == "requirements.txt" || name == "pyproject.toml" -> {
          detectedBuildSystems.add("Python pip / PEP 621")
          val text = runCatching { file.readText() }.getOrDefault("")
          extractPythonDeps(text, mappings)
        }
        name == "go.mod" -> {
          detectedBuildSystems.add("Go Modules")
          val text = runCatching { file.readText() }.getOrDefault("")
          extractGoDeps(text, mappings)
        }
        name == "cmakelists.txt" -> {
          detectedBuildSystems.add("CMake")
          val text = runCatching { file.readText() }.getOrDefault("")
          extractCmakeDeps(text, mappings)
        }
        name == "package.swift" -> {
          detectedBuildSystems.add("SwiftPM")
        }
      }
    }

    val buildSystemLabel =
      if (detectedBuildSystems.isEmpty()) "None / Standalone Sources"
      else detectedBuildSystems.joinToString(" + ")

    return buildSystemLabel to mappings.distinctBy { "${it.sourceEcosystem}:${it.originalDependency}" }
  }

  private fun mapDependency(ecosystem: String, depName: String): DependencyMapping {
    val lower = depName.lowercase()
    val hit = knownMappings.entries.firstOrNull { lower.contains(it.key) }
    return if (hit != null) {
      DependencyMapping(
        sourceEcosystem = ecosystem,
        originalDependency = depName,
        suggestedCrate = hit.value.crate,
        crateVersion = hit.value.version,
        confidence = hit.value.confidence,
        notes = hit.value.notes,
      )
    } else {
      DependencyMapping(
        sourceEcosystem = ecosystem,
        originalDependency = depName,
        suggestedCrate = "manual-crate-review",
        crateVersion = "-",
        confidence = "Manual",
        notes = "No direct 1:1 crate mapping; inspect API surface during planning.",
      )
    }
  }

  private fun extractGradleDeps(text: String, out: MutableList<DependencyMapping>) {
    Regex("""(?:implementation|api|ksp)\(([^)]+)\)""").findAll(text).forEach { m ->
      val dep = m.groupValues[1].trim().trim('"').trim('\'')
      if (dep.isNotBlank() && out.size < 40) {
        out.add(mapDependency("Gradle", dep))
      }
    }
  }

  private fun extractCargoDeps(text: String, out: MutableList<DependencyMapping>) {
    var inDeps = false
    text.lines().forEach { line ->
      val trimmed = line.trim()
      if (trimmed.startsWith("[")) {
        inDeps = trimmed == "[dependencies]" || trimmed == "[dev-dependencies]"
      } else if (inDeps && trimmed.contains("=") && !trimmed.startsWith("#")) {
        val name = trimmed.substringBefore("=").trim()
        val ver = trimmed.substringAfter("=").trim().trim('"')
        if (name.isNotBlank() && out.size < 40) {
          out.add(
            DependencyMapping(
              sourceEcosystem = "Cargo",
              originalDependency = name,
              suggestedCrate = name,
              crateVersion = ver.take(24),
              confidence = "Native",
              notes = "Already a Rust crate dependency.",
            )
          )
        }
      }
    }
  }

  private fun extractPackageJsonDeps(text: String, out: MutableList<DependencyMapping>) {
    Regex(""""([@a-zA-Z0-9_./-]+)"\s*:\s*"([^"]+)"""").findAll(text).forEach { m ->
      val name = m.groupValues[1]
      if (
        name !in setOf("name", "version", "description", "main", "license", "type", "scripts") &&
          !name.startsWith("build") &&
          out.size < 40
      ) {
        out.add(mapDependency("npm", "$name@${m.groupValues[2]}"))
      }
    }
  }

  private fun extractPythonDeps(text: String, out: MutableList<DependencyMapping>) {
    text.lines().forEach { line ->
      val trimmed = line.trim()
      if (
        trimmed.isNotEmpty() &&
          !trimmed.startsWith("#") &&
          !trimmed.startsWith("[") &&
          trimmed.matches(Regex("""^[a-zA-Z0-9_.-]+.*""")) &&
          out.size < 40
      ) {
        val pkg = trimmed.split("==", ">=", "<=", "~=")[0].trim()
        out.add(mapDependency("PyPI", pkg))
      }
    }
  }

  private fun extractGoDeps(text: String, out: MutableList<DependencyMapping>) {
    Regex("""^\s*([a-zA-Z0-9.-]+/[^\s]+)\s+(v[^\s]+)""", RegexOption.MULTILINE)
      .findAll(text)
      .forEach { m ->
        if (out.size < 40) {
          out.add(mapDependency("Go", "${m.groupValues[1]} ${m.groupValues[2]}"))
        }
      }
  }

  private fun extractCmakeDeps(text: String, out: MutableList<DependencyMapping>) {
    Regex("""find_package\(\s*([A-Za-z0-9_+-]+)""").findAll(text).forEach { m ->
      if (out.size < 40) {
        out.add(mapDependency("CMake", m.groupValues[1]))
      }
    }
  }
}
