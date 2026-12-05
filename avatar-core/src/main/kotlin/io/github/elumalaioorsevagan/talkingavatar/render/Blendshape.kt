package io.github.elumalaioorsevagan.talkingavatar.render

/**
 * Canonical facial blendshapes: the 52 ARKit names. [arkitName] is the exact ARKit string
 * (for example `jawOpen`), which model descriptors map to the model's real morph-target names.
 */
public enum class Blendshape {
    EyeBlinkLeft, EyeLookDownLeft, EyeLookInLeft, EyeLookOutLeft, EyeLookUpLeft, EyeSquintLeft, EyeWideLeft,
    EyeBlinkRight, EyeLookDownRight, EyeLookInRight, EyeLookOutRight, EyeLookUpRight, EyeSquintRight, EyeWideRight,
    JawForward, JawLeft, JawRight, JawOpen,
    MouthClose, MouthFunnel, MouthPucker, MouthLeft, MouthRight,
    MouthSmileLeft, MouthSmileRight, MouthFrownLeft, MouthFrownRight, MouthDimpleLeft, MouthDimpleRight,
    MouthStretchLeft, MouthStretchRight, MouthRollLower, MouthRollUpper, MouthShrugLower, MouthShrugUpper,
    MouthPressLeft, MouthPressRight, MouthLowerDownLeft, MouthLowerDownRight, MouthUpperUpLeft, MouthUpperUpRight,
    BrowDownLeft, BrowDownRight, BrowInnerUp, BrowOuterUpLeft, BrowOuterUpRight,
    CheekPuff, CheekSquintLeft, CheekSquintRight, NoseSneerLeft, NoseSneerRight,
    TongueOut;

    public val arkitName: String = name.replaceFirstChar { it.lowercaseChar() }

    public companion object {
        private val byArkit = entries.associateBy { it.arkitName }

        /** Looks up an ARKit name such as `jawOpen`. */
        public fun fromArkitName(name: String): Blendshape? = byArkit[name]
    }
}

/** Canonical joints that renderers may rotate. */
public enum class AvatarJoint(public val key: String) {
    Head("head"), Neck("neck"), Chest("chest"), LeftEye("leftEye"), RightEye("rightEye");

    public companion object {
        public fun fromKey(key: String): AvatarJoint? = entries.firstOrNull { it.key == key }
    }
}
