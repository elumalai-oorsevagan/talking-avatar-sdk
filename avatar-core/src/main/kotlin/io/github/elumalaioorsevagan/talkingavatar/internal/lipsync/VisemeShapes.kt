package io.github.elumalaioorsevagan.talkingavatar.internal.lipsync

import io.github.elumalaioorsevagan.talkingavatar.render.Blendshape
import io.github.elumalaioorsevagan.talkingavatar.render.Blendshape.JawOpen
import io.github.elumalaioorsevagan.talkingavatar.render.Blendshape.MouthClose
import io.github.elumalaioorsevagan.talkingavatar.render.Blendshape.MouthFunnel
import io.github.elumalaioorsevagan.talkingavatar.render.Blendshape.MouthLowerDownLeft
import io.github.elumalaioorsevagan.talkingavatar.render.Blendshape.MouthLowerDownRight
import io.github.elumalaioorsevagan.talkingavatar.render.Blendshape.MouthPressLeft
import io.github.elumalaioorsevagan.talkingavatar.render.Blendshape.MouthPressRight
import io.github.elumalaioorsevagan.talkingavatar.render.Blendshape.MouthPucker
import io.github.elumalaioorsevagan.talkingavatar.render.Blendshape.MouthRollLower
import io.github.elumalaioorsevagan.talkingavatar.render.Blendshape.MouthRollUpper
import io.github.elumalaioorsevagan.talkingavatar.render.Blendshape.MouthSmileLeft
import io.github.elumalaioorsevagan.talkingavatar.render.Blendshape.MouthSmileRight
import io.github.elumalaioorsevagan.talkingavatar.render.Blendshape.MouthStretchLeft
import io.github.elumalaioorsevagan.talkingavatar.render.Blendshape.MouthStretchRight
import io.github.elumalaioorsevagan.talkingavatar.render.Blendshape.MouthUpperUpLeft
import io.github.elumalaioorsevagan.talkingavatar.render.Blendshape.MouthUpperUpRight
import io.github.elumalaioorsevagan.talkingavatar.render.Blendshape.TongueOut
import io.github.elumalaioorsevagan.talkingavatar.speech.Viseme

/**
 * Default viseme → ARKit blendshape poses (LLD §4.2). Each row is a full weight vector indexed by
 * [Blendshape.ordinal]. Values are reasoned defaults for a typical ARKit rig, not tuned per model.
 */
internal object VisemeShapes {
    private val COUNT = Blendshape.entries.size

    private fun pose(vararg pairs: Pair<Blendshape, Float>): FloatArray =
        FloatArray(COUNT).also { a -> pairs.forEach { (s, w) -> a[s.ordinal] = w } }

    private fun both(l: Blendshape, r: Blendshape, w: Float) = arrayOf(l to w, r to w)

    /** Indexed by [Viseme.ordinal]. */
    val POSES: Array<FloatArray> = Array(Viseme.entries.size) { i ->
        when (Viseme.entries[i]) {
            Viseme.SIL -> pose()
            Viseme.PP -> pose(*both(MouthPressLeft, MouthPressRight, 0.6f), MouthRollLower to 0.3f, MouthRollUpper to 0.2f, MouthClose to 0.05f, JawOpen to 0.03f)
            Viseme.FF -> pose(MouthRollLower to 0.6f, *both(MouthUpperUpLeft, MouthUpperUpRight, 0.3f), JawOpen to 0.1f)
            Viseme.TH -> pose(JawOpen to 0.2f, TongueOut to 0.3f, *both(MouthStretchLeft, MouthStretchRight, 0.1f))
            Viseme.DD -> pose(JawOpen to 0.25f, *both(MouthStretchLeft, MouthStretchRight, 0.15f))
            Viseme.KK -> pose(JawOpen to 0.3f, *both(MouthStretchLeft, MouthStretchRight, 0.1f))
            Viseme.CH -> pose(JawOpen to 0.2f, MouthFunnel to 0.5f, MouthPucker to 0.2f)
            Viseme.SS -> pose(JawOpen to 0.1f, *both(MouthStretchLeft, MouthStretchRight, 0.4f), *both(MouthSmileLeft, MouthSmileRight, 0.1f))
            Viseme.NN -> pose(JawOpen to 0.15f, *both(MouthStretchLeft, MouthStretchRight, 0.1f))
            Viseme.RR -> pose(JawOpen to 0.2f, MouthFunnel to 0.3f, MouthPucker to 0.3f)
            Viseme.AA -> pose(JawOpen to 0.65f, *both(MouthStretchLeft, MouthStretchRight, 0.2f), *both(MouthLowerDownLeft, MouthLowerDownRight, 0.2f))
            Viseme.E -> pose(JawOpen to 0.3f, *both(MouthStretchLeft, MouthStretchRight, 0.5f), *both(MouthSmileLeft, MouthSmileRight, 0.2f))
            Viseme.IH -> pose(JawOpen to 0.2f, *both(MouthStretchLeft, MouthStretchRight, 0.35f), *both(MouthSmileLeft, MouthSmileRight, 0.15f))
            Viseme.OH -> pose(JawOpen to 0.45f, MouthFunnel to 0.6f)
            Viseme.OU -> pose(JawOpen to 0.2f, MouthPucker to 0.8f, MouthFunnel to 0.2f)
        }
    }

    /** Visemes that need the lips to close or touch; they get a shorter coarticulation window. */
    fun isClosure(v: Viseme): Boolean = v == Viseme.PP || v == Viseme.FF

    /**
     * Shapes lip sync owns while speaking: every mouth/jaw/tongue shape. Expressions keep their own
     * (capped) contribution on these only while lip sync is inactive.
     */
    val OWNED: IntArray = Blendshape.entries
        .filter { it.name.startsWith("Mouth") || it.name.startsWith("Jaw") || it == TongueOut }
        .map { it.ordinal }
        .toIntArray()
}
