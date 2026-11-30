package com.example.engine.importer

import android.os.StatFs
import com.example.engine.apk.SelectiveApkStats
import java.io.BufferedInputStream
import java.io.EOFException
import java.io.File
import java.io.FileOutputStream
import java.io.FilterInputStream
import java.io.InputStream
import java.util.zip.GZIPInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive

class InsufficientStorageException(
  val availableBytes: Long,
  val requiredBytes: Long,
  message: String,
) : IllegalStateException(message)

class CorruptedArchiveException(
  message: String,
  cause: Throwable? = null,
) : IllegalStateException(message, cause)

class ZipBombDetectedException(message: String) : SecurityException(message)

data class DeviceStorageAndMemory(
  val availableStorageBytes: Long,
  val availableRamBytes: Long,
  val totalRamBytes: Long,
)

data class ExtractionProgress(
  val processedEntries: Int,
  val extractedEntries: Int,
  val skippedEntries: Int,
  val currentEntry: String,
  val compressedBytesRead: Long,
  val extractedBytes: Long,
  val percent: Int,
)

data class ExtractionReport(
  val extractedFiles: Int,
  val totalExtractedBytes: Long,
  val rejectedEntries: List<String>,
  val processedEntries: Int = extractedFiles,
  val selectiveStats: SelectiveApkStats? = null,
)

private class CountingInputStream(input: InputStream) : FilterInputStream(input) {
  var bytesRead: Long = 0L
    private set

  override fun read(): Int {
    val b = super.read()
    if (b != -1) bytesRead++
    return b
  }

  override fun read(b: ByteArray, off: Int, len: Int): Int {
    val n = super.read(b, off, len)
    if (n > 0) bytesRead += n
    return n
  }
}

object ArchiveExtractor {
  const val LARGE_APK_THRESHOLD_BYTES = 100L * 1024L * 1024L
  private const val MAX_ADAPTIVE_EXTRACTION_CEILING = 2L * 1024L * 1024L * 1024L // 2 GB ceiling
  private const val MAX_SCAN_ENTRIES = 100_000
  private const val MAX_SMALL_CONFIG_EXTRACTED = 400
  private const val MAX_SMALL_CONFIG_BYTES = 256L * 1024L

  private const val ZIP_BOMB_ENTRY_MIN_BYTES = 10L * 1024L * 1024L
  private const val ZIP_BOMB_ENTRY_RATIO = 100.0
  private const val ZIP_BOMB_CUMULATIVE_MIN_BYTES = 64L * 1024L * 1024L
  private const val ZIP_BOMB_CUMULATIVE_RATIO = 150.0

  fun adaptiveBufferSize(availableRamBytes: Long): Int {
    return if (availableRamBytes >= 1536L * 1024L * 1024L) 64 * 1024 else 32 * 1024
  }

  fun queryStorageAndMemory(
    targetDir: File,
    availableStorageOverrideBytes: Long? = null,
  ): DeviceStorageAndMemory {
    val parent = if (targetDir.exists()) targetDir else targetDir.parentFile ?: targetDir
    if (!parent.exists()) parent.mkdirs()

    val availableStorage =
      availableStorageOverrideBytes
        ?: runCatching { StatFs(parent.absolutePath).availableBytes }
          .getOrElse { parent.usableSpace.takeIf { it > 0L } ?: 0L }

    val rt = Runtime.getRuntime()
    val maxHeap = rt.maxMemory().coerceAtLeast(128L * 1024L * 1024L)
    val usedHeap = (rt.totalMemory() - rt.freeMemory()).coerceAtLeast(0L)
    val availHeap = (maxHeap - usedHeap).coerceAtLeast(0L)

    return DeviceStorageAndMemory(
      availableStorageBytes = availableStorage,
      availableRamBytes = availHeap,
      totalRamBytes = maxHeap,
    )
  }

