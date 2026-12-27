package dev.notune.transcribe.audio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import java.io.Closeable
import java.io.IOException

/** A source of 16 kHz mono sound. */
fun interface AudioInput {
    /** Starts recording. Throws [IOException] when that is not possible. */
    fun open(): Stream

    interface Stream : Closeable {
        /** Fills [buffer] completely and returns true, or returns false at the end. */
        fun read(buffer: ShortArray): Boolean
    }
}

/** The microphone. */
class Microphone(private val context: Context) : AudioInput {
    @SuppressLint("MissingPermission")  // open() reports a missing permission as an IOException
    override fun open(): AudioInput.Stream {
        val format = AudioFormat.Builder()
            .setSampleRate(RATE)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
            .build()
        val smallest = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        for (source in intArrayOf(MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.MIC)) {
            val record = try {
                AudioRecord.Builder()
                    .setAudioSource(source)
                    .setAudioFormat(format)
                    .setBufferSizeInBytes(maxOf(smallest, 2 * RATE))  // a second of patience
                    .apply { if (Build.VERSION.SDK_INT >= 31) setContext(context) }
                    .build()
            } catch (_: Exception) {
                continue
            }
            if (record.state == AudioRecord.STATE_INITIALIZED) {
                try {
                    record.startRecording()
                    if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) return RecordStream(record)
                } catch (_: IllegalStateException) {
                    // Try the next source.
                }
            }
            record.release()
        }
        throw IOException("The microphone is not available")
    }

    companion object {
        const val RATE = 16_000
    }
}

internal class RecordStream(private val record: AudioRecord) : AudioInput.Stream {
    override fun read(buffer: ShortArray): Boolean {
        var done = 0
        while (done < buffer.size) {
            val n = record.read(buffer, done, buffer.size - done)
            if (n <= 0) return false
            done += n
        }
        return true
    }

    override fun close() {
        runCatching { record.stop() }
        record.release()
    }
}
