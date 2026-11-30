package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface ProjectDao {
  @Query("SELECT * FROM projects ORDER BY updatedAt DESC")
  fun observeAllProjects(): Flow<List<ProjectEntity>>

  @Query("SELECT * FROM projects WHERE id = :id LIMIT 1")
  fun observeProject(id: String): Flow<ProjectEntity?>

  @Query("SELECT * FROM projects WHERE id = :id LIMIT 1")
  suspend fun getProjectById(id: String): ProjectEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertProject(project: ProjectEntity)

  @Update
  suspend fun updateProject(project: ProjectEntity)

  @Query("DELETE FROM projects WHERE id = :id")
  suspend fun deleteProjectById(id: String)

  @Query("UPDATE projects SET isArchived = :archived, updatedAt = :updatedAt WHERE id = :id")
  suspend fun setArchived(id: String, archived: Boolean, updatedAt: Long)

  @Query("UPDATE projects SET name = :newName, updatedAt = :updatedAt WHERE id = :id")
  suspend fun renameProject(id: String, newName: String, updatedAt: Long)
}

@Dao
interface FileEntryDao {
  @Query("SELECT * FROM project_files WHERE projectId = :projectId ORDER BY relativePath ASC")
  fun observeFilesForProject(projectId: String): Flow<List<FileEntryEntity>>

  @Query("SELECT * FROM project_files WHERE projectId = :projectId ORDER BY relativePath ASC")
  suspend fun getFilesForProject(projectId: String): List<FileEntryEntity>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insertFiles(files: List<FileEntryEntity>)

  @Update
  suspend fun updateFile(file: FileEntryEntity)

  @Query("DELETE FROM project_files WHERE projectId = :projectId")
  suspend fun deleteFilesForProject(projectId: String)
}

@Dao
interface TransformRunDao {
  @Query("SELECT * FROM transform_runs WHERE projectId = :projectId ORDER BY startedAt DESC")
  fun observeRunsForProject(projectId: String): Flow<List<TransformRunEntity>>

  @Query("SELECT * FROM transform_runs ORDER BY startedAt DESC LIMIT 20")
  fun observeRecentRuns(): Flow<List<TransformRunEntity>>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertRun(run: TransformRunEntity)
}

@Dao
interface BuildRunDao {
  @Query("SELECT * FROM build_runs WHERE projectId = :projectId ORDER BY createdAt DESC")
  fun observeBuildsForProject(projectId: String): Flow<List<BuildRunEntity>>

  @Query("SELECT * FROM build_runs ORDER BY createdAt DESC LIMIT 30")
  fun observeAllBuilds(): Flow<List<BuildRunEntity>>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertBuild(build: BuildRunEntity)
}

@Dao
interface DiagnosticDao {
  @Query("SELECT * FROM diagnostics WHERE projectId = :projectId ORDER BY id DESC")
  fun observeDiagnosticsForProject(projectId: String): Flow<List<DiagnosticEntity>>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insertDiagnostics(items: List<DiagnosticEntity>)

  @Query("DELETE FROM diagnostics WHERE projectId = :projectId")
  suspend fun clearDiagnosticsForProject(projectId: String)
}
