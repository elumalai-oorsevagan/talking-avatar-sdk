package io.github.elumalaioorsevagan.talkingavatar.renderer.filament

import android.app.Activity
import android.os.Bundle
import android.widget.FrameLayout

/** Bare host for renderer surfaces in instrumented tests. */
class RendererHostActivity : Activity() {
    lateinit var root: FrameLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        root = FrameLayout(this)
        setContentView(root)
    }
}
