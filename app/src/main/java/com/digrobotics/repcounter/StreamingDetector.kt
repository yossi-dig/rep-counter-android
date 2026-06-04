package com.digrobotics.repcounter

import java.util.ArrayDeque
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Real-time band-limited spectral-flux onset detector.
 *
 * Push raw mono PCM samples via [pushAudio]. The detector hops along internally,
 * maintains a rolling adaptive threshold (median + k * MAD over the last ~0.4s
 * of flux history), and queues detected squeeze/release events along with
 * downsampled spectrogram columns + flux samples for the UI.
 *
 * Direct port of the Python prototype's StreamingDetector. Single-threaded by
 * contract: only the audio thread calls pushAudio/drain*. The UI thread reads
 * via the public copy-on-call drain methods, which take a lock.
 */
class StreamingDetector(profile: Profile) {

    @Volatile var profile: Profile = profile
        private set

    private val fs: Int = profile.sampleRate
    private val hop: Int = profile.hop
    private val nFft: Int = profile.nFft
    private val nBins: Int = nFft / 2 + 1

    // FFT setup
    private val fft = SimpleFft(nFft)
    private val fftIn = FloatArray(nFft)
    private val fftOutRe = FloatArray(nFft)
    private val fftOutIm = FloatArray(nFft)

    // Hann window
    private val window: FloatArray = FloatArray(nFft) { i ->
        (0.5 * (1.0 - cos(2.0 * Math.PI * i / (nFft - 1)))).toFloat()
    }

    // Frequency bin centers
    private val freqs: FloatArray = FloatArray(nBins) { i -> i * fs.toFloat() / nFft }

    // Band masks (recomputed when profile changes)
    private var sqMask: BooleanArray = computeMask(profile.squeezeBandLo, profile.squeezeBandHi)
    private var rlMask: BooleanArray = computeMask(profile.releaseBandLo, profile.releaseBandHi)

    // Rolling audio buffer of length nFft, plus a tiny pending tail
    private val audioBuf = FloatArray(nFft)
    private var pending: FloatArray = FloatArray(0)

    // Previous-frame magnitudes (for flux diff)
    private var prevMag: FloatArray? = null

    // Adaptive-threshold history (~0.4s)
    private val nThrWin: Int = max(8, (0.4f * fs / hop).toInt())
    private val sqFluxHist = FloatRing(nThrWin)
    private val rlFluxHist = FloatRing(nThrWin)

    // Peak detection: keep last 3 flux samples to confirm middle is a local peak
    private val sqRecent = ArrayDeque<FloatArray>(3)   // each: [t, flux, thr]
    private val rlRecent = ArrayDeque<FloatArray>(3)

    // Slow-decay running maxima for normalization (keeps flux in ~[0,1])
    private var sqMax = 1e-6f
    private var rlMax = 1e-6f

    private var lastSqTime = -1e9f
    private var lastRlTime = -1e9f

    var currentTime: Float = 0f
        private set

    // Spectrogram display bins (log-ish: linear 0..10 kHz)
    private val specNBins = 96
    private val specMaxHz = 10_000f
    private val specBinIndices: Array<IntArray>

    init {
        val edges = FloatArray(specNBins + 1) { i -> specMaxHz * i / specNBins }
        specBinIndices = Array(specNBins) { i ->
            val lo = edges[i]; val hi = edges[i + 1]
            (0 until nBins).filter { freqs[it] in lo..hi }.toIntArray()
        }
    }

    // === Output queues (drained by UI) ===
    data class Event(val timeSec: Float, val kind: Kind, val strength: Float) {
        enum class Kind { SQUEEZE, RELEASE }
    }
    data class FluxSample(
        val timeSec: Float,
        val sqFlux: Float, val sqThr: Float,
        val rlFlux: Float, val rlThr: Float,
    )
    data class SpecColumn(val timeSec: Float, val magnitudesDb: FloatArray)

    private val pendingEvents = ArrayDeque<Event>()
    private val pendingFlux = ArrayDeque<FluxSample>()
    private val pendingSpec = ArrayDeque<SpecColumn>()
    private val outputLock = Any()

    // === Public API ===

    fun updateProfile(newProfile: Profile) {
        // Rebuild band masks if bands changed
        profile = newProfile
        sqMask = computeMask(newProfile.squeezeBandLo, newProfile.squeezeBandHi)
        rlMask = computeMask(newProfile.releaseBandLo, newProfile.releaseBandHi)
    }

    fun pushAudio(samples: FloatArray, offset: Int = 0, length: Int = samples.size) {
        // Concatenate any pending tail
        val total = if (pending.isEmpty()) length else pending.size + length
        val src: FloatArray
        val srcOffset: Int
        if (pending.isEmpty()) {
            src = samples; srcOffset = offset
        } else {
            src = FloatArray(total)
            System.arraycopy(pending, 0, src, 0, pending.size)
            System.arraycopy(samples, offset, src, pending.size, length)
            srcOffset = 0
            pending = FloatArray(0)
        }

        var pos = srcOffset
        val end = srcOffset + total
        while (end - pos >= hop) {
            // Shift audioBuf left by hop, copy in next hop samples
            System.arraycopy(audioBuf, hop, audioBuf, 0, nFft - hop)
            System.arraycopy(src, pos, audioBuf, nFft - hop, hop)
            pos += hop
            currentTime += hop.toFloat() / fs
            processFrame()
        }
        // Save remainder
        if (end - pos > 0) {
            pending = FloatArray(end - pos)
            System.arraycopy(src, pos, pending, 0, end - pos)
        }
    }

