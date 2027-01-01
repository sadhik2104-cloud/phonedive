package app.phonedive

import android.app.SearchManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.provider.AlarmClock
import android.provider.MediaStore
import android.provider.CalendarContract
import android.provider.Settings
import android.provider.Telephony
import android.view.KeyEvent

/**
 * Deterministically extracts a Spotify play request before it reaches a cloud/live planner.
 * Artist-style requests are normalized to a Songs search so the first matching track can be selected.
 */
internal object SpotifyVoiceCommand {
    private val patterns = listOf(
        Regex("""^(?:hey )?(?:go to |open )?spotify(?: app)? and play (.+)$"""),
        Regex("""^(?:play|watch) (.+?) (?:on|in) spotify$"""),
        Regex("""^(?:hey )?spotify(?: app)?(?: kku| ku| la)?(?: poi| po)? (.+?) (?:song|songs|paatu|paattu) play (?:pannu|pannunga|pannidu|panne|pannunu|panunga)$"""),
        Regex("""^(?:hey )?spotify(?: app)?(?: kku| ku| la)?(?: poi| po)? (.+?) play (?:pannu|pannunga|pannidu|panne|pannunu|panunga)$"""),
        Regex("""^(?:hey )?spotify(?: app)?(?: la)? (.+?) (?:song|songs)? play (?:pannu|pannunga|pannidu|panne|pannunu|panunga)$"""),
        Regex("""^(.+?) spotify(?: la)? play (?:pannu|pannunga|pannidu|panne|pannunu|panunga)$"""),
    )

    fun parse(raw: String): String? {
        val normalized = Words.norm(LocalTools.arabicDigitsToLatin(raw))
        if (!normalized.contains("spotify")) return null
        val captured = patterns.firstNotNullOfOrNull { it.matchEntire(normalized)?.groupValues?.getOrNull(1) }
            ?.trim()?.replace(Regex("\\s+"), " ")
            ?.takeIf { it.length in 2..120 } ?: return null
        val query = when {
            captured.endsWith(" song") -> captured.removeSuffix(" song") + " songs"
            captured.endsWith(" songs") -> captured
            else -> "$captured songs"
        }
        return query.takeIf { it.length <= 140 }
    }
}

/** A small, testable projection of visible Spotify accessibility rows. */
internal data class SpotifyUiRow(
    val id: Int,
    val label: String,
    val role: String,
    val top: Int,
    val bottom: Int,
    val width: Int,
    val height: Int,
    val interactive: Boolean,
    val editable: Boolean,
)

/** Only selects a real, wide song row below Spotify's Songs heading; never taps a random search result. */
internal object SpotifyTrackSelector {
    private val nonTrackLabels = setOf(
        "play", "pause", "shuffle", "shuffle play", "more options", "like", "download",
        "add to queue", "see all", "songs", "top result", "top results", "artists", "albums",
        "playlists", "search", "home", "your library",
    )

    fun firstSongRow(rows: List<SpotifyUiRow>, screenWidth: Int, screenHeight: Int): Int? {
        if (screenWidth <= 0 || screenHeight <= 0) return null
        val heading = rows.asSequence()
            .filter { it.role == "text" && Words.norm(it.label) in setOf("song", "songs", "பாடல்கள்", "اغاني", "canciones") }
            .minByOrNull { it.top } ?: return null
        return rows.asSequence()
            .filter { row ->
                val label = Words.norm(row.label)
                row.id > 0 && row.interactive && !row.editable && row.role != "text" &&
                    row.top >= heading.bottom - 4 &&
                    row.bottom > heading.bottom &&
                    row.top < screenHeight * 0.88 &&
                    row.width >= screenWidth * 0.55 &&
                    row.height in (screenHeight * 0.015).toInt().coerceAtLeast(24)..(screenHeight * 0.16).toInt() &&
                    label.length >= 3 && label !in nonTrackLabels &&
                    nonTrackLabels.none { label.startsWith("$it ") }
            }
            .sortedWith(compareBy<SpotifyUiRow> { it.top }.thenByDescending { it.width })
            .firstOrNull()?.id
    }
}

