package io.github.elumalaioorsevagan.talkingavatar

/** Errors reported through [AvatarEvent.Error] and [AvatarEventListener.onError]. */
public sealed class AvatarError(public val message: String, public val cause: Throwable? = null) {
    public class RendererInitFailed(message: String, cause: Throwable? = null) : AvatarError(message, cause)
    public class UnsupportedDevice(message: String) : AvatarError(message)
    public class ModelNotFound(message: String, cause: Throwable? = null) : AvatarError(message, cause)
    public class ModelInvalid(message: String, cause: Throwable? = null) : AvatarError(message, cause)
    public class AudioDecodeFailed(message: String, cause: Throwable? = null) : AvatarError(message, cause)
    public class AudioPlaybackFailed(message: String, cause: Throwable? = null) : AvatarError(message, cause)
    public class AudioFocusLost(message: String) : AvatarError(message)
    public class ProviderFailed(message: String, cause: Throwable? = null) : AvatarError(message, cause)
    public class NetworkError(message: String, cause: Throwable? = null) : AvatarError(message, cause)
    public class InvalidVisemeData(message: String) : AvatarError(message)
    public class InvalidState(message: String) : AvatarError(message)

    override fun toString(): String = "${this::class.simpleName}(message=$message, cause=$cause)"
}
