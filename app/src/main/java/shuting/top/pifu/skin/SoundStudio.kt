package shuting.top.pifu.skin

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import shuting.top.pifu.model.PcmClip
import shuting.top.pifu.model.SoundChoice
import shuting.top.pifu.model.SoundPreset
import shuting.top.pifu.model.SoundRole
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

class AudioFormatException(message: String) : Exception(message)

/**
 * On-device procedural sound studio: 5 real PCM presets (no dead URLs),
 * seeded theme-random generation, WAV/AIFF PCM encode + decode/resample,
 * and one-tap audition via AudioTrack.
 */
object SoundStudio {
    const val SR = 44100
    private const val MAX_CUSTOM_MS = 3000

    // ------------------------------------------------------------ Synth

    fun synthesize(preset: SoundPreset, role: SoundRole, seed: Long? = null): PcmClip {
        val rnd = seed?.let { Random(it) }
        fun jitter(range: Float): Float =
            if (rnd == null) 1f else 1f + (rnd.nextFloat() - 0.5f) * 2f * range
        fun jitterAbs(range: Float): Float =
            if (rnd == null) 0f else (rnd.nextFloat() - 0.5f) * 2f * range

        val rolePitch = when (role) {
            SoundRole.LETTER -> 1.0f
            SoundRole.SPACE -> 0.72f
            SoundRole.BACKSPACE -> 1.28f
            SoundRole.ENTER -> 1.12f
        }
        val roleDur = when (role) {
            SoundRole.LETTER -> 1.0f
            SoundRole.SPACE -> 1.45f
            SoundRole.BACKSPACE -> 0.78f
            SoundRole.ENTER -> 1.35f
        }
        val baseFreq: Float
        val baseDurMs: Float
        when (preset) {
            SoundPreset.WATER_DROP -> { baseFreq = 1450f; baseDurMs = 85f }
            SoundPreset.CARTOON_TOY -> { baseFreq = 620f; baseDurMs = 110f }
            SoundPreset.LIQUID_GLASS -> { baseFreq = 1850f; baseDurMs = 130f }
            SoundPreset.MECHANICAL -> { baseFreq = 260f; baseDurMs = 60f }
            SoundPreset.TYPEWRITER -> { baseFreq = 880f; baseDurMs = 90f }
        }
        val freq = baseFreq * rolePitch * jitter(0.16f)
        val durMs = (baseDurMs * roleDur * jitter(0.18f)).coerceIn(35f, 420f)
        val n = (durMs / 1000f * SR).toInt().coerceAtLeast(64)
        val brightness = (when (preset) {
            SoundPreset.WATER_DROP -> 0.82f
            SoundPreset.CARTOON_TOY -> 0.55f
            SoundPreset.LIQUID_GLASS -> 0.72f
            SoundPreset.MECHANICAL -> 0.9f
            SoundPreset.TYPEWRITER -> 0.68f
        } * jitter(0.25f)).coerceIn(0.2f, 0.98f)
        val decayScale = jitter(0.22f)
        val noise = if (rnd != null) Random(rnd.nextLong()) else null

        val buf = FloatArray(n)
        var phase = 0.0
        var phase2 = 0.0
        var lp = 0f
        for (i in 0 until n) {
            val t = i.toFloat() / SR
            val u = i.toFloat() / n
            var s = 0.0
            when (preset) {
                SoundPreset.WATER_DROP -> {
                    // fast downward chirp + tiny splash
                    val f = freq * (1f + 0.85f * exp(-t * 55f))
                    phase += 2.0 * PI * f / SR
                    val env = exp(-t * (38f / decayScale)) * (1f - exp(-t * 900f))
                    s = (sin(phase) + 0.16 * sin(2.0 * phase)) * env
                    if (i < n * 0.18f) s += (noise?.nextFloat()?.minus(0.5f) ?: 0.4f) * 0.22 * exp(-t * 180f)
                }
                SoundPreset.CARTOON_TOY -> {
                    val f = freq * (1f + 0.06f * exp(-t * 30f))
                    phase += 2.0 * PI * f / SR
                    phase2 += 2.0 * PI * f * 2.01 / SR
                    val env = exp(-t * (20f / decayScale)) * (1f - exp(-t * 500f))
                    s = (sin(phase) + 0.42 * sin(phase2) * exp(-t * 45f) + 0.16 * sin(4.05 * phase)) * env
                }
                SoundPreset.LIQUID_GLASS -> {
                    val f = freq * (1f + 0.04f * sin(t * 2.0 * PI * 38.0))
                    phase += 2.0 * PI * f / SR
                    phase2 += 2.0 * PI * f * 1.5 / SR
                    val env = exp(-t * (17f / decayScale)) * (1f - exp(-t * 650f))
                    s = (sin(phase) * 0.72 + sin(phase2) * 0.34 + 0.12 * sin(3.0 * phase) * exp(-t * 60f)) * env
                }
                SoundPreset.MECHANICAL -> {
                    val f = freq * (1f + 0.35f * exp(-t * 150f))
                    phase += 2.0 * PI * f / SR
                    val env = exp(-t * (46f / decayScale)) * (1f - exp(-t * 1400f))
                    var nz = 0f
                    if (i < n * 0.25f) nz = ((noise?.nextFloat() ?: 0.5f) - 0.5f) * 2f * exp(-t * 260f)
                    s = (sin(phase) * 0.85 + 0.35 * sin(2.0 * phase)) * env + nz * 0.5
                }
                SoundPreset.TYPEWRITER -> {
                    val f = freq * (1f + 0.02f * exp(-t * 25f))
                    phase += 2.0 * PI * f / SR
                    phase2 += 2.0 * PI * f * 1.92 / SR
                    val env = exp(-t * (26f / decayScale)) * (1f - exp(-t * 1100f))
                    var nz = 0f
                    if (i < n * 0.3f) nz = ((noise?.nextFloat() ?: 0.5f) - 0.5f) * 2f * exp(-t * 320f)
                    s = (sin(phase) * 0.55 + sin(phase2) * 0.3 * exp(-t * 55f) + sin(phase * 0.42) * 0.4 * exp(-t * 30f)) * env + nz * 0.45
                }
            }
            s += (brightness - 0.6f) * 0.08 * sin(phase * 3.0)
            lp += brightness * ((s.toFloat()) - lp)
            // fade edges to avoid clicks
            val edge = 0.004f
            val fade = when {
                u < edge -> u / edge
                u > 1f - 0.02f -> ((1f - u) / 0.02f).coerceIn(0f, 1f)
                else -> 1f
            }
            buf[i] = (lp * fade).toFloat()
        }
        // v0.1.3: loud, punchy normalisation — peak ~0.85 FS plus RMS makeup with a soft limiter,
        // so short clips are clearly audible on vivo / Android 13 instead of tiny whispers.
        var peak = 0f
        var sumSq = 0.0
        for (v in buf) { if (abs(v) > peak) peak = abs(v); sumSq += v.toDouble() * v.toDouble() }
        val peakGain = if (peak > 1e-4f) 0.85f / peak else 1f
        val rms = kotlin.math.sqrt(sumSq / n.coerceAtLeast(1)).toFloat() * peakGain
        val makeup = if (rms > 1e-5f) (0.22f / rms).coerceIn(1f, 4f) else 1f
        val shorts = ShortArray(n) {
            val x = buf[it] * peakGain * makeup
            val limited = if (abs(x) <= 0.6f) x else {
                val sgn = if (x >= 0f) 1f else -1f
                sgn * (0.6f + 0.35f * kotlin.math.tanh((abs(x) - 0.6f) / 0.35f))
            }
            (limited * 32767f).roundToInt().coerceIn(-32768, 32767).toShort()
        }
        return PcmClip(shorts, SR, "${preset.label}·${role.label}")
    }

