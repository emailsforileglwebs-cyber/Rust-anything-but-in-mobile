package com.example.engine.importer

import com.example.data.model.SourceLanguage
import java.io.File

object FileIdentifier {

  enum class ContainerSignature {
    ZIP_ARCHIVE,
    GZIP_ARCHIVE,
    TAR_ARCHIVE,
    DEX_BINARY,
    ELF_BINARY,
    ANDROID_BINARY_XML,
    PLAIN_TEXT,
    UNKNOWN_BINARY,
  }

  fun sniffSignature(headerBytes: ByteArray): ContainerSignature {
    if (headerBytes.size >= 4) {
      // ELF: 0x7F 'E' 'L' 'F'
      if (
        headerBytes[0] == 0x7F.toByte() &&
          headerBytes[1] == 'E'.code.toByte() &&
          headerBytes[2] == 'L'.code.toByte() &&
          headerBytes[3] == 'F'.code.toByte()
      ) {
        return ContainerSignature.ELF_BINARY
      }
      // DEX: "dex\n"
      if (
        headerBytes[0] == 'd'.code.toByte() &&
          headerBytes[1] == 'e'.code.toByte() &&
          headerBytes[2] == 'x'.code.toByte() &&
          headerBytes[3] == '\n'.code.toByte()
      ) {
        return ContainerSignature.DEX_BINARY
      }
      // ZIP / APK / AAB / JAR: PK\x03\x04 or PK\x05\x06
      if (
        headerBytes[0] == 0x50.toByte() &&
          headerBytes[1] == 0x4B.toByte() &&
          (headerBytes[2] == 0x03.toByte() || headerBytes[2] == 0x05.toByte())
      ) {
        return ContainerSignature.ZIP_ARCHIVE
      }
      // AXML: 0x03 0x00 0x08 0x00 (little endian chunk header)
      if (
        headerBytes[0] == 0x03.toByte() &&
          headerBytes[1] == 0x00.toByte() &&
          headerBytes[2] == 0x08.toByte() &&
          headerBytes[3] == 0x00.toByte()
      ) {
        return ContainerSignature.ANDROID_BINARY_XML
      }
    }
    if (headerBytes.size >= 2) {
      // GZIP: 0x1F 0x8B
      if (headerBytes[0] == 0x1F.toByte() && headerBytes[1] == 0x8B.toByte()) {
        return ContainerSignature.GZIP_ARCHIVE
      }
    }
    // POSIX TAR: "ustar" at offset 257
    if (headerBytes.size >= 262) {
      val magic = String(headerBytes, 257, 5, Charsets.US_ASCII)
      if (magic == "ustar") {
        return ContainerSignature.TAR_ARCHIVE
      }
    }
    // Check whether sample is printable UTF-8 text
    val sampleLen = minOf(headerBytes.size, 512)
    var controlCount = 0
    for (i in 0 until sampleLen) {
      val b = headerBytes[i].toInt() and 0xFF
      if (b == 0) return ContainerSignature.UNKNOWN_BINARY
      if (b < 0x09 || (b in 0x0E..0x1F && b != 0x1B)) {
        controlCount++
      }
    }
    return if (sampleLen > 0 && controlCount.toFloat() / sampleLen > 0.15f) {
      ContainerSignature.UNKNOWN_BINARY
    } else {
      ContainerSignature.PLAIN_TEXT
    }
  }

  fun identifyFile(file: File, relativePath: String): Pair<SourceLanguage, Boolean> {
    val header = ByteArray(512)
    val readCount =
      runCatching {
          file.inputStream().use { input ->
            var offset = 0
            while (offset < header.size) {
              val n = input.read(header, offset, header.size - offset)
              if (n <= 0) break
              offset += n
            }
            offset
          }
        }
        .getOrDefault(0)

    val actualHeader = header.copyOf(readCount)
    val sig = sniffSignature(actualHeader)
    when (sig) {
      ContainerSignature.ELF_BINARY -> return SourceLanguage.ELF_BINARY to true
      ContainerSignature.DEX_BINARY -> return SourceLanguage.DEX_BYTECODE to true
      ContainerSignature.ANDROID_BINARY_XML -> return SourceLanguage.XML_MANIFEST to true
      ContainerSignature.UNKNOWN_BINARY -> {
        val ext = relativePath.substringAfterLast('.', "").lowercase()
        val lang =
          when (ext) {
            "png",
            "jpg",
            "jpeg",
            "webp",
            "ttf",
            "otf",
            "ogg",
            "mp3",
            "arsc",
            "keystore" -> SourceLanguage.RESOURCE
            else -> SourceLanguage.UNKNOWN
          }
        return lang to true
      }
      ContainerSignature.ZIP_ARCHIVE,
      ContainerSignature.GZIP_ARCHIVE,
      ContainerSignature.TAR_ARCHIVE -> return SourceLanguage.UNKNOWN to true
      ContainerSignature.PLAIN_TEXT -> Unit
    }

    val previewText =
      runCatching {
          file.bufferedReader().use { reader ->
            val buf = CharArray(2048)
            val n = reader.read(buf)
            if (n > 0) String(buf, 0, n) else ""
          }
        }
        .getOrDefault("")

    return detectTextLanguage(relativePath, previewText) to false
  }

