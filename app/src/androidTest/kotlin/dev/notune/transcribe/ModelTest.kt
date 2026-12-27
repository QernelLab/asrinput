package dev.notune.transcribe

import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import dev.notune.transcribe.engine.Engine
import dev.notune.transcribe.models.Catalog
import dev.notune.transcribe.models.ModelImport.Problem
import dev.notune.transcribe.models.ModelImport.State
import dev.notune.transcribe.models.ModelStore
import dev.notune.transcribe.models.SpeedTest
import java.io.File
import java.io.OutputStream
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/** Importing, choosing and losing models. Needs en-fa.tzf.gz of tinyasr in /data/local/tmp. */
class ModelTest {
    private val app get() = Phone.app
    private val folder = File(Phone.context.cacheDir, "models-to-import")
    private val good = File("/data/local/tmp/en-fa.tzf.gz")

    @Before fun clean() {
        Phone.reset()
        folder.mkdirs()
        remove()
    }

    @After fun remove() {
        app.modelImport.dismiss()
        app.engine.dismissProblem()
        for (model in app.models.models.value) if (model.id.startsWith("test-")) app.models.delete(model)
        app.models.select(app.models.included.id)
        folder.listFiles()?.forEach(File::delete)
    }

    private fun file(name: String, write: (File) -> Unit) = File(folder, name).also(write)

    private fun import(file: File): State {
        app.modelImport.dismiss()
        app.modelImport.start(Uri.fromFile(file))
        return runBlocking { withTimeout(60_000) { app.modelImport.state.first { it is State.Done || it is State.Failed || it is State.AskToReplace } } }
    }

    private fun transcribe() = runBlocking { Speech.recognize(Engine.Priority.DICTATION) }

    @Test fun unsuitableFilesAreRejected() {
        val before = app.models.models.value
        assertEquals(State.Failed(Problem.NOT_A_MODEL), import(file("test-text.tzf.gz") { it.writeText("no model") }))
        assertEquals(State.Failed(Problem.NOT_A_MODEL), import(file("test-empty.tzf.gz") { it.writeText("") }))
        assertEquals(State.Failed(Problem.CANNOT_READ), import(File(folder, "test-missing.tzf.gz")))
        assertEquals(State.Failed(Problem.INCOMPLETE), import(file("test-broken.tzf") { it.writeBytes("TZF7".toByteArray() + ByteArray(5000) { i -> (i * 7).toByte() }) }))
        assertEquals(
            State.Failed(Problem.NOT_A_MODEL),
            import(file("test-vad.tzf.gz") { target -> Phone.context.assets.open("model/vad.tzgz").use { target.outputStream().use(it::copyTo) } }),
        )
        assertEquals(before, app.models.models.value)
        assertNoLeftovers()
    }

    private fun assertNoLeftovers() =
        assertEquals(emptyList<String>(), File(Phone.context.noBackupFilesDir, "models").list().orEmpty().filter { it.endsWith(".part") })

    @Test fun goodModelIsUsedAndABrokenOneNeverReplacesIt() {
        assumeTrue("push en-fa.tzf.gz to /data/local/tmp", good.canRead())
        assertTrue(import(file("test-tiny.tzf.gz") { good.copyTo(it) }) is State.Done)
        assertEquals("test-tiny.tzf", app.models.selected()?.id)
        assertEquals(Speech.words, Speech.plain(transcribe()))

        val size = app.models.selected()?.file?.length()

        // The same name again: the app asks, and a cut-off file changes nothing.
        val cut = file("test-tiny (1).tzf.gz") { target -> target.writeBytes(good.inputStream().use { it.readNBytesCompat(20_000_000) }) }
        assertTrue(import(cut) is State.AskToReplace)
        app.modelImport.replace()
        val result = runBlocking { withTimeout(60_000) { app.modelImport.state.first { it is State.Done || it is State.Failed } } }
        assertEquals(State.Failed(Problem.INCOMPLETE), result)
        assertEquals(size, app.models.selected()?.file?.length())
        assertEquals(Speech.words, Speech.plain(transcribe()))
        assertNoLeftovers()
        assertNull(app.engine.problem.value)
    }

