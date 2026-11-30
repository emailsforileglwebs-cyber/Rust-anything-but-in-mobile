package com.example.engine.apk

import com.example.data.model.DexSummary
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Pure-Kotlin Dalvik Executable (.dex) binary inspector. Parses DEX header tables (string_ids,
 * type_ids, method_ids, class_defs) to extract authentic class descriptors, package namespaces,
 * Kotlin metadata markers, and string clues without decompiling into fake source.
 */
object DexInspector {

  fun inspect(fileName: String, bytes: ByteArray): DexSummary? {
    if (bytes.size < 112) return null
    val magic = String(bytes, 0, 8, Charsets.US_ASCII)
    if (!magic.startsWith("dex\n")) return null
    val version = magic.removePrefix("dex\n").trimEnd('\u0000')

    val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    val fileSize = buf.getInt(32)
    val endianTag = buf.getInt(40)
    if (endianTag != 0x12345678) {
      buf.order(ByteOrder.BIG_ENDIAN)
    }

    val stringIdsSize = buf.getInt(56).coerceAtLeast(0)
    val stringIdsOff = buf.getInt(60)
    val typeIdsSize = buf.getInt(64).coerceAtLeast(0)
    val typeIdsOff = buf.getInt(68)
    val methodIdsSize = buf.getInt(88).coerceAtLeast(0)
    val classDefsSize = buf.getInt(96).coerceAtLeast(0)
    val classDefsOff = buf.getInt(100)

    fun readStringAt(index: Int): String? {
      if (index < 0 || index >= stringIdsSize) return null
      val idPos = stringIdsOff + index * 4
      if (idPos < 0 || idPos + 4 > bytes.size) return null
      val dataOff = buf.getInt(idPos)
      if (dataOff < 0 || dataOff >= bytes.size) return null
      var p = dataOff
      // Skip ULEB128 utf16 length
      while (p < bytes.size) {
        val b = bytes[p].toInt() and 0xFF
        p++
        if ((b and 0x80) == 0) break
      }
      val start = p
      while (p < bytes.size && bytes[p] != 0.toByte() && (p - start) < 512) {
        p++
      }
      return String(bytes, start, p - start, Charsets.UTF_8)
    }

    fun readTypeAt(typeIdx: Int): String? {
      if (typeIdx < 0 || typeIdx >= typeIdsSize) return null
      val pos = typeIdsOff + typeIdx * 4
      if (pos < 0 || pos + 4 > bytes.size) return null
      val strIdx = buf.getInt(pos)
      return readStringAt(strIdx)
    }

    val packageCounts = mutableMapOf<String, Int>()
    val sampleClasses = mutableListOf<String>()
    var hasKotlinMetadata = false

    // Check type table for Kotlin metadata marker
    val typeScanLimit = minOf(typeIdsSize, 4000)
    for (t in 0 until typeScanLimit) {
      val desc = readTypeAt(t) ?: continue
      if (desc == "Lkotlin/Metadata;" || desc == "Lkotlin/jvm/internal/Intrinsics;") {
        hasKotlinMetadata = true
        break
      }
    }

    // Read class_defs (32 bytes each)
    val classScanLimit = minOf(classDefsSize, 1500)
    for (c in 0 until classScanLimit) {
      val defOff = classDefsOff + c * 32
      if (defOff < 0 || defOff + 4 > bytes.size) break
      val classTypeIdx = buf.getInt(defOff)
      val descriptor = readTypeAt(classTypeIdx) ?: continue
      if (descriptor.startsWith("L") && descriptor.endsWith(";")) {
        val dotted = descriptor.substring(1, descriptor.length - 1).replace('/', '.')
        val pkg = dotted.substringBeforeLast('.', "(default)")
        if (
          !pkg.startsWith("androidx.") &&
            !pkg.startsWith("android.") &&
            !pkg.startsWith("kotlin.") &&
            !pkg.startsWith("java.")
        ) {
          packageCounts[pkg] = (packageCounts[pkg] ?: 0) + 1
          if (sampleClasses.size < 40) {
            sampleClasses.add(dotted)
          }
        }
      }
    }

    // Collect notable strings (URLs, native library loads, SQL statements, endpoints)
    val interestingStrings = mutableListOf<String>()
    val strScanLimit = minOf(stringIdsSize, 3000)
    for (s in 0 until strScanLimit) {
      val str = readStringAt(s) ?: continue
      if (
        str.startsWith("http://") ||
          str.startsWith("https://") ||
          str.startsWith("SELECT ") ||
          str.startsWith("CREATE TABLE") ||
          (str.length in 3..40 && str.all { it.isLetterOrDigit() || it == '_' || it == '-' } &&
            (str.contains("jni", ignoreCase = true) || str.contains("rust", ignoreCase = true)))
      ) {
        if (interestingStrings.size < 25) interestingStrings.add(str)
      }
    }

    val topPackages =
      packageCounts.entries.sortedByDescending { it.value }.take(12).map { "${it.key} (${it.value})" }

    return DexSummary(
      fileName = fileName,
      version = version,
      fileSizeBytes = fileSize,
      stringCount = stringIdsSize,
      typeCount = typeIdsSize,
      methodCount = methodIdsSize,
      classCount = classDefsSize,
      hasKotlinMetadata = hasKotlinMetadata,
      topPackages = topPackages,
      sampleClasses = sampleClasses,
      interestingStrings = interestingStrings,
    )
  }
}
