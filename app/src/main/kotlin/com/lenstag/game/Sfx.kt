package com.lenstag.game

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/**
 * Sound effects and vibration. Every sound is synthesised in code (no audio
 * files to license), written once as a WAV file and played through SoundPool.
 */
class Sfx(context: Context) {
    companion object {
        /**
         * Samples per second. A constant on purpose: a normal property declared
         * below the init block would still be 0 while init builds the sounds,
         * which made every sound empty (silent, then a crash).
         */
        private const val rate = 44_100
    }

    enum class Sound {
        /** Your pistol / rifle firing. */
        PISTOL, RIFLE,
        /** Your shot landed on someone, and the louder "ding" for a head hit. */
        HITMARK, HEADSHOT,
        /** You got shot. */
        HURT,
        /** You died, you came back, you killed someone. */
        DIED, RESPAWN, KILL,
        EMPTY, RELOAD, SWAP,
        /** Low-health warning and the respawn countdown. */
        HEARTBEAT, BEEP,
        /** End of the match: a fanfare for the winner, a falling tune for everyone else. */
        VICTORY, DEFEAT,
        /** The two new guns, and the fanfare for a kill streak. */
        SHOTGUN, SNIPER, STREAK,
    }

    private val pool = SoundPool.Builder()
        .setMaxStreams(10)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build(),
        )
        .build()
    private val ids = HashMap<Sound, Int>()
    private val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= 31) {
        (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    }

    init {
        val dir = File(context.cacheDir, "sfx").apply { mkdirs() }
        for (s in Sound.entries) {
            val f = File(dir, "${s.name.lowercase()}_v4.wav")
            if (!f.exists()) writeWav(f, normalize(synth(s)))
            ids[s] = pool.load(f.path, 1)
        }
    }

    fun play(s: Sound, volume: Float = 1f, rate: Float = 1f) {
        ids[s]?.let { pool.play(it, volume, volume, 1, 0, rate.coerceIn(0.5f, 2f)) }
    }

    fun vibrate(ms: Long, strength: Int = 255) {
        val v = vibrator ?: return
        if (Build.VERSION.SDK_INT >= 26) {
            v.vibrate(VibrationEffect.createOneShot(ms, strength.coerceIn(1, 255)))
        } else {
            @Suppress("DEPRECATION")
            v.vibrate(ms)
        }
    }

    fun release() = pool.release()

    // ---- synthesis ----------------------------------------------------------

    private fun synth(s: Sound): FloatArray = when (s) {
        Sound.PISTOL -> gunshot(crackMs = 4f, bodyDecay = 22f, thumpHz = 95f, tail = 0.35f, lengthSec = 0.45f)
        Sound.RIFLE -> gunshot(crackMs = 3f, bodyDecay = 34f, thumpHz = 120f, tail = 0.22f, lengthSec = 0.28f)
        Sound.HITMARK -> mix(
            click(0f, 2600f, 0.05f),
            click(0.012f, 3400f, 0.05f),
        )
        Sound.HEADSHOT -> mix(
            bell(1320f, 0.55f, 5f),
            scale(bell(2640f, 0.4f, 7f), 0.35f),
            click(0f, 4000f, 0.03f),
        )
        Sound.HURT -> mix(
            // Body impact: a low punch plus a burst of muffled noise...
            sweep(0.22f, 140f, 45f, 18f),
            scale(lowNoise(0.18f, 0.08f, 30f), 0.7f),
            // ...and a short "ugh": a buzzy tone falling in pitch.
            delay(scale(buzz(0.2f, 190f, 120f), 0.35f), 0.03f),
        )
        Sound.DIED -> mix(
            sweep(0.9f, 420f, 60f, 3.5f),
            scale(sweep(0.9f, 210f, 30f, 3.5f), 0.6f),
            scale(lowNoise(0.5f, 0.12f, 6f), 0.5f),
            delay(sweep(0.35f, 90f, 35f, 10f), 0.05f),
        )
        Sound.RESPAWN -> concat(
            bell(523f, 0.12f, 14f), bell(659f, 0.12f, 14f), bell(784f, 0.12f, 14f), bell(1047f, 0.35f, 6f),
        )
        Sound.KILL -> concat(bell(880f, 0.1f, 10f), bell(1175f, 0.1f, 10f), bell(1568f, 0.4f, 5f))
        Sound.EMPTY -> mix(click(0f, 1800f, 0.025f), scale(click(0.004f, 900f, 0.03f), 0.6f))
        Sound.RELOAD -> mix(
            scale(click(0f, 1100f, 0.04f), 0.8f), // magazine out
            click(0.38f, 1500f, 0.05f), // magazine in
            scale(click(0.62f, 2200f, 0.04f), 0.9f), // slide
            scale(click(0.68f, 1300f, 0.05f), 0.8f),
        )
        Sound.SWAP -> mix(scale(lowNoise(0.18f, 0.6f, 20f), 0.5f), click(0.14f, 1700f, 0.04f))
        Sound.HEARTBEAT -> mix(sweep(0.16f, 70f, 40f, 22f), delay(scale(sweep(0.16f, 65f, 38f, 22f), 0.7f), 0.24f))
        Sound.BEEP -> bell(880f, 0.15f, 18f)
        Sound.SHOTGUN -> mix(
            gunshot(crackMs = 7f, bodyDecay = 11f, thumpHz = 65f, tail = 0.5f, lengthSec = 0.75f),
            // Pump: back then forward.
            delay(scale(click(0f, 900f, 0.05f), 0.7f), 0.5f),
            delay(scale(click(0f, 1300f, 0.05f), 0.8f), 0.62f),
        )
        Sound.SNIPER -> mix(
            gunshot(crackMs = 2.5f, bodyDecay = 15f, thumpHz = 75f, tail = 0.7f, lengthSec = 1.1f),
            // Bolt cycling after the shot.
            delay(scale(click(0f, 1600f, 0.04f), 0.6f), 0.7f),
            delay(scale(click(0f, 2100f, 0.04f), 0.6f), 0.85f),
        )
        Sound.STREAK -> mix(
            concat(bell(659f, 0.08f, 12f), bell(784f, 0.08f, 12f), bell(988f, 0.08f, 12f), bell(1319f, 0.5f, 4f)),
            scale(sweep(0.4f, 120f, 50f, 6f), 0.6f),
        )
        Sound.VICTORY -> concat(
            bell(523f, 0.11f, 12f), bell(523f, 0.11f, 12f), bell(523f, 0.11f, 12f),
            mix(bell(659f, 0.3f, 6f), scale(bell(1319f, 0.3f, 8f), 0.3f)),
            bell(587f, 0.14f, 10f),
            mix(
                bell(1047f, 1.1f, 2.6f),
                scale(bell(784f, 1.1f, 2.6f), 0.7f),
                scale(bell(659f, 1.1f, 2.6f), 0.6f),
                scale(bell(523f, 1.1f, 2.6f), 0.5f),
            ),
        )
        Sound.DEFEAT -> concat(
            mix(bell(392f, 0.32f, 5f), scale(bell(196f, 0.32f, 5f), 0.5f)),
            mix(bell(370f, 0.32f, 5f), scale(bell(185f, 0.32f, 5f), 0.5f)),
            mix(bell(349f, 0.32f, 5f), scale(bell(175f, 0.32f, 5f), 0.5f)),
            mix(bell(330f, 1.0f, 2.5f), scale(bell(165f, 1.0f, 2.5f), 0.5f), scale(bell(247f, 1.0f, 2.5f), 0.4f)),
        )
    }

    private fun len(sec: Float) = FloatArray((rate * sec).toInt().coerceAtLeast(1))

    /** Crack (very short bright noise) + body (filtered noise) + low thump + room tail. */
    private fun gunshot(crackMs: Float, bodyDecay: Float, thumpHz: Float, tail: Float, lengthSec: Float): FloatArray {
        val out = len(lengthSec)
        val rnd = Random(11)
        var lp = 0f
        var lp2 = 0f
        val crackLen = rate * crackMs / 1000f
        for (i in out.indices) {
            val t = i.toFloat() / rate
            val n = rnd.nextFloat() * 2f - 1f
            lp += (n - lp) * 0.25f
            lp2 += (lp - lp2) * 0.08f
            val crack = if (i < crackLen) n * (1f - i / crackLen) * 1.4f else 0f
            val body = lp * exp(-t * bodyDecay)
            val thump = sin(2 * PI * thumpHz * t * (1f - t)).toFloat() * exp(-t * bodyDecay * 0.7f)
            val roomTail = lp2 * 3f * tail * exp(-t * 7f)
            out[i] = crack + 0.9f * body + 0.9f * thump + roomTail
        }
        return out
    }

    private fun click(at: Float, freq: Float, sec: Float): FloatArray {
        val start = (at * rate).toInt()
        val out = FloatArray(start + (sec * rate).toInt())
        for (i in 0 until (sec * rate).toInt()) {
            val t = i.toFloat() / rate
            out[start + i] = sin(2 * PI * freq * t).toFloat() * exp(-t * 90f)
        }
        return out
    }

    private fun bell(freq: Float, sec: Float, decay: Float): FloatArray {
        val out = len(sec)
        for (i in out.indices) {
            val t = i.toFloat() / rate
            val env = exp(-t * decay) * (1f - exp(-t * 900f))
            out[i] = env * (sin(2 * PI * freq * t) + 0.3 * sin(2 * PI * freq * 2.01 * t)).toFloat() * 0.8f
        }
        return out
    }

    private fun sweep(sec: Float, from: Float, to: Float, decay: Float): FloatArray {
        val out = len(sec)
        var phase = 0.0
        for (i in out.indices) {
            val k = i.toFloat() / out.size
            val t = i.toFloat() / rate
            phase += 2 * PI * (from + (to - from) * k) / rate
            out[i] = sin(phase).toFloat() * exp(-t * decay)
        }
        return out
    }

    /** A rough, voice-like tone (rich in harmonics) falling in pitch. */
    private fun buzz(sec: Float, from: Float, to: Float): FloatArray {
        val out = len(sec)
        var phase = 0.0
        var lp = 0f
        for (i in out.indices) {
            val k = i.toFloat() / out.size
            phase += (from + (to - from) * k) / rate
            val saw = (2 * (phase % 1.0) - 1).toFloat()
            lp += (saw - lp) * 0.15f
            out[i] = lp * sin(PI * k).toFloat()
        }
        return out
    }

    private fun lowNoise(sec: Float, smooth: Float, decay: Float): FloatArray {
        val out = len(sec)
        val rnd = Random(5)
        var lp = 0f
        for (i in out.indices) {
            val t = i.toFloat() / rate
            lp += (rnd.nextFloat() * 2f - 1f - lp) * smooth
            out[i] = lp * 3f * exp(-t * decay)
        }
        return out
    }

    private fun scale(a: FloatArray, k: Float) = FloatArray(a.size) { a[it] * k }

    private fun delay(a: FloatArray, sec: Float): FloatArray {
        val d = (sec * rate).toInt()
        return FloatArray(a.size + d) { if (it < d) 0f else a[it - d] }
    }

    private fun mix(vararg parts: FloatArray): FloatArray {
        val out = FloatArray(parts.maxOf { it.size })
        for (p in parts) for (i in p.indices) out[i] += p[i]
        return out
    }

    private fun concat(vararg parts: FloatArray): FloatArray {
        val out = FloatArray(parts.sumOf { it.size })
        var o = 0
        for (p in parts) { p.copyInto(out, o); o += p.size }
        return out
    }

    /** Scale so the loudest point sits just below full volume. */
    private fun normalize(a: FloatArray): FloatArray {
        val peak = a.maxOf { abs(it) }.takeIf { it > 0f } ?: return a
        return scale(a, 0.95f / peak)
    }

    private fun writeWav(file: File, data: FloatArray) {
        val pcm = ByteBuffer.allocate(data.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (v in data) pcm.putShort((v.coerceIn(-1f, 1f) * 32_000).toInt().toShort())
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt(36 + pcm.capacity()); put("WAVE".toByteArray())
            put("fmt ".toByteArray()); putInt(16); putShort(1); putShort(1)
            putInt(rate); putInt(rate * 2); putShort(2); putShort(16)
            put("data".toByteArray()); putInt(pcm.capacity())
        }
        FileOutputStream(file).use { it.write(header.array()); it.write(pcm.array()) }
    }
}
