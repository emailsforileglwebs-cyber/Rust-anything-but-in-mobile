package com.example.engine.export

import android.content.Context
import android.net.Uri
import com.example.data.local.BuildRunEntity
import com.example.data.local.FileEntryEntity
import com.example.data.local.ProjectEntity
import com.example.data.model.ApkInspectionReport
import com.example.data.model.DependencyMapping
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class ExportManager(private val context: Context) {

  suspend fun exportProjectToUri(
    destinationUri: Uri,
    project: ProjectEntity,
    files: List<FileEntryEntity>,
    dependencies: List<DependencyMapping>,
    apkReport: ApkInspectionReport?,
    latestBuild: BuildRunEntity?,
    warnings: List<String>,
  ): Int =
    withContext(Dispatchers.IO) {
      writeDocumentationFiles(project, files, dependencies, apkReport, latestBuild, warnings)
      val outStream =
        context.contentResolver.openOutputStream(destinationUri)
          ?: throw IllegalStateException("Cannot open export destination URI.")
      outStream.use { stream ->
        zipWorkspaceDirectory(File(project.rustOutputPath), File(project.sourceRootPath), stream)
      }
    }

  suspend fun exportProjectToShareCache(
    project: ProjectEntity,
    files: List<FileEntryEntity>,
    dependencies: List<DependencyMapping>,
    apkReport: ApkInspectionReport?,
    latestBuild: BuildRunEntity?,
    warnings: List<String>,
  ): File =
    withContext(Dispatchers.IO) {
      writeDocumentationFiles(project, files, dependencies, apkReport, latestBuild, warnings)
      val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
      val safeName = project.name.replace(Regex("[^A-Za-z0-9_-]"), "_").ifBlank { "rust_project" }
      val zipFile = File(exportDir, "${safeName}_rust_export.zip")
      FileOutputStream(zipFile).use { fos ->
        zipWorkspaceDirectory(File(project.rustOutputPath), File(project.sourceRootPath), fos)
      }
      zipFile
    }

  private fun writeDocumentationFiles(
    project: ProjectEntity,
    files: List<FileEntryEntity>,
    dependencies: List<DependencyMapping>,
    apkReport: ApkInspectionReport?,
    latestBuild: BuildRunEntity?,
    warnings: List<String>,
  ) {
    val rustOutDir = File(project.rustOutputPath).apply { mkdirs() }
    val readme =
      ReadmeGenerator.generateReadme(
        project = project,
        files = files,
        dependencies = dependencies,
        apkReport = apkReport,
        latestBuild = latestBuild,
        warnings = warnings,
      )
    File(rustOutDir, "README.md").writeText(readme)
  }

  private fun zipWorkspaceDirectory(
    rustDir: File,
    originalDir: File,
    outputStream: OutputStream,
  ): Int {
    var entryCount = 0
    val buf = ByteArray(16 * 1024)
    ZipOutputStream(BufferedOutputStream(outputStream)).use { zos ->
      if (rustDir.exists()) {
        rustDir.walkTopDown().forEach { file ->
          if (!file.isFile) return@forEach
          val rel = file.relativeTo(rustDir).path.replace('\\', '/')
          zos.putNextEntry(ZipEntry(rel))
          BufferedInputStream(FileInputStream(file)).use { bis ->
            while (true) {
              val n = bis.read(buf)
              if (n <= 0) break
              zos.write(buf, 0, n)
            }
          }
          zos.closeEntry()
          entryCount++
        }
      }
      // Preserve non-code resources from original APK/project (res/, assets/, LICENSE, NOTICE)
      if (originalDir.exists()) {
        originalDir.walkTopDown().forEach { file ->
          if (!file.isFile) return@forEach
          val rel = file.relativeTo(originalDir).path.replace('\\', '/')
          val shouldPreserve =
            rel.startsWith("res/") ||
              rel.startsWith("assets/") ||
              rel.equals("LICENSE", ignoreCase = true) ||
              rel.equals("NOTICE", ignoreCase = true)
          if (shouldPreserve) {
            zos.putNextEntry(ZipEntry("preserved_resources/$rel"))
            BufferedInputStream(FileInputStream(file)).use { bis ->
              while (true) {
                val n = bis.read(buf)
                if (n <= 0) break
                zos.write(buf, 0, n)
              }
            }
            zos.closeEntry()
            entryCount++
          }
        }
      }
    }
    return entryCount
  }
}
