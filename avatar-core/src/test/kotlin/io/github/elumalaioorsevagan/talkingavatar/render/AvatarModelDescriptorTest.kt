package io.github.elumalaioorsevagan.talkingavatar.render

import org.junit.Assert.assertEquals
import org.junit.Test

class AvatarModelDescriptorTest {
    private val json = """
        {"name":"T","model":"t.glb","license":"x",
         "blendshapes":{"jawOpen":"Mouth_Open","eyeBlinkLeft":"Blink_L","notAShape":"N"},
         "joints":{"head":"Head","tail":"Tail"},
         "framing":{"head":{"target":[0,0.17,0],"distance":0.5},"bust":{"target":[0,0.1,0],"distance":0.8,"fov":35}}}
    """

    @Test fun parses() {
        val d = AvatarModelDescriptor.parse(json)
        assertEquals("Mouth_Open", d.blendshapes[Blendshape.JawOpen])
        assertEquals("Blink_L", d.blendshapes[Blendshape.EyeBlinkLeft])
        assertEquals("Head", d.joints[AvatarJoint.Head])
        assertEquals(listOf("blendshapes.notAShape", "joints.tail"), d.unknownKeys)
        assertEquals(30f, d.framing.getValue("head").fovDegrees)
    }

    @Test fun `framing by size`() {
        val d = AvatarModelDescriptor.parse(json)
        assertEquals(0.5f, d.framingFor(80, 80).distance)
        assertEquals(0.5f, d.framingFor(120, 120).distance)
        assertEquals(0.8f, d.framingFor(220, 220).distance)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `head framing required`() {
        AvatarModelDescriptor.parse("""{"name":"T","model":"t.glb","framing":{}}""")
    }

    @Test fun `arkit names round trip`() {
        assertEquals(52, Blendshape.entries.size)
        assertEquals("jawOpen", Blendshape.JawOpen.arkitName)
        assertEquals(Blendshape.MouthSmileLeft, Blendshape.fromArkitName("mouthSmileLeft"))
    }

    @Test fun `pose clamps weights`() {
        val p = AvatarPose()
        p[Blendshape.JawOpen] = 2f
        assertEquals(1f, p[Blendshape.JawOpen])
    }

    @Test fun `gesture clips parse and unknown gestures are reported`() {
        val d = AvatarModelDescriptor.parse(
            """{"name":"T","model":"t.glb","framing":{"head":{"target":[0,0,0],"distance":0.5}},
               "clips":{"wave":"Wave","greeting":"Wave","headShake":"Shake","moonwalk":"MJ"}}""",
        )
        assertEquals("Wave", d.clips[io.github.elumalaioorsevagan.talkingavatar.AvatarGesture.Wave])
        assertEquals("Wave", d.clips[io.github.elumalaioorsevagan.talkingavatar.AvatarGesture.Greeting])
        assertEquals("Shake", d.clips[io.github.elumalaioorsevagan.talkingavatar.AvatarGesture.HeadShake])
        assertEquals(listOf("clips.moonwalk"), d.unknownKeys)
    }

    @Test fun `parses appearance slots`() {
        val d = AvatarModelDescriptor.parse("""
            {"name":"T","model":"t.glb","framing":{"head":{"target":[0,0,0],"distance":0.5}},
             "appearance":{"colors":{"skin":["Skin"],"hair":["Hair","Brows"]},
                           "shapes":{"faceWidth":"Face_Wide"},
                           "options":{"hairStyle":{"default":"bun","variants":{"short":["H1"],"bun":["H2"],"none":[]}}}}}
        """)
        assertEquals(listOf("Hair", "Brows"), d.appearance.colors["hair"])
        assertEquals("Face_Wide", d.appearance.shapes["faceWidth"])
        val hair = d.appearance.options.getValue("hairStyle")
        assertEquals("bun", hair.default)
        assertEquals(setOf("short", "bun", "none"), hair.variants.keys)
        assertEquals(emptyList<String>(), hair.variants["none"])
    }

    @Test fun `appearance is optional and defaults to empty`() {
        assertEquals(AppearanceSlots(), AvatarModelDescriptor.parse(json).appearance)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `option default must be a variant`() {
        AvatarModelDescriptor.parse("""
            {"name":"T","model":"t.glb","framing":{"head":{"target":[0,0,0],"distance":0.5}},
             "appearance":{"options":{"hair":{"default":"long","variants":{"short":["H1"]}}}}}
        """)
    }
}
