use serde::{Deserialize, Serialize};

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum IrTypeKind {
    Struct,
    Trait,
    Enum,
    Record,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct IrField {
    pub name: String,
    pub rust_type: String,
    pub is_mutable: bool,
    pub is_optional: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct IrParam {
    pub name: String,
    pub rust_type: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct IrFunction {
    pub name: String,
    pub params: Vec<IrParam>,
    pub return_type: String,
    pub is_async: bool,
    pub can_fail: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct IrTypeDecl {
    pub name: String,
    pub kind: IrTypeKind,
    pub fields: Vec<IrField>,
    pub enum_variants: Vec<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct IrModule {
    pub module_name: String,
    pub original_path: String,
    pub types: Vec<IrTypeDecl>,
    pub functions: Vec<IrFunction>,
}

pub fn lower_ir_to_rust(module: &IrModule) -> String {
    let mut out = String::new();
    out.push_str(&format!("//! Lowered by rust_anything_core from {}\n\n", module.original_path));
    out.push_str("use anyhow::Result;\nuse serde::{Deserialize, Serialize};\n\n");

    for ty in &module.types {
        match ty.kind {
            IrTypeKind::Enum => {
                out.push_str("#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]\n");
                out.push_str(&format!("pub enum {} {{\n", ty.name));
                if ty.enum_variants.is_empty() {
                    out.push_str("    Default,\n");
                } else {
                    for v in &ty.enum_variants {
                        out.push_str(&format!("    {},\n", v));
                    }
                }
                out.push_str("}\n\n");
            }
            IrTypeKind::Trait => {
                out.push_str(&format!("pub trait {} {{\n    fn describe(&self) -> String;\n}}\n\n", ty.name));
            }
            IrTypeKind::Struct | IrTypeKind::Record => {
                out.push_str("#[derive(Debug, Clone, Serialize, Deserialize)]\n");
                out.push_str(&format!("pub struct {} {{\n", ty.name));
                for f in &ty.fields {
                    let field_ty = if f.is_optional && !f.rust_type.starts_with("Option<") {
                        format!("Option<{}>", f.rust_type)
                    } else {
                        f.rust_type.clone()
                    };
                    out.push_str(&format!("    pub {}: {},\n", f.name, field_ty));
                }
                out.push_str("}\n\n");
            }
        }
    }

    for func in &module.functions {
        let async_kw = if func.is_async { "async " } else { "" };
        let params: Vec<String> = func
            .params
            .iter()
            .map(|p| format!("{}: {}", p.name, p.rust_type))
            .collect();
        let ret = if func.can_fail {
            format!(" -> Result<{}>", func.return_type)
        } else if func.return_type == "()" {
            String::new()
        } else {
            format!(" -> {}", func.return_type)
        };
        out.push_str(&format!(
            "pub {}fn {}({}){} {{\n    todo!(\"Implement {}\")\n}}\n\n",
            async_kw,
            func.name,
            params.join(", "),
            ret,
            func.name
        ));
    }

    out
}
