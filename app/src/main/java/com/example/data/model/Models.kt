package com.example.data.model

enum class ThemeMode(val label: String) {
  LIGHT("Light"),
  DARK("Dark"),
  SYSTEM("System"),
}

enum class AiProviderMode(val label: String, val subtitle: String) {
  FIREBASE_AI_LOGIC(
    label = "Firebase AI Logic (Built-in)",
    subtitle = "App Check authenticated Gemini without client API keys",
  ),
  CUSTOM_GEMINI_KEY(
    label = "Gemini REST (User Key)",
    subtitle = "Uses your own Gemini API key stored locally on this device",
  ),
  LOCAL_ONLY(
    label = "Offline Local Engine Only",
    subtitle = "Disables cloud AI requests; uses deterministic AST & IR lowering",
  ),
}

enum class GeminiModelOption(val modelId: String, val label: String, val summary: String) {
  FLASH_3_8("gemini-3.8-flash", "Gemini 3.8 Flash", "Default fast & versatile code migration"),
  ARGON_4("gemini-4-argon", "Gemini 4 Argon", "Deep reasoning for complex C++/DEX reconstruction"),
  FLASH_LITE_3_5("gemini-3.5-flash-lite", "Gemini 3.5 Flash-Lite", "Rapid log triage & diagnostics"),
}

enum class ProjectFormat(val displayName: String) {
  APK("Android APK"),
  AAB("Android App Bundle (AAB)"),
  ANDROID_STUDIO("Android Studio Project"),
  CARGO_RUST("Rust / Cargo Crate"),
  ARCHIVE_ZIP("ZIP Archive"),
  ARCHIVE_TAR("TAR Archive"),
  ARCHIVE_TGZ("TAR.GZ Archive"),
  SOURCE_DIRECTORY("Source Directory"),
  SINGLE_FILE("Single Source File"),
  MIXED_PROJECT("Mixed Source Project"),
}

enum class SourceLanguage(val displayName: String, val badge: String) {
  KOTLIN("Kotlin", "KT"),
  JAVA("Java", "JAVA"),
  RUST("Rust", "RS"),
  C("C", "C"),
  CPP("C++", "CPP"),
  PYTHON("Python", "PY"),
  JAVASCRIPT("JavaScript", "JS"),
  TYPESCRIPT("TypeScript", "TS"),
  GO("Go", "GO"),
  SWIFT("Swift", "SWIFT"),
  CSHARP("C#", "CS"),
  DEX_BYTECODE("DEX Bytecode", "DEX"),
  ELF_BINARY("ELF Native Binary", "ELF"),
  XML_MANIFEST("XML / Manifest", "XML"),
  GRADLE("Gradle Script", "GRADLE"),
  CONFIG("Config / Build", "CFG"),
  RESOURCE("Asset / Resource", "RES"),
  UNKNOWN("Unknown / Binary", "BIN"),
}

enum class ConversionComplexity(val label: String) {
  LOW("Low"),
  MODERATE("Moderate"),
  HIGH("High"),
  VERY_HIGH("Very High"),
}

enum class ApkStrategy(val code: String, val title: String, val description: String) {
  STRATEGY_A_SOURCE_AVAILABLE(
    code = "Strategy A",
    title = "Source-Available Migration",
    description = "Full Kotlin/Java/C++ source tree present; direct AST-to-IR Rust lowering.",
  ),
  STRATEGY_B_DEX_BASED(
    code = "Strategy B",
    title = "DEX Bytecode Reconstruction",
    description =
      "No original source; inspects DEX tables & reconstructs idiomatic Rust skeletons + AI synthesis. Reconstructed code is not identical to original source.",
  ),
  STRATEGY_C_NATIVE_LIBRARY(
    code = "Strategy C",
    title = "Native ELF Library Migration",
    description = "Inspects .so native binaries and generates safe Rust JNI crate replacements.",
  ),
  STRATEGY_D_RESOURCE_ONLY(
    code = "Strategy D",
    title = "Resource & Manifest Shell",
    description =
      "Preserves resources, assets, and manifest metadata inside a clean Rust + Android shell.",
  ),
  NON_APK_SOURCE(
    code = "Standard IR",
    title = "Multi-Language IR Lowering",
    description = "Universal language adapter -> Shared IR -> Cargo Rust workspace.",
  ),
}

