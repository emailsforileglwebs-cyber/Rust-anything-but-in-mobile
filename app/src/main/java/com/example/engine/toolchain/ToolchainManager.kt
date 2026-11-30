package com.example.engine.toolchain

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.StatFs
import com.example.data.model.BuildProfile
import com.example.data.model.DeviceResources
import com.example.data.model.RustTarget
import com.example.data.model.ToolchainStatus
import com.example.rust.NativeRustEngine
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

data class ToolchainBuildResult(
  val status: String,
  val exitCode: Int?,
  val durationMs: Long,
  val logs: String,
  val artifactPath: String?,
)

class ToolchainManager(private val context: Context) {

  @Volatile private var activeProcess: Process? = null

  fun cancelActiveBuild() {
    runCatching { activeProcess?.destroyForcibly() }
    activeProcess = null
  }

  fun queryDeviceResources(): DeviceResources {
    val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    val memInfo = ActivityManager.MemoryInfo()
    am.getMemoryInfo(memInfo)

    val stat = StatFs(context.filesDir.absolutePath)
    val workspacesSize =
      File(context.filesDir, "workspaces")
        .walkTopDown()
        .filter { it.isFile }
        .sumOf { it.length() }
        .toDouble() / (1024.0 * 1024.0)

    return DeviceResources(
      availableRamMb = memInfo.availMem / (1024L * 1024L),
      totalRamMb = memInfo.totalMem / (1024L * 1024L),
      freeStorageMb = stat.availableBytes / (1024L * 1024L),
      workspaceSizeMb = workspacesSize,
    )
  }

  suspend fun probeToolchain(customBinDir: String): ToolchainStatus =
    withContext(Dispatchers.IO) {
      val searchDirs =
        buildList {
            if (customBinDir.isNotBlank()) add(customBinDir.trim())
            add("/data/data/com.termux/files/usr/bin")
            add("${context.filesDir.absolutePath}/toolchain/bin")
            System.getenv("PATH")?.split(':')?.forEach { if (it.isNotBlank()) add(it) }
          }
          .distinct()

      val cargoBin = findExecutable("cargo", searchDirs)
      val rustcBin = findExecutable("rustc", searchDirs)
      val rustupBin = findExecutable("rustup", searchDirs)
      val clangBin = findExecutable("clang", searchDirs)

      val cargoVer = cargoBin?.let { runQuickCommand(listOf(it, "--version")) }
      val rustcVer = rustcBin?.let { runQuickCommand(listOf(it, "--version")) }
      val targets =
        rustupBin
          ?.let { runQuickCommand(listOf(it, "target", "list", "--installed")) }
          ?.lines()
          ?.map { it.trim() }
          ?.filter { it.isNotBlank() }
          ?: emptyList()

      val jniStatus = NativeRustEngine.probe()
      val (jniLoaded, jniMsg) =
        when (jniStatus) {
          is NativeRustEngine.NativeLibraryStatus.Loaded ->
            true to "Loaded librust_anything_core.so (${jniStatus.version})"
          is NativeRustEngine.NativeLibraryStatus.NotLoaded -> false to jniStatus.reason
        }

      ToolchainStatus(
        cargoAvailable = cargoVer != null,
        cargoVersion = cargoVer,
        rustcAvailable = rustcVer != null,
        rustcVersion = rustcVer,
        clangAvailable = clangBin != null,
        installedTargets = targets,
        jniNativeLibLoaded = jniLoaded,
        jniNativeLibMessage = jniMsg,
        deviceAbis = Build.SUPPORTED_ABIS.toList(),
        customToolchainPath = customBinDir,
        probedPaths = searchDirs.take(6),
      )
    }

