use libwebp_sys::{
    MODE_rgbA, WebPAnimDecoder, WebPAnimDecoderGetInfo, WebPAnimDecoderGetNext,
    WebPAnimDecoderHasMoreFrames, WebPAnimDecoderNew, WebPAnimDecoderOptions, WebPAnimDecoderReset,
    WebPAnimInfo, WebPData, WebPGetInfo,
};
use std::mem::zeroed;
use std::ptr::null_mut;

pub fn create_decoder(data: &[u8]) -> *mut WebPAnimDecoder {
    // Four RGBA canvases (two in libwebp, two in Android) cost up to 256 MiB at this limit.
    const MAX_ANIMATION_PIXELS: i64 = 16 * 1024 * 1024;
    // Packed into 24-bit fields in pack_image_info.
    const MAX_ANIMATION_DIM: i32 = 0xFFFFFF;
    let (mut width, mut height) = (0, 0);
    // SAFETY: both outputs are live and data remains readable through this call.
    let valid = unsafe { WebPGetInfo(data.as_ptr(), data.len(), &mut width, &mut height) };
    if valid == 0
        || width <= 0
        || height <= 0
        || width > MAX_ANIMATION_DIM
        || height > MAX_ANIMATION_DIM
        || i64::from(width) * i64::from(height) > MAX_ANIMATION_PIXELS
    {
        return null_mut();
    }
    let webp_data = WebPData {
        bytes: data.as_ptr(),
        size: data.len(),
    };
    let dec_options = WebPAnimDecoderOptions {
        color_mode: MODE_rgbA,
        use_threads: 1,
        padding: [0; 7],
    };
    unsafe { WebPAnimDecoderNew(&webp_data, &dec_options) }
}

/// # Safety
/// `dec` must be null or a live WebP decoder.
pub unsafe fn get_image_info(dec: *const WebPAnimDecoder) -> Option<WebPAnimInfo> {
    if dec.is_null() {
        return None;
    }
    let mut info = unsafe { zeroed() };
    if unsafe { WebPAnimDecoderGetInfo(dec, &mut info) } == 0 {
        return None;
    }
    Some(info)
}

pub fn pack_image_info(info: WebPAnimInfo) -> u64 {
    ((info.canvas_width as u64 & 0xFFFFFF) << 40)
        | ((info.canvas_height as u64 & 0xFFFFFF) << 16)
        | (info.loop_count as u64 & 0xFFFF)
}

/// # Safety
/// `dec` must be null or a live, exclusively accessed WebP decoder.
pub unsafe fn decode_next_frame(dec: *mut WebPAnimDecoder, reset: bool) -> (*const u8, i32) {
    if dec.is_null() {
        return (std::ptr::null(), 0);
    }
    let mut buf = null_mut();
    let mut timestamp = 0;
    let ok = unsafe {
        if reset || WebPAnimDecoderHasMoreFrames(dec) == 0 {
            WebPAnimDecoderReset(dec);
        }
        WebPAnimDecoderGetNext(dec, &mut buf, &mut timestamp)
    };
    if ok == 0 {
        (std::ptr::null(), 0)
    } else {
        (buf, timestamp)
    }
}
