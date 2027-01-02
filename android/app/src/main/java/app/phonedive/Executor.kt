package app.phonedive

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.app.SearchManager
import android.media.AudioManager
import android.graphics.Path
import android.graphics.Rect
import android.graphics.Region
import android.net.Uri
import android.provider.MediaStore
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.text.InputType
import android.view.KeyEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import android.view.accessibility.AccessibilityWindowInfo
import android.view.inputmethod.EditorInfo
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.math.roundToInt

class Outcome(val ok: Boolean, val note: String)

/**
 * Turns device commands into Android input with:
 * - Android 13+ AccessibilityInputConnection (commitText, IME_ACTION_SEARCH/GO/NEXT, key chords), NodeKeys below 13
 * - Region-aware safe swipe routing (avoids keyboard, overlays, SeekBars)
 * - Continuous drag gestures & pre-dispatch target recheck
 * - Compound "open App -> tap/point Label" verified locally without a 2nd LLM turn
 * - Direct Android Intent Teleportation
 */
class Executor(private val svc: AgentService) {
    private var lastGestureEnd = 0L
    /** The field that PhoneDive changed last and its earlier text, for undo on Android 11 and 12. */
    private var lastEdit: Pair<AccessibilityNodeInfo, FieldText>? = null
    /** Where PhoneDive left the caret, for the rich web editors that always report it at the start. */
    private var lastCaret: Pair<AccessibilityNodeInfo, FieldText>? = null

    fun isPasswordInput(type: Int, vararg fieldCues: CharSequence?): Boolean =
        EditorSecurity.isSensitiveInputType(type, *fieldCues)

    suspend fun run(cmd: Cmd, obs: Observation, allowSensitive: Boolean = false): Outcome {
        val authorization = svc.agent.authorizeExecutorAction(cmd, obs)
        if (!authorization.approved) return Outcome(false, authorization.message)
        val outcome = when (cmd.verb) {
        "tap", "long", "double" -> pointer(cmd, obs)
        "drag" -> drag(cmd, obs)
        "swipe" -> {
            val n = cmd.nums
            val ok = swipe(obs.pxX(n[0]), obs.pxY(n[1]), obs.pxX(n[2]), obs.pxY(n[3]), (n.getOrNull(4) ?: 320).toLong().coerceIn(80, 3000))
            Outcome(ok, if (ok) "swiped" else "swipe failed")
        }
        "stroke" -> drawStroke(cmd, obs)
        "circle" -> drawCircle(cmd, obs)
        "scroll" -> scroll(cmd, obs)
        "scroll_until" -> scrollUntil(cmd.text ?: "", cmd.word ?: "down", obs)
        "wait_for" -> waitFor(cmd.text ?: "", (cmd.nums.firstOrNull() ?: 6000).toLong().coerceIn(500, 10_000))
        "type", "replace", "type_enter" -> type(cmd, obs, allowSensitive = allowSensitive || authorization.allowSensitive)
        "search" -> inAppSearch(cmd.text ?: "", obs)
        "appsearch" -> appSearch(cmd.text ?: "", cmd.word ?: "")
        "key" -> sendKey(cmd.text ?: cmd.word ?: "")
        "enter" -> enter()
        "hide_keyboard" -> hideKeyboard(obs)
        "back" -> global(AccessibilityService.GLOBAL_ACTION_BACK, "went back")
        "home" -> global(AccessibilityService.GLOBAL_ACTION_HOME, "went home")
        "recents" -> global(AccessibilityService.GLOBAL_ACTION_RECENTS, "opened recent apps")
        "notifications" -> global(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS, "opened notifications")
        "quicksettings" -> global(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS, "opened quick settings")
        "screenshot" -> takeSystemScreenshot()
        "open" -> openBuiltInTool(cmd.text ?: "") ?: open(cmd.text ?: "", cmd.word)
        "settings" -> Teleport.openSettings(svc, cmd.text ?: cmd.word ?: "")
        "default" -> Teleport.openDefaultApp(svc, cmd.text ?: cmd.word ?: "")
        "maps" -> Teleport.mapsSearch(svc, cmd.text ?: "", navigate = false)
        "navigate" -> Teleport.mapsSearch(svc, cmd.text ?: "", navigate = true)
        "yt_home" -> Teleport.openYoutube(svc)
        "yt" -> Teleport.youtubeSearch(svc, cmd.text ?: "")
        "yt_play" -> youtubePlay(cmd.text ?: "")
        "yt_pause" -> Teleport.controlActiveMedia(svc, play = false, targetPackage = "com.google.android.youtube")
        "yt_resume" -> Teleport.controlActiveMedia(svc, play = true, targetPackage = "com.google.android.youtube")
        "yt_stop" -> Teleport.stopActiveMedia(svc, targetPackage = "com.google.android.youtube")
        "yt_fullscreen" -> youtubeFullscreen()
        "spotify" -> spotifyPlay(cmd.text ?: "")
        "playstore" -> Teleport.playStoreSearch(svc, cmd.text ?: "")
        "websearch" -> Teleport.webSearch(svc, cmd.text ?: "")
        "whatsapp" -> whatsapp(cmd.text ?: "", cmd.word ?: "", approved = authorization.allowSensitive)
        "send" -> sendCurrentDraft(obs, approved = authorization.allowSensitive)
        "sms" -> Teleport.smsDraft(svc, cmd.text ?: "", cmd.word ?: "")
        "mail" -> Teleport.emailDraft(svc, cmd.text ?: "", cmd.word ?: "", cmd.extra ?: "")
        "call" -> Teleport.dialNumber(svc, cmd.text ?: "")
        "set_clip" -> setClipboard(cmd.text ?: "")
        "volume" -> Teleport.adjustVolume(svc, cmd.text ?: cmd.word ?: "")
        "device_info" -> Outcome(true, LocalTools.deviceSummary(svc, obs.app))
        "list_apps" -> Outcome(true, svc.apps.formatListResponse(cmd.text.orEmpty(), limit = 25))
        "timer" -> Teleport.setTimer(svc, cmd.nums.firstOrNull() ?: 60, cmd.text)
        "alarm" -> Teleport.setAlarm(svc, cmd.nums.getOrNull(0) ?: 7, cmd.nums.getOrNull(1) ?: 0, cmd.text)
        "diagram" -> openDiagram(cmd.text ?: "")
        "url" -> runCatching {
            svc.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(cmd.text)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            Outcome(true, "opened link")
        }.getOrElse { Outcome(false, "could not open the link") }
        else -> Outcome(false, "unknown command")
        }
        svc.agent.recordExecutorActionResult(authorization.auditId, cmd, obs, outcome, "action")
        return outcome
    }

    /**
     * Fast path for commands that do not need an Accessibility screen tree.
     *
     * The Agent calls this before building an Observation. Opening apps, Android
     * settings/intents, volume, clipboard, timers and navigation should not pay
     * the cost of traversing every visible accessibility node.
     *
     * Returns null only when the command genuinely needs the current screen.
     */
    suspend fun runFast(cmd: Cmd): Outcome? {
        val approvalObservation = if (Safety.requiresFastPreflight(cmd)) {
            runCatching { svc.screen.tree(forceFresh = true) }.getOrNull()
                ?: return Outcome(false, "Unable to validate the active screen. Nothing was executed.")
        } else null
        val authorization = approvalObservation?.let { svc.agent.authorizeExecutorAction(cmd, it) }
        if (authorization != null && !authorization.approved) return Outcome(false, authorization.message)
        val outcome = when (cmd.verb) {
        "back" -> global(AccessibilityService.GLOBAL_ACTION_BACK, "went back")
        "home" -> global(AccessibilityService.GLOBAL_ACTION_HOME, "went home")
        "recents" -> global(AccessibilityService.GLOBAL_ACTION_RECENTS, "opened recent apps")
        "notifications" -> global(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS, "opened notifications")
        "quicksettings" -> global(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS, "opened quick settings")
        "screenshot" -> takeSystemScreenshot()
        "open" -> if (cmd.word.isNullOrBlank()) openBuiltInTool(cmd.text ?: "") ?: open(cmd.text ?: "") else null
        "settings" -> Teleport.openSettings(svc, cmd.text ?: cmd.word ?: "")
        "default" -> Teleport.openDefaultApp(svc, cmd.text ?: cmd.word ?: "")
        "maps" -> Teleport.mapsSearch(svc, cmd.text ?: "", navigate = false)
        "navigate" -> Teleport.mapsSearch(svc, cmd.text ?: "", navigate = true)
        "yt_home" -> Teleport.openYoutube(svc)
        "yt" -> Teleport.youtubeSearch(svc, cmd.text ?: "")
        "yt_play" -> youtubePlay(cmd.text ?: "")
        "yt_pause" -> Teleport.controlActiveMedia(svc, play = false, targetPackage = "com.google.android.youtube")
        "yt_resume" -> Teleport.controlActiveMedia(svc, play = true, targetPackage = "com.google.android.youtube")
        "yt_stop" -> Teleport.stopActiveMedia(svc, targetPackage = "com.google.android.youtube")
        "yt_fullscreen" -> youtubeFullscreen()
        "spotify" -> spotifyPlay(cmd.text ?: "")
        "playstore" -> Teleport.playStoreSearch(svc, cmd.text ?: "")
        "websearch" -> Teleport.webSearch(svc, cmd.text ?: "")
        "sms" -> Teleport.smsDraft(svc, cmd.text ?: "", cmd.word ?: "")
        "mail" -> Teleport.emailDraft(svc, cmd.text ?: "", cmd.word ?: "", cmd.extra ?: "")
        "call" -> Teleport.dialNumber(svc, cmd.text ?: "")
        "set_clip" -> setClipboard(cmd.text ?: "")
        "volume" -> Teleport.adjustVolume(svc, cmd.text ?: cmd.word ?: "")
        "timer" -> Teleport.setTimer(svc, cmd.nums.firstOrNull() ?: 60, cmd.text)
        "alarm" -> Teleport.setAlarm(svc, cmd.nums.getOrNull(0) ?: 7, cmd.nums.getOrNull(1) ?: 0, cmd.text)
        "diagram" -> openDiagram(cmd.text ?: "")
        "url" -> runCatching {
            svc.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(cmd.text)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            Outcome(true, "opened link")
        }.getOrElse { Outcome(false, "could not open the link") }
        "list_apps" -> Outcome(true, svc.apps.formatListResponse(cmd.text.orEmpty(), limit = 25))
        "whatsapp" -> {
            val target = cmd.text ?: ""
            val digits = target.filter { it.isDigit() }
            if (digits.length >= 7) whatsapp(target, cmd.word ?: "", approved = authorization?.allowSensitive == true) else null
        }
        else -> null
        }
        if (outcome != null) {
            val auditId = authorization?.auditId ?: java.util.UUID.randomUUID().toString()
            svc.agent.recordExecutorActionResult(auditId, cmd, approvalObservation, outcome, "fast")
        }
        return outcome
    }

