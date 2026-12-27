package dev.notune.transcribe.engine

/** The functions of native.cpp. Only [Engine], the model list and the model check use them. */
internal object Native {
    init {
        System.loadLibrary("asrinput")
    }

    /** Keeps this thread on the fastest cores and returns their number, or 0 when it is unknown. */
    external fun pinToFastCores(): Int

    /** Throws an IOException with the reason when the files are no good. */
    external fun open(path: String, vad: String, threads: Int): Long
    external fun languages(model: Long): ByteArray
    external fun close(model: Long)

    /** Starts a recognition in one language. It keeps its model alive, also after [close]. */
    external fun begin(model: Long, language: ByteArray): Long

    /** What [Transcript] understands, or null when it failed. */
    external fun push(session: Long, pcm: FloatArray): ByteArray?
    external fun finish(session: Long): ByteArray?
    external fun end(session: Long)
}