    /** Needs the internet, and downloads 30 MB. */
    @Test fun modelIsDownloadedAndUsed() {
        val model = Catalog.find("en-fa.tzf")!!
        assumeTrue("already on this phone", app.models.find(model.id) == null)
        try {
            app.modelImport.download(model)
            runBlocking { withTimeout(60_000) { app.modelImport.state.first { it is State.Downloading && it.progress > 0 } } }
            app.modelImport.cancel()
            runBlocking { withTimeout(5_000) { app.modelImport.state.first { it is State.Idle } } }
            assertNull("cancelled", app.models.find(model.id))
            assertNoLeftovers()

            app.modelImport.download(model)
            val result = runBlocking { withTimeout(180_000) { app.modelImport.state.first { it is State.Done || it is State.Failed } } }
            assertTrue("$result", result is State.Done)
            assertEquals(model.id, app.models.selected()?.id)
            assertEquals(Speech.words, Speech.plain(transcribe()))
            assertNoLeftovers()
        } finally {
            app.models.find(model.id)?.let(app.models::delete)
        }
    }

    /** As a file manager or a browser does it. */
    @Test fun fileOpenedWithTheAppIsImported() {
        assumeTrue(Build.VERSION.SDK_INT >= 29)
        assumeTrue("push en-fa.tzf.gz to /data/local/tmp", good.canRead())
        val downloads = Phone.context.contentResolver
        fun download(name: String, write: (OutputStream) -> Unit): Uri {
            val about = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, "application/octet-stream")
            }
            return downloads.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, about)!!.also { downloads.openOutputStream(it)!!.use(write) }
        }
        fun open(file: Uri) = Phone.context.startActivity(
            Intent(Intent.ACTION_VIEW).setDataAndType(file, "application/octet-stream").setPackage(Phone.context.packageName)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION),
        )
        val model = download("test-opened.tzf.gz") { out -> good.inputStream().use { it.copyTo(out) } }
        val other = download("test-photo.bin") { it.write(ByteArray(100)) }
        try {
            open(model)
            Phone.find(Phone.text(R.string.import_done).substringAfter("%1\$s "), 60)
            assertEquals("test-opened.tzf", app.models.selected()?.id)
            open(other)
            Phone.find(R.string.import_not_a_model)
            assertEquals("test-opened.tzf", app.models.selected()?.id)
        } finally {
            downloads.delete(model, null, null)
            downloads.delete(other, null, null)
            Phone.device.pressHome()
        }
    }

    @Test fun modelThatNoLongerLoadsIsReplacedByTheIncludedOne() {
        val broken = File(File(Phone.context.noBackupFilesDir, "models"), "test-damaged.tzf").also { it.writeText("TZF7 damaged") }
        val store = ModelStore(Phone.context)
        assertTrue(store.models.value.any { it.id == broken.name })
        // The app learns about it as it would after a restart.
        app.models.javaClass.getDeclaredMethod("refresh").apply { isAccessible = true }.invoke(app.models)
        app.models.select(broken.name)
        assertEquals(Speech.words, Speech.plain(transcribe()))
        assertNotNull(app.engine.problem.value)
        assertEquals(ModelStore.INCLUDED_ID, app.models.selected()?.id)
    }

    @Test fun modelThatEndsTheAppTwiceIsAvoided() {
        assumeTrue("push en-fa.tzf.gz to /data/local/tmp", good.canRead())
        assertTrue(import(file("test-deadly.tzf.gz") { good.copyTo(it) }) is State.Done)
        val notes = Phone.context.getSharedPreferences("models", 0)
        // What is on disk when the app dies in the middle of loading.
        fun dieWhileLoading() = notes.edit().putString("loading", "test-deadly.tzf").commit()
        dieWhileLoading()
        assertNull("once can be bad luck", ModelStore(Phone.context).takeDeadlyModel())
        dieWhileLoading()
        val next = ModelStore(Phone.context)
        assertEquals("test-deadly.tzf", next.takeDeadlyModel()?.id)
        assertEquals(ModelStore.INCLUDED_ID, next.selected()?.id)
        assertNull(ModelStore(Phone.context).takeDeadlyModel())
    }

    @Test fun modelInfoIsKnown() = runBlocking {
        val info = app.models.info(app.models.included)!!
        assertEquals(listOf("en", "ru", "uk"), info.languages)
    }

    @Test fun speedTest() {
        app.speedTest.start()
        val result = runBlocking { withTimeout(60_000) { app.speedTest.state.first { it !is SpeedTest.State.Running } } } as SpeedTest.State.Done
        assertEquals(11f, result.audioSeconds, 0.1f)
        assertEquals(Speech.words, Speech.plain(result.text))
        println("speed: ${result.seconds}, ${result.details}")
        app.speedTest.reset()
    }

    private fun java.io.InputStream.readNBytesCompat(count: Int): ByteArray {
        val out = ByteArray(count)
        var at = 0
        while (at < count) at += read(out, at, count - at).also { check(it > 0) }
        return out
    }

}
