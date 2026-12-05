package io.github.elumalaioorsevagan.talkingavatar.render

import android.content.Context
import android.view.View
import io.github.elumalaioorsevagan.talkingavatar.AvatarError
import kotlinx.coroutines.flow.StateFlow

/** State of a cloud-rendered avatar stream (for example Unreal Pixel Streaming over WebRTC). */
public sealed interface StreamState {
    public data object Idle : StreamState
    /** [message] is a short user-facing progress text from the backend, if any. */
    public data class Connecting(val message: String? = null) : StreamState
    public data object Live : StreamState
    public data class Failed(val error: AvatarError) : StreamState
    public data object Closed : StreamState
}

/**
 * Hybrid mode SPI: a remote, photoreal avatar shown while the floating avatar is expanded.
 * The SDK ships no implementation yet (it needs the backend); see TECHNICAL_DECISIONS TD-11.
 */
public interface AvatarStreamSession {
    public val state: StateFlow<StreamState>

    /** Video view for the stream (opaque). Valid until [release]. */
    public val view: View

    /** Starts connecting. Idempotent while connecting or live. */
    public fun connect()

    /** Ends the remote session (stops GPU cost on the server). Can be followed by [connect]. */
    public fun disconnect()

    public fun release()

    public fun interface Provider {
        public fun createSession(context: Context): AvatarStreamSession
    }
}

/**
 * When the hybrid stream connects and disconnects.
 * @property prewarmOnExpand connect as soon as the avatar expands (the on-device avatar is shown
 *   until the stream is live)
 * @property connectTimeoutMs give up and stay on-device if not live within this time
 * @property keepAliveAfterCollapseMs keep the session after collapsing, for quick re-expansion
 */
public data class StreamPolicy(
    val prewarmOnExpand: Boolean = true,
    val connectTimeoutMs: Long = 60_000,
    val keepAliveAfterCollapseMs: Long = 30_000,
)
