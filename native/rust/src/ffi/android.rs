#![cfg(feature = "android")]

use super::jvm::jni_throwing;
use crate::img::border::DetectBorder;
use crate::img::core::{CustomPixel, ImageConsumer, Rgb565, Rgba8888, RgbaF16};
use crate::img::qr_code::QrCode;
use crate::img::webp::{decode_next_frame, get_image_info};
use anyhow::{Ok, Result, anyhow, ensure};
use image::ImageBuffer;
use jni::JNIEnv;
use jni::objects::JClass;
use jni::sys::{jboolean, jint, jintArray, jlong, jobject};
use jni_fn::jni_fn;
use libwebp_sys::WebPAnimDecoder;
use ndk::bitmap::{Bitmap, BitmapFormat};
use std::ptr::{copy_nonoverlapping, slice_from_raw_parts};

#[jni_fn("com.hippo.ehviewer.image.ImageKt")]
pub fn detectBorder(mut env: JNIEnv, _class: JClass, object: jobject) -> jintArray {
    jni_throwing(&mut env, |env| {
        let slice = use_bitmap_content(env, object, DetectBorder)?;
        let array = env.new_int_array(4)?;
        env.set_int_array_region(&array, 0, &slice)?;
        Ok(array.into_raw())
    })
}

#[jni_fn("com.hippo.ehviewer.image.ImageKt")]
pub fn hasQrCode(mut env: JNIEnv, _class: JClass, object: jobject) -> jboolean {
    jni_throwing(&mut env, |env| {
        Ok(use_bitmap_content(env, object, QrCode)? as jboolean)
    })
}

#[jni_fn("com.hippo.ehviewer.coil.AnimatedWebPDrawableKt")]
pub fn nativeDecodeNextFrame(
    mut env: JNIEnv,
    _: JClass,
    decoder: jlong,
    reset: jboolean,
    bitmap: jobject,
) -> jint {
    jni_throwing(&mut env, |env| {
        let dec = decoder as *mut WebPAnimDecoder;
        ensure!(!dec.is_null(), "WebP decoder is null");
        let (buf, timestamp) = unsafe { decode_next_frame(dec, reset != 0) };
        if !buf.is_null() {
            let info = unsafe { get_image_info(dec) }
                .ok_or_else(|| anyhow!("Failed to read WebP image info"))?;
            let handle = unsafe { Bitmap::from_jni(env.get_raw(), bitmap) };
            let bm_info = handle.info()?;
            let width = info.canvas_width as usize;
            let height = info.canvas_height as usize;
            let row_bytes = width
                .checked_mul(4)
                .ok_or_else(|| anyhow!("WebP frame size overflow"))?;
            let dst_stride = bm_info.stride() as usize;
            ensure!(
                bm_info.format() == BitmapFormat::RGBA_8888
                    && bm_info.width() >= info.canvas_width
                    && bm_info.height() >= info.canvas_height
                    && dst_stride >= row_bytes,
                "Invalid bitmap for WebP frame"
            );
            let dst = handle.lock_pixels()? as *mut u8;
            let unlock = PixelUnlock(&handle);
            ensure!(!dst.is_null(), "Bitmap pixel buffer is null");
            for row in 0..height {
                unsafe {
                    copy_nonoverlapping(
                        buf.add(row * row_bytes),
                        dst.add(row * dst_stride),
                        row_bytes,
                    );
                }
            }
            let unlocked = handle.unlock_pixels();
            std::mem::forget(unlock);
            unlocked?;
        }
        Ok(timestamp)
    })
}

