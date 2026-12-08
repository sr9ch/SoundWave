// Generates Kotlin bindings from the compiled cdylib.
//
//   cargo build -p sc-ffi
//   cargo run -p sc-ffi --features cli --bin uniffi-bindgen -- \
//     generate --library target/debug/libsc_ffi.so --language kotlin --out-dir android/app/src/main/kotlin
fn main() {
    uniffi::uniffi_bindgen_main();
}
