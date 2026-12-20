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
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/**
 * Sound effects and vibration. The sounds are generated in code (no audio
 * files to license), written once as small WAV files and played by SoundPool.
 */
class Sfx(context: Context) {
    enum class Sound { PISTOL, RIFLE, HIT, HURT, EMPTY, RELOAD, TAGGED, KILL }

    private val pool = SoundPool.Builder()
        .setMaxStreams(8)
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
            val f = File(dir, "${s.name.lowercase()}_v1.wav")
            if (!f.exists()) writeWav(f, synth(s))
            ids[s] = pool.load(f.path, 1)
        }
    }

    fun play(s: Sound, volume: Float = 1f) {
        ids[s]?.let { pool.play(it, volume, volume, 1, 0, 1f) }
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

    // ---- sound synthesis -------------------------------------------------

    private val rate = 22_050

    private fun synth(s: Sound): FloatArray = when (s) {
        Sound.PISTOL -> gunshot(0.22f, decay = 28f, thump = 90f)
        Sound.RIFLE -> gunshot(0.12f, decay = 45f, thump = 120f)
        Sound.HIT -> tone(0.08f, 1800f, decay = 30f)
        Sound.HURT -> sweep(0.25f, 220f, 80f, noise = 0.4f)
        Sound.EMPTY -> tone(0.04f, 3000f, decay = 120f, volume = 0.5f)
        Sound.RELOAD -> concat(tone(0.05f, 900f, 80f, 0.6f), silence(0.12f), tone(0.06f, 1300f, 70f, 0.7f))
        Sound.TAGGED -> sweep(0.7f, 440f, 110f, noise = 0.1f)
        Sound.KILL -> concat(tone(0.09f, 880f, 8f), tone(0.09f, 1175f, 8f), tone(0.18f, 1568f, 6f))
    }

    private fun samples(sec: Float) = FloatArray((rate * sec).toInt())

    private fun gunshot(sec: Float, decay: Float, thump: Float): FloatArray {
        val out = samples(sec)
        val rnd = Random(7)
        var low = 0f
        for (i in out.indices) {
            val t = i.toFloat() / rate
            val env = exp(-t * decay)
            val noise = rnd.nextFloat() * 2f - 1f
            low += (noise - low) * 0.35f // a little low-pass for body
            val boom = sin(2 * PI * thump * t).toFloat() * exp(-t * decay * 0.6f)
            out[i] = (0.55f * low + 0.25f * noise + 0.5f * boom) * env
        }
        return out
    }

    private fun tone(sec: Float, freq: Float, decay: Float, volume: Float = 0.8f): FloatArray {
        val out = samples(sec)
        for (i in out.indices) {
            val t = i.toFloat() / rate
            out[i] = volume * sin(2 * PI * freq * t).toFloat() * exp(-t * decay)
        }
        return out
    }

    private fun sweep(sec: Float, from: Float, to: Float, noise: Float): FloatArray {
        val out = samples(sec)
        val rnd = Random(3)
        var phase = 0.0
        for (i in out.indices) {
            val k = i.toFloat() / out.size
            val f = from + (to - from) * k
            phase += 2 * PI * f / rate
            val env = (1f - k) * (1f - k)
            out[i] = env * (0.7f * sin(phase).toFloat() + noise * (rnd.nextFloat() * 2f - 1f))
        }
        return out
    }

    private fun silence(sec: Float) = samples(sec)

    private fun concat(vararg parts: FloatArray): FloatArray {
        val out = FloatArray(parts.sumOf { it.size })
        var o = 0
        for (p in parts) { p.copyInto(out, o); o += p.size }
        return out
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