fn apply_bitmap_pixels<R, P: CustomPixel, F: ImageConsumer<R>>(
    ptr: *const !,
    w: u32,
    h: u32,
    stride: usize,
    f: F,
) -> Result<R> {
    if w == 0 || h == 0 {
        let empty = ImageBuffer::<P, &[P::Subpixel]>::from_raw(w, h, &[])
            .ok_or_else(|| anyhow!("Invalid empty bitmap dimensions"))?;
        return f.apply(&empty);
    }
    ensure!(!ptr.is_null(), "Bitmap pixel buffer is null");
    let sub_size = std::mem::size_of::<P::Subpixel>();
    let bpp = (P::CHANNEL_COUNT as usize)
        .checked_mul(sub_size)
        .ok_or_else(|| anyhow!("Pixel format size overflow"))?;
    let row_bytes = (w as usize)
        .checked_mul(bpp)
        .ok_or_else(|| anyhow!("Bitmap row size overflow"))?;
    ensure!(stride >= row_bytes, "Bitmap stride smaller than row bytes");
    let total_stride_bytes = (h as usize)
        .checked_mul(stride)
        .ok_or_else(|| anyhow!("Bitmap buffer size overflow"))?;
    ensure!(
        total_stride_bytes <= isize::MAX as usize,
        "Bitmap buffer exceeds addressable limit"
    );
    let align = std::mem::align_of::<P::Subpixel>();
    if stride == row_bytes && (ptr as usize).is_multiple_of(align) {
        let count = (w as usize)
            .checked_mul(h as usize)
            .and_then(|n| n.checked_mul(P::CHANNEL_COUNT as usize))
            .ok_or_else(|| anyhow!("Bitmap element count overflow"))?;
        let buffer = unsafe { &*slice_from_raw_parts(ptr as *const P::Subpixel, count) };
        let image = ImageBuffer::<P, &[P::Subpixel]>::from_raw(w, h, buffer)
            .ok_or_else(|| anyhow!("Invalid bitmap dimensions"))?;
        f.apply(&image)
    } else {
        // Strip row padding or fix alignment by compacting rows into an aligned Vec.
        let count = (w as usize)
            .checked_mul(h as usize)
            .and_then(|n| n.checked_mul(P::CHANNEL_COUNT as usize))
            .ok_or_else(|| anyhow!("Bitmap element count overflow"))?;
        let mut compact: Vec<P::Subpixel> = Vec::with_capacity(count);
        let dst = compact.as_mut_ptr() as *mut u8;
        let src = ptr as *const u8;
        for row in 0..h as usize {
            unsafe {
                copy_nonoverlapping(src.add(row * stride), dst.add(row * row_bytes), row_bytes);
            }
        }
        unsafe { compact.set_len(count) };
        let image = ImageBuffer::<P, &[P::Subpixel]>::from_raw(w, h, compact.as_slice())
            .ok_or_else(|| anyhow!("Invalid bitmap dimensions"))?;
        f.apply(&image)
    }
}

struct PixelUnlock<'a>(&'a Bitmap);
impl Drop for PixelUnlock<'_> {
    fn drop(&mut self) {
        let _ = self.0.unlock_pixels();
    }
}

pub fn use_bitmap_content<R, F: ImageConsumer<R>>(
    env: &mut JNIEnv,
    bitmap: jobject,
    f: F,
) -> Result<R> {
    // SAFETY: kotlin caller must ensure bitmap is valid.
    let handle = unsafe { Bitmap::from_jni(env.get_raw(), bitmap) };

    let info = handle.info()?;
    let (w, h, stride, format) = (info.width(), info.height(), info.stride() as usize, info.format());
    let p = handle.lock_pixels()? as *const !;
    let unlock = PixelUnlock(&handle);
    let result = match format {
        BitmapFormat::RGBA_8888 => apply_bitmap_pixels::<R, Rgba8888, F>(p, w, h, stride, f),
        BitmapFormat::RGB_565 => apply_bitmap_pixels::<R, Rgb565, F>(p, w, h, stride, f),
        BitmapFormat::RGBA_F16 => apply_bitmap_pixels::<R, RgbaF16, F>(p, w, h, stride, f),
        _ => Err(anyhow!("Unsupported bitmap format")),
    };
    let unlocked = handle.unlock_pixels();
    std::mem::forget(unlock);
    unlocked?;
    result
}