/** Parse explicit YouTube playback phrases for a no-LLM local route. */
internal object YouTubeVoiceCommand {
    private val patterns = listOf(
        Regex("""^(?:play|watch|find) (.+?) (?:on|in) youtube$"""),
        Regex("""^(?:hey )?(?:open|launch) youtube (?:and )?(?:play|watch) (.+)$"""),
        Regex("""^(?:hey )?youtube (?:and )?(?:play|watch) (.+)$"""),
        Regex("""^(?:hey )?youtube(?: app)?(?: kku| ku)(?: poi| po)? (.+?) play (?:pannu|pannunga|pannidu|panne|pannunu|panunga)$"""),
        Regex("""^(?:hey )?youtube(?: app)? la (.+?) play (?:pannu|pannunga|pannidu|panne|pannunu|panunga)$"""),
        Regex("""^youtube open panni (.+?) play (?:pannu|panne|pannidu|pannunga)$"""),
        Regex("""^(.+?) youtube la play (?:pannu|panne|pannidu|pannunga)$"""),
    )
    fun parse(raw: String): String? {
        val normalized = Words.norm(LocalTools.arabicDigitsToLatin(raw))
        return patterns.firstNotNullOfOrNull { it.matchEntire(normalized)?.groupValues?.getOrNull(1) }
            ?.trim()?.replace(Regex("\\s+"), " ")
            ?.takeIf { it.length in 2..140 && it !in setOf("video", "a video", "the video") }
    }
}

/** Explicit media actions and full-screen mode for the foreground YouTube app. */
internal object YouTubeMediaCommand {
    fun parse(raw: String, youtubeForeground: Boolean = false): String? {
        val t = Words.norm(raw)
        if (t.isBlank()) return null
        val fullScreenPhrases = setOf(
            "youtube full screen", "youtube fullscreen", "full screen youtube", "fullscreen youtube",
            "make youtube full screen", "make the youtube video full screen", "make the youtube video fullscreen",
            "put youtube in full screen", "put the youtube video in full screen", "switch youtube to full screen",
            "youtube full screen pannu", "youtube fullscreen pannu", "youtube full screen pannidu",
            "youtube fullscreen pannidu", "youtube full screen panniko", "youtube full screen pannunga",
            "youtube video full screen pannu", "video full screen pannu", "video va full screen pannu",
            "video full screen pannidu", "video va fullscreen pannu", "video full screen panniko",
            "video va full screen la podu", "youtube full screen la podu", "youtube la full screen podu",
            "video full screen la podu", "full screen mode youtube"
        )
        val fullScreenAction = """(?:pannu|panne|pannidu|pannunga|panunga|panniko|panni vidu|panni kudu|podu|podunga)"""
        val explicitFullScreen = t in fullScreenPhrases ||
            Regex("""^(?:make|put|switch) (?:the )?(?:youtube|youtube video|the youtube video) (?:to )?(?:full ?screen|fullscreen)(?: mode)?$""").matches(t) ||
            Regex("""^(?:youtube|the youtube|video|the video)(?: va| ah| ai)? (?:full ?screen|fullscreen)(?: mode)?(?: $fullScreenAction)?$""").matches(t) ||
            Regex("""^(?:youtube|video) la (?:full ?screen|fullscreen) (?:la )?$fullScreenAction$""").matches(t)
        val foregroundFullScreen = youtubeForeground && (
            t in setOf(
                "full screen", "fullscreen", "go full screen", "make it full screen",
                "full screen pannu", "fullscreen pannu", "full screen pannidu",
                "fullscreen pannidu", "full screen panniko", "full screen la podu",
                "full screen la pannu", "full screen mode"
            ) ||
            Regex("""^(?:please )?(?:full ?screen|fullscreen)(?: mode)? $fullScreenAction$""").matches(t)
        )
        if (explicitFullScreen || foregroundFullScreen) return "yt_fullscreen"

        val stopPhrases = setOf(
            "stop youtube", "stop the youtube video", "stop video", "stop the video",
            "stop current video", "stop playing youtube", "youtube stop", "youtube stop pannu",
            "youtube video stop pannu", "video stop pannu", "video va stop pannu",
            "video va niruthu", "youtube niruthu", "stop youtube pannu", "end youtube video"
        )
        if (t in stopPhrases ||
            Regex("""^(?:please )?stop(?: the)? (?:current )?(?:youtube )?video(?: please)?$""").matches(t) ||
            (youtubeForeground && t == "stop")
        ) return "yt_stop"

        val pausePhrases = setOf(
            "pause youtube", "pause the youtube video", "pause video", "pause the video",
            "youtube pause", "youtube pause pannu", "youtube video pause pannu",
            "video pause pannu", "video va pause pannu"
        )
        if (t in pausePhrases || Regex("""^(?:please )?pause(?: the)? (?:youtube )?video(?: please)?$""").matches(t) ||
            (youtubeForeground && t == "pause")
        ) return "yt_pause"

        val resumePhrases = setOf(
            "resume youtube", "resume video", "resume the video", "continue youtube",
            "continue video", "play youtube", "play video", "play the video",
            "youtube resume pannu", "youtube play pannu", "video play pannu", "video va play pannu"
        )
        if (t in resumePhrases || Regex("""^(?:please )?(?:resume|continue|play)(?: the)? (?:youtube )?video(?: please)?$""").matches(t) ||
            (youtubeForeground && t == "resume")
        ) return "yt_resume"

        return null
    }
}

