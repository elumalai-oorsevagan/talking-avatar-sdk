package io.github.elumalaioorsevagan.talkingavatar

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import io.github.elumalaioorsevagan.talkingavatar.internal.DefaultAvatarManager
import kotlinx.coroutines.Dispatchers

/** SDK entry point. */
public object TalkingAvatar {

    @Volatile
    private var instance: DefaultAvatarManager? = null

    /**
     * Returns the process-wide [AvatarManager], creating it on first call.
     * Calling again while a manager is alive returns that manager (and logs a warning if
     * [config] differs). After [AvatarManager.destroy], a new manager is created.
     *
     * Only `context.applicationContext` is kept.
     */
    @JvmStatic
    @JvmOverloads
    public fun initialize(context: Context, config: AvatarConfig = AvatarConfig()): AvatarManager = synchronized(this) {
        instance?.takeUnless { it.isDestroyed }?.let { existing ->
            if (existing.config != config) {
                existing.config.logger.log(
                    AvatarLogger.Level.Warn,
                    "TalkingAvatar.initialize called again with a different config; returning the existing manager. " +
                        "Call destroy() first to apply a new config.",
                    null,
                )
            }
            return existing
        }
        val appContext = context.applicationContext
        DefaultAvatarManager(
            config = config,
            mainDispatcher = Dispatchers.Main.immediate,
            ioDispatcher = Dispatchers.IO,
            clockMs = SystemClock::uptimeMillis,
            playbackEngineFactory = { config.playbackEngineFactory?.create(appContext) },
            rendererFactory = { model -> config.rendererFactory?.create(appContext, model, config.logger) },
            streamSessionFactory = { config.streamProvider?.createSession(appContext) },
            reducedMotion = {
                config.respectReducedMotion &&
                    Settings.Global.getFloat(appContext.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
            },
            onDestroyed = { destroyed ->
                synchronized(this) { if (instance === destroyed) instance = null }
                AppLifecycle.unbind(destroyed)
            },
        ).also {
            instance = it
            AppLifecycle.bind(it)
        }
    }

    /** Forwards process foreground/background to the manager for [AvatarConfig.backgroundBehavior]. */
    private object AppLifecycle {
        private val main = Handler(Looper.getMainLooper())
        private var observer: DefaultLifecycleObserver? = null

        fun bind(manager: DefaultAvatarManager) = onMain {
            unbindCurrent()
            val o = object : DefaultLifecycleObserver {
                override fun onStop(owner: LifecycleOwner) = manager.onAppBackgrounded()
                override fun onStart(owner: LifecycleOwner) = manager.onAppForegrounded()
            }
            observer = o
            ProcessLifecycleOwner.get().lifecycle.addObserver(o)
        }

        fun unbind(@Suppress("UNUSED_PARAMETER") manager: DefaultAvatarManager) = onMain { unbindCurrent() }

        private fun unbindCurrent() {
            observer?.let { ProcessLifecycleOwner.get().lifecycle.removeObserver(it) }
            observer = null
        }

        private fun onMain(block: () -> Unit) {
            if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post(block)
        }
    }

    @JvmStatic
    public val isInitialized: Boolean get() = instance?.isDestroyed == false

    /** The live manager, or `null` if not initialized or destroyed. */
    @JvmStatic
    public fun getOrNull(): AvatarManager? = instance?.takeUnless { it.isDestroyed }
}
