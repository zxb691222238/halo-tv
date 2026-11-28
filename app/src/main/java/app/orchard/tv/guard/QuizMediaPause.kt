package app.orchard.tv.guard

import android.annotation.TargetApi
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent

private const val TAG = "HaloQuizPause"

/** A quiz can request a pause from the app it interrupted. It never owns or resumes playback. */
internal object QuizMediaPause {
    fun request(context: Context, targetPackage: String, listener: ComponentName?, stillTarget: () -> Boolean) {
        if (targetPackage.isBlank() || targetPackage == context.packageName) return
        val app = context.applicationContext
        runCatching {
            if (!stillTarget()) return
            if (Build.VERSION.SDK_INT >= 21 && listener != null &&
                SessionPause.request(app, targetPackage, listener, stillTarget)) return

            // A legacy player can expose a dedicated media-button receiver instead of a session.
            // Audio activity is only a gate; it is never used to choose the recipient.
            val audio = app.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            if (!audio.isMusicActive) {
                Log.i(TAG, "legacy: no active audio")
                return
            }
            val intent = Intent(Intent.ACTION_MEDIA_BUTTON).setPackage(targetPackage)
                .addFlags(Intent.FLAG_EXCLUDE_STOPPED_PACKAGES)
            val receiver = app.packageManager.queryBroadcastReceivers(intent, 0)
                .mapNotNull { it.activityInfo }
                .filter { it.packageName == targetPackage && it.enabled && it.exported &&
                    (it.permission == null || app.packageManager.checkPermission(it.permission, app.packageName) == PackageManager.PERMISSION_GRANTED) }
                .singleOrNull()
            if (receiver == null) {
                Log.i(TAG, "legacy: no unique accessible media receiver")
                return
            }
            if (!stillTarget()) return
            intent.component = ComponentName(targetPackage, receiver.name)
            sendPauseKeys { key -> app.sendBroadcast(Intent(intent).putExtra(Intent.EXTRA_KEY_EVENT, key)) }
            Log.i(TAG, "legacy: targeted pause sent; playback unobserved")
        }.onFailure { Log.i(TAG, "request unavailable: ${it.javaClass.simpleName}") }
    }
}

private inline fun sendPauseKeys(send: (KeyEvent) -> Unit) {
    val down = SystemClock.uptimeMillis()
    send(KeyEvent(down, down, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PAUSE, 0))
    send(KeyEvent(down, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PAUSE, 0))
}

/** Kept outside QuizMediaPause so Dalvik on Android 4.x never loads the session API. */
@TargetApi(21)
private object SessionPause {
    fun request(context: Context, pkg: String, listener: ComponentName, stillTarget: () -> Boolean): Boolean {
        val manager = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager ?: return false
        val sessions = runCatching { manager.getActiveSessions(listener) }.getOrNull() ?: return false
        val matching = sessions.filter { it.packageName == pkg }
        if (matching.isEmpty()) return false
        // A known paused, stopped, or ambiguous target must not fall through to a broadcast.
        val player = matching.singleOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            // A foreground video can finish buffering just after the quiz covers it. A dedicated
            // pause is safe during buffering, but only when this package has a single session.
            ?: matching.singleOrNull()?.takeIf { it.playbackState?.state == PlaybackState.STATE_BUFFERING }
        if (player == null) {
            Log.i(TAG, "session: no unambiguous playing or buffering target")
            return true
        }
        if (!stillTarget()) return true
        val item = player.metadata?.getString(MediaMetadata.METADATA_KEY_MEDIA_ID)
        val queue = player.playbackState?.activeQueueItemId
        runCatching { player.transportControls.pause() }
        // Some adapters accept a transport command without acting on it (or publish no actions).
        // Recheck the same active session/track once, and send only the idempotent PAUSE key.
        Handler(Looper.getMainLooper()).postDelayed({
            runCatching {
                if (!stillTarget()) return@runCatching
                val present = manager.getActiveSessions(listener).filter { it.packageName == pkg }
                val same = present.firstOrNull { it.sessionToken == player.sessionToken }
                if (same?.playbackState?.state == PlaybackState.STATE_PAUSED) {
                    Log.i(TAG, "session: paused after transport request")
                    return@runCatching
                }
                val active = present.singleOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
                if (active == null || active.sessionToken != player.sessionToken || active.playbackState?.activeQueueItemId != queue ||
                    active.metadata?.getString(MediaMetadata.METADATA_KEY_MEDIA_ID) != item) {
                    Log.i(TAG, "session: no matching playing item at recheck")
                    return@runCatching
                }
                var sent = true
                sendPauseKeys { if (!active.dispatchMediaButtonEvent(it)) sent = false }
                Log.i(TAG, "session: still playing; pause key dispatched=$sent")
            }.onFailure { Log.i(TAG, "session: recheck unavailable: ${it.javaClass.simpleName}") }
        }, 500L)
        return true
    }
}
