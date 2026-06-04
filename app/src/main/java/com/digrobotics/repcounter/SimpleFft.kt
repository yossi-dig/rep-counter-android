package com.digrobotics.repcounter

import kotlin.math.cos
import kotlin.math.sin

/**
 * Simple radix-2 Cooley–Tukey FFT for real input. Operates in place on
 * interleaved complex arrays (re, im, re, im, ...).
 *
 * Size must be a power of 2. For 1024 points this is ~30–50 µs on a mid-range
 * phone — fast enough for our 187 frames/sec target with headroom.
 */
class SimpleFft(val n: Int) {
    init {
        require(n > 0 && n and (n - 1) == 0) { "FFT size must be a power of 2, got $n" }
    }

    private val cosTable: FloatArray
    private val sinTable: FloatArray
    private val bitRevIndices: IntArray

    init {
        val half = n / 2
        cosTable = FloatArray(half)
        sinTable = FloatArray(half)
        for (i in 0 until half) {
            val angle = -2.0 * Math.PI * i / n
            cosTable[i] = cos(angle).toFloat()
            sinTable[i] = sin(angle).toFloat()
        }
        bitRevIndices = IntArray(n)
        val nBits = Integer.numberOfTrailingZeros(n)
        for (i in 0 until n) {
            bitRevIndices[i] = Integer.reverse(i) ushr (32 - nBits)
        }
    }

    /**
     * Compute the FFT of [real] into [outRe] and [outIm], length n.
     * Output is the full complex spectrum (bin 0..n/2 is the usable range for real input).
     */
    fun forward(real: FloatArray, outRe: FloatArray, outIm: FloatArray) {
        require(real.size == n && outRe.size == n && outIm.size == n)

        // Bit-reversal permutation
        for (i in 0 until n) {
            outRe[bitRevIndices[i]] = real[i]
            outIm[bitRevIndices[i]] = 0f
        }

        var size = 2
        while (size <= n) {
            val half = size / 2
            val tableStep = n / size
            var i = 0
            while (i < n) {
                var k = 0
                for (j in i until i + half) {
                    val tCos = cosTable[k]
                    val tSin = sinTable[k]
                    val pRe = outRe[j + half]
                    val pIm = outIm[j + half]
                    val tpRe = pRe * tCos - pIm * tSin
                    val tpIm = pRe * tSin + pIm * tCos
                    outRe[j + half] = outRe[j] - tpRe
                    outIm[j + half] = outIm[j] - tpIm
                    outRe[j] = outRe[j] + tpRe
                    outIm[j] = outIm[j] + tpIm
                    k += tableStep
                }
                i += size
            }
            size *= 2
        }
    }
}
