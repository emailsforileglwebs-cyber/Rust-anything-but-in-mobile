package com.example.engine.importer

import android.os.StatFs
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.zip.GZIPInputStream
import java.util.zip.ZipInputStream
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive

data class ExtractionReport(
  val extractedFiles: Int,
  val totalExtractedBytes: Long,
  val rejectedEntries: List<String>,
)

object ArchiveExtractor {
  private const val BUFFER_SIZE = 16 * 1024
  private const val MAX_EXTRACTED_BYTES = 250L * 1024L * 1024L // 250 MB safety cap on mobile
  private const val MAX_ENTRY_COUNT = 12_000

  fun checkStorageAvailable(targetDir: File, requiredBytesEstimate: Long = 32L * 1024L * 1024L) {
    val parent = if (targetDir.exists()) targetDir else targetDir.parentFile ?: return
    if (!parent.exists()) parent.mkdirs()
    val available =
      runCatching { StatFs(parent.absolutePath).availableBytes }
        .getOrElse { parent.usableSpace }
    if (available in 1 until requiredBytesEstimate) {
      val availMb = available / (1024 * 1024)
      val needMb = requiredBytesEstimate / (1024 * 1024)
      throw IllegalStateException(
        "Insufficient storage space: ${availMb}MB available, at least ${needMb}MB needed."
      )
    }
  }

  /**
   * Resolves [entryName] safely inside [destDir], throwing SecurityException on any Zip-Slip path
   * traversal attempt.
   */
  fun resolveSafeChild(destDir: File, entryName: String): File {
    val sanitized = entryName.replace('\\', '/').trimStart('/')
    val canonicalRoot = destDir.canonicalFile
    val targetFile = File(canonicalRoot, sanitized).canonicalFile
    val rootPrefix = canonicalRoot.path.let { if (it.endsWith(File.separator)) it else it + File.separator }
    if (targetFile.path != canonicalRoot.path && !targetFile.path.startsWith(rootPrefix)) {
      throw SecurityException("Blocked path traversal entry: $entryName")
    }
    return targetFile
  }

  suspend fun extractZipStream(
    inputStream: InputStream,
    destDir: File,
    onProgress: (Int, String) -> Unit = { _, _ -> },
  ): ExtractionReport {
    destDir.mkdirs()
    checkStorageAvailable(destDir)
    var fileCount = 0
    var totalBytes = 0L
    val rejected = mutableListOf<String>()
    val buffer = ByteArray(BUFFER_SIZE)

    ZipInputStream(BufferedInputStream(inputStream, BUFFER_SIZE)).use { zis ->
      while (true) {
        coroutineContext.ensureActive()
        val entry = zis.nextEntry ?: break
        if (fileCount >= MAX_ENTRY_COUNT) {
          rejected.add("Entry cap reached ($MAX_ENTRY_COUNT files); remaining entries skipped.")
          break
        }
        val safeTarget =
          try {
            resolveSafeChild(destDir, entry.name)
          } catch (se: SecurityException) {
            rejected.add(se.message ?: "Blocked unsafe path: ${entry.name}")
            zis.closeEntry()
            continue
          }

        if (entry.isDirectory) {
          safeTarget.mkdirs()
          zis.closeEntry()
          continue
        }

        safeTarget.parentFile?.mkdirs()
        FileOutputStream(safeTarget).use { fos ->
          while (true) {
            val read = zis.read(buffer)
            if (read <= 0) break
            totalBytes += read
            if (totalBytes > MAX_EXTRACTED_BYTES) {
              throw IllegalStateException(
                "Archive exceeds mobile extraction limit (${MAX_EXTRACTED_BYTES / (1024 * 1024)}MB)."
              )
            }
            fos.write(buffer, 0, read)
          }
        }
        fileCount++
        if (fileCount % 25 == 0) {
          onProgress(fileCount, entry.name)
        }
        zis.closeEntry()
      }
    }
    return ExtractionReport(fileCount, totalBytes, rejected)
  }

  suspend fun extractTarStream(
    inputStream: InputStream,
    destDir: File,
    gzipped: Boolean,
    onProgress: (Int, String) -> Unit = { _, _ -> },
  ): ExtractionReport {
    destDir.mkdirs()
    checkStorageAvailable(destDir)
    val stream =
      if (gzipped) GZIPInputStream(BufferedInputStream(inputStream, BUFFER_SIZE))
      else BufferedInputStream(inputStream, BUFFER_SIZE)

    var fileCount = 0
    var totalBytes = 0L
    val rejected = mutableListOf<String>()
    val header = ByteArray(512)
    val copyBuf = ByteArray(BUFFER_SIZE)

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
        if (fileCount >= MAX_ENTRY_COUNT) {
          rejected.add("TAR entry limit reached ($MAX_ENTRY_COUNT).")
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
                val toRead = minOf(remaining, copyBuf.size.toLong()).toInt()
                val n = tarIn.read(copyBuf, 0, toRead)
                if (n <= 0) break
                totalBytes += n
                if (totalBytes > MAX_EXTRACTED_BYTES) {
                  throw IllegalStateException("TAR archive exceeds mobile extraction limit.")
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
            // Symlinks ('2'), hard links ('1'), PAX headers ('x'/'g') are skipped safely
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
    checkStorageAvailable(destDir)
    val safeTarget = resolveSafeChild(destDir, outputFileName)
    safeTarget.parentFile?.mkdirs()
    var totalBytes = 0L
    val buf = ByteArray(BUFFER_SIZE)
    GZIPInputStream(BufferedInputStream(inputStream, BUFFER_SIZE)).use { gz ->
      FileOutputStream(safeTarget).use { fos ->
        while (true) {
          coroutineContext.ensureActive()
          val n = gz.read(buf)
          if (n <= 0) break
          totalBytes += n
          if (totalBytes > MAX_EXTRACTED_BYTES) {
            throw IllegalStateException("GZIP stream exceeds mobile extraction limit.")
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
