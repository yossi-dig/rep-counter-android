package com.digrobotics.repcounter

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import androidx.core.content.ContextCompat
import kotlin.concurrent.thread

/**
 * Audio capture engine.
 *
 * Opens AudioRecord at the detector's sample rate, reads on a background thread,
 * pushes float PCM into the StreamingDetector (for live analysis) and the
 * RecordingManager (for debug snapshots). The detector emits events and
 * spectrogram columns which the UI drains on its own timer.
 */
class AudioEngine(
    private val context: Context,
    private val detector: StreamingDetector,
    private val recorder: RecordingManager? = null,
) {
    @Volatile private var running = false
    private var thread: Thread? = null
    private var record: AudioRecord? = null

    fun hasPermission(): Boolean = ContextCompat.checkSelfPermission(
        context, Manifest.permission.RECORD_AUDIO
    ) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    fun start() {
        if (running) return
        if (!hasPermission()) {
            Log.w(TAG, "Cannot start: RECORD_AUDIO permission not granted")
            return
        }
        val sampleRate = detector.profile.sampleRate
        val channelConfig = AudioFormat.CHANNEL_IN_MONO
        val audioFormat = AudioFormat.ENCODING_PCM_FLOAT

        val minBuf = AudioRecord.getMinBufferSize(sampleRate, channelConfig, audioFormat)
        if (minBuf <= 0) {
            Log.e(TAG, "AudioRecord.getMinBufferSize returned $minBuf")
            return
        }
        // Generous internal buffer (~200 ms) to absorb scheduling jitter
        val bufBytes = maxOf(minBuf, sampleRate * 4 / 5) // 200 ms of float
        val ar = AudioRecord(
            MediaRecorder.AudioSource.UNPROCESSED.takeIf { sourceSupportsUnprocessed() }
                ?: MediaRecorder.AudioSource.VOICE_RECOGNITION,
            sampleRate, channelConfig, audioFormat, bufBytes
        )
        if (ar.state != AudioRecord.STATE_INITIALIZED) {
            Log.e(TAG, "AudioRecord failed to initialize")
            ar.release()
            return
        }
        record = ar
        running = true
        ar.startRecording()

        thread = thread(name = "rep-audio", isDaemon = true) {
            val chunk = FloatArray(512)
            while (running) {
                val n = ar.read(chunk, 0, chunk.size, AudioRecord.READ_BLOCKING)
                if (n > 0) {
                    detector.pushAudio(chunk, 0, n)
                    recorder?.pushAudio(chunk, n)
                } else if (n < 0) {
                    Log.e(TAG, "AudioRecord.read returned $n")
                    break
                }
            }
            try { ar.stop() } catch (_: IllegalStateException) {}
            ar.release()
        }
    }

    fun stop() {
        running = false
        thread?.join(500)
        thread = null
        record = null
    }

    private fun sourceSupportsUnprocessed(): Boolean {
        // UNPROCESSED requires manufacturer support; many phones lie. VOICE_RECOGNITION
        // is the safest fallback — it has minimal preprocessing on most devices.
        return android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N
    }

    companion object { private const val TAG = "AudioEngine" }
}
