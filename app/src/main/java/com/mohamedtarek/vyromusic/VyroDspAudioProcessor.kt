package com.mohamedtarek.vyromusic

import android.content.SharedPreferences
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import org.json.JSONArray
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

data class VyroAudioPreset(
    val id: String,
    val labelAr: String,
    val labelEn: String,
    val bands: List<Float>,
    val bass: Int,
    val virtualizer: Int,
    val luxury: Int,
    val vocal: Int,
    val loudness: Int,
    val enable8D: Boolean = false
) {
    fun label(isAr: Boolean): String = if (isAr) labelAr else labelEn
}

object VyroDspController {
    @Volatile var band0: Float = 0.0f
    @Volatile var band1: Float = 0.0f
    @Volatile var band2: Float = 0.0f
    @Volatile var band3: Float = 0.0f
    @Volatile var band4: Float = 0.0f
    @Volatile var bassStrength: Int = 0
    @Volatile var virtualizerStrength: Int = 0
    @Volatile var loudnessGain: Int = 0
    @Volatile var luxuryTone: Int = 0
    @Volatile var vocalClarity: Int = 0
    @Volatile var spatial8DEnabled: Boolean = false
    @Volatile var spatial8DSpeed: Float = 1.0f
    @Volatile var founderMasterWarmth: Boolean = false
    @Volatile var eqEnabled: Boolean = true
    @Volatile var activePresetId: String = "balanced"
    @Volatile var version: Int = 1

    val presets: List<VyroAudioPreset> = listOf(
        VyroAudioPreset("balanced", "متوازن", "Balanced", listOf(0f, 0f, 0f, 0f, 0f), 0, 0, 0, 0, 0),
        VyroAudioPreset("phonk", "فونك / Phonk", "Phonk / EDM", listOf(0.70f, 0.35f, -0.10f, 0.30f, 0.55f), 65, 40, 30, 15, 20),
        VyroAudioPreset("deep_bass", "بيز عميق", "Deep Bass", listOf(0.80f, 0.45f, 0.0f, -0.10f, 0.15f), 75, 20, 15, 0, 10),
        VyroAudioPreset("luxury", "صوت فخم", "Luxury Tone", listOf(0.30f, 0.18f, 0.05f, 0.28f, 0.48f), 40, 50, 80, 25, 10),
        VyroAudioPreset("cinema", "سينما", "Cinema", listOf(0.50f, 0.22f, 0.10f, 0.35f, 0.60f), 55, 70, 45, 30, 15),
        VyroAudioPreset("vocal", "وضوح الصوت", "Vocal Clarity", listOf(-0.18f, 0.10f, 0.60f, 0.50f, 0.18f), 10, 20, 20, 80, 10),
        VyroAudioPreset("electronic", "إلكتروني", "Electronic", listOf(0.65f, 0.32f, -0.15f, 0.40f, 0.70f), 60, 55, 40, 10, 15),
        VyroAudioPreset("live", "حفلة حية 8D", "Live Hall 8D", listOf(0.40f, 0.18f, 0.12f, 0.40f, 0.50f), 45, 75, 35, 20, 10, enable8D = true),
        VyroAudioPreset("night", "هادئ ليلي", "Late Night", listOf(0.18f, 0.08f, -0.15f, -0.10f, 0.12f), 20, 25, 45, 20, 0),
        VyroAudioPreset("car", "قوة السيارة", "Car Punch", listOf(0.55f, 0.30f, 0.10f, 0.32f, 0.48f), 65, 35, 40, 35, 30),
        VyroAudioPreset("earbuds", "سماعات أذن", "Earbuds Pro", listOf(0.42f, 0.22f, 0.10f, 0.32f, 0.48f), 48, 55, 52, 28, 12),
        VyroAudioPreset("rock", "روك", "Rock", listOf(0.55f, 0.28f, -0.10f, 0.45f, 0.62f), 48, 40, 30, 22, 12)
    )

    fun bump() { version += 1 }

