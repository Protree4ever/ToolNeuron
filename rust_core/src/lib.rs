use std::ffi::{CStr, CString};
use std::os::raw::c_char;

/// Deterministic 64-bit FNV-1a content hash for lossless deduplication and integrity verification
#[unsafe(no_mangle)]
pub extern "C" fn rust_hash_content(ptr: *const u8, len: usize) -> u64 {
    if ptr.is_null() || len == 0 {
        return 0;
    }
    let slice = unsafe { std::slice::from_raw_parts(ptr, len) };
    let mut hash: u64 = 0xcbf29ce484222325;
    for &b in slice {
        hash ^= b as u64;
        hash = hash.wrapping_mul(0x100000001b3);
    }
    hash
}

/// Safely extracts the first balanced JSON object `{...}` from a model's tool output
/// without panicking on partial tokens or escaped quotes. Caller frees via `rust_free_string`.
#[unsafe(no_mangle)]
pub extern "C" fn rust_extract_balanced_json(raw_ptr: *const c_char) -> *mut c_char {
    if raw_ptr.is_null() {
        return std::ptr::null_mut();
    }
    let c_str = unsafe { CStr::from_ptr(raw_ptr) };
    let text = match c_str.to_str() {
        Ok(s) => s,
        Err(_) => return std::ptr::null_mut(),
    };

    let mut depth: i32 = 0;
    let mut start_idx: Option<usize> = None;
    let mut in_string = false;
    let mut escaped = false;

    for (idx, ch) in text.char_indices() {
        if escaped {
            escaped = false;
            continue;
        }
        if ch == '\\' && in_string {
            escaped = true;
            continue;
        }
        if ch == '"' {
            in_string = !in_string;
            continue;
        }
        if !in_string {
            if ch == '{' {
                if depth == 0 {
                    start_idx = Some(idx);
                }
                depth += 1;
            } else if ch == '}' {
                depth -= 1;
                if depth == 0 {
                    if let Some(start) = start_idx {
                        let json_slice = &text[start..=idx];
                        if let Ok(out) = CString::new(json_slice) {
                            return out.into_raw();
                        }
                    }
                }
            }
        }
    }
    std::ptr::null_mut()
}

#[unsafe(no_mangle)]
pub extern "C" fn rust_free_string(ptr: *mut c_char) {
    if !ptr.is_null() {
        unsafe {
            let _ = CString::from_raw(ptr);
        }
    }
}
