package app.phonedive

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tanh

internal object SongRequestPolicy {
    const val MARKER = "[JARVIS_SONG]"
    private val english = Regex("""\b(?:sing|singing)\b""", RegexOption.IGNORE_CASE)
    private val tanglish = Regex("""(?i)\b(?:paadu|paadunga|paadidu|paadikko|pattu paadu|paattu paadu|paade)\b""")
    private val tamil = Regex("""(?:பாடு|பாடுங்க|பாடிக்காட்டு|பாடி காட்டு|பாட்டு பாடு|பாடுங்கள்)""")

    fun isSingingRequest(raw: String): Boolean =
        english.containsMatchIn(raw) || tanglish.containsMatchIn(raw) || tamil.containsMatchIn(raw)
    fun isMarkedSong(raw: String): Boolean = raw.trimStart().startsWith(MARKER)
    fun mark(lyrics: String): String = MARKER + " " + lyrics.trim()
    fun extractMarked(raw: String): String? =
        if (isMarkedSong(raw)) raw.trimStart().removePrefix(MARKER).trim().takeIf { it.isNotBlank() } else null
    fun displayText(raw: String): String = extractMarked(raw) ?: raw
}

/** Local AudioTrack companion: no samples downloaded, external APIs or generation credits. */
internal class SongAccompaniment {
    @Volatile private var running = false
    @Volatile private var track: AudioTrack? = null
    @Volatile private var worker: Thread? = null

    fun start(request: String): Boolean {
        stop()
        val bpm = SongBackingTrackComposer.bpmFor(request)
        val minBuffer = AudioTrack.getMinBufferSize(
            SongBackingTrackComposer.SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuffer <= 0) return false
        val audioTrack = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(SongBackingTrackComposer.SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(maxOf(minBuffer * 2, 8192))
                .setTransferMode(AudioTrack.MODE_STREAM).build()
        }.getOrNull() ?: return false
        if (audioTrack.state != AudioTrack.STATE_INITIALIZED) {
            runCatching { audioTrack.release() }
            return false
        }
        return runCatching {
            audioTrack.setVolume(0.17f)
            audioTrack.play()
            track = audioTrack
            running = true
            worker = Thread({
                var sampleStart = 0L
                while (running && !Thread.currentThread().isInterrupted) {
                    val pcm = SongBackingTrackComposer.renderPcm16(sampleStart, 1024, bpm)
                    var offset = 0
                    while (offset < pcm.size && running && !Thread.currentThread().isInterrupted) {
                        val written = audioTrack.write(pcm, offset, pcm.size - offset, AudioTrack.WRITE_BLOCKING)
                        if (written <= 0) { running = false; break }
                        offset += written
                        sampleStart += written / 2L
                    }
                }
            }, "SADHIK-JARVIS-SongBed").also { it.start() }
            true
        }.getOrElse {
            running = false
            track = null
            runCatching { audioTrack.stop(); audioTrack.release() }
            false
        }
    }

    fun stop() {
        running = false
        worker?.interrupt()
        worker = null
        val old = track
        track = null
        if (old != null) runCatching { old.pause(); old.flush(); old.stop(); old.release() }
    }
}

/** Simple four-chord pad and soft plucked arpeggio, rendered locally as PCM16. */
internal object SongBackingTrackComposer {
    const val SAMPLE_RATE = 24_000
    private val chords = arrayOf(
        intArrayOf(48, 55, 60, 64),
        intArrayOf(43, 50, 55, 59),
        intArrayOf(45, 52, 57, 60),
        intArrayOf(41, 48, 53, 57),
    )
    fun bpmFor(request: String): Int {
        val q = Words.norm(request)
        return when {
            listOf("energetic", "upbeat", "dance", "fast", "mass", "kuthu", "உற்சாகம்").any(q::contains) -> 108
            listOf("sad", "slow", "soft", "calm", "romantic", "melancholy", "சோகம்", "மெதுவாக").any(q::contains) -> 74
            else -> 88
        }
    }
    fun renderPcm16(startSample: Long, frames: Int, bpm: Int = 88): ByteArray {
        require(startSample >= 0L)
        require(frames in 1..8192)
        require(bpm in 60..130)
        val out = ByteBuffer.allocate(frames * 2).order(ByteOrder.LITTLE_ENDIAN)
        val secondsPerBeat = 60.0 / bpm
        for (i in 0 until frames) {
            val sampleIndex = startSample + i
            val t = sampleIndex.toDouble() / SAMPLE_RATE
            val beatPosition = t / secondsPerBeat
            val chord = chords[floor(beatPosition / 4.0).toInt() % chords.size]
            val beatInBar = beatPosition % 4.0
            var pad = 0.0
            for (midi in chord) {
                val f = midiHz(midi)
                pad += sin(2.0 * PI * f * t) * 0.72 + sin(4.0 * PI * f * t) * 0.18
            }
            pad /= chord.size
            val bass = sin(2.0 * PI * midiHz(chord[0] - 12) * t) * 0.10
            val eighthPosition = beatInBar * 2.0
            val step = floor(eighthPosition).toInt() % 8
            val withinStep = eighthPosition - floor(eighthPosition)
            val note = chord[(step / 2) % chord.size] + 12
            val pluck = sin(2.0 * PI * midiHz(note) * t) * exp(-withinStep * 7.0) * 0.22
            val pulse = 0.88 + 0.12 * sin(2.0 * PI * beatInBar / 4.0)
            val mixed = tanh((pad * 0.18 + bass + pluck) * pulse) * 0.62
            out.putShort((mixed.coerceIn(-1.0, 1.0) * 32767.0).toInt().toShort())
        }
        return out.array()
    }
    private fun midiHz(note: Int): Double = 440.0 * 2.0.pow((note - 69) / 12.0)
}
