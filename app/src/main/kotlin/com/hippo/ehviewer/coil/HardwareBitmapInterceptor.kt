package com.hippo.ehviewer.coil

import android.graphics.Bitmap
import com.ehviewer.core.util.logcat
import coil3.Extras
import coil3.asImage
import coil3.getExtra
import coil3.intercept.Interceptor
import coil3.intercept.Interceptor.Chain
import coil3.request.ImageRequest
import coil3.request.ImageResult
import coil3.request.SuccessResult
import coil3.request.allowHardware
import com.hippo.ehviewer.image.GLUtil

private val hardwareThresholdKey = Extras.Key(default = 8192)

// GPU texture / AHB memory grows with total pixels, not just the longest edge.
// A 8000x8000 bitmap is far riskier than 8192x1000 even with the same edge cap.
private const val MAX_HARDWARE_AREA = 16L * 1024 * 1024

fun ImageRequest.Builder.hardwareThreshold(size: Int) = apply {
    extras[hardwareThresholdKey] = size
}

val ImageRequest.hardwareThreshold: Int
    get() = getExtra(hardwareThresholdKey)

object HardwareBitmapInterceptor : Interceptor {
    override suspend fun intercept(chain: Chain): ImageResult {
        val result = chain.proceed()
        val request = result.request
        if (!request.allowHardware && result is SuccessResult) {
            val image = result.image
            if (image is BitmapImageWithExtraInfo) {
                val bitmap = image.image.bitmap
                val isHardware = bitmap.config == Bitmap.Config.HARDWARE
                val edge = minOf(request.hardwareThreshold, GLUtil.safeHardwareEdge)
                val area = bitmap.width.toLong() * bitmap.height
                // Converting to a hardware bitmap can still fail on drivers whose
                // declared texture limit is optimistic; degrade to software on failure
                // instead of letting the reader load a blank or crashing page.
                if (!isHardware && maxOf(bitmap.width, bitmap.height) <= edge && area <= MAX_HARDWARE_AREA) {
                    val hwBitmap = runCatching { bitmap.copy(Bitmap.Config.HARDWARE, false) }.getOrNull()
                    if (hwBitmap != null) {
                        bitmap.recycle()
                        return result.copy(image = image.copy(image = hwBitmap.asImage()))
                    }
                    logcat("HwBitmap") { "copy(HARDWARE) failed, kept software ${bitmap.width}x${bitmap.height} edge=$edge" }
                } else if (!isHardware && (maxOf(bitmap.width, bitmap.height) > edge || area > MAX_HARDWARE_AREA)) {
                    logcat("HwBitmap") { "kept software ${bitmap.width}x${bitmap.height} area=$area edge=$edge maxArea=$MAX_HARDWARE_AREA" }
                }
            }
        }
        return result
    }
}
