package app.phonedive

/** Explicit voice-command aliases for native JARVIS tools. */
enum class JarvisBuiltInTool { CAMERA_VISION, FILE_HUB }

object JarvisBuiltInToolRouter {
    fun match(raw: String): JarvisBuiltInTool? = when (Words.norm(raw)) {
        "live camera", "camera vision", "jarvis camera vision", "jarvis live camera" ->
            JarvisBuiltInTool.CAMERA_VISION
        "file hub", "jarvis file hub", "jarvis files", "jarvis file manager" ->
            JarvisBuiltInTool.FILE_HUB
        else -> null
    }
}
