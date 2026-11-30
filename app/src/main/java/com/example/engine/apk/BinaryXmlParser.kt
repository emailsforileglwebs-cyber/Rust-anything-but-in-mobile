package com.example.engine.apk

import com.example.data.model.ManifestSummary
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Pure-Kotlin Android Binary XML (AXML) parser for compiled AndroidManifest.xml files inside APKs.
 */
object BinaryXmlParser {

  private const val CHUNK_AXML_FILE = 0x00080003
  private const val CHUNK_STRING_POOL = 0x001C0001
  private const val CHUNK_START_TAG = 0x00100102

  fun parseManifest(bytes: ByteArray): ManifestSummary? {
    if (bytes.size < 16) return null
    val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    val fileType = buf.getInt(0)
    if (fileType != CHUNK_AXML_FILE) {
      // Check if plain-text XML manifest (from source or AAB proto fallback)
      val text = runCatching { String(bytes, Charsets.UTF_8) }.getOrNull()
      if (text != null && text.contains("<manifest")) {
        return parsePlainTextManifest(text)
      }
      return null
    }

    var offset = 8
    var strings = emptyList<String>()
    var packageName = ""
    var versionCode = ""
    var versionName = ""
    var minSdk = ""
    var targetSdk = ""
    var debuggable = false
    val permissions = linkedSetOf<String>()
    val activities = linkedSetOf<String>()
    val services = linkedSetOf<String>()
    val receivers = linkedSetOf<String>()
    val providers = linkedSetOf<String>()

    while (offset + 8 <= bytes.size) {
      val chunkType = buf.getInt(offset)
      val chunkSize = buf.getInt(offset + 4)
      if (chunkSize < 8 || offset + chunkSize > bytes.size) break

      when (chunkType) {
        CHUNK_STRING_POOL -> {
          strings = parseStringPool(bytes, offset, buf)
        }
        CHUNK_START_TAG -> {
          if (offset + 36 <= bytes.size) {
            val tagNameIdx = buf.getInt(offset + 20)
            val attrCount = buf.getShort(offset + 28).toInt() and 0xFFFF
            val tagName = strings.getOrNull(tagNameIdx).orEmpty()
            val attrs = mutableMapOf<String, String>()
            var attrOffset = offset + 36
            for (i in 0 until attrCount) {
              if (attrOffset + 20 > offset + chunkSize) break
              val nameIdx = buf.getInt(attrOffset + 4)
              val rawValIdx = buf.getInt(attrOffset + 8)
              val dataType = (buf.getInt(attrOffset + 12) ushr 24) and 0xFF
              val data = buf.getInt(attrOffset + 16)
              val attrName = strings.getOrNull(nameIdx).orEmpty()
              val attrValue =
                when {
                  rawValIdx >= 0 -> strings.getOrNull(rawValIdx).orEmpty()
                  dataType == 0x10 || dataType == 0x11 -> data.toString()
                  dataType == 0x12 -> if (data != 0) "true" else "false"
                  else -> "0x${data.toUInt().toString(16)}"
                }
              if (attrName.isNotEmpty()) attrs[attrName] = attrValue
              attrOffset += 20
            }

            when (tagName) {
              "manifest" -> {
                packageName = attrs["package"].orEmpty()
                versionCode = attrs["versionCode"].orEmpty()
                versionName = attrs["versionName"].orEmpty()
              }
              "uses-sdk" -> {
                minSdk = attrs["minSdkVersion"].orEmpty()
                targetSdk = attrs["targetSdkVersion"].orEmpty()
              }
              "uses-permission",
              "uses-permission-sdk-23" -> {
                attrs["name"]?.takeIf { it.isNotBlank() }?.let { permissions.add(it) }
              }
              "application" -> {
                debuggable = attrs["debuggable"] == "true"
              }
              "activity",
              "activity-alias" -> {
                attrs["name"]?.takeIf { it.isNotBlank() }?.let { activities.add(it) }
              }
              "service" -> {
                attrs["name"]?.takeIf { it.isNotBlank() }?.let { services.add(it) }
              }
              "receiver" -> {
                attrs["name"]?.takeIf { it.isNotBlank() }?.let { receivers.add(it) }
              }
              "provider" -> {
                attrs["name"]?.takeIf { it.isNotBlank() }?.let { providers.add(it) }
              }
            }
          }
        }
      }
      offset += chunkSize
    }

    return ManifestSummary(
      packageName = packageName.ifBlank { "unknown.package" },
      versionCode = versionCode.ifBlank { "?" },
      versionName = versionName.ifBlank { "?" },
      minSdk = minSdk.ifBlank { "?" },
      targetSdk = targetSdk.ifBlank { "?" },
      permissions = permissions.toList(),
      activities = activities.toList(),
      services = services.toList(),
      receivers = receivers.toList(),
      providers = providers.toList(),
      debuggable = debuggable,
    )
  }

