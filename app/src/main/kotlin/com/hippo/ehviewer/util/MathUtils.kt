package com.hippo.ehviewer.util

fun calculateFraction(a: Float, b: Float, pos: Float): Float {
    val denom = b - a
    if (!denom.isFinite() || denom == 0f || !pos.isFinite()) return 0f
    val fraction = (pos - a) / denom
    return if (fraction.isFinite()) fraction.coerceIn(0f, 1f) else 0f
}
