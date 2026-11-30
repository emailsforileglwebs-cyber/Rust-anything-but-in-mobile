use jni::objects::{JClass, JString};
use jni::sys::jstring;
use jni::JNIEnv;

use crate::ir::{lower_ir_to_rust, IrModule};

#[no_mangle]
pub extern "system" fn Java_com_example_rust_NativeRustEngine_nativeEngineVersion<'local>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
) -> jstring {
    env.new_string(crate::engine_version())
        .expect("Failed to create JNI version string")
        .into_raw()
}

#[no_mangle]
pub extern "system" fn Java_com_example_rust_NativeRustEngine_nativeAnalyzeSnippet<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    language_code: JString<'local>,
    source_code: JString<'local>,
) -> jstring {
    let lang: String = env
        .get_string(&language_code)
        .map(|s| s.into())
        .unwrap_or_else(|_| "unknown".to_string());
    let src: String = env
        .get_string(&source_code)
        .map(|s| s.into())
        .unwrap_or_default();

    let summary = serde_json::json!({
        "language": lang,
        "lines": src.lines().count(),
        "bytes": src.len(),
        "engine": crate::engine_version()
    })
    .to_string();

    env.new_string(summary)
        .expect("Failed to create JNI summary string")
        .into_raw()
}

#[no_mangle]
pub extern "system" fn Java_com_example_rust_NativeRustEngine_nativeLowerIrToRust<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    ir_json: JString<'local>,
) -> jstring {
    let raw: String = env
        .get_string(&ir_json)
        .map(|s| s.into())
        .unwrap_or_default();

    let output = match serde_json::from_str::<IrModule>(&raw) {
        Ok(module) => lower_ir_to_rust(&module),
        Err(err) => format!("// IR parse error: {}", err),
    };

    env.new_string(output)
        .expect("Failed to create JNI output string")
        .into_raw()
}