  suspend fun runBuildOrStaticVerify(
    rustDir: File,
    profile: BuildProfile,
    target: RustTarget,
    customBinDir: String,
    onLogLine: (String) -> Unit,
  ): ToolchainBuildResult =
    withContext(Dispatchers.IO) {
      val start = System.currentTimeMillis()
      val logBuilder = StringBuilder()

      fun emit(line: String) {
        logBuilder.appendLine(line)
        onLogLine(line)
      }

      val status = probeToolchain(customBinDir)
      emit("[Toolchain] Device ABIs: ${status.deviceAbis.joinToString(", ")}")
      emit("[Toolchain] Native JNI Core: ${status.jniNativeLibMessage}")

      if (!File(rustDir, "Cargo.toml").exists()) {
        emit("[Error] Missing Cargo.toml in ${rustDir.absolutePath}. Run Transform pipeline first.")
        return@withContext ToolchainBuildResult(
          status = "FAILED",
          exitCode = 2,
          durationMs = System.currentTimeMillis() - start,
          logs = logBuilder.toString(),
          artifactPath = null,
        )
      }

      if (status.cargoAvailable && status.rustcAvailable) {
        val searchDirs =
          buildList {
              if (customBinDir.isNotBlank()) add(customBinDir.trim())
              add("/data/data/com.termux/files/usr/bin")
              System.getenv("PATH")?.split(':')?.forEach { if (it.isNotBlank()) add(it) }
            }
            .distinct()
        val cargoPath = findExecutable("cargo", searchDirs) ?: "cargo"
        val args = mutableListOf(cargoPath)
        if (target == RustTarget.HOST_CHECK) {
          args.add("check")
        } else {
          args.add("build")
          if (status.installedTargets.contains(target.triple)) {
            args.add("--target")
            args.add(target.triple)
          } else {
            emit(
              "[Warning] Target '${target.triple}' is not installed in rustup (${status.installedTargets.joinToString().ifEmpty { "none" }}). Running host `cargo check` instead."
            )
            args[1] = "check"
          }
        }
        if (profile == BuildProfile.RELEASE && args[1] == "build") {
          args.add("--release")
        }

        emit("[Cargo] Executing: ${args.joinToString(" ")}")
        val pb = ProcessBuilder(args).directory(rustDir).redirectErrorStream(true)
        pb.environment()["PATH"] = searchDirs.joinToString(":")
        val proc = pb.start()
        activeProcess = proc

        BufferedReader(InputStreamReader(proc.inputStream)).use { reader ->
          while (true) {
            coroutineContext.ensureActive()
            val line = reader.readLine() ?: break
            emit(line)
          }
        }
        val exited = proc.waitFor(180, TimeUnit.SECONDS)
        val exitCode = if (exited) proc.exitValue() else -1
        activeProcess = null
        val duration = System.currentTimeMillis() - start
        return@withContext ToolchainBuildResult(
          status = if (exitCode == 0) "SUCCEEDED" else "FAILED",
          exitCode = exitCode,
          durationMs = duration,
          logs = logBuilder.toString(),
          artifactPath = if (exitCode == 0) File(rustDir, "target").absolutePath else null,
        )
      } else {
        // Honest fallback: never fake cargo/rustc output; run real local Rust static validator!
        emit("[Unavailable] `cargo` / `rustc` binary not found in probed mobile paths.")
        emit("[Note] Android APK sandbox does not bundle a host LLVM/rustc compiler binary unless configured via external toolchain path.")
        emit("[Validator] Running pure-Kotlin Rust & Cargo Pre-Flight Static Verifier instead...")
        val validation = runStaticRustVerifier(rustDir)
        validation.lines().forEach { emit(it) }
        val hasErrors = validation.contains("[ERROR]")
        return@withContext ToolchainBuildResult(
          status = if (hasErrors) "STATIC_ISSUES" else "TOOLCHAIN_MISSING",
          exitCode = null,
          durationMs = System.currentTimeMillis() - start,
          logs = logBuilder.toString(),
          artifactPath = null,
        )
      }
    }

  fun runStaticRustVerifier(rustDir: File): String = StaticRustVerifier.verify(rustDir)

  private fun findExecutable(name: String, dirs: List<String>): String? {
    for (dir in dirs) {
      val f = File(dir, name)
      if (f.exists() && f.canExecute()) return f.absolutePath
    }
    return null
  }

  private fun runQuickCommand(cmd: List<String>): String? {
    return runCatching {
        val proc = ProcessBuilder(cmd).redirectErrorStream(true).start()
        val out = proc.inputStream.bufferedReader().readText().trim()
        val ok = proc.waitFor(3, TimeUnit.SECONDS)
        if (ok && proc.exitValue() == 0) out else null
      }
      .getOrNull()
  }
}

object StaticRustVerifier {
  fun verify(rustDir: File): String {
    val sb = StringBuilder()
    val cargoToml = File(rustDir, "Cargo.toml")
    if (!cargoToml.exists()) {
      sb.appendLine("[ERROR] Cargo.toml not found.")
      return sb.toString()
    }
    val tomlText = cargoToml.readText()
    if (!tomlText.contains("[package]") || !tomlText.contains("edition =")) {
      sb.appendLine("[ERROR] Cargo.toml missing [package] or edition declaration.")
    } else {
      sb.appendLine("[OK] Cargo.toml manifest structure valid.")
    }

    var rsFileCount = 0
    var todoCount = 0
    var unsafeCount = 0
    var syntaxErrors = 0

    rustDir.walkTopDown().filter { it.isFile && it.extension == "rs" }.forEach { rs ->
      rsFileCount++
      val text = rs.readText()
      val rel = rs.relativeTo(rustDir).path
      if (!hasBalancedDelimiters(text)) {
        syntaxErrors++
        sb.appendLine("[ERROR] Unbalanced braces/brackets/parentheses in $rel")
      }
      val todos = Regex("""todo!\(|TODO\(manual-review\)""").findAll(text).count()
      val unsafes = Regex("""\bunsafe\b""").findAll(text).count()
      todoCount += todos
      unsafeCount += unsafes
      if (todos > 0) {
        sb.appendLine("[WARN] $rel contains $todos manual-review / todo!() marker(s).")
      }
    }

    sb.appendLine("[SUMMARY] Verified $rsFileCount .rs file(s): $syntaxErrors structural error(s), $todoCount manual-review marker(s), $unsafeCount `unsafe` occurrence(s).")
    sb.appendLine("[NEXT STEP] Export project ZIP and run `cargo check` or `cargo ndk -t arm64-v8a build --release` on host or configured Termux/NDK toolchain.")
    return sb.toString()
  }

  private fun hasBalancedDelimiters(code: String): Boolean {
    val stack = ArrayDeque<Char>()
    var inString = false
    var escaped = false
    for (ch in code) {
      if (escaped) {
        escaped = false
        continue
      }
      if (ch == '\\' && inString) {
        escaped = true
        continue
      }
      if (ch == '"') {
        inString = !inString
        continue
      }
      if (inString) continue
      when (ch) {
        '{',
        '(',
        '[' -> stack.addLast(ch)
        '}' -> if (stack.removeLastOrNull() != '{') return false
        ')' -> if (stack.removeLastOrNull() != '(') return false
        ']' -> if (stack.removeLastOrNull() != '[') return false
      }
    }
    return stack.isEmpty()
  }
}
