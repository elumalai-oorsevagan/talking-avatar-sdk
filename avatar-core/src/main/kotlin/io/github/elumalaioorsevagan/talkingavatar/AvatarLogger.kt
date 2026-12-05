package io.github.elumalaioorsevagan.talkingavatar

import android.util.Log

/** Logging hook. The default is [None]; use [Logcat] while integrating. */
public fun interface AvatarLogger {
    public enum class Level { Debug, Info, Warn, Error }

    public fun log(level: Level, message: String, throwable: Throwable?)

    public companion object {
        public val None: AvatarLogger = AvatarLogger { _, _, _ -> }

        public val Logcat: AvatarLogger = AvatarLogger { level, message, t ->
            when (level) {
                Level.Debug -> Log.d(TAG, message, t)
                Level.Info -> Log.i(TAG, message, t)
                Level.Warn -> Log.w(TAG, message, t)
                Level.Error -> Log.e(TAG, message, t)
            }
        }

        private const val TAG = "TalkingAvatar"
    }
}
