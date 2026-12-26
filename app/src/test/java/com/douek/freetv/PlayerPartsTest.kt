package com.douek.freetv

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import com.douek.freetv.data.Health
import com.douek.freetv.data.HealthChecker
import com.douek.freetv.player.Leveler
import com.douek.freetv.player.SourcePlan
import com.douek.freetv.ui.indexOf
import com.douek.freetv.ui.initials
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

class PlayerPartsTest {
    @Test fun `one address that is forbidden is given up at once`() = assertFalse(SourcePlan(1).failed(definite = true))

    @Test fun `one address that timed out gets a second try`() {
        val plan = SourcePlan(1)
        assertTrue(plan.failed(definite = false))
        assertEquals(0, plan.source)
        assertFalse(plan.failed(definite = false))
    }

    @Test fun `every address is tried before any is repeated`() {
        val plan = SourcePlan(3)
        val tried = mutableListOf(0)
        assertTrue(plan.failed(true)); tried += plan.source
        assertTrue(plan.failed(false)); tried += plan.source
        assertTrue(plan.failed(false)); tried += plan.source
        assertEquals(listOf(0, 1, 2, 1), tried)
        assertTrue(plan.failed(false))
        assertFalse(plan.failed(false))
    }

    @Test fun `playing well forgives`() {
        val plan = SourcePlan(1)
        plan.failed(false)
        plan.settled()
        assertTrue(plan.failed(false))
    }

    @Test fun `only definite answers mark a channel`() {
        assertEquals(Health.BLOCKED, HealthChecker.healthOf(403))
        assertEquals(Health.OFFLINE, HealthChecker.healthOf(404))
        assertNull(HealthChecker.healthOf(429))
    }

    /** Plays a tone of the given peak through the leveler and returns the loudness that comes out, in dB. */
    private fun level(leveler: Leveler, peak: Double, seconds: Int): Double {
        val rate = 48_000
        var sum = 0.0
        var counted = 0
        val block = 1024
        for (start in 0 until seconds * rate / block) {
            val input = ByteBuffer.allocateDirect(block * 4).order(ByteOrder.nativeOrder())
            for (at in 0 until block) {
                val sample = (sin(2 * PI * 440 * (start * block + at) / rate) * peak * 32767).toInt().toShort()
                input.putShort(sample).putShort(sample)
            }
            input.flip()
            leveler.queueInput(input)
            assertEquals(0, input.remaining())
            val output = leveler.output
            assertEquals(block * 4, output.remaining())
            if (start * block > (seconds - 2) * rate) while (output.hasRemaining()) {
                val sample = output.short / 32768.0
                sum += sample * sample
                counted++
            }
        }
        return 10 * log10(sum / counted)
    }

    private fun leveler() = Leveler().apply {
        configure(AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT))
        flush()
    }

    @Test fun `loud and quiet channels end up close together`() {
        val loud = level(leveler(), 0.9, 8)
        val quiet = level(leveler(), 0.06, 8)
        assertTrue("loud $loud quiet $quiet", abs(loud - quiet) < 1.0)
        assertTrue(abs(loud + 20) < 1.0)
    }

    @Test fun `switched off it changes nothing`() {
        val off = leveler().apply { enabled = false }
        assertEquals(20 * log10(0.9 / sqrt(2.0)), level(off, 0.9, 4), 0.05)
    }

    @Test fun `silence isn't turned up`() = assertTrue(level(leveler(), 0.001, 5) < -60)

    @Test fun `each slot shows one row and rows keep their slot`() {
        for (top in listOf(0f, 0.4f, 3f, 7.9f, 100.5f)) {
            val shown = (0 until 9).map { indexOf(it, 9, top) }
            assertEquals((top.toInt() until top.toInt() + 9).toList(), shown.sorted())
            shown.forEachIndexed { slot, row -> assertEquals(slot, row % 9) }
        }
    }

    @Test fun `names become initials`() {
        assertEquals("BBC", initials("BBC News"))
        assertEquals("FM", initials("FreeTV Movies Action"))
        assertEquals("TV", initials("..."))
    }
}
