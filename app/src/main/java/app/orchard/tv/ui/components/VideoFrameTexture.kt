@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package app.orchard.tv.ui.components

import android.content.Context
import android.graphics.SurfaceTexture
import android.view.Surface
import android.view.TextureView
import androidx.media3.exoplayer.ExoPlayer

/** The cover may be removed once this window has latched a buffer from its current player. */
internal open class VideoFrameTexture(
    context: Context,
    private val onHidden: ((VideoFrameTexture) -> Unit)?,
) : TextureView(context), TextureView.SurfaceTextureListener {
    constructor(context: Context) : this(context, null)

    private var player: ExoPlayer? = null
    private var output: Surface? = null
    private var afterUpdate: (() -> Unit)? = null

    init {
        isOpaque = true
        isFocusable = false
        isFocusableInTouchMode = false
        surfaceTextureListener = this
    }

    fun bind(next: ExoPlayer?) {
        if (player === next) return
        output?.let { player?.clearVideoSurface(it) }
        afterUpdate = null
        player = next
        output?.let { next?.setVideoSurface(it) }
    }

    fun onNextBuffer(action: () -> Unit) { afterUpdate = action }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility != VISIBLE) onHidden?.invoke(this)
    }

    override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
        output = Surface(texture).also { player?.setVideoSurface(it) }
    }
    override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) = Unit
    override fun onSurfaceTextureUpdated(texture: SurfaceTexture) {
        val ready = afterUpdate ?: return
        afterUpdate = null
        ready()
    }
    override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
        afterUpdate = null
        output?.let { player?.clearVideoSurface(it); it.release() }
        output = null
        return true
    }
}