    fun drainEvents(): List<Event> = synchronized(outputLock) {
        val out = pendingEvents.toList(); pendingEvents.clear(); out
    }

    fun drainFlux(): List<FluxSample> = synchronized(outputLock) {
        val out = pendingFlux.toList(); pendingFlux.clear(); out
    }

    fun drainSpec(): List<SpecColumn> = synchronized(outputLock) {
        val out = pendingSpec.toList(); pendingSpec.clear(); out
    }

    // === Internals ===

    private fun computeMask(lo: Float, hi: Float): BooleanArray =
        BooleanArray(nBins) { freqs[it] in lo..hi }

    private fun processFrame() {
        // Window + FFT
        for (i in 0 until nFft) fftIn[i] = audioBuf[i] * window[i]
        fft.forward(fftIn, fftOutRe, fftOutIm)
        // Magnitude per real-spectrum bin
        val mag = FloatArray(nBins)
        for (i in 0 until nBins) {
            val re = fftOutRe[i]; val im = fftOutIm[i]
            mag[i] = sqrt(re * re + im * im)
        }

        val prev = prevMag
        if (prev == null) {
            prevMag = mag
            return
        }

        // Positive-difference flux summed over each band
        var sqRaw = 0f; var rlRaw = 0f
        for (i in 0 until nBins) {
            val d = mag[i] - prev[i]
            if (d > 0f) {
                if (sqMask[i]) sqRaw += d
                if (rlMask[i]) rlRaw += d
            }
        }
        prevMag = mag

        // Slow-decay running max for normalization
        sqMax = max(sqMax * 0.9995f, sqRaw)
        rlMax = max(rlMax * 0.9995f, rlRaw)
        val sqFlux = sqRaw / (sqMax + 1e-9f)
        val rlFlux = rlRaw / (rlMax + 1e-9f)

        sqFluxHist.add(sqFlux)
        rlFluxHist.add(rlFlux)

        val p = profile
        val sqThr = adaptiveThr(sqFluxHist, p.sqKMad, p.sqFloor)
        val rlThr = adaptiveThr(rlFluxHist, p.rlKMad, p.rlFloor)

        val t = currentTime

        // Spectrogram column: sum within each display bin, dB
        val col = FloatArray(specNBins)
        for (i in 0 until specNBins) {
            var s = 0f
            for (idx in specBinIndices[i]) s += mag[idx]
            col[i] = (20.0 * ln(s + 1e-6) / ln(10.0)).toFloat()
        }

        synchronized(outputLock) {
            pendingFlux.add(FluxSample(t, sqFlux, sqThr, rlFlux, rlThr))
            pendingSpec.add(SpecColumn(t, col))
        }

        maybeEmit(false, t, sqFlux, sqThr, sqRecent, p.sqRefractorySec)
        maybeEmit(true,  t, rlFlux, rlThr, rlRecent, p.rlRefractorySec)
    }

    private fun adaptiveThr(hist: FloatRing, kMad: Float, floor: Float): Float {
        if (hist.size < 8) return floor
        val a = hist.toArray()
        // sort copy for median
        val sorted = a.copyOf().also { it.sort() }
        val med = sorted[sorted.size / 2]
        val devs = FloatArray(a.size) { kotlin.math.abs(a[it] - med) }
        devs.sort()
        val mad = devs[devs.size / 2]
        return max(floor, med + kMad * mad)
    }

    private fun maybeEmit(
        isRelease: Boolean,
        t: Float,
        flux: Float,
        thr: Float,
        recent: ArrayDeque<FloatArray>,
        refractory: Float,
    ) {
        recent.addLast(floatArrayOf(t, flux, thr))
        if (recent.size > 3) recent.removeFirst()
        if (recent.size < 3) return

        val it = recent.iterator()
        val r0 = it.next(); val r1 = it.next(); val r2 = it.next()
        val f0 = r0[1]; val t1 = r1[0]; val f1 = r1[1]; val thr1 = r1[2]; val f2 = r2[1]
        if (!(f1 > thr1 && f1 > f0 && f1 >= f2)) return

        val last = if (isRelease) lastRlTime else lastSqTime
        if (t1 - last < refractory) return

        if (isRelease && kotlin.math.abs(t1 - lastSqTime) < profile.coincidenceSec) return

        if (isRelease) lastRlTime = t1 else lastSqTime = t1
        synchronized(outputLock) {
            pendingEvents.add(
                Event(t1, if (isRelease) Event.Kind.RELEASE else Event.Kind.SQUEEZE, f1)
            )
        }
    }

    /** Tiny ring buffer for floats with a snapshot toArray(). */
    private class FloatRing(val capacity: Int) {
        private val buf = FloatArray(capacity)
        private var head = 0
        var size = 0; private set

        fun add(v: Float) {
            buf[head] = v
            head = (head + 1) % capacity
            if (size < capacity) size++
        }
        fun toArray(): FloatArray {
            val out = FloatArray(size)
            if (size < capacity) {
                System.arraycopy(buf, 0, out, 0, size)
            } else {
                System.arraycopy(buf, head, out, 0, capacity - head)
                System.arraycopy(buf, 0, out, capacity - head, head)
            }
            return out
        }
    }
}