enum class PipelineStage(val stepNumber: Int, val title: String) {
  INPUT_IDENTIFICATION(1, "Input Identification"),
  PROJECT_PARSING(2, "Project Parsing"),
  DEPENDENCY_ANALYSIS(3, "Dependency Analysis"),
  ARCHITECTURE_DETECTION(4, "Architecture Detection"),
  IR_GENERATION(5, "IR Generation"),
  CONVERSION_PLANNING(6, "Conversion Planning"),
  RUST_CODE_GENERATION(7, "Rust Code Generation"),
  COMPATIBILITY_ADAPTATION(8, "Compatibility Adaptation"),
  COMPILATION(9, "Compilation / Static Check"),
  TESTING(10, "Test Generation & Run"),
  VALIDATION(11, "Validation"),
  EXPORT_READY(12, "Export & README"),
}

enum class MigrationScope(val label: String) {
  FULL_PROJECT("Full Project"),
  SELECTED_DIRECTORY("Selected Directory"),
  SINGLE_FILE("Current File"),
}

enum class BuildProfile(val label: String, val cargoFlag: String?) {
  DEBUG("Debug", null),
  RELEASE("Release", "--release"),
}

enum class RustTarget(val triple: String, val androidAbi: String?, val label: String) {
  AARCH64_ANDROID("aarch64-linux-android", "arm64-v8a", "Android ARM64 (aarch64-linux-android)"),
  ARMV7_ANDROID("armv7-linux-androideabi", "armeabi-v7a", "Android ARMv7 (armv7-linux-androideabi)"),
  X86_64_ANDROID("x86_64-linux-android", "x86_64", "Android x86_64 (Emulator)"),
  HOST_CHECK("host-check", null, "Host Cargo Check / Static Verifier"),
}

enum class DiagnosticSeverity {
  INFO,
  WARNING,
  ERROR,
}

data class DependencyMapping(
  val sourceEcosystem: String,
  val originalDependency: String,
  val suggestedCrate: String,
  val crateVersion: String,
  val confidence: String,
  val notes: String,
)

data class ElfLibraryInfo(
  val pathInApk: String,
  val abi: String,
  val is64Bit: Boolean,
  val isLittleEndian: Boolean,
  val machine: String,
  val sizeBytes: Long,
  val jniSymbols: List<String>,
  val isAlreadyRust: Boolean,
)

data class DexSummary(
  val fileName: String,
  val version: String,
  val fileSizeBytes: Int,
  val stringCount: Int,
  val typeCount: Int,
  val methodCount: Int,
  val classCount: Int,
  val hasKotlinMetadata: Boolean,
  val topPackages: List<String>,
  val sampleClasses: List<String>,
  val interestingStrings: List<String>,
)

data class ManifestSummary(
  val packageName: String,
  val versionCode: String,
  val versionName: String,
  val minSdk: String,
  val targetSdk: String,
  val permissions: List<String>,
  val activities: List<String>,
  val services: List<String>,
  val receivers: List<String>,
  val providers: List<String>,
  val debuggable: Boolean,
)

enum class ImportStage(val label: String) {
  IDLE("Idle"),
  PREFLIGHT("Checking Storage & Format"),
  EXTRACTING("Streaming Extraction"),
  ANALYZING_MANIFEST("Inspecting AndroidManifest.xml"),
  ANALYZING_DEX("Inspecting DEX Bytecode"),
  ANALYZING_ELF("Inspecting Native ELF Libraries"),
  ANALYZING_DEPS("Mapping Dependencies & Resources"),
  CLEANUP("Cleaning Temporary Files"),
  COMPLETED("Completed"),
  FAILED("Failed"),
  CANCELLED("Cancelled"),
}

