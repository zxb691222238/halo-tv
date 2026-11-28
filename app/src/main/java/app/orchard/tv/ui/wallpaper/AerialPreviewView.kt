@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package app.orchard.tv.ui.wallpaper

import android.content.Context
import android.view.View
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import app.orchard.tv.ui.components.VideoFrameTexture
import app.orchard.tv.wallpaper.Aerial
import app.orchard.tv.wallpaper.AerialQuality
import app.orchard.tv.wallpaper.AerialStream

/** A single opaque, window-composited SDR preview for the whole gallery visit. */
internal class AerialPreviewView(context: Context) : VideoFrameTexture(context) {
    private var film: Aerial? = null
    private var player: ExoPlayer? = null
    private var ready: (Boolean) -> Unit = {}

    fun select(next: Aerial, onReady: (Boolean) -> Unit) {
        ready = onReady
        if (next.id == film?.id) return
        film = next
        playSelection()
    }

    private fun playSelection() {
        val next = film ?: return
        if (!isAttachedToWindow || windowVisibility != View.VISIBLE) return
        ready(false)
        val p = player ?: AerialStream.player(context, AerialQuality.Hd, galleryPreview = true).also {
            player = it
            bind(it)
            it.addListener(object : Player.Listener {
                override fun onRenderedFirstFrame() {
                    val id = it.currentMediaItem?.mediaId ?: return
                    onNextBuffer { if (player === it && film?.id == id) ready(true) }
                }
                override fun onPlayerError(error: PlaybackException) {
                    if (player === it) ready(false)
                }
            })
        }
        p.setMediaItem(AerialStream.mediaItem(next, AerialQuality.Hd, overHttp = false))
        p.prepare()
        p.playWhenReady = true
    }

    fun stopPreview() {
        val old = player ?: return
        bind(null)
        player = null
        old.release()
        ready(false)
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); if (player == null) playSelection() }
    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility != View.VISIBLE) stopPreview() else if (player == null) playSelection()
    }
    override fun onDetachedFromWindow() { stopPreview(); super.onDetachedFromWindow() }
}
