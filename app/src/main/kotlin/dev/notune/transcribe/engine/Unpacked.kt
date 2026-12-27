package dev.notune.transcribe.engine

import android.content.Context
import dev.notune.transcribe.writeSafely
import java.io.File
import java.util.zip.GZIPInputStream

/** The compressed model files inside the app, as real files. tinyasr reads nothing else. */
internal object Unpacked {
    const val MODEL = "model/included.tzgz"
    const val VAD = "model/vad.tzgz"

    /** Unpacks [asset] on its first use after an installation or update of the app. */
    @Synchronized
    fun file(context: Context, asset: String): File {
        val installed = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
        val folder = File(context.noBackupFilesDir, "unpacked")
        val suffix = "-" + asset.substringAfterLast('/')
        val target = File(folder, "$installed$suffix")
        if (!target.exists()) {
            folder.mkdirs()
            folder.listFiles { file -> file.name.endsWith(suffix) }?.forEach(File::delete)
            val part = File(folder, "part$suffix")
            GZIPInputStream(context.assets.open(asset)).use { source -> part.writeSafely { source.copyTo(it) } }
            check(part.renameTo(target)) { "Cannot store $asset" }
        }
        return target
    }
}
