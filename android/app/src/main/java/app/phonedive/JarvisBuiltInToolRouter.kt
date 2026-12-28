package app.phonedive

/** Explicit voice-command aliases for native JARVIS tools. */
enum class JarvisBuiltInTool { CAMERA_VISION, FILE_HUB }

object JarvisBuiltInToolRouter {
    fun match(raw: String): JarvisBuiltInTool? {
        val phrase = Words.norm(raw).removePrefix("open ").removePrefix("launch ").removePrefix("start ")
        return when (phrase) {
            "live camera", "camera vision", "jarvis camera vision", "jarvis live camera" ->
                JarvisBuiltInTool.CAMERA_VISION
            "file hub", "jarvis file hub", "jarvis files", "jarvis file manager" ->
                JarvisBuiltInTool.FILE_HUB
            else -> null
        }
    }
}