  fun checkStorageAvailable(
    targetDir: File,
    requiredBytesEstimate: Long = 24L * 1024L * 1024L,
    availableStorageOverrideBytes: Long? = null,
  ): Long {
    val stats = queryStorageAndMemory(targetDir, availableStorageOverrideBytes)
    val available = stats.availableStorageBytes
    if (available in 0 until requiredBytesEstimate) {
      val availMb = available / (1024 * 1024)
      val needMb = requiredBytesEstimate / (1024 * 1024)
      throw InsufficientStorageException(
        availableBytes = available,
        requiredBytes = requiredBytesEstimate,
        message =
          "Insufficient storage space: ${availMb}MB available, at least ${needMb}MB required.",
      )
    }
    return available
  }

  fun computeAdaptiveExtractionLimit(availableStorageBytes: Long): Long {
    val safetyHeadroom =
      (availableStorageBytes / 10L).coerceIn(16L * 1024L * 1024L, 64L * 1024L * 1024L)
    val usable = (availableStorageBytes - safetyHeadroom).coerceAtLeast(16L * 1024L * 1024L)
    return minOf(usable, MAX_ADAPTIVE_EXTRACTION_CEILING)
  }

  /**
   * Resolves [entryName] safely inside [destDir], throwing SecurityException on any Zip-Slip path
   * traversal attempt.
   */
  fun resolveSafeChild(destDir: File, entryName: String): File {
    val sanitized = entryName.replace('\\', '/').trimStart('/')
    val canonicalRoot = destDir.canonicalFile
    val targetFile = File(canonicalRoot, sanitized).canonicalFile
    val rootPrefix =
      canonicalRoot.path.let { if (it.endsWith(File.separator)) it else it + File.separator }
    if (targetFile.path != canonicalRoot.path && !targetFile.path.startsWith(rootPrefix)) {
      throw SecurityException("Blocked path traversal entry: $entryName")
    }
    return targetFile
  }

  fun shouldExtractEntryInSelectiveApkMode(
    entryName: String,
    declaredSize: Long,
    smallConfigCount: Int,
  ): Boolean {
    val rel = entryName.replace('\\', '/').trimStart('/')
    val lower = rel.lowercase()
    return when {
      lower == "androidmanifest.xml" || lower.endsWith("/androidmanifest.xml") -> true
      lower.endsWith(".dex") -> true
      (lower.startsWith("lib/") || lower.contains("/lib/")) && lower.endsWith(".so") -> true
      lower.startsWith("meta-inf/") &&
        (lower.endsWith(".sf") ||
          lower.endsWith(".rsa") ||
          lower.endsWith(".ec") ||
          lower.endsWith(".dsa") ||
          lower.endsWith(".version") ||
          lower.startsWith("meta-inf/services/")) -> true
      lower.startsWith("kotlin/") && lower.endsWith(".kotlin_builtins") -> true
      (lower.startsWith("res/values") || lower.startsWith("res/xml/")) &&
        lower.endsWith(".xml") &&
        smallConfigCount < MAX_SMALL_CONFIG_EXTRACTED &&
        (declaredSize < 0L || declaredSize <= MAX_SMALL_CONFIG_BYTES) -> true
      lower.startsWith("assets/") &&
        (lower.endsWith(".json") ||
          lower.endsWith(".xml") ||
          lower.endsWith(".txt") ||
          lower.endsWith(".properties")) &&
        smallConfigCount < MAX_SMALL_CONFIG_EXTRACTED &&
        (declaredSize < 0L || declaredSize <= MAX_SMALL_CONFIG_BYTES) -> true
      else -> false
    }
  }

  private fun checkEntryZipBomb(
    entryName: String,
    uncompressedSoFar: Long,
    compressedBytes: Long,
    totalDecompressed: Long,
    totalCompressed: Long,
  ) {
    if (uncompressedSoFar > ZIP_BOMB_ENTRY_MIN_BYTES && compressedBytes > 0L) {
      val ratio = uncompressedSoFar.toDouble() / compressedBytes.toDouble()
      if (ratio > ZIP_BOMB_ENTRY_RATIO) {
        throw ZipBombDetectedException(
          "ZIP bomb detected in '$entryName' (compression ratio ${ratio.toInt()}x exceeds ${ZIP_BOMB_ENTRY_RATIO.toInt()}x safety threshold)."
        )
      }
    }
    if (totalDecompressed > ZIP_BOMB_CUMULATIVE_MIN_BYTES && totalCompressed > 0L) {
      val totalRatio = totalDecompressed.toDouble() / totalCompressed.toDouble()
      if (totalRatio > ZIP_BOMB_CUMULATIVE_RATIO) {
        throw ZipBombDetectedException(
          "ZIP bomb detected: cumulative decompression ratio ${totalRatio.toInt()}x exceeds safety limit."
        )
      }
    }
  }

