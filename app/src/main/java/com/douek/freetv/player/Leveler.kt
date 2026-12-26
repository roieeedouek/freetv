package com.douek.freetv.player

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Brings loud and quiet channels to about the same loudness. It follows the
 * average level over several seconds, so it doesn't pump within a programme.
 * Sound sent undecoded to a receiver never passes through here.
 */
class Leveler : BaseAudioProcessor() {
    @Volatile
    var enabled = true

    private var energy = 0.0
    private var heardSeconds = 0.0
    private var gain = 1f

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat =
        if (inputAudioFormat.encoding == C.ENCODING_PCM_16BIT) inputAudioFormat else AudioFormat.NOT_SET

    override fun queueInput(inputBuffer: ByteBuffer) {
        val samples = inputBuffer.remaining() / 2
        if (samples == 0) return
        val output = replaceOutputBuffer(samples * 2)
        val start = inputBuffer.position()

        var sum = 0.0
        var peak = 0
        for (at in 0 until samples) {
            val sample = inputBuffer.getShort(start + at * 2).toInt()
            sum += sample.toDouble() * sample
            peak = max(peak, abs(sample))
        }
        val seconds = samples.toDouble() / inputAudioFormat.channelCount / inputAudioFormat.sampleRate
        val target = if (enabled) follow(sum / samples / FULL_SCALE_SQUARED, seconds) else 1f
        // Rise slowly, fall fast, and never past full scale.
        val step = (seconds * if (target > gain) 0.5 else 4.0).toFloat()
        var next = gain + (target - gain).coerceIn(-step, step)
        if (peak > 0) next = min(next, 32_000f / peak)
        val from = if (peak > 0) min(gain, 32_000f / peak) else gain
        for (at in 0 until samples) {
            val now = from + (next - from) * at / samples
            output.putShort((inputBuffer.getShort(start + at * 2) * now).toInt().coerceIn(-32768, 32767).toShort())
        }
        gain = next
        inputBuffer.position(inputBuffer.limit())
        output.flip()
    }

    private fun follow(blockEnergy: Double, seconds: Double): Float {
        if (blockEnergy > SILENCE) {
            // Settle within a second on a new channel, then hardly move.
            val memory = min(8.0, max(0.4, heardSeconds))
            energy += (blockEnergy - energy) * if (heardSeconds == 0.0) 1.0 else 1 - exp(-seconds / memory)
            heardSeconds += seconds
        }
        if (heardSeconds < 0.1) return 1f
        val level = 10 * log10(max(energy, 1e-9))
        return 10.0.pow((TARGET_DB - level).coerceIn(-18.0, 9.0) / 20).toFloat()
    }

    override fun onFlush() {
        energy = 0.0
        heardSeconds = 0.0
        gain = min(gain, 1f)
    }

    override fun onReset() {
        gain = 1f
    }

    private companion object {
        const val FULL_SCALE_SQUARED = 32768.0 * 32768.0
        const val TARGET_DB = -20.0
        const val SILENCE = 1e-5 // -50 dB
    }
}
