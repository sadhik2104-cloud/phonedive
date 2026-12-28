package app.phonedive

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request

/** Finds out if GitHub has a newer APK. It sends nothing about the user or the phone. */
object Updates {
    const val APK_URL = "https://github.com/sadhik2104-cloud/phonedive/releases/latest/download/SADHIK-JARVIS.apk"
    const val CHECK_EVERY_MS = 12 * 60 * 60_000L
    private const val LATEST_URL = "https://github.com/sadhik2104-cloud/phonedive/releases/latest"

    /** The newest version, such as "1.2.0", or null without an answer. Read the Location header because the shared auth client deliberately disables automatic redirects. */
    suspend fun latest(): String? = withContext(Dispatchers.IO) {
        runCatching {
            Http.auth.newCall(Request.Builder().url(LATEST_URL).head().build()).execute().use { response ->
                versionIn(response.header("Location"))
                    ?: if (response.isSuccessful) versionIn(response.request.url.toString()) else null
            }
        }.getOrNull()
    }

    fun versionIn(location: String?): String? = location?.let { Regex("/releases/tag/v(\\d+(?:\\.\\d+)*)$").find(it)?.groupValues?.get(1) }

    fun isNewer(latest: String?, current: String): Boolean {
        val a = latest?.split('.')?.map { it.toIntOrNull() ?: return false } ?: return false
        val b = current.split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(a.size, b.size)) {
            val diff = a.getOrElse(i) { 0 } - b.getOrElse(i) { 0 }
            if (diff != 0) return diff > 0
        }
        return false
    }
}
