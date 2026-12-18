mod api;

use jni::JNIEnv;
use jni::objects::{JByteArray, JObject, JString};
use jni::sys::{jbyteArray, jstring};
use std::ptr;

fn text(env: &mut JNIEnv, s: &JString) -> String {
    env.get_string(s).map(String::from).unwrap_or_default()
}

fn to_jstring(env: &mut JNIEnv, s: &str) -> jstring {
    match env.new_string(s) {
        Ok(js) => js.into_raw(),
        Err(_) => ptr::null_mut(),
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_org_spectra_app_core_SpectraCore_start(
    mut env: JNIEnv,
    _this: JObject,
    data_dir: JString,
    sam_address: JString,
) -> jstring {
    let dir = text(&mut env, &data_dir);
    let sam = text(&mut env, &sam_address);
    let out = api::start(&dir, (!sam.is_empty()).then_some(sam));
    to_jstring(&mut env, &out)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_org_spectra_app_core_SpectraCore_invoke(
    mut env: JNIEnv,
    _this: JObject,
    op: JString,
    args: JString,
) -> jstring {
    let op = text(&mut env, &op);
    let args = text(&mut env, &args);
    let out = api::invoke(&op, &args);
    to_jstring(&mut env, &out)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_org_spectra_app_core_SpectraCore_blob(
    mut env: JNIEnv,
    _this: JObject,
    kind: JString,
    persona: JString,
    hash: JString,
) -> jbyteArray {
    let kind = text(&mut env, &kind);
    let persona = text(&mut env, &persona);
    let hash = text(&mut env, &hash);
    match api::blob(&kind, &persona, &hash) {
        Ok(bytes) => match env.byte_array_from_slice(&bytes) {
            Ok(arr) => arr.into_raw(),
            Err(_) => ptr::null_mut(),
        },
        Err(_) => ptr::null_mut(),
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_org_spectra_app_core_SpectraCore_importImage(
    mut env: JNIEnv,
    _this: JObject,
    name: JString,
    tags: JString,
    board: JString,
    data: JByteArray,
) -> jstring {
    let name = text(&mut env, &name);
    let tags = text(&mut env, &tags);
    let board = text(&mut env, &board);
    let bytes = env.convert_byte_array(&data).unwrap_or_default();
    let out = api::import(&name, &tags, &board, &bytes);
    to_jstring(&mut env, &out)
}
