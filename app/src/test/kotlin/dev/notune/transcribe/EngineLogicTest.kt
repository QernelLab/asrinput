package dev.notune.transcribe

import dev.notune.transcribe.audio.Resampler
import dev.notune.transcribe.dictation.Recording
import dev.notune.transcribe.engine.LanguageChoice
import dev.notune.transcribe.engine.LanguageNames
import dev.notune.transcribe.engine.Leveler
import dev.notune.transcribe.engine.ModelInfo
import dev.notune.transcribe.engine.PriorityGate
import dev.notune.transcribe.engine.Transcript
import dev.notune.transcribe.models.Catalog
import android.text.InputType
import dev.notune.transcribe.keyboard.Editor
import dev.notune.transcribe.models.InstalledModel
import dev.notune.transcribe.models.ModelStore
import dev.notune.transcribe.models.SpokenLanguages
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class EngineLogicTest {
    @Test fun urgentJobsGoFirst() = runTest {
        val gate = PriorityGate()
        val order = mutableListOf<String>()
        val release = CompletableDeferred<Unit>()
        launch { gate.run(3, {}) { release.await(); order += "first" } }
        runCurrent()
        launch { gate.run(3, {}) { order += "file" } }
        launch { gate.run(1, {}) { order += "subtitles" } }
        launch { gate.run(0, {}) { order += "dictation" } }
        runCurrent()
        release.complete(Unit)
        runCurrent()
        assertEquals(listOf("first", "dictation", "subtitles", "file"), order)
    }

    @Test fun quietPassagesAreRaised() {
        fun tone(peak: Float) = FloatArray(512) { peak * sin(it / 5f) }
        fun FloatArray.peak() = maxOf { abs(it) }
        val leveler = Leveler()
        assertEquals("loud stays as it is", 0.3f, leveler.level(tone(0.3f)).peak(), 0.01f)
        assertTrue("a short pause changes little", leveler.level(tone(0.002f)).peak() < 0.003f)
        repeat(150) { leveler.level(tone(0.002f)) }
        assertEquals("a quiet voice becomes audible", 0.064f, leveler.level(tone(0.002f)).peak(), 0.01f)
        assertTrue("loud again: never too loud", leveler.level(tone(0.9f)).peak() <= 1f)
        repeat(300) { leveler.level(FloatArray(512)) }
        assertEquals("silence stays silent", 0f, leveler.level(FloatArray(512)).peak(), 0f)
    }

    @Test fun holdStopsAndDelaysOtherWork() = runTest {
        val gate = PriorityGate()
        val stopped = AtomicBoolean()
        val order = mutableListOf<String>()
        val work = CompletableDeferred<Unit>()
        launch { gate.run(3, { stopped.set(true); work.complete(Unit) }) { work.await() } }
        runCurrent()
        val hold = gate.hold(0)
        assertTrue(stopped.get())
        launch { gate.run(3, {}) { order += "file" } }
        runCurrent()
        assertTrue(order.isEmpty())
        launch { gate.run(0, {}) { order += "dictation" } }
        runCurrent()
        assertEquals(listOf("dictation"), order)
        hold.close()
        hold.close()
        runCurrent()
        assertEquals(listOf("dictation", "file"), order)
    }

    @Test fun cancelledJobsDoNotBlockTheRest() = runTest {
        val gate = PriorityGate()
        val release = CompletableDeferred<Unit>()
        val running = launch { gate.run(1, {}) { release.await() } }
        val waiting = launch { gate.run(1, {}) { error("must not run") } }
        runCurrent()
        waiting.cancelAndJoin()
        running.cancelAndJoin()
        assertEquals(5, gate.run(3, {}) { 5 })
    }

    @Test fun languageFollowsTheUserThenTheHints() {
        val model = ModelInfo(listOf("en", "ru", "uk"))
        assertEquals("uk", LanguageChoice.resolve(model, "uk", listOf("ru-RU")))
        assertEquals("ru", LanguageChoice.resolve(model, "auto", listOf("it-IT", "ru-RU")))
        assertEquals("en", LanguageChoice.resolve(model, "auto", listOf("it-IT")))
        assertEquals("a setting for another model", "ru", LanguageChoice.resolve(model, "de", listOf("ru")))
        assertEquals("without English", "fr", LanguageChoice.resolve(ModelInfo(listOf("fr", "de")), "auto", listOf("it")))
        assertEquals("ar-EG", LanguageChoice.find(ModelInfo(listOf("ar", "ar-EG")), "ar-EG"))
        assertEquals("no-Bokmål", LanguageChoice.find(ModelInfo(listOf("sv", "no-Bokmål", "no-Nynorsk")), "nb-NO"))
    }

    @Test fun languagesHaveNames() {
        val names = Catalog.models.flatMap { it.languages }.associateWith { LanguageNames.of(it, Locale.ENGLISH) }
        assertEquals("English", names["en"])
        assertEquals("Arabic (Levantine)", names["ar-Levantine"])
        assertEquals("Arabic (Egypt)", names["ar-EG"])
        for ((code, name) in names) assertTrue("$code is $name", name.length > 2 && !name.equals(code, ignoreCase = true))
        for (model in Catalog.models) {
            val shown = model.languages.map(names::get)
            assertEquals("two languages look the same: $shown", shown.size, shown.toSet().size)
        }
        assertEquals("English, Russian, Ukrainian", Catalog.included.title(Locale.ENGLISH))
        assertEquals("every model has its own title", Catalog.models.size, Catalog.models.map { it.title(Locale.ENGLISH) }.toSet().size)
    }

    @Test fun keyboardOffersTheLanguagesOfAllModels() {
        fun model(id: String) = Catalog.find(id)!!.let { InstalledModel(it.id, it.title(Locale.ENGLISH), null, 0, 0) to ModelInfo(it.languages) }
        val simple = SpokenLanguages.list(listOf(model("en-ru-uk.tzf"), model("fa.tzf")), Locale.ENGLISH)
        assertEquals(listOf("English", "Russian", "Ukrainian", "Persian"), simple.map { it.name })
        assertEquals(listOf("EN", "RU", "UK", "FA"), simple.map { it.short })
        assertEquals("fa.tzf", simple.last().modelId)
        val double = SpokenLanguages.list(listOf(model("en-ru-uk.tzf"), model("en-fa.tzf")), Locale.ENGLISH)
        assertEquals(listOf("English (English, Russian, Ukrainian)", "Russian", "Ukrainian", "English (English, Persian)", "Persian"), double.map { it.name })
    }

    @Test fun passwordFieldsAreKnown() {
        val text = InputType.TYPE_CLASS_TEXT
        val number = InputType.TYPE_CLASS_NUMBER
        for (type in listOf(text or InputType.TYPE_TEXT_VARIATION_PASSWORD, text or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD, number or InputType.TYPE_NUMBER_VARIATION_PASSWORD)) {
            assertTrue(Editor.isPassword(type) && Editor.isPassword(type or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS))
        }
        for (type in listOf(0, text, number, InputType.TYPE_CLASS_PHONE, text or InputType.TYPE_TEXT_VARIATION_URI, text or InputType.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT, text or InputType.TYPE_TEXT_FLAG_MULTI_LINE)) {
            assertTrue("$type", !Editor.isPassword(type))
        }
    }

    @Test fun modelFilesKeepTheirNames() {
        for (name in listOf("en-fa.tzf.gz", "en-fa.tzf", "en-fa.tzf (1).gz", "en-fa (2).tzf.gz", "folder/en-fa.tzf.gz", "EN-FA.TZF.GZ")) {
            assertEquals(name, Catalog.models.first { it.id == "en-fa.tzf" }, Catalog.find(ModelStore.idFor(name)))
        }
        assertEquals("my model.tzf", ModelStore.idFor("my model.tzf.gz"))
        assertEquals(".tzf", ModelStore.idFor(".gz"))
    }

    @Test fun transcriptFollowsTheEvents() {
        val transcript = Transcript()
        fun word(text: String, end: Double, join: Boolean = false) = """{"text":"$text","start":0.0,"end":$end${if (join) ",\"join\":true" else ""}}"""
        transcript.add("[]")
        assertEquals("", transcript.text)
        transcript.add("""[{"type":"partial","open":[${word("When", 1.0)}],"tail":[${word("you", 1.2)}]}]""")
        assertEquals("When you", transcript.text)
        assertEquals("", transcript.fixed)
        transcript.add("""[{"type":"commit","words":[${word("When", 1.0)},${word(",", 1.1, true)}]},{"type":"eou","at":1.5,"p":0.9},{"type":"partial","open":[],"tail":[${word("then", 2.0)}]}]""")
        assertEquals("When,", transcript.fixed)
        assertEquals(" then", transcript.open)
        assertEquals(1.1, transcript.fixedUntil, 0.0)
        transcript.add("""[{"type":"commit","words":[${word("then...", 2.0)}]}]""")
        transcript.end()
        assertEquals("nobody said the dots", "When, then", transcript.text)
    }

    @Test fun recordingKeepsWhatIsStillNeeded() {
        val recording = Recording()
        for (i in 0 until 4) recording.add(ShortArray(10) { (i * 10 + it).toShort() })
        assertEquals((5..34).toList(), recording.copy(5, 35).map { it.toInt() })
        recording.dropBefore(25)
        assertEquals(20L, recording.start)
        assertEquals(40L, recording.end)
        assertEquals((22..39).toList(), recording.copy(22, 40).map { it.toInt() })
        assertEquals(0, recording.copy(40, 40).size)
    }

    private fun tone(hertz: Double, rate: Int, seconds: Double) =
        FloatArray((rate * seconds).toInt()) { (0.5 * sin(2 * PI * hertz * it / rate)).toFloat() }

    private fun resample(input: FloatArray, from: Int, to: Int, block: Int): FloatArray {
        val resampler = Resampler(from, to)
        val out = input.toList().chunked(block).flatMap { resampler.process(it.toFloatArray(), it.size).toList() }
        return (out + resampler.flush().toList()).toFloatArray()
    }

    @Test fun resamplingKeepsSpeechAndRemovesTheRest() {
        for (from in listOf(8000, 11025, 22050, 44100, 48000, 96000)) {
            val out = resample(tone(1000.0, from, 1.0), from, 16000, 777)
            assertEquals("length from $from", 16000.0, out.size.toDouble(), 3.0)
            val expected = tone(1000.0, 16000, 1.0)
            val error = (200 until 15800).maxOf { abs(out[it] - expected[it]) }
            assertTrue("error $error from $from", error < 0.01)
        }
        val high = resample(tone(12000.0, 48000, 1.0), 48000, 16000, 1000)
        assertTrue(sqrt(high.drop(200).dropLast(200).sumOf { (it * it).toDouble() } / high.size) < 0.001)
    }

    @Test fun resamplingDoesNotDependOnBlockSize() {
        val input = tone(700.0, 44100, 0.5)
        val a = resample(input, 44100, 16000, 4096)
        val b = resample(input, 44100, 16000, 101)
        assertEquals(a.size, b.size)
        for (i in a.indices) assertEquals(a[i], b[i], 1e-5f)
    }
}