internal object YouTubeAdSkipMatcher {
    private val exactLabels = setOf(
        "skip ad", "skip ads", "skip advertisement", "skip advertisements",
        "تخطي الإعلان", "تخطي الإعلانات", "विज्ञापन छोड़ें", "விளம்பரத்தைத் தவிர்",
    )
    fun matches(text: String?, description: String?, viewId: String?): Boolean {
        val labels = listOf(text.orEmpty(), description.orEmpty()).map { Words.norm(it).trim() }
        val id = viewId.orEmpty().lowercase()
        val exact = labels.any { it in exactLabels }
        val semanticId = id.contains("skip_ad") || id.contains("skip_ads") || id.contains("ad_skip")
        return exact || (semanticId && labels.any { it == "skip" || it == "skip ad" || it == "skip ads" })
    }
}

internal data class YouTubeUiRow(
    val id: Int, val label: String, val contentDescription: String, val viewId: String,
    val role: String, val top: Int, val bottom: Int, val width: Int, val height: Int,
    val interactive: Boolean, val enabled: Boolean,
)

internal object YouTubeVideoSelector {
    private val adMarkers = setOf("ad", "ads", "sponsored", "promoted", "advertisement", "advert")
    private val skipLabels = setOf("skip", "skip ad", "skip ads")
    fun firstVideoRow(rows: List<YouTubeUiRow>, query: String, screenWidth: Int, screenHeight: Int): Int? {
        if (screenWidth <= 0 || screenHeight <= 0) return null
        val terms = Words.norm(query).split(Regex("\\s+")).filter { it.length >= 3 }.distinct()
        if (terms.isEmpty()) return null
        return rows.asSequence().filter { row ->
            val label = Words.norm(row.label + " " + row.contentDescription)
            val id = row.viewId.lowercase()
            val tokens = label.split(Regex("\\s+")).toSet()
            val matches = terms.count { term -> tokens.any { it.contains(term) || (term.contains(it) && it.length >= 4) } }
            val sponsored = adMarkers.any { it in tokens } || id.contains("ad_") ||
                id.contains("advert") || skipLabels.any { it in label }
            val enoughMatch = matches >= ((terms.size + 1) / 2).coerceAtLeast(1)
            row.id > 0 && row.interactive && row.enabled && row.role != "text" &&
                row.width >= screenWidth * 0.55 && row.height >= 24 &&
                row.height <= screenHeight * 0.34 && row.top >= screenHeight * 0.08 &&
                row.bottom <= screenHeight * 0.92 && label.length >= 6 && enoughMatch && !sponsored
        }.sortedWith(compareBy<YouTubeUiRow> { it.top }.thenByDescending { it.width }).firstOrNull()?.id
    }
}

/**
 * Android Intent Teleportation Engine (10x-30x faster than tapping UI).
 * Direct deep links, 19 Android Settings pages, 11 Default App Roles, Alarms/Timers, Maps, YouTube, Play Store.
 */
object Teleport {
    val settingsPages: Map<String, String> = buildMap {
        put("settings", Settings.ACTION_SETTINGS)
        put("wifi", Settings.ACTION_WIFI_SETTINGS)
        put("network", Settings.ACTION_WIRELESS_SETTINGS)
        put("bluetooth", Settings.ACTION_BLUETOOTH_SETTINGS)
        put("display", Settings.ACTION_DISPLAY_SETTINGS)
        put("sound", Settings.ACTION_SOUND_SETTINGS)
        put("battery", Settings.ACTION_BATTERY_SAVER_SETTINGS)
        put("storage", Settings.ACTION_INTERNAL_STORAGE_SETTINGS)
        put("apps", Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS)
        if (Build.VERSION.SDK_INT >= 33) put("notifications", Settings.ACTION_ALL_APPS_NOTIFICATION_SETTINGS)
        put("location", Settings.ACTION_LOCATION_SOURCE_SETTINGS)
        put("date_time", Settings.ACTION_DATE_SETTINGS)
        put("language", Settings.ACTION_LOCALE_SETTINGS)
        put("keyboard", Settings.ACTION_INPUT_METHOD_SETTINGS)
        put("accessibility", Settings.ACTION_ACCESSIBILITY_SETTINGS)
        put("nfc", Settings.ACTION_NFC_SETTINGS)
        put("cast", Settings.ACTION_CAST_SETTINGS)
        put("print", Settings.ACTION_PRINT_SETTINGS)
        put("about", Settings.ACTION_DEVICE_INFO_SETTINGS)
    }

    val defaultRoles = setOf(
        "camera", "browser", "calculator", "calendar", "contacts",
        "email", "files", "gallery", "maps", "messaging", "music"
    )

