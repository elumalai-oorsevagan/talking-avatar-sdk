package io.github.elumalaioorsevagan.talkingavatar.sample

import android.content.Context
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView

/** Small view helpers shared by the sample screens (plain Views, no extra dependencies). */
internal fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

internal fun Context.section(title: String): TextView = TextView(this).apply {
    text = title
    textSize = 15f
    setTypeface(typeface, Typeface.BOLD)
    setPadding(0, dp(14), 0, dp(4))
}

internal fun Context.buttonRow(vararg buttons: Pair<String, () -> Unit>): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.HORIZONTAL
    buttons.forEach { (label, action) ->
        addView(Button(this@buttonRow).apply {
            text = label
            isAllCaps = false
            setOnClickListener { action() }
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    }
}

/** A labelled 0..1 slider; returns the view and a reader. */
internal fun Context.valueSlider(label: String, initial: Float): Pair<View, () -> Float> {
    val box = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    box.addView(TextView(this).apply { text = label; textSize = 11f; typeface = Typeface.MONOSPACE }, LinearLayout.LayoutParams(dp(130), ViewGroup.LayoutParams.WRAP_CONTENT))
    val bar = SeekBar(this).apply { max = 100; progress = (initial * 100).toInt() }
    box.addView(bar, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    return box to { bar.progress / 100f }
}
