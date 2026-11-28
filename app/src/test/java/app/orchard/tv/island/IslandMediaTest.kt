package app.orchard.tv.island

import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Looper
import android.provider.Settings
import app.orchard.tv.guard.RevivalListener
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class IslandMediaTest {
    private val app: Context = RuntimeEnvironment.getApplication()
    private val listener = ComponentName(app, RevivalListener::class.java)
    private val setting = "enabled_notification_listeners"

    private fun setAccess(allowed: Boolean) {
        val manager = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        shadowOf(manager).setNotificationListenerAccessGranted(listener, allowed)
        Settings.Secure.putString(app.contentResolver, setting, if (allowed) listener.flattenToString() else "")
        app.contentResolver.notifyChange(Settings.Secure.getUriFor(setting), null)
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test fun onlySelectedPlaybackIsObservedAndRevocationDetachesCallbacks() = runBlocking {
        val manager = app.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
        val registry = shadowOf(manager)
        val chosenSession = MediaSession(app, "selected")
        val otherSession = MediaSession(app, "other")
        val chosen = MediaController(app, chosenSession.sessionToken)
        val other = MediaController(app, otherSession.sessionToken)
        val chosenShadow = shadowOf(chosen)
        val otherShadow = shadowOf(other)
        val actions = PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY or PlaybackState.ACTION_SKIP_TO_NEXT
        fun state(value: Int) = PlaybackState.Builder().setActions(actions).setState(value, 0, 1f).build()
        val playing = state(PlaybackState.STATE_PLAYING)
        val paused = state(PlaybackState.STATE_PAUSED)
        val cover = Bitmap.createBitmap(200, 100, Bitmap.Config.ARGB_8888)
        val song = MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, "Song one")
            .putBitmap(MediaMetadata.METADATA_KEY_ART, cover).build()
        chosenShadow.setPackageName("music.selected")
        chosenShadow.setPlaybackState(playing)
        chosenShadow.setMetadata(song)
        otherShadow.setPackageName("music.other")
        otherShadow.setPlaybackState(playing)
        otherShadow.setMetadata(song)
        registry.addController(other)
        registry.addController(chosen)
        Settings.Secure.putString(app.contentResolver, setting, "other.app/other.app.Listener")
        assertFalse(islandNotificationAccess(app))
        var tracks = emptyList<IslandTrack>()
        var expanded: MediaSession.Token? = null
        fun track() = tracks.forIsland(expanded)
        val observe = launch(start = CoroutineStart.UNDISPATCHED) {
            islandTracks(app, "music.selected").collect { tracks = it }
        }
        try {
            yield()
            assertTrue(chosenShadow.callbacks.isEmpty())

            setAccess(true)
            repeat(3) { yield() }
            assertTrue(islandNotificationAccess(app))
            assertEquals(1, chosenShadow.callbacks.size)
            assertTrue(otherShadow.callbacks.isEmpty())
            assertEquals("Song one", track()?.title)
            checkNotNull(checkNotNull(track()).art(app, "music.selected")).let {
                assertEquals(64, it.width)
                assertEquals(32, it.height)
            }

            val next = MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, "Song two").build()
            chosenShadow.setMetadata(next)
            chosenShadow.executeOnMetadataChanged(next)
            shadowOf(Looper.getMainLooper()).idle()
            repeat(3) { yield() }
            assertEquals("Song two", track()?.title)

            chosenShadow.executeOnPlaybackStateChanged(paused)
            shadowOf(Looper.getMainLooper()).idle()
            repeat(3) { yield() }
            assertNull(track())
            chosenShadow.executeOnPlaybackStateChanged(playing)
            shadowOf(Looper.getMainLooper()).idle()
            repeat(3) { yield() }
            assertEquals("Song two", track()?.title)

            expanded = chosen.sessionToken
            val shown = checkNotNull(track())
            assertFalse(shown.send(app, "music.other", MusicCommand.Next))
            assertFalse(shown.send(app, "music.selected", MusicCommand.Previous))
            assertTrue(shown.send(app, "music.selected", MusicCommand.Pause))
            assertEquals(PlaybackState.ACTION_PAUSE, shadowOf(chosen.transportControls).lastPerformedAction)
            // Some players clear metadata before (not after) reporting the skip/buffering state.
            chosenShadow.executeOnMetadataChanged(null)
            shadowOf(Looper.getMainLooper()).idle()
            repeat(3) { yield() }
            assertEquals("Song two", track()?.title)
            assertEquals(shown.revision, track()?.revision)
            assertNull(tracks.forIsland(null))
            chosenShadow.setPlaybackState(paused)
            chosenShadow.executeOnPlaybackStateChanged(paused)
            shadowOf(Looper.getMainLooper()).idle()
            repeat(3) { yield() }
            assertEquals(shown.revision, track()?.revision)
            assertEquals(false, track()?.playing)
            assertTrue(checkNotNull(track()).send(app, "music.selected", MusicCommand.Play))
            assertEquals(PlaybackState.ACTION_PLAY, shadowOf(chosen.transportControls).lastPerformedAction)
            val buffering = state(PlaybackState.STATE_BUFFERING)
            chosenShadow.setPlaybackState(buffering)
            chosenShadow.executeOnPlaybackStateChanged(buffering)
            chosenShadow.executeOnMetadataChanged(null)
            shadowOf(Looper.getMainLooper()).idle()
            repeat(3) { yield() }
            assertEquals("Song two", track()?.title)
            assertEquals(0L, track()?.actions)
            assertEquals(1, chosenShadow.callbacks.size)
            assertFalse(shown.send(app, "music.selected", MusicCommand.Next))
            chosenShadow.setPlaybackState(playing)
            chosenShadow.executeOnPlaybackStateChanged(playing)
            shadowOf(Looper.getMainLooper()).idle()
            repeat(3) { yield() }
            assertTrue(checkNotNull(track()).send(app, "music.selected", MusicCommand.Next))
            assertEquals(PlaybackState.ACTION_SKIP_TO_NEXT, shadowOf(chosen.transportControls).lastPerformedAction)
            setAccess(false)
            assertFalse(shown.send(app, "music.selected", MusicCommand.Next))
            repeat(3) { yield() }
            assertNull(track())
            assertTrue(chosenShadow.callbacks.isEmpty())

            setAccess(true)
            repeat(3) { yield() }
        } finally {
            observe.cancelAndJoin()
            chosenSession.release()
            otherSession.release()
        }
        assertTrue(chosenShadow.callbacks.isEmpty())
    }

    @Test fun closingAPausedPanelImmediatelySelectsAnotherPlayingSessionFromTheSameApp() = runBlocking {
        setAccess(true)
        val registry = shadowOf(app.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager)
        val sessions = listOf(MediaSession(app, "music"), MediaSession(app, "cast"))
        val controllers = sessions.map { MediaController(app, it.sessionToken) }
        val playing = PlaybackState.Builder().setState(PlaybackState.STATE_PLAYING, 0, 1f).build()
        controllers.forEachIndexed { index, controller ->
            val shadow = shadowOf(controller)
            shadow.setPackageName("music.multi")
            shadow.setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, "Song $index").build())
            shadow.setPlaybackState(playing)
            registry.addController(controller)
        }
        var tracks = emptyList<IslandTrack>()
        val observer = launch(start = CoroutineStart.UNDISPATCHED) { islandTracks(app, "music.multi").collect { tracks = it } }
        try {
            repeat(3) { yield() }
            val pinned = checkNotNull(tracks.forIsland(null)).controller
            val other = controllers.first { it.sessionToken != pinned.sessionToken }
            val paused = PlaybackState.Builder().setState(PlaybackState.STATE_PAUSED, 0, 0f).build()
            shadowOf(pinned).setPlaybackState(paused)
            shadowOf(pinned).executeOnPlaybackStateChanged(paused)
            shadowOf(Looper.getMainLooper()).idle()
            repeat(3) { yield() }
            assertEquals(pinned.sessionToken, tracks.forIsland(pinned.sessionToken)?.controller?.sessionToken)
            assertEquals(other.sessionToken, tracks.forIsland(null)?.controller?.sessionToken)
            assertEquals(1, shadowOf(pinned).callbacks.size)
            assertEquals(1, shadowOf(other).callbacks.size)
        } finally {
            observer.cancelAndJoin()
            sessions.forEach { it.release() }
        }
    }

    @Test fun islandIsOffByDefaultAndSourceChoicesPersistIndependently() {
        val preferences = IslandPreferences(app)
        assertFalse(preferences.options.enabled)
        assertNull(preferences.options.musicPackage)
        preferences.change { it.copy(enabled = true, musicPackage = "selected.pkg", updates = false) }
        preferences.change { it.copy(enabled = false) }
        val reread = IslandPreferences(app).options
        assertFalse(reread.enabled)
        assertEquals("selected.pkg", reread.musicPackage)
        assertFalse(reread.updates)
        assertTrue(reread.transfers)
    }
}
