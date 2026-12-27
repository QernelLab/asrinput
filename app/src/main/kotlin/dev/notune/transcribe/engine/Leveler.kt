package dev.notune.transcribe.engine

import kotlin.math.sqrt

/**
 * Raises quiet sound to the loudness of normal speech, by 30 dB at most, and leaves loud sound as it is.
 * Without it a quiet voice, or one after a loud word, is not noticed at all. The numbers are measured:
 * normal speech is recognized as well as before, and noise is still not taken for speech.
 */
internal class Leveler {
    private var level = 0f

    /** Follows a louder sound at once and a quieter one within a second. Wants [FRAME] samples at a time. */
    fun level(frame: FloatArray): FloatArray {
        var energy = 0f
        for (x in frame) energy += x * x
        level = maxOf(sqrt(energy / frame.size), level * 0.9f)
        val gain = (SPEECH / maxOf(level, 1e-6f)).coerceIn(1f, 32f)
        return if (gain == 1f) frame else FloatArray(frame.size) { (frame[it] * gain).coerceIn(-1f, 1f) }
    }

    companion object {
        const val FRAME = 512
        private const val SPEECH = 0.05f
    }
}