  /** Backward-compatible streaming ZIP extraction entrypoint. */
  suspend fun extractZipStream(
    inputStream: InputStream,
    destDir: File,
    onProgress: (Int, String) -> Unit = { _, _ -> },
  ): ExtractionReport {
    return extractZipStream(
      inputStream = inputStream,
      destDir = destDir,
      archiveSizeHintBytes = -1L,
      selectiveApkMode = false,
      availableStorageOverrideBytes = null,
      onDetailedProgress = { prog -> onProgress(prog.extractedEntries, prog.currentEntry) },
    )
  }

  suspend fun extractZipStream(
    inputStream: InputStream,
    destDir: File,
    archiveSizeHintBytes: Long = -1L,
    selectiveApkMode: Boolean = false,
    availableStorageOverrideBytes: Long? = null,
    onDetailedProgress: (ExtractionProgress) -> Unit = {},
  ): ExtractionReport {
    destDir.mkdirs()
    val minRequired = if (selectiveApkMode) 48L * 1024L * 1024L else 16L * 1024L * 1024L
    val availableBytes =
      checkStorageAvailable(destDir, minRequired, availableStorageOverrideBytes)
    val adaptiveMaxExtracted = computeAdaptiveExtractionLimit(availableBytes)
    val sysStats = queryStorageAndMemory(destDir, availableStorageOverrideBytes)
    val bufSize = adaptiveBufferSize(sysStats.availableRamBytes)
    val buffer = ByteArray(bufSize)

    var processedCount = 0
    var extractedCount = 0
    var skippedCount = 0
    var smallConfigCount = 0
    var extractedBytes = 0L
    var totalDecompressedStreamBytes = 0L
    val rejected = mutableListOf<String>()

    var skippedResourceCount = 0
    var skippedResourceBytes = 0L
    var skippedAssetCount = 0
    var skippedAssetBytes = 0L
    var skippedHasResourcesArsc = false
    val skippedSignatures = mutableListOf<String>()

    val countingStream = CountingInputStream(BufferedInputStream(inputStream, bufSize))
    var activePartialFile: File? = null

    try {
      ZipInputStream(countingStream).use { zis ->
        while (true) {
          coroutineContext.ensureActive()
          val entry: ZipEntry =
            try {
              zis.nextEntry ?: break
            } catch (e: ZipException) {
              throw CorruptedArchiveException(
                "Corrupted ZIP/APK header or entry: ${e.localizedMessage ?: "invalid format"}",
                e,
              )
            } catch (e: EOFException) {
              throw CorruptedArchiveException("Truncated ZIP/APK archive: unexpected end of file.", e)
            } catch (e: IllegalArgumentException) {
              throw CorruptedArchiveException(
                "Malformed ZIP/APK entry metadata: ${e.localizedMessage ?: "invalid entry"}",
                e,
              )
            }

          processedCount++
          if (processedCount > MAX_SCAN_ENTRIES) {
            rejected.add("Entry scan cap reached ($MAX_SCAN_ENTRIES entries); remaining skipped.")
            break
          }

          val safeTarget =
            try {
              resolveSafeChild(destDir, entry.name)
            } catch (se: SecurityException) {
              rejected.add(se.message ?: "Blocked unsafe path: ${entry.name}")
              runCatching { zis.closeEntry() }
              continue
            }

          if (entry.isDirectory) {
            if (!selectiveApkMode) safeTarget.mkdirs()
            zis.closeEntry()
            continue
          }

          val entryStartCompressed = countingStream.bytesRead
          if (entry.compressedSize > 0L && entry.size > ZIP_BOMB_ENTRY_MIN_BYTES) {
            checkEntryZipBomb(
              entryName = entry.name,
              uncompressedSoFar = entry.size,
              compressedBytes = entry.compressedSize,
              totalDecompressed = totalDecompressedStreamBytes + entry.size,
              totalCompressed = maxOf(1024L, countingStream.bytesRead),
            )
          }

          val shouldWrite =
            !selectiveApkMode ||
              shouldExtractEntryInSelectiveApkMode(entry.name, entry.size, smallConfigCount)

          if (shouldWrite) {
            if (selectiveApkMode && (entry.name.startsWith("res/") || entry.name.startsWith("assets/"))) {
              smallConfigCount++
            }
            safeTarget.parentFile?.mkdirs()
            activePartialFile = safeTarget
            var entryDecompressed = 0L
            FileOutputStream(safeTarget).use { fos ->
              while (true) {
                coroutineContext.ensureActive()
                val read =
                  try {
                    zis.read(buffer)
                  } catch (e: ZipException) {
                    throw CorruptedArchiveException(
                      "Corrupted data in entry '${entry.name}': ${e.localizedMessage}",
                      e,
                    )
                  } catch (e: EOFException) {
                    throw CorruptedArchiveException(
                      "Truncated data in entry '${entry.name}'.",
                      e,
                    )
                  }
                if (read <= 0) break
                entryDecompressed += read
                totalDecompressedStreamBytes += read
                extractedBytes += read

                val compressedDelta =
                  when {
                    entry.compressedSize > 0L -> entry.compressedSize
                    else -> maxOf(4096L, countingStream.bytesRead - entryStartCompressed)
                  }
                checkEntryZipBomb(
                  entryName = entry.name,
                  uncompressedSoFar = entryDecompressed,
                  compressedBytes = compressedDelta,
                  totalDecompressed = totalDecompressedStreamBytes,
                  totalCompressed = maxOf(4096L, countingStream.bytesRead),
                )

                if (extractedBytes > adaptiveMaxExtracted) {
                  throw InsufficientStorageException(
                    availableBytes = availableBytes,
                    requiredBytes = extractedBytes + 32L * 1024L * 1024L,
                    message =
                      "Extracted payload (${extractedBytes / (1024 * 1024)}MB) exceeds safe adaptive storage budget (${adaptiveMaxExtracted / (1024 * 1024)}MB).",
                  )
                }
                fos.write(buffer, 0, read)
              }
            }
            activePartialFile = null
            extractedCount++
          } else {
            // Selective Large APK Mode: drain stream to verify integrity & ZIP bomb safety without writing heavy media to disk
            var entryDecompressed = 0L
            while (true) {
              coroutineContext.ensureActive()
              val read =
                try {
                  zis.read(buffer)
                } catch (e: ZipException) {
                  throw CorruptedArchiveException(
                    "Corrupted resource entry '${entry.name}': ${e.localizedMessage}",
                    e,
                  )
                } catch (e: EOFException) {
                  throw CorruptedArchiveException(
                    "Truncated resource entry '${entry.name}'.",
                    e,
                  )
                }
              if (read <= 0) break
              entryDecompressed += read
              totalDecompressedStreamBytes += read
              val compressedDelta =
                when {
                  entry.compressedSize > 0L -> entry.compressedSize
                  else -> maxOf(4096L, countingStream.bytesRead - entryStartCompressed)
                }
              checkEntryZipBomb(
                entryName = entry.name,
                uncompressedSoFar = entryDecompressed,
                compressedBytes = compressedDelta,
                totalDecompressed = totalDecompressedStreamBytes,
                totalCompressed = maxOf(4096L, countingStream.bytesRead),
              )
            }
            skippedCount++
            val relLower = entry.name.replace('\\', '/').trimStart('/').lowercase()
            when {
              relLower == "resources.arsc" || relLower.endsWith("/resources.arsc") -> {
                skippedHasResourcesArsc = true
                skippedResourceBytes += entryDecompressed
              }
              relLower.startsWith("assets/") -> {
                skippedAssetCount++
                skippedAssetBytes += entryDecompressed
              }
              else -> {
                skippedResourceCount++
                skippedResourceBytes += entryDecompressed
              }
            }
          }

          if (processedCount % 25 == 0 || shouldWrite) {
            val pct =
              if (archiveSizeHintBytes > 0L) {
                ((countingStream.bytesRead.toDouble() / archiveSizeHintBytes.toDouble()) * 100.0)
                  .toInt()
                  .coerceIn(1, 99)
              } else {
                ((processedCount.coerceAtMost(500).toDouble() / 500.0) * 90.0).toInt().coerceIn(5, 95)
              }
            onDetailedProgress(
              ExtractionProgress(
                processedEntries = processedCount,
                extractedEntries = extractedCount,
                skippedEntries = skippedCount,
                currentEntry = entry.name,
                compressedBytesRead = countingStream.bytesRead,
                extractedBytes = extractedBytes,
                percent = pct,
              )
            )
          }

          runCatching { zis.closeEntry() }
        }
      }

      if (processedCount == 0 && countingStream.bytesRead > 0L) {
        throw CorruptedArchiveException("Archive appears corrupted or is not a valid ZIP/APK container.")
      }
      if (processedCount == 0 && countingStream.bytesRead == 0L) {
        throw CorruptedArchiveException("Archive is empty (0 bytes).")
      }

      val selectiveStats =
        if (selectiveApkMode) {
          SelectiveApkStats(
            largeApkMode = archiveSizeHintBytes >= LARGE_APK_THRESHOLD_BYTES || selectiveApkMode,
            originalArchiveBytes =
              if (archiveSizeHintBytes > 0L) archiveSizeHintBytes else countingStream.bytesRead,
            extractedWorkspaceBytes = extractedBytes,
            skippedResourceCount = skippedResourceCount,
            skippedResourceBytes = skippedResourceBytes,
            skippedAssetCount = skippedAssetCount,
            skippedAssetBytes = skippedAssetBytes,
            skippedHasResourcesArsc = skippedHasResourcesArsc,
            skippedSignatures = skippedSignatures,
            skippedHeavyEntryCount = skippedCount,
          )
        } else {
          null
        }

      onDetailedProgress(
        ExtractionProgress(
          processedEntries = processedCount,
          extractedEntries = extractedCount,
          skippedEntries = skippedCount,
          currentEntry = "Extraction complete",
          compressedBytesRead = countingStream.bytesRead,
          extractedBytes = extractedBytes,
          percent = 100,
        )
      )

      return ExtractionReport(
        extractedFiles = extractedCount,
        totalExtractedBytes = extractedBytes,
        rejectedEntries = rejected,
        processedEntries = processedCount,
        selectiveStats = selectiveStats,
      )
    } catch (t: Throwable) {
      activePartialFile?.let { runCatching { it.delete() } }
      if (t is CancellationException) throw t
      throw t
    }
  }