    fun randomizeTheme(preset: SoundPreset, seed: Long = System.currentTimeMillis()): Map<SoundRole, PcmClip> {
        // A theme seed with per-role sub-seeds → four distinct tones that share a family.
        return SoundRole.entries.associateWith { role ->
            val subSeed = seed * 31 + role.ordinal * 9973
            synthesize(preset, role, subSeed)
        }
    }

    fun clipFor(choice: SoundChoice, role: SoundRole): PcmClip = when (choice) {
        is SoundChoice.Preset -> synthesize(choice.preset, role)
        is SoundChoice.Random -> synthesize(choice.preset, role, choice.seed * 31 + role.ordinal * 9973)
        is SoundChoice.Custom -> choice.clip
    }

    fun describe(choice: SoundChoice): String = when (choice) {
        is SoundChoice.Preset -> "内置 · ${choice.preset.label}"
        is SoundChoice.Random -> "随机 · ${choice.preset.label}"
        is SoundChoice.Custom -> "自定义 · ${choice.fileName}"
    }

    // ------------------------------------------------------------ Playback

    private var track: AudioTrack? = null
    private val handler = Handler(Looper.getMainLooper())
    private var stopRunnable: Runnable? = null

    /**
     * v0.1.3: robust short-clip audition.
     *  - AudioTrack.Builder + MODE_STATIC with bufferSizeInBytes == exact PCM byte size
     *  - explicit USAGE_MEDIA / CONTENT_TYPE_SONIFICATION / PCM_16BIT / mono / clip rate
     *  - blocking write of little-endian PCM bytes, check written count, setVolume(1.0f), play()
     *  - keep the track alive for durationMs + 150ms before stop + release
     *  - returns null on success, or an honest error message (never silently swallowed)
     */
    fun play(clip: PcmClip): String? {
        stop()
        if (clip.samples.isEmpty()) return "音效为空"
        val pcm = ByteArray(clip.samples.size * 2)
        var j = 0
        for (s in clip.samples) {
            val v = s.toInt()
            pcm[j++] = (v and 0xFF).toByte()
            pcm[j++] = ((v shr 8) and 0xFF).toByte()
        }
        val rate = if (clip.sampleRate in 8000..96000) clip.sampleRate else SR
        return try {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            val format = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(rate)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .build()
            val t = AudioTrack.Builder()
                .setAudioAttributes(attrs)
                .setAudioFormat(format)
                .setBufferSizeInBytes(pcm.size)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setSessionId(android.media.AudioManager.AUDIO_SESSION_ID_GENERATE)
                .build()
            if (t.state != AudioTrack.STATE_INITIALIZED) {
                val st = t.state
                runCatching { t.release() }
                return "AudioTrack 初始化失败（state=$st）"
            }
            val written = t.write(pcm, 0, pcm.size)
            if (written < pcm.size) {
                runCatching { t.release() }
                return "音频写入不完整（$written/${pcm.size} 字节）"
            }
            runCatching { t.setVolume(1.0f) }
            t.play()
            if (t.playState != AudioTrack.PLAYSTATE_PLAYING) {
                val ps = t.playState
                runCatching { t.release() }
                return "AudioTrack 播放启动失败（playState=$ps）"
            }
            track = t
            val aliveMs = clip.durationMs.coerceAtLeast(60L) + 150L
            val r = Runnable {
                runCatching { t.stop() }
                runCatching { t.release() }
                if (track === t) track = null
            }
            stopRunnable = r
            handler.postDelayed(r, aliveMs)
            null
        } catch (e: Throwable) {
            "AudioTrack 异常：${e.message ?: e.javaClass.simpleName}"
        }
    }

