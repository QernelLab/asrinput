package dev.notune.transcribe.dictation

import android.os.Process
import android.util.Log
import dev.notune.transcribe.audio.AudioInput
import dev.notune.transcribe.engine.Engine
import dev.notune.transcribe.engine.EngineException
import dev.notune.transcribe.engine.Leveler
import dev.notune.transcribe.engine.TextJoiner
import java.io.Closeable
import java.io.IOException
import kotlin.math.log10
import kotlin.math.sqrt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * One dictation, from opening the microphone to the finished text.
 *
 * Speech is turned into text while the user still talks, so a long dictation
 * is ready soon after it ends.
 */
class Dictation(
    private val engine: Engine,
    private val input: AudioInput,
    private val options: Options,
    private val scope: CoroutineScope,
) {
    data class Options(
        /** Stop by itself after this much silence following speech. */
        val stopAfterSilence: Float? = null,
        /** Give up when nobody says anything for this long. */
        val giveUpAfter: Float? = null,
    )

    enum class Problem { MICROPHONE, MICROPHONE_SILENT, NO_MODEL, MODEL, RECOGNITION }

    sealed interface State {
        data object Recording : State
        data object Transcribing : State
    }

    sealed interface Finished : State {
        data class Text(val text: String) : Finished
        data object Nothing : Finished
        data object Cancelled : Finished

        /** [canRetry]: the recording is still in memory. */
        data class Failed(val problem: Problem, val canRetry: Boolean) : Finished
    }

    private val _state = MutableStateFlow<State>(State.Recording)
    val state: StateFlow<State> = _state

    private val _level = MutableStateFlow(0f)

    /** Loudness from 0 to 1, for the level display. */
    val level: StateFlow<Float> = _level

    private val _heardSpeech = MutableStateFlow(false)
    val heardSpeech: StateFlow<Boolean> = _heardSpeech

    /** The text so far. It begins with [fixed], which no longer changes. */
    data class Words(val fixed: String, val text: String)

    private val _words = MutableStateFlow(Words("", ""))
    val words: StateFlow<Words> = _words

    private val frames = Channel<ShortArray>(Channel.UNLIMITED)
    private val recording = Recording()  // everything whose words may still change
    private var earlier = ""  // the text before a failure
    private var hold: Closeable? = null
    private var work: Job? = null

    @Volatile private var stopping = false
    @Volatile private var cancelled = false
    @Volatile private var silent = true  // nothing but zeros so far
    @Volatile private var inputProblem: Problem? = null

    fun start() {
        hold = engine.hold(Engine.Priority.DICTATION)
        engine.warmUp()
        Thread({ record() }, "recorder").start()
        work = scope.launch(Dispatchers.Default) { transcribe() }
    }

    /** The user is done speaking. */
    fun stop() {
        stopping = true
    }

    fun cancel() {
        cancelled = true
        stopping = true
        work?.cancel()
        finish(Finished.Cancelled)
    }

    /** Try again with the recording of a failed attempt. */
    fun retry() {
        if ((state.value as? Finished.Failed)?.canRetry != true) return
        _state.value = State.Transcribing
        hold = engine.hold(Engine.Priority.DICTATION)
        work = scope.launch(Dispatchers.Default) { transcribe() }
    }

    suspend fun await(): Finished = state.first { it is Finished } as Finished

    private fun record() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        try {
            input.open().use { stream ->
                var tail = TAIL_FRAMES
                while (!cancelled) {
                    // The last word is often still on its way when the user taps stop.
                    if (stopping && tail-- <= 0) break
                    val frame = ShortArray(Leveler.FRAME)
                    if (!stream.read(frame)) break
                    if (silent && frame.any { it.toInt() != 0 }) silent = false
                    _level.value = loudness(frame)
                    frames.trySend(frame)
                }
            }
        } catch (e: IOException) {
            Log.w(TAG, "recording: ${e.message}")
            inputProblem = Problem.MICROPHONE
        } finally {
            _level.value = 0f
            _state.compareAndSet(State.Recording, State.Transcribing)
            frames.close()
        }
    }

    private suspend fun transcribe() {
        val session = engine.session(Engine.Priority.DICTATION)
        val start = recording.start
        var problem: Problem? = null
        try {
            val leveler = Leveler()
            var done = start  // samples that the session has heard
            var heard = ""
            var lastWordAt = start
            while (true) {
                // What is already there goes first: all of it after a failure, or when the phone is behind.
                if (recording.end == done && !receive()) break
                while (receiveMore()) { /* take them all */ }
                val end = minOf(recording.end, done + MOST_FRAMES * Leveler.FRAME)
                val sound = recording.copy(done, end).toFloats()
                for (at in sound.indices step Leveler.FRAME) {
                    leveler.level(sound.copyOfRange(at, minOf(at + Leveler.FRAME, sound.size))).copyInto(sound, at)
                }
                session.push(sound)
                done = end

                val text = TextJoiner.join(listOf(earlier, session.transcript.text))
                _words.value = Words(TextJoiner.join(listOf(earlier, session.transcript.fixed)), text)
                val settled = start + (session.transcript.fixedUntil * Engine.SAMPLE_RATE).toLong()
                // Silence is not worth keeping, but a word may have begun that is not recognized yet.
                val quiet = if (session.transcript.open.isEmpty()) done - KEPT_SAMPLES else 0
                recording.dropBefore(maxOf(settled, quiet).coerceAtMost(done))
                val now = text.filter(Char::isLetterOrDigit)  // punctuation comes later, in the pause
                if (now != heard) {
                    heard = now
                    lastWordAt = done
                }
                if (heard.isNotEmpty()) _heardSpeech.value = true
                val limit = if (heard.isNotEmpty()) options.stopAfterSilence else options.giveUpAfter
                if (limit != null && (done - lastWordAt).toFloat() / Engine.SAMPLE_RATE >= limit) stop()
            }
            session.finish()
            earlier = TextJoiner.join(listOf(earlier, session.transcript.text))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "transcribing: ${e.message}")
            problem = when ((e as? EngineException)?.reason) {
                EngineException.Reason.NO_MODEL -> Problem.NO_MODEL
                EngineException.Reason.MODEL_DOES_NOT_LOAD -> Problem.MODEL
                else -> Problem.RECOGNITION
            }
            earlier = TextJoiner.join(listOf(earlier, session.transcript.fixed))
            // Keep listening; the user may be in the middle of a sentence.
            while (receive()) { /* keep them for another try */ }
        } finally {
            session.close()
        }
        finish(
            when {
                problem != null -> Finished.Failed(problem, canRetry = recording.end > recording.start)
                earlier.isNotEmpty() -> Finished.Text(earlier)
                inputProblem != null -> Finished.Failed(inputProblem!!, canRetry = false)
                silent -> Finished.Failed(Problem.MICROPHONE_SILENT, canRetry = false)
                else -> Finished.Nothing
            },
        )
    }

    /** Waits for the next frame. False when the recording is over. */
    private suspend fun receive(): Boolean = frames.receiveCatching().getOrNull()?.let(recording::add) != null

    /** Takes a frame that is already waiting. */
    private fun receiveMore(): Boolean = frames.tryReceive().getOrNull()?.let(recording::add) != null

    private fun finish(result: Finished) {
        synchronized(this) {
            if (state.value is Finished) return
            _state.value = result
        }
        hold?.close()
    }

    companion object {
        private const val TAG = "OfflineVoice"
        private const val TAIL_FRAMES = 8  // a quarter of a second
        private const val KEPT_SAMPLES = 5 * Engine.SAMPLE_RATE
        private const val MOST_FRAMES = 16  // half a second at once, so that cancelling stays quick

        /** From -60 dB (0) to -15 dB (1). */
        internal fun loudness(frame: ShortArray): Float {
            var sum = 0.0
            for (sample in frame) sum += sample.toDouble() * sample
            val decibels = 20 * log10(sqrt(sum / frame.size) / 32768 + 1e-9)
            return ((decibels + 60) / 45).toFloat().coerceIn(0f, 1f)
        }
    }
}
