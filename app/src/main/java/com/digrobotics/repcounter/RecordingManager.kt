package com.digrobotics.repcounter

import android.content.Context
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Captures a rolling N-second window of audio plus a synchronized event log,
 * so the user can press "Save" at any moment to dump the last minute of
 * detection behaviour for offline analysis.
 *
 * Output: a single .zip in <app-files>/recordings/ containing:
 *   - rep-rec-YYYYMMDD-HHMMSS.wav  (mono int16, sample-rate matches detector)
 *   - rep-rec-YYYYMMDD-HHMMSS.json (profile, events, summary, device info)
 *
 * Events are stored with timestamps in the detector's audio-clock domain,
 * then rewritten relative to the recording start time on save. So in the
 * shared bundle, t=0.000 is the start of the WAV.
 */
class RecordingManager(
    private val context: Context,
    private val sampleRate: Int = 48_000,
    bufferSec: Float = 60f,
) {
    data class TimedEvent(val timeSec: Float, val kind: String, val strength: Float)

    private val capacity: Int = (bufferSec * sampleRate).toInt()
    private val ring = ShortArray(capacity)
    private var writePos = 0
    private var samplesWritten: Long = 0L

    private val events = ArrayDeque<TimedEvent>()
    private val maxEvents = 2000
    private val eventsLock = Any()

    @Volatile var audioClock: Float = 0f
        private set

    /** Called from the audio thread for every chunk of float PCM samples. */
    fun pushAudio(samples: FloatArray, length: Int) {
        // Convert float [-1..1] to int16 and write into the ring buffer
        for (i in 0 until length) {
            val v = (samples[i].coerceIn(-1f, 1f) * 32_767f).toInt()
            ring[writePos] = v.toShort()
            writePos = (writePos + 1) % capacity
        }
        samplesWritten += length
        audioClock = samplesWritten.toFloat() / sampleRate
    }

    /** Called from the UI thread when the detector emits an event. */
    fun pushEvent(timeSec: Float, kind: String, strength: Float) {
        synchronized(eventsLock) {
            events.addLast(TimedEvent(timeSec, kind, strength))
            // Trim old (outside our audio window) and cap list length
            val cutoff = audioClock - capacity.toFloat() / sampleRate
            while (events.isNotEmpty() && events.first().timeSec < cutoff) events.removeFirst()
            while (events.size > maxEvents) events.removeFirst()
        }
    }

    fun reset() {
        writePos = 0
        samplesWritten = 0L
        audioClock = 0f
        synchronized(eventsLock) { events.clear() }
    }

    /**
     * Snapshot the current buffer + event log to disk. Returns the resulting zip file.
     * Safe to call from any thread.
     */
    fun save(
        profile: Profile,
        summary: Map<String, Any?>,
        note: String = "",
    ): File {
        // --- snapshot audio (copy out of ring buffer into a contiguous array) ---
        val n = minOf(samplesWritten, capacity.toLong()).toInt()
        val startSample = samplesWritten - n
        val recStartSec = startSample.toFloat() / sampleRate
        val audio = ShortArray(n)
        val readStart = ((writePos - n) % capacity + capacity) % capacity
        if (readStart + n <= capacity) {
            System.arraycopy(ring, readStart, audio, 0, n)
        } else {
            val firstPart = capacity - readStart
            System.arraycopy(ring, readStart, audio, 0, firstPart)
            System.arraycopy(ring, 0, audio, firstPart, n - firstPart)
        }

        // --- snapshot events, filter to those inside the audio window, rebase to t=0 ---
        val eventsSnap: List<TimedEvent>
        synchronized(eventsLock) { eventsSnap = events.toList() }
        val rebased = eventsSnap
            .filter { it.timeSec >= recStartSec }
            .map { TimedEvent(it.timeSec - recStartSec, it.kind, it.strength) }

        // --- paths ---
        val ts = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val baseDir = context.getExternalFilesDir(null) ?: context.filesDir
        val recDir = File(baseDir, "recordings").apply { mkdirs() }
        val wavName = "rep-rec-$ts.wav"
        val jsonName = "rep-rec-$ts.json"
        val zipFile = File(recDir, "rep-rec-$ts.zip")

        // --- build the json once (in memory) ---
        val jsonBytes = buildJson(profile, rebased, summary, ts, n, note).toByteArray()

        // --- write a single zip with WAV + JSON inside (no temp files on disk) ---
        ZipOutputStream(BufferedOutputStream(FileOutputStream(zipFile))).use { zip ->
            zip.putNextEntry(ZipEntry(jsonName))
            zip.write(jsonBytes)
            zip.closeEntry()

            zip.putNextEntry(ZipEntry(wavName))
            writeWavTo(zip, audio, sampleRate)
            zip.closeEntry()
        }

        return zipFile
    }

    /** List all saved recordings, newest first. */
    fun listRecordings(): List<File> {
        val baseDir = context.getExternalFilesDir(null) ?: context.filesDir
        val recDir = File(baseDir, "recordings")
        if (!recDir.isDirectory) return emptyList()
        return recDir.listFiles { f -> f.extension == "zip" }
            ?.sortedByDescending { it.lastModified() }
            ?: emptyList()
    }

    // -------- JSON --------
    private fun buildJson(
        profile: Profile,
        events: List<TimedEvent>,
        summary: Map<String, Any?>,
        ts: String,
        nSamples: Int,
        note: String,
    ): String {
        val root = JSONObject()
        root.put("version", 1)
        root.put("recorded_at", ts)
        root.put("device", "${Build.MANUFACTURER} ${Build.MODEL}")
        root.put("android_sdk", Build.VERSION.SDK_INT)
        root.put("app_version", appVersion())
        root.put("sample_rate", sampleRate)
        root.put("duration_sec", nSamples.toDouble() / sampleRate)
        root.put("note", note)

        val pj = JSONObject()
        pj.put("name", profile.name)
        pj.put("n_fft", profile.nFft)
        pj.put("hop", profile.hop)
        pj.put("squeeze_band_lo", profile.squeezeBandLo)
        pj.put("squeeze_band_hi", profile.squeezeBandHi)
        pj.put("release_band_lo", profile.releaseBandLo)
        pj.put("release_band_hi", profile.releaseBandHi)
        pj.put("sq_k_mad", profile.sqKMad)
        pj.put("sq_floor", profile.sqFloor)
        pj.put("rl_k_mad", profile.rlKMad)
        pj.put("rl_floor", profile.rlFloor)
        pj.put("sq_refractory_sec", profile.sqRefractorySec)
        pj.put("rl_refractory_sec", profile.rlRefractorySec)
        pj.put("coincidence_sec", profile.coincidenceSec)
        pj.put("set_timeout_sec", profile.setTimeoutSec)
        pj.put("quiet_timeout_sec", profile.quietTimeoutSec)
        root.put("profile", pj)

        val arr = JSONArray()
        for (e in events) {
            val o = JSONObject()
            o.put("t", String.format(Locale.US, "%.3f", e.timeSec).toDouble())
            o.put("kind", e.kind)
            o.put("strength", String.format(Locale.US, "%.3f", e.strength).toDouble())
            arr.put(o)
        }
        root.put("events", arr)

        val s = JSONObject()
        for ((k, v) in summary) s.put(k, v ?: JSONObject.NULL)
        root.put("summary", s)

        return root.toString(2)
    }

    private fun appVersion(): String = try {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        info.versionName ?: "?"
    } catch (_: Exception) { "?" }

    // -------- WAV writer (PCM 16-bit, mono) --------
    private fun writeWavTo(out: java.io.OutputStream, samples: ShortArray, sr: Int) {
        val dataBytes = samples.size * 2
        val d = DataOutputStream(out)
        d.writeBytes("RIFF")
        d.writeIntLE(36 + dataBytes)
        d.writeBytes("WAVE")
        d.writeBytes("fmt ")
        d.writeIntLE(16)         // fmt chunk size
        d.writeShortLE(1)        // PCM
        d.writeShortLE(1)        // mono
        d.writeIntLE(sr)
        d.writeIntLE(sr * 2)     // byte rate
        d.writeShortLE(2)        // block align
        d.writeShortLE(16)       // bits per sample
        d.writeBytes("data")
        d.writeIntLE(dataBytes)
        // Write samples LE in a bulk buffer
        val byteBuf = ByteArray(dataBytes)
        var idx = 0
        for (s in samples) {
            byteBuf[idx++] = (s.toInt() and 0xff).toByte()
            byteBuf[idx++] = ((s.toInt() shr 8) and 0xff).toByte()
        }
        d.write(byteBuf)
        d.flush()
    }

    private fun DataOutputStream.writeIntLE(v: Int) {
        write(v and 0xff); write((v shr 8) and 0xff)
        write((v shr 16) and 0xff); write((v shr 24) and 0xff)
    }
    private fun DataOutputStream.writeShortLE(v: Int) {
        write(v and 0xff); write((v shr 8) and 0xff)
    }
}
