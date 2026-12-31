use jni::objects::{JIntArray, JObject};
use jni::sys::{jfloatArray, jintArray, jboolean};
use jni::JNIEnv;

/// Computes compact image signals from a downsampled ARGB pixel buffer.
/// The Android layer owns bitmap decoding; Rust owns the numerical core.
fn measure_pixels(pixels: &[i32]) -> [f32; 3] {
    if pixels.is_empty() {
        return [0.0, 0.0, 0.0];
    }

    let mut luma_sum = 0.0_f64;
    let mut chroma_sum = 0.0_f64;
    let mut clipped = 0_u64;

    for &argb in pixels {
        let r = ((argb >> 16) & 0xff) as f32 / 255.0;
        let g = ((argb >> 8) & 0xff) as f32 / 255.0;
        let b = (argb & 0xff) as f32 / 255.0;
        let luma = 0.2126 * r + 0.7152 * g + 0.0722 * b;
        luma_sum += luma as f64;
        chroma_sum += (r.max(g).max(b) - r.min(g).min(b)) as f64;
        if luma < 0.015 || luma > 0.985 {
            clipped += 1;
        }
    }

    let count = pixels.len() as f64;
    [
        (luma_sum / count) as f32,
        (chroma_sum / count) as f32,
        clipped as f32 / count as f32,
    ]
}

#[no_mangle]
pub extern "system" fn Java_com_kajo_otdslr_RustCoreBridge_nativeMeasure(
    mut env: JNIEnv,
    _this: JObject,
    pixels: jintArray,
) -> jfloatArray {
    let pixel_array = unsafe { JIntArray::from_raw(pixels) };
    let length = match env.get_array_length(&pixel_array) {
        Ok(length) => length as usize,
        Err(_) => return std::ptr::null_mut(),
    };
    let mut values = vec![0_i32; length];
    if env.get_int_array_region(&pixel_array, 0, &mut values).is_err() {
        return std::ptr::null_mut();
    }

    let metrics = measure_pixels(&values);
    match env.new_float_array(3) {
        Ok(array) => {
            if env.set_float_array_region(&array, 0, &metrics).is_err() {
                return std::ptr::null_mut();
            }
            array.into_raw()
        }
        Err(_) => std::ptr::null_mut(),
    }
}

#[allow(dead_code)]
fn clamp_gain(value: f32, min: f32, max: f32) -> f32 {
    value.max(min).min(max)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn black_pixels_are_dark_and_clipped() {
        let metrics = measure_pixels(&[0xff00_0000_u32 as i32; 4]);
        assert!(metrics[0] < 0.001);
        assert!(metrics[2] > 0.99);
    }

    #[test]
    fn white_pixels_are_bright_and_clipped() {
        let metrics = measure_pixels(&[0xffff_ffff_u32 as i32; 4]);
        assert!(metrics[0] > 0.99);
        assert!(metrics[2] > 0.99);
    }
}

/// Rust owns the canonical execution order. Kotlin dispatches each stage to
/// the Android/image APIs that require Bitmap and ML Kit access.
#[no_mangle]
pub extern "system" fn Java_com_kajo_otdslr_RustCoreBridge_nativePipelinePlan(
    env: JNIEnv,
    _this: JObject,
    _low_light_priority: jboolean,
) -> jintArray {
    // Stage IDs: 1 = adaptive denoise, 2 = image development, 3 = quality evaluation.
    let stages: [i32; 3] = [1, 2, 3];
    match env.new_int_array(stages.len() as i32) {
        Ok(array) => {
            if env.set_int_array_region(&array, 0, &stages).is_err() {
                return std::ptr::null_mut();
            }
            array.into_raw()
        }
        Err(_) => std::ptr::null_mut(),
    }
}
