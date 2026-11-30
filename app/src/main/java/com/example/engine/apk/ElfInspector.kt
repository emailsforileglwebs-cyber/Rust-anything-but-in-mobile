package com.example.engine.apk

import com.example.data.model.ElfLibraryInfo
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Pure-Kotlin ELF32/ELF64 inspector for Android native `.so` shared libraries. Streams headers and
 * bounded symbol regions using a fixed 32 KB buffer so multi-megabyte native libraries (e.g. 50+ MB)
 * are inspected cleanly without loading full binaries into RAM.
 */
object ElfInspector {

  private const val CHUNK_SIZE = 32 * 1024
  private const val HEAD_SCAN_LIMIT_BYTES = 2 * 1024 * 1024
  private const val TAIL_SCAN_LIMIT_BYTES = 512 * 1024

  fun inspect(pathInApk: String, bytes: ByteArray): ElfLibraryInfo? {
    if (bytes.size < 52) return null
    return ByteArrayInputStream(bytes).use { stream ->
      inspectStreamAndOptionalTail(
        pathInApk = pathInApk,
        totalSizeBytes = bytes.size.toLong(),
        headStream = stream,
        tailBytes = null,
      )
    }
  }

  fun inspectFile(pathInApk: String, file: File): ElfLibraryInfo? {
    if (!file.exists() || !file.isFile) return null
    val totalLen = file.length()
    if (totalLen < 52L) return null

    return runCatching {
        val tailBytes =
          if (totalLen > HEAD_SCAN_LIMIT_BYTES.toLong() + TAIL_SCAN_LIMIT_BYTES.toLong()) {
            RandomAccessFile(file, "r").use { raf ->
              val tailStart = totalLen - TAIL_SCAN_LIMIT_BYTES
              raf.seek(tailStart)
              val buf = ByteArray(TAIL_SCAN_LIMIT_BYTES)
              var readTotal = 0
              while (readTotal < buf.size) {
                val n = raf.read(buf, readTotal, buf.size - readTotal)
                if (n <= 0) break
                readTotal += n
              }
              if (readTotal > 0) buf.copyOf(readTotal) else null
            }
          } else {
            null
          }

        file.inputStream().use { fis ->
          inspectStreamAndOptionalTail(
            pathInApk = pathInApk,
            totalSizeBytes = totalLen,
            headStream = fis,
            tailBytes = tailBytes,
          )
        }
      }
      .getOrNull()
  }

  private fun inspectStreamAndOptionalTail(
    pathInApk: String,
    totalSizeBytes: Long,
    headStream: InputStream,
    tailBytes: ByteArray?,
  ): ElfLibraryInfo? {
    val header = ByteArray(64)
    var hdrRead = 0
    while (hdrRead < 52) {
      val n = headStream.read(header, hdrRead, header.size - hdrRead)
      if (n <= 0) break
      hdrRead += n
    }
    if (hdrRead < 52) return null

    if (
      header[0] != 0x7F.toByte() ||
        header[1] != 'E'.code.toByte() ||
        header[2] != 'L'.code.toByte() ||
        header[3] != 'F'.code.toByte()
    ) {
      return null
    }

    val elfClass = header[4].toInt() and 0xFF
    val is64Bit = elfClass == 2
    val isLittleEndian = (header[5].toInt() and 0xFF) == 1
    val buf =
      ByteBuffer.wrap(header)
        .order(if (isLittleEndian) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN)

    val eMachine = buf.getShort(18).toInt() and 0xFFFF
    val machine =
      when (eMachine) {
        183 -> "AArch64 (ARM64)"
        40 -> "ARM (32-bit)"
        62 -> "x86-64"
        3 -> "x86 (IA-32)"
        243 -> "RISC-V"
        else -> "Machine #$eMachine"
      }

    val abiFromPath =
      Regex("""lib/([^/]+)/""").find(pathInApk)?.groupValues?.getOrNull(1)
        ?: when (eMachine) {
          183 -> "arm64-v8a"
          40 -> "armeabi-v7a"
          62 -> "x86_64"
          3 -> "x86"
          else -> "unknown"
        }

    val jniSymbols = linkedSetOf<String>()
    var isAlreadyRust = false
    val current = StringBuilder()

    fun scanChunk(chunk: ByteArray, len: Int) {
      for (i in 0 until len) {
        val b = chunk[i].toInt() and 0xFF
        if (b in 0x20..0x7E) {
          if (current.length < 256) current.append(b.toChar())
        } else {
          if (current.length >= 6) {
            val s = current.toString()
            if (s.startsWith("Java_") && jniSymbols.size < 40) {
              jniSymbols.add(s)
            }
            if (
              s.contains("rust_eh_personality") ||
                s.contains("core::panicking") ||
                s.contains("alloc::")
            ) {
              isAlreadyRust = true
            }
          }
          current.clear()
        }
      }
    }

    scanChunk(header, hdrRead)

    val chunkBuf = ByteArray(CHUNK_SIZE)
    var scanned = hdrRead
    while (scanned < HEAD_SCAN_LIMIT_BYTES) {
      val toRead = minOf(chunkBuf.size, HEAD_SCAN_LIMIT_BYTES - scanned)
      val n = headStream.read(chunkBuf, 0, toRead)
      if (n <= 0) break
      scanChunk(chunkBuf, n)
      scanned += n
    }

    if (tailBytes != null) {
      current.clear()
      scanChunk(tailBytes, tailBytes.size)
    }

    return ElfLibraryInfo(
      pathInApk = pathInApk,
      abi = abiFromPath,
      is64Bit = is64Bit,
      isLittleEndian = isLittleEndian,
      machine = machine,
      sizeBytes = totalSizeBytes,
      jniSymbols = jniSymbols.toList(),
      isAlreadyRust = isAlreadyRust,
    )
  }
}
