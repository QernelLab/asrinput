package dev.notune.transcribe.engine

import android.content.Context
import android.os.SystemClock
import android.util.Log
import dev.notune.transcribe.models.InstalledModel
import dev.notune.transcribe.models.ModelStore
import dev.notune.transcribe.settings.Settings
import java.io.Closeable
import java.util.Locale
import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class EngineException(val reason: Reason, message: String) : Exception(message) {
    enum class Reason { NO_MODEL, MODEL_DOES_NOT_LOAD, FAILED }
}

/** A model that did not load, so the included one is used instead. */
data class ModelProblem(val title: String)

/**
 * The one place that runs speech models. All features share the model that is
 * loaded here, and take turns by urgency.
 */
class Engine(
    private val context: Context,
    private val models: ModelStore,
    private val settings: Settings,
    private val scope: CoroutineScope,
) {
    enum class Priority { DICTATION, SPEED_TEST }

    private class Loaded(val model: InstalledModel, val handle: Long, val info: ModelInfo)

    // Native calls all happen on this thread, which stays on the fastest cores.
    private val executor = Executors.newSingleThreadExecutor { Thread(null, it, "speech-engine", 8L shl 20) }
    private val gate = PriorityGate()

    // Only the engine thread uses these.
    private var loaded: Loaded? = null
    private var sessions = 0

    @Volatile private var unloadJob: Job? = null

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading

    private val _problem = MutableStateFlow<ModelProblem?>(null)
    val problem: StateFlow<ModelProblem?> = _problem

    /** How long loading the model took last time, and how many cores it uses. For the speed test. */
    @Volatile var loadMillis = 0L
        private set
    @Volatile var threads = 0
        private set

    /** Which cores to use: those with this share of the power of the fastest one, and at most so many. */
    data class Cores(val percent: Int, val most: Int)

    @Volatile private var cores = FASTEST

    /** For comparisons. Takes effect at the next recognition; null goes back to normal. */
    fun use(cores: Cores?) {
        this.cores = cores ?: FASTEST
        releaseMemory()
    }

    fun dismissProblem() {
        _problem.value = null
    }

    fun report(problem: ModelProblem) {
        _problem.value = problem
    }

    /** Load the model ahead of its first use. */
    fun warmUp() {
        scope.launch {
            try {
                gate.run(Priority.DICTATION.ordinal, {}) { onEngineThread { ensureLoaded() } }
            } catch (e: EngineException) {
                Log.w(TAG, "warm-up: ${e.message}")  // the run that follows reports it
            }
        }
    }

    /** Less urgent work pauses until this is closed. */
    fun hold(priority: Priority): Closeable = gate.hold(priority.ordinal)

    /**
     * Turns 16 kHz sound into text while it arrives. Give it small amounts, so that others get their turn.
     *
     * [language] replaces the choice of the user, if the model knows it.
     */
    inner class Session internal constructor(private val priority: Priority, private val language: String?) : Closeable {
        val transcript = Transcript()

        /** How long the recognition worked so far, without waiting for others. */
        @Volatile var workMillis = 0L
            private set

        private var handle = 0L  // only the engine thread uses it

        suspend fun push(pcm: FloatArray) = step { Native.push(handle, pcm) }

        /** Recognizes what is left. After this only [close] is allowed. */
        suspend fun finish() {
            step { Native.finish(handle) }
            transcript.end()
        }

        private suspend fun step(work: () -> ByteArray?) {
            val events = gate.run(priority.ordinal, {}) {
                onEngineThread {
                    if (handle == 0L) begin()
                    val start = SystemClock.elapsedRealtime()
                    val result = work()
                    workMillis += SystemClock.elapsedRealtime() - start
                    result ?: throw EngineException(EngineException.Reason.FAILED, "The recognition stopped")
                }
            }
            transcript.add(events.toString(Charsets.UTF_8))
        }

        private fun begin() {
            val model = ensureLoaded()
            val code = language?.let { LanguageChoice.find(model.info, it) }
                ?: LanguageChoice.resolve(model.info, settings.language.value, phoneLanguages())
            handle = Native.begin(model.handle, code.toByteArray())
            sessions++
        }

        override fun close() = executor.execute {
            if (handle != 0L) {
                Native.end(handle)
                handle = 0
                sessions--
            }
            scheduleUnload()
        }
    }

    fun session(priority: Priority, language: String? = null) = Session(priority, language)

    private suspend fun <T> onEngineThread(work: () -> T): T = suspendCancellableCoroutine { continuation ->
        executor.execute {
            if (!continuation.isActive) return@execute
            try {
                val result = work()
                scheduleUnload()
                continuation.resume(result)
            } catch (e: Throwable) {
                continuation.resumeWithException(e)
            }
        }
    }

    /** Drop the model when nothing uses it right now. Loading it again is quick. */
    fun releaseMemory() = executor.execute { if (sessions == 0) unload() }

    private fun scheduleUnload() {
        unloadJob?.cancel()
        unloadJob = scope.launch {
            delay(IDLE_MILLIS)
            releaseMemory()
        }
    }

    // ---- Everything below runs on the engine thread. ----

    private fun ensureLoaded(): Loaded {
        val wanted = models.selected()
        loaded?.let {
            if (it.model.id == wanted?.id && it.model.version == wanted.version) return it
            unload()
        }
        if (wanted == null) throw EngineException(EngineException.Reason.NO_MODEL, "No model is installed")
        load(wanted)?.let { return it }

        val included = models.included
        if (included.id == wanted.id) {
            throw EngineException(EngineException.Reason.MODEL_DOES_NOT_LOAD, "${wanted.title} does not load")
        }
        report(ModelProblem(wanted.title))
        models.select(included.id)
        return load(included)
            ?: throw EngineException(EngineException.Reason.MODEL_DOES_NOT_LOAD, "The included model does not load")
    }

    private fun load(model: InstalledModel): Loaded? {
        _loading.value = true
        try {
            val file = model.file ?: Unpacked.file(context, Unpacked.MODEL)
            val vad = Unpacked.file(context, Unpacked.VAD)
            val found = Native.pinToCores(cores.percent)
            threads = found.coerceIn(1, cores.most)
            val start = SystemClock.elapsedRealtime()
            // Should the process die in here, the next start knows which model to avoid.
            val handle = models.guardLoading(model) { Native.open(file.path, vad.path, threads) }
            loadMillis = SystemClock.elapsedRealtime() - start
            Log.i(TAG, "model loaded in $loadMillis ms, $threads threads on $found cores")
            return Loaded(model, handle, ModelInfo.parse(Native.languages(handle))).also { loaded = it }
        } catch (e: Exception) {
            Log.e(TAG, "${model.title}: ${e.message}")
            return null
        } finally {
            _loading.value = false
        }
    }

    private fun unload() {
        loaded?.let { Native.close(it.handle) }
        loaded = null
    }

    companion object {
        const val SAMPLE_RATE = 16_000
        private const val TAG = "OfflineVoice"
        private val FASTEST = Cores(90, 8)  // as tinyasr recommends
        private const val IDLE_MILLIS = 5 * 60_000L

        internal fun phoneLanguages(): List<String> {
            val locales = android.content.res.Resources.getSystem().configuration.locales
            return (0 until locales.size()).map { locales[it].toLanguageTag() }.ifEmpty { listOf(Locale.getDefault().toLanguageTag()) }
        }
    }
}
