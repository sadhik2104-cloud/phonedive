package app.phonedive

/** Explicit voice-command aliases for native JARVIS tools. */
enum class JarvisBuiltInTool { CAMERA_VISION, FILE_HUB }

object JarvisBuiltInToolRouter {
    fun match(raw: String): JarvisBuiltInTool? {
        // Accept both natural phrases and the quoted open-app command emitted by AI planners.
        val phrase = Words.norm(raw.trim())
            .replace(Regex("^(open|launch|start)\\s+"), "")
            .trim()
            .removeSurrounding("\\\"")
            .removeSurrounding("'")
            .trim()
        return when (phrase) {
            "live camera", "camera vision", "jarvis camera vision", "jarvis live camera",
            "open live camera", "start live camera" -> JarvisBuiltInTool.CAMERA_VISION
            "file hub", "jarvis file hub", "jarvis files", "jarvis file manager",
            "open file hub", "open jarvis files" -> JarvisBuiltInTool.FILE_HUB
            else -> null
        }
    }
}
