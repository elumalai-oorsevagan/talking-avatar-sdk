package io.github.elumalaioorsevagan.talkingavatar

/** Events emitted on [AvatarManager.events], on the main thread. */
public sealed interface AvatarEvent {
    /** Renderer and model are ready. Emitted once a renderer exists (Phase 4). */
    public data object Initialized : AvatarEvent
    public data class StateChanged(val from: AvatarState, val to: AvatarState) : AvatarEvent
    public data class EmotionChanged(val emotion: EmotionState) : AvatarEvent
    public data class SpeakingStarted(val speechId: String) : AvatarEvent
    public data class SpeakingCompleted(val speechId: String, val interrupted: Boolean) : AvatarEvent
    public data object ListeningStarted : AvatarEvent
    public data object ListeningStopped : AvatarEvent
    public data class GestureStarted(val gesture: AvatarGesture) : AvatarEvent
    public data class GestureEnded(val gesture: AvatarGesture, val interrupted: Boolean) : AvatarEvent
    public data object Clicked : AvatarEvent
    public data class ExpandedChanged(val expanded: Boolean) : AvatarEvent

    /** A model switched with [AvatarManager.setAvatar] is loaded and showing. */
    public data class AvatarChanged(val model: io.github.elumalaioorsevagan.talkingavatar.render.ModelInfo) : AvatarEvent
    public data class Error(val error: AvatarError) : AvatarEvent
}
