/*
 * Adapted from RootEncoder's ViewSurfaceFilterRender (Copyright (C) 2026 pedroSG94, Apache License 2.0,
 * http://www.apache.org/licenses/LICENSE-2.0). Changed: View only, and the release race below is fixed.
 */
package com.saeedkolivand.metastream.overlay

import android.content.Context
import android.graphics.SurfaceTexture
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.os.Handler
import android.os.Looper
import android.view.Surface
import android.view.View
import android.view.WindowManager
import com.pedro.encoder.R
import com.pedro.encoder.input.gl.render.filters.`object`.BaseObjectFilterRender
import com.pedro.encoder.utils.ViewPresentation
import com.pedro.encoder.utils.gl.GlUtil

/**
 * Draws a View into the stream: the View lives in a Presentation on a private VirtualDisplay whose Surface feeds a GL texture.
 * RootEncoder 2.8.1's version posts Presentation.show() to the main thread from initGlFilter, but release() (GL thread) frees
 * the display without clearing it, so a release before that post runs shows on a dead display: BadTokenException, a fatal
 * crash (META-STREAM-2). Here release clears the display, and a show that still loses the race is skipped.
 */
class ViewFilterRender(private val view: View) : BaseObjectFilterRender() {
    private var surfaceTexture: SurfaceTexture? = null
    private var surface: Surface? = null

    @Volatile private var virtualDisplay: VirtualDisplay? = null
    private var presentation: ViewPresentation? = null // main thread only

    override fun initGlFilter(context: Context) {
        fragment = R.raw.surface_fragment
        super.initGlFilter(context)
        GlUtil.createExternalTextures(streamObjectTextureId.size, streamObjectTextureId, 0)
        val st = SurfaceTexture(streamObjectTextureId[0]).also { it.setDefaultBufferSize(width, height) }
        surfaceTexture = st
        val s = Surface(st).also { surface = it }
        virtualDisplay = context.getSystemService(DisplayManager::class.java).createVirtualDisplay(
            javaClass.name,
            width,
            height,
            context.resources.displayMetrics.densityDpi,
            s,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY
        )
        Handler(Looper.getMainLooper()).post { show(context) }
    }

    private fun show(context: Context) {
        val display = virtualDisplay?.display ?: return
        presentation?.dismiss()
        val p = ViewPresentation(context, display).also { it.setContentView(view) }
        presentation = p
        try {
            p.show()
        } catch (_: WindowManager.BadTokenException) {
            presentation = null // released between the check and show(): nothing left to draw into
        } catch (_: WindowManager.InvalidDisplayException) {
            presentation = null
        }
    }

    override fun drawFilter() {
        surfaceTexture?.updateTexImage()
        super.drawFilter()
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, streamObjectTextureId[0])
        GLES20.glUniform1f(uAlphaHandle, if (streamObjectTextureId[0] == -1) 0f else alpha)
    }

    override fun release() {
        super.release()
        val vd = virtualDisplay
        virtualDisplay = null // first, so a pending show() bails out
        Handler(Looper.getMainLooper()).post {
            presentation?.dismiss()
            presentation = null
        }
        vd?.release()
        surfaceTexture?.release()
        surface?.release()
    }
}
