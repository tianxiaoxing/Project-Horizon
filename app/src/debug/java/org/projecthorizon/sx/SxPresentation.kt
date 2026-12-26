package org.projecthorizon.sx

import android.content.Context
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import android.widget.FrameLayout
import org.projecthorizon.library.PresentationCorrection
import java.io.File
import java.io.IOException

internal class SxPresentation(
    context: Context,
    private val output: (Surface?) -> Unit,
    private val touch: View.OnTouchListener
) : FrameLayout(context) {
    companion object {
        const val FILE = "horizon-display.txt"

        fun readCorrection(file: File): PresentationCorrection = try {
            val mode = if (file.isFile && file.length() in 1L..32L) file.readText().trim() else null
            PresentationCorrection.parse(mode)
        } catch (e: IOException) {
            android.util.Log.w("Horizon", "Cannot load display correction", e)
            PresentationCorrection.NORMAL
        }
    }

    private var owner: View? = null
    private var textureSurface: Surface? = null
    var correction: PresentationCorrection? = null
        private set

    fun display(mode: PresentationCorrection) {
        if (mode == correction && owner != null) return
        correction = mode
        val existing = owner as? TextureView
        if (existing != null && mode != PresentationCorrection.NORMAL) {
            applyTransform(existing)
            return
        }
        detachTarget()
        val target = if (mode == PresentationCorrection.NORMAL) {
            SurfaceView(context).also { plain ->
                plain.holder.addCallback(object : SurfaceHolder.Callback {
                    override fun surfaceCreated(h: SurfaceHolder) { if (owner === plain) output(h.surface) }
                    override fun surfaceChanged(h: SurfaceHolder, format: Int, w: Int, hgt: Int) { if (owner === plain) output(h.surface) }
                    override fun surfaceDestroyed(h: SurfaceHolder) { if (owner === plain) output(null) }
                })
            }
        } else {
            TextureView(context).also { tex ->
                tex.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
                        if (owner !== tex) return
                        applyTransform(tex)
                        textureSurface = Surface(st)
                        output(textureSurface)
                    }
                    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) {
                        if (owner === tex) { applyTransform(tex); output(textureSurface) }
                    }
                    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                        if (owner === tex) { output(null); textureSurface?.release(); textureSurface = null }
                        return true
                    }
                    override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
                }
            }
        }
        owner = target
        target.isFocusableInTouchMode = true
        target.setOnTouchListener(touch)
        addView(target, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        target.requestFocus()
    }

    private fun applyTransform(tex: TextureView) {
        val c = correction ?: return
        tex.setTransform(Matrix().apply {
            setScale(if (c.flipX) -1f else 1f, if (c.flipY) -1f else 1f, tex.width / 2f, tex.height / 2f)
        })
    }

    fun detachTarget() {
        val old = owner ?: return
        owner = null
        output(null)
        textureSurface?.release()
        textureSurface = null
        removeView(old)
    }
}
