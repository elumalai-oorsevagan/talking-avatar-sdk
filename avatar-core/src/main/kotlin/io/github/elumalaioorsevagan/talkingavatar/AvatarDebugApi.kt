package io.github.elumalaioorsevagan.talkingavatar

/** Marks debugging hooks that may change between releases. Opt in with `@OptIn(AvatarDebugApi::class)`. */
@RequiresOptIn(message = "Debug API: may change without notice.", level = RequiresOptIn.Level.WARNING)
@Retention(AnnotationRetention.BINARY)
@Target(AnnotationTarget.FUNCTION, AnnotationTarget.PROPERTY, AnnotationTarget.CLASS)
public annotation class AvatarDebugApi
