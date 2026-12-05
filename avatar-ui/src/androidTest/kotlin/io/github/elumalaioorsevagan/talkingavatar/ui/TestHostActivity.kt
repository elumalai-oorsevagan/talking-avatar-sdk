package io.github.elumalaioorsevagan.talkingavatar.ui

import android.os.Bundle
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import io.github.elumalaioorsevagan.talkingavatar.TalkingAvatar

class TestHostActivity : ComponentActivity() {
    lateinit var avatar: FloatingAvatarView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(FrameLayout(this))
        avatar = TalkingAvatar.initialize(this).attachTo(this)
        avatar.applySystemInsets = false
    }
}
