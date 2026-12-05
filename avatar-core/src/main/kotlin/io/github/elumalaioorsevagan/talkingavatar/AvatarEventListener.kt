package io.github.elumalaioorsevagan.talkingavatar

/**
 * Listener alternative to [AvatarManager.events]. All methods have no-op defaults (Java friendly)
 * and are called on the main thread.
 */
public interface AvatarEventListener {
    public fun onAvatarInitialized() {}
    public fun onStateChanged(state: AvatarState) {}
    public fun onEmotionChanged(emotion: EmotionState) {}
    public fun onSpeakingStarted(speechId: String) {}
    public fun onSpeakingCompleted(speechId: String, interrupted: Boolean) {}
    public fun onListeningStarted() {}
    public fun onListeningStopped() {}
    public fun onGestureStarted(gesture: AvatarGesture) {}
    public fun onGestureEnded(gesture: AvatarGesture, interrupted: Boolean) {}
    public fun onAvatarClicked() {}
    public fun onExpandedChanged(expanded: Boolean) {}
    public fun onAvatarChanged(model: io.github.elumalaioorsevagan.talkingavatar.render.ModelInfo) {}
    public fun onError(error: AvatarError) {}
}