    fun stop() {
        stopRunnable?.let { handler.removeCallbacks(it) }
        stopRunnable = null
        track?.let {
            runCatching { if (it.playState == AudioTrack.PLAYSTATE_PLAYING) it.stop() }
            runCatching { it.release() }
        }
        track = null
    }

    // ------------------------------------------------------------ WAV encode / decode

    fun toWav(clip: PcmClip): ByteArray {
        val data = clip.samples
        val dataSize = data.size * 2
        val out = ByteArrayOutputStream(44 + dataSize)
        fun ascii(s: String) { out.write(s.toByteArray(Charsets.US_ASCII)) }
        fun le32(v: Int) { out.write(v and 0xFF); out.write((v shr 8) and 0xFF); out.write((v shr 16) and 0xFF); out.write((v shr 24) and 0xFF) }
        fun le16(v: Int) { out.write(v and 0xFF); out.write((v shr 8) and 0xFF) }
        ascii("RIFF"); le32(36 + dataSize); ascii("WAVE")
        ascii("fmt "); le32(16); le16(1); le16(1); le32(clip.sampleRate); le32(clip.sampleRate * 2); le16(2); le16(16)
        ascii("data"); le32(dataSize)
        val bb = ByteBuffer.allocate(dataSize).order(ByteOrder.LITTLE_ENDIAN)
        for (s in data) bb.putShort(s)
        out.write(bb.array())
        return out.toByteArray()
    }

