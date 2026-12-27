package dev.notune.transcribe.models

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import dev.notune.transcribe.engine.Engine
import dev.notune.transcribe.engine.Unpacked
import java.io.BufferedInputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.util.zip.GZIPInputStream
import java.util.zip.ZipException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlin.coroutines.coroutineContext

/**
 * Brings a model file into the app: copy, check, and only then use it. A model
 * that works is never touched before its replacement has proven itself.
 */
class ModelImport(
    private val context: Context,
    private val store: ModelStore,
    private val engine: Engine,
    private val scope: CoroutineScope,
) {
    enum class Problem { CANNOT_READ, NO_SPACE, NOT_A_MODEL, INCOMPLETE, DOES_NOT_RUN }

    sealed interface State {
        data object Idle : State

        /** The app has a model of this name. Go on with [replace] or [dismiss]. */
        data class AskToReplace(val title: String, val source: Uri, val fileName: String) : State

        /** [progress] is negative when the size is unknown. */
        data class Copying(val title: String, val progress: Float) : State
        data class Checking(val title: String) : State
        data class Done(val title: String) : State

        /** [missingBytes] tells how much space to free, for [Problem.NO_SPACE]. */
        data class Failed(val problem: Problem, val missingBytes: Long = 0) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state
    private var job: Job? = null

    @Volatile private var working = false

    fun start(source: Uri) = work {
        val (name, _) = describe(source)
        store.find(name)?.let { State.AskToReplace(it.title, source, name) } ?: import(source, name)
    }

    fun replace() {
        val question = _state.value as? State.AskToReplace ?: return
        work { import(question.source, question.fileName) }
    }

    fun cancel() {
        job?.cancel()
    }

    fun dismiss() {
        if (!working) _state.value = State.Idle
    }

    /** One import at a time. The result is shown only after everything is cleaned up. */
    @OptIn(DelicateCoroutinesApi::class)
    private fun work(block: suspend () -> State) {
        if (working) return
        working = true
        job = scope.launch(Dispatchers.IO, CoroutineStart.ATOMIC) {  // atomic: it always gets to the end
            val result = try {
                block()
            } catch (_: CancellationException) {
                State.Idle
            } catch (e: Exception) {
                Log.e("OfflineVoice", "model import", e)
                State.Failed(Problem.CANNOT_READ)
            }
            working = false  // first, so that the next import can start as soon as the result is there
            _state.value = result
        }
    }

    private suspend fun import(source: Uri, name: String): State {
        val title = store.titleOf(ModelStore.idFor(name))
        _state.value = State.Copying(title, -1f)
        val part = store.newPartFile()
        try {
            (copy(source, part, title) ?: check(part, title))?.let { return it }
            val model = store.install(part, name)
            store.select(model.id)
            engine.warmUp()
            return State.Done(model.title)
        } finally {
            part.delete()  // already gone when the import worked
        }
    }

    private suspend fun copy(source: Uri, target: File, title: String): State.Failed? {
        val descriptor = try {
            context.contentResolver.openAssetFileDescriptor(source, "r")
        } catch (e: Exception) {
            Log.e("OfflineVoice", "model import: ${e.message}")
            null
        } ?: return State.Failed(Problem.CANNOT_READ)
        descriptor.use {
            val size = it.length.takeIf { length -> length > 0 } ?: describe(source).second
            val free = target.parentFile!!.usableSpace - SPARE_BYTES
            val needed = size + size / 4  // unpacked
            if (needed > free) return State.Failed(Problem.NO_SPACE, needed - free)

            val counted = Counting(FileInputStream(it.fileDescriptor))
            val input = try {
                unpack(counted)
            } catch (_: EOFException) {
                return State.Failed(Problem.NOT_A_MODEL)
            }
            input.use {
                target.outputStream().use { output ->
                    val buffer = ByteArray(1 shl 20)
                    var copied = 0L
                    var shown = -1
                    while (true) {
                        coroutineContext.ensureActive()
                        val n = try {
                            input.read(buffer)
                        } catch (e: IOException) {
                            Log.e("OfflineVoice", "model import: ${e.message}")
                            val broken = e is EOFException || e is ZipException
                            return State.Failed(if (broken) Problem.INCOMPLETE else Problem.CANNOT_READ)
                        }
                        if (n < 0) break
                        if (copied == 0L && !startsLikeModel(buffer, n)) return State.Failed(Problem.NOT_A_MODEL)
                        try {
                            output.write(buffer, 0, n)
                        } catch (e: IOException) {
                            Log.e("OfflineVoice", "model import: ${e.message}")
                            return State.Failed(Problem.NO_SPACE, maxOf(size - counted.count, SPARE_BYTES))
                        }
                        copied += n
                        val percent = if (size > 0) (counted.count * 100 / size).toInt().coerceAtMost(100) else -1
                        if (percent != shown) {
                            shown = percent
                            _state.value = State.Copying(title, if (percent < 0) -1f else percent / 100f)
                        }
                    }
                    if (copied == 0L) return State.Failed(Problem.NOT_A_MODEL)
                    if (counted.count < size) return State.Failed(Problem.INCOMPLETE)
                    output.fd.sync()
                }
            }
        }
        return null
    }

    private suspend fun check(file: File, title: String): State.Failed? {
        _state.value = State.Checking(title)
        engine.releaseMemory()  // two models at once are too much for many phones
        return when (ModelCheckService.check(context, file.path, Unpacked.file(context, Unpacked.VAD).path)) {
            ModelCheckService.Verdict.GOOD -> null
            // The file begins like a model but its content is cut off or not supported.
            ModelCheckService.Verdict.DOES_NOT_LOAD -> State.Failed(Problem.INCOMPLETE)
            ModelCheckService.Verdict.DOES_NOT_RUN -> State.Failed(Problem.DOES_NOT_RUN)
        }
    }

    /** How much of the file was read, for the progress. */
    private class Counting(input: InputStream) : FilterInputStream(input) {
        var count = 0L
            private set

        override fun read(): Int = super.read().also { if (it >= 0) count++ }
        override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) count += it }
    }

    /** The models are compressed, but some browsers unpack them while they download. */
    private fun unpack(source: InputStream): InputStream {
        val input = BufferedInputStream(source, 1 shl 16)
        input.mark(2)
        val compressed = input.read() == 0x1f && input.read() == 0x8b
        input.reset()
        return if (compressed) GZIPInputStream(input, 1 shl 16) else input
    }

    private fun startsLikeModel(buffer: ByteArray, count: Int) =
        count >= 3 && String(buffer, 0, 3, Charsets.ISO_8859_1) == "TZF"

    /** File name and size as the source tells them. */
    private fun describe(source: Uri): Pair<String, Long> {
        val found = runCatching {
            context.contentResolver.query(source, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) to (if (it.isNull(1)) -1L else it.getLong(1)) else null
            }
        }.getOrNull()
        val name = found?.first ?: source.lastPathSegment ?: "model"
        return name to (found?.second ?: -1L)
    }

    companion object {
        private const val SPARE_BYTES = 100L * 1024 * 1024
    }
}
