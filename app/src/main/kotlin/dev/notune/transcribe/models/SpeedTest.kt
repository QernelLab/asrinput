package dev.notune.transcribe.models

import android.content.Context
import android.os.Debug
import android.util.Log
import dev.notune.transcribe.BuildConfig
import dev.notune.transcribe.audio.AudioDecoder
import dev.notune.transcribe.dictation.Dictation.Problem
import dev.notune.transcribe.engine.Engine
import dev.notune.transcribe.engine.EngineException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** Measures how fast the selected model is on this phone, with a short speech sample. */
class SpeedTest(private val context: Context, private val engine: Engine, private val scope: CoroutineScope) {
    sealed interface State {
        data object Idle : State
        data object Running : State

        /** [details] is only for test versions of the app. */
        data class Done(val audioSeconds: Float, val seconds: Float, val text: String, val details: String) : State
        data class Failed(val problem: Problem) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state
    private var job: Job? = null

    fun start() {
        if (job?.isActive == true) return
        _state.value = State.Running
        job = scope.launch(Dispatchers.Default) {
            _state.value = try {
                measure()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("OfflineVoice", "speed test: ${e.message}")
                State.Failed(
                    when ((e as? EngineException)?.reason) {
                        EngineException.Reason.NO_MODEL -> Problem.NO_MODEL
                        EngineException.Reason.MODEL_DOES_NOT_LOAD -> Problem.MODEL
                        else -> Problem.RECOGNITION
                    },
                )
            }
        }
    }

    /** The result belongs to the model that was selected; a new one needs a new test. */
    fun reset() {
        job?.cancel()
        _state.value = State.Idle
    }

    private suspend fun measure(): State {
        val audio = context.assets.openFd("speech.ogg").use { file ->
            AudioDecoder { it.setDataSource(file.fileDescriptor, file.startOffset, file.length) }.use { decoder ->
                generateSequence { decoder.read() }.toList()
            }
        }.let { parts ->
            FloatArray(parts.sumOf { it.size }).also { all ->
                var at = 0
                for (part in parts) {
                    part.copyInto(all, at)
                    at += part.size
                }
            }
        }
        // The first run also loads the model and fills the caches.
        run(audio)
        val best = List(2) { run(audio) }.minBy { it.seconds }
        val normal = best.details + ", load %.2f s, %d threads, %d MB".format(engine.loadMillis / 1000f, engine.threads, Debug.getPss() / 1024)
        return best.copy(details = normal + if (BuildConfig.DEBUG) compare(audio) else "")
    }

    /** Would more cores help on this phone? */
    private suspend fun compare(audio: FloatArray): String = try {
        listOf(2, 3, 4).map { count ->
            engine.use(Engine.Cores(percent = 50, most = count))
            val result = run(audio)
            "\n%d threads: %.1f s, %s".format(engine.threads, result.seconds, result.details)
        }.joinToString("")
    } finally {
        engine.use(null)
    }

    /** As a dictation does it: a little at a time. */
    private suspend fun run(audio: FloatArray): State.Done = engine.session(Engine.Priority.SPEED_TEST, "en").use { session ->
        var slowest = 0L
        for (at in audio.indices step STEP) {
            val before = session.workMillis
            session.push(audio.copyOfRange(at, minOf(at + STEP, audio.size)))
            slowest = maxOf(slowest, session.workMillis - before)
        }
        val before = session.workMillis
        session.finish()
        val finish = (session.workMillis - before) / 1000f
        State.Done(
            audio.size.toFloat() / Engine.SAMPLE_RATE, session.workMillis / 1000f, session.transcript.text,
            "slowest step %.2f s, finish %.2f s".format(slowest / 1000f, finish),
        )
    }

    private companion object {
        const val STEP = 1600  // a tenth of a second
    }
}