    /**
     * Spotify voice playback fast path:
     * 1. Try Android's standard play-from-search intent targeted only to Spotify.
     * 2. Fall back to Spotify's native search URI.
     * 3. If Spotify only shows results, select the first actionable row under Songs.
     * 4. Confirm active audio before reporting success.
     */
    private suspend fun spotifyPlay(rawQuery: String): Outcome {
        val query = rawQuery.trim()
        if (query.isEmpty()) return Outcome(false, "Spotify command needs a song or artist name.")

        val spotifyPackage = "com.spotify.music"
        val installed = runCatching {
            svc.packageManager.getPackageInfo(spotifyPackage, 0)
        }.isSuccess
        if (!installed) return Outcome(false, "Spotify is not installed on this phone.")

        val audio = svc.getSystemService(AudioManager::class.java)
        val musicWasActive = runCatching { audio?.isMusicActive == true }.getOrDefault(false)
        val spotifyWasForeground = svc.rootInActiveWindow?.packageName?.toString() == spotifyPackage
        val queryCore = Words.norm(query).removeSuffix(" songs").removeSuffix(" song").trim()
        val preopenedScreen = if (spotifyWasForeground) svc.screen.tree(forceFresh = true) else null
        val preopenedQueryMatches = preopenedScreen?.elements?.any { element ->
            if (!element.editable) false else {
                val shown = Words.norm(element.value + " " + element.label)
                queryCore.isNotEmpty() && queryCore.split(' ').all { token ->
                    token.length < 3 || shown.contains(token)
                }
            }
        } == true
        val mediaSearch = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).apply {
            setPackage(spotifyPackage)
            putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
            putExtra(SearchManager.QUERY, query)
            putExtra(Intent.EXTRA_REFERRER, Uri.parse("android-app://${svc.packageName}"))
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val launchedByMediaSearch = if (preopenedQueryMatches) false else runCatching {
            if (svc.packageManager.resolveActivity(mediaSearch, PackageManager.MATCH_DEFAULT_ONLY) == null) {
                false
            } else {
                svc.startActivity(mediaSearch)
                true
            }
        }.getOrDefault(false)

        suspend fun waitForSpotify(timeoutMs: Long): Boolean {
            val deadline = SystemClock.uptimeMillis() + timeoutMs
            while (SystemClock.uptimeMillis() < deadline) {
                if (svc.rootInActiveWindow?.packageName?.toString() == spotifyPackage) return true
                delay(45)
            }
            return svc.rootInActiveWindow?.packageName?.toString() == spotifyPackage
        }

        if (!waitForSpotify(if (launchedByMediaSearch) 2600L else 0L)) {
            val deepLink = Teleport.openSpotifySearch(svc, query)
            if (!deepLink.ok) return deepLink
            if (!waitForSpotify(4200L)) {
                return Outcome(false, "Spotify did not open. I have not marked the song as playing.")
            }
        }

        svc.awaitIdle(quietMs = 160, maxMs = 900)
        var obs = if (preopenedQueryMatches) preopenedScreen!! else svc.screen.tree(forceFresh = true)
        if (obs.pkg != spotifyPackage) {
            return Outcome(false, "Spotify is not the active app. Playback was not confirmed.")
        }

        fun rows(snapshot: Observation) = snapshot.elements.map { element ->
            SpotifyUiRow(
                id = element.id,
                label = element.label,
                role = element.role,
                top = element.bounds.top,
                bottom = element.bounds.bottom,
                width = element.bounds.width(),
                height = element.bounds.height(),
                interactive = element.node.isClickable || clickable(element.node) != null,
                editable = element.editable,
            )
        }
        val audioActiveNow = runCatching { audio?.isMusicActive == true }.getOrDefault(false)
        val spotifyPauseVisible = obs.elements.any {
            Words.norm(it.label) in setOf("pause", "pause playback", "pause track", "pause song")
        }
        if (!musicWasActive && audioActiveNow && spotifyPauseVisible) {
            return Outcome(true, "Spotify started playing $query.")
        }

        var targetId = SpotifyTrackSelector.firstSongRow(rows(obs), obs.width, obs.height)
        // MEDIA_PLAY_FROM_SEARCH is not implemented by every Spotify build. If it only opens
        // Spotify's home/search shell, switch to Spotify's own search deep link.
        if (targetId == null && launchedByMediaSearch) {
            val deepLink = Teleport.openSpotifySearch(svc, query)
            if (!deepLink.ok) return deepLink
            if (!waitForSpotify(1800L)) {
                return Outcome(false, "Spotify search could not be opened; playback was not started.")
            }
            svc.awaitIdle(quietMs = 180, maxMs = 1000)
            obs = svc.screen.tree(forceFresh = true)
            if (obs.pkg == spotifyPackage && !musicWasActive &&
                runCatching { audio?.isMusicActive == true }.getOrDefault(false)) {
                return Outcome(true, "Spotify started playing $query.")
            }
            targetId = SpotifyTrackSelector.firstSongRow(rows(obs), obs.width, obs.height)
        }
        // Search results can arrive after the Spotify activity has opened; retry briefly without a full-screen capture.
        for (attempt in 0 until 8) {
            if (targetId != null) break
            svc.awaitIdle(quietMs = 110, maxMs = 450)
            delay(110)
            obs = svc.screen.tree(forceFresh = true)
            if (obs.pkg == spotifyPackage) {
                targetId = SpotifyTrackSelector.firstSongRow(rows(obs), obs.width, obs.height)
            }
        }
        val target = targetId?.let(obs::element)
            ?: return Outcome(false, "Spotify search opened, but I could not identify a song row under Songs. Playback was not started.")
        val beforeTapFingerprint = obs.fingerprint
        val tap = pointer(Cmd("tap", ref = target.id, raw = "tap Spotify song row #${target.id}"), obs)
        if (!tap.ok) return Outcome(false, "Spotify showed a song result, but I could not select it: ${tap.note}")

        val playbackDeadline = SystemClock.uptimeMillis() + 6500L
        var active = false
        var screenChanged = false
        var lastVerifyAt = 0L
        while (SystemClock.uptimeMillis() < playbackDeadline) {
            val now = SystemClock.uptimeMillis()
            val packageNow = svc.rootInActiveWindow?.packageName?.toString()
            val audioNow = runCatching { audio?.isMusicActive == true }.getOrDefault(false)
            if (now - lastVerifyAt >= 300L) {
                lastVerifyAt = now
                val afterTap = svc.screen.tree(forceFresh = true)
                screenChanged = afterTap.pkg == spotifyPackage && afterTap.fingerprint != beforeTapFingerprint
            }
            if (audioNow && packageNow == spotifyPackage && screenChanged) {
                active = true
                break
            }
            delay(120)
        }
        return if (active) {
            Outcome(true, "Spotify is playing $query.")
        } else {
            Outcome(false, "I selected a Spotify song, but playback did not become active. I have not marked it as playing.")
        }
    }


    /** YouTube voice playback: search, select a matching accessible result, and verify playback. */
    private suspend fun youtubePlay(query: String): Outcome {
        val clean = query.trim()
        if (clean.isEmpty()) return Outcome(false, "YouTube command needs a video or song name.")
        val youtubePackage = "com.google.android.youtube"
        if (runCatching { svc.packageManager.getPackageInfo(youtubePackage, 0) }.isFailure) {
            return Outcome(false, "YouTube is not installed on this phone.")
        }
        val search = Teleport.youtubeSearch(svc, clean)
        if (!search.ok) return search
        val openDeadline = SystemClock.uptimeMillis() + 4800L
        while (SystemClock.uptimeMillis() < openDeadline &&
            svc.rootInActiveWindow?.packageName?.toString() != youtubePackage) delay(90)
        if (svc.rootInActiveWindow?.packageName?.toString() != youtubePackage) {
            return Outcome(false, "YouTube search did not open in the YouTube app.")
        }
        svc.awaitIdle(quietMs = 160, maxMs = 900)
        fun rows(snapshot: Observation) = snapshot.elements.map { e ->
            YouTubeUiRow(
                id = e.id, label = e.label, contentDescription = e.node.contentDescription?.toString().orEmpty(),
                viewId = e.viewId, role = e.role, top = e.bounds.top, bottom = e.bounds.bottom,
                width = e.bounds.width(), height = e.bounds.height(),
                interactive = e.node.isClickable || clickable(e.node) != null,
                enabled = e.node.isEnabled && e.node.isVisibleToUser,
            )
        }
        var obs = svc.screen.tree(forceFresh = true)
        var targetId = YouTubeVideoSelector.firstVideoRow(rows(obs), clean, obs.width, obs.height)
        var attempts = 0
        while (targetId == null && attempts++ < 12) {
            delay(180)
            obs = svc.screen.tree(forceFresh = true)
            if (obs.pkg == youtubePackage) targetId = YouTubeVideoSelector.firstVideoRow(rows(obs), clean, obs.width, obs.height)
        }
        val target = targetId?.let(obs::element)
            ?: return Outcome(false, "YouTube search opened, but no safe matching video result was exposed. I did not tap a random item.")
        val before = obs.fingerprint
        val tap = pointer(Cmd("tap", ref = target.id, raw = "semantic YouTube result click"), obs)
        if (!tap.ok) return Outcome(false, "YouTube result could not be activated safely: ${tap.note}")
        val deadline = SystemClock.uptimeMillis() + 14_000L
        while (SystemClock.uptimeMillis() < deadline) {
            val after = svc.screen.tree(forceFresh = true)
            val audioActive = runCatching { svc.getSystemService(AudioManager::class.java)?.isMusicActive == true }.getOrDefault(false)
            val labels = after.elements.map { Words.norm(it.label + " " + it.node.contentDescription?.toString().orEmpty()) }
            val pauseVisible = labels.any { it in setOf("pause", "pause video", "pause playback") }
            val skipVisible = labels.any { it in setOf("skip", "skip ad", "skip ads") }
            if (after.pkg == youtubePackage && after.fingerprint != before && pauseVisible && audioActive && !skipVisible) {
                val fullScreen = youtubeFullscreen()
                return Outcome(
                    true,
                    if (fullScreen.ok) "YouTube is playing $clean in full screen."
                    else "YouTube is playing $clean, but full screen was not enabled: ${fullScreen.note}"
                )
            }
            delay(180)
        }
        return Outcome(false, "I selected the YouTube result, but active video playback was not confirmed. I have not marked it as playing.")
    }

    /** Click YouTube's own full-screen control through Accessibility, revealing hidden player controls when needed. */
    private suspend fun youtubeFullscreen(): Outcome {
        val youtubePackage = "com.google.android.youtube"
        var root = svc.rootInActiveWindow
            ?: return Outcome(false, "YouTube screen is not available to Accessibility.")
        if (root.packageName?.toString() != youtubePackage) {
            return Outcome(false, "Open a YouTube video first.")
        }
        val (beforeWidth, beforeHeight) = svc.screen.size()

        fun findControl(screenRoot: AccessibilityNodeInfo): Pair<AccessibilityNodeInfo?, Boolean> {
            val pending = ArrayList<AccessibilityNodeInfo>()
            pending += screenRoot
            var visited = 0
            var button: AccessibilityNodeInfo? = null
            var alreadyFullScreen = false
            while (pending.isNotEmpty() && visited++ < 1600) {
                val node = pending.removeAt(pending.lastIndex)
                val label = Words.norm(
                    node.text?.toString().orEmpty() + " " + node.contentDescription?.toString().orEmpty()
                )
                val id = node.viewIdResourceName.orEmpty().lowercase()
                if (label.contains("exit full screen") || label.contains("exit fullscreen") ||
                    id.contains("exit_fullscreen") || id.contains("exit-fullscreen")
                ) alreadyFullScreen = true

                val isFullScreenButton = !label.contains("exit") && (
                    id.contains("fullscreen") || id.contains("full_screen") ||
                        id.contains("expand_to_fullscreen") ||
                        label.contains("full screen") || label.contains("fullscreen")
                    )
                if (isFullScreenButton && node.isVisibleToUser && node.isEnabled) {
                    var target: AccessibilityNodeInfo? = node
                    var depth = 0
                    while (target != null && depth < 6 && !target.isClickable) {
                        target = target.parent
                        depth++
                    }
                    if (target != null && target.isClickable && target.isEnabled && target.isVisibleToUser) {
                        button = target
                        break
                    }
                }
                for (i in 0 until node.childCount) {
                    runCatching { node.getChild(i) }.getOrNull()?.let(pending::add)
                }
            }
            return button to alreadyFullScreen
        }

        fun playerCenter(screenRoot: AccessibilityNodeInfo): Pair<Float, Float>? {
            val (screenWidth, screenHeight) = svc.screen.size()
            if (screenWidth <= 0 || screenHeight <= 0) return null
            val pending = ArrayList<AccessibilityNodeInfo>()
            pending += screenRoot
            var visited = 0
            var best: Rect? = null
            var bestArea = 0L
            while (pending.isNotEmpty() && visited++ < 1600) {
                val node = pending.removeAt(pending.lastIndex)
                val id = node.viewIdResourceName.orEmpty().lowercase()
                val className = node.className?.toString().orEmpty().lowercase()
                val isPlayerSurface = id.contains("player_view") || id.contains("watch_player") ||
                    id.contains("player_surface") || id.contains("player_container") ||
                    className.contains("surfaceview") || className.contains("textureview") ||
                    className.contains("playerview")
                if (isPlayerSurface && node.isVisibleToUser) {
                    val bounds = Rect().also(node::getBoundsInScreen)
                    if (bounds.intersect(0, 0, screenWidth, screenHeight)) {
                        val area = bounds.width().toLong() * bounds.height().toLong()
                        val largeEnough = bounds.width() >= screenWidth * 0.32f &&
                            bounds.height() >= screenHeight * 0.16f &&
                            area >= screenWidth.toLong() * screenHeight.toLong() / 10L
                        if (largeEnough && area > bestArea) {
                            best = Rect(bounds)
                            bestArea = area
                        }
                    }
                }
                for (i in 0 until node.childCount) {
                    runCatching { node.getChild(i) }.getOrNull()?.let(pending::add)
                }
            }
            val bounds = best ?: return null
            return bounds.exactCenterX() to bounds.exactCenterY()
        }

        var (button, alreadyFullScreen) = findControl(root)
        if (alreadyFullScreen) return Outcome(true, "YouTube is already in full screen.")

        // YouTube hides its player buttons after a short delay. A centre tap on the actual player
        // surface reveals them without selecting an unrelated screen item.
        if (button == null && svc.isDeviceInteractiveAndUnlocked()) {
            val center = playerCenter(root)
            if (center != null) {
                val revealed = runCatching {
                    stroke(center.first, center.second, center.first, center.second, 45L)
                }.getOrDefault(false)
                if (revealed) {
                    delay(320L)
                    root = svc.rootInActiveWindow
                        ?: return Outcome(false, "YouTube closed the player before full screen could be enabled.")
                    if (root.packageName?.toString() != youtubePackage) {
                        return Outcome(false, "YouTube is no longer the foreground app.")
                    }
                    val found = findControl(root)
                    button = found.first
                    alreadyFullScreen = found.second
                    if (alreadyFullScreen) return Outcome(true, "YouTube is already in full screen.")
                }
            }
        }

        val fullScreenButton = button
            ?: return Outcome(false, "YouTube's full-screen control did not appear. Make sure a video is open and the player controls are visible.")
        val clicked = runCatching {
            fullScreenButton.refresh() && fullScreenButton.isEnabled && fullScreenButton.isVisibleToUser &&
                fullScreenButton.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        }.getOrDefault(false)
        if (!clicked) return Outcome(false, "YouTube rejected the full-screen button action.")

        delay(500L)
        val after = svc.screen.tree(forceFresh = true)
        val confirmed = after.pkg == youtubePackage && after.elements.any { element ->
            val label = Words.norm(element.label + " " + element.node.contentDescription?.toString().orEmpty())
            val id = element.viewId.lowercase()
            label.contains("exit full screen") || label.contains("exit fullscreen") ||
                id.contains("exit_fullscreen") || id.contains("exit-fullscreen")
        }
        val rotatedToLandscape = beforeWidth <= beforeHeight && after.width > after.height
        return if (confirmed || (after.pkg == youtubePackage && rotatedToLandscape)) {
            Outcome(true, "YouTube full screen enabled.")
        } else {
            Outcome(false, "The full-screen action was sent, but Android could not verify the screen change.")
        }
    }