  /**
   * Random-access selective inspection and extraction for large local APK/AAB files (e.g. 443 MB
   * TikTok APKs). Reads only the ZIP Central Directory into memory, validates against ZIP bombs and
   * corruption, and selectively extracts manifest, multi-DEX, native ELF `.so`, and metadata
   * without duplicating the whole archive on disk or loading the APK into RAM.
   */
  suspend fun extractLargeApkFile(
    apkFile: File,
    destDir: File,
    selectiveApkMode: Boolean = true,
    availableStorageOverrideBytes: Long? = null,
    onDetailedProgress: (ExtractionProgress) -> Unit = {},
  ): ExtractionReport {
    if (!apkFile.exists() || !apkFile.isFile || apkFile.length() < 22L) {
      throw CorruptedArchiveException("APK file is missing or truncated (${apkFile.name}).")
    }
    destDir.mkdirs()
    val archiveBytes = apkFile.length()
    val isLargeMode = selectiveApkMode || archiveBytes >= LARGE_APK_THRESHOLD_BYTES
    val minRequired = if (isLargeMode) 48L * 1024L * 1024L else 16L * 1024L * 1024L
    val availableBytes =
      checkStorageAvailable(destDir, minRequired, availableStorageOverrideBytes)
    val adaptiveMaxExtracted = computeAdaptiveExtractionLimit(availableBytes)
    val sysStats = queryStorageAndMemory(destDir, availableStorageOverrideBytes)
    val buffer = ByteArray(adaptiveBufferSize(sysStats.availableRamBytes))

    var processedCount = 0
    var extractedCount = 0
    var skippedCount = 0
    var smallConfigCount = 0
    var extractedBytes = 0L
    var totalDeclaredDecompressed = 0L
    var totalDeclaredCompressed = 0L
    val rejected = mutableListOf<String>()

    var skippedResourceCount = 0
    var skippedResourceBytes = 0L
    var skippedAssetCount = 0
    var skippedAssetBytes = 0L
    var skippedHasResourcesArsc = false

    var activePartialFile: File? = null

    val zipFile =
      try {
        ZipFile(apkFile)
      } catch (e: ZipException) {
        throw CorruptedArchiveException(
          "Corrupted APK Central Directory: ${e.localizedMessage ?: "invalid ZIP"}",
          e,
        )
      } catch (e: Throwable) {
        throw CorruptedArchiveException(
          "Unable to open APK archive: ${e.localizedMessage ?: "unknown error"}",
          e,
        )
      }

    try {
      zipFile.use { zf ->
        val totalEntries = zf.size().coerceAtLeast(1)
        val entriesEnum = zf.entries()

        while (entriesEnum.hasMoreElements()) {
          coroutineContext.ensureActive()
          val entry = entriesEnum.nextElement()
          processedCount++
          if (processedCount > MAX_SCAN_ENTRIES) {
            rejected.add("Entry scan cap reached ($MAX_SCAN_ENTRIES entries); remaining skipped.")
            break
          }

          val safeTarget =
            try {
              resolveSafeChild(destDir, entry.name)
            } catch (se: SecurityException) {
              rejected.add(se.message ?: "Blocked unsafe path: ${entry.name}")
              continue
            }

          if (entry.isDirectory) {
            if (!isLargeMode) safeTarget.mkdirs()
            continue
          }

          val declaredSize = entry.size.coerceAtLeast(0L)
          val declaredComp = entry.compressedSize.coerceAtLeast(0L)
          totalDeclaredDecompressed += declaredSize
          totalDeclaredCompressed += declaredComp
          checkEntryZipBomb(
            entryName = entry.name,
            uncompressedSoFar = declaredSize,
            compressedBytes = maxOf(1L, declaredComp),
            totalDecompressed = totalDeclaredDecompressed,
            totalCompressed = maxOf(1L, totalDeclaredCompressed),
          )

          val shouldWrite =
            !isLargeMode ||
              shouldExtractEntryInSelectiveApkMode(entry.name, entry.size, smallConfigCount)

          if (shouldWrite) {
            if (isLargeMode && (entry.name.startsWith("res/") || entry.name.startsWith("assets/"))) {
              smallConfigCount++
            }
            safeTarget.parentFile?.mkdirs()
            activePartialFile = safeTarget
            var entryActualBytes = 0L
            zf.getInputStream(entry).use { entryStream ->
              FileOutputStream(safeTarget).use { fos ->
                while (true) {
                  coroutineContext.ensureActive()
                  val n =
                    try {
                      entryStream.read(buffer)
                    } catch (e: ZipException) {
                      throw CorruptedArchiveException(
                        "Corrupted entry '${entry.name}': ${e.localizedMessage}",
                        e,
                      )
                    } catch (e: EOFException) {
                      throw CorruptedArchiveException("Truncated entry '${entry.name}'.", e)
                    }
                  if (n <= 0) break
                  entryActualBytes += n
                  extractedBytes += n
                  checkEntryZipBomb(
                    entryName = entry.name,
                    uncompressedSoFar = entryActualBytes,
                    compressedBytes = maxOf(4096L, declaredComp),
                    totalDecompressed = extractedBytes,
                    totalCompressed = maxOf(4096L, archiveBytes),
                  )
                  if (extractedBytes > adaptiveMaxExtracted) {
                    throw InsufficientStorageException(
                      availableBytes = availableBytes,
                      requiredBytes = extractedBytes + 32L * 1024L * 1024L,
                      message =
                        "Extracted files exceed safe adaptive storage budget (${adaptiveMaxExtracted / (1024 * 1024)}MB).",
                    )
                  }
                  fos.write(buffer, 0, n)
                }
              }
            }
            activePartialFile = null
            extractedCount++
          } else {
            skippedCount++
            val relLower = entry.name.replace('\\', '/').trimStart('/').lowercase()
            when {
              relLower == "resources.arsc" || relLower.endsWith("/resources.arsc") -> {
                skippedHasResourcesArsc = true
                skippedResourceBytes += declaredSize
              }
              relLower.startsWith("assets/") -> {
                skippedAssetCount++
                skippedAssetBytes += declaredSize
              }
              else -> {
                skippedResourceCount++
                skippedResourceBytes += declaredSize
              }
            }
          }

          if (processedCount % 50 == 0 || shouldWrite) {
            val pct = ((processedCount.toDouble() / totalEntries.toDouble()) * 100.0).toInt().coerceIn(1, 99)
            onDetailedProgress(
              ExtractionProgress(
                processedEntries = processedCount,
                extractedEntries = extractedCount,
                skippedEntries = skippedCount,
                currentEntry = entry.name,
                compressedBytesRead = totalDeclaredCompressed,
                extractedBytes = extractedBytes,
                percent = pct,
              )
            )
          }
        }
      }

      if (processedCount == 0) {
        throw CorruptedArchiveException("APK/ZIP archive contains 0 entries.")
      }

      onDetailedProgress(
        ExtractionProgress(
          processedEntries = processedCount,
          extractedEntries = extractedCount,
          skippedEntries = skippedCount,
          currentEntry = "Extraction complete",
          compressedBytesRead = archiveBytes,
          extractedBytes = extractedBytes,
          percent = 100,
        )
      )

      return ExtractionReport(
        extractedFiles = extractedCount,
        totalExtractedBytes = extractedBytes,
        rejectedEntries = rejected,
        processedEntries = processedCount,
        selectiveStats =
          SelectiveApkStats(
            largeApkMode = archiveBytes >= LARGE_APK_THRESHOLD_BYTES || isLargeMode,
            originalArchiveBytes = archiveBytes,
            extractedWorkspaceBytes = extractedBytes,
            skippedResourceCount = skippedResourceCount,
            skippedResourceBytes = skippedResourceBytes,
            skippedAssetCount = skippedAssetCount,
            skippedAssetBytes = skippedAssetBytes,
            skippedHasResourcesArsc = skippedHasResourcesArsc,
            skippedHeavyEntryCount = skippedCount,
          ),
      )
    } catch (t: Throwable) {
      activePartialFile?.let { runCatching { it.delete() } }
      if (t is CancellationException) throw t
      throw t
    }
  }

