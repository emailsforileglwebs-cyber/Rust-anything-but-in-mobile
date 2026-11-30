package com.example

import com.example.data.local.FileEntryEntity
import com.example.data.local.ProjectEntity
import com.example.data.model.DependencyMapping
import com.example.data.model.DiffLineType
import com.example.data.model.ProjectFormat
import com.example.data.model.SourceLanguage
import com.example.engine.converter.AndroidReconstructor
import com.example.engine.converter.DependencyMapper
import com.example.engine.converter.DiffEngine
import com.example.engine.converter.LanguageAdapters
import com.example.engine.converter.RustCodeGenerator
import com.example.engine.export.ReadmeGenerator
import com.example.engine.toolchain.StaticRustVerifier
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversionPipelineTest {

  @Test
  fun `kotlin and python sources lower through shared IR into idiomatic rust`() {
    val kotlinSrc =
      """
      package com.demo.calc

      enum class Mode { FAST, SAFE }
      data class Config(val retries: Int, val label: String?)

      suspend fun computeScore(input: Int): Int {
          if (input < 0) throw IllegalArgumentException("negative")
          return input
      }
      """
        .trimIndent()

    val ktIr = LanguageAdapters.parseToIr("src/Calc.kt", SourceLanguage.KOTLIN, kotlinSrc)
    val ktRust = RustCodeGenerator.generateRustModule(ktIr, kotlinSrc, includeTests = true)
    assertTrue(ktRust.contains("pub enum Mode"))
    assertTrue(ktRust.contains("pub struct Config"))
    assertTrue(ktRust.contains("pub retries: i32"))
    assertTrue(ktRust.contains("pub label: Option<String>"))
    assertTrue(ktRust.contains("pub async fn compute_score(input: i32) -> Result<i32>"))
    assertTrue(ktRust.contains("#[cfg(test)]"))

    val pySrc =
      """
      def parse_items(count: int) -> list[str]:
          return []
      def test_parse_items():
          pass
      """
        .trimIndent()
    val pyIr = LanguageAdapters.parseToIr("app/parser.py", SourceLanguage.PYTHON, pySrc)
    val pyRust = RustCodeGenerator.generateRustModule(pyIr, pySrc, includeTests = true)
    assertTrue(pyRust.contains("pub fn parse_items(count: i32) -> Vec<String>"))
    assertTrue(pyRust.contains("migrated_test_parse_items"))
  }

  @Test
  fun `dependency mapper maps gradle and python manifests to crates`() {
    val dir = Files.createTempDirectory("dep_map_test").toFile()
    try {
      dir.resolve("build.gradle.kts").writeText(
        """
        dependencies {
          implementation("com.squareup.okhttp3:okhttp:4.12.0")
          implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
        }
        """
          .trimIndent()
      )
      val (buildSys, deps) = DependencyMapper.analyzeProjectDependencies(dir)
      assertTrue(buildSys.contains("Gradle"))
      assertTrue(deps.any { it.suggestedCrate == "reqwest" })
      assertTrue(deps.any { it.suggestedCrate == "tokio" })
    } finally {
      dir.deleteRecursively()
    }
  }

  @Test
  fun `android reconstructor and readme generator emit valid workspace and author credit`() {
    val outDir = Files.createTempDirectory("rust_reconstruct_test").toFile()
    try {
      val generated =
        AndroidReconstructor.reconstructWorkspace(
          projectName = "DemoTracker",
          rustOutputDir = outDir,
          moduleNames = listOf("calc"),
          dependencies =
            listOf(
              DependencyMapping("Gradle", "okhttp", "reqwest", "0.12", "High", "HTTP")
            ),
          apkReport = null,
          includeAndroidShell = true,
        )
      assertTrue(generated.contains("Cargo.toml"))
      assertTrue(generated.contains("src/lib.rs"))
      assertTrue(generated.contains("src/jni_bridge.rs"))
      assertTrue(outDir.resolve("android-shell/app/build.gradle.kts").exists())

      val project =
        ProjectEntity(
          id = "p1",
          name = "DemoTracker",
          originalFormat = ProjectFormat.ANDROID_STUDIO.name,
          detectedLanguages = "KOTLIN",
          fileCount = 1,
          totalBytes = 512,
          buildSystem = "Gradle",
          estimatedComplexity = "LOW",
          strategy = "NON_APK_SOURCE",
          sourceRootPath = outDir.absolutePath,
          rustOutputPath = outDir.absolutePath,
          architectureSummary = "Kotlin Android Project",
          directoryTreePreview = "src/Calc.kt",
          dependenciesJson = "[]",
          warningsJson = "[]",
          apkReportJson = null,
          status = "TRANSFORMED",
          createdAt = 0L,
          updatedAt = 0L,
        )
      val readme =
        ReadmeGenerator.generateReadme(
          project = project,
          files =
            listOf(
              FileEntryEntity(
                projectId = "p1",
                relativePath = "src/Calc.kt",
                rustTargetPath = "src/calc.rs",
                detectedLanguage = "KOTLIN",
                sizeBytes = 100,
                isBinary = false,
                conversionStatus = "CONVERTED",
                irSummary = "1 fn",
                conversionNotes = null,
              )
            ),
          dependencies = emptyList(),
          apkReport = null,
          latestBuild = null,
          warnings = emptyList(),
        )
      assertTrue(readme.contains("Created by:** emailsforileglwebs-cyber"))
      assertTrue(readme.contains("cargo ndk -t arm64-v8a"))

      outDir.resolve("src/calc.rs").writeText("pub fn ok() -> i32 { 1 }\n")
      val staticCheck = StaticRustVerifier.verify(outDir)
      assertTrue(staticCheck.contains("[OK] Cargo.toml manifest structure valid."))
      assertEquals(false, staticCheck.contains("[ERROR]"))
    } finally {
      outDir.deleteRecursively()
    }
  }

  @Test
  fun `diff engine computes added and removed lines`() {
    val diff = DiffEngine.computeDiff("fun a() {}\nval x = 1", "pub fn a() {}\nval x = 1")
    assertTrue(diff.any { it.type == DiffLineType.REMOVED && it.content.contains("fun a()") })
    assertTrue(diff.any { it.type == DiffLineType.ADDED && it.content.contains("pub fn a()") })
    assertTrue(diff.any { it.type == DiffLineType.UNCHANGED && it.content == "val x = 1" })
  }
}
