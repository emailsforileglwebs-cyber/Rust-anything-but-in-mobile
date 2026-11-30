package com.example.engine.apk

import com.example.data.model.DependencyMapping
import com.example.data.model.DexSummary
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Pure-Kotlin Dalvik Executable (.dex) binary inspector. Supports both in-memory ByteArrays and
 * bounded RandomAccessFile streaming so large multi-DEX files (>12 MB) are inspected without
 * loading entire binaries into heap RAM.
 */
object DexInspector {

  private const val IN_MEMORY_THRESHOLD_BYTES = 12L * 1024L * 1024L

  private interface DexSource {
    val length: Long
    var bigEndian: Boolean

    fun readBytes(offset: Long, count: Int): ByteArray

    fun readByte(offset: Long): Int

    fun readInt(offset: Long): Int
  }

  private class ByteArrayDexSource(private val bytes: ByteArray) : DexSource {
    override val length: Long = bytes.size.toLong()
    override var bigEndian: Boolean = false
    private val buf = ByteBuffer.wrap(bytes)

    override fun readBytes(offset: Long, count: Int): ByteArray {
      if (offset < 0 || offset >= bytes.size) return ByteArray(0)
      val safeCount = minOf(count, (bytes.size - offset.toInt()).coerceAtLeast(0))
      return bytes.copyOfRange(offset.toInt(), offset.toInt() + safeCount)
    }

    override fun readByte(offset: Long): Int {
      if (offset < 0 || offset >= bytes.size) return -1
      return bytes[offset.toInt()].toInt() and 0xFF
    }

    override fun readInt(offset: Long): Int {
      if (offset < 0 || offset + 4 > bytes.size) return -1
      buf.order(if (bigEndian) ByteOrder.BIG_ENDIAN else ByteOrder.LITTLE_ENDIAN)
      return buf.getInt(offset.toInt())
    }
  }

  private class RandomAccessDexSource(private val raf: RandomAccessFile) : DexSource {
    override val length: Long = raf.length()
    override var bigEndian: Boolean = false
    private val intBuf = ByteArray(4)

    override fun readBytes(offset: Long, count: Int): ByteArray {
      if (offset < 0 || offset >= length || count <= 0) return ByteArray(0)
      val safeCount = minOf(count.toLong(), length - offset).toInt().coerceAtLeast(0)
      val out = ByteArray(safeCount)
      raf.seek(offset)
      var total = 0
      while (total < safeCount) {
        val n = raf.read(out, total, safeCount - total)
        if (n <= 0) break
        total += n
      }
      return if (total == safeCount) out else out.copyOf(total)
    }

    override fun readByte(offset: Long): Int {
      if (offset < 0 || offset >= length) return -1
      raf.seek(offset)
      return raf.read()
    }

    override fun readInt(offset: Long): Int {
      if (offset < 0 || offset + 4 > length) return -1
      raf.seek(offset)
      var total = 0
      while (total < 4) {
        val n = raf.read(intBuf, total, 4 - total)
        if (n <= 0) return -1
        total += n
      }
      return ByteBuffer.wrap(intBuf)
        .order(if (bigEndian) ByteOrder.BIG_ENDIAN else ByteOrder.LITTLE_ENDIAN)
        .getInt(0)
    }
  }

  fun inspect(fileName: String, bytes: ByteArray): DexSummary? {
    return inspectSource(fileName, ByteArrayDexSource(bytes))
  }

  fun inspectFile(fileName: String, file: File): DexSummary? {
    if (!file.exists() || !file.isFile || file.length() < 112L) return null
    if (file.length() <= IN_MEMORY_THRESHOLD_BYTES) {
      val bytes = runCatching { file.readBytes() }.getOrNull() ?: return null
      return inspect(fileName, bytes)
    }
    return runCatching {
        RandomAccessFile(file, "r").use { raf ->
          inspectSource(fileName, RandomAccessDexSource(raf))
        }
      }
      .getOrNull()
  }