data class ImportProgressState(
  val isLargeApkMode: Boolean = false,
  val fileName: String = "",
  val fileSizeBytes: Long = 0L,
  val stage: ImportStage = ImportStage.PREFLIGHT,
  val extractionPercent: Int = 0,
  val analysisPercent: Int = 0,
  val processedEntries: Int = 0,
  val extractedEntries: Int = 0,
  val skippedHeavyEntries: Int = 0,
  val currentEntry: String = "",
  val statusMessage: String = "",
  val usedRamMb: Long = 0L,
  val totalRamMb: Long = 0L,
  val availableStorageMb: Long = 0L,
)

data class ImportFailureState(
  val title: String,
  val message: String,
  val isStorageError: Boolean = false,
  val isCorruptedArchive: Boolean = false,
  val isZipBomb: Boolean = false,
  val canRetry: Boolean = true,
)

data class ApkInspectionReport(
  val manifest: ManifestSummary?,
  val dexFiles: List<DexSummary>,
  val nativeLibraries: List<ElfLibraryInfo>,
  val resourceFileCount: Int,
  val assetFileCount: Int,
  val hasResourcesArsc: Boolean,
  val signatureFiles: List<String>,
  val originClassification: String,
  val recommendedStrategy: ApkStrategy,
  val compatibilityNotes: List<String>,
  val largeApkMode: Boolean = false,
  val originalArchiveBytes: Long = 0L,
  val extractedWorkspaceBytes: Long = 0L,
  val resourceTotalBytes: Long = 0L,
  val assetTotalBytes: Long = 0L,
  val skippedHeavyEntryCount: Int = 0,
  val abiCompatibilitySummary: String = "",
  val detectedDependencies: List<String> = emptyList(),
)

data class ToolchainStatus(
  val cargoAvailable: Boolean,
  val cargoVersion: String?,
  val rustcAvailable: Boolean,
  val rustcVersion: String?,
  val clangAvailable: Boolean,
  val installedTargets: List<String>,
  val jniNativeLibLoaded: Boolean,
  val jniNativeLibMessage: String,
  val deviceAbis: List<String>,
  val customToolchainPath: String,
  val probedPaths: List<String>,
)

data class DeviceResources(
  val availableRamMb: Long,
  val totalRamMb: Long,
  val freeStorageMb: Long,
  val workspaceSizeMb: Double,
)

data class DiffLine(
  val type: DiffLineType,
  val oldLineNumber: Int?,
  val newLineNumber: Int?,
  val content: String,
)

enum class DiffLineType {
  UNCHANGED,
  ADDED,
  REMOVED,
}

data class AiActivityEntry(
  val id: String,
  val timestamp: Long,
  val taskTitle: String,
  val provider: String,
  val model: String,
  val contextSummary: String,
  val status: String,
  val durationMs: Long,
  val detail: String,
)

data class UserPreferences(
  val themeMode: ThemeMode = ThemeMode.LIGHT,
  val aiProviderMode: AiProviderMode = AiProviderMode.FIREBASE_AI_LOGIC,
  val selectedModel: GeminiModelOption = GeminiModelOption.FLASH_3_8,
  val customGeminiApiKey: String = "",
  val requirePrivacyApproval: Boolean = true,
  val localFirstEnabled: Boolean = true,
  val excludeSecretsFromAi: Boolean = true,
  val maxAiRequestsPerSession: Int = 25,
  val defaultBuildProfile: BuildProfile = BuildProfile.DEBUG,
  val defaultTarget: RustTarget = RustTarget.AARCH64_ANDROID,
  val customToolchainPath: String = "",
  val autoGenerateTests: Boolean = true,
  val autoGenerateReadme: Boolean = true,
  val requireBuildApproval: Boolean = true,
)

enum class ProjectSortOrder(val label: String) {
  RECENT("Recently Updated"),
  NAME("Name (A-Z)"),
  COMPLEXITY("Complexity"),
  SIZE("Size"),
}

enum class ProjectFilter(val label: String) {
  ALL("All"),
  ACTIVE("Active"),
  ARCHIVED("Archived"),
  APK_ONLY("APK / AAB"),
  SOURCE_ONLY("Source"),
}
