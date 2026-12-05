package io.github.elumalaioorsevagan.talkingavatar.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VisemeParsersTest {

    @Test fun `parses generic json with aliases and sorts`() {
        val r = VisemeParsers.parseJson(
            """[{"timeMs":300,"viseme":"OO"},{"timeMs":120,"viseme":"PP"},{"timeMs":200,"viseme":"ee","weight":0.5}]""",
        )
        assertEquals(listOf(120L, 200L, 300L), r.events.map { it.timeMs })
        assertEquals(listOf(Viseme.PP, Viseme.E, Viseme.OU), r.events.map { it.viseme })
        assertEquals(0.5f, r.events[1].weight)
        assertTrue(r.warnings.isEmpty())
    }

    @Test fun `unknown viseme becomes SIL with warning`() {
        val r = VisemeParsers.parseJson("""[{"timeMs":0,"viseme":"XYZ"}]""")
        assertEquals(Viseme.SIL, r.events.single().viseme)
        assertEquals(1, r.warnings.size)
    }

    @Test fun `negative times dropped and weights clamped`() {
        val r = VisemeParsers.normalize(
            listOf(VisemeEvent(-5, Viseme.AA), VisemeEvent(10, Viseme.OH, 3f)),
        )
        assertEquals(1, r.events.size)
        assertEquals(1f, r.events.single().weight)
        assertEquals(2, r.warnings.size)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `malformed json throws`() {
        VisemeParsers.parseJson("""{"timeMs":0}""")
    }

    @Test(expected = IllegalArgumentException::class)
    fun `missing fields throw`() {
        VisemeParsers.parseJson("""[{"time":0,"viseme":"PP"}]""")
    }

    @Test fun `azure ticks convert to ms and ids map`() {
        val r = VisemeParsers.fromAzure(listOf(500_000L to 0, 1_250_000L to 21, 2_000_000L to 18))
        assertEquals(listOf(50L, 125L, 200L), r.events.map { it.timeMs })
        assertEquals(listOf(Viseme.SIL, Viseme.PP, Viseme.FF), r.events.map { it.viseme })
    }

    @Test fun `polly speech marks keep only visemes`() {
        val marks = """
            {"time":0,"type":"word","start":0,"end":5,"value":"Hello"}
            {"time":6,"type":"viseme","value":"k"}
            {"time":125,"type":"viseme","value":"p"}
            {"time":300,"type":"viseme","value":"sil"}
        """.trimIndent()
        val r = VisemeParsers.fromPollySpeechMarks(marks)
        assertEquals(listOf(Viseme.KK, Viseme.PP, Viseme.SIL), r.events.map { it.viseme })
    }

    @Test fun `fromName handles oculus lowercase`() {
        assertEquals(Viseme.AA, Viseme.fromName("aa"))
        assertEquals(Viseme.SIL, Viseme.fromName(" sil "))
        assertEquals(null, Viseme.fromName("nope"))
    }
}
