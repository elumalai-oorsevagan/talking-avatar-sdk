package io.github.elumalaioorsevagan.talkingavatar.internal

import io.github.elumalaioorsevagan.talkingavatar.ActiveGesture
import io.github.elumalaioorsevagan.talkingavatar.AvatarGesture

/** Priority arbitration for gestures: a request wins if its priority >= the active one. */
internal class GestureArbiter {

    sealed interface Decision {
        data object Rejected : Decision
        data class Started(val gesture: ActiveGesture, val replaced: ActiveGesture?) : Decision
    }

    var active: ActiveGesture? = null
        private set

    fun request(gesture: AvatarGesture, priority: Int, nowMs: Long): Decision {
        val current = active
        if (current != null && priority < current.priority) return Decision.Rejected
        val next = ActiveGesture(gesture, priority, nowMs)
        active = next
        return Decision.Started(next, current)
    }

    /** Ends [gesture] if it's still the active one; returns it, or null if it was already replaced. */
    fun finish(gesture: ActiveGesture): ActiveGesture? {
        if (active !== gesture) return null
        active = null
        return gesture
    }

    fun clear(): ActiveGesture? = active.also { active = null }
}