  suspend fun extractTarStream(
    inputStream: InputStream,
    destDir: File,
    gzipped: Boolean,
    onProgress: (Int, String) -> Unit = { _, _ -> },
  ): ExtractionReport {
    destDir.mkdirs()
    val availableBytes = checkStorageAvailable(destDir)
    val adaptiveMaxExtracted = computeAdaptiveExtractionLimit(availableBytes)
    val stream =
      if (gzipped) GZIPInputStream(BufferedInputStream(inputStream, 32 * 1024))
      else BufferedInputStream(inputStream, 32 * 1024)

    var fileCount = 0
    var totalBytes = 0L
    val rejected = mutableListOf<String>()
    val header = ByteArray(512)
    val copyBuf = ByteArray(32 * 1024)

    stream.use { tarIn ->
      while (true) {
        coroutineContext.ensureActive()
        val readHeader = readFully(tarIn, header)
        if (readHeader < 512 || header.all { it == 0.toByte() }) break

        val rawName = parseTarString(header, 0, 100)
        val prefix = parseTarString(header, 345, 155)
        val fullName = if (prefix.isNotEmpty()) "$prefix/$rawName" else rawName
        val typeFlag = header[156].toInt().toChar()
        val fileSize = parseTarOctal(header, 124, 12)

        if (fullName.isBlank()) {
          skipFully(tarIn, paddedTarSize(fileSize))
          continue
        }
        if (fileCount >= MAX_SCAN_ENTRIES) {
          rejected.add("TAR entry limit reached ($MAX_SCAN_ENTRIES).")
          break
        }

        val safeTarget =
          try {
            resolveSafeChild(destDir, fullName)
          } catch (se: SecurityException) {
            rejected.add(se.message ?: "Blocked unsafe path: $fullName")
            skipFully(tarIn, paddedTarSize(fileSize))
            continue
          }

        when (typeFlag) {
          '5' -> {
            safeTarget.mkdirs()
            skipFully(tarIn, paddedTarSize(fileSize))
          }
          '0',
          '\u0000' -> {
            safeTarget.parentFile?.mkdirs()
            var remaining = fileSize
            FileOutputStream(safeTarget).use { fos ->
              while (remaining > 0) {
                coroutineContext.ensureActive()
                val toRead = minOf(remaining, copyBuf.size.toLong()).toInt()
                val n = tarIn.read(copyBuf, 0, toRead)
                if (n <= 0) break
                totalBytes += n
                if (totalBytes > adaptiveMaxExtracted) {
                  throw InsufficientStorageException(
                    availableBytes = availableBytes,
                    requiredBytes = totalBytes + 32L * 1024L * 1024L,
                    message = "TAR archive exceeds safe adaptive storage limit.",
                  )
                }
                fos.write(copyBuf, 0, n)
                remaining -= n
              }
            }
            val padding = (512 - (fileSize % 512)) % 512
            if (padding > 0) skipFully(tarIn, padding)
            fileCount++
            if (fileCount % 25 == 0) onProgress(fileCount, fullName)
          }
          else -> {
            if (typeFlag == '1' || typeFlag == '2') {
              rejected.add("Skipped link entry for security: $fullName")
            }
            skipFully(tarIn, paddedTarSize(fileSize))
          }
        }
      }
    }
    return ExtractionReport(fileCount, totalBytes, rejected)
  }

