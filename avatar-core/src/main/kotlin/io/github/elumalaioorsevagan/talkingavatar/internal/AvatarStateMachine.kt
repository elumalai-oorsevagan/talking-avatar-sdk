package io.github.elumalaioorsevagan.talkingavatar.internal

import io.github.elumalaioorsevagan.talkingavatar.AvatarState

/**
 * Pure state bookkeeping. [base] is the persistent state; [visible] is what the avatar shows
 * (the base state, a timed reaction overlay, or the transient Stopped state).
 */
internal class AvatarStateMachine(initial: AvatarState = AvatarState.Idle) {

    data class Change(
        val fromVisible: AvatarState,
        val toVisible: AvatarState,
        val fromBase: AvatarState,
        val toBase: AvatarState,
    ) {
        val visibleChanged: Boolean get() = fromVisible != toVisible
        val baseChanged: Boolean get() = fromBase != toBase
    }

    init {
        require(initial.isBase) { "Initial state must be a base state" }
    }

    var base: AvatarState = initial
        private set
    var visible: AvatarState = initial
        private set

    /** Sets a base state; also replaces any reaction or Stopped overlay. */
    fun setBase(state: AvatarState): Change? {
        require(state.isBase) { "$state is not a base state" }
        return apply(newVisible = state, newBase = state)
    }

    /** Shows a timed reaction on top of the base state. */
    fun showReaction(state: AvatarState): Change? {
        require(state.isReaction) { "$state is not a reaction state" }
        return apply(newVisible = state, newBase = base)
    }

    /** Ends a reaction overlay (no-op if none is showing). */
    fun endReaction(): Change? =
        if (visible.isReaction) apply(newVisible = base, newBase = base) else null

    /** Shows the transient Stopped state; the base becomes Idle. */
    fun showStopped(): Change? = apply(newVisible = AvatarState.Stopped, newBase = AvatarState.Idle)

    /** Leaves Stopped for the base state. */
    fun settleStopped(): Change? =
        if (visible == AvatarState.Stopped) apply(newVisible = base, newBase = base) else null

    private fun apply(newVisible: AvatarState, newBase: AvatarState): Change? {
        val change = Change(visible, newVisible, base, newBase)
        if (!change.visibleChanged && !change.baseChanged) return null
        visible = newVisible
        base = newBase
        return change
    }
}