  fun detectTextLanguage(relativePath: String, contentSample: String): SourceLanguage {
    val name = relativePath.substringAfterLast('/').lowercase()
    val ext = name.substringAfterLast('.', "")

    if (name == "cargo.toml" || name == "cargo.lock") return SourceLanguage.CONFIG
    if (name == "build.gradle.kts" || name == "build.gradle" || name == "settings.gradle.kts") {
      return SourceLanguage.GRADLE
    }
    if (
      name == "package.json" ||
        name == "tsconfig.json" ||
        name == "cmakelists.txt" ||
        name == "go.mod" ||
        name == "requirements.txt" ||
        name == "pyproject.toml" ||
        name == "package.swift" ||
        name == "libs.versions.toml"
    ) {
      return SourceLanguage.CONFIG
    }

    // Content-first heuristics for extensionless or ambiguous files
    val trimmed = contentSample.trimStart()
    if (trimmed.startsWith("<?xml") || trimmed.startsWith("<manifest")) {
      return SourceLanguage.XML_MANIFEST
    }
    if (trimmed.startsWith("#!/usr/bin/env python") || trimmed.startsWith("#!/usr/bin/python")) {
      return SourceLanguage.PYTHON
    }
    if (
      trimmed.startsWith("#!/usr/bin/env node") || trimmed.startsWith("#!/usr/bin/env ts-node")
    ) {
      return if (ext == "ts" || ext == "tsx") SourceLanguage.TYPESCRIPT else SourceLanguage.JAVASCRIPT
    }

    return when (ext) {
      "kt",
      "kts" -> SourceLanguage.KOTLIN
      "java" -> SourceLanguage.JAVA
      "rs" -> SourceLanguage.RUST
      "c" -> {
        if (contentSample.contains("std::") || contentSample.contains("class ")) {
          SourceLanguage.CPP
        } else {
          SourceLanguage.C
        }
      }
      "h" -> {
        if (
          contentSample.contains("namespace ") ||
            contentSample.contains("template<") ||
            contentSample.contains("class ") ||
            contentSample.contains("std::")
        ) {
          SourceLanguage.CPP
        } else {
          SourceLanguage.C
        }
      }
      "cpp",
      "cc",
      "cxx",
      "hpp",
      "hh" -> SourceLanguage.CPP
      "py",
      "pyw" -> SourceLanguage.PYTHON
      "js",
      "mjs",
      "cjs",
      "jsx" -> SourceLanguage.JAVASCRIPT
      "ts",
      "tsx" -> SourceLanguage.TYPESCRIPT
      "go" -> SourceLanguage.GO
      "swift" -> SourceLanguage.SWIFT
      "cs" -> SourceLanguage.CSHARP
      "xml" -> SourceLanguage.XML_MANIFEST
      "gradle" -> SourceLanguage.GRADLE
      "toml",
      "yaml",
      "yml",
      "json",
      "properties",
      "pro",
      "cmake",
      "mk" -> SourceLanguage.CONFIG
      else -> inferFromCodeTokens(contentSample)
    }
  }

  private fun inferFromCodeTokens(sample: String): SourceLanguage {
    return when {
      Regex("""\bfn\s+[a-zA-Z_]\w*\s*\(""").containsMatchIn(sample) &&
        (sample.contains("let mut ") || sample.contains("pub ") || sample.contains("use ")) ->
        SourceLanguage.RUST
      Regex("""\bfun\s+[a-zA-Z_]\w*\s*\(""").containsMatchIn(sample) &&
        (sample.contains("val ") || sample.contains("var ") || sample.contains("package ")) ->
        SourceLanguage.KOTLIN
      sample.contains("public class ") || sample.contains("public interface ") ->
        SourceLanguage.JAVA
      sample.contains("#include <") ->
        if (sample.contains("std::") || sample.contains("namespace ")) SourceLanguage.CPP
        else SourceLanguage.C
      Regex("""\bdef\s+[a-zA-Z_]\w*\s*\(""").containsMatchIn(sample) -> SourceLanguage.PYTHON
      Regex("""\bfunc\s+[a-zA-Z_]\w*\s*\(""").containsMatchIn(sample) ->
        if (sample.contains("package ") && sample.contains("import (")) SourceLanguage.GO
        else if (sample.contains("import Foundation") || sample.contains("->")) SourceLanguage.SWIFT
        else SourceLanguage.GO
      sample.contains("interface ") && sample.contains(": string") -> SourceLanguage.TYPESCRIPT
      sample.contains("function ") || sample.contains("module.exports") ->
        SourceLanguage.JAVASCRIPT
      sample.contains("namespace ") && sample.contains("using System") -> SourceLanguage.CSHARP
      else -> SourceLanguage.CONFIG
    }
  }
}