  private fun inspectSource(fileName: String, src: DexSource): DexSummary? {
    if (src.length < 112L) return null
    val header = src.readBytes(0L, 112)
    if (header.size < 112) return null

    val magic = String(header, 0, 8, Charsets.US_ASCII)
    if (!magic.startsWith("dex\n")) return null
    val version = magic.removePrefix("dex\n").trimEnd('\u0000')

    val hdrBuf = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
    val endianTag = hdrBuf.getInt(40)
    if (endianTag != 0x12345678) {
      src.bigEndian = true
      hdrBuf.order(ByteOrder.BIG_ENDIAN)
    }

    val fileSize = hdrBuf.getInt(32)
    val stringIdsSize = hdrBuf.getInt(56).coerceAtLeast(0)
    val stringIdsOff = hdrBuf.getInt(60).toLong() and 0xFFFFFFFFL
    val typeIdsSize = hdrBuf.getInt(64).coerceAtLeast(0)
    val typeIdsOff = hdrBuf.getInt(68).toLong() and 0xFFFFFFFFL
    val methodIdsSize = hdrBuf.getInt(88).coerceAtLeast(0)
    val classDefsSize = hdrBuf.getInt(96).coerceAtLeast(0)
    val classDefsOff = hdrBuf.getInt(100).toLong() and 0xFFFFFFFFL

    fun readStringAt(index: Int): String? {
      if (index < 0 || index >= stringIdsSize) return null
      val idPos = stringIdsOff + index.toLong() * 4L
      if (idPos < 0L || idPos + 4L > src.length) return null
      val dataOff = src.readInt(idPos).toLong() and 0xFFFFFFFFL
      if (dataOff <= 0L || dataOff >= src.length) return null

      val rawChunk = src.readBytes(dataOff, 520)
      if (rawChunk.isEmpty()) return null
      var p = 0
      // Skip ULEB128 utf16 length
      while (p < rawChunk.size) {
        val b = rawChunk[p].toInt() and 0xFF
        p++
        if ((b and 0x80) == 0) break
      }
      val start = p
      while (p < rawChunk.size && rawChunk[p] != 0.toByte() && (p - start) < 512) {
        p++
      }
      return String(rawChunk, start, p - start, Charsets.UTF_8)
    }

    fun readTypeAt(typeIdx: Int): String? {
      if (typeIdx < 0 || typeIdx >= typeIdsSize) return null
      val pos = typeIdsOff + typeIdx.toLong() * 4L
      if (pos < 0L || pos + 4L > src.length) return null
      val strIdx = src.readInt(pos)
      return readStringAt(strIdx)
    }

    val packageCounts = mutableMapOf<String, Int>()
    val sampleClasses = mutableListOf<String>()
    var hasKotlinMetadata = false

    val typeScanLimit = minOf(typeIdsSize, 4000)
    for (t in 0 until typeScanLimit) {
      val desc = readTypeAt(t) ?: continue
      if (desc == "Lkotlin/Metadata;" || desc == "Lkotlin/jvm/internal/Intrinsics;") {
        hasKotlinMetadata = true
        break
      }
    }

    val classScanLimit = minOf(classDefsSize, 1500)
    for (c in 0 until classScanLimit) {
      val defOff = classDefsOff + c.toLong() * 32L
      if (defOff < 0L || defOff + 4L > src.length) break
      val classTypeIdx = src.readInt(defOff)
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

    val interestingStrings = mutableListOf<String>()
    val strScanLimit = minOf(stringIdsSize, 3000)
    for (s in 0 until strScanLimit) {
      val str = readStringAt(s) ?: continue
      if (
        str.startsWith("http://") ||
          str.startsWith("https://") ||
          str.startsWith("SELECT ") ||
          str.startsWith("CREATE TABLE") ||
          (str.length in 3..40 &&
            str.all { it.isLetterOrDigit() || it == '_' || it == '-' } &&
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
      fileSizeBytes = if (fileSize > 0) fileSize else src.length.toInt(),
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

  /**
   * Detects real third-party SDKs/libraries strictly from observed DEX package descriptors.
   */
  fun detectDependenciesFromDex(dexFiles: List<DexSummary>): List<DependencyMapping> {
    val observedPackages =
      dexFiles.flatMap { it.topPackages + it.sampleClasses }.joinToString("\n").lowercase()
    if (observedPackages.isBlank()) return emptyList()

    data class DexDepRule(
      val marker: String,
      val name: String,
      val crate: String,
      val version: String,
      val notes: String,
    )

    val rules =
      listOf(
        DexDepRule("okhttp3", "OkHttp 3 (DEX)", "reqwest", "0.12", "Observed okhttp3 classes in DEX"),
        DexDepRule("retrofit2", "Retrofit 2 (DEX)", "reqwest", "0.12", "Observed retrofit2 classes in DEX"),
        DexDepRule("com.google.gson", "Gson (DEX)", "serde_json", "1.0", "Observed Gson classes in DEX"),
        DexDepRule("com.squareup.moshi", "Moshi (DEX)", "serde_json", "1.0", "Observed Moshi classes in DEX"),
        DexDepRule("kotlinx.coroutines", "Kotlin Coroutines (DEX)", "tokio", "1.43", "Observed kotlinx.coroutines in DEX"),
        DexDepRule("kotlinx.serialization", "Kotlinx Serialization (DEX)", "serde", "1.0", "Observed kotlinx.serialization in DEX"),
        DexDepRule("io.ktor", "Ktor (DEX)", "reqwest / axum", "0.12", "Observed io.ktor classes in DEX"),
        DexDepRule("org.chromium", "Chromium / WebView Engine (DEX)", "webkit2gtk / wry", "0.47", "Observed org.chromium classes in DEX"),
        DexDepRule("com.facebook.react", "React Native (DEX)", "jni / napi-rs", "0.21", "Observed React Native bridge classes in DEX"),
        DexDepRule("io.flutter", "Flutter Engine (DEX)", "flutter_rust_bridge", "2.0", "Observed io.flutter embedding in DEX"),
        DexDepRule("com.google.protobuf", "Protocol Buffers (DEX)", "prost", "0.13", "Observed protobuf runtime in DEX"),
        DexDepRule("com.google.firebase", "Firebase SDK (DEX)", "reqwest + serde", "0.12", "Observed Firebase client classes in DEX"),
      )

    return rules
      .filter { observedPackages.contains(it.marker) }
      .map {
        DependencyMapping(
          sourceEcosystem = "APK DEX",
          originalDependency = it.name,
          suggestedCrate = it.crate,
          crateVersion = it.version,
          confidence = "Observed",
          notes = it.notes,
        )
      }
  }
}
