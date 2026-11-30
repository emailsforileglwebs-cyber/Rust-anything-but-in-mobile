package com.example.data.repository

import android.content.Context
import android.net.Uri
import com.example.data.local.AppDatabase
import com.example.data.local.BuildRunEntity
import com.example.data.local.DiagnosticEntity
import com.example.data.local.FileEntryEntity
import com.example.data.local.ProjectEntity
import com.example.data.local.TransformRunEntity
import com.example.engine.importer.UniversalImporter
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

class ProjectRepository(context: Context) {
  private val appContext = context.applicationContext
  private val db = AppDatabase.getInstance(appContext)
  private val projectDao = db.projectDao()
  private val fileDao = db.fileEntryDao()
  private val runDao = db.transformRunDao()
  private val buildDao = db.buildRunDao()
  private val diagDao = db.diagnosticDao()
  private val importer = UniversalImporter(appContext)

  val allProjects: Flow<List<ProjectEntity>> = projectDao.observeAllProjects()
  val recentRuns: Flow<List<TransformRunEntity>> = runDao.observeRecentRuns()
  val allBuilds: Flow<List<BuildRunEntity>> = buildDao.observeAllBuilds()

  fun observeProject(projectId: String): Flow<ProjectEntity?> = projectDao.observeProject(projectId)

  fun observeFiles(projectId: String): Flow<List<FileEntryEntity>> =
    fileDao.observeFilesForProject(projectId)

  fun observeRuns(projectId: String): Flow<List<TransformRunEntity>> =
    runDao.observeRunsForProject(projectId)

  fun observeBuilds(projectId: String): Flow<List<BuildRunEntity>> =
    buildDao.observeBuildsForProject(projectId)

  fun observeDiagnostics(projectId: String): Flow<List<DiagnosticEntity>> =
    diagDao.observeDiagnosticsForProject(projectId)

  suspend fun importUris(uris: List<Uri>, onProgress: (String) -> Unit): ProjectEntity {
    return importUrisDetailed(uris) { onProgress(it.statusMessage) }
  }

  suspend fun importUrisDetailed(
    uris: List<Uri>,
    onProgress: (com.example.data.model.ImportProgressState) -> Unit,
  ): ProjectEntity {
    val bundle = importer.importFromUrisDetailed(uris, onProgress)
    projectDao.upsertProject(bundle.project)
    fileDao.insertFiles(bundle.files)
    return bundle.project
  }

  suspend fun importTree(treeUri: Uri, onProgress: (String) -> Unit): ProjectEntity {
    return importTreeDetailed(treeUri) { onProgress(it.statusMessage) }
  }

  suspend fun importTreeDetailed(
    treeUri: Uri,
    onProgress: (com.example.data.model.ImportProgressState) -> Unit,
  ): ProjectEntity {
    val bundle = importer.importFromTreeUriDetailed(treeUri, onProgress)
    projectDao.upsertProject(bundle.project)
    fileDao.insertFiles(bundle.files)
    return bundle.project
  }

  suspend fun renameProject(projectId: String, newName: String) {
    if (newName.isBlank()) return
    projectDao.renameProject(projectId, newName.trim(), System.currentTimeMillis())
  }

  suspend fun setArchived(projectId: String, archived: Boolean) {
    projectDao.setArchived(projectId, archived, System.currentTimeMillis())
  }

  suspend fun duplicateProject(projectId: String): ProjectEntity? =
    withContext(Dispatchers.IO) {
      val orig = projectDao.getProjectById(projectId) ?: return@withContext null
      val newId = UUID.randomUUID().toString()
      val newRoot = File(appContext.filesDir, "workspaces/$newId")
      val newSource = File(newRoot, "original").apply { mkdirs() }
      val newRust = File(newRoot, "rust_out").apply { mkdirs() }

      val origSource = File(orig.sourceRootPath)
      if (origSource.exists()) origSource.copyRecursively(newSource, overwrite = true)
      val origRust = File(orig.rustOutputPath)
      if (origRust.exists()) origRust.copyRecursively(newRust, overwrite = true)

      val now = System.currentTimeMillis()
      val copy =
        orig.copy(
          id = newId,
          name = "${orig.name} (Copy)",
          sourceRootPath = newSource.absolutePath,
          rustOutputPath = newRust.absolutePath,
          createdAt = now,
          updatedAt = now,
        )
      projectDao.upsertProject(copy)

      val origFiles = fileDao.getFilesForProject(projectId)
      fileDao.insertFiles(origFiles.map { it.copy(id = 0, projectId = newId) })
      copy
    }

  suspend fun deleteProject(projectId: String) =
    withContext(Dispatchers.IO) {
      val proj = projectDao.getProjectById(projectId)
      projectDao.deleteProjectById(projectId)
      proj?.let {
        File(it.sourceRootPath).parentFile?.deleteRecursively()
      }
    }

  suspend fun saveConversionResult(
    project: ProjectEntity,
    run: TransformRunEntity,
    updatedFiles: List<FileEntryEntity>,
    diagnostics: List<DiagnosticEntity>,
  ) {
    runDao.upsertRun(run)
    fileDao.deleteFilesForProject(project.id)
    fileDao.insertFiles(updatedFiles)
    diagDao.clearDiagnosticsForProject(project.id)
    diagDao.insertDiagnostics(diagnostics)
    projectDao.upsertProject(
      project.copy(
        status = if (run.status == "COMPLETED") "TRANSFORMED" else "PARTIAL",
        updatedAt = System.currentTimeMillis(),
      )
    )
  }

  suspend fun saveBuildRun(build: BuildRunEntity) {
    buildDao.upsertBuild(build)
  }

  suspend fun readTextFilePreview(baseDir: String, relativePath: String?): String =
    withContext(Dispatchers.IO) {
      if (relativePath.isNullOrBlank()) return@withContext ""
      val file = File(baseDir, relativePath)
      if (!file.exists() || !file.isFile) return@withContext "// File not generated yet."
      if (file.length() > 300_000L) {
        return@withContext file.bufferedReader().use { reader ->
          val buf = CharArray(32_000)
          val n = reader.read(buf)
          if (n > 0) String(buf, 0, n) + "\n\n// ... truncated preview (${file.length()} bytes total)"
          else ""
        }
      }
      runCatching { file.readText() }.getOrDefault("// Unable to decode binary or unreadable file.")
    }

  suspend fun listGeneratedRustFiles(rustOutputPath: String): List<String> =
    withContext(Dispatchers.IO) {
      val dir = File(rustOutputPath)
      if (!dir.exists()) return@withContext emptyList()
      dir
        .walkTopDown()
        .filter { it.isFile }
        .map { it.relativeTo(dir).path.replace('\\', '/') }
        .sorted()
        .toList()
    }

  suspend fun clearExportCache(): Long =
    withContext(Dispatchers.IO) {
      val cacheDir = File(appContext.cacheDir, "exports")
      val freed = cacheDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
      cacheDir.deleteRecursively()
      freed
    }
}
