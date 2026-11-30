package com.example.engine.converter

import com.example.data.model.SourceLanguage

/**
 * Shared Intermediate Representation (IR) used across all language adapters so Kotlin, Java, C/C++,
 * Python, JS/TS, Go, Swift, C#, and DEX metadata lower through one uniform Rust generation layer.
 */
data class IrProject(
  val projectName: String,
  val crateName: String,
  val architectureStyle: String,
  val modules: List<IrModule>,
  val dependencies: List<String>,
)

data class IrModule(
  val moduleName: String,
  val originalPath: String,
  val sourceLanguage: SourceLanguage,
  val packageOrNamespace: String,
  val imports: List<String>,
  val types: List<IrTypeDecl>,
  val functions: List<IrFunction>,
  val constants: List<IrConstant>,
  val testCases: List<String>,
  val manualReviewNotes: List<String>,
)

enum class IrTypeKind {
  STRUCT,
  TRAIT,
  ENUM,
  RECORD,
}

data class IrTypeDecl(
  val name: String,
  val kind: IrTypeKind,
  val fields: List<IrField>,
  val methods: List<IrFunction>,
  val enumVariants: List<String> = emptyList(),
  val supertypes: List<String> = emptyList(),
  val docComment: String = "",
)

data class IrField(
  val name: String,
  val rustType: String,
  val isMutable: Boolean,
  val isOptional: Boolean,
  val defaultValueExpr: String? = null,
)

data class IrParam(val name: String, val rustType: String)

data class IrFunction(
  val name: String,
  val params: List<IrParam>,
  val returnType: String,
  val isAsync: Boolean,
  val canFail: Boolean,
  val isPublic: Boolean = true,
  val bodyStatements: List<String>,
  val originalSignature: String,
  val complexityNotes: List<String> = emptyList(),
)

data class IrConstant(val name: String, val rustType: String, val valueExpr: String)
