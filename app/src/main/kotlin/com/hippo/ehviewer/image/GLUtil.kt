/*
 * Copyright 2022 Tarsin Norbin
 *
 * This file is part of EhViewer
 *
 * EhViewer is free software: you can redistribute it and/or
 * modify it under the terms of the GNU General Public License as
 * published by the Free Software Foundation, either version 3 of the
 * License, or (at your option) any later version.
 *
 * EhViewer is distributed in the hope that it will be useful, but
 * WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY
 * or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License along with EhViewer.
 * If not, see <https://www.gnu.org/licenses/>.
 */
package com.hippo.ehviewer.image

import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES20
import com.ehviewer.core.util.logcat
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import kotlin.math.min

/**
 * Probes the device's real OpenGL maximum texture edge (GL_MAX_TEXTURE_SIZE) via a
 * throwaway 1x1 PBuffer context on a background thread (never touches the main
 * render thread's GL state). Hardware bitmap conversion still degrades to a
 * software bitmap on failure as the last line of defense.
 */
object GLUtil {
    private const val FALLBACK_TEXTURE_LIMIT = 8192
    private const val DECODE_EDGE_CEILING = 8192

    val deviceTextureLimit: Int by lazy {
        val probed = runCatching {
            val task = FutureTask { probeMaxTextureSize() }
            Thread(task, "GLTextureProbe").apply {
                isDaemon = true
                start()
            }
            task.get(2, TimeUnit.SECONDS)
        }.getOrNull() ?: FALLBACK_TEXTURE_LIMIT.also {
            logcat("GLUtil") { "texture probe failed or timed out, fallback=$it" }
        }
        probed.also {
            logcat("GLUtil") { "deviceTextureLimit=$it safeHardwareEdge=${min(it, DECODE_EDGE_CEILING)}" }
        }
    }

    val safeHardwareEdge: Int get() = min(deviceTextureLimit, DECODE_EDGE_CEILING)

    private fun probeMaxTextureSize(): Int? {
        val display: EGLDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        if (display == EGL14.EGL_NO_DISPLAY) return null
        if (!EGL14.eglInitialize(display, null, 0, null, 0)) return null
        var context: EGLContext? = null
        var surface: EGLSurface? = null
        return try {
            val configAttribs = intArrayOf(
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_NONE,
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val numConfigs = IntArray(1)
            if (!EGL14.eglChooseConfig(display, configAttribs, 0, configs, 0, 1, numConfigs, 0) || numConfigs[0] == 0) {
                return null
            }
            val contextAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
            context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT, contextAttribs, 0)
            if (context == null || context == EGL14.EGL_NO_CONTEXT) return null
            val surfaceAttribs = intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE)
            surface = EGL14.eglCreatePbufferSurface(display, configs[0], surfaceAttribs, 0)
            if (surface == null || surface == EGL14.EGL_NO_SURFACE) return null
            if (!EGL14.eglMakeCurrent(display, surface, surface, context)) return null
            val maxSize = IntArray(1)
            GLES20.glGetIntegerv(GLES20.GL_MAX_TEXTURE_SIZE, maxSize, 0)
            maxSize[0].takeIf { it in 2048..32768 }
        } finally {
            runCatching {
                EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                surface?.let { if (it != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, it) }
                context?.let { if (it != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, it) }
                EGL14.eglTerminate(display)
            }
        }
    }
}
