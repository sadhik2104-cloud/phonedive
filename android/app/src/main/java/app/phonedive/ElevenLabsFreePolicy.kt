package app.phonedive

/** Enforces a strict Free-plan-only ceiling before any ElevenLabs synthesis request. */
internal object ElevenLabsFreePolicy {
    fun canSynthesize(tier: String, characterCount: Int, characterLimit: Int, requestCharacters: Int): Boolean {
        return tier.equals("free", ignoreCase = true) &&
            characterCount >= 0 &&
            characterLimit > 0 &&
            requestCharacters > 0 &&
            requestCharacters <= characterLimit - characterCount
    }
}
