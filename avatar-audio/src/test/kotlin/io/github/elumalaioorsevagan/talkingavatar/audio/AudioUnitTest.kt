package io.github.elumalaioorsevagan.talkingavatar.audio

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class AudioUnitTest {

    // ---- PlaybackClock ----

    @Test fun `clock extrapolates timestamps while running and never goes backwards`() {
        val c = PlaybackClock(48_000)
        // Timestamp: frame 4800 presented at t=1s; now is 1.1 s → 4800 + 4800.
        assertEquals(9_600, c.update(1_100_000_000, 4_800, 1_000_000_000, 0, 100_000, running = true))
        // Stale/older timestamp must not move it back.
        assertEquals(9_600, c.update(1_105_000_000, 4_000, 1_000_000_000, 0, 100_000, running = true))
        assertEquals(200, c.framesToMs(9_600))
    }

    @Test fun `clock is clamped to written frames and does not extrapolate while paused`() {
        val c = PlaybackClock(10_000)
        assertEquals(500, c.update(2_000_000_000, 400, 1_000_000_000, 0, 500, running = true))
        val p = PlaybackClock(10_000)
        assertEquals(400, p.update(2_000_000_000, 400, 1_000_000_000, 0, 10_000, running = false))
    }

    @Test fun `clock falls back to the head position and unwraps 32-bit overflow`() {
        val c = PlaybackClock(48_000)
        assertEquals(1_000, c.update(0, -1, 0, 1_000, Long.MAX_VALUE, running = true))
        val nearMax = (0xFFFF_FFF0L).toInt() // unsigned 4294967280
        assertEquals(0xFFFF_FFF0L, c.update(0, -1, 0, nearMax, Long.MAX_VALUE, running = true))
        assertEquals(0x1_0000_0010L, c.update(0, -1, 0, 0x10, Long.MAX_VALUE, running = true))
    }

    // ---- LevelEnvelope ----

    private fun sine(rate: Int, ms: Int, amp: Float, channels: Int = 1): ShortArray {
        val frames = rate * ms / 1000
        return ShortArray(frames * channels) { i ->
            val f = i / channels
            (amp * 32767 * sin(2 * PI * 440 * f / rate)).toInt().toShort()
        }
    }

    @Test fun `envelope measures RMS per 10 ms window and indexes by position`() {
        val env = LevelEnvelope(16_000, 1)
        val loud = sine(16_000, 100, 0.5f)
        val silence = ShortArray(16_000 / 10)
        env.add(loud, loud.size)
        env.add(silence, silence.size)
        env.finish()
        assertEquals(20, env.windowCount)
        assertEquals(0.5f / kotlin.math.sqrt(2f), env.levelAt(50), 0.02f) // RMS of a sine = A/√2
        assertEquals(0f, env.levelAt(150), 1e-4f)
        assertEquals(0f, env.levelAt(5_000), 0f) // past the end
        assertEquals(0f, env.levelAt(-1), 0f)
    }

    @Test fun `envelope mixes stereo to mono and keeps a partial last window`() {
        val env = LevelEnvelope(8_000, 2)
        val stereo = sine(8_000, 25, 0.4f, channels = 2) // 2.5 windows
        env.add(stereo, stereo.size)
        env.finish()
        assertEquals(3, env.windowCount)
        assertTrue(env.levelAt(5) > 0.25f)
    }

    // ---- PCM ----

    @Test fun `bytes to shorts is little endian`() {
        val out = ShortArray(2)
        assertEquals(2, Pcm.bytesToShorts(byteArrayOf(0x01, 0x00, 0xFF.toByte(), 0x7F), 0, 4, out))
        assertArrayEquals(shortArrayOf(1, 32767), out)
    }

    @Test fun `float conversion clips`() {
        assertEquals(32767.toShort(), Pcm.floatToShort(2f))
        assertEquals((-32767).toShort(), Pcm.floatToShort(-2f))
        assertEquals(0.toShort(), Pcm.floatToShort(0f))
    }

    @Test fun `downmix averages channels`() {
        val s = shortArrayOf(100, 200, 300, -300, -300, 0)
        assertEquals(2, Pcm.downmixToMono(s, 6, 3))
        assertEquals(200.toShort(), s[0]); assertEquals((-200).toShort(), s[1])
    }

    @Test fun `framer carries partial frames across chunks`() = runBlocking {
        val framer = PcmFramer(channels = 2) // 4-byte frames
        val got = mutableListOf<Short>()
        val bytes = ByteArray(40) { (it / 2 + 1).toByte().let { v -> if (it % 2 == 0) v else 0 } } // 20 samples 1..20
        // Feed in awkward chunk sizes: 3, 5, 1, 7, 24.
        var off = 0
        for (n in listOf(3, 5, 1, 7, 24)) {
            framer.push(bytes.copyOfRange(off, off + n), n) { s, c -> for (i in 0 until c) got += s[i] }
            off += n
        }
        assertEquals((1..20).map { it.toShort() }, got)
    }
}