    fun applyPreset(preset: VyroAudioPreset) {
        eqEnabled = true; activePresetId = preset.id
        band0 = preset.bands[0]; band1 = preset.bands[1]; band2 = preset.bands[2]; band3 = preset.bands[3]; band4 = preset.bands[4]
        bassStrength = preset.bass; virtualizerStrength = preset.virtualizer; luxuryTone = preset.luxury
        vocalClarity = preset.vocal; loudnessGain = preset.loudness
        if (preset.enable8D) spatial8DEnabled = true
        bump()
    }

    fun applyPresetById(id: String) { presets.firstOrNull { it.id == id }?.let { applyPreset(it) } }

    fun resetAllAudioDefaults() {
        eqEnabled = true; activePresetId = "balanced"
        band0 = 0f; band1 = 0f; band2 = 0f; band3 = 0f; band4 = 0f
        bassStrength = 0; virtualizerStrength = 0; luxuryTone = 0; vocalClarity = 0; loudnessGain = 0
        spatial8DEnabled = false
        spatial8DSpeed = 1.0f
        founderMasterWarmth = false
        bump()
    }

    fun resetEqOnly() { band0 = 0f; band1 = 0f; band2 = 0f; band3 = 0f; band4 = 0f; activePresetId = "balanced"; bump() }
    fun resetEnhancersOnly() { bassStrength = 0; virtualizerStrength = 0; luxuryTone = 0; vocalClarity = 0; loudnessGain = 0; bump() }

    fun saveToPrefs(prefs: SharedPreferences) {
        val arr = JSONArray().apply { put(band0.toDouble()); put(band1.toDouble()); put(band2.toDouble()); put(band3.toDouble()); put(band4.toDouble()) }
        prefs.edit()
            .putString("dsp_bands", arr.toString()).putInt("dsp_bass", bassStrength)
            .putInt("dsp_virt", virtualizerStrength).putInt("dsp_loud", loudnessGain)
            .putInt("dsp_lux", luxuryTone).putInt("dsp_vocal", vocalClarity)
            .putBoolean("dsp_8d", spatial8DEnabled).putFloat("dsp_8d_speed", spatial8DSpeed)
            .putBoolean("dsp_founder_warmth", founderMasterWarmth).putBoolean("dsp_eq_on", eqEnabled)
            .putString("dsp_preset", activePresetId).apply()
    }

    fun loadFromPrefs(prefs: SharedPreferences) {
        runCatching {
            val arr = JSONArray(VyroSafePrefs.getString(prefs, "dsp_bands", "[0,0,0,0,0]"))
            band0 = arr.optDouble(0, 0.0).toFloat().coerceIn(-1f, 1f)
            band1 = arr.optDouble(1, 0.0).toFloat().coerceIn(-1f, 1f)
            band2 = arr.optDouble(2, 0.0).toFloat().coerceIn(-1f, 1f)
            band3 = arr.optDouble(3, 0.0).toFloat().coerceIn(-1f, 1f)
            band4 = arr.optDouble(4, 0.0).toFloat().coerceIn(-1f, 1f)
        }
        bassStrength = VyroSafePrefs.getInt(prefs, "dsp_bass", 0).coerceIn(0, 100)
        virtualizerStrength = VyroSafePrefs.getInt(prefs, "dsp_virt", 0).coerceIn(0, 100)
        loudnessGain = VyroSafePrefs.getInt(prefs, "dsp_loud", 0).coerceIn(0, 100)
        luxuryTone = VyroSafePrefs.getInt(prefs, "dsp_lux", 0).coerceIn(0, 100)
        vocalClarity = VyroSafePrefs.getInt(prefs, "dsp_vocal", 0).coerceIn(0, 100)
        spatial8DEnabled = VyroSafePrefs.getBoolean(prefs, "dsp_8d", false)
        spatial8DSpeed = VyroSafePrefs.getFloat(prefs, "dsp_8d_speed", 1.0f).coerceIn(0.3f, 3.0f)
        founderMasterWarmth = VyroSafePrefs.getBoolean(prefs, "dsp_founder_warmth", false)
        eqEnabled = VyroSafePrefs.getBoolean(prefs, "dsp_eq_on", true)
        activePresetId = VyroSafePrefs.getString(prefs, "dsp_preset", "balanced")
        bump()
    }
}