    // ------------------------------------------------------------ AIFF encode / decode

    fun toAiff(clip: PcmClip): ByteArray {
        val data = clip.samples
        val ssndSize = 8 + data.size * 2
        val formSize = 4 + (8 + 18) + (8 + ssndSize)
        val out = ByteArrayOutputStream(8 + formSize)
        fun ascii(s: String) { out.write(s.toByteArray(Charsets.US_ASCII)) }
        fun be32(v: Int) { out.write((v shr 24) and 0xFF); out.write((v shr 16) and 0xFF); out.write((v shr 8) and 0xFF); out.write(v and 0xFF) }
        fun be16(v: Int) { out.write((v shr 8) and 0xFF); out.write(v and 0xFF) }
        ascii("FORM"); be32(formSize); ascii("AIFF")
        ascii("COMM"); be32(18); be16(1); be32(data.size); be16(16); out.write(extended80(clip.sampleRate.toDouble()))
        ascii("SSND"); be32(ssndSize); be32(0); be32(0)
        val bb = ByteBuffer.allocate(data.size * 2).order(ByteOrder.BIG_ENDIAN)
        for (s in data) bb.putShort(s)
        out.write(bb.array())
        return out.toByteArray()
    }

    private fun extended80(value: Double): ByteArray {
        val b = ByteArray(10)
        if (value <= 0.0) return b
        val exp = kotlin.math.floor(log2(value)).toInt()
        val biased = exp + 16383
        val mantissa = (value / 2.0.pow(exp) * 2.0.pow(63)).toULong()
        b[0] = ((biased shr 8) and 0x7F).toByte()
        b[1] = (biased and 0xFF).toByte()
        for (i in 0 until 8) {
            b[2 + i] = ((mantissa shr (56 - i * 8)) and 0xFFuL).toByte()
        }
        return b
    }

    private fun readExtended80(b: ByteArray, off: Int): Double {
        val exp = ((b[off].toInt() and 0x7F) shl 8) or (b[off + 1].toInt() and 0xFF)
        var mantissa = 0uL
        for (i in 0 until 8) {
            mantissa = (mantissa shl 8) or (b[off + 2 + i].toLong() and 0xFFL).toULong()
        }
        if (exp == 0 && mantissa == 0uL) return 0.0
        return mantissa.toDouble() * 2.0.pow((exp - 16383 - 63).toDouble())
    }

    // ------------------------------------------------------------ Decode (PCM WAV / AIFF)

