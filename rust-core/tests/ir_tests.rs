use rust_anything_core::ir::{
    lower_ir_to_rust, IrField, IrFunction, IrModule, IrParam, IrTypeDecl, IrTypeKind,
};

#[test]
fn lowers_ir_module_to_valid_rust_signatures() {
    let module = IrModule {
        module_name: "calculator".to_string(),
        original_path: "src/Calculator.kt".to_string(),
        types: vec![IrTypeDecl {
            name: "Operation".to_string(),
            kind: IrTypeKind::Struct,
            fields: vec![IrField {
                name: "operand".to_string(),
                rust_type: "i64".to_string(),
                is_mutable: false,
                is_optional: false,
            }],
            enum_variants: vec![],
        }],
        functions: vec![IrFunction {
            name: "compute".to_string(),
            params: vec![IrParam {
                name: "x".to_string(),
                rust_type: "i32".to_string(),
            }],
            return_type: "i32".to_string(),
            is_async: false,
            can_fail: true,
        }],
    };

    let rust = lower_ir_to_rust(&module);
    assert!(rust.contains("pub struct Operation"));
    assert!(rust.contains("pub fn compute(x: i32) -> Result<i32>"));
}