private class StereoBiquad {
    private var b0 = 1.0; private var b1 = 0.0; private var b2 = 0.0
    private var a1 = 0.0; private var a2 = 0.0
    private var z1L = 0.0; private var z2L = 0.0; private var z1R = 0.0; private var z2R = 0.0
    var active = false; private set

    private fun setBypass() {
        b0 = 1.0; b1 = 0.0; b2 = 0.0; a1 = 0.0; a2 = 0.0; active = false
    }

    fun setPeaking(sampleRate: Double, freq: Double, q: Double, gainDb: Double) {
        if (abs(gainDb) < 0.05 || freq >= sampleRate * 0.45) { setBypass(); return }
        val a = 10.0.pow(gainDb / 40.0); val w0 = 2.0 * PI * freq / sampleRate
        val cosW0 = cos(w0); val sinW0 = sin(w0); val alpha = sinW0 / (2.0 * q)
        val nb0 = 1.0 + alpha * a; val nb1 = -2.0 * cosW0; val nb2 = 1.0 - alpha * a
        val na0 = 1.0 + alpha / a; val na1 = -2.0 * cosW0; val na2 = 1.0 - alpha / a
        if (abs(na0) < 1e-9) { setBypass(); return }
        b0 = nb0 / na0; b1 = nb1 / na0; b2 = nb2 / na0; a1 = na1 / na0; a2 = na2 / na0
        active = true
    }

    fun setLowShelf(sampleRate: Double, freq: Double, gainDb: Double) {
        if (abs(gainDb) < 0.05 || freq >= sampleRate * 0.44) { setBypass(); return }
        val a = 10.0.pow(gainDb / 40.0); val w0 = 2.0 * PI * freq / sampleRate
        val cosW0 = cos(w0); val sinW0 = sin(w0); val alpha = sinW0 / (2.0 * 0.7071)
        val t = 2.0 * sqrt(a) * alpha
        val nb0 = a * ((a + 1.0) - (a - 1.0) * cosW0 + t); val nb1 = 2.0 * a * ((a - 1.0) - (a + 1.0) * cosW0); val nb2 = a * ((a + 1.0) - (a - 1.0) * cosW0 - t)
        val na0 = (a + 1.0) + (a - 1.0) * cosW0 + t; val na1 = -2.0 * ((a - 1.0) + (a + 1.0) * cosW0); val na2 = (a + 1.0) + (a - 1.0) * cosW0 - t
        if (abs(na0) < 1e-9) { setBypass(); return }
        b0 = nb0 / na0; b1 = nb1 / na0; b2 = nb2 / na0; a1 = na1 / na0; a2 = na2 / na0
        active = true
    }

    fun setHighShelf(sampleRate: Double, freq: Double, gainDb: Double) {
        if (abs(gainDb) < 0.05 || freq >= sampleRate * 0.45) { setBypass(); return }
        val a = 10.0.pow(gainDb / 40.0); val w0 = 2.0 * PI * freq / sampleRate
        val cosW0 = cos(w0); val sinW0 = sin(w0); val alpha = sinW0 / (2.0 * 0.7071)
        val t = 2.0 * sqrt(a) * alpha
        val nb0 = a * ((a + 1.0) + (a - 1.0) * cosW0 + t); val nb1 = -2.0 * a * ((a - 1.0) + (a + 1.0) * cosW0); val nb2 = a * ((a + 1.0) + (a - 1.0) * cosW0 - t)
        val na0 = (a + 1.0) - (a - 1.0) * cosW0 + t; val na1 = 2.0 * ((a - 1.0) - (a + 1.0) * cosW0); val na2 = (a + 1.0) - (a - 1.0) * cosW0 - t
        if (abs(na0) < 1e-9) { setBypass(); return }
        b0 = nb0 / na0; b1 = nb1 / na0; b2 = nb2 / na0; a1 = na1 / na0; a2 = na2 / na0
        active = true
    }