  private fun parseStringPool(bytes: ByteArray, offset: Int, buf: ByteBuffer): List<String> {
    if (offset + 28 > bytes.size) return emptyList()
    val stringCount = buf.getInt(offset + 8)
    val flags = buf.getInt(offset + 16)
    val isUtf8 = (flags and 0x100) != 0
    val stringsStart = buf.getInt(offset + 20)
    val tableStart = offset + 28
    val poolDataStart = offset + stringsStart
    if (stringCount <= 0 || stringCount > 100_000) return emptyList()

    val result = ArrayList<String>(stringCount)
    for (i in 0 until stringCount) {
      val idxPos = tableStart + i * 4
      if (idxPos + 4 > bytes.size) break
      val strOffset = poolDataStart + buf.getInt(idxPos)
      if (strOffset < 0 || strOffset >= bytes.size) {
        result.add("")
        continue
      }
      result.add(if (isUtf8) readUtf8String(bytes, strOffset) else readUtf16String(bytes, strOffset))
    }
    return result
  }

  private fun readUtf8String(bytes: ByteArray, start: Int): String {
    var pos = start
    if (pos >= bytes.size) return ""
    // Skip utf16 length (1 or 2 bytes)
    val u16Len = bytes[pos].toInt() and 0xFF
    pos += if ((u16Len and 0x80) != 0) 2 else 1
    if (pos >= bytes.size) return ""
    var byteLen = bytes[pos].toInt() and 0xFF
    pos++
    if ((byteLen and 0x80) != 0 && pos < bytes.size) {
      byteLen = ((byteLen and 0x7F) shl 8) or (bytes[pos].toInt() and 0xFF)
      pos++
    }
    val safeLen = minOf(byteLen, bytes.size - pos).coerceAtLeast(0)
    return String(bytes, pos, safeLen, Charsets.UTF_8)
  }

  private fun readUtf16String(bytes: ByteArray, start: Int): String {
    if (start + 2 > bytes.size) return ""
    val lo = bytes[start].toInt() and 0xFF
    val hi = bytes[start + 1].toInt() and 0xFF
    var charLen = lo or (hi shl 8)
    var pos = start + 2
    if ((charLen and 0x8000) != 0 && pos + 2 <= bytes.size) {
      val lo2 = bytes[pos].toInt() and 0xFF
      val hi2 = bytes[pos + 1].toInt() and 0xFF
      charLen = ((charLen and 0x7FFF) shl 16) or (lo2 or (hi2 shl 8))
      pos += 2
    }
    val byteLen = minOf(charLen * 2, bytes.size - pos).coerceAtLeast(0)
    return String(bytes, pos, byteLen, Charsets.UTF_16LE)
  }

  fun parsePlainTextManifest(xml: String): ManifestSummary {
    val pkg =
      Regex("""package\s*=\s*"([^"]+)"""").find(xml)?.groupValues?.getOrNull(1).orEmpty()
    val verCode =
      Regex("""android:versionCode\s*=\s*"([^"]+)"""").find(xml)?.groupValues?.getOrNull(1).orEmpty()
    val verName =
      Regex("""android:versionName\s*=\s*"([^"]+)"""").find(xml)?.groupValues?.getOrNull(1).orEmpty()
    val minSdk =
      Regex("""android:minSdkVersion\s*=\s*"([^"]+)"""").find(xml)?.groupValues?.getOrNull(1).orEmpty()
    val targetSdk =
      Regex("""android:targetSdkVersion\s*=\s*"([^"]+)"""").find(xml)?.groupValues?.getOrNull(1).orEmpty()
    val perms =
      Regex("""<uses-permission[^>]*android:name\s*=\s*"([^"]+)"""")
        .findAll(xml)
        .map { it.groupValues[1] }
        .toList()
    val activities =
      Regex("""<activity[^>]*android:name\s*=\s*"([^"]+)"""")
        .findAll(xml)
        .map { it.groupValues[1] }
        .toList()
    val services =
      Regex("""<service[^>]*android:name\s*=\s*"([^"]+)"""")
        .findAll(xml)
        .map { it.groupValues[1] }
        .toList()
    val receivers =
      Regex("""<receiver[^>]*android:name\s*=\s*"([^"]+)"""")
        .findAll(xml)
        .map { it.groupValues[1] }
        .toList()
    val providers =
      Regex("""<provider[^>]*android:name\s*=\s*"([^"]+)"""")
        .findAll(xml)
        .map { it.groupValues[1] }
        .toList()
    val debuggable = Regex("""android:debuggable\s*=\s*"true"""").containsMatchIn(xml)
    return ManifestSummary(
      packageName = pkg.ifBlank { "unknown.package" },
      versionCode = verCode.ifBlank { "?" },
      versionName = verName.ifBlank { "?" },
      minSdk = minSdk.ifBlank { "?" },
      targetSdk = targetSdk.ifBlank { "?" },
      permissions = perms,
      activities = activities,
      services = services,
      receivers = receivers,
      providers = providers,
      debuggable = debuggable,
    )
  }
}