    fun decode(bytes: ByteArray, fileName: String): PcmClip {
        val head = String(bytes, 0, minOf(12, bytes.size), Charsets.US_ASCII)
        return when {
            head.startsWith("RIFF") && head.contains("WAVE") -> decodeWav(bytes, fileName)
            head.startsWith("FORM") && (head.contains("AIFF") || head.contains("AIFC")) -> decodeAiff(bytes, fileName)
            else -> {
                val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
                if (ext in listOf("mp3", "m4a", "aac", "ogg", "flac", "opus", "amr")) {
                    throw AudioFormatException("不支持直接解码 .$ext：设备端只转换 PCM WAV / AIFF。请先转成 WAV 再上传，或直接用内置音效/随机生成。")
                }
                throw AudioFormatException("无法识别的音频格式（仅支持 PCM WAV / AIFF）")
            }
        }
    }

    private fun decodeWav(bytes: ByteArray, fileName: String): PcmClip {
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        var pos = 12
        var audioFormat = 0
        var channels = 0
        var sampleRate = 0
        var bits = 0
        var dataOff = -1
        var dataLen = 0
        while (pos + 8 <= bytes.size) {
            val id = String(bytes, pos, 4, Charsets.US_ASCII)
            val size = bb.getInt(pos + 4)
            val body = pos + 8
            if (id == "fmt " && body + 16 <= bytes.size) {
                audioFormat = bb.getShort(body).toInt() and 0xFFFF
                channels = bb.getShort(body + 2).toInt() and 0xFFFF
                sampleRate = bb.getInt(body + 4)
                bits = bb.getShort(body + 14).toInt() and 0xFFFF
                if (audioFormat == 0xFFFE && size >= 26 && body + 26 <= bytes.size) {
                    audioFormat = bb.getShort(body + 24).toInt() and 0xFFFF
                }
            } else if (id == "data") {
                dataOff = body
                dataLen = minOf(size, bytes.size - body).coerceAtLeast(0)
                break
            }
            pos = body + size + (size and 1)
        }
        if (audioFormat != 1) throw AudioFormatException("WAV 不是 PCM 编码（format=$audioFormat），请导出 PCM WAV 再上传")
        if (channels !in 1..2) throw AudioFormatException("仅支持单声道/双声道 WAV（当前 $channels 声道）")
        if (bits !in listOf(8, 16, 24, 32)) throw AudioFormatException("仅支持 8/16/24/32-bit PCM WAV（当前 $bits-bit）")
        if (sampleRate !in 8000..192000) throw AudioFormatException("WAV 采样率异常（$sampleRate Hz）")
        if (dataOff < 0 || dataLen <= 0) throw AudioFormatException("WAV 里没有 data 数据块")
        val frameBytes = channels * bits / 8
        val frames = dataLen / frameBytes
        val mono = FloatArray(frames)
        for (f in 0 until frames) {
            var sum = 0f
            for (c in 0 until channels) {
                val o = dataOff + f * frameBytes + c * (bits / 8)
                val v = when (bits) {
                    8 -> ((bytes[o].toInt() and 0xFF) - 128) / 128f
                    16 -> bb.getShort(o) / 32768f
                    24 -> {
                        val raw = (bytes[o].toInt() and 0xFF) or ((bytes[o + 1].toInt() and 0xFF) shl 8) or (bytes[o + 2].toInt() shl 16)
                        raw / 8388608f
                    }
                    else -> bb.getInt(o) / 2147483648f
                }
                sum += v
            }
            mono[f] = sum / channels
        }
        return finishDecoded(mono, sampleRate, fileName)
    }

