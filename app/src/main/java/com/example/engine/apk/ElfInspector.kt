package com.example.engine.apk

import com.example.data.model.ElfLibraryInfo
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Pure-Kotlin ELF32/ELF64 inspector for Android native `.so` shared libraries. Extracts
 * architecture, ABI, JNI `Java_*` exported symbol candidates, and Rust runtime signatures.
 */
object ElfInspector {

  fun inspect(pathInApk: String, bytes: ByteArray): ElfLibraryInfo? {
    if (bytes.size < 52) return null
    if (
      bytes[0] != 0x7F.toByte() ||
        bytes[1] != 'E'.code.toByte() ||
        bytes[2] != 'L'.code.toByte() ||
        bytes[3] != 'F'.code.toByte()
    ) {
      return null
    }

    val elfClass = bytes[4].toInt() and 0xFF
    val is64Bit = elfClass == 2
    val isLittleEndian = (bytes[5].toInt() and 0xFF) == 1
    val buf =
      ByteBuffer.wrap(bytes)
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

    // Scan printable ASCII strings in dynstr/rodata (capped to first 1.5MB for mobile RAM safety)
    val scanLimit = minOf(bytes.size, 1_500_000)
    val jniSymbols = linkedSetOf<String>()
    var isAlreadyRust = false
    val current = StringBuilder()

    for (i in 0 until scanLimit) {
      val b = bytes[i].toInt() and 0xFF
      if (b in 0x20..0x7E) {
        current.append(b.toChar())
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

    return ElfLibraryInfo(
      pathInApk = pathInApk,
      abi = abiFromPath,
      is64Bit = is64Bit,
      isLittleEndian = isLittleEndian,
      machine = machine,
      sizeBytes = bytes.size.toLong(),
      jniSymbols = jniSymbols.toList(),
      isAlreadyRust = isAlreadyRust,
    )
  }
}
