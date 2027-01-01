package app.phonedive

/** Shared speed bounds for Android TTS and buffered neural PCM playback. */
internal object VoiceSpeedPolicy {
    const val DEFAULT_PERCENT = 150

    fun normalize(speed: Float): Float =
        if (speed.isFinite()) speed.coerceIn(0.85f, 1.50f) else 1.50f
}
