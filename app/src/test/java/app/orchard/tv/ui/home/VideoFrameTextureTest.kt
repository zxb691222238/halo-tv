package app.orchard.tv.ui.home

import android.graphics.SurfaceTexture
import app.orchard.tv.ui.components.VideoFrameTexture
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23])
class VideoFrameTextureTest {
    @Test fun onlyAnUpdatedLiveTextureCanReleaseTheCoverOnce() {
        val view = VideoFrameTexture(RuntimeEnvironment.getApplication())
        val texture = SurfaceTexture(0)
        try {
            var visible = 0
            view.onNextBuffer { visible++ }
            assertEquals(0, visible)
            view.onSurfaceTextureUpdated(texture); view.onSurfaceTextureUpdated(texture)
            assertEquals(1, visible)
            view.onNextBuffer { visible++ }
            view.onSurfaceTextureDestroyed(texture); view.onSurfaceTextureUpdated(texture)
            assertEquals(1, visible)
        } finally { texture.release() }
    }
}
