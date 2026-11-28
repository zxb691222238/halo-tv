package app.orchard.tv.lite

import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.os.Build

/** The external task actually covered by this quiz, valid only in this process and this round. */
internal data class LiteQuizOrigin(val activity: ComponentName, val taskId: Int?) {
    fun canReveal(context: Context): Boolean {
        if (taskId == null) return LiteHomeGuard.coveredByQuiz(context, activity)
        val tasks = runningTasks(context, 2)
        return tasks.firstOrNull()?.topActivity?.packageName == context.packageName &&
            tasks.getOrNull(1)?.let { it.id == taskId && it.topActivity == activity } == true
    }

    companion object {
        @Suppress("DEPRECATION")
        private fun runningTasks(context: Context, count: Int): List<ActivityManager.RunningTaskInfo> =
            runCatching { (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getRunningTasks(count) }.getOrNull().orEmpty()

        fun current(context: Context, allowed: Set<String>): LiteQuizOrigin? {
            val origin = if (Build.VERSION.SDK_INT < 21) {
                val front = runningTasks(context, 1).firstOrNull() ?: return null
                LiteQuizOrigin(front.topActivity ?: return null, front.id)
            } else {
                val window = LiteHomeGuard.quizWindow() ?: return null
                // Ignore toasts, dialogs, keyboards and vendor windows without a known activity.
                if (window.packageName !in allowed || runCatching { context.packageManager.getActivityInfo(window, 0) }.getOrNull() == null) return null
                LiteQuizOrigin(window, null)
            }
            return origin.takeIf { it.activity.packageName != context.packageName && it.activity.packageName in allowed }
        }
    }
}