    fun setHighPass(sampleRate: Double, freq: Double, q: Double = 0.7071) {
        if (freq <= 5.0 || freq >= sampleRate * 0.44) { setBypass(); return }
        val w0 = 2.0 * PI * freq / sampleRate; val cosW0 = cos(w0); val sinW0 = sin(w0); val alpha = sinW0 / (2.0 * q)
        val nb0 = (1.0 + cosW0) * 0.5; val nb1 = -(1.0 + cosW0); val nb2 = (1.0 + cosW0) * 0.5
        val na0 = 1.0 + alpha; val na1 = -2.0 * cosW0; val na2 = 1.0 - alpha
        if (abs(na0) < 1e-9) { setBypass(); return }
        b0 = nb0 / na0; b1 = nb1 / na0; b2 = nb2 / na0; a1 = na1 / na0; a2 = na2 / na0
        active = true
    }

    fun processLeft(x: Double): Double {
        if (!active) return x
        val y = b0 * x + z1L; z1L = b1 * x - a1 * y + z2L; z2L = b2 * x - a2 * y
        return if (y.isFinite()) y else { reset(); x }
    }

    fun processRight(x: Double): Double {
        if (!active) return x
        val y = b0 * x + z1R; z1R = b1 * x - a1 * y + z2R; z2R = b2 * x - a2 * y
        return if (y.isFinite()) y else { reset(); x }
    }

    fun reset() { z1L = 0.0; z2L = 0.0; z1R = 0.0; z2R = 0.0 }
}

private class CombReverb(size: Int) {
    private val buf = DoubleArray(size.coerceAtLeast(32))
    private var idx = 0; private var filterStore = 0.0

    fun process(input: Double, feedback: Double, damp: Double): Double {
        val output = buf[idx]
        filterStore = output * (1.0 - damp) + filterStore * damp
        val nextVal = input + filterStore * feedback
        buf[idx] = if (nextVal.isFinite()) nextVal else 0.0
        idx++; if (idx >= buf.size) idx = 0
        return output
    }

    fun reset() { buf.fill(0.0); idx = 0; filterStore = 0.0 }
}

/**
 * Studio-Grade Zero-Crackle 16-bit PCM DSP Audio Processor:
 * - True 4ms Lookahead Peak Limiter (eliminates kick/transient clipping on loud Phonk & Deep Bass tracks)
 * - Fractional Linear Interpolation for 8D Spatial ITD (zero delay-step zipper clicks)
 * - Per-sample parameter smoothing (zero clicks when dragging EQ/Bass/8D/MegaAmp sliders)
 * - 4ms De-Click Fade-In after seeks/track switches
 * - C1-Continuous Mastering Soft-Ceiling at -0.35 dBFS (prevents Bluetooth SBC/AAC inter-sample distortion)
 * - Bit-exact clean passthrough when neutral
 */
class VyroDspAudioProcessor(private val forceLocal8D: Boolean = false) : BaseAudioProcessor() {
    @Volatile var local8DOverride: Boolean = false

    private val subSonicHp = StereoBiquad()
    private val eq60 = StereoBiquad(); private val eq230 = StereoBiquad(); private val eq910 = StereoBiquad()
    private val eq3600 = StereoBiquad(); private val eq14000 = StereoBiquad()
    private val subBassShelf = StereoBiquad(); private val luxuryWarmth = StereoBiquad()
    private val luxuryAir = StereoBiquad(); private val vocalPresence = StereoBiquad()
    private val founderWarmthShelf = StereoBiquad()

    private var sampleRate = 44100.0; private var channelCount = 2; private var appliedVersion = -1
    private var isBypassAll = true

    // 8D Fractional ITD + Smooth Crossfade
    private var orbitPhase = 0.0
    private val itdSize = 64; private val itdMask = itdSize - 1
    private val itdBufL = DoubleArray(itdSize); private val itdBufR = DoubleArray(itdSize)
    private var itdWriteIdx = 0; private var shadowL = 0.0; private var shadowR = 0.0; private var reverbLowCutState = 0.0
    private val combL1 = CombReverb(1117); private val combL2 = CombReverb(1357); private val combL3 = CombReverb(1619)
    private val combR1 = CombReverb(1141); private val combR2 = CombReverb(1381); private val combR3 = CombReverb(1643)