    private fun decodeAiff(bytes: ByteArray, fileName: String): PcmClip {
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        var pos = 12
        var channels = 0
        var bits = 0
        var sampleRate = 0
        var dataOff = -1
        var dataLen = 0
        val isAifc = String(bytes, 8, 4, Charsets.US_ASCII) == "AIFC"
        while (pos + 8 <= bytes.size) {
            val id = String(bytes, pos, 4, Charsets.US_ASCII)
            val size = bb.getInt(pos + 4)
            val body = pos + 8
            if (id == "COMM" && body + 18 <= bytes.size) {
                channels = bb.getShort(body).toInt() and 0xFFFF
                bits = bb.getShort(body + 6).toInt() and 0xFFFF
                sampleRate = readExtended80(bytes, body + 8).roundToInt()
            } else if (id == "SSND") {
                val offset = bb.getInt(body)
                dataOff = body + 8 + offset
                dataLen = minOf(size - 8 - offset, bytes.size - dataOff).coerceAtLeast(0)
                break
            }
            pos = body + size + (size and 1)
        }
        if (channels !in 1..2) throw AudioFormatException("仅支持单声道/双声道 AIFF（当前 $channels 声道）")
        if (bits !in listOf(8, 16, 24, 32)) throw AudioFormatException("仅支持 8/16/24/32-bit PCM AIFF（当前 $bits-bit）")
        if (sampleRate !in 8000..192000) throw AudioFormatException("AIFF 采样率异常（$sampleRate Hz）")
        if (dataOff < 0 || dataLen <= 0) throw AudioFormatException("AIFF 里没有 SSND 声音数据")
        if (isAifc) {
            // AIFC with PCM compression types only
            val comp = String(bytes, 12 + 8 + 18, 4, Charsets.US_ASCII)
            if (comp !in listOf("NONE", "sowt", "twos")) {
                throw AudioFormatException("AIFC 压缩类型 $comp 不支持，仅支持未压缩 PCM")
            }
        }
        val frameBytes = channels * bits / 8
        val frames = dataLen / frameBytes
        val mono = FloatArray(frames)
        for (f in 0 until frames) {
            var sum = 0f
            for (c in 0 until channels) {
                val o = dataOff + f * frameBytes + c * (bits / 8)
                val v = when (bits) {
                    8 -> (bytes[o].toInt() and 0xFF) / 128f - 1f
                    16 -> bb.getShort(o) / 32768f
                    24 -> {
                        val raw = (bytes[o].toInt() shl 16) or ((bytes[o + 1].toInt() and 0xFF) shl 8) or (bytes[o + 2].toInt() and 0xFF)
                        raw / 8388608f
                    }
                    else -> bb.getInt(o) / 2147483648f
                }
                sum += v
            }
            mono[f] = sum / channels
        }
        return finishDecoded(mono, sampleRate, fileName)
    }

    private fun finishDecoded(mono: FloatArray, srcRate: Int, fileName: String): PcmClip {
        val maxSamples = (MAX_CUSTOM_MS / 1000.0 * SR).toInt()
        val outLen = if (srcRate == SR) mono.size.coerceAtMost(maxSamples)
        else (mono.size.toDouble() * SR / srcRate).roundToInt().coerceAtMost(maxSamples)
        if (outLen < 16) throw AudioFormatException("音频太短，无法作为按键音效")
        val out = ShortArray(outLen)
        val fade = minOf(outLen / 10, SR / 200)
        for (i in 0 until outLen) {
            val srcPos = i.toDouble() * srcRate / SR
            val i0 = srcPos.toInt().coerceIn(0, mono.size - 1)
            val i1 = (i0 + 1).coerceIn(0, mono.size - 1)
            val frac = (srcPos - i0).toFloat()
            var v = mono[i0] * (1f - frac) + mono[i1] * frac
            if (i < fade) v *= i.toFloat() / fade
            if (i > outLen - fade) v *= (outLen - i).toFloat() / fade
            out[i] = (v * 32767f).roundToInt().coerceIn(-32768, 32767).toShort()
        }
        return PcmClip(out, SR, fileName)
    }

    fun formatDuration(clip: PcmClip): String = String.format(Locale.ROOT, "%.0f ms · %d Hz", clip.durationMs.toFloat(), clip.sampleRate)
}
