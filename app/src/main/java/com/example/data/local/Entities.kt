package com.example.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "projects")
data class ProjectEntity(
  @PrimaryKey val id: String,
  val name: String,
  val originalFormat: String,
  val detectedLanguages: String,
  val fileCount: Int,
  val totalBytes: Long,
  val buildSystem: String,
  val estimatedComplexity: String,
  val strategy: String,
  val sourceRootPath: String,
  val rustOutputPath: String,
  val architectureSummary: String,
  val directoryTreePreview: String,
  val dependenciesJson: String,
  val warningsJson: String,
  val apkReportJson: String?,
  val status: String,
  val isArchived: Boolean = false,
  val createdAt: Long,
  val updatedAt: Long,
)

@Entity(
  tableName = "project_files",
  foreignKeys =
    [
      ForeignKey(
        entity = ProjectEntity::class,
        parentColumns = ["id"],
        childColumns = ["projectId"],
        onDelete = ForeignKey.CASCADE,
      )
    ],
  indices = [Index("projectId")],
)
data class FileEntryEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val projectId: String,
  val relativePath: String,
  val rustTargetPath: String?,
  val detectedLanguage: String,
  val sizeBytes: Long,
  val isBinary: Boolean,
  val conversionStatus: String,
  val irSummary: String?,
  val conversionNotes: String?,
  val usedAi: Boolean = false,
)

@Entity(
  tableName = "transform_runs",
  foreignKeys =
    [
      ForeignKey(
        entity = ProjectEntity::class,
        parentColumns = ["id"],
        childColumns = ["projectId"],
        onDelete = ForeignKey.CASCADE,
      )
    ],
  indices = [Index("projectId")],
)
data class TransformRunEntity(
  @PrimaryKey val id: String,
  val projectId: String,
  val scope: String,
  val status: String,
  val currentStage: String,
  val progressPercent: Int,
  val filesProcessed: Int,
  val totalFiles: Int,
  val aiAssistedCount: Int,
  val customInstructions: String,
  val summaryMarkdown: String,
  val startedAt: Long,
  val completedAt: Long?,
)

@Entity(
  tableName = "build_runs",
  foreignKeys =
    [
      ForeignKey(
        entity = ProjectEntity::class,
        parentColumns = ["id"],
        childColumns = ["projectId"],
        onDelete = ForeignKey.CASCADE,
      )
    ],
  indices = [Index("projectId")],
)
data class BuildRunEntity(
  @PrimaryKey val id: String,
  val projectId: String,
  val profile: String,
  val targetTriple: String,
  val status: String,
  val exitCode: Int?,
  val durationMs: Long,
  val logs: String,
  val outputArtifactPath: String?,
  val createdAt: Long,
)

@Entity(
  tableName = "diagnostics",
  foreignKeys =
    [
      ForeignKey(
        entity = ProjectEntity::class,
        parentColumns = ["id"],
        childColumns = ["projectId"],
        onDelete = ForeignKey.CASCADE,
      )
    ],
  indices = [Index("projectId")],
)
data class DiagnosticEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val projectId: String,
  val filePath: String,
  val severity: String,
  val category: String,
  val message: String,
  val suggestion: String,
  val isResolved: Boolean = false,
  val createdAt: Long,
)
