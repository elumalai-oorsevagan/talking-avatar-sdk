package com.example.consumer

import android.app.Application
import io.github.elumalaioorsevagan.talkingavatar.AvatarConfig
import io.github.elumalaioorsevagan.talkingavatar.TalkingAvatar
import io.github.elumalaioorsevagan.talkingavatar.audio.AudioTrackPlaybackEngine
import io.github.elumalaioorsevagan.talkingavatar.render.AvatarModelSource
import io.github.elumalaioorsevagan.talkingavatar.renderer.filament.FilamentRenderer

/** Integration exactly as documented in SDK_INTEGRATION.md. */
class ConsumerApp : Application() {
    override fun onCreate() {
        super.onCreate()
        TalkingAvatar.initialize(
            this,
            AvatarConfig(
                rendererFactory = FilamentRenderer.Factory(),
                model = AvatarModelSource.Asset("avatars/testhead/testhead.avatar.json"),
                playbackEngineFactory = AudioTrackPlaybackEngine.Factory(),
            ),
        )
    }
}