    fun openSettings(ctx: Context, page: String): Outcome {
        val action = settingsPages[page.lowercase().trim()] ?: return Outcome(false, "unknown settings page \"$page\"")
        return launch(ctx, Intent(action), "opened $page settings")
    }

    fun openDefaultApp(ctx: Context, role: String): Outcome {
        val r = role.lowercase().trim()
        val intent: Intent = when (r) {
            "camera" -> Intent(android.provider.MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
            "browser" -> Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com")).addCategory(Intent.CATEGORY_BROWSABLE)
            "calculator" -> Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALCULATOR)
            "calendar" -> Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALENDAR)
            "contacts" -> Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CONTACTS)
            "email" -> Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_EMAIL)
            "files" -> Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_FILES)
            "gallery" -> Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_GALLERY)
            "maps" -> Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MAPS)
            "messaging" -> {
                val smsPkg = Telephony.Sms.getDefaultSmsPackage(ctx)
                if (!smsPkg.isNullOrBlank()) ctx.packageManager.getLaunchIntentForPackage(smsPkg)
                    ?: Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MESSAGING)
                else Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MESSAGING)
            }
            "music" -> Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MUSIC)
            else -> return Outcome(false, "unknown default app role \"$role\"")
        }
        return launch(ctx, intent, "opened default $r")
    }

    fun mapsSearch(ctx: Context, query: String, navigate: Boolean = false): Outcome {
        val q = Uri.encode(query.trim())
        val uri = if (navigate) Uri.parse("google.navigation:q=$q") else Uri.parse("geo:0,0?q=$q")
        val intent = Intent(Intent.ACTION_VIEW, uri).apply { setPackage("com.google.android.apps.maps") }
        val res = launch(ctx, intent, if (navigate) "navigating to $query" else "searched Maps for $query")
        if (res.ok) return res
        return launch(ctx, Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=$q")), "searched Maps for $query")
    }

    /** Opens Spotify's native search URI directly; no browser, planner or generic app-search path. */
    fun openSpotifySearch(ctx: Context, query: String): Outcome {
        val clean = query.trim()
        if (clean.isEmpty()) return Outcome(false, "Spotify search needs a song or artist.")
        return launch(
            ctx,
            Intent(Intent.ACTION_VIEW, Uri.parse("spotify:search:${Uri.encode(clean)}"))
                .setPackage("com.spotify.music")
                .putExtra(Intent.EXTRA_REFERRER, Uri.parse("android-app://${ctx.packageName}")),
            "opened Spotify search for $clean",
        )
    }

    fun youtubeSearch(ctx: Context, query: String): Outcome {
        val clean = query.trim()
        if (clean.isEmpty()) return openYoutube(ctx)
        val url = "https://www.youtube.com/results?search_query=${Uri.encode(clean)}"
        val yt = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            setPackage("com.google.android.youtube")
        }
        val res = launch(ctx, yt, "opened YouTube results for $clean")
        if (res.ok) return res
        return launch(ctx, Intent(Intent.ACTION_VIEW, Uri.parse(url)), "opened YouTube results for $clean")
    }

    /** Launch YouTube directly; never simulate a tap on an arbitrary video thumbnail. */
    fun openYoutube(ctx: Context): Outcome {
        val packageLaunch = ctx.packageManager.getLaunchIntentForPackage("com.google.android.youtube")
        if (packageLaunch != null) return launch(ctx, packageLaunch, "opened YouTube")
        val url = "https://www.youtube.com/"
        return launch(ctx, Intent(Intent.ACTION_VIEW, Uri.parse(url)), "opened YouTube in browser")
    }

    /**
     * Send Android media-session key events instead of guessing video-player coordinates.
     * Android routes these to the currently active media session (YouTube when it owns playback).
     */
    fun controlActiveMedia(ctx: Context, play: Boolean, targetPackage: String? = null): Outcome {
        val action = if (play) "play" else "pause"
        return runCatching {
            // With notification-listener access, Android exposes active media sessions directly.
            // Without it, retain the standard system media-key fallback.
            val listener = ComponentName(ctx, PhoneDiveNotificationService::class.java)
            val manager = ctx.getSystemService(android.media.session.MediaSessionManager::class.java)
            val controllers = runCatching { manager?.getActiveSessions(listener).orEmpty() }
                .getOrDefault(emptyList())
            val matching = if (targetPackage == null) controllers else controllers.filter { it.packageName == targetPackage }
            val preferred = matching.firstOrNull { controller ->
                val state = controller.playbackState?.state
                state == android.media.session.PlaybackState.STATE_PLAYING ||
                    state == android.media.session.PlaybackState.STATE_PAUSED ||
                    state == android.media.session.PlaybackState.STATE_BUFFERING ||
                    state == android.media.session.PlaybackState.STATE_CONNECTING
            } ?: matching.firstOrNull()

            if (preferred != null) {
                if (play) preferred.transportControls.play() else preferred.transportControls.pause()
                return@runCatching Outcome(true, "sent $action to active media session")
            }

            val audio = ctx.getSystemService(AudioManager::class.java)
                ?: return@runCatching Outcome(false, "media service unavailable")
            val keyCode = if (play) KeyEvent.KEYCODE_MEDIA_PLAY else KeyEvent.KEYCODE_MEDIA_PAUSE
            audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
            audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
            Outcome(true, "sent system media $action command")
        }.getOrElse { error ->
            // Media-session permission is optional; try the system media-key route before failing.
            runCatching {
                val audio = ctx.getSystemService(AudioManager::class.java)
                    ?: return@runCatching Outcome(false, "media service unavailable")
                val keyCode = if (play) KeyEvent.KEYCODE_MEDIA_PLAY else KeyEvent.KEYCODE_MEDIA_PAUSE
                audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
                audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
                Outcome(true, "sent system media $action command")
            }.getOrElse { fallback ->
                Outcome(false, "could not send media $action command: ${fallback.message ?: error.message}")
            }
        }
    }

    /** Stop the active media session; prefer YouTube when a package target is supplied. */
    fun stopActiveMedia(ctx: Context, targetPackage: String? = null): Outcome {
        return runCatching {
            val listener = ComponentName(ctx, PhoneDiveNotificationService::class.java)
            val manager = ctx.getSystemService(android.media.session.MediaSessionManager::class.java)
            val controllers = runCatching { manager?.getActiveSessions(listener).orEmpty() }
                .getOrDefault(emptyList())
            val matching = if (targetPackage == null) controllers else controllers.filter { it.packageName == targetPackage }
            val preferred = matching.firstOrNull { controller ->
                val state = controller.playbackState?.state
                state == android.media.session.PlaybackState.STATE_PLAYING ||
                    state == android.media.session.PlaybackState.STATE_PAUSED ||
                    state == android.media.session.PlaybackState.STATE_BUFFERING ||
                    state == android.media.session.PlaybackState.STATE_CONNECTING
            } ?: matching.firstOrNull()
            if (preferred != null) {
                preferred.transportControls.stop()
                return@runCatching Outcome(true, "sent stop to the active media session")
            }
            val audio = ctx.getSystemService(AudioManager::class.java)
                ?: return@runCatching Outcome(false, "media service unavailable")
            audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_STOP))
            audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_STOP))
            Outcome(true, "sent system media stop command")
        }.getOrElse { error ->
            runCatching {
                val audio = ctx.getSystemService(AudioManager::class.java)
                    ?: return@runCatching Outcome(false, "media service unavailable")
                audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_STOP))
                audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_STOP))
                Outcome(true, "sent system media stop command")
            }.getOrElse { fallback ->
                Outcome(false, "could not stop active media: ${fallback.message ?: error.message}")
            }
        }
    }

    fun playStoreSearch(ctx: Context, query: String): Outcome {
        val uri = Uri.parse("market://search?q=${Uri.encode(query.trim())}&c=apps")
        // Name Google Play directly. On phones with a second store, the plain link opens an "Open with" dialog.
        val direct = launch(ctx, Intent(Intent.ACTION_VIEW, uri).setPackage("com.android.vending"), "searched Play Store for $query")
        return if (direct.ok) direct else launch(ctx, Intent(Intent.ACTION_VIEW, uri), "searched Play Store for $query")
    }

    fun webSearch(ctx: Context, query: String): Outcome {
        val url = "https://www.google.com/search?q=${Uri.encode(query.trim())}"
        return launch(ctx, Intent(Intent.ACTION_VIEW, Uri.parse(url)), "searched Google for $query")
    }

    fun setTimer(ctx: Context, seconds: Int, label: String? = null): Outcome {
        val secs = seconds.coerceIn(1, 24 * 3600)
        val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, secs)
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            if (!label.isNullOrBlank()) putExtra(AlarmClock.EXTRA_MESSAGE, label.take(60))
        }
        return launch(ctx, intent, "started ${formatDuration(secs)} timer")
    }

    fun setAlarm(ctx: Context, hour: Int, minute: Int, label: String? = null): Outcome {
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, hour.coerceIn(0, 23))
            putExtra(AlarmClock.EXTRA_MINUTES, minute.coerceIn(0, 59))
            putExtra(AlarmClock.EXTRA_SKIP_UI, false)
            if (!label.isNullOrBlank()) putExtra(AlarmClock.EXTRA_MESSAGE, label.take(60))
        }
        return launch(ctx, intent, "opened alarm for %02d:%02d".format(hour, minute))
    }

    fun emailDraft(ctx: Context, to: String, subject: String, body: String): Outcome {
        val uri = if (to.isNotBlank()) Uri.parse("mailto:${Uri.encode(to.trim())}") else Uri.parse("mailto:")
        val intent = Intent(Intent.ACTION_SENDTO, uri).apply {
            if (subject.isNotBlank()) putExtra(Intent.EXTRA_SUBJECT, subject)
            if (body.isNotBlank()) putExtra(Intent.EXTRA_TEXT, body)
        }
        return launch(ctx, intent, "opened email draft")
    }

    fun smsDraft(ctx: Context, number: String, body: String): Outcome {
        val clean = number.filter { it.isDigit() || it == '+' }
        val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$clean")).apply {
            if (body.isNotBlank()) putExtra("sms_body", body)
        }
        return launch(ctx, intent, "opened SMS draft for $clean")
    }

    fun dialNumber(ctx: Context, number: String): Outcome {
        val clean = number.filter { it.isDigit() || it == '+' }
        if (clean.isEmpty()) return Outcome(false, "call requires a phone number")
        return launch(ctx, Intent(Intent.ACTION_DIAL, Uri.parse("tel:$clean")), "opened dialer for $clean")
    }

    fun whatsappNumber(ctx: Context, digits: String, message: String): Outcome {
        val url = if (message.isBlank()) "https://wa.me/$digits"
        else "https://wa.me/$digits?text=${Uri.encode(message)}"
        val uri = Uri.parse(url)
        // Prefer an installed WhatsApp client explicitly. Business and personal editions
        // use separate package names, and a forced personal-package intent misses Business-only phones.
        for (packageName in listOf("com.whatsapp", "com.whatsapp.w4b")) {
            val intent = Intent(Intent.ACTION_VIEW, uri).setPackage(packageName)
            val resolved = runCatching {
                ctx.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
            }.getOrNull()
            if (resolved != null) {
                val result = launch(ctx, intent, "opened WhatsApp chat for $digits")
                if (result.ok) return result
            }
        }
        return launch(ctx, Intent(Intent.ACTION_VIEW, uri), "opened WhatsApp chat for $digits")
    }

    /** Launches an app's native Android ACTION_SEARCH activity when exported (Freedive AppSearch parity!). */
    fun nativeAppSearch(ctx: Context, comp: ComponentName, query: String): Boolean {
        val search = Intent(Intent.ACTION_SEARCH)
            .setPackage(comp.packageName)
            .putExtra(SearchManager.QUERY, query)
        val info = ctx.packageManager.resolveActivity(search, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo
        if (info != null && info.packageName == comp.packageName && info.exported && info.enabled && info.permission.isNullOrEmpty()) {
            search.setClassName(info.packageName, info.name)
            return launch(ctx, search, "searched ${comp.packageName}").ok
        }
        return false
    }

    fun adjustVolume(ctx: Context, mode: String): Outcome = runCatching {
        val am = ctx.getSystemService(AudioManager::class.java) ?: return Outcome(false, "audio service unavailable")
        val m = mode.lowercase().trim()
        val dir = when {
            m in setOf("up", "louder", "increase", "higher", "ارفع", "علي") -> AudioManager.ADJUST_RAISE
            m in setOf("down", "quieter", "lower", "decrease", "وطي", "اخفض") -> AudioManager.ADJUST_LOWER
            m in setOf("mute", "silent", "كتم", "صامت") -> AudioManager.ADJUST_MUTE
            m in setOf("unmute", "فك الكتم") -> AudioManager.ADJUST_UNMUTE
            else -> return Outcome(false, "use volume up|down|mute|unmute")
        }
        am.adjustStreamVolume(AudioManager.STREAM_MUSIC, dir, AudioManager.FLAG_SHOW_UI)
        Outcome(true, "volume $m")
    }.getOrElse { Outcome(false, "volume failed: ${it.message}") }

    fun calendarDraft(ctx: Context, title: String): Outcome {
        val intent = Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI).apply {
            putExtra(CalendarContract.Events.TITLE, title)
        }
        return launch(ctx, intent, "opened calendar event draft")
    }

    private fun launch(ctx: Context, intent: Intent, note: String): Outcome = runCatching {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(intent)
        Outcome(true, note)
    }.getOrElse { Outcome(false, "could not launch: ${it.message}") }

    private fun formatDuration(secs: Int): String = when {
        secs >= 3600 -> "${secs / 3600}h ${(secs % 3600) / 60}m"
        secs >= 60 -> "${secs / 60}m${if (secs % 60 > 0) " ${secs % 60}s" else ""}"
        else -> "${secs}s"
    }

    // ---- Bilingual Instant Teleport Matcher (0 LLM calls, ~100-350ms!) ----

    data class TeleportMatch(val cmdLine: String, val completesTask: Boolean)

    private val settingsAliases = mapOf(
        "wifi" to "wifi", "wi fi" to "wifi", "الواي فاي" to "wifi", "واي فاي" to "wifi", "النت" to "wifi", "الانترنت" to "wifi",
        "bluetooth" to "bluetooth", "بلوتوث" to "bluetooth", "البلوتوث" to "bluetooth",
        "display" to "display", "screen" to "display", "الشاشه" to "display", "العرض" to "display", "السطوع" to "display",
        "sound" to "sound", "audio" to "sound", "volume" to "sound", "الصوت" to "sound", "النغمات" to "sound",
        "battery" to "battery", "البطاريه" to "battery", "بطاريه" to "battery",
        "storage" to "storage", "التخزين" to "storage", "المساحه" to "storage",
        "apps" to "apps", "applications" to "apps", "التطبيقات" to "apps",
        "notifications" to "notifications", "الاشعارات" to "notifications",
        "location" to "location", "gps" to "location", "الموقع" to "location",
        "language" to "language", "اللغه" to "language",
        "keyboard" to "keyboard", "الكيبورد" to "keyboard", "لوحه المفاتيح" to "keyboard",
        "accessibility" to "accessibility", "امكانيه الوصول" to "accessibility",
        "about phone" to "about", "حول الهاتف" to "about", "عن الهاتف" to "about",
        "nfc" to "nfc", "date and time" to "date_time", "الوقت والتاريخ" to "date_time",
    )

    private val trailingExtra = Regex("""(?i)\b(and then|then tap|then open|then play|then click|and play|and message|and send|and tell)\b|وبعدين|وشغل|وابعت|وابعث|واكبس|واختار|وقلي|واقرأ""")

    private val mapsRx = Regex(
        """^(?:(?:open|launch|go to)\s+(?:google\s+)?maps\s+(?:and\s+)?(?:search(?:\s+for)?|find|look\s+for)\s+|""" +
            """(?:search\s+(?:google\s+)?maps\s+for|find\s+on\s+maps)\s+|""" +
            """(?:افتح|شغل)\s+(?:خرايط|خرائط)(?:\s+جوجل|\s+قوقل)?\s+(?:و\s*)?(?:ابحث|دور|فتش)\s+(?:عن|على)\s+|""" +
            """(?:دورلي|ابحثلي|ابحث)\s+(?:على|في|ب)\s*(?:خرايط|خرائط)(?:\s+جوجل)?\s+(?:عن|على)\s+)(.+)$"""
    )
    private val navRx = Regex(
        """^(?:navigate\s+to|directions\s+to|take\s+me\s+to|وديني\s+على|وصلني\s+على|خذني\s+على|طريق\s+)(.+)$"""
    )
    /** "Play <title> on YouTube" goes straight to YouTube search, bypassing AI planning and taps. */
    private val ytPlayRx = Regex(
        """^(?:play|watch|find)\s+(.+?)\s+(?:on|in)\s+youtube$|""" +
            """^(?:open|launch)\s+youtube\s+(?:and\s+)?(?:play|watch)\s+(.+)$|""" +
            """^(?:youtube)\s+(?:and\s+)?(?:play|watch)\s+(.+)$|""" +
            """^youtube\s+la\s+(.+?)\s+play\s+pannu$|""" +
            """^youtube\s+open\s+panni\s+(.+?)\s+play\s+(?:pannu|panne|pannidu|pannunga)$|""" +
            """^(.+?)\s+youtube\s+la\s+play\s+pannu$"""
    )
    private val ytOpenRx = Regex(
        """^(?:open|launch|start)\s+youtube(?:\s+(?:and\s+)?(?:play|watch)(?:\s+(?:a|the))?\s+video)?$|""" +
            """^youtube\s+open\s+(?:pannu|pannunga|panunga|panni|pannidu|panniko)$|""" +
            """^(?:open|launch)\s+youtube\s+(?:pannu|pannunga|pannidu|panniko)$|""" +
            """^youtube\s+la\s+video\s+play\s+(?:pannu|pannunga|panunga)$|""" +
            """^(?:open|launch)\s+(?:يوتيوب|اليوتيوب)(?:\s+(?:وشغل|شغّل)\s+(?:الفيديو|فيديو))?$"""
    )
    private val ytRx = Regex(
        """^(?:(?:open|launch)\s+youtube\s+(?:and\s+)?(?:search(?:\s+for)?|look\s+for|find)\s+|""" +
            """search\s+youtube\s+for\s+|""" +
            """(?:افتح|شغل)\s+(?:يوتيوب|اليوتيوب)\s+(?:و\s*)?(?:ابحث|دور|فتش)\s+(?:عن|على)\s+|""" +
            """(?:ابحث|دور)\s+(?:على|في|ب)\s*(?:يوتيوب|اليوتيوب)\s+(?:عن|على)\s+)(.+)$"""
    )
    private val playRx = Regex(
        """^(?:(?:open|launch)\s+(?:google\s+)?play(?:\s+store)?\s+(?:and\s+)?(?:search(?:\s+for)?|find)\s+|""" +
            """search\s+play(?:\s+store)?\s+for\s+|""" +
            """(?:افتح|شغل)\s+(?:بلاي\s*ستور|المتجر|جوجل\s+بلاي)\s+(?:و\s*)?(?:ابحث|دور)\s+(?:عن|على)\s+)(.+)$"""
    )
    private val googleRx = Regex(
        """^(?:(?:open|launch)\s+(?:google\s+)?chrome\s+(?:and\s+)?(?:search(?:\s+for)?|google|look\s+up)\s+|""" +
            """(?:google|search\s+google\s+for|search\s+for)\s+|""" +
            """(?:افتح|شغل)\s+(?:كروم|جوجل\s+كروم|جوجل)\s+(?:و\s*)?(?:ابحث|دور|فتش)\s+(?:عن|على)\s+)(.+)$"""
    )
    private val timerRx = Regex(
        """^(?:set\s+(?:a\s+)?timer\s+(?:for\s+)?|start\s+(?:a\s+)?timer\s+(?:for\s+)?|timer\s+(?:for\s+)?|""" +
            """(?:حط|اعمل|شغل|اضبط)\s+(?:مؤقت|تايمر)\s+(?:لمده\s+|ل\s*)?|مؤقت\s+)(\d+)\s*(seconds?|secs?|s|minutes?|mins?|m|hours?|hrs?|h|ثانيه|ثواني|دقيقه|دقايق|دقائق|ساعه|ساعات)$"""
    )
    private val settingsRx = Regex(
        """^(?:open|go\s+to|show)\s+(.+?)\s+settings$|^(?:open|go\s+to)\s+settings\s+(.+)$|""" +
            """^(?:افتح|فوت\s+على|روح\s+على)\s+(?:اعدادات|ضبط)\s+(.+)$"""
    )

    fun matchInstant(rawText: String): TeleportMatch? {
        val norm = Words.norm(LocalTools.arabicDigitsToLatin(rawText))
        val hasExtra = trailingExtra.containsMatchIn(norm)

        settingsRx.matchEntire(norm)?.let { m ->
            val key = (m.groupValues[1].ifEmpty { m.groupValues[2] }.ifEmpty { m.groupValues[3] }).trim()
            settingsAliases[key]?.let { page -> return TeleportMatch("settings \"$page\"", true) }
        }
        timerRx.matchEntire(norm)?.let { m ->
            val n = m.groupValues[1].toIntOrNull() ?: return null
            val unit = m.groupValues[2]
            val mult = when {
                unit.startsWith("h") || unit.startsWith("ساع") -> 3600
                unit.startsWith("m") || unit.startsWith("دق") -> 60
                else -> 1
            }
            return TeleportMatch("timer ${n * mult}", true)
        }
        mapsRx.matchEntire(norm)?.let { m ->
            val q = m.groupValues[1].trim()
            if (q.isNotEmpty() && !hasExtra) return TeleportMatch("maps ${Observation.quote(q)}", true)
        }
        navRx.matchEntire(norm)?.let { m ->
            val q = m.groupValues[1].trim()
            if (q.length >= 2 && !hasExtra) return TeleportMatch("navigate ${Observation.quote(q)}", true)
        }
        SpotifyVoiceCommand.parse(rawText)?.let { q ->
            return TeleportMatch("spotify ${Observation.quote(q)}", true)
        }
        YouTubeVoiceCommand.parse(rawText)?.let { q ->
            return TeleportMatch("yt_play ${Observation.quote(q)}", true)
        }
        ytOpenRx.matchEntire(norm)?.let {
            return TeleportMatch("yt_home", true)
        }
        ytPlayRx.matchEntire(norm)?.let { m ->
            val q = m.groupValues.drop(1).firstOrNull { it.isNotBlank() }?.trim().orEmpty()
            if (q.isNotEmpty() && !hasExtra) return TeleportMatch("yt ${Observation.quote(q)}", true)
        }
        ytRx.matchEntire(norm)?.let { m ->
            val q = m.groupValues[1].trim()
            if (q.isNotEmpty() && !hasExtra) return TeleportMatch("yt ${Observation.quote(q)}", true)
        }
        playRx.matchEntire(norm)?.let { m ->
            val q = m.groupValues[1].trim()
            if (q.isNotEmpty() && !hasExtra) return TeleportMatch("playstore ${Observation.quote(q)}", true)
        }
        googleRx.matchEntire(norm)?.let { m ->
            val q = m.groupValues[1].trim()
            if (q.isNotEmpty() && !hasExtra) return TeleportMatch("websearch ${Observation.quote(q)}", true)
        }
        return null
    }
}
