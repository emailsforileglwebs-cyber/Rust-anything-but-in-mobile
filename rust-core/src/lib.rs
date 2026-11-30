pub mod ir;
pub mod jni_bridge;

pub use ir::{IrField, IrFunction, IrModule, IrParam, IrTypeDecl, IrTypeKind, lower_ir_to_rust};

pub fn engine_version() -> &'static str {
    "rust_anything_core 0.1.0"
}
