package io.github.elumalaioorsevagan.talkingavatar

/** Which avatar is on screen in hybrid mode. */
public enum class AvatarPresentation {
    /** The on-device renderer (or the 2D placeholder if there's no renderer). */
    OnDevice,

    /** The cloud-rendered stream (only while expanded and live). */
    Stream,
}
