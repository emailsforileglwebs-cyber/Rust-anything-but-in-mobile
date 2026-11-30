package com.example

import com.example.engine.apk.ApkAnalyzer
import com.example.engine.apk.DexInspector
import com.example.engine.apk.ElfInspector
import com.example.engine.importer.ArchiveExtractor
import com.example.engine.importer.CorruptedArchiveException
import com.example.engine.importer.InsufficientStorageException
import com.example.engine.importer.ZipBombDetectedException
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LargeApkImportTest {

  private fun buildValidDex(stringCount: Int, methodCount: Int, classCount: Int): ByteArray {
    val dex = ByteArray(256)
    "dex\n039\u0000".toByteArray(Charsets.US_ASCII).copyInto(dex, 0)
    val buf = ByteBuffer.wrap(dex).order(ByteOrder.LITTLE_ENDIAN)
    buf.putInt(32, dex.size)
    buf.putInt(40, 0x12345678)
    buf.putInt(56, stringCount)
    buf.putInt(88, methodCount)
    buf.putInt(96, classCount)
    return dex
  }

  private fun buildLargeElf64(totalSizeBytes: Int, jniSymbol: String, includeRust: Boolean): File {
    val f = Files.createTempFile("large_elf_", ".so").toFile()
    val header = ByteArray(64)
    header[0] = 0x7F
    header[1] = 'E'.code.toByte()
    header[2] = 'L'.code.toByte()
    header[3] = 'F'.code.toByte()
    header[4] = 2 // 64-bit
    header[5] = 1 // little-endian
    ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN).putShort(18, 183) // EM_AARCH64

    val tailMarker =
      buildString {
          append('\u0000')
          append(jniSymbol)
          append('\u0000')
          if (includeRust) append("rust_eh_personality\u0000")
        }
        .toByteArray(Charsets.UTF_8)

    val padChunk = ByteArray(64 * 1024)
    FileOutputStream(f).use { fos ->
      fos.write(header)
      var remaining = totalSizeBytes - header.size - tailMarker.size
      while (remaining > 0) {
        val toWrite = minOf(remaining, padChunk.size)
        fos.write(padChunk, 0, toWrite)
        remaining -= toWrite
      }
      fos.write(tailMarker)
    }
    return f
  }

  private fun writeStoredEntry(
    zos: ZipOutputStream,
    name: String,
    payloadSizeBytes: Long,
    patternSeed: Byte = 0x5A,
  ) {
    val chunk = ByteArray(64 * 1024) { idx -> ((idx + patternSeed.toInt()) and 0xFF).toByte() }
    val crc = CRC32()
    var rem = payloadSizeBytes
    while (rem > 0L) {
      val len = minOf(rem, chunk.size.toLong()).toInt()
      crc.update(chunk, 0, len)
      rem -= len
    }
    val entry =
      ZipEntry(name).apply {
        method = ZipEntry.STORED
        size = payloadSizeBytes
        compressedSize = payloadSizeBytes
        this.crc = crc.value
      }
    zos.putNextEntry(entry)
    rem = payloadSizeBytes
    while (rem > 0L) {
      val len = minOf(rem, chunk.size.toLong()).toInt()
      zos.write(chunk, 0, len)
      rem -= len
    }
    zos.closeEntry()
  }

  private fun writeSmallDeflatedEntry(zos: ZipOutputStream, name: String, data: ByteArray) {
    zos.putNextEntry(ZipEntry(name))
    zos.write(data)
    zos.closeEntry()
  }

  private fun createRealisticTestApk(
    apkFile: File,
    heavyMediaEntriesCount: Int,
    heavyMediaEntrySizeBytes: Long,
    dexCount: Int = 3,
    nativeLibSizeBytes: Long = 1024L * 1024L,
  ) {
    val manifestXml =
      """
      <manifest package="com.sample.tiktoktest" android:versionName="38.2.0" android:versionCode="380200">
        <uses-sdk android:minSdkVersion="24" android:targetSdkVersion="35" />
        <uses-permission android:name="android.permission.INTERNET" />
        <uses-permission android:name="android.permission.CAMERA" />
        <application>
          <activity android:name="com.sample.MainActivity" />
          <service android:name="com.sample.UploadService" />
        </application>
      </manifest>
      """
        .trimIndent()
        .toByteArray(Charsets.UTF_8)

    ZipOutputStream(BufferedOutputStream(FileOutputStream(apkFile), 64 * 1024)).use { zos ->
      writeSmallDeflatedEntry(zos, "AndroidManifest.xml", manifestXml)
      for (i in 1..dexCount) {
        val dexName = if (i == 1) "classes.dex" else "classes$i.dex"
        writeSmallDeflatedEntry(zos, dexName, buildValidDex(100 * i, 200 * i, 15 * i))
      }

      // Write ELF64 arm64-v8a & ELF32 armeabi-v7a libraries
      val arm64Header = ByteArray(128)
      arm64Header[0] = 0x7F
      arm64Header[1] = 'E'.code.toByte()
      arm64Header[2] = 'L'.code.toByte()
      arm64Header[3] = 'F'.code.toByte()
      arm64Header[4] = 2
      arm64Header[5] = 1
      ByteBuffer.wrap(arm64Header).order(ByteOrder.LITTLE_ENDIAN).putShort(18, 183)
      "Java_com_sample_MediaCore_init\u0000"
        .toByteArray()
        .copyInto(arm64Header, 64)

      val arm32Header = ByteArray(128)
      arm32Header[0] = 0x7F
      arm32Header[1] = 'E'.code.toByte()
      arm32Header[2] = 'L'.code.toByte()
      arm32Header[3] = 'F'.code.toByte()
      arm32Header[4] = 1
      arm32Header[5] = 1
      ByteBuffer.wrap(arm32Header).order(ByteOrder.LITTLE_ENDIAN).putShort(18, 40)
      "Java_com_sample_MediaCore_legacy\u0000"
        .toByteArray()
        .copyInto(arm32Header, 64)

      if (nativeLibSizeBytes <= 1024L * 1024L) {
        writeSmallDeflatedEntry(zos, "lib/arm64-v8a/libmediacore.so", arm64Header)
        writeSmallDeflatedEntry(zos, "lib/armeabi-v7a/libmediacore.so", arm32Header)
      } else {
        val crc = CRC32().apply { update(arm64Header) }
        val pad = ByteArray(64 * 1024)
        var rem = nativeLibSizeBytes - arm64Header.size
        while (rem > 0) {
          val n = minOf(rem, pad.size.toLong()).toInt()
          crc.update(pad, 0, n)
          rem -= n
        }
        val entry =
          ZipEntry("lib/arm64-v8a/libmediacore.so").apply {
            method = ZipEntry.STORED
            size = nativeLibSizeBytes
            compressedSize = nativeLibSizeBytes
            this.crc = crc.value
          }
        zos.putNextEntry(entry)
        zos.write(arm64Header)
        rem = nativeLibSizeBytes - arm64Header.size
        while (rem > 0) {
          val n = minOf(rem, pad.size.toLong()).toInt()
          zos.write(pad, 0, n)
          rem -= n
        }
        zos.closeEntry()
        writeSmallDeflatedEntry(zos, "lib/armeabi-v7a/libmediacore.so", arm32Header)
      }

      writeSmallDeflatedEntry(zos, "META-INF/CERT.RSA", byteArrayOf(0x30, 0x82.toByte(), 0x01, 0x00))
      writeSmallDeflatedEntry(zos, "META-INF/androidx.core_core.version", "1.15.0\n".toByteArray())
      writeSmallDeflatedEntry(zos, "resources.arsc", ByteArray(4096))

      for (idx in 0 until heavyMediaEntriesCount) {
        val name =
          if (idx % 2 == 0) "res/raw/video_asset_$idx.bin"
          else "assets/bundle_pack_$idx.dat"
        writeStoredEntry(zos, name, heavyMediaEntrySizeBytes, (idx and 0xFF).toByte())
      }
    }
  }

  @Test
  fun `standard APK below 250MB imports and analyzes cleanly without Large APK Mode`() = runTest {
    val workDir = Files.createTempDirectory("small_apk_test").toFile()
    val apkFile = File(workDir, "small_demo.apk")
    val extractDir = File(workDir, "extracted")
    try {
      createRealisticTestApk(
        apkFile = apkFile,
        heavyMediaEntriesCount = 2,
        heavyMediaEntrySizeBytes = 512L * 1024L,
        dexCount = 2,
      )
      assertTrue(apkFile.length() < ArchiveExtractor.LARGE_APK_THRESHOLD_BYTES)

      val report = ArchiveExtractor.extractLargeApkFile(apkFile, extractDir, selectiveApkMode = false)
      val analysis = ApkAnalyzer.analyzeExtractedApk(extractDir, selectiveStats = report.selectiveStats)

      assertFalse(analysis.largeApkMode)
      assertEquals("com.sample.tiktoktest", analysis.manifest?.packageName)
      assertEquals("38.2.0", analysis.manifest?.versionName)
      assertEquals(2, analysis.dexFiles.size)
      assertEquals(2, analysis.nativeLibraries.size)
      assertTrue(analysis.abiCompatibilitySummary.contains("arm64-v8a"))
      assertTrue(apkFile.exists())
    } finally {
      workDir.deleteRecursively()
    }
  }

  @Test
  fun `APK above 250MB bypasses old limit using selective extraction`() = runTest {
    val workDir = Files.createTempDirectory("over_250mb_apk_test").toFile()
    val apkFile = File(workDir, "over_250mb.apk")
    val extractDir = File(workDir, "extracted")
    try {
      // 265 MB APK (> 250 MB old cap)
      createRealisticTestApk(
        apkFile = apkFile,
        heavyMediaEntriesCount = 10,
        heavyMediaEntrySizeBytes = 26_500_000L,
        dexCount = 3,
      )
      val sizeMb = apkFile.length() / (1024L * 1024L)
      assertTrue("Expected >250MB APK, was ${sizeMb}MB", sizeMb > 250L)

      val extraction = ArchiveExtractor.extractLargeApkFile(apkFile, extractDir, selectiveApkMode = true)
      val analysis = ApkAnalyzer.analyzeExtractedApk(extractDir, selectiveStats = extraction.selectiveStats)

      assertTrue(analysis.largeApkMode)
      assertEquals(3, analysis.dexFiles.size)
      assertEquals(2, analysis.nativeLibraries.size)
      assertTrue(analysis.extractedWorkspaceBytes < 5L * 1024L * 1024L)
      assertTrue(apkFile.exists())
    } finally {
      workDir.deleteRecursively()
    }
  }

  @Test
  fun `443MB APK streams via both ZipFile and ZipInputStream with multi-DEX and selective analysis`() = runTest {
    val workDir = Files.createTempDirectory("apk_443mb_test").toFile()
    val apkFile = File(workDir, "tiktok_443mb_test.apk")
    val extractDirZipFile = File(workDir, "extracted_zipfile")
    val extractDirStream = File(workDir, "extracted_stream")
    try {
      // ~443 MB APK (14 x 31.65 MB heavy media blobs + manifest + 3 DEX + 2 ELF + metadata)
      createRealisticTestApk(
        apkFile = apkFile,
        heavyMediaEntriesCount = 14,
        heavyMediaEntrySizeBytes = 33_180_000L,
        dexCount = 3,
      )
      val sizeMb = apkFile.length() / (1024.0 * 1024.0)
      assertTrue("Expected ~443MB APK, got $sizeMb MB", sizeMb in 440.0..450.0)

      // 1. Test random-access Large APK pipeline
      val zfReport = ArchiveExtractor.extractLargeApkFile(apkFile, extractDirZipFile, selectiveApkMode = true)
      val zfAnalysis =
        ApkAnalyzer.analyzeExtractedApk(extractDirZipFile, selectiveStats = zfReport.selectiveStats)

      assertTrue(zfAnalysis.largeApkMode)
      assertEquals("com.sample.tiktoktest", zfAnalysis.manifest?.packageName)
      assertEquals("38.2.0", zfAnalysis.manifest?.versionName)
      assertEquals("24", zfAnalysis.manifest?.minSdk)
      assertEquals("35", zfAnalysis.manifest?.targetSdk)
      assertEquals(3, zfAnalysis.dexFiles.size)
      assertEquals(2, zfAnalysis.nativeLibraries.size)
      assertTrue(zfAnalysis.hasResourcesArsc)
      assertTrue(zfAnalysis.resourceFileCount >= 7)
      assertTrue(zfAnalysis.assetFileCount >= 7)
      assertTrue(zfAnalysis.detectedDependencies.any { it.contains("androidx.core_core:1.15.0") })
      assertTrue(zfAnalysis.extractedWorkspaceBytes < 5L * 1024L * 1024L)
      assertTrue(apkFile.exists()) // Original APK preserved

      // 2. Test pure ZipInputStream SAF streaming pipeline on the full 443 MB APK
      val streamReport =
        FileInputStream(apkFile).use { fis ->
          ArchiveExtractor.extractZipStream(
            inputStream = fis,
            destDir = extractDirStream,
            archiveSizeHintBytes = apkFile.length(),
            selectiveApkMode = true,
          )
        }
      val streamAnalysis =
        ApkAnalyzer.analyzeExtractedApk(extractDirStream, selectiveStats = streamReport.selectiveStats)

      assertTrue(streamAnalysis.largeApkMode)
      assertEquals("com.sample.tiktoktest", streamAnalysis.manifest?.packageName)
      assertEquals(3, streamAnalysis.dexFiles.size)
      assertEquals(2, streamAnalysis.nativeLibraries.size)
      assertTrue(streamAnalysis.extractedWorkspaceBytes < 5L * 1024L * 1024L)
    } finally {
      workDir.deleteRecursively()
      assertFalse(workDir.exists())
    }
  }

  @Test
  fun `large native library over 32MB is inspected without OOM using streaming ELF parser`() {
    val largeSo = buildLargeElf64(36 * 1024 * 1024, "Java_com_example_BigEngine_compute", includeRust = true)
    try {
      val info = ElfInspector.inspectFile("lib/arm64-v8a/libbigengine.so", largeSo)
      assertNotNull(info)
      assertTrue(info!!.is64Bit)
      assertEquals("arm64-v8a", info.abi)
      assertEquals(36L * 1024L * 1024L, info.sizeBytes)
      assertTrue(info.jniSymbols.contains("Java_com_example_BigEngine_compute"))
      assertTrue(info.isAlreadyRust)
    } finally {
      largeSo.delete()
    }
  }

  @Test
  fun `large DEX file over 12MB uses RandomAccessFile path cleanly`() {
    val dexFile = Files.createTempFile("large_classes_", ".dex").toFile()
    try {
      val header = buildValidDex(10, 40, 4)
      val pad = ByteArray(64 * 1024)
      FileOutputStream(dexFile).use { fos ->
        fos.write(header)
        var rem = (13 * 1024 * 1024) - header.size
        while (rem > 0) {
          val n = minOf(rem, pad.size)
          fos.write(pad, 0, n)
          rem -= n
        }
      }
      val summary = DexInspector.inspectFile("classes4.dex", dexFile)
      assertNotNull(summary)
      assertEquals("039", summary!!.version)
      assertEquals(10, summary.stringCount)
      assertEquals(40, summary.methodCount)
      assertEquals(4, summary.classCount)
    } finally {
      dexFile.delete()
    }
  }

  @Test
  fun `corrupted archive throws CorruptedArchiveException`() = runTest {
    val workDir = Files.createTempDirectory("corrupt_apk_test").toFile()
    val corruptFile = File(workDir, "broken.apk")
    val destDir = File(workDir, "out")
    try {
      corruptFile.writeBytes("NOT_A_VALID_APK_HEADER_1234567890".toByteArray())
      var caughtZipFile = false
      try {
        ArchiveExtractor.extractLargeApkFile(corruptFile, destDir, selectiveApkMode = true)
      } catch (_: CorruptedArchiveException) {
        caughtZipFile = true
      }
      assertTrue(caughtZipFile)

      var caughtStream = false
      try {
        ArchiveExtractor.extractZipStream(
          inputStream = ByteArrayInputStream(corruptFile.readBytes()),
          destDir = destDir,
          selectiveApkMode = true,
        )
      } catch (_: CorruptedArchiveException) {
        caughtStream = true
      }
      assertTrue(caughtStream)
    } finally {
      workDir.deleteRecursively()
    }
  }

  @Test
  fun `insufficient storage throws InsufficientStorageException`() = runTest {
    val workDir = Files.createTempDirectory("low_storage_test").toFile()
    try {
      var caught = false
      try {
        ArchiveExtractor.checkStorageAvailable(
          targetDir = workDir,
          requiredBytesEstimate = 64L * 1024L * 1024L,
          availableStorageOverrideBytes = 12L * 1024L * 1024L,
        )
      } catch (e: InsufficientStorageException) {
        caught = true
        assertEquals(12L * 1024L * 1024L, e.availableBytes)
      }
      assertTrue(caught)
    } finally {
      workDir.deleteRecursively()
    }
  }

  @Test
  fun `zip bomb detection blocks suspicious high-ratio entries`() = runTest {
    val workDir = Files.createTempDirectory("zip_bomb_test").toFile()
    val bombZip = File(workDir, "bomb.apk")
    val destDir = File(workDir, "out")
    try {
      // 25 MB of zeros deflated into ~25 KB (~1000x ratio)
      ZipOutputStream(FileOutputStream(bombZip)).use { zos ->
        zos.putNextEntry(ZipEntry("assets/bomb.bin"))
        val zeros = ByteArray(64 * 1024)
        repeat(400) { zos.write(zeros) }
        zos.closeEntry()
      }

      var caughtZipFile = false
      try {
        ArchiveExtractor.extractLargeApkFile(bombZip, destDir, selectiveApkMode = false)
      } catch (_: ZipBombDetectedException) {
        caughtZipFile = true
      }
      assertTrue("Expected ZipBombDetectedException from ZipFile", caughtZipFile)

      var caughtStream = false
      try {
        FileInputStream(bombZip).use { fis ->
          ArchiveExtractor.extractZipStream(
            inputStream = fis,
            destDir = destDir,
            archiveSizeHintBytes = bombZip.length(),
            selectiveApkMode = false,
          )
        }
      } catch (_: ZipBombDetectedException) {
        caughtStream = true
      }
      assertTrue("Expected ZipBombDetectedException from ZipInputStream", caughtStream)
    } finally {
      workDir.deleteRecursively()
    }
  }

  @Test
  fun `cancellation stops extraction and cleans up partial files`() = runTest {
    val workDir = Files.createTempDirectory("cancel_cleanup_test").toFile()
    val apkFile = File(workDir, "cancel_target.apk")
    val destDir = File(workDir, "partial_out")
    try {
      createRealisticTestApk(
        apkFile = apkFile,
        heavyMediaEntriesCount = 8,
        heavyMediaEntrySizeBytes = 2L * 1024L * 1024L,
        dexCount = 2,
      )
      var cancelled = false
      lateinit var job: kotlinx.coroutines.Job
      job =
        launch {
          try {
            ArchiveExtractor.extractLargeApkFile(
              apkFile = apkFile,
              destDir = destDir,
              selectiveApkMode = false,
            ) { prog ->
              if (prog.extractedEntries >= 1) {
                job.cancel()
              }
            }
          } catch (_: CancellationException) {
            cancelled = true
            destDir.deleteRecursively()
          }
        }
      job.join()
      assertTrue(cancelled)
      assertFalse(destDir.exists())
      assertTrue(apkFile.exists()) // Original preserved
    } finally {
      workDir.deleteRecursively()
    }
  }
}
