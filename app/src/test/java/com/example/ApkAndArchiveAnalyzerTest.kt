package com.example

import com.example.data.model.SourceLanguage
import com.example.engine.apk.BinaryXmlParser
import com.example.engine.apk.DexInspector
import com.example.engine.apk.ElfInspector
import com.example.engine.importer.ArchiveExtractor
import com.example.engine.importer.FileIdentifier
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ApkAndArchiveAnalyzerTest {

  @Test
  fun `file identifier sniffs magic bytes without trusting extensions`() {
    val elfHeader = byteArrayOf(0x7F, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte(), 2, 1, 1, 0)
    assertEquals(
      FileIdentifier.ContainerSignature.ELF_BINARY,
      FileIdentifier.sniffSignature(elfHeader),
    )

    val dexHeader = "dex\n039\u0000".toByteArray(Charsets.US_ASCII)
    assertEquals(
      FileIdentifier.ContainerSignature.DEX_BINARY,
      FileIdentifier.sniffSignature(dexHeader),
    )

    val pythonByContent =
      FileIdentifier.detectTextLanguage("extensionless_script", "#!/usr/bin/env python3\ndef run():\n    pass\n")
    assertEquals(SourceLanguage.PYTHON, pythonByContent)
  }

  @Test
  fun `archive extractor blocks zip slip path traversal`() {
    val tempDir = Files.createTempDirectory("zip_slip_test").toFile()
    try {
      assertThrows(SecurityException::class.java) {
        ArchiveExtractor.resolveSafeChild(tempDir, "../../etc/passwd")
      }
      val valid = ArchiveExtractor.resolveSafeChild(tempDir, "src/main.rs")
      assertTrue(valid.canonicalPath.startsWith(tempDir.canonicalPath))
    } finally {
      tempDir.deleteRecursively()
    }
  }

  @Test
  fun `zip extraction skips malicious entries and extracts safe ones`() = runTest {
    val baos = ByteArrayOutputStream()
    ZipOutputStream(baos).use { zos ->
      zos.putNextEntry(ZipEntry("../../evil.txt"))
      zos.write("bad".toByteArray())
      zos.closeEntry()

      zos.putNextEntry(ZipEntry("src/hello.kt"))
      zos.write("fun greet() = \"hi\"".toByteArray())
      zos.closeEntry()
    }

    val tempDir = Files.createTempDirectory("zip_extract_test").toFile()
    try {
      val report =
        ArchiveExtractor.extractZipStream(ByteArrayInputStream(baos.toByteArray()), tempDir)
      assertEquals(1, report.extractedFiles)
      assertEquals(1, report.rejectedEntries.size)
      assertTrue(tempDir.resolve("src/hello.kt").exists())
    } finally {
      tempDir.deleteRecursively()
    }
  }

  @Test
  fun `dex inspector parses valid dex header`() {
    val dexBytes = ByteArray(128)
    "dex\n035\u0000".toByteArray(Charsets.US_ASCII).copyInto(dexBytes, 0)
    val buf = ByteBuffer.wrap(dexBytes).order(ByteOrder.LITTLE_ENDIAN)
    buf.putInt(32, 128) // file_size
    buf.putInt(40, 0x12345678) // endian_tag
    buf.putInt(56, 12) // string_ids_size
    buf.putInt(88, 34) // method_ids_size
    buf.putInt(96, 5) // class_defs_size

    val summary = DexInspector.inspect("classes.dex", dexBytes)
    assertNotNull(summary)
    assertEquals("035", summary!!.version)
    assertEquals(12, summary.stringCount)
    assertEquals(34, summary.methodCount)
    assertEquals(5, summary.classCount)
  }

  @Test
  fun `elf inspector parses aarch64 elf header and jni symbol strings`() {
    val payload = "Java_com_example_RustBridge_ping\u0000rust_eh_personality\u0000".toByteArray()
    val elf = ByteArray(64 + payload.size)
    elf[0] = 0x7F
    elf[1] = 'E'.code.toByte()
    elf[2] = 'L'.code.toByte()
    elf[3] = 'F'.code.toByte()
    elf[4] = 2 // 64-bit
    elf[5] = 1 // little-endian
    ByteBuffer.wrap(elf).order(ByteOrder.LITTLE_ENDIAN).putShort(18, 183) // EM_AARCH64
    payload.copyInto(elf, 64)

    val info = ElfInspector.inspect("lib/arm64-v8a/libnative.so", elf)
    assertNotNull(info)
    assertTrue(info!!.is64Bit)
    assertEquals("arm64-v8a", info.abi)
    assertTrue(info.jniSymbols.contains("Java_com_example_RustBridge_ping"))
    assertTrue(info.isAlreadyRust)
  }

  @Test
  fun `plain text xml manifest fallback parses package and permissions`() {
    val xml =
      """
      <manifest package="com.sample.demo" android:versionName="2.1" android:versionCode="21">
        <uses-sdk android:minSdkVersion="24" android:targetSdkVersion="35" />
        <uses-permission android:name="android.permission.INTERNET" />
        <application>
          <activity android:name=".MainActivity" />
        </application>
      </manifest>
      """
        .trimIndent()
    val parsed = BinaryXmlParser.parseManifest(xml.toByteArray())
    assertNotNull(parsed)
    assertEquals("com.sample.demo", parsed!!.packageName)
    assertEquals("2.1", parsed.versionName)
    assertEquals(listOf("android.permission.INTERNET"), parsed.permissions)
    assertEquals(listOf(".MainActivity"), parsed.activities)
  }
}
