package dev.notune.transcribe.dictation

/** Samples of a running recording, in memory only. Old parts can be dropped. */
internal class Recording {
    private val chunks = ArrayDeque<ShortArray>()

    /** The numbers of the first sample that is still here and of the one that comes next. */
    var start = 0L
        private set
    var end = 0L
        private set

    fun add(samples: ShortArray) {
        chunks += samples
        end += samples.size
    }

    /** Whole chunks only, so a little more may stay. */
    fun dropBefore(sample: Long) {
        while (chunks.isNotEmpty() && start + chunks.first().size <= sample) start += chunks.removeFirst().size
    }

    fun copy(from: Long, to: Long): ShortArray {
        require(from in start..to && to <= end)
        val out = ShortArray((to - from).toInt())
        var at = start
        for (chunk in chunks) {
            if (at >= to) break
            val first = maxOf(from, at)
            val last = minOf(to, at + chunk.size)
            if (first < last) chunk.copyInto(out, (first - from).toInt(), (first - at).toInt(), (last - at).toInt())
            at += chunk.size
        }
        return out
    }
}

/** The format of the engine: samples from -1 to 1. */
internal fun ShortArray.toFloats(): FloatArray = FloatArray(size) { this[it] / 32768f }
