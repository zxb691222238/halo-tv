package app.orchard.tv.guard

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.ResolveInfo
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Looper
import android.view.KeyEvent
import java.time.Duration
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.LooperMode
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowMediaController

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], shadows = [QuizMediaPauseTest.Controls::class, QuizMediaPauseTest.Controller::class])
@LooperMode(LooperMode.Mode.PAUSED)
class QuizMediaPauseTest {
    private val app = RuntimeEnvironment.getApplication()
    private val audio = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val manager = app.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
    private val listener = ComponentName(app, RevivalListener::class.java)
    private val sessions = mutableListOf<MediaSession>()

    @After fun clean() = sessions.forEach(MediaSession::release)

    @Test fun sendsOneTargetedPausePairOnlyIfSameSessionKeepsPlaying() {
        val player = Player("video")
        val music = Player("music")
        QuizMediaPause.request(app, "video", listener) { true }
        assertEquals(listOf("pause"), player.transport)
        assertTrue(player.keys.isEmpty())
        advance()
        assertEquals(listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP), player.keys.map { it.action })
        assertTrue(player.keys.all { it.keyCode == KeyEvent.KEYCODE_MEDIA_PAUSE })
        assertTrue(music.keys.isEmpty() && music.transport.isEmpty())
        advance()
        assertEquals(2, player.keys.size)
        assertTrue(shadowOf(audio).dispatchedMediaKeyEvents.isEmpty())
    }

    @Test fun confirmedPauseDoesNotTriggerASecondKeyOrResume() {
        val player = Player("video")
        QuizMediaPause.request(app, "video", listener) { true }
        player.state(PlaybackState.STATE_PAUSED)
        advance()
        assertEquals(listOf("pause"), player.transport)
        assertTrue(player.keys.isEmpty())
    }

    @Test fun bufferingVideoIsPausedAndStillPlayingAfterBufferingGetsOnlyPauseKeys() {
        val video = Player("video")
        val music = Player("music")
        video.state(PlaybackState.STATE_BUFFERING)
        QuizMediaPause.request(app, "video", listener) { true }
        assertEquals(listOf("pause"), video.transport)
        video.state(PlaybackState.STATE_PLAYING)
        advance()
        assertEquals(listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP), video.keys.map { it.action })
        assertTrue(video.keys.all { it.keyCode == KeyEvent.KEYCODE_MEDIA_PAUSE })
        assertTrue(music.transport.isEmpty() && music.keys.isEmpty())
    }

    @Test fun ambiguousBufferingSessionsReceiveNoCommand() {
        val first = Player("video")
        val second = Player("video")
        first.state(PlaybackState.STATE_BUFFERING)
        second.state(PlaybackState.STATE_PAUSED)
        QuizMediaPause.request(app, "video", listener) { true }
        advance()
        assertTrue(first.transport.isEmpty() && first.keys.isEmpty())
        assertTrue(second.transport.isEmpty() && second.keys.isEmpty())
    }

    @Test fun changedTrackOrDismissedQuizCancelsDelayedFallback() {
        val player = Player("video")
        var active = true
        QuizMediaPause.request(app, "video", listener) { active }
        active = false
        advance()
        assertTrue(player.keys.isEmpty())
        QuizMediaPause.request(app, "video", listener) { true }
        player.item("next")
        advance()
        assertTrue(player.keys.isEmpty())
    }

    @Test fun pausedOrAmbiguousSessionsNeverFallBackToReceiver() {
        val player = Player("video")
        receiver("video", "Receiver")
        shadowOf(audio).setIsMusicActive(true)
        player.state(PlaybackState.STATE_PAUSED)
        QuizMediaPause.request(app, "video", listener) { true }
        player.state(PlaybackState.STATE_PLAYING)
        val other = Player("video")
        QuizMediaPause.request(app, "video", listener) { true }
        advance()
        assertTrue(player.transport.isEmpty() && other.transport.isEmpty())
        assertTrue(broadcasts().isEmpty())
    }

    @Test fun legacyPauseIsExplicitAndRequiresActiveAudioAndAStillValidTarget() {
        receiver("video", "Receiver")
        QuizMediaPause.request(app, "video", null) { true }
        assertTrue(broadcasts().isEmpty())
        shadowOf(audio).setIsMusicActive(true)
        QuizMediaPause.request(app, "video", null) { false }
        assertTrue(broadcasts().isEmpty())
        QuizMediaPause.request(app, "video", null) { true }
        val sent = broadcasts()
        assertEquals(2, sent.size)
        assertTrue(sent.all { it.component == ComponentName("video", "Receiver") && it.`package` == "video" &&
            it.flags and Intent.FLAG_EXCLUDE_STOPPED_PACKAGES != 0 })
        @Suppress("DEPRECATION")
        val keys = sent.map { it.getParcelableExtra<KeyEvent>(Intent.EXTRA_KEY_EVENT)!! }
        assertEquals(listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP), keys.map { it.action })
        assertTrue(keys.all { it.keyCode == KeyEvent.KEYCODE_MEDIA_PAUSE })
        assertTrue(shadowOf(audio).dispatchedMediaKeyEvents.isEmpty())
    }

    @Test fun noReceiverOrAmbiguousRecipientsNeverGetAKey() {
        shadowOf(audio).setIsMusicActive(true)
        QuizMediaPause.request(app, "video", null) { true }
        receiver("video", "First")
        receiver("video", "Second")
        QuizMediaPause.request(app, "video", null) { true }
        advance()
        assertTrue(broadcasts().isEmpty())
    }

    private fun advance() = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
    private fun broadcasts() = shadowOf(app).broadcastIntents.filter { it.action == Intent.ACTION_MEDIA_BUTTON }
    private fun receiver(pkg: String, name: String) {
        @Suppress("DEPRECATION")
        shadowOf(app.packageManager).addResolveInfoForIntent(
            Intent(Intent.ACTION_MEDIA_BUTTON).setPackage(pkg), ResolveInfo().apply {
                activityInfo = ActivityInfo().apply {
                    packageName = pkg
                    this.name = name
                    exported = true
                    enabled = true
                    applicationInfo = ApplicationInfo().apply { packageName = pkg }
                }
            })
    }

    @Implements(MediaController::class)
    class Controller : ShadowMediaController() {
        val keys = mutableListOf<KeyEvent>()
        @Implementation fun dispatchMediaButtonEvent(event: KeyEvent): Boolean { keys += event; return true }
    }

    @Implements(MediaController.TransportControls::class)
    class Controls {
        val calls = mutableListOf<String>()
        @Implementation fun pause() { calls += "pause" }
        @Implementation fun play() { calls += "play" }
    }

    private inner class Player(pkg: String) {
        private val session = MediaSession(app, pkg).also(sessions::add)
        private val ctrl = MediaController(app, session.sessionToken)
        val transport get() = Shadow.extract<Controls>(ctrl.transportControls).calls
        val keys get() = Shadow.extract<Controller>(ctrl).keys
        init {
            shadowOf(ctrl).setPackageName(pkg)
            state(PlaybackState.STATE_PLAYING)
            item("original")
            shadowOf(manager).addController(ctrl)
        }
        fun state(state: Int) = shadowOf(ctrl).setPlaybackState(PlaybackState.Builder().setState(state, 0, 1f).setActions(0).build())
        fun item(id: String) = shadowOf(ctrl).setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_MEDIA_ID, id).build())
    }
}