  suspend fun extractSingleGzip(
    inputStream: InputStream,
    destDir: File,
    outputFileName: String,
  ): ExtractionReport {
    destDir.mkdirs()
    val availableBytes = checkStorageAvailable(destDir)
    val adaptiveMaxExtracted = computeAdaptiveExtractionLimit(availableBytes)
    val safeTarget = resolveSafeChild(destDir, outputFileName)
    safeTarget.parentFile?.mkdirs()
    var totalBytes = 0L
    val buf = ByteArray(32 * 1024)
    GZIPInputStream(BufferedInputStream(inputStream, 32 * 1024)).use { gz ->
      FileOutputStream(safeTarget).use { fos ->
        while (true) {
          coroutineContext.ensureActive()
          val n = gz.read(buf)
          if (n <= 0) break
          totalBytes += n
          if (totalBytes > adaptiveMaxExtracted) {
            throw InsufficientStorageException(
              availableBytes = availableBytes,
              requiredBytes = totalBytes + 32L * 1024L * 1024L,
              message = "GZIP stream exceeds safe adaptive storage limit.",
            )
          }
          fos.write(buf, 0, n)
        }
      }
    }
    return ExtractionReport(1, totalBytes, emptyList())
  }

  private fun readFully(input: InputStream, dest: ByteArray): Int {
    var total = 0
    while (total < dest.size) {
      val n = input.read(dest, total, dest.size - total)
      if (n <= 0) break
      total += n
    }
    return total
  }

  private fun skipFully(input: InputStream, bytes: Long) {
    var remaining = bytes
    val skipBuf = ByteArray(4096)
    while (remaining > 0) {
      val n = input.read(skipBuf, 0, minOf(remaining, skipBuf.size.toLong()).toInt())
      if (n <= 0) break
      remaining -= n
    }
  }

  private fun paddedTarSize(size: Long): Long {
    val rem = size % 512
    return if (rem == 0L) size else size + (512 - rem)
  }

  private fun parseTarString(buf: ByteArray, offset: Int, len: Int): String {
    val end =
      (offset until (offset + len)).firstOrNull { buf[it] == 0.toByte() } ?: (offset + len)
    return String(buf, offset, end - offset, Charsets.UTF_8).trim()
  }

  private fun parseTarOctal(buf: ByteArray, offset: Int, len: Int): Long {
    val str = parseTarString(buf, offset, len).trim()
    if (str.isEmpty()) return 0L
    return str.toLongOrNull(8) ?: 0L
  }
}