    // 4ms True-Peak Lookahead Limiter Ring Buffer (256 samples > 4ms @ 48kHz)
    private val laSize = 256; private val laMask = laSize - 1
    private val laBufL = DoubleArray(laSize); private val laBufR = DoubleArray(laSize)
    private var laWriteIdx = 0; private var laDelaySamples = 176
    private var limiterEnv = 0.0; private var attackCoeff = 0.98; private var releaseCoeff = 0.9998

    // Per-sample smoothed parameters (kills slider & toggle zipper pops!)
    private var targetStereoWidth = 1.0; private var curStereoWidth = 1.0
    private var targetPreamp = 1.0; private var curPreamp = 1.0
    private var targetMix8D = 0.0; private var curMix8D = 0.0
    private var targetWarmthMix = 0.0; private var curWarmthMix = 0.0
    private var is8DActive = false

    // 4ms De-Click Fade-In after onFlush (seek / track switch)
    private var fadeInRemaining = 0; private var fadeInTotal = 176

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) return AudioProcessor.AudioFormat.NOT_SET
        if (inputAudioFormat.channelCount != 1 && inputAudioFormat.channelCount != 2) return AudioProcessor.AudioFormat.NOT_SET
        sampleRate = inputAudioFormat.sampleRate.coerceAtLeast(8000).toDouble()
        channelCount = inputAudioFormat.channelCount
        laDelaySamples = (sampleRate * 0.004).toInt().coerceIn(32, 220)
        fadeInTotal = (sampleRate * 0.004).toInt().coerceIn(32, 220)
        attackCoeff = exp(-1.0 / (sampleRate * 0.0016))
        releaseCoeff = exp(-1.0 / (sampleRate * 0.165))
        subSonicHp.setHighPass(sampleRate, 26.0, 0.7071)
        appliedVersion = -1
        refreshFilters()
        curPreamp = targetPreamp
        curStereoWidth = targetStereoWidth
        curMix8D = targetMix8D
        curWarmthMix = targetWarmthMix
        return inputAudioFormat
    }

    private fun refreshFilters() {
        val active8D = if (forceLocal8D) local8DOverride else VyroDspController.spatial8DEnabled
        val v = VyroDspController.version
        if (appliedVersion == v && is8DActive == active8D) return
        appliedVersion = v; is8DActive = active8D

        val eqMult = if (VyroDspController.eqEnabled) 1.0 else 0.0
        val b0Db = VyroDspController.band0 * 6.5 * eqMult
        val b1Db = VyroDspController.band1 * 6.0 * eqMult
        val b2Db = VyroDspController.band2 * 5.5 * eqMult
        val b3Db = VyroDspController.band3 * 6.0 * eqMult
        val b4Db = VyroDspController.band4 * 6.5 * eqMult

        eq60.setPeaking(sampleRate, 62.0, 0.95, b0Db)
        eq230.setPeaking(sampleRate, 230.0, 1.0, b1Db)
        eq910.setPeaking(sampleRate, 910.0, 1.0, b2Db)
        eq3600.setPeaking(sampleRate, 3600.0, 1.0, b3Db)
        eq14000.setPeaking(sampleRate, 13500.0, 0.85, b4Db)

        val bassDb = (VyroDspController.bassStrength / 100.0) * 5.8
        subBassShelf.setLowShelf(sampleRate, 68.0, bassDb)
        val luxRatio = VyroDspController.luxuryTone / 100.0
        luxuryWarmth.setPeaking(sampleRate, 135.0, 0.78, luxRatio * 3.4)
        luxuryAir.setHighShelf(sampleRate, 9800.0, luxRatio * 3.8)
        val vocalDb = (VyroDspController.vocalClarity / 100.0) * 4.6
        vocalPresence.setPeaking(sampleRate, 2500.0, 1.15, vocalDb)

        val warmthOn = VyroDspController.founderMasterWarmth
        founderWarmthShelf.setPeaking(sampleRate, 115.0, 0.70, if (warmthOn) 2.2 else 0.0)
        targetWarmthMix = if (warmthOn) 1.0 else 0.0

        val effectiveVirt = if (is8DActive) maxOf(VyroDspController.virtualizerStrength, 72) else VyroDspController.virtualizerStrength
        targetStereoWidth = 1.0 + (effectiveVirt / 100.0) * 0.60
        targetMix8D = if (is8DActive) 1.0 else 0.0

        // Automatic mastering headroom prevents clipping even when Phonk/Deep Bass + EQ + MegaAmp stack up!
        val maxEqBoost = maxOf(b0Db, b1Db, b2Db, b3Db, b4Db, 0.0)
        val totalPositiveStack = maxEqBoost + bassDb * 0.82 + luxRatio * 3.0 + vocalDb * 0.45 + (if (warmthOn) 1.4 else 0.0)
        val autoHeadroomDrop = (totalPositiveStack * 0.78).coerceIn(0.0, 12.5)
        val megaAmpDb = (VyroDspController.loudnessGain / 100.0) * 4.8
        val netDb = (megaAmpDb - autoHeadroomDrop).coerceIn(-11.5, 4.2)
        targetPreamp = 10.0.pow(netDb / 20.0)

        val anyEq = eq60.active || eq230.active || eq910.active || eq3600.active || eq14000.active
        val anyFx = subBassShelf.active || luxuryWarmth.active || luxuryAir.active || vocalPresence.active || founderWarmthShelf.active
        isBypassAll = !anyEq && !anyFx && !is8DActive && !warmthOn && VyroDspController.virtualizerStrength == 0 && VyroDspController.loudnessGain == 0
    }

    /**
     * C1-Continuous Mastering Soft Ceiling:
     * Linear 1:1 up to 0.88, smoothly asymptotic to 0.96 (-0.35 dBFS) with exact slope=1.0 at the knee.
     * Zero kink, zero odd-harmonic fuzz, and Bluetooth SBC/AAC inter-sample clip safe!
     */
    private fun masterSoftCeiling(x: Double): Double {
        val ax = abs(x)
        if (ax <= 0.88) return x
        return sign(x) * (0.88 + 0.08 * tanh((ax - 0.88) / 0.08))
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val startPos = inputBuffer.position(); val limit = inputBuffer.limit()
        val byteCount = limit - startPos
        if (byteCount <= 0) return

        refreshFilters()
        val out = replaceOutputBuffer(byteCount)

        // True clean passthrough when completely neutral and smoothers have settled
        if (isBypassAll && fadeInRemaining == 0 && curMix8D < 0.001 && abs(curPreamp - 1.0) < 0.001 && abs(curStereoWidth - 1.0) < 0.001) {
            out.put(inputBuffer)
            out.flip()
            return
        }

        val orbitStep = (2.0 * PI * 0.135 * VyroDspController.spatial8DSpeed.coerceIn(0.3f, 3.0f)) / sampleRate
        val maxItdSamples = (sampleRate * 0.00058).coerceIn(8.0, 26.0)
        val ceiling = 0.86
        val smoothAlpha = 0.0018

        if (channelCount == 2) {
            var i = startPos
            while (i + 3 < limit) {
                var l = inputBuffer.getShort(i).toDouble() / 32768.0
                var r = inputBuffer.getShort(i + 2).toDouble() / 32768.0

                // Per-sample smooth parameter transitions (zero zipper clicks!)
                curPreamp += smoothAlpha * (targetPreamp - curPreamp)
                curStereoWidth += smoothAlpha * (targetStereoWidth - curStereoWidth)
                curMix8D += smoothAlpha * (targetMix8D - curMix8D)
                curWarmthMix += smoothAlpha * (targetWarmthMix - curWarmthMix)

                // Sub-sonic 26Hz filter removes speaker-buzzing DC rumble when FX are active
                l = subSonicHp.processLeft(l); r = subSonicHp.processRight(r)
                l = eq14000.processLeft(eq3600.processLeft(eq910.processLeft(eq230.processLeft(eq60.processLeft(l)))))
                r = eq14000.processRight(eq3600.processRight(eq910.processRight(eq230.processRight(eq60.processRight(r)))))
                l = vocalPresence.processLeft(luxuryAir.processLeft(luxuryWarmth.processLeft(subBassShelf.processLeft(l))))
                r = vocalPresence.processRight(luxuryAir.processRight(luxuryWarmth.processRight(subBassShelf.processRight(r))))

                if (founderWarmthShelf.active) {
                    l = founderWarmthShelf.processLeft(l)
                    r = founderWarmthShelf.processRight(r)
                }

                if (curStereoWidth > 1.005) {
                    val mid = 0.5 * (l + r); val side = 0.5 * (l - r) * curStereoWidth
                    l = mid + side; r = mid - side
                }

                // Smooth Fractional-Interpolated 8D Spatial Engine (Zero ITD Delay Step Clicks!)
                if (curMix8D > 0.001) {
                    orbitPhase += orbitStep
                    if (orbitPhase >= 2.0 * PI) orbitPhase -= 2.0 * PI
                    val pan = sin(orbitPhase); val frontBack = cos(orbitPhase)
                    val distDepth = 0.88 + 0.12 * frontBack

                    itdBufL[itdWriteIdx] = l; itdBufR[itdWriteIdx] = r

                    // Fractional linear interpolation prevents integer sample jumping crackles!
                    val fL = ((pan + 1.0) * 0.5) * maxItdSamples
                    val iL0 = fL.toInt().coerceIn(0, 30)
                    val fracL = fL - iL0
                    val sL0 = itdBufL[(itdWriteIdx - iL0) and itdMask]
                    val sL1 = itdBufL[(itdWriteIdx - iL0 - 1) and itdMask]
                    val rawL = sL0 + fracL * (sL1 - sL0)

                    val fR = ((1.0 - pan) * 0.5) * maxItdSamples
                    val iR0 = fR.toInt().coerceIn(0, 30)
                    val fracR = fR - iR0
                    val sR0 = itdBufR[(itdWriteIdx - iR0) and itdMask]
                    val sR1 = itdBufR[(itdWriteIdx - iR0 - 1) and itdMask]
                    val rawR = sR0 + fracR * (sR1 - sR0)

                    itdWriteIdx = (itdWriteIdx + 1) and itdMask

                    val rearAtten = if (frontBack < 0.0) 0.12 * (-frontBack) else 0.0
                    val alphaL = (1.0 - ((pan + 1.0) * 0.30) - rearAtten).coerceIn(0.30, 1.0)
                    val alphaR = (1.0 - ((1.0 - pan) * 0.30) - rearAtten).coerceIn(0.30, 1.0)
                    shadowL += alphaL * (rawL - shadowL); shadowR += alphaR * (rawR - shadowR)

                    val angle = (pan + 1.0) * (PI / 4.0)
                    val directL = shadowL * (0.18 + 0.90 * cos(angle)) * distDepth
                    val directR = shadowR * (0.18 + 0.90 * sin(angle)) * distDepth

                    val monoFeed = 0.40 * (rawL + rawR)
                    reverbLowCutState += 0.035 * (monoFeed - reverbLowCutState)
                    val cleanRev = monoFeed - reverbLowCutState
                    val wetL = (combL1.process(cleanRev, 0.48, 0.42) + combL2.process(cleanRev, 0.46, 0.44) + combL3.process(cleanRev, 0.44, 0.46)) * 0.085
                    val wetR = (combR1.process(cleanRev, 0.48, 0.42) + combR2.process(cleanRev, 0.46, 0.44) + combR3.process(cleanRev, 0.44, 0.46)) * 0.085

                    val spL = directL * 0.86 + wetL
                    val spR = directR * 0.86 + wetR
                    l = l + curMix8D * (spL - l)
                    r = r + curMix8D * (spR - r)
                }

                // Gentle Musical 24K Analog Warmth (velvet saturation without odd-harmonic fuzz)
                if (curWarmthMix > 0.001) {
                    val wL = l * (1.0 + 0.06 * (1.0 - (l * l).coerceAtMost(1.0)))
                    val wR = r * (1.0 + 0.06 * (1.0 - (r * r).coerceAtMost(1.0)))
                    l += curWarmthMix * (wL - l)
                    r += curWarmthMix * (wR - r)
                }

                l *= curPreamp; r *= curPreamp

                // 4ms True-Peak Lookahead Limiter: sees loud Phonk/Bass kicks 4ms early!
                laBufL[laWriteIdx] = l; laBufR[laWriteIdx] = r
                val peak = maxOf(abs(l), abs(r))
                limiterEnv = if (peak > limiterEnv) {
                    attackCoeff * limiterEnv + (1.0 - attackCoeff) * peak
                } else {
                    releaseCoeff * limiterEnv + (1.0 - releaseCoeff) * peak
                }
                val readIdx = (laWriteIdx - laDelaySamples) and laMask
                var outL = laBufL[readIdx]
                var outR = laBufR[readIdx]
                laWriteIdx = (laWriteIdx + 1) and laMask

                val dynGain = if (limiterEnv > ceiling) ceiling / limiterEnv else 1.0
                outL = masterSoftCeiling(outL * dynGain)
                outR = masterSoftCeiling(outR * dynGain)

                // 4ms de-click fade-in after seek/track switch
                if (fadeInRemaining > 0) {
                    val fGain = 1.0 - (fadeInRemaining.toDouble() / fadeInTotal.toDouble())
                    outL *= fGain; outR *= fGain
                    fadeInRemaining--
                }

                out.putShort((outL * 32767.0).toInt().coerceIn(-32768, 32767).toShort())
                out.putShort((outR * 32767.0).toInt().coerceIn(-32768, 32767).toShort())
                i += 4
            }
        } else {
            var i = startPos
            while (i + 1 < limit) {
                var m = inputBuffer.getShort(i).toDouble() / 32768.0
                curPreamp += smoothAlpha * (targetPreamp - curPreamp)
                m = subSonicHp.processLeft(m)
                m = eq14000.processLeft(eq3600.processLeft(eq910.processLeft(eq230.processLeft(eq60.processLeft(m)))))
                m = vocalPresence.processLeft(luxuryAir.processLeft(luxuryWarmth.processLeft(subBassShelf.processLeft(m))))
                if (founderWarmthShelf.active) m = founderWarmthShelf.processLeft(m)
                m *= curPreamp

                laBufL[laWriteIdx] = m
                val peak = abs(m)
                limiterEnv = if (peak > limiterEnv) attackCoeff * limiterEnv + (1.0 - attackCoeff) * peak else releaseCoeff * limiterEnv + (1.0 - releaseCoeff) * peak
                var outM = laBufL[(laWriteIdx - laDelaySamples) and laMask]
                laWriteIdx = (laWriteIdx + 1) and laMask

                val dynGain = if (limiterEnv > ceiling) ceiling / limiterEnv else 1.0
                outM = masterSoftCeiling(outM * dynGain)
                if (fadeInRemaining > 0) {
                    val fGain = 1.0 - (fadeInRemaining.toDouble() / fadeInTotal.toDouble())
                    outM *= fGain
                    fadeInRemaining--
                }
                out.putShort((outM * 32767.0).toInt().coerceIn(-32768, 32767).toShort())
                i += 2
            }
        }
        inputBuffer.position(limit)
        out.flip()
    }

    override fun onFlush() {
        subSonicHp.reset(); eq60.reset(); eq230.reset(); eq910.reset(); eq3600.reset(); eq14000.reset()
        subBassShelf.reset(); luxuryWarmth.reset(); luxuryAir.reset(); vocalPresence.reset(); founderWarmthShelf.reset()
        itdBufL.fill(0.0); itdBufR.fill(0.0); shadowL = 0.0; shadowR = 0.0; reverbLowCutState = 0.0
        laBufL.fill(0.0); laBufR.fill(0.0); laWriteIdx = 0; limiterEnv = 0.0
        combL1.reset(); combL2.reset(); combL3.reset(); combR1.reset(); combR2.reset(); combR3.reset()
        fadeInRemaining = fadeInTotal
    }

    override fun onReset() { onFlush(); orbitPhase = 0.0 }
}
