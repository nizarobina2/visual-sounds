package com.visualsounds.app

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Fixed-size, allocation-free DSP loop. Every 256 stereo samples (~5.3 ms) it
 * splits the mix into three bands, detects transients, throws away anything
 * panned dead-center (the player's own sounds), and reports everything else
 * as a directional cue for the overlay.
 *
 * Angle convention: degrees, 0 = straight ahead (screen up), negative = left,
 * positive = right, +/-90 = hard left/right.
 */
class DspEngine {

    companion object {
        const val SAMPLE_RATE = 48000
        const val FRAME = 256

        const val MAX_CUES = 12
        const val CUE_LIFE_FRAMES = 66

        const val BAND_GUNFIRE = 0
        const val BAND_FOOTSTEP = 1
        const val BAND_HIGH = 2

        private const val ONSET_RATIO = 1.7f
        private const val SUSTAIN_RATIO = 3.0f
        private const val RMS_FLOOR = 0.0016f
        private const val CENTER_GATE = 0.14f
        private const val MERGE_DEGREES = 28f
        private const val REAR_GUESS = false
        private const val REAR_TILT = 0.78f
        private const val PEAK_DECAY = 0.88f
        private const val SLOW_RATE = 0.03f
        private const val STRENGTH_FLOOR_DB = 55f
        private const val STRENGTH_RANGE_DB = 35f
    }

    private class Biquad {
        var b0 = 0f
        var b1 = 0f
        var b2 = 0f
        var a1 = 0f
        var a2 = 0f
        var z1 = 0f
        var z2 = 0f

        fun setLowpass(sampleRate: Float, freq: Float, q: Float) {
            val w0 = 2.0 * Math.PI * freq / sampleRate
            val c = cos(w0).toFloat()
            val alpha = (sin(w0) / (2.0 * q)).toFloat()
            val a0 = 1f + alpha
            b0 = ((1f - c) / 2f) / a0
            b1 = (1f - c) / a0
            b2 = ((1f - c) / 2f) / a0
            a1 = (-2f * c) / a0
            a2 = (1f - alpha) / a0
        }

        fun setHighpass(sampleRate: Float, freq: Float, q: Float) {
            val w0 = 2.0 * Math.PI * freq / sampleRate
            val c = cos(w0).toFloat()
            val alpha = (sin(w0) / (2.0 * q)).toFloat()
            val a0 = 1f + alpha
            b0 = ((1f + c) / 2f) / a0
            b1 = (-(1f + c)) / a0
            b2 = ((1f + c) / 2f) / a0
            a1 = (-2f * c) / a0
            a2 = (1f - alpha) / a0
        }

        fun process(x: Float): Float {
            val y = b0 * x + z1
            z1 = b1 * x - a1 * y + z2
            z2 = b2 * x - a2 * y
            return y
        }
    }

    private val lpL = Biquad()
    private val lpR = Biquad()
    private val hpL = Biquad()
    private val hpR = Biquad()

    private val cueAngle = FloatArray(MAX_CUES)
    private val cueStrength = FloatArray(MAX_CUES)
    private val cueBand = IntArray(MAX_CUES)
    private val cueLife = IntArray(MAX_CUES)

    private val fastPeak = FloatArray(3)
    private val slowAvg = FloatArray(3)
    private val eL = FloatArray(3)
    private val eR = FloatArray(3)

    init {
        val sr = SAMPLE_RATE.toFloat()
        lpL.setLowpass(sr, 500f, 0.707f)
        lpR.setLowpass(sr, 500f, 0.707f)
        hpL.setHighpass(sr, 3000f, 0.707f)
        hpR.setHighpass(sr, 3000f, 0.707f)
    }

    @Synchronized
    fun process(input: FloatArray, floatCount: Int) {
        val frames = min(floatCount / 2, FRAME)

        for (i in 0 until frames) {
            val xl = input[i * 2]
            val xr = input[i * 2 + 1]
            val fl = lpL.process(xl)
            val fh = hpL.process(xl)
            val fm = xl - fl - fh
            val fr = lpR.process(xr)
            val frh = hpR.process(xr)
            val frm = xr - fr - frh
            eL[0] += fl * fl
            eL[1] += fm * fm
            eL[2] += fh * fh
            eR[0] += fr * fr
            eR[1] += frm * frm
            eR[2] += frh * frh
        }

        for (i in 0 until MAX_CUES) {
            if (cueLife[i] > 0) cueLife[i]--
        }

        for (band in 0..2) {
            val el = eL[band] / frames
            val er = eR[band] / frames
            eL[band] = 0f
            eR[band] = 0f
            val total = el + er

            fastPeak[band] = if (total > fastPeak[band]) total else fastPeak[band] * PEAK_DECAY
            slowAvg[band] += (total - slowAvg[band]) * SLOW_RATE

            if (total < 1e-10f) continue
            val rms = sqrt(total)
            if (rms < RMS_FLOOR) continue

            val onset = total > slowAvg[band] * ONSET_RATIO
            val sustained = total > slowAvg[band] * SUSTAIN_RATIO
            if (!onset && !sustained) continue

            val share = er / total
            val centerBias = abs(share - 0.5f)
            if (centerBias < CENTER_GATE) continue

            var angle = (share - 0.5f) * 180f

            if (REAR_GUESS && band == 0 &&
                slowAvg[0] > REAR_TILT * (slowAvg[1] + slowAvg[2] + 1e-12f)
            ) {
                angle = if (angle > 0f) 180f - angle else -180f - angle
            }

            val db = 20f * log10(rms)
            val strength = ((db + STRENGTH_FLOOR_DB) / STRENGTH_RANGE_DB).coerceIn(0f, 1f)

            addOrUpdate(angle, strength, band)
        }
    }

    private fun addOrUpdate(angle: Float, strength: Float, band: Int) {
        for (i in 0 until MAX_CUES) {
            if (cueLife[i] > 0 && cueBand[i] == band && abs(cueAngle[i] - angle) < MERGE_DEGREES) {
                cueAngle[i] = cueAngle[i] * 0.6f + angle * 0.4f
                if (strength > cueStrength[i]) cueStrength[i] = strength
                cueLife[i] = CUE_LIFE_FRAMES
                return
            }
        }
        var slot = -1
        for (i in 0 until MAX_CUES) {
            if (cueLife[i] <= 0) {
                slot = i
                break
            }
        }
        if (slot < 0) {
            slot = 0
            for (i in 1 until MAX_CUES) {
                if (cueStrength[i] < cueStrength[slot]) slot = i
            }
        }
        cueAngle[slot] = angle
        cueStrength[slot] = strength
        cueBand[slot] = band
        cueLife[slot] = CUE_LIFE_FRAMES
    }

    @Synchronized
    fun snapshot(dest: FloatArray): Int {
        var n = 0
        for (i in 0 until MAX_CUES) {
            if (cueLife[i] > 0 && n * 4 + 3 < dest.size) {
                dest[n * 4] = cueAngle[i]
                dest[n * 4 + 1] = cueStrength[i]
                dest[n * 4 + 2] = cueBand[i].toFloat()
                dest[n * 4 + 3] = cueLife[i].toFloat() / CUE_LIFE_FRAMES
                n++
            }
        }
        return n
    }
}