    private fun openDiagram(json: String): Outcome {
        val spec = DiagramSpecParser.parse(json)
            ?: return Outcome(false, "diagram data was invalid or contained no supported 3D objects")
        return runCatching {
            svc.startActivity(
                Intent(svc, DiagramActivity::class.java)
                    .putExtra(DiagramActivity.EXTRA_SCENE, json)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            )
            Outcome(true, "opened 3D diagram: " + spec.title)
        }.getOrElse { Outcome(false, "could not open the 3D diagram: " + (it.message ?: "activity launch failed")) }
    }
    /** Screen point for a command: element #N, 0-1000 grid point, or named label ("Search", "Send"). */
    fun target(cmd: Cmd, obs: Observation): Pair<Float, Float>? {
        cmd.ref?.let { id ->
            val e = obs.element(id) ?: return null
            return e.bounds.exactCenterX() to e.bounds.exactCenterY()
        }
        if (cmd.nums.size >= 2) return obs.pxX(cmd.nums[0]) to obs.pxY(cmd.nums[1])
        cmd.text?.takeIf { it.isNotBlank() }?.let { label ->
            val e = findElementByLabel(label, obs) ?: return null
            return e.bounds.exactCenterX() to e.bounds.exactCenterY()
        }
        return null
    }

    private fun findElementByLabel(query: String, obs: Observation): Element? = obs.findByLabel(query)

    private fun hasActiveObservationFocus(obs: Observation): Boolean =
        InputFocusGuard.matchesObservation(
            expectedWindowId = obs.windowId,
            expectedWindowSerial = obs.windowSerial,
            expectedPackage = obs.pkg,
            actual = InputFocusGuard.capture(svc),
        )

    private fun refreshPoint(cmd: Cmd, obs: Observation): Pair<Float, Float>? {
        if (svc.windowSerial != obs.windowSerial || svc.screen.activeWindowId() != obs.windowId) return null
        if (cmd.ref == null && cmd.nums.size == 2) {
            if (cmd.nums.any { it !in 0..1000 }) return null
            return obs.pxX(cmd.nums[0]) to obs.pxY(cmd.nums[1])
        }
        val el = (if (cmd.ref != null) obs.element(cmd.ref) else obs.findByLabel(cmd.text.orEmpty())) ?: return null
        if (cmd.text != null && !el.label.trim().equals(cmd.text.trim(), true)) return null
        if (!el.node.refresh() || !el.node.isEnabled || !el.node.isVisibleToUser) return null
        val bounds = Rect().also(el.node::getBoundsInScreen)
        if (bounds.isEmpty || !bounds.intersect(0, 0, obs.width, obs.height) || bounds != el.bounds) return null
        if (!svc.screen.stillMatches(el)) return null
        return bounds.exactCenterX() to bounds.exactCenterY()
    }

    private suspend fun pointer(cmd: Cmd, obs: Observation): Outcome {
        if (obs.sensitiveSystemDialog) return Outcome(false, "blocked over system permission/install dialog")
        if (!svc.isDeviceInteractiveAndUnlocked()) return Outcome(false, "screen is locked or off")
        val (x, y) = refreshPoint(cmd, obs) ?: return Outcome(false, "target missing, ambiguous, disabled or changed. Inspect the latest screen.")
        // Label / element clicks must use the view's accessibility action. Never tap the centre
        // of a text label when that point may sit outside its actual clickable parent.
        val semanticOnly = cmd.verb == "tap" && cmd.nums.isEmpty() && (cmd.ref != null || cmd.text != null)
        if (cmd.verb == "tap") {
            val target = when {
                cmd.ref != null -> obs.element(cmd.ref)
                cmd.text != null -> obs.findByLabel(cmd.text)
                else -> null
            }
            val clickNode = target?.node?.let(::clickable) ?: target?.node
            val clicked = clickNode?.let { node ->
                runCatching {
                    node.refresh() && node.isEnabled && node.isVisibleToUser &&
                        node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                }.getOrDefault(false)
            } == true
            if (clicked) {
                lastGestureEnd = SystemClock.uptimeMillis()
                return Outcome(true, "semantic tap done")
            }
            if (semanticOnly) return Outcome(false, "the item exposes no working accessibility click; no coordinate tap was attempted")
        }
        if (semanticOnly) return Outcome(false, "the item could not be safely activated")
        // Coordinate gestures are reserved for commands that explicitly provide coordinates.
        svc.overlay.cursorTo(x, y, press = true)
        val gap = MIN_TAP_GAP_MS - (SystemClock.uptimeMillis() - lastGestureEnd)
        if (gap > 0) {
            delay(gap)
            if (refreshPoint(cmd, obs) != (x to y)) return Outcome(false, "target changed before gesture")
        }
        val ok = when (cmd.verb) {
            "long" -> stroke(x, y, x, y, 600)
            "double" -> doubleTap(x, y)
            else -> stroke(x, y, x, y, 45)
        }
        return Outcome(ok, if (ok) "${cmd.verb} done" else "${cmd.verb} failed")
    }

    /** Opens the default launcher's App Drawer directly via `Intent.ACTION_ALL_APPS` (Joyride spotlight pattern). */
    fun openAppDrawer(): Boolean = runCatching {
        val home = svc.packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
        val pkg = home?.activityInfo?.packageName ?: return false
        svc.startActivity(Intent(Intent.ACTION_ALL_APPS).setPackage(pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    }.getOrDefault(false)

    private suspend fun drag(cmd: Cmd, obs: Observation): Outcome {
        val (x1, y1, x2, y2) = if (cmd.ref != null && cmd.ref2 != null) {
            val a = obs.element(cmd.ref) ?: return Outcome(false, "element #${cmd.ref} not found")
            val b = obs.element(cmd.ref2) ?: return Outcome(false, "element #${cmd.ref2} not found")
            floatArrayOf(a.bounds.exactCenterX(), a.bounds.exactCenterY(), b.bounds.exactCenterX(), b.bounds.exactCenterY())
        } else if (cmd.nums.size >= 4) {
            floatArrayOf(obs.pxX(cmd.nums[0]), obs.pxY(cmd.nums[1]), obs.pxX(cmd.nums[2]), obs.pxY(cmd.nums[3]))
        } else return Outcome(false, "drag needs two targets or 4 coordinates")

        svc.overlay.cursorTo(x1, y1, press = true)
        delay(60)
        // Use Android's two-phase hold-then-slide gesture (like Joyride's continued stroke) so drag-and-drop engages reliably.
        val hold = GestureDescription.StrokeDescription(Path().apply { moveTo(x1, y1) }, 0, 260, true)
        val okHold = dispatch(GestureDescription.Builder().addStroke(hold).build(), 260, x1, y1)
        if (!okHold) return Outcome(false, "drag hold failed")
        svc.overlay.cursorTo(x2, y2, press = false)
        val move = hold.continueStroke(Path().apply { moveTo(x1, y1); lineTo(x2, y2) }, 0, 380, false)
        val okMove = dispatch(GestureDescription.Builder().addStroke(move).build(), 380, x2, y2)
        return Outcome(okMove, if (okMove) "dragged" else "drag failed")
    }

    private fun clickable(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var n: AccessibilityNodeInfo? = node
        var depth = 0
        while (n != null && depth < 8) {
            if (n.isClickable) return n
            n = n.parent; depth++
        }
        return null
    }

    /** Region-aware safe scroll (subtracts keyboard, higher system layers, and SeekBars like Freedive's AgentGesture). */
    private suspend fun scroll(cmd: Cmd, obs: Observation): Outcome {
        val baseArea: Rect = cmd.ref?.let { obs.element(it)?.bounds }
            ?: obs.elements.filter { it.scrollable }.maxByOrNull { it.bounds.width().toLong() * it.bounds.height() }?.bounds
            ?: Rect(0, obs.height / 5, obs.width, obs.height * 4 / 5)

        val safe = Region(baseArea)
        // Subtract keyboard & system overlays above the app window.
        runCatching {
            val wins = svc.windows
            val appLayer = wins.firstOrNull { it.id == obs.windowId }?.layer ?: 0
            for (w in wins) {
                if (w.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD ||
                    (w.id != obs.windowId && w.layer > appLayer && w.root?.packageName != svc.packageName)) {
                    val r = Rect().also(w::getBoundsInScreen)
                    safe.op(r, Region.Op.DIFFERENCE)
                }
            }
        }
        val area = safe.bounds.takeIf { !it.isEmpty && it.width() > 60 && it.height() > 100 } ?: baseArea
        val cx = area.exactCenterX(); val cy = area.exactCenterY()
        val dy = area.height() * 0.34f; val dx = area.width() * 0.34f
        val ok = when (cmd.word) {
            "up" -> swipe(cx, cy - dy, cx, cy + dy, 300)
            "left" -> swipe(cx - dx, cy, cx + dx, cy, 300)
            "right" -> swipe(cx + dx, cy, cx - dx, cy, 300)
            else -> swipe(cx, cy + dy, cx, cy - dy, 300)
        }
        return Outcome(ok, if (ok) "scrolled ${cmd.word}" else "scroll failed")
    }

    /**
     * Hybrid text entry:
     * 1. Focuses target field (waiting up to 900ms after a prior tap).
     * 2. Uses Android 13+ AccessibilityInputConnection.commitText when available (works in WebViews/Flutter/Compose!).
     * 3. Falls back to ACTION_SET_TEXT + caret placement.
     */
    private suspend fun type(cmd: Cmd, obs: Observation, allowSensitive: Boolean = false): Outcome {
        val text = cmd.text ?: return Outcome(false, "nothing to type")
        var activeObs = obs
        if (!hasActiveObservationFocus(obs)) {
            return Outcome(false, "The active app or input focus changed; nothing was typed. Recheck the text field.")
        }
        val targetEl: Element? = when {
            cmd.ref != null -> obs.element(cmd.ref)
                ?: return Outcome(false, "target field #${cmd.ref} not found on current screen; nothing was typed. Tap the field first.")
            !cmd.word.isNullOrBlank() -> findElementByLabel(cmd.word, obs)
                ?: return Outcome(false, "target field \"${cmd.word}\" not found on current screen; nothing was typed. Tap the field first.")
            else -> null
        }
        var node: AccessibilityNodeInfo? = targetEl?.node ?: focusedField()
        if (node != null) {
            node.refresh()
            if (!node.isEditable) node = editableInside(node)
        }
        // Recheck the foreground window before focusing or writing into a candidate editor.
        if (node != null) {
            if (node.packageName?.toString() != obs.pkg || !node.isVisibleToUser) {
                return Outcome(false, "The target field belongs to a different or inactive app; nothing was typed.")
            }
            if (!node.isFocused) {
                runCatching {
                    node.performAction(AccessibilityNodeInfo.ACTION_CLICK) ||
                        node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                }.getOrDefault(false)
                delay(90)
                if (!runCatching { node.refresh() }.getOrDefault(false) || !node.isFocused) {
                    return Outcome(false, "The text field did not receive input focus; nothing was typed.")
                }
                // Opening the keyboard updates Accessibility window serials. Rebase only after
                // confirming the same app and a focused editable field are still active.
                val fresh = svc.screen.tree(forceFresh = true)
                val focusNow = InputFocusGuard.capture(svc)
                if (fresh.pkg != obs.pkg || !InputFocusGuard.isUsable(focusNow) ||
                    focusNow.packageName != obs.pkg || fresh.windowId != focusNow.windowId
                ) {
                    return Outcome(false, "The active app changed while focusing the text field; nothing was typed.")
                }
                val originalViewId = node.viewIdResourceName.orEmpty()
                val candidateNode = fresh.elements.firstOrNull { element ->
                    element.editable && element.node.isFocused &&
                        (originalViewId.isBlank() || element.viewId == originalViewId)
                }?.node ?: focusedField()
                val verifiedNode = candidateNode
                    ?: return Outcome(false, "The focused text field could not be re-verified; nothing was typed.")
                if (!verifiedNode.isFocused || verifiedNode.packageName?.toString() != obs.pkg) {
                    return Outcome(false, "The focused text field could not be re-verified; nothing was typed.")
                }
                node = verifiedNode
                activeObs = fresh
            }
        }
        val shouldReplace = cmd.verb == "replace"
        val shouldSubmit = cmd.verb == "type_enter"
        // Check Android 13+ IME InputConnection (handles custom/tree-less editors & WebViews across all providers!).
        if (Build.VERSION.SDK_INT >= 33) {
            val ime = svc.inputMethod
            val info = ime?.currentInputEditorInfo
            val conn = if (ime != null && ime.currentInputStarted) ime.currentInputConnection else null
            val activeFocus = InputFocusGuard.capture(svc)
            val activeWinId = activeFocus.windowId
            val imeCues = info?.let {
                listOfNotNull(it.hintText, it.label, it.fieldName)
                    .map { s -> s.toString().trim() }
                    .filter { s -> s.isNotEmpty() }
                    .joinToString(" ")
            }.orEmpty()
            val nodeSensitive = node != null && (
                node.isPassword || EditorSecurity.isSensitiveInputType(
                    node.inputType,
                    node.hintText,
                    node.contentDescription,
                    node.viewIdResourceName,
                    runCatching { node.labeledBy?.text }.getOrNull(),
                    imeCues,
                )
            )
            val imeSensitive = info != null && EditorSecurity.isSensitiveInputType(
                info.inputType,
                info.hintText,
                info.label,
                info.fieldName,
                node?.hintText,
                node?.contentDescription,
                node?.viewIdResourceName,
            )
            val treeLessAllowed = node == null && info != null && info.packageName == activeObs.pkg &&
                (allowSensitive || svc.editorBinding?.matches(activeWinId, info.packageName, info.inputType, imeCues) == true)
            val nodeAllowed = node != null && (allowSensitive || !nodeSensitive)
            val imeAllowed = info != null && info.packageName == activeObs.pkg && (allowSensitive || !imeSensitive)
            val focusedNodeOrIme = (node?.isFocused == true) || (ime?.currentInputStarted == true && info?.packageName == activeObs.pkg)
            if (conn != null && imeAllowed && focusedNodeOrIme &&
                InputFocusGuard.matchesObservation(activeObs.windowId, activeObs.windowSerial, activeObs.pkg, activeFocus) &&
                (nodeAllowed || treeLessAllowed)
            ) {
                if (!hasActiveObservationFocus(activeObs)) {
                    return Outcome(false, "Input focus changed before text entry; nothing was typed.")
                }
                val existing = node?.let { if (it.isShowingHintText) "" else it.text?.toString().orEmpty() } ?: ""
                if (shouldReplace && existing.isNotEmpty()) {
                    conn.performContextMenuAction(android.R.id.selectAll)
                }
                val selectionBeforeCommit = node?.let(::readField)
                val expectedAfterCommit = when {
                    node == null -> null
                    shouldReplace -> text
                    selectionBeforeCommit != null ->
                        EditorSecurity.spliceText(existing, selectionBeforeCommit.start, selectionBeforeCommit.end, text)?.first
                    else -> null
                }
                if (!hasActiveObservationFocus(activeObs) ||
                    (node != null && !node.isFocused && !(ime.currentInputStarted && info?.packageName == activeObs.pkg))
                ) {
                    return Outcome(false, "Input focus changed before text commit; nothing was typed.")
                }
                val commitAccepted = runCatching { conn.commitText(text, 1, null) }.isSuccess
                if (commitAccepted) {
                    delay(55)
                    val visibleAfter = node?.let { field ->
                        runCatching {
                            if (field.refresh()) {
                                if (field.isShowingHintText) "" else field.text?.toString().orEmpty()
                            } else null
                        }.getOrNull()
                    }
                    val verified = when {
                        visibleAfter == null -> treeLessAllowed && commitAccepted
                        expectedAfterCommit != null -> visibleAfter == expectedAfterCommit
                        else -> visibleAfter != existing && visibleAfter.contains(text)
                    }
                    if (verified) {
                        node?.let {
                            val r = Rect().also(it::getBoundsInScreen)
                            if (!r.isEmpty) svc.overlay.cursorTo(r.exactCenterX(), r.exactCenterY(), press = false)
                        }
                        if (shouldSubmit) {
                            delay(80)
                            if (!hasActiveObservationFocus(activeObs)) {
                                return Outcome(false, "Text was entered, but focus changed before submit; the message was not submitted.")
                            }
                            val sub = enter()
                            return Outcome(sub.ok, "typed via IME and ${sub.note}")
                        }
                        return Outcome(true, if (shouldReplace) "replaced via IME" else "typed via IME")
                    }
                    // The IME call may return without updating the real field. Use the node
                    // setter below instead of reporting false success.
                }
            }
        }
        node ?: return Outcome(false, "no text field is focused; tap a field first")
        if (!hasActiveObservationFocus(activeObs) || !node.refresh() || !node.isFocused ||
            node.packageName?.toString() != obs.pkg || !node.isVisibleToUser
        ) {
            return Outcome(false, "The active window no longer owns the text cursor; nothing was typed.")
        }
        val fallbackSensitive = node.isPassword || EditorSecurity.isSensitiveInputType(
            node.inputType,
            node.hintText,
            node.contentDescription,
            node.viewIdResourceName,
            runCatching { node.labeledBy?.text }.getOrNull(),
        )
        if (!allowSensitive && fallbackSensitive) {
            return Outcome(false, "refused to type into password field without explicit approval")
        }
        // A password field shows dots in place of its text, so the dots must not be typed back.
        val existingText = if (node.isShowingHintText || (node.isPassword && Build.VERSION.SDK_INT < 33)) "" else node.text?.toString().orEmpty()
        val caret = readField(node)
        val (finalText, caretPos) = if (!shouldReplace && existingText.isNotEmpty()) {
            EditorSecurity.spliceText(existingText, caret.start, caret.end, text)
                ?: ((existingText + text) to (existingText.length + text.length))
        } else {
            text to text.length
        }
        rememberEdit(node)
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, finalText) }
        if (!hasActiveObservationFocus(activeObs) || !node.isFocused) {
            return Outcome(false, "Input focus changed before text commit; nothing was typed.")
        }
        val ok = node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        if (ok) {
            runCatching { node.refresh() }
            val visibleText = runCatching { node.text?.toString() }.getOrNull()
            if (visibleText != null && visibleText != finalText) {
                return Outcome(false, "The editor accepted the text action, but its visible value did not match the requested text.")
            }
            val end = Bundle().apply {
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, caretPos)
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, caretPos)
            }
            node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, end)
            rememberCaret(node, FieldText(finalText, caretPos, caretPos))
            val r = Rect().also(node::getBoundsInScreen)
            svc.overlay.cursorTo(r.exactCenterX(), r.exactCenterY(), press = false)
            if (shouldSubmit) {
                delay(100)
                val sub = enter()
                return Outcome(true, "typed and ${sub.note}")
            }
        }
        if (!ok && Build.VERSION.SDK_INT < 33) {
            if (shouldReplace) NodeKeys.select(node, 0, existingText.length)
            if (setClipboard(text).ok && node.performAction(AccessibilityNodeInfo.ACTION_PASTE)) {
                if (shouldSubmit) {
                    delay(100)
                    return Outcome(true, "pasted and ${enter().note}")
                }
                return Outcome(true, "pasted")
            }
        }
        return Outcome(ok, if (ok) (if (shouldReplace) "replaced" else "typed") else "the field refused the text")
    }

    /** Keyboard chords & editor navigation via Android 13+ AccessibilityInputConnection (ported from Joyride SkydiveEditor). */
    private suspend fun sendKey(raw: String): Outcome {
        val k = raw.trim().lowercase()
        if (Build.VERSION.SDK_INT >= 33) {
            val ime = svc.inputMethod
            val info = ime?.currentInputEditorInfo
            val conn = if (ime != null && ime.currentInputStarted) ime.currentInputConnection else null
            if (conn != null) {
                when (k) {
                    "clear", "clear_all" -> {
                        conn.performContextMenuAction(android.R.id.selectAll)
                        val now = SystemClock.uptimeMillis()
                        conn.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DEL, 0))
                        conn.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DEL, 0))
                        return Outcome(true, "cleared field")
                    }
                    "select_all", "ctrl+a" -> { conn.performContextMenuAction(android.R.id.selectAll); return Outcome(true, "selected all") }
                    "copy", "ctrl+c" -> { conn.performContextMenuAction(android.R.id.copy); return Outcome(true, "copied") }
                    "paste", "ctrl+v" -> { conn.performContextMenuAction(android.R.id.paste); return Outcome(true, "pasted") }
                    "cut", "ctrl+x" -> { conn.performContextMenuAction(android.R.id.cut); return Outcome(true, "cut") }
                    "undo", "ctrl+z" -> { conn.performContextMenuAction(android.R.id.undo); return Outcome(true, "undid") }
                    "tab" -> {
                        val nav = info?.let { EditorSecurity.safeNavigationAction("tab", it.imeOptions) }
                        if (nav != null) {
                            conn.performEditorAction(nav); return Outcome(true, "next field")
                        }
                    }
                    "search" -> { conn.performEditorAction(EditorInfo.IME_ACTION_SEARCH); return Outcome(true, "submitted search") }
                    "go" -> { conn.performEditorAction(EditorInfo.IME_ACTION_GO); return Outcome(true, "pressed go") }
                    "next" -> { conn.performEditorAction(EditorInfo.IME_ACTION_NEXT); return Outcome(true, "pressed next") }
                    "done" -> { conn.performEditorAction(EditorInfo.IME_ACTION_DONE); return Outcome(true, "pressed done") }
                }
                val keyCode = when (k) {
                    "backspace", "del" -> KeyEvent.KEYCODE_DEL
                    "delete", "forward_delete" -> KeyEvent.KEYCODE_FORWARD_DEL
                    "left" -> KeyEvent.KEYCODE_DPAD_LEFT
                    "right" -> KeyEvent.KEYCODE_DPAD_RIGHT
                    "up" -> KeyEvent.KEYCODE_DPAD_UP
                    "down" -> KeyEvent.KEYCODE_DPAD_DOWN
                    "home" -> KeyEvent.KEYCODE_MOVE_HOME
                    "end" -> KeyEvent.KEYCODE_MOVE_END
                    "enter", "return" -> KeyEvent.KEYCODE_ENTER
                    else -> -1
                }
                if (keyCode > 0) {
                    val now = SystemClock.uptimeMillis()
                    conn.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
                    conn.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0))
                    return Outcome(true, "pressed $k")
                }
            }
        }
        if (k == "clear" || k == "clear_all") {
            val node = focusedField()
            if (node != null) {
                rememberEdit(node)
                val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "") }
                if (node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) return Outcome(true, "cleared field")
            }
        }
        if (k == "enter" || k == "search" || k == "go") return enter()
        if (Build.VERSION.SDK_INT < 33) return nodeKey(k)
        return Outcome(false, "no active keyboard connection for key \"$k\"")
    }

    private fun rememberEdit(node: AccessibilityNodeInfo) {
        lastEdit = if (node.isPassword) null else node to NodeKeys.read(node)
    }

    private fun rememberCaret(node: AccessibilityNodeInfo, field: FieldText) {
        lastCaret = if (node.isPassword || Build.VERSION.SDK_INT >= 33) null else node to field
    }

    private fun readField(node: AccessibilityNodeInfo): FieldText {
        val now = NodeKeys.read(node)
        val left = lastCaret?.takeIf { it.first == node }?.second ?: return now
        return if (now.start <= 0 && now.end <= 0 && now.text == left.text) left else now
    }

    /** The keys of [sendKey] on Android 11 and 12. */
    private suspend fun nodeKey(k: String): Outcome {
        if (k == "return") return enter()
        val node = focusedField() ?: return Outcome(false, "no text field is focused; tap a field first")
        node.refresh()
        fun outcome(ok: Boolean, note: String) = Outcome(ok, if (ok) note else "key \"$k\" failed in this field")
        when (k) {
            "copy", "ctrl+c" -> return outcome(node.performAction(AccessibilityNodeInfo.ACTION_COPY), "copied")
            "cut", "ctrl+x" -> { rememberEdit(node); return outcome(node.performAction(AccessibilityNodeInfo.ACTION_CUT), "cut") }
            "paste", "ctrl+v" -> { rememberEdit(node); return outcome(node.performAction(AccessibilityNodeInfo.ACTION_PASTE), "pasted") }
            "undo", "ctrl+z" -> {
                val before = lastEdit?.takeIf { it.first == node }?.second
                    ?: return Outcome(false, "nothing to undo in this field")
                lastEdit = null
                val ok = NodeKeys.setText(node, before.text)
                if (ok) NodeKeys.select(node, before.start.coerceIn(0, before.text.length), before.end.coerceIn(0, before.text.length))
                return outcome(ok, "undid the last change")
            }
            "up", "down" -> return outcome(NodeKeys.moveLine(node, up = k == "up"), "pressed $k")
            "tab", "next" -> return if (NodeKeys.focusNext(svc.rootInActiveWindow, node)) Outcome(true, "next field")
                else Outcome(false, "there is no next field on this screen")
            "done" -> return if (!NodeKeys.keyboardOpen(svc.windows)) Outcome(true, "keyboard already closed")
                else global(AccessibilityService.GLOBAL_ACTION_BACK, "hid keyboard")
        }
        val field = readField(node)
        val next = NodeKeys.edit(field, k)
            ?: return Outcome(false, "key \"$k\" needs Android 13 or later")
        if (next.text != field.text) {
            // The text of a password field is only dots here.
            if (node.isPassword) return Outcome(false, "can't edit part of a password; use replace")
            rememberEdit(node)
            if (!NodeKeys.setText(node, next.text)) return outcome(false, "")
        }
        val moved = NodeKeys.select(node, next.start, next.end)
        rememberCaret(node, next)
        return outcome(moved || next.text != field.text, "pressed $k")
    }

    private fun editableInside(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (node.isEditable) return node
        for (i in 0 until node.childCount) node.getChild(i)?.let { c -> editableInside(c)?.let { return it } }
        return null
    }

    private suspend fun focusedField(): AccessibilityNodeInfo? {
        val until = SystemClock.uptimeMillis() + 900
        while (true) {
            svc.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.let { if (it.isEditable) return it }
            // Chrome does not report a focused web field to findFocus. The field itself knows.
            if (Build.VERSION.SDK_INT < 33) {
                NodeKeys.editable(svc.rootInActiveWindow).firstOrNull { it.isFocused }?.let { return it }
            }
            if (SystemClock.uptimeMillis() > until) break
            delay(50)
        }
        return NodeKeys.editable(svc.rootInActiveWindow, maxDepth = 40).singleOrNull()
    }

    /** Submits search/go/next/enter using Android 13+ InputConnection first, then ACTION_IME_ENTER fallback. */
    private suspend fun enter(): Outcome {
        if (Build.VERSION.SDK_INT >= 33) {
            val ime = svc.inputMethod
            val info = ime?.currentInputEditorInfo
            val conn = if (ime != null && ime.currentInputStarted) ime.currentInputConnection else null
            if (conn != null && info != null) {
                val action = info.imeOptions and EditorInfo.IME_MASK_ACTION
                if (action in EditorInfo.IME_ACTION_GO..EditorInfo.IME_ACTION_PREVIOUS) {
                    conn.performEditorAction(action)
                    return Outcome(true, "submitted IME action")
                }
                val now = SystemClock.uptimeMillis()
                conn.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER, 0))
                conn.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER, 0))
                return Outcome(true, "pressed enter")
            }
        }
        val node = focusedField() ?: return Outcome(false, "no focused field for enter")
        var ok = node.performAction(AccessibilityAction.ACTION_IME_ENTER.id)
        if (!ok && Build.VERSION.SDK_INT < 33) {
            NodeKeys.enterKey(svc.windows)?.let { key ->
                ok = send(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(
                    Path().apply { moveTo(key.exactCenterX(), key.exactCenterY()) }, 0, 45)).build())
            }
        }
        return Outcome(ok, if (ok) "pressed enter" else "enter failed")
    }

    private suspend fun takeSystemScreenshot(): Outcome {
        if (!svc.isDeviceInteractiveAndUnlocked()) return Outcome(false, "screen is locked or off")
        val ok = svc.overlay.hiddenWhile {
            val dispatched = svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT)
            if (dispatched) delay(350)
            dispatched
        }
        return Outcome(ok, if (ok) "took screenshot" else "screenshot failed")
    }

    private fun global(action: Int, note: String): Outcome {
        val ok = svc.performGlobalAction(action)
        return Outcome(ok, if (ok) note else "$note failed")
    }

    /**
     * Opens an app. If [thenTapLabel] is given (compound "open App -> Tab"), waits for the app to settle
     * and taps the matching visible tab/button locally without burning a second LLM turn!
     */
    private fun setClipboard(text: String): Outcome = runCatching {
        val cm = svc.getSystemService(ClipboardManager::class.java) ?: return Outcome(false, "clipboard unavailable")
        cm.setPrimaryClip(ClipData.newPlainText("PhoneDive", text))
        Outcome(true, "copied \"${text.take(40)}\" to clipboard")
    }.getOrElse { Outcome(false, "clipboard write failed") }

    private fun hideKeyboard(obs: Observation): Outcome {
        if (!obs.keyboard) return Outcome(true, "keyboard already closed")
        return global(AccessibilityService.GLOBAL_ACTION_BACK, "hid keyboard")
    }

    /** Deterministic in-app search: finds search box/button, opens if needed, clears, types, and submits! */
    private suspend fun inAppSearch(query: String, obs: Observation): Outcome {
        if (query.isBlank()) return Outcome(false, "search requires a query")
        val hints = listOf("search", "find", "بحث", "ابحث", "البحث", "explore", "استكشف")
        fun isSearchLabel(lbl: String): Boolean {
            val n = Words.norm(lbl)
            return hints.any { n == it || n.startsWith("$it ") || n.contains("search") || n.contains("بحث") }
        }
        // 1. If an editable search field is already visible, replace & submit right away!
        val isMessagingApp = obs.pkg in setOf("com.whatsapp", "com.whatsapp.w4b")
        val existingField = obs.elements.firstOrNull {
            it.editable && (isSearchLabel(it.label) || it.viewId.contains("search", true) ||
                (!isMessagingApp && obs.elements.count { e -> e.editable } == 1))
        }
        if (existingField != null) {
            return type(Cmd("type_enter", ref = existingField.id, text = query, raw = "type_enter \"$query\" #${existingField.id}"), obs)
        }
        // 2. Otherwise tap the Search icon/button/bar, wait for the search field to appear, then type & submit!
        val searchBtn = obs.elements.firstOrNull { isSearchLabel(it.label) || it.viewId.contains("search", true) }
            ?: return Outcome(false, "no Search button or search box found on current screen")
        val tapRes = pointer(Cmd("tap", ref = searchBtn.id, raw = "tap #${searchBtn.id}"), obs)
        if (!tapRes.ok) return tapRes
        svc.awaitIdle(quietMs = 130, maxMs = 750)
        val fresh = svc.screen.tree(forceFresh = true)
        val field = if (fresh.pkg in setOf("com.whatsapp", "com.whatsapp.w4b")) {
            fresh.elements.singleOrNull {
                it.editable && (isSearchLabel(it.label) || it.viewId.contains("search", true))
            }
        } else {
            fresh.elements.firstOrNull { it.editable }
        } ?: return Outcome(false, "tapped \"${searchBtn.label}\" but a verified search input did not open. No text was entered.")
        return type(Cmd("type_enter", ref = field.id, text = query, raw = "type_enter \"$query\" #${field.id}"), fresh)
    }

    /** Opens an app and searches inside it in ONE deterministic command (native ACTION_SEARCH or in-app search). */
    private suspend fun appSearch(appName: String, query: String): Outcome {
        val comp = svc.apps.find(appName) ?: run {
            val suggestions = svc.apps.search(appName, limit = 6)
            return Outcome(false, "no installed app matched \"$appName\". Closest: ${suggestions.joinToString(", ")}")
        }
        if (Teleport.nativeAppSearch(svc, comp, query)) {
            return Outcome(true, "searched \"$query\" in ${comp.packageName}")
        }
        if (!svc.apps.launch(comp)) return Outcome(false, "could not open \"$appName\"")
        val until = SystemClock.uptimeMillis() + 2600
        while (svc.rootInActiveWindow?.packageName?.toString() != comp.packageName && SystemClock.uptimeMillis() < until) delay(50)
        svc.awaitIdle(quietMs = 200, maxMs = 1200)
        val fresh = svc.screen.tree()
        val res = inAppSearch(query, fresh)
        return Outcome(res.ok, "opened ${comp.packageName} -> ${res.note}")
    }

    /** Scrolls deterministically up to 6 times until [target] appears on screen, returning its exact #N ID! */
    private suspend fun scrollUntil(target: String, direction: String, initialObs: Observation): Outcome {
        if (target.isBlank()) return Outcome(false, "scroll_until requires target text")
        fun findUniqueOrReport(obs: Observation): TargetResolution<Element> = TargetResolver.resolve(
            query = target,
            candidates = obs.elements,
            label = { it.label },
            enabled = { "disabled" !in it.flags },
            preferInteractive = { it.role != "text" },
            allowSubstring = true,
        )
        when (val hit = findUniqueOrReport(initialObs)) {
            is TargetResolution.Unique -> {
                val it = hit.item
                return Outcome(true, "\"${it.label}\" is already visible at #${it.id} (${initialObs.gridX(it.bounds.centerX())},${initialObs.gridY(it.bounds.centerY())})")
            }
            is TargetResolution.Ambiguous -> {
                val choices = hit.matches.take(4).joinToString(", ") { "#${it.id} \"${it.label}\"" }
                return Outcome(true, "multiple matches for \"$target\" already visible: $choices")
            }
            TargetResolution.NotFound -> {}
        }
        var obs = initialObs
        for (step in 1..6) {
            val beforeFp = obs.fingerprint
            val out = scroll(Cmd("scroll", word = direction, raw = "scroll $direction"), obs)
            if (!out.ok) return out
            svc.awaitIdle(quietMs = 180, maxMs = 1000)
            obs = svc.screen.tree(forceFresh = true)
            when (val hit = findUniqueOrReport(obs)) {
                is TargetResolution.Unique -> {
                    val it = hit.item
                    return Outcome(true, "found \"${it.label}\" at #${it.id} (${obs.gridX(it.bounds.centerX())},${obs.gridY(it.bounds.centerY())}) after $step scroll(s)")
                }
                is TargetResolution.Ambiguous -> {
                    val choices = hit.matches.take(4).joinToString(", ") { "#${it.id} \"${it.label}\"" }
                    return Outcome(true, "found multiple matches for \"$target\" after $step scroll(s): $choices")
                }
                TargetResolution.NotFound -> {}
            }
            if (obs.fingerprint == beforeFp) {
                return Outcome(false, "reached end of list after $step scroll(s); \"$target\" not found")
            }
        }
        return Outcome(false, "\"$target\" not visible after 6 scrolls $direction")
    }

    /** Waits deterministically up to [timeoutMs] for [target] text/element to appear on screen. */
    private suspend fun waitFor(target: String, timeoutMs: Long): Outcome {
        if (target.isBlank()) return Outcome(false, "wait_for requires target text")
        val until = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < until) {
            val obs = svc.screen.tree(forceFresh = true)
            when (val hit = TargetResolver.resolve(
                query = target,
                candidates = obs.elements,
                label = { it.label },
                enabled = { "disabled" !in it.flags },
                preferInteractive = { it.role != "text" },
                allowSubstring = true,
            )) {
                is TargetResolution.Unique -> {
                    val it = hit.item
                    return Outcome(true, "\"${it.label}\" appeared at #${it.id} (${obs.gridX(it.bounds.centerX())},${obs.gridY(it.bounds.centerY())})")
                }
                is TargetResolution.Ambiguous -> {
                    val choices = hit.matches.take(4).joinToString(", ") { "#${it.id} \"${it.label}\"" }
                    return Outcome(true, "multiple matches for \"$target\" appeared: $choices")
                }
                TargetResolution.NotFound -> {}
            }
            delay(250)
        }
        return Outcome(false, "timed out waiting ${timeoutMs}ms for \"$target\"")
    }

    /**
     * Sends the exact non-empty draft in the currently open supported messaging app.
     * The caller must have an explicit user send authorization. Recipient, composer and
     * Send control are re-read from the live UI immediately before the single send tap.
     */
    private suspend fun sendCurrentDraft(obs: Observation, approved: Boolean): Outcome {
        if (!approved) return Outcome(false, "A direct Send instruction or explicit approval is required.")
        val expectedPackage = obs.pkg
        if (!Safety.isSupportedMessagingPackage(expectedPackage)) {
            return Outcome(false, "The active app is not a supported messaging source. Nothing was sent.")
        }
        if (!svc.isDeviceInteractiveAndUnlocked()) return Outcome(false, "The screen is locked or off.")

        // authorizeExecutorAction just captured and validated a fresh tree; reuse its hot cache
        // unless a window/content event invalidated it, rather than traversing the whole UI twice.
        val before = svc.screen.tree()
        if (before.pkg != expectedPackage) {
            return Outcome(false, "The active app changed before sending. Nothing was sent.")
        }

        val genericHeaders = setOf(
            "back", "navigate up", "search", "more options", "menu", "voice call",
            "video call", "call", "contact info", "profile", "info", "new message",
            "new chat", "compose", "chat", "chats", "messages", "inbox", "primary",
            "sent", "drafts", "whatsapp", "messenger", "telegram", "instagram",
            "slack", "teams", "gmail", "sms", "home", "direct messages"
        )
        val recipientHeader = before.elements
            .filter { !it.editable && it.label.isNotBlank() && before.gridY(it.bounds.centerY()) <= 440 }
            .sortedBy { it.bounds.centerY() }
            .firstOrNull { Words.norm(it.label) !in genericHeaders }
        val recipientField = before.elements.singleOrNull { el ->
            el.editable && el.value.isNotBlank() && before.gridY(el.bounds.centerY()) <= 500 &&
                (Words.norm(el.label).contains("to") || Words.norm(el.label).contains("recipient"))
        }
        if (recipientHeader == null && recipientField == null) {
            return Outcome(false, "The message recipient is not visible or uniquely identifiable. Nothing was sent.")
        }

        val composerOf: (Observation) -> Element? = { screen ->
            val editable = screen.elements.filter {
                it.editable && "disabled" !in it.flags && !it.password
            }
            val labelled = editable.filter { el ->
                val cue = Words.norm(el.label + " " + el.viewId)
                screen.gridY(el.bounds.centerY()) >= 350 &&
                    listOf("message", "chat_message", "compose", "reply", "body").any { cue.contains(it) }
            }
            when {
                labelled.size == 1 -> labelled.single()
                labelled.size > 1 -> null
                else -> editable.filter { screen.gridY(it.bounds.centerY()) >= 520 }.singleOrNull()
            }
        }
        val composer = composerOf(before)
            ?: return Outcome(false, "A unique message composer could not be identified. Nothing was sent.")
        val body = composer.value.trim()
        if (body.isEmpty()) {
            return Outcome(false, "The message box is empty or its text is not readable. Nothing was sent.")
        }

        val recipientLabel = recipientHeader?.label?.trim()
        val recipientValue = recipientField?.value?.trim()
        fun recipientVerified(screen: Observation): Boolean {
            if (screen.pkg != expectedPackage) return false
            return if (!recipientLabel.isNullOrBlank()) {
                screen.elements.any { el ->
                    !el.editable && screen.gridY(el.bounds.centerY()) <= 440 &&
                        Words.norm(el.label) == Words.norm(recipientLabel)
                }
            } else {
                screen.elements.any { el ->
                    el.editable && Words.norm(el.value) == Words.norm(recipientValue.orEmpty()) &&
                        (Words.norm(el.label).contains("to") || Words.norm(el.label).contains("recipient"))
                }
            }
        }

        val sendLabels = setOf("send", "send message", "send a message", "send now", "send email", "send sms")
        fun sendControl(screen: Observation): Element? =
            screen.elements.filter { el ->
                val id = el.viewId.substringAfterLast('/').lowercase()
                val label = Words.norm(el.label)
                el.node.isEnabled && el.node.isVisibleToUser &&
                    (el.node.isClickable || clickable(el.node) != null) &&
                    (id.contains("send") || label in sendLabels)
            }.distinctBy { it.id }.singleOrNull()

        if (!recipientVerified(before)) {
            return Outcome(false, "The visible recipient could not be re-verified. Nothing was sent.")
        }
        val sendButton = sendControl(before)
            ?: return Outcome(false, "The app does not expose one unique Send button. Nothing was sent.")
        val previousBodyCount = before.elements.count { el ->
            !el.editable && Words.norm(el.label) == Words.norm(body)
        }

        val tapped = pointer(
            Cmd("tap", ref = sendButton.id, raw = "tap verified current-message Send control"),
            before,
        )
        if (!tapped.ok) return Outcome(false, "The verified Send control could not be activated: ${tapped.note}")

        // Never blindly repeat a send. Wait for visible outgoing-message or sent-status evidence.
        val deadline = SystemClock.uptimeMillis() + 2600L
        var after = svc.screen.tree(forceFresh = true)
        fun confirmed(screen: Observation): Boolean {
            if (screen.pkg != expectedPackage) return false
            val currentComposer = composerOf(screen)
            val composerCleared = currentComposer == null || currentComposer.value.isBlank()
            val bodyAppeared = screen.elements.count { el ->
                !el.editable && Words.norm(el.label) == Words.norm(body)
            } > previousBodyCount
            val sentNotice = screen.elements.any { el ->
                Words.norm(el.label) in setOf(
                    "message sent", "email sent", "sent successfully",
                    "message sent successfully", "your message was sent"
                )
            }
            return composerCleared && (sentNotice || (bodyAppeared && recipientVerified(screen)))
        }
        while (!confirmed(after) && SystemClock.uptimeMillis() < deadline) {
            delay(120L)
            after = svc.screen.tree(forceFresh = true)
        }
        if (confirmed(after)) {
            return Outcome(true, "Message sent; the app visibly confirmed the outgoing message or sent status.")
        }
        return Outcome(
            false,
            "The Send control was tapped once, but the app did not expose clear sent evidence. I did not tap again to prevent duplicate messages; check this conversation before retrying."
        )
    }

    /** Sends a WhatsApp message only after the shared voice-confirmation gate approves it. */
    private suspend fun whatsapp(target: String, message: String, approved: Boolean): Outcome {
        val digits = target.filter { it.isDigit() }
        if (digits.length >= 7) {
            val opened = Teleport.whatsappNumber(svc, digits, message)
            if (!opened.ok || message.isBlank()) return opened
            if (!approved) return Outcome(true, "Opened the WhatsApp draft. It was not sent because voice approval was not granted.")
            val supported = setOf("com.whatsapp", "com.whatsapp.w4b")
            val until = SystemClock.uptimeMillis() + 4500L
            while (svc.frontApp()?.let { it in supported } != true && SystemClock.uptimeMillis() < until) delay(75)
            val chat = svc.screen.tree(forceFresh = true)
            if (chat.pkg !in supported) {
                return Outcome(false, "WhatsApp did not open a chat screen. The prepared message was not sent.")
            }
            val suffix = digits.takeLast(7)
            fun hasChatHeader(screen: Observation): Boolean = screen.elements.any { el ->
                !el.editable && screen.gridY(el.bounds.centerY()) <= 320 && el.label.isNotBlank()
            }
            fun hasMessageComposer(screen: Observation): Boolean = screen.elements.any { el ->
                el.editable && "disabled" !in el.flags &&
                    (el.viewId.contains("message", true) || Words.norm(el.label).contains("message") ||
                        screen.gridY(el.bounds.centerY()) >= 520)
            }
            // wa.me is an explicit recipient deep link. A saved contact is normally shown by
            // display name, not by phone number, so require the opened WhatsApp chat UI rather
            // than insisting that the number itself is rendered in the title.
            if (!hasChatHeader(chat) || !hasMessageComposer(chat)) {
                return Outcome(false, "WhatsApp opened, but the expected conversation and message box were not both visible. Nothing was sent.")
            }
            val genericHeaderLabels = setOf(
                "back", "navigate up", "search", "more options", "menu", "voice call",
                "video call", "call", "contact info", "profile", "info"
            )
            val expectedHeader = chat.elements
                .filter { el -> !el.editable && chat.gridY(el.bounds.centerY()) <= 320 && el.label.isNotBlank() }
                .sortedBy { it.bounds.centerY() }
                .firstOrNull { el ->
                    val label = Words.norm(el.label)
                    label.isNotBlank() && label !in genericHeaderLabels &&
                        !label.startsWith("last seen") && label != "online" && label != "typing"
                }?.label?.let { Words.norm(it) }
                ?: return Outcome(false, "WhatsApp opened, but its recipient title could not be identified. Nothing was sent.")
            // Saved contacts display a name rather than their phone digits. Recheck this title
            // on every fresh observation before the send tap.
            val recipientVerified: (Observation) -> Boolean = { screen ->
                screen.pkg == chat.pkg && hasMessageComposer(screen) &&
                    screen.elements.any { el ->
                        !el.editable && screen.gridY(el.bounds.centerY()) <= 320 &&
                            Words.norm(el.label) == expectedHeader
                    }
            }
            return sendWhatsAppDraft(chat.pkg, message, recipientVerified)
        }
        return verifiedMessagingChat(
            "WhatsApp", setOf("com.whatsapp", "com.whatsapp.w4b"), target, message, approved
        )
    }

    private suspend fun verifiedMessagingChat(
        appName: String,
        supportedPackages: Set<String>,
        target: String,
        message: String,
        approved: Boolean,
    ): Outcome {
        if (target.isBlank()) return Outcome(false, "a contact name or phone number is required")
        val component = svc.apps.find(appName)
            ?: return Outcome(false, "$appName is not installed or its launcher entry is unavailable")
        val expectedPackage = component.packageName
        if (expectedPackage !in supportedPackages) {
            return Outcome(false, "the installed $appName package could not be verified")
        }
        val before = svc.screen.tree(forceFresh = true)
        val searchRes = if (before.pkg == expectedPackage) inAppSearch(target, before) else appSearch(appName, target)
        if (!searchRes.ok) return searchRes
        svc.awaitIdle(quietMs = 240, maxMs = 1400)

        val resultsObs = svc.screen.tree(forceFresh = true)
        if (resultsObs.pkg != expectedPackage) {
            return Outcome(false, "$appName is not the active screen after search; no chat was opened.")
        }
        val queryNorm = Words.norm(target)
        val queryVisible = resultsObs.elements.any { el ->
            el.editable && Words.norm(el.value).contains(queryNorm)
        }
        if (!queryVisible) {
            return Outcome(false, "$appName search did not visibly confirm the query \"$target\". No chat was tapped.")
        }
        val rowPool = resultsObs.elements.filter { el ->
            !el.editable && el.role != "text" && "disabled" !in el.flags &&
                resultsObs.gridY(el.bounds.centerY()) in 120..850 && isExactContactName(el.label, target)
        }
        val resolved = TargetResolver.resolve(
            query = target,
            candidates = rowPool,
            label = { it.label },
            enabled = { "disabled" !in it.flags },
            preferInteractive = { it.role != "text" },
            allowSubstring = false,
        )
        val contactRow = when (resolved) {
            is TargetResolution.Unique -> resolved.item
            is TargetResolution.Ambiguous -> {
                val choices = resolved.matches.take(5).joinToString(", ") { "\"${it.label}\"" }
                return Outcome(false, "More than one exact $appName contact matches \"$target\": $choices. No chat was opened.")
            }
            TargetResolution.NotFound ->
                return Outcome(false, "No exact $appName result matched \"$target\". I did not open a similar-looking chat.")
        }
        val tapOut = pointer(Cmd("tap", ref = contactRow.id, raw = "tap #${contactRow.id}"), resultsObs)
        if (!tapOut.ok) return tapOut
        svc.awaitIdle(quietMs = 240, maxMs = 1500)
        val chatObs = svc.screen.tree(forceFresh = true)
        if (chatObs.pkg != expectedPackage) {
            return Outcome(false, "$appName left the expected app after selecting \"${contactRow.label}\". No message was typed.")
        }
        val headerMatches = chatObs.elements.any { el ->
            !el.editable && chatObs.gridY(el.bounds.centerY()) <= 320 &&
                isExactContactHeader(el.label, target)
        }
        if (!headerMatches) {
            svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            return Outcome(false, "The opened $appName chat header could not be verified as \"$target\". I went back without typing or sending anything.")
        }
        if (message.isBlank()) {
            return Outcome(true, "verified and opened the $appName chat with \"${contactRow.label}\".")
        }
        val messageFields = chatObs.elements.filter { el ->
            el.editable && "disabled" !in el.flags &&
                (Words.norm(el.label).contains("message") || el.viewId.contains("message", true) ||
                    el.viewId.contains("chat_message_edit_text", true))
        }
        val compose = messageFields.singleOrNull() ?: run {
            if (messageFields.isNotEmpty()) {
                return Outcome(false, "Verified the $appName chat, but its message box was not uniquely identified. Nothing was typed.")
            }
            chatObs.elements.singleOrNull {
                it.editable && "disabled" !in it.flags
            } ?: return Outcome(false, "Verified the $appName chat, but its message box was not uniquely identified. Nothing was typed.")
        }
        val typed = type(Cmd("type", ref = compose.id, text = message, raw = "type draft #${compose.id}"), chatObs)
        if (!typed.ok) {
            return Outcome(false, "Verified the $appName chat with \"${contactRow.label}\", but the draft could not be typed: ${typed.note}")
        }
        if (!approved) {
            return Outcome(true, "Verified the $appName chat with \"${contactRow.label}\" and prepared the message. It was not sent.")
        }
        val recipientVerified: (Observation) -> Boolean = { fresh ->
            fresh.pkg == expectedPackage && fresh.elements.any { el ->
                !el.editable && fresh.gridY(el.bounds.centerY()) <= 320 &&
                    isExactContactHeader(el.label, target)
            }
        }
        return sendWhatsAppDraft(expectedPackage, message, recipientVerified)
    }

    /**
     * Re-checks the recipient and exact draft, then activates one uniquely identified WhatsApp Send control.
     * A single tap is attempted only after an explicit spoken approval; uncertain results are never retried.
     */
    private suspend fun sendWhatsAppDraft(
        expectedPackage: String,
        message: String,
        recipientVerified: (Observation) -> Boolean,
    ): Outcome {
        val body = message.trim()
        if (body.isEmpty()) return Outcome(false, "No message text was supplied; nothing was sent.")

        fun isComposer(el: Element): Boolean =
            el.editable && (Words.norm(el.label).contains("message") ||
                el.viewId.contains("message", true) || el.viewId.contains("chat_message_edit_text", true))

        fun composerOf(screen: Observation): Element? =
            screen.elements.filter(::isComposer).singleOrNull()
                ?: screen.elements.filter { it.editable && "disabled" !in it.flags &&
                    screen.gridY(it.bounds.centerY()) >= 520 }.singleOrNull()

        fun bodyCount(screen: Observation): Int = screen.elements.count { el ->
            !el.editable && Words.norm(el.label).trim() == Words.norm(body).trim()
        }

        fun sendControl(screen: Observation, composer: Element): Element? {
            fun eligible(el: Element): Boolean =
                el.node.isEnabled && el.node.isVisibleToUser && "disabled" !in el.flags &&
                    (el.node.isClickable || clickable(el.node) != null) &&
                    kotlin.math.abs(el.bounds.centerY() - composer.bounds.centerY()) <=
                        maxOf(composer.bounds.height() * 2, screen.height / 20)

            val sendIds = screen.elements.filter { el ->
                val id = el.viewId.substringAfterLast('/').lowercase()
                eligible(el) && id.contains("send") && screen.gridY(el.bounds.centerY()) >= 520
            }
            if (sendIds.size == 1) return sendIds.single()

            val sendLabels = screen.elements.filter { el ->
                val label = Words.norm(el.label)
                eligible(el) && label in setOf(
                    "send", "send message", "send a message", "send now",
                    "anupu", "anuppu", "anupidu", "அனுப்பு", "அனுப்ப",
                    "ارسال", "ارسل", "bhejo", "bhej"
                ) && screen.gridY(el.bounds.centerY()) >= 520
            }
            if (sendLabels.size == 1) return sendLabels.single()

            // Some WhatsApp builds expose the paper-plane as an unlabeled ImageButton.
            // Only accept one small, clickable control at the right edge of the composer row.
            val iconCandidates = screen.elements.filter { el ->
                eligible(el) && el.role in setOf("icon", "button", "item") &&
                    screen.gridY(el.bounds.centerY()) >= 520 &&
                    el.bounds.centerX() >= screen.width * 0.70f &&
                    el.bounds.width() <= screen.width * 0.34f &&
                    el.bounds.height() <= screen.height * 0.12f &&
                    !el.viewId.contains("attach", true) &&
                    !el.viewId.contains("camera", true)
            }
            return iconCandidates.singleOrNull()
        }

        val before = svc.screen.tree(forceFresh = true)
        if (before.pkg != expectedPackage || !recipientVerified(before)) {
            return Outcome(false, "The WhatsApp recipient or chat screen changed before sending. The message was left unsent.")
        }
        val composer = composerOf(before)
        if (composer == null || composer.value.trim() != body) {
            return Outcome(false, "The exact message draft could not be re-verified in the chat. Nothing was sent.")
        }

        val previousBodyCount = bodyCount(before)
        val sendButton = sendControl(before, composer)
            ?: return Outcome(false, "The message is ready, but WhatsApp's Send control could not be identified safely. Nothing was sent.")

        // Try the semantic accessibility click first.
        val semanticTap = pointer(
            Cmd("tap", ref = sendButton.id, raw = "tap verified WhatsApp Send control"),
            before,
        )

        fun sentVerified(screen: Observation): Boolean {
            val composerAfter = composerOf(screen)
            val composerCleared = composerAfter == null || composerAfter.value.isBlank()
            return screen.pkg == expectedPackage && recipientVerified(screen) &&
                bodyCount(screen) > previousBodyCount && composerCleared
        }
        fun exactDraftStillPresent(screen: Observation): Boolean {
            val currentComposer = composerOf(screen)
            return screen.pkg == expectedPackage && recipientVerified(screen) &&
                bodyCount(screen) <= previousBodyCount &&
                currentComposer != null && currentComposer.value.trim() == body
        }

        // The OS may accept an accessibility click even if WhatsApp ignores it. Check the
        // visible message state first; use one verified coordinate fallback only if the exact
        // draft remains in the same chat. Never retry after the draft clears or a bubble appears.
        var after = svc.screen.tree(forceFresh = true)
        val firstVerifyUntil = SystemClock.uptimeMillis() + 750L
        while (!sentVerified(after) && exactDraftStillPresent(after) &&
            SystemClock.uptimeMillis() < firstVerifyUntil
        ) {
            delay(100L)
            after = svc.screen.tree(forceFresh = true)
        }
        if (!sentVerified(after)) {
            if (!exactDraftStillPresent(after)) {
                return Outcome(false, "WhatsApp's Send result changed the screen, but the sent message could not yet be verified. I did not retry.")
            }
            val retryComposer = composerOf(after)
                ?: return Outcome(false, "The message draft is no longer visible. I did not retry.")
            val retryButton = sendControl(after, retryComposer)
                ?: return Outcome(false, "The exact draft remains, but WhatsApp's Send control could not be identified on the refreshed screen.")
            val gridX = after.gridX(retryButton.bounds.centerX())
            val gridY = after.gridY(retryButton.bounds.centerY())
            val coordinateTap = pointer(
                Cmd("tap", nums = listOf(gridX, gridY), raw = "tap verified WhatsApp Send icon coordinates"),
                after,
            )
            if (!coordinateTap.ok) {
                return Outcome(false, "The message remains in the composer, but the verified Send tap failed: ${coordinateTap.note}")
            }
            val verifyUntil = SystemClock.uptimeMillis() + 3200L
            after = svc.screen.tree(forceFresh = true)
            while (!sentVerified(after) && SystemClock.uptimeMillis() < verifyUntil) {
                if (after.pkg != expectedPackage || !recipientVerified(after)) break
                svc.awaitIdle(quietMs = 120, maxMs = 320)
                delay(120L)
                after = svc.screen.tree(forceFresh = true)
            }
        }
        if (sentVerified(after)) {
            return Outcome(true, "WhatsApp message sent and the outgoing message is visible in the verified chat.")
        }
        return Outcome(false, "WhatsApp Send was attempted, but the outgoing message could not be verified. I did not tap again; check the chat before sending another copy.")
    }

    private fun isExactContactHeader(label: String, target: String): Boolean =
        isExactContactName(label, target)

    /** Permits only known WhatsApp status suffixes, never another person's longer name. */
    private fun isExactContactName(label: String, target: String): Boolean {
        val actual = Words.norm(label).trim()
        val expected = Words.norm(target).trim()
        if (actual == expected) return true
        val suffix = actual.removePrefix("$expected ").takeIf { actual.startsWith("$expected ") } ?: return false
        val allowedStatus = listOf(
            "online", "last seen", "last seen recently", "typing", "recording", "business account", "bot",
            "tap here for contact info", "view profile"
        )
        return allowedStatus.any { suffix == it || suffix.startsWith("$it ") }
    }
    /**
     * Fast voice routes for JARVIS-native tools. Specific names avoid stealing the user's
     * normal "open Camera" or "open Files" requests, which should still launch their apps.
     */
    private fun openBuiltInTool(rawName: String): Outcome? {
        val tool = JarvisBuiltInToolRouter.match(rawName) ?: return null
        val destination = CameraVisionActivity::class.java
        val label = "Live Camera"
        return runCatching {
            svc.startActivity(Intent(svc, destination).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            Outcome(true, "opened $label")
        }.getOrElse { Outcome(false, "could not open $label: ${it.message ?: it.javaClass.simpleName}") }
    }

    private suspend fun open(name: String, thenTapLabel: String? = null): Outcome {
        val component = svc.apps.find(name) ?: run {
            val suggestions = svc.apps.search(name, limit = 6)
            val hint = if (suggestions.isNotEmpty())
                " Closest installed apps: ${suggestions.joinToString(", ")}. Call open with one of those exact names or use list_apps."
            else " Use list_apps to see installed app names."
            return Outcome(false, "no installed app matched \"$name\".$hint")
        }
        if (!svc.apps.launch(component)) return Outcome(false, "could not open \"$name\"")
        // Verify the target app really became foreground; startActivity can be silently blocked by Android BAL.
        val until = SystemClock.uptimeMillis() + if (thenTapLabel.isNullOrBlank()) 2600L else 3400L
        while (svc.frontApp() != component.packageName &&
            SystemClock.uptimeMillis() < until
        ) {
            delay(30)
        }
        if (svc.frontApp() != component.packageName) {
            val accessHint = if (!svc.apps.hasBackgroundLaunchAccess()) {
                "Enable 'Display over other apps' for SADHIK JARVIS in Advanced Settings, then allow it in Android Settings. This permits voice app launches while JARVIS is minimized."
            } else {
                "Android did not bring the target app to the foreground. Keep the phone unlocked and try again."
            }
            return Outcome(false, "Could not verify that \"$name\" opened. $accessHint")
        }
        if (thenTapLabel.isNullOrBlank()) return Outcome(true, "opened ${component.packageName}")

        // Wait for the target package to settle, then tap the requested tab/control.
        svc.awaitIdle(quietMs = 200, maxMs = 1200)
        val fresh = svc.screen.tree()
        if (fresh.pkg != component.packageName) return Outcome(false, "target app is not in front")
        val match = fresh.findByLabel(thenTapLabel)
            ?: return Outcome(false, "opened ${component.packageName}, no unique enabled target")
        val cmd = Cmd("tap", ref = match.id, raw = "tap #${match.id}")
        if (Safety.risk(cmd, fresh, svc) != null) return Outcome(false, "sensitive target requires the main JARVIS approval flow; no tap was performed")
        val tapRes = pointer(cmd, fresh)
        return Outcome(tapRes.ok, "opened ${component.packageName}, ${tapRes.note}")
    }

    /** Dismisses the current app's Recents card and verifies that the list changed. */
    suspend fun closeCurrentApp(): Outcome {
        if (!svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS)) {
            return Outcome(false, "could not open recent apps")
        }
        delay(520)
        val before = svc.screen.tree(forceFresh = true)
        val noRecent = before.elements.any { Words.norm(it.label).contains("no recent apps") ||
            Words.norm(it.label).contains("no recent items") }
        if (noRecent) {
            svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
            return Outcome(true, "there was no previous app to close")
        }
        val (w, h) = svc.screen.size()
        val swiped = swipe(w * 0.50f, h * 0.68f, w * 0.50f, h * 0.12f, 260)
        if (!swiped) {
            svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
            return Outcome(false, "the previous-app swipe was not accepted")
        }
        delay(400)
        val after = svc.screen.tree(forceFresh = true)
        val changed = before.fingerprint != after.fingerprint
        svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
        return if (changed) Outcome(true, "dismissed the previous app card")
        else Outcome(false, "the previous-app card did not change; swipe could not be verified")
    }

    /** Closes recent-app cards using the OEM Clear All control or verified card swipes. */
    suspend fun closeAllApps(): Outcome {
        if (!svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS)) {
            return Outcome(false, "could not open recent apps")
        }
        delay(650)
        val clearHints = listOf(
            "clear all", "close all", "dismiss all", "remove all", "clear all apps",
            "close all apps", "clear recent apps", "close recent apps",
            "مسح الكل", "إغلاق الكل", "اغلاق الكل", "إغلاق التطبيقات", "اغلاق التطبيقات",
            "அனைத்தையும் அழி", "அனைத்தையும் மூடு", "எல்லாவற்றையும் மூடு"
        )
        val emptyHints = listOf("no recent apps", "no recent items", "no apps", "recent apps is empty")
        fun clearButton(obs: Observation): Element? = obs.elements.firstOrNull { el ->
            val n = Words.norm(listOf(el.label, el.value).filter { it.isNotBlank() }.joinToString(" "))
            "disabled" !in el.flags && clearHints.any { hint ->
                n == Words.norm(hint) || n.contains(Words.norm(hint))
            }
        }
        fun hasNoRecentApps(obs: Observation): Boolean = obs.elements.any { el ->
            val n = Words.norm(el.label)
            emptyHints.any { n.contains(Words.norm(it)) }
        }

        var obs = svc.screen.tree(forceFresh = true)
        if (obs.sensitiveSystemDialog) return Outcome(false, "recent apps is blocked by a system dialog")
        if (hasNoRecentApps(obs)) {
            svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
            return Outcome(true, "there were no recent apps to clear")
        }

        var buttonTapped = false
        for (attempt in 0 until 3) {
            val button = clearButton(obs) ?: break
            val tap = pointer(Cmd("tap", ref = button.id, raw = "tap #${button.id}"), obs)
            if (!tap.ok) {
                obs = svc.screen.tree(forceFresh = true)
                continue
            }
            buttonTapped = true
            delay(450)
            obs = svc.screen.tree(forceFresh = true)
            if (hasNoRecentApps(obs) || clearButton(obs) == null) {
                svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
                return Outcome(true, "tapped Clear All; the control disappeared from Recents")
            }
        }

        // Some OEM launchers expose an unlabeled Clear All control. Swipe cards away individually.
        val (w, h) = svc.screen.size()
        var movedCards = 0
        var unchanged = 0
        var previousFingerprint = obs.fingerprint
        for (attempt in 0 until 10) {
            if (!swipe(w * 0.50f, h * 0.68f, w * 0.50f, h * 0.12f, 260)) break
            delay(400)
            val fresh = svc.screen.tree(forceFresh = true)
            if (hasNoRecentApps(fresh)) {
                svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
                return Outcome(true, "dismissed recent apps; empty Recents state verified")
            }
            if (fresh.fingerprint != previousFingerprint) {
                movedCards++
                unchanged = 0
            } else {
                unchanged++
            }
            previousFingerprint = fresh.fingerprint
            obs = fresh
            if (unchanged >= 2) break
        }
        val homeOk = svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
        return when {
            buttonTapped && movedCards > 0 && clearButton(obs) == null ->
                Outcome(true, "Clear All was tapped and Recents changed")
            buttonTapped ->
                Outcome(false, "Clear All tap was sent, but I could not verify that all recent apps were cleared")
            movedCards > 0 && clearButton(obs) == null ->
                Outcome(true, "dismissed recent-app cards; verified ${movedCards} screen changes")
            movedCards > 0 ->
                Outcome(false, "some recent-app cards changed, but the Clear All control is still visible")
            !homeOk -> Outcome(false, "could not return home after opening recent apps")
            else -> Outcome(false, "recent-app cards did not change; no accessible Clear All control was found")
        }
    }

    /** Opens two installed apps side-by-side in Android split-screen mode. */
    suspend fun splitApps(firstApp: String, secondApp: String): Outcome {
        val c1 = svc.apps.find(firstApp) ?: return Outcome(false, "could not find \"$firstApp\"")
        val c2 = svc.apps.find(secondApp) ?: return Outcome(false, "could not find \"$secondApp\"")
        if (!svc.apps.launch(c1)) return Outcome(false, "could not open \"$firstApp\"")
        val until = SystemClock.uptimeMillis() + 2200
        while (svc.frontApp() != c1.packageName && SystemClock.uptimeMillis() < until) {
            delay(50)
        }
        delay(220)
        val toggled = svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN)
        delay(550)
        val ok2 = runCatching {
            val intent = Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .setComponent(c2)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
            svc.startActivity(intent)
            true
        }.getOrDefault(false)
        if (!ok2) svc.apps.launch(c2)
        return Outcome(toggled || ok2, "split ${c1.packageName} with ${c2.packageName}")
    }

    private suspend fun doubleTap(x: Float, y: Float): Boolean {
        val p = Path().apply { moveTo(x, y) }
        val d = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(p, 0, 40))
            .addStroke(GestureDescription.StrokeDescription(Path().apply { moveTo(x, y) }, 120, 40))
            .build()
        return dispatch(d, 220, x, y)
    }

    private suspend fun stroke(x1: Float, y1: Float, x2: Float, y2: Float, ms: Long): Boolean {
        val path = Path().apply { moveTo(x1, y1); if (x1 != x2 || y1 != y2) lineTo(x2, y2) }
        return dispatch(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, ms)).build(), ms, x1, y1)
    }

    suspend fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, ms: Long): Boolean {
        val (w, h) = svc.screen.size()
        fun cx(v: Float) = v.coerceIn(1f, w - 2f)
        fun cy(v: Float) = v.coerceIn(1f, h - 2f)
        svc.overlay.cursorTo(cx(x1), cy(y1), press = false)
        return stroke(cx(x1), cy(y1), cx(x2), cy(y2), ms)
    }

    /** Executes a normalized gesture translated from OpenAI Skydive's desktop command stream. */
    suspend fun executeSkydiveGesture(gesture: SkydiveGesture): Boolean {
        if (!svc.isDeviceInteractiveAndUnlocked()) return false
        val (w, h) = svc.screen.size()
        return when (gesture) {
            is SkydiveGesture.Hold -> {
                val x = (gesture.x.toFloat() * (w - 1)).coerceIn(1f, w - 2f)
                val y = (gesture.y.toFloat() * (h - 1)).coerceIn(1f, h - 2f)
                svc.overlay.cursorTo(x, y, press = true)
                stroke(x, y, x, y, (gesture.seconds * 1000).toLong())
            }
            is SkydiveGesture.Tap -> {
                val x = (gesture.x.toFloat() * (w - 1)).coerceIn(1f, w - 2f)
                val y = (gesture.y.toFloat() * (h - 1)).coerceIn(1f, h - 2f)
                svc.overlay.cursorTo(x, y, press = true)
                val ok = stroke(x, y, x, y, 45)
                        ok
            }
            is SkydiveGesture.Drag -> if (gesture.via.isNotEmpty()) {
                val points = listOf(SkydivePoint(gesture.x1, gesture.y1)) + gesture.via + SkydivePoint(gesture.x2, gesture.y2)
                val line = StrokeGeometry.polyline(points.flatMap { listOf((it.x * 1000).roundToInt(), (it.y * 1000).roundToInt()) }, w.toFloat(), h.toFloat())
                line.size >= 2 && dispatchPath(line)
            } else {
                val x1 = (gesture.x1.toFloat() * (w - 1)).coerceIn(1f, w - 2f)
                val y1 = (gesture.y1.toFloat() * (h - 1)).coerceIn(1f, h - 2f)
                val x2 = (gesture.x2.toFloat() * (w - 1)).coerceIn(1f, w - 2f)
                val y2 = (gesture.y2.toFloat() * (h - 1)).coerceIn(1f, h - 2f)
                val ms = (gesture.durationSec * 1000.0).toLong().coerceIn(150L, 650L)
                swipe(x1, y1, x2, y2, ms)
            }
            is SkydiveGesture.Text -> {
                val obs = svc.screen.tree(forceFresh = true)
                type(Cmd(verb = "type", text = gesture.value, raw = "type \"${gesture.value}\""), obs).ok
            }
            SkydiveGesture.Enter -> enter().ok
            SkydiveGesture.Erase -> sendKey("backspace").ok
            SkydiveGesture.Home -> svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
            SkydiveGesture.Spotlight -> openAppDrawer() || svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
            SkydiveGesture.Switcher -> svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS)
            SkydiveGesture.Screenshot -> takeSystemScreenshot().ok
            is SkydiveGesture.Open -> open(gesture.appName, null).ok
        }
    }

    private suspend fun drawStroke(cmd: Cmd, obs: Observation): Outcome {
        if (obs.sensitiveSystemDialog) return Outcome(false, "blocked over system permission/install dialog")
        val (w, h) = svc.screen.size()
        val pts = StrokeGeometry.polyline(cmd.nums, w.toFloat(), h.toFloat())
        if (pts.size < 2) return Outcome(false, "stroke needs at least 2 points")
        val ok = dispatchPath(pts)
        return Outcome(ok, if (ok) "stroked ${cmd.nums.size / 2} pts" else "stroke failed")
    }

    private suspend fun drawCircle(cmd: Cmd, obs: Observation): Outcome {
        if (obs.sensitiveSystemDialog) return Outcome(false, "blocked over system permission/install dialog")
        if (cmd.nums.size < 3) return Outcome(false, "circle needs cx cy r [ry]")
        val (w, h) = svc.screen.size()
        val pts = StrokeGeometry.circle(
            cx = cmd.nums[0],
            cy = cmd.nums[1],
            rx = cmd.nums[2],
            ry = cmd.nums.getOrNull(3),
            width = w.toFloat(),
            height = h.toFloat(),
        )
        if (pts.size < 2) return Outcome(false, "invalid circle dimensions")
        val ok = dispatchPath(pts)
        return Outcome(ok, if (ok) "drew circle" else "circle failed")
    }

    private suspend fun dispatchPath(pts: List<StrokeGeometry.Pt>): Boolean {
        val gap = MIN_DRAW_GAP_MS - (SystemClock.uptimeMillis() - lastGestureEnd)
        if (gap > 0) delay(gap)
        val path = Path().apply {
            moveTo(pts[0].x, pts[0].y)
            for (i in 1 until pts.size) lineTo(pts[i].x, pts[i].y)
        }
        val dur = StrokeGeometry.durationMs(pts)
        svc.overlay.cursorTo(pts.first().x, pts.first().y, press = false)
        return dispatch(
            GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, dur)).build(),
            dur,
            pts.first().x,
            pts.first().y,
        )
    }

    private suspend fun dispatch(gesture: GestureDescription, ms: Long, x: Float, y: Float): Boolean {
        svc.ownTouchUntil = SystemClock.uptimeMillis() + ms + 400
        svc.overlay.passThrough(true, x, y)
        try { return send(gesture) } finally {
            lastGestureEnd = SystemClock.uptimeMillis()
            withContext(NonCancellable) { svc.overlay.passThrough(false) }
        }
    }

    suspend fun testTap(x: Float, y: Float): Boolean {
        if (svc.sessionOn || !svc.isDeviceInteractiveAndUnlocked() ||
            svc.rootInActiveWindow?.packageName != svc.packageName) return false
        val path = Path().apply { moveTo(x, y) }
        return send(GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 45)).build())
    }

    suspend fun testDrag(x1: Float, y1: Float, x2: Float, y2: Float, ms: Long): Boolean {
        if (svc.sessionOn || !svc.isDeviceInteractiveAndUnlocked() ||
            svc.rootInActiveWindow?.packageName != svc.packageName) return false
        val path = Path().apply { moveTo(x1, y1); lineTo(x2, y2) }
        return send(GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, ms.coerceIn(80L, 1200L))).build())
    }

    private suspend fun send(gesture: GestureDescription): Boolean = suspendCancellableCoroutine { cont ->
        val sent = svc.dispatchGesture(gesture, object : AccessibilityService.GestureResultCallback() {
            override fun onCompleted(g: GestureDescription) { if (cont.isActive) cont.resume(true) }
            override fun onCancelled(g: GestureDescription) { if (cont.isActive) cont.resume(false) }
        }, null)
        if (!sent && cont.isActive) cont.resume(false)
    }

    private companion object {
        const val MIN_TAP_GAP_MS = 45L
        const val MIN_DRAW_GAP_MS = 35L
    }
}
