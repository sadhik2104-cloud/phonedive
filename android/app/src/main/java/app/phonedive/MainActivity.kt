package app.phonedive

import androidx.annotation.RequiresApi
import androidx.browser.customtabs.CustomTabsIntent
import java.util.Locale
import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.StatusBarManager
import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.Icon
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.service.quicksettings.TileService
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import android.view.HapticFeedbackConstants
import android.view.WindowInsets
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Sunlit Sky & Origami Control Hub combining Mobile Dive's airy gradients and glass craft
 * with PhoneDive's own App Icon sky-blue, sunlit gold, and coral-amber styling.
 */
class MainActivity : Activity() {
    private lateinit var prefs: Prefs
    private lateinit var memory: Memory
    private lateinit var chatGptAuth: ChatGptAuth
    private lateinit var skydiveAuth: SkydiveAuth
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var skyDrawable: DiveSkyDrawable
    private lateinit var voiceFlowView: VoiceFlowView
    private lateinit var heroHeadline: TextView
    private lateinit var statusDot: View
    private lateinit var statusBadge: TextView
    private lateinit var settingsToggleBtn: ImageView
    private lateinit var settingsDoneBtn: TextView
    private lateinit var cockpitPage: LinearLayout
    private lateinit var settingsPage: LinearLayout
    private lateinit var heroChips: LinearLayout
    private lateinit var statusPill: LinearLayout
    private lateinit var dock: LinearLayout
    private lateinit var suggestionRow: LinearLayout
    private lateinit var privacyLine: TextView
    private var quickInputField: EditText? = null
    private var practiceStarted = false
    private lateinit var setupBanner: LinearLayout
    private lateinit var updateBox: LinearLayout
    private lateinit var cockpitMain: LinearLayout
    private lateinit var rootContainer: LinearLayout
    private lateinit var shellFrame: LinearLayout
    private lateinit var brandRow: LinearLayout
    private lateinit var heroStage: LinearLayout
    private var faceOnlyActive = false
    private var showKeyEntry = false
    private var pendingRequest: String? = null
    private var showMoreAi = false
    private var checkingKey = false
    private lateinit var faultCardBox: LinearLayout
    private lateinit var pageScroll: ScrollView
    /** Android 13 and later. Older versions call [onBackPressed]. */
    @get:RequiresApi(33)
    private val settingsBackCallback by lazy { OnBackInvokedCallback { setSettingsVisible(false) } }
    private var backCallbackRegistered = false
    private lateinit var shortcutTipBox: LinearLayout
    private lateinit var startButton: Button
    private lateinit var permList: LinearLayout
    private lateinit var optionalPermList: LinearLayout
    private lateinit var appLangBar: LinearLayout
    private lateinit var appLangHint: TextView
    private lateinit var providerChips: LinearLayout
    private lateinit var providerConfig: LinearLayout
    private lateinit var micBar: LinearLayout
    private lateinit var micHint: TextView
    private lateinit var busyBar: LinearLayout
    private lateinit var busyHint: TextView
    private lateinit var langBar: LinearLayout
    private lateinit var langHint: TextView
    private lateinit var pauseBar: LinearLayout
    private lateinit var pauseHint: TextView
    private lateinit var ttsBar: LinearLayout
    private lateinit var ttsHint: TextView
    private lateinit var ttsExtra: LinearLayout
    private lateinit var responseStyleBar: LinearLayout
    private lateinit var responseStyleHint: TextView
    private lateinit var responseLengthBar: LinearLayout
    private lateinit var responseLengthHint: TextView
    private lateinit var voiceSpeedBar: LinearLayout
    private lateinit var voiceSpeedHint: TextView
    private lateinit var macrosContainer: LinearLayout
    private lateinit var notesContainer: LinearLayout
    private var appLaunchPermissionHint: TextView? = null
    private lateinit var advancedBody: LinearLayout
    private lateinit var advancedToggle: TextView
    private var showingSettings = false
    private var pendingStartAfterMicGrant = false
    private var pendingBackgroundStart = false
    private var micBlocked = false

    private val d get() = resources.displayMetrics.density
    private fun dp(v: Float) = (v * d).toInt()

    // PhoneDive AppIcon-derived sunlit Sky & Origami Palette
    private val bgPage = DivePalette.SKY_SHEET
    private val bgCard = DivePalette.CARD_FILL
    private val bgField = DivePalette.FIELD_FILL
    private val strokeSubtle = DivePalette.HAIRLINE
    private val textPrimary = DivePalette.INK
    private val textMuted = DivePalette.DETAIL
    private val textHint = DivePalette.MUTED
    private val accentBlue get() = DivePalette.SKY_BLUE
    private val accentBlueDeep get() = DivePalette.SKY_DEEP
    private val accentGreen = DivePalette.SEA
    private val accentRed = DivePalette.CORAL_DEEP
    private val dialogTheme = android.R.style.Theme_DeviceDefault_Light_Dialog_Alert

    override fun attachBaseContext(newBase: Context) {
        val lang = runCatching { Prefs(newBase).appLanguage }.getOrDefault(Strings.LANG_EN)
        val localized = runCatching { Strings.localizedContext(newBase, lang) }.getOrDefault(newBase)
        super.attachBaseContext(localized)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_SHOWING_SETTINGS, showingSettings)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applyAccent(Prefs(this).uiAccent)
        try {
        applyLightEdgeToEdge(this)
        prefs = Prefs(this)
        memory = Memory(this)
        chatGptAuth = ChatGptAuth(prefs)
        skydiveAuth = SkydiveAuth(prefs)
        showingSettings = savedInstanceState?.getBoolean(STATE_SHOWING_SETTINGS, false) ?: false
        pendingRequest = intent?.getStringExtra(EXTRA_WAKE_COMMAND)?.takeIf { it.isNotBlank() }

        val isRtl = Strings.isRtl(prefs.appLanguage)
        window.decorView.layoutDirection = if (isRtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR

        skyDrawable = DiveSkyDrawable(calm = showingSettings)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = if (isRtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            clipChildren = false
            clipToPadding = false
            setPadding(dp(20f), dp(48f), dp(20f), dp(36f))
        }

        rootContainer = root

        // ---- Top Airy Header ----
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        brandRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        brandRow.addView(ImageView(this).apply {
            setImageResource(R.drawable.jarvis_launcher)
            contentDescription = getString(R.string.app_name)
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xFF100B1F.toInt())
                setStroke(dp(1f), 0x667D5BE8)
            }
            clipToOutline = true
        }, LinearLayout.LayoutParams(dp(38f), dp(38f)).apply { marginEnd = dp(9f) })
        brandRow.addView(TextView(this).apply {
            text = getString(R.string.app_name)
            textSize = 22f
            letterSpacing = -0.025f
            setTextColor(textPrimary)
            setTypeface(typeface, Typeface.BOLD)
        })
        header.addView(brandRow)

        statusPill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(11f), dp(6f), dp(13f), dp(6f))
            background = diveCardDrawable(d, 999f)
            applySkyElevation(3f)
        }
        statusDot = View(this).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(accentGreen) }
        }
        statusBadge = TextView(this).apply {
            textSize = 12f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(textPrimary)
            setPaddingRelative(dp(7f), 0, 0, 0)
        }
        statusPill.addView(statusDot, LinearLayout.LayoutParams(dp(8f), dp(8f)))
        statusPill.addView(statusBadge)
        header.addView(statusPill, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8f) })

        settingsDoneBtn = TextView(this).apply {
            text = getString(R.string.action_done)
            textSize = 14f
            gravity = Gravity.CENTER
            minHeight = dp(44f)
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(accentBlueDeep)
            setPadding(dp(18f), 0, dp(18f), 0)
            background = diveCardDrawable(d, 999f)
            applySkyElevation(3f)
            setOnClickListener { setSettingsVisible(false) }
        }
        header.addView(settingsDoneBtn)
        settingsToggleBtn = iconView(R.drawable.ic_settings, textPrimary).apply {
            contentDescription = getString(R.string.action_settings)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            setPadding(dp(11f), dp(11f), dp(11f), dp(11f))
            background = diveCardDrawable(d, 999f)
            applySkyElevation(3f)
            layoutParams = LinearLayout.LayoutParams(dp(44f), dp(44f))
            setOnClickListener { setSettingsVisible(true) }
        }
        header.addView(settingsToggleBtn)
        root.addView(header, lp(bottom = 14))

        // ==================== PAGE 1: CLEAN 1-SCREEN SUNLIT COCKPIT ====================
        cockpitPage = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
        }

        // Compact Setup Card (ONLY shown while required permissions or keep-alive need attention)
        setupBanner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        cockpitPage.addView(setupBanner, lp(bottom = 14))
        updateBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE; clipChildren = false; clipToPadding = false }
        cockpitPage.addView(updateBox, 0, lp())
        // The main controls show only after the required setup steps.
        cockpitMain = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }

        // Airy Hero Stage (floating DiveCloud + Origami Glider + crisp headline + capsule CTA)
        heroStage = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            clipChildren = false
            clipToPadding = false
            setPadding(0, dp(4f), 0, dp(4f))
        }
        // Voice-only home: no avatar, face placeholder, or SpatialReal view.
        voiceFlowView = VoiceFlowView(this)
        heroStage.addView(voiceFlowView, LinearLayout.LayoutParams(-1, dp(58f)).apply { bottomMargin = dp(8f) })

        heroHeadline = TextView(this).apply {
            text = getString(R.string.hero_headline_ready)
            textSize = 28f
            letterSpacing = -0.03f
            gravity = Gravity.CENTER
            setTextColor(textPrimary)
            setTypeface(typeface, Typeface.BOLD)
        }
        heroStage.addView(heroHeadline, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(16f) })

        // What the next session uses. Each chip changes its own setting.
        heroChips = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            clipChildren = false
            clipToPadding = false
        }
        heroStage.addView(heroChips, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(22f) })

        startButton = pillButton(getString(R.string.btn_start_diving), accentBlue, large = true) { handleStartOrStopTap() }
        heroStage.addView(startButton, LinearLayout.LayoutParams(-1, -2))
        cockpitMain.addView(heroStage, lp(bottom = 14))

        // Keep Live Camera and explicit whole-display Screen Cast available from the home page.
        val cameraAction = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        cameraAction.addView(
            pillButton("LIVE CAMERA", accentBlue) { openLiveCamera() },
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(6f) }
        )
        cameraAction.addView(
            pillButton("SCREEN CAST", accentGreen) { requestScreenCast() },
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(6f) }
        )
        cockpitMain.addView(cameraAction, lp(bottom = 14))

        cockpitMain.addView(
            pillButton("VIDEO EDITOR", accentBlue) {
                startActivity(Intent(this@MainActivity, VideoEditActivity::class.java))
            },
            lp(bottom = 14)
        )

        // Actionable Coded Session Fault Card (PD-60..PD-65)
        faultCardBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        cockpitMain.addView(faultCardBox, lp(bottom = 14))

        // Slim one-time tip: adds the Quick Settings tile
        shortcutTipBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; clipChildren = false; clipToPadding = false }
        cockpitMain.addView(shortcutTipBox, lp())

        // Dock at the bottom of the screen: suggestions and the command field
        dock = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = root.layoutDirection
            clipChildren = false
            clipToPadding = false
            setPadding(0, dp(4f), 0, 0)
        }
        suggestionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            clipChildren = false
            clipToPadding = false
            setPaddingRelative(dp(20f), dp(4f), dp(12f), dp(6f))
        }
        dock.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            clipChildren = false
            clipToPadding = false
            addView(suggestionRow)
        }, lp(bottom = 8))
        val runWrap = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPaddingRelative(dp(20f), dp(6f), dp(6f), dp(6f))
            background = diveCardDrawable(d, 999f, Color.WHITE, bgField)
            applySkyElevation(6f)
        }
        val quickInput = EditText(this).apply {
            hint = getString(R.string.hint_quick_command)
            setHintTextColor(textHint)
            setTextColor(textPrimary)
            textSize = 14.5f
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_GO
            background = null
            setPaddingRelative(0, dp(9f), dp(8f), dp(9f))
        }
        quickInputField = quickInput
        val runBtn = iconView(R.drawable.ic_send, Color.WHITE).apply {
            contentDescription = getString(R.string.btn_run)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            setPadding(dp(11f), dp(11f), dp(11f), dp(11f))
            background = diveGradientPill(d, DivePalette.SKY_START, DivePalette.SKY_DEEP, 999f)
            alpha = 0.4f
            setOnClickListener {
                val t = quickInput.text.toString().trim()
                if (t.isEmpty()) return@setOnClickListener
                val svc = AgentService.instance ?: run {
                    Toast.makeText(this@MainActivity, getString(R.string.toast_turn_on_controls_first), Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                quickInput.setText("")
                submitRequest(svc, t)
            }
        }
        quickInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) { runBtn.alpha = if (s.isNullOrBlank()) 0.4f else 1f }
        })
        quickInput.setOnEditorActionListener { _, id, _ ->
            if (id == EditorInfo.IME_ACTION_GO || id == EditorInfo.IME_ACTION_DONE) { runBtn.performClick(); true } else false
        }
        runWrap.addView(quickInput, LinearLayout.LayoutParams(0, -2, 1f))
        runWrap.addView(runBtn, LinearLayout.LayoutParams(dp(44f), dp(44f)))
        dock.addView(runWrap, LinearLayout.LayoutParams(-1, -2).apply { marginStart = dp(16f); marginEnd = dp(16f) })
        privacyLine = TextView(this).apply {
            textSize = 11.5f
            setTextColor(textMuted)
            gravity = Gravity.CENTER
            setPadding(dp(16f), dp(8f), dp(16f), dp(8f))
        }
        dock.addView(privacyLine)

        cockpitPage.addView(cockpitMain)
        // The hero sits in the middle of the free space on a tall screen.
        root.addView(cockpitPage, LinearLayout.LayoutParams(-1, 0, 1f))

        // ==================== PAGE 2: SETTINGS (ALL CONFIG, KEYS, VOICE, PERMISSIONS) ====================
        settingsPage = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            clipChildren = false
            clipToPadding = false
        }
        settingsPage.addView(mutedText(getString(R.string.settings_guide_intro)), lp(bottom = 12))
        // ---- Section 0: App Language ----
        settingsPage.addView(sectionLabel(getString(R.string.section_app_language)), lp(bottom = 8))
        val appLangCard = card()
        appLangCard.addView(rowLabel(getString(R.string.label_app_language)), lp(bottom = 6))
        appLangBar = segmentedContainer()
        appLangCard.addView(appLangBar, lp(bottom = 6))
        appLangHint = mutedText("")
        appLangCard.addView(appLangHint)
        settingsPage.addView(appLangCard, lp(bottom = 18))

        // ---- Section 1: Model ----
        settingsPage.addView(sectionLabel(getString(R.string.section_model)), lp(bottom = 8))
        val modelCard = card()
        providerChips = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        providerConfig = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(10f), 0, 0)
        }
        modelCard.addView(providerChips)
        modelCard.addView(providerConfig)
        settingsPage.addView(modelCard, lp(bottom = 18))

        // ---- Section 2: Voice & Input ----
        settingsPage.addView(sectionLabel(getString(R.string.section_voice)), lp(bottom = 8))
        val voiceCard = card()
        voiceCard.addView(rowLabel(getString(R.string.label_response_style)), lp(bottom = 6))
        responseStyleBar = segmentedContainer()
        voiceCard.addView(responseStyleBar, lp(bottom = 4))
        responseStyleHint = mutedText("")
        voiceCard.addView(responseStyleHint, lp(bottom = 12))
        voiceCard.addView(rowLabel(getString(R.string.label_response_length)), lp(bottom = 6))
        responseLengthBar = segmentedContainer()
        voiceCard.addView(responseLengthBar, lp(bottom = 4))
        responseLengthHint = mutedText("")
        voiceCard.addView(responseLengthHint, lp(bottom = 12))
        voiceCard.addView(rowLabel(getString(R.string.label_voice_speed)), lp(bottom = 6))
        voiceSpeedBar = segmentedContainer()
        voiceCard.addView(voiceSpeedBar, lp(bottom = 4))
        voiceSpeedHint = mutedText("")
        voiceCard.addView(voiceSpeedHint, lp(bottom = 12))
        voiceCard.addView(rowLabel(getString(R.string.label_listening)), lp(bottom = 6))
        micBar = segmentedContainer()
        voiceCard.addView(micBar, lp(bottom = 6))
        micHint = mutedText("")
        voiceCard.addView(micHint, lp(bottom = 6))
        voiceCard.addView(rowLabel(getString(R.string.busy_label)), lp(bottom = 6))
        busyBar = segmentedContainer()
        voiceCard.addView(busyBar, lp(bottom = 6))
        busyHint = mutedText("")
        voiceCard.addView(busyHint, lp(bottom = 14))

        voiceCard.addView(rowLabel(getString(R.string.label_voice_language)), lp(bottom = 6))
        langBar = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        voiceCard.addView(langBar, lp(bottom = 6))
        langHint = mutedText("")
        voiceCard.addView(langHint, lp(bottom = 14))

        voiceCard.addView(rowLabel(getString(R.string.label_pause_sentence)), lp(bottom = 6))
        pauseBar = segmentedContainer()
        voiceCard.addView(pauseBar, lp(bottom = 6))
        pauseHint = mutedText("")
        voiceCard.addView(pauseHint, lp(bottom = 14))

        voiceCard.addView(rowLabel(getString(R.string.label_spoken_replies)), lp(bottom = 6))
        ttsBar = segmentedContainer()
        voiceCard.addView(ttsBar, lp(bottom = 4))
        ttsHint = mutedText("")
        voiceCard.addView(ttsHint, lp(bottom = 6))
        ttsExtra = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        voiceCard.addView(ttsExtra, lp(bottom = 8))

        voiceCard.addView(divider(), lp(top = 4, bottom = 6))
        voiceCard.addView(switchRow(getString(R.string.switch_voice_flow), prefs.voiceFlowEnabled, getString(R.string.hint_voice_flow)) {
            prefs.voiceFlowEnabled = it
            voiceFlowView.visibility = if (it) View.VISIBLE else View.GONE
        })
        voiceCard.addView(switchRow(getString(R.string.switch_volume_ptt), prefs.volumePtt, getString(R.string.hint_volume_ptt)) { prefs.volumePtt = it })
        voiceCard.addView(switchRow(getString(R.string.switch_quiet_after_actions), prefs.quietAfterActions, getString(R.string.hint_quiet_after_actions)) { prefs.quietAfterActions = it })
        if (Build.VERSION.SDK_INT >= 33) {
            voiceCard.addView(switchRow(getString(R.string.switch_native_aec), prefs.nativeAecEnabled, getString(R.string.hint_native_aec)) {
                prefs.nativeAecEnabled = it
                AgentService.instance?.applySettings()
            })
        }
        voiceCard.addView(switchRow(getString(R.string.switch_quiet_auto_end), prefs.quietAutoEnd, getString(R.string.hint_quiet_auto_end)) { prefs.quietAutoEnd = it })
        voiceCard.addView(switchRow(getString(R.string.switch_yolo_mode), prefs.yoloMode, getString(R.string.hint_yolo_mode)) {
            prefs.yoloMode = it
            AgentService.instance?.applySettings()
            refresh()
        })
        settingsPage.addView(voiceCard, lp(bottom = 18))

        settingsPage.addView(sectionLabel("Appearance"), lp(bottom = 8))
        val lookCard = card()
        lookCard.addView(rowLabel("Font"), lp(bottom = 6))
        val fontBar = segmentedContainer()
        listOf("" to "Default", "sans-serif-light" to "Light", "serif" to "Serif",
            "sans-serif-condensed" to "Narrow", "monospace" to "Mono").forEach { (family, name) ->
            fontBar.addView(segmentBtn(name, prefs.uiFont == family) { prefs.uiFont = family; recreate() })
        }
        lookCard.addView(fontBar, lp(bottom = 12))
        lookCard.addView(rowLabel("Spacing"), lp(bottom = 6))
        val spaceBar = segmentedContainer()
        listOf(75 to "Compact", 100 to "Normal", 130 to "Roomy").forEach { (pct, name) ->
            spaceBar.addView(segmentBtn(name, prefs.uiSpacing == pct) { prefs.uiSpacing = pct; recreate() })
        }
        lookCard.addView(spaceBar)
        lookCard.addView(rowLabel("Color"), lp(top = 12, bottom = 6))
        val colorBar = segmentedContainer()
        listOf("Violet", "Blue", "Green", "Orange", "Pink").forEachIndexed { index, name ->
            colorBar.addView(segmentBtn(name, prefs.uiAccent == index) { prefs.uiAccent = index; recreate() })
        }
        lookCard.addView(colorBar)
        settingsPage.addView(lookCard, lp(bottom = 18))

        // ---- Section 3: Access (Required + Keep Alive) ----
        settingsPage.addView(sectionLabel(getString(R.string.section_required_access)), lp(bottom = 8))
        val accessCard = card()
        permList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        accessCard.addView(permList)
        settingsPage.addView(accessCard, lp(bottom = 14))

        settingsPage.addView(sectionLabel(getString(R.string.section_optional_shortcuts)), lp(bottom = 8))
        val optAccessCard = card()
        optionalPermList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        optAccessCard.addView(optionalPermList)
        settingsPage.addView(optAccessCard, lp(bottom = 18))

        // ---- Live AI tools directory (Free / Open Source filters are maintained by Draqee) ----
        settingsPage.addView(sectionLabel("FREE AI & TOOLS"), lp(bottom = 8))
        val aiToolsCard = card()
        aiToolsCard.addView(rowLabel("Draqee — AI Tools Directory"), lp(bottom = 6))
        aiToolsCard.addView(
            mutedText("Browse the live catalogue. Use the Free and Open Source filters to find tools you can try without a paid plan. Some services still require their own account or API key."),
            lp(bottom = 10)
        )
        aiToolsCard.addView(pillButton("Browse AI tools", accentBlue) { openDraqeeTools() })
        settingsPage.addView(aiToolsCard, lp(bottom = 18))

        // ---- Section 4: Routines & More ----
        advancedToggle = TextView(this).apply {
            text = getString(R.string.advanced_toggle_closed)
            textSize = 13.5f
            setTextColor(textMuted)
            setPadding(dp(4f), dp(6f), dp(4f), dp(10f))
        }
        settingsPage.addView(advancedToggle)

        advancedBody = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        advancedToggle.setOnClickListener {
            val show = advancedBody.visibility != View.VISIBLE
            advancedBody.visibility = if (show) View.VISIBLE else View.GONE
            advancedToggle.text = getString(if (show) R.string.advanced_toggle_open else R.string.advanced_toggle_closed)
        }

        // Capabilities card inside collapsible section
        val capCard = card()
        capCard.addView(switchRow(getString(R.string.cap_teleport), prefs.teleportEnabled, getString(R.string.hint_teleport)) { prefs.teleportEnabled = it })
        capCard.addView(switchRow(getString(R.string.cap_som), prefs.setOfMarks, getString(R.string.hint_som)) { prefs.setOfMarks = it })
        capCard.addView(switchRow(getString(R.string.cap_macro), prefs.macroReplayEnabled, getString(R.string.hint_macro)) { prefs.macroReplayEnabled = it })
        capCard.addView(switchRow(getString(R.string.cap_brain), prefs.phoneBrainEnabled, getString(R.string.hint_brain)) { prefs.phoneBrainEnabled = it })
        capCard.addView(switchRow(getString(R.string.cap_fast_capture), prefs.fastScreenCapture, getString(R.string.hint_fast_capture)) { prefs.fastScreenCapture = it })
        capCard.addView(switchRow(
            "Adaptive response style",
            prefs.affectiveAdaptationEnabled,
            "Adjusts wording to the current text request. No voice-tone, face or biometric emotion analysis."
        ) { prefs.affectiveAdaptationEnabled = it })

        capCard.addView(setupLink(getString(R.string.test_repeat)) {
            setSettingsVisible(false, sync = false)
            repeatTap = true
            refresh()
            setupBanner.post { setupBanner.requestRectangleOnScreen(android.graphics.Rect(0, 0, setupBanner.width, setupBanner.height)) }
        }, lp(bottom = 2))
        capCard.addView(setupLink(getString(R.string.speedcheck_open)) {
            startActivity(Intent(this, SpeedCheckActivity::class.java))
        }, lp(bottom = 2))
        capCard.addView(setupLink(getString(R.string.setup_help)) { showHelpDialog() }, lp(bottom = 8))
        val langField = cleanInput(getString(R.string.hint_speech_languages), prefs.languages)
        langField.setOnFocusChangeListener { _, has ->
            if (!has) prefs.languages = langField.text.toString().replace(" ", "").ifEmpty { "en-US,ar-JO" }
        }
        capCard.addView(langField, lp(top = 8))
        advancedBody.addView(capCard, lp(bottom = 14))

        // External integration settings. Credentials are stored in the existing Android Keystore vault.
        val integrationsCard = card()
        integrationsCard.addView(rowLabel("EXTERNAL INTEGRATIONS"), lp(bottom = 6))
        integrationsCard.addView(mutedText("Configure optional smart-home control, push alerts, HTTPS webhooks, LAN memory backup and Graylog telemetry."), lp(bottom = 10))

        val haUrl = cleanInput("Home Assistant HTTPS base URL", prefs.homeAssistantUrl)
        val haToken = cleanInput(
            if (prefs.homeAssistantToken.isNullOrBlank()) "Home Assistant long-lived access token" else "Home Assistant token saved · paste to replace",
            "", secret = true
        )
        integrationsCard.addView(rowLabel("HOME ASSISTANT"), lp(bottom = 5))
        integrationsCard.addView(haUrl, lp(bottom = 6))
        integrationsCard.addView(haToken, lp(bottom = 10))

        val pushbullet = cleanInput(
            if (prefs.pushbulletToken.isNullOrBlank()) "Pushbullet access token" else "Pushbullet token saved · paste to replace",
            "", secret = true
        )
        val pushoverApp = cleanInput(
            if (prefs.pushoverAppToken.isNullOrBlank()) "Pushover application token" else "Pushover app token saved · paste to replace",
            "", secret = true
        )
        val pushoverUser = cleanInput(
            if (prefs.pushoverUserKey.isNullOrBlank()) "Pushover user key" else "Pushover user key saved · paste to replace",
            "", secret = true
        )
        val webhookUrl = cleanInput("Notification webhook HTTPS URL", prefs.notificationWebhookUrl)
        val webhookSecret = cleanInput(
            if (prefs.notificationWebhookSecret.isNullOrBlank()) "Optional webhook bearer token" else "Webhook token saved · paste to replace",
            "", secret = true
        )
        val twilioSid = cleanInput(
            if (prefs.twilioAccountSid.isNullOrBlank()) "Twilio Account SID (optional)" else "Twilio SID saved · paste to replace",
            "", secret = true
        )
        val twilioAuth = cleanInput(
            if (prefs.twilioAuthToken.isNullOrBlank()) "Twilio Auth Token (optional)" else "Twilio auth token saved · paste to replace",
            "", secret = true
        )
        val twilioFrom = cleanInput("Twilio sender number in E.164 format", prefs.twilioFrom)
        val twilioTo = cleanInput("SMS recipient number in E.164 format", prefs.twilioTo)
        integrationsCard.addView(rowLabel("PUSH / WEBHOOK / SMS ALERTS"), lp(bottom = 5))
        listOf(pushbullet, pushoverApp, pushoverUser, webhookUrl, webhookSecret).forEach {
            integrationsCard.addView(it, lp(bottom = 6))
        }
        integrationsCard.addView(mutedText("Twilio SMS may incur charges. It sends only when SID, auth token, sender and recipient are all configured."), lp(bottom = 5))
        listOf(twilioSid, twilioAuth, twilioFrom, twilioTo).forEach { integrationsCard.addView(it, lp(bottom = 6)) }

        val backupUrl = cleanInput("LAN backup HTTPS receiver URL", prefs.lanBackupUrl)
        val backupToken = cleanInput(
            if (prefs.lanBackupToken.isNullOrBlank()) "Optional LAN backup bearer token" else "LAN backup token saved · paste to replace",
            "", secret = true
        )
        integrationsCard.addView(rowLabel("LOCAL NETWORK BACKUP"), lp(bottom = 5))
        integrationsCard.addView(mutedText("Uploads one AES-GCM encrypted memory snapshot. API keys and raw voice transcripts are excluded. Restore requires this phone's Android Keystore key."), lp(bottom = 6))
        integrationsCard.addView(backupUrl, lp(bottom = 6))
        integrationsCard.addView(backupToken, lp(bottom = 8))

        val graylogUrl = cleanInput("Graylog GELF HTTP input HTTPS URL", prefs.graylogGelfUrl)
        val graylogToken = cleanInput(
            if (prefs.graylogToken.isNullOrBlank()) "Optional Graylog bearer token" else "Graylog token saved · paste to replace",
            "", secret = true
        )
        integrationsCard.addView(rowLabel("CENTRAL LOGGING"), lp(bottom = 5))
        integrationsCard.addView(mutedText("Only minimal task status is sent. Commands, transcripts and API keys are excluded."), lp(bottom = 6))
        integrationsCard.addView(graylogUrl, lp(bottom = 6))
        integrationsCard.addView(graylogToken, lp(bottom = 8))

        integrationsCard.addView(switchRow(
            "Send task completion/failure alerts", prefs.notificationsEnabled,
            "Uses configured push/webhook destinations; disabled until you opt in."
        ) { prefs.notificationsEnabled = it })
        integrationsCard.addView(switchRow(
            "Automatic encrypted LAN backup after verified tasks", prefs.autoLanBackupEnabled,
            "Runs only after task completion is verified."
        ) { prefs.autoLanBackupEnabled = it })
        integrationsCard.addView(switchRow(
            "Send minimal operational events to Graylog", prefs.remoteLoggingEnabled,
            "Opt-in remote logging; local log files remain on this phone."
        ) { prefs.remoteLoggingEnabled = it })

        integrationsCard.addView(pillButton("Save integrations", accentBlue) {
            prefs.homeAssistantUrl = haUrl.text.toString()
            prefs.notificationWebhookUrl = webhookUrl.text.toString()
            prefs.lanBackupUrl = backupUrl.text.toString()
            prefs.graylogGelfUrl = graylogUrl.text.toString()
            prefs.twilioFrom = twilioFrom.text.toString()
            prefs.twilioTo = twilioTo.text.toString()
            haToken.text.toString().trim().takeIf { it.isNotEmpty() }?.let { prefs.homeAssistantToken = it }
            pushbullet.text.toString().trim().takeIf { it.isNotEmpty() }?.let { prefs.pushbulletToken = it }
            pushoverApp.text.toString().trim().takeIf { it.isNotEmpty() }?.let { prefs.pushoverAppToken = it }
            pushoverUser.text.toString().trim().takeIf { it.isNotEmpty() }?.let { prefs.pushoverUserKey = it }
            webhookSecret.text.toString().trim().takeIf { it.isNotEmpty() }?.let { prefs.notificationWebhookSecret = it }
            twilioSid.text.toString().trim().takeIf { it.isNotEmpty() }?.let { prefs.twilioAccountSid = it }
            twilioAuth.text.toString().trim().takeIf { it.isNotEmpty() }?.let { prefs.twilioAuthToken = it }
            backupToken.text.toString().trim().takeIf { it.isNotEmpty() }?.let { prefs.lanBackupToken = it }
            graylogToken.text.toString().trim().takeIf { it.isNotEmpty() }?.let { prefs.graylogToken = it }
            AgentService.instance?.applySettings()
            Toast.makeText(this, "Integration settings saved", Toast.LENGTH_SHORT).show()
        }, lp(bottom = 6))
        integrationsCard.addView(pillButton("Test Home Assistant", accentGreen) {
            scope.launch {
                Toast.makeText(this@MainActivity, JARVISIntegrations.testHomeAssistant(prefs), Toast.LENGTH_LONG).show()
            }
        }, lp(bottom = 6))
        integrationsCard.addView(pillButton("Send test notification", accentBlue) {
            scope.launch {
                Toast.makeText(this@MainActivity, JARVISIntegrations.sendTestNotification(prefs), Toast.LENGTH_LONG).show()
            }
        }, lp(bottom = 6))
        integrationsCard.addView(pillButton("Backup now", accentBlue) {
            scope.launch {
                Toast.makeText(this@MainActivity, JARVISIntegrations.backupNow(prefs), Toast.LENGTH_LONG).show()
            }
        }, lp(bottom = 6))
        integrationsCard.addView(pillButton("Restore latest backup", accentGreen) {
            AlertDialog.Builder(this@MainActivity)
                .setTitle("Restore JARVIS memory?")
                .setMessage("This replaces current JARVIS memory, notes, conversation history and task snapshot with the latest LAN backup.")
                .setNegativeButton(getString(R.string.btn_cancel), null)
                .setPositiveButton("Restore") { _, _ ->
                    scope.launch {
                        Toast.makeText(this@MainActivity, JARVISIntegrations.restoreLatestBackup(prefs), Toast.LENGTH_LONG).show()
                    }
                }.show()
        }, lp(bottom = 6))
        integrationsCard.addView(pillButton("Test Graylog", accentBlue) {
            scope.launch {
                Toast.makeText(this@MainActivity, JARVISIntegrations.sendGraylogTest(prefs), Toast.LENGTH_LONG).show()
            }
        })
// Rootless local-network controls: routes only the synthetic DNS endpoint into VpnService.
        val networkCard = card()
        networkCard.addView(rowLabel("LOCAL NETWORK GATEWAY"), lp(bottom = 6))
        networkCard.addView(mutedText("Optional DNS firewall using Android's user-approved Local VPN. Only DNS requests sent to the local resolver are filtered; other app traffic keeps the normal Android route."), lp(bottom = 8))
        val gatewayDns = cleanInput("Upstream DNS IPv4 (default 1.1.1.1)", prefs.localGatewayDns)
        val gatewayRules = cleanInput("Blocked domains — one per line (example.com)", prefs.localGatewayBlockedDomains)
        gatewayRules.setSingleLine(false)
        gatewayRules.minLines = 3
        gatewayRules.maxLines = 5
        gatewayRules.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        networkCard.addView(rowLabel("DNS UPSTREAM + DOMAIN FIREWALL"), lp(bottom = 5))
        networkCard.addView(gatewayDns, lp(bottom = 6))
        networkCard.addView(gatewayRules, lp(bottom = 8))
        val gatewayStatus = TextView(this).apply {
            text = LocalNetworkDiagnostics.snapshot(this@MainActivity)
            textSize = 11.5f
            setTextColor(textMuted)
            setPadding(dp(2f), dp(4f), dp(2f), dp(8f))
        }
        networkCard.addView(gatewayStatus, lp(bottom = 4))
        networkCard.addView(switchRow(
            "Enable feedback-based policy learning", prefs.localNetworkLearningEnabled,
            "Opt-in tabular Q-learning from your Correct/Wrong feedback. It suggests policy preferences only; it never changes firewall rules automatically."
        ) { prefs.localNetworkLearningEnabled = it }, lp(bottom = 6))
        networkCard.addView(pillButton("Save DNS firewall rules", accentBlue) {
            prefs.localGatewayDns = gatewayDns.text.toString().trim()
            prefs.localGatewayBlockedDomains = gatewayRules.text.toString()
            Toast.makeText(this@MainActivity, "DNS rules saved. Restart the VPN to apply them.", Toast.LENGTH_LONG).show()
        }, lp(bottom = 6))
        networkCard.addView(pillButton("Enable local DNS firewall", accentGreen) {
            prefs.localGatewayDns = gatewayDns.text.toString().trim()
            prefs.localGatewayBlockedDomains = gatewayRules.text.toString()
            requestLocalGatewayVpn()
        }, lp(bottom = 6))
        networkCard.addView(pillButton("Disable local DNS firewall", accentBlue) {
            stopLocalGatewayVpn()
        }, lp(bottom = 6))
        networkCard.addView(pillButton("Refresh route table + VPN stats", accentBlue) {
            gatewayStatus.text = LocalNetworkDiagnostics.snapshot(this@MainActivity)
        }, lp(bottom = 6))
        networkCard.addView(pillButton("Last DNS decision was correct", accentGreen) {
            Toast.makeText(this@MainActivity, NetworkPolicyLearner.recordFeedback(this@MainActivity, true), Toast.LENGTH_LONG).show()
            gatewayStatus.text = LocalNetworkDiagnostics.snapshot(this@MainActivity)
        }, lp(bottom = 6))
        networkCard.addView(pillButton("Last DNS decision was wrong", accentRed) {
            Toast.makeText(this@MainActivity, NetworkPolicyLearner.recordFeedback(this@MainActivity, false), Toast.LENGTH_LONG).show()
            gatewayStatus.text = LocalNetworkDiagnostics.snapshot(this@MainActivity)
        }, lp(bottom = 6))
        networkCard.addView(mutedText("Limits: this is DNS-only (not a full-device packet tunnel). HTTPS payloads are not decrypted; Private DNS / DoH may bypass DNS filtering. Android's physical default gateway is read-only here. eBPF/XDP and container runtimes need kernel/system privileges unavailable to a normal APK."), lp(top = 4))
        advancedBody.addView(networkCard, lp(bottom = 14))

        // Android's background activity-launch gate. This is optional while JARVIS is visible.
        val appLaunchCard = card()
        appLaunchCard.addView(rowLabel("OPEN OTHER APPS BY VOICE"), lp(bottom = 6))
        val appLaunchHint = mutedText("")
        appLaunchPermissionHint = appLaunchHint
        appLaunchCard.addView(appLaunchHint, lp(bottom = 8))
        appLaunchCard.addView(pillButton("Enable background app launching", accentBlue) {
            requestAppLaunchPermission()
        }, lp(bottom = 6))
        appLaunchCard.addView(mutedText("Android requires a one-time user approval for this special access. JARVIS does not create a floating window with it; it is used to let spoken 'open WhatsApp / YouTube / Chrome' requests switch apps while JARVIS is minimized."), lp(top = 2))
        advancedBody.addView(appLaunchCard, lp(bottom = 14))

        // Automatic public-web discovery plus optional user-authorized API credentials. Kept inside Advanced Settings.
        val automationCard = card()
        automationCard.addView(rowLabel("NETWORK RESEARCH & AUTOMATION"), lp(bottom = 6))
        automationCard.addView(mutedText("No URL required: ask JARVIS a knowledge question and it searches public web sources, opens up to two independent pages, extracts available evidence and reports what it could not verify. Optional API credentials are sent only to hosts you approve. Retrieved page text is treated as untrusted data."), lp(bottom = 8))
        val apiHosts = cleanInput("Approved API hosts — one hostname per line", prefs.networkApiHosts)
        val apiToken = cleanInput(
            if (prefs.networkApiBearerToken.isNullOrBlank()) "Optional API bearer token" else "Saved API token · paste a replacement or leave blank to clear",
            "", secret = true
        )
        val proxyEndpoints = cleanInput("Authorized HTTP proxies — http://host:port, one per line", prefs.networkProxyEndpoints)
        proxyEndpoints.setSingleLine(false)
        proxyEndpoints.minLines = 2
        proxyEndpoints.maxLines = 4
        proxyEndpoints.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        automationCard.addView(rowLabel("API AUTHORIZATION"), lp(bottom = 5))
        automationCard.addView(apiHosts, lp(bottom = 6))
        automationCard.addView(apiToken, lp(bottom = 8))
        automationCard.addView(rowLabel("OPTIONAL PROXY FAILOVER"), lp(bottom = 5))
        automationCard.addView(proxyEndpoints, lp(bottom = 8))
        automationCard.addView(switchRow(
            "Keep temporary API cookies in memory", prefs.networkSessionEnabled,
            "Session cookies stay in this app process only and disappear when the process ends or you clear them. No passwords are captured."
        ) { prefs.networkSessionEnabled = it }, lp(bottom = 8))
        automationCard.addView(pillButton("Save network automation settings", accentBlue) {
            prefs.networkApiHosts = apiHosts.text.toString().lines().map { it.trim().lowercase(Locale.ROOT) }.filter { it.isNotBlank() }.distinct().joinToString("\n")
            prefs.networkApiBearerToken = apiToken.text.toString().trim().takeIf { it.isNotBlank() }
            prefs.networkProxyEndpoints = proxyEndpoints.text.toString().lines().map { it.trim() }.filter { it.isNotBlank() }.distinct().joinToString("\n")
            Toast.makeText(this@MainActivity, "Network automation settings saved securely.", Toast.LENGTH_LONG).show()
        }, lp(bottom = 6))
        automationCard.addView(pillButton("Clear temporary API sessions", accentRed) {
            NetworkAutomation.clearSessions()
            Toast.makeText(this@MainActivity, "Temporary network sessions cleared.", Toast.LENGTH_SHORT).show()
        }, lp(bottom = 8))
        automationCard.addView(mutedText("Safety: GET-only collection; public hosts only; local/private IPs are blocked. Proxy failover is used only after connection errors, never after HTTP 403/429. No CAPTCHA, login, paywall, or anti-bot bypass. The browser fallback is an off-screen Android WebView, not a full desktop Chrome/Playwright runtime."), lp(top = 4))
        advancedBody.addView(automationCard, lp(bottom = 14))

        advancedBody.addView(integrationsCard, lp(bottom = 14))

        // Teach-by-Showing card
        val routineCard = card()
        routineCard.addView(rowLabel(getString(R.string.label_routines)), lp(bottom = 8))
        val recRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val macroName = cleanInput(getString(R.string.hint_name), "")
        val recBtn = TextView(this).apply {
            text = getString(R.string.btn_record); textSize = 13f; setTypeface(typeface, Typeface.BOLD); setTextColor(Color.WHITE)
            setPadding(dp(14f), dp(10f), dp(14f), dp(10f))
            background = rounded(accentRed, 12f)
            setOnClickListener {
                val svc = AgentService.instance ?: run {
                    Toast.makeText(this@MainActivity, getString(R.string.toast_turn_on_controls_first), Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val name = macroName.text.toString().trim().ifEmpty { getString(R.string.routine_default_name, memory.allMacros().size + 1) }
                macroName.setText("")
                svc.startRecordingMacro(name)
                moveTaskToBack(true)
            }
        }
        recRow.addView(macroName, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8f) })
        recRow.addView(recBtn)
        routineCard.addView(recRow, lp(bottom = 8))
        macrosContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        routineCard.addView(macrosContainer)
        advancedBody.addView(routineCard, lp(bottom = 14))

        // Per-App Notes card
        val noteCard = card()
        noteCard.addView(rowLabel(getString(R.string.label_app_notes)), lp(bottom = 8))
        val noteApp = cleanInput(getString(R.string.hint_app_or_global), "global")
        val noteText = cleanInput(getString(R.string.hint_note), "")
        noteCard.addView(noteApp, lp(bottom = 6))
        val saveNoteRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val saveNoteBtn = TextView(this).apply {
            text = getString(R.string.btn_add); textSize = 13f; setTypeface(typeface, Typeface.BOLD); setTextColor(Color.WHITE)
            setPadding(dp(14f), dp(10f), dp(14f), dp(10f))
            background = rounded(accentBlue, 12f)
            setOnClickListener {
                memory.setAppNote(noteApp.text.toString(), noteText.text.toString())
                noteText.setText("")
                renderMemory()
            }
        }
        saveNoteRow.addView(noteText, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8f) })
        saveNoteRow.addView(saveNoteBtn)
        noteCard.addView(saveNoteRow, lp(bottom = 8))
        notesContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        noteCard.addView(notesContainer)
        advancedBody.addView(noteCard, lp(bottom = 14))

        // Durable JARVIS profile memory. The contents remain on-device until an AI request uses them.
        val profileCard = card()
        profileCard.addView(rowLabel("JARVIS PERSONAL MEMORY"), lp(bottom = 6))
        profileCard.addView(
            mutedText("Save stable preferences and background here. Stored on this phone; sent to the selected AI provider only as context when you ask JARVIS for help."),
            lp(bottom = 8)
        )
        profileCard.addView(switchRow(
            "Remember conversations across sessions",
            prefs.conversationMemoryEnabled,
            "Keeps up to 300 interactions encrypted on this phone. JARVIS can retrieve relevant older context in new sessions. Turning this off clears conversation history; Personal Memory stays separate."
        ) { enabled ->
            prefs.conversationMemoryEnabled = enabled
            if (!enabled) {
                AgentService.instance?.agent?.clearConversationMemory()
                    ?: run { prefs.savedConversationTurns = null }
                Toast.makeText(this, "Conversation history cleared", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, "Conversation memory enabled", Toast.LENGTH_SHORT).show()
            }
        }, lp(bottom = 8))
        val profileField = cleanInput("Example: Reply in simple Tamil + English. Keep answers direct and explain technical steps.", memory.personalMemory()).apply {
            isSingleLine = false
            setHorizontallyScrolling(false)
            minLines = 3
            maxLines = 7
            gravity = Gravity.TOP or Gravity.START
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        }
        profileCard.addView(profileField, lp(bottom = 8))
        val profileActions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        profileActions.addView(
            pillButton("Save memory", accentGreen) {
                memory.setPersonalMemory(profileField.text?.toString().orEmpty())
                AgentService.instance?.memory?.load()
                Toast.makeText(this, "JARVIS memory saved on this phone", Toast.LENGTH_SHORT).show()
                profileField.clearFocus()
            },
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8f) }
        )
        profileActions.addView(
            pillButton("Clear memory", accentRed) {
                AlertDialog.Builder(this, dialogTheme)
                    .setTitle("Clear JARVIS personal memory?")
                    .setMessage("This permanently clears the saved profile and conversation history from this phone.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Clear") { _, _ ->
                        memory.clearPersonalMemory()
                        AgentService.instance?.memory?.load()
                        AgentService.instance?.agent?.clearConversationMemory()
                        profileField.setText("")
                        Toast.makeText(this, "JARVIS memory cleared", Toast.LENGTH_SHORT).show()
                    }
                    .show()
            },
            LinearLayout.LayoutParams(0, -2, 1f)
        )
        profileCard.addView(profileActions)
        advancedBody.addView(profileCard)

        // User-initiated encrypted cross-device transfer. No cloud account or background sync.
        val syncCard = card()
        syncCard.addView(rowLabel("ENCRYPTED CROSS-DEVICE SYNC"), lp(bottom = 6))
        syncCard.addView(
            mutedText("Transfer personal memory, app notes and response preferences between Android and iPhone with a shared passphrase. API keys, sign-in tokens and device permissions are excluded."),
            lp(bottom = 8)
        )
        syncCard.addView(pillButton("Open encrypted sync", accentBlue) {
            startActivity(Intent(this@MainActivity, SyncBundleActivity::class.java))
        })
        advancedBody.addView(syncCard, lp(top = 14))

        settingsPage.addView(advancedBody)
        settingsPage.addView(setupLink(getString(R.string.update_check, BuildConfig.VERSION_NAME)) { checkForUpdate(asked = true) }, lp(top = 14))
        root.addView(settingsPage)

        pageScroll = ScrollView(this).apply {
            isFillViewport = true
            clipChildren = false
            clipToPadding = false
            addView(root)
        }
        val frame = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.TRANSPARENT)
            addView(pageScroll, LinearLayout.LayoutParams(-1, 0, 1f))
            // Voice-only home: the bottom command/suggestion dock is intentionally not attached.
        }
        shellFrame = frame
        frame.setOnApplyWindowInsetsListener { v, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            val keyboard = insets.getInsets(WindowInsets.Type.ime()).bottom
            if (faceOnlyActive) root.setPadding(dp(4f), dp(4f), dp(4f), dp(4f))
            else root.setPadding(dp(20f), dp(12f), dp(20f), dp(16f))
            v.setPadding(0, bars.top, 0, maxOf(bars.bottom, keyboard))
            insets
        }
        val shell = FrameLayout(this).apply {
            setBackgroundColor(Color.WHITE)
            // NOVA AETHRA floats slowly behind every screen, including the command dock.
            addView(NovaBackgroundView(this@MainActivity),
                FrameLayout.LayoutParams(-1, -1))
            addView(frame, FrameLayout.LayoutParams(-1, -1))
        }
        setContentView(shell)
        // Screens are rebuilt in code, so re-apply the chosen font whenever the layout changes.
        shell.viewTreeObserver.addOnGlobalLayoutListener { applyFont(shell) }
        setSettingsVisible(showingSettings, sync = false)
        } catch (failure: Exception) {
            showStartupRecovery(failure)
        }
    }

    /**
     * Keep the launcher activity visible when a device/OEM-specific startup exception occurs.
     * The diagnostic class is shown without exposing preferences, tokens, or message contents.
     */
    private fun showStartupRecovery(failure: Throwable) {
        android.util.Log.e("SadhikJarvisStartup", "Main screen startup failed", failure)
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(28f), dp(32f), dp(28f), dp(32f))
            setBackgroundColor(Color.WHITE)
        }
        panel.addView(TextView(this).apply {
            text = "JARVIS could not finish opening"
            textSize = 22f
            setTextColor(Color.BLACK)
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(-1, -2))
        panel.addView(TextView(this).apply {
            text = "Startup error: ${failure.javaClass.simpleName}. Your saved settings have not been cleared. Tap Try Again to reopen."
            textSize = 15f
            setTextColor(Color.DKGRAY)
            gravity = Gravity.CENTER
            setPadding(0, dp(14f), 0, dp(18f))
        }, LinearLayout.LayoutParams(-1, -2))
        panel.addView(Button(this).apply {
            text = "Try Again"
            setOnClickListener { recreate() }
        }, LinearLayout.LayoutParams(-1, -2))
        setContentView(panel)
    }

    private fun setSettingsVisible(show: Boolean, sync: Boolean = true) {
        showingSettings = show
        skyDrawable.setCalmMode(show)
        cockpitPage.visibility = if (show) View.GONE else View.VISIBLE
        settingsPage.visibility = if (show) View.VISIBLE else View.GONE
        settingsToggleBtn.visibility = if (show) View.GONE else View.VISIBLE
        settingsDoneBtn.visibility = if (show) View.VISIBLE else View.GONE
        if (Build.VERSION.SDK_INT < 33) {
            // onBackPressed closes the settings.
        } else if (show && !backCallbackRegistered) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                settingsBackCallback,
            )
            backCallbackRegistered = true
        } else if (!show && backCallbackRegistered) {
            onBackInvokedDispatcher.unregisterOnBackInvokedCallback(settingsBackCallback)
            backCallbackRegistered = false
        }
        if (sync) {
            refresh()
            pageScroll.post { pageScroll.scrollTo(0, 0) }
        }
    }

    @Deprecated("Deprecated in Java")
    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (showingSettings) {
            setSettingsVisible(false)
        } else {
            super.onBackPressed()
        }
    }

    /** Starts a user-requested continuous microphone session while this Activity is visible. */
    private fun toggleBackgroundVoiceSession() {
        val svc = AgentService.instance ?: run {
            Toast.makeText(this, R.string.toast_turn_on_controls_first, Toast.LENGTH_LONG).show()
            openAccessibilitySettings()
            return
        }
        if (svc.sessionOn) {
            if (prefs.micMode == "live") {
                svc.endSession("background voice stopped")
            } else {
                prefs.micMode = "live"
                svc.applySettings()
                moveTaskToBack(true)
            }
            refresh()
            return
        }
        if (!prefs.hasActiveCredentials) {
            Toast.makeText(this, R.string.toast_connect_ai_first, Toast.LENGTH_LONG).show()
            return
        }

        prefs.micMode = "live"
        val missing = ArrayList<String>()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            missing += Manifest.permission.RECORD_AUDIO
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            missing += Manifest.permission.POST_NOTIFICATIONS
        }
        if (missing.isNotEmpty()) {
            pendingStartAfterMicGrant = true
            pendingBackgroundStart = true
            requestPermissions(missing.toTypedArray(), REQ_MIC_AND_START)
            return
        }
        startBackgroundVoiceSession(svc)
    }

    private fun startBackgroundVoiceSession(svc: AgentService) {
        prefs.micMode = "live"
        svc.startSession(listenNow = true)
        moveTaskToBack(true)
        Toast.makeText(this, R.string.toast_background_voice_started, Toast.LENGTH_LONG).show()
        refresh()
    }

    private fun handleStartOrStopTap() {
        val svc = AgentService.instance ?: run {
            openAccessibilitySettings()
            return
        }
        if (svc.sessionOn) {
            svc.endSession("hub")
            refresh()
            return
        }
        if (!prefs.hasActiveCredentials) {
            Toast.makeText(this, R.string.toast_connect_ai_first, Toast.LENGTH_LONG).show()
            refresh()
            return
        }
        // Activate is a voice conversation action. Never let a saved Type/Dictation setting
        // silently start an idle session or divert speech away from Gemini Live.
        prefs.micMode = "live"
        prefs.dictationModeEnabled = false
        val hasMic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (!hasMic) {
            pendingStartAfterMicGrant = true
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC_AND_START)
            return
        }
        launchSessionWithOptionalProjection(svc, true)
    }

    private fun submitRequest(svc: AgentService, text: String) {
        if (!svc.sessionOn) {
            pendingRequest = text
            launchSessionWithOptionalProjection(svc, false)
        } else {
            moveTaskToBack(true)
            svc.agent.handle(text)
        }
    }

    private fun deliverPending(svc: AgentService) {
        val text = pendingRequest ?: return
        pendingRequest = null
        if (svc.sessionOn) svc.agent.handle(text)
    }

    /** Asks for the whole screen only. With one shared app, PhoneDive would see nothing in other apps. */
    private fun wholeScreenRequest(mgr: android.media.projection.MediaProjectionManager): Intent =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            mgr.createScreenCaptureIntent(
                android.media.projection.MediaProjectionConfig.createConfigForDefaultDisplay(),
            )
        } else {
            mgr.createScreenCaptureIntent()
        }

    /** Requests Android's one-time whole-screen capture permission. */
    private fun requestScreenCast() {
        val svc = AgentService.instance ?: run {
            Toast.makeText(this, "Enable JARVIS Accessibility first.", Toast.LENGTH_LONG).show()
            openAccessibilitySettings()
            return
        }
        if (!prefs.hasActiveCredentials) {
            Toast.makeText(this, "Connect an AI provider before Screen Cast.", Toast.LENGTH_LONG).show()
            setSettingsVisible(true)
            return
        }
        if (prefs.provider == "skydive") {
            Toast.makeText(this, "Screen Cast currently supports Gemini Live, OpenAI Realtime and turn-based providers.", Toast.LENGTH_LONG).show()
            return
        }
        val manager = getSystemService(android.media.projection.MediaProjectionManager::class.java)
        if (manager == null) {
            Toast.makeText(this, "Android Screen Cast is unavailable on this device.", Toast.LENGTH_LONG).show()
            return
        }
        val voiceReady = (prefs.dictationModeEnabled || prefs.micMode != "type") &&
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (!shareRequest.begin(
                prefs.provider,
                voice = voiceReady,
                text = "Look at my shared screen. Briefly describe what is visible and help me with it."
            )
        ) {
            Toast.makeText(this, "A Screen Cast permission request is already open.", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            startActivityForResult(wholeScreenRequest(manager), REQ_MEDIA_PROJECTION)
        } catch (e: Exception) {
            shareRequest.finish(prefs.provider, approved = false, hasGrant = false)
            Toast.makeText(this, "Could not open Android Screen Cast: ${e.message ?: "unknown error"}", Toast.LENGTH_LONG).show()
        }
    }

    private fun launchSessionWithOptionalProjection(svc: AgentService, wantVoice: Boolean) {
        // Normal activation must not trigger Android's screen-recording/casting permission dialog.
        // Use the AccessibilityService UI tree for screen context. Full-display capture is an
        // explicit, separate capability and is never started by the ordinary Start button.
        svc.startSession(listenNow = wantVoice)
        // Keep the home screen visible so the voice-flow indicator can animate while Live listens.
        deliverPending(svc)
        refresh()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_LOCAL_VPN) {
            if (resultCode == RESULT_OK) startLocalGatewayVpn()
            else Toast.makeText(this, "Local VPN permission was not granted.", Toast.LENGTH_LONG).show()
            return
        }
        if (requestCode == REQ_MEDIA_PROJECTION) {
            val request = shareRequest.finish(prefs.provider, resultCode == RESULT_OK, data != null)
            val svc = AgentService.instance
            if (request == null || data == null || svc == null || !prefs.hasActiveCredentials) {
                Toast.makeText(this, R.string.share_cancelled, Toast.LENGTH_LONG).show()
                return
            }
            svc.attachScreenCast(data, request.voice && (prefs.dictationModeEnabled || prefs.micMode != "type"), request.text.orEmpty())
            moveTaskToBack(true)
            refresh()
        }
    }

    private fun requestLocalGatewayVpn() {
        val approval = VpnService.prepare(this)
        if (approval != null) startActivityForResult(approval, REQ_LOCAL_VPN) else startLocalGatewayVpn()
    }

    private fun startLocalGatewayVpn() {
        val intent = Intent(this, LocalGatewayVpnService::class.java).setAction(LocalGatewayVpnService.ACTION_START)
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent) else startService(intent)
        Toast.makeText(this, "Starting JARVIS DNS firewall…", Toast.LENGTH_SHORT).show()
    }

    private fun stopLocalGatewayVpn() {
        startService(Intent(this, LocalGatewayVpnService::class.java).setAction(LocalGatewayVpnService.ACTION_STOP))
        Toast.makeText(this, "Stopping JARVIS DNS firewall…", Toast.LENGTH_SHORT).show()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_CAMERA) {
            val cameraGranted = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
            if (cameraGranted) {
                startActivity(Intent(this, CameraVisionActivity::class.java))
            } else {
                AlertDialog.Builder(this, dialogTheme)
                    .setTitle(R.string.label_live_camera_permission)
                    .setMessage(R.string.camera_permission_denied)
                    .setPositiveButton(R.string.btn_open_app_settings) { _, _ -> openAppInfo() }
                    .setNegativeButton(R.string.btn_cancel, null)
                    .show()
            }
        }
        if (requestCode == REQ_MIC_AND_START && pendingStartAfterMicGrant) {
            pendingStartAfterMicGrant = false
            val startBackground = pendingBackgroundStart
            pendingBackgroundStart = false
            val granted = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            if (!granted) { refresh(); return }
            AgentService.instance?.let { svc ->
                if (startBackground) startBackgroundVoiceSession(svc)
                else launchSessionWithOptionalProjection(svc, (prefs.dictationModeEnabled || prefs.micMode != "type"))
            }
        }
        if (requestCode == REQ_POST_NOTIFICATIONS) refresh()
        if (requestCode == REQ_SETUP_MIC &&
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED &&
            !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)
        ) {
            // Android does not show the dialog again after a permanent refusal.
            micBlocked = true
        }
        refresh()
    }

    /** Opens the Accessibility settings. The service brings PhoneDive back when the user turns it on. */
    private fun openAccessibilitySettings() {
        prefs.accessSetupAt = System.currentTimeMillis()
        // These extras make the Settings app scroll to the PhoneDive entry and highlight it.
        val entry = "$packageName/${AgentService::class.java.name}"
        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
            putExtra(":settings:fragment_args_key", entry)
            putExtra(":settings:show_fragment_args", Bundle().apply { putString(":settings:fragment_args_key", entry) })
        })
    }

    private fun requestAppLaunchPermission() {
        if (Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Background app launching is already enabled.", Toast.LENGTH_SHORT).show()
            refresh()
            return
        }
        val request = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:$packageName")
        )
        runCatching { startActivity(request) }.onFailure {
            runCatching { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)) }
                .onFailure { error ->
                    Toast.makeText(this, "Could not open Android special app access settings: ${error.message}", Toast.LENGTH_LONG).show()
                }
        }
    }

    private fun openAppInfo() {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
    }

    private fun isBatteryUnrestricted(): Boolean {
        val pm = getSystemService(PowerManager::class.java) ?: return true
        return pm.isIgnoringBatteryOptimizations(packageName)
    }

    private fun requestUnrestrictedBattery() {
        val direct = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
        try {
            startActivity(direct)
        } catch (_: Exception) {
            try { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) } catch (_: Exception) {}
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent == null) return
        setIntent(intent)
        val command = intent.getStringExtra(EXTRA_WAKE_COMMAND)?.takeIf { it.isNotBlank() } ?: return
        pendingRequest = command
        AgentService.instance?.let { svc ->
            if (!svc.sessionOn) svc.startSession(listenNow = (prefs.dictationModeEnabled || prefs.micMode != "type"))
            deliverPending(svc)
        }
    }

    override fun onResume() {
        super.onResume()
        try {
            activeActivity = this
            AgentService.onStateChanged = { runOnUiThread { runCatching { refresh() }.onFailure { showStartupRecovery(it) } } }
            memory.load()
            continueRestriction()
            refresh()
            checkForUpdate()
        } catch (failure: Exception) {
            showStartupRecovery(failure)
        }
    }

    override fun onPause() {
        AgentService.onStateChanged = null
        if (activeActivity === this) activeActivity = null
        super.onPause()
    }

    override fun onDestroy() {
        if (Build.VERSION.SDK_INT >= 33 && backCallbackRegistered) {
            onBackInvokedDispatcher.unregisterOnBackInvokedCallback(settingsBackCallback)
            backCallbackRegistered = false
        }
        scope.cancel()
        super.onDestroy()
    }

    private fun refresh() {
        val access = AgentService.instance != null
        val mic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val service = AgentService.instance
        appLaunchPermissionHint?.text = if (Settings.canDrawOverlays(this)) {
            "Enabled. JARVIS can launch other apps while minimized, subject to Android and the target app's own restrictions."
        } else {
            "Not enabled. Android may block app launches when JARVIS is running in the background. Grant this once to allow voice-controlled app switching."
        }
        val on = service?.sessionOn == true
        voiceFlowView.visibility = if (prefs.voiceFlowEnabled) View.VISIBLE else View.GONE
        voiceFlowView.setVoiceActivity(
            isListening = on && (service?.voiceSessionActive == true || service?.voice?.listening == true),
            isSpeaking = on && service?.voice?.tts?.speaking == true
        )

        (statusDot.background as GradientDrawable).setColor(when {
            on -> accentGreen
            !setupRequired(access, mic) -> accentBlue
            else -> accentRed
        })
        statusBadge.text = getString(when {
            on -> R.string.status_active
            !setupRequired(access, mic) -> R.string.status_ready
            else -> R.string.status_setup
        })
        // "Ready" is already the headline, so the pill shows only the other states.
        statusPill.visibility = if (on || setupRequired(access, mic)) View.VISIBLE else View.GONE

        heroHeadline.text = getString(when {
            !access -> R.string.btn_enable_controls
            on -> R.string.hero_headline_active
            else -> R.string.hero_headline_ready
        })
        renderHeroChips()

        startButton.text = getString(when {
            !access -> R.string.btn_enable_controls
            on -> R.string.btn_stop_session
            else -> R.string.btn_start_diving
        })
        startButton.background = when {
            !access -> diveGradientPill(d, 0xFF4A3B66.toInt(), 0xFF2E2145.toInt())
            on -> diveGradientPill(d, DivePalette.CORAL, DivePalette.CORAL_DEEP)
            else -> diveGradientPill(d, DivePalette.SKY_START, DivePalette.SKY_DEEP)
        }
        startButton.applySkyElevation(6f, when {
            !access -> 0x26200D40
            on -> 0x48D93F41
            else -> 0x528B5CF6
        })

        renderSetupBanner(access, mic)
        renderUpdateCard()
        val homeReady = on || !setupRequired(access, mic)
        cockpitMain.visibility = if (homeReady) View.VISIBLE else View.GONE
        dock.visibility = View.GONE
        renderFaultCard()
        renderShortcutTip(access, mic)
        renderSuggestions()
        privacyLine.text = getString(R.string.privacy_short_fmt, Assistants.provider(prefs.provider).title)
        renderAppLanguageControls()
        renderProviders()
        renderVoiceControls()
        renderPermissions()
        renderMemory()
    }

    private fun renderAppLanguageControls() {
        appLangBar.removeAllViews()
        listOf(
            Strings.LANG_EN to getString(R.string.lang_english),
            Strings.LANG_AR to getString(R.string.lang_arabic),
        ).forEach { (code, label) ->
            appLangBar.addView(segmentBtn(label, prefs.appLanguage == code) {
                if (prefs.appLanguage == code) return@segmentBtn
                prefs.appLanguage = code
                PhoneDiveWidget.updateAll(this)
                TileService.requestListeningState(this, ComponentName(this, StartTile::class.java))
                AgentService.instance?.applySettings()
                recreate()
            })
        }
        appLangHint.text = getString(
            if (prefs.appLanguage == Strings.LANG_AR) R.string.hint_app_language_ar else R.string.hint_app_language_en
        )
    }

    private enum class SetupStep(val titleRes: Int) {
        TEST(R.string.test_title),
        MIC(R.string.setup_step_mic),
        AI(R.string.setup_step_ai),
        BLOCK(R.string.setup_step_block),
        ACCESS(R.string.setup_step_access),
    }

    /** The user asked for the tap test in the settings. It is not a required step. */
    private var repeatTap = false

    /** The required steps in order. Type Only mode needs no microphone. */
    private fun setupSteps(access: Boolean, mic: Boolean): List<Pair<SetupStep, Boolean>> = buildList {
        if (RestrictedSettings.mayBlock(this@MainActivity)) add(SetupStep.BLOCK to (access || prefs.restrictedStage >= 2))
        add(SetupStep.ACCESS to access)
        if (repeatTap) add(SetupStep.TEST to false)
        add(SetupStep.AI to prefs.hasActiveCredentials)
        if ((prefs.dictationModeEnabled || prefs.micMode != "type")) add(SetupStep.MIC to mic)
    }

    private fun setupRequired(access: Boolean, mic: Boolean) = setupSteps(access, mic).any { !it.second }

    /** The setup shows one step at a time. The battery step is optional and comes last. */
    private fun renderSetupBanner(access: Boolean, mic: Boolean) {
        setupBanner.removeAllViews()
        val steps = setupSteps(access, mic)
        val current = steps.indexOfFirst { !it.second }
        if (current < 0) {
            if (!prefs.finishedPractice) { setupBanner.visibility = View.GONE; return }
            if (isBatteryUnrestricted() || prefs.dismissedBatteryTip) {
                setupBanner.visibility = View.GONE
            } else {
                setupBanner.visibility = View.VISIBLE
                setupBanner.addView(batteryTipCard())
            }
            return
        }
        if (mic) micBlocked = false
        setupBanner.visibility = View.VISIBLE
        val box = card()
        val setupHead = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        setupHead.addView(DiveCloudView(this), LinearLayout.LayoutParams(dp(64f), dp(64f)).apply { marginEnd = dp(12f) })
        val setupTitles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; layoutParams = LinearLayout.LayoutParams(0, -2, 1f) }
        setupTitles.addView(TextView(this).apply {
            text = getString(R.string.setup_title); textSize = 19f; setTextColor(textPrimary); setTypeface(typeface, Typeface.BOLD)
        })
        setupTitles.addView(TextView(this).apply {
            text = getString(R.string.setup_step_of, current + 1, steps.size); textSize = 12.5f; setTextColor(textMuted)
            setTypeface(typeface, Typeface.BOLD)
        }, lp(top = 2))
        setupHead.addView(setupTitles)
        box.addView(setupHead, lp(bottom = 12))
        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        steps.forEachIndexed { i, (_, done) ->
            bar.addView(View(this).apply {
                background = when {
                    done -> rounded(accentGreen, 999f)
                    i == current -> diveGradientPill(d, DivePalette.SKY_START, DivePalette.SKY_DEEP)
                    else -> rounded(strokeSubtle, 999f)
                }
            }, LinearLayout.LayoutParams(0, dp(5f), 1f).apply { if (i < steps.size - 1) marginEnd = dp(6f) })
        }
        box.addView(bar, lp(bottom = 12))
        steps.forEachIndexed { i, (step, done) ->
            if (i == current) {
                box.addView(currentStepView(step), lp(bottom = 8))
            } else {
                box.addView(TextView(this).apply {
                    text = (if (done) "✓  " else "○  ") + getString(step.titleRes)
                    textSize = 14f
                    setTextColor(if (done) accentGreen else textMuted)
                    setPadding(dp(2f), dp(6f), dp(2f), dp(6f))
                }, lp(bottom = 4))
            }
        }
        setupBanner.addView(box)
    }

    private fun currentStepView(step: SetupStep) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(15f), dp(14f), dp(15f), dp(14f))
        background = diveFieldDrawable(d, 18f, 0x458B5CF6)
        addView(TextView(this@MainActivity).apply {
            text = getString(step.titleRes); textSize = 16f; setTextColor(textPrimary); setTypeface(typeface, Typeface.BOLD)
        }, lp(bottom = 4))
        when (step) {
            SetupStep.TEST -> {
                addView(setupDetail(getString(R.string.test_note)), lp(bottom = 10))
                val target = Button(this@MainActivity).apply {
                    text = getString(R.string.test_target); isAllCaps = false; textSize = 14.5f
                    setTextColor(accentBlueDeep); setTypeface(typeface, Typeface.BOLD); gravity = Gravity.CENTER
                    background = diveQuietPill(d, 16f)
                    setPadding(dp(16f), dp(13f), dp(16f), dp(13f))
                }
                var touchedAt: Long? = null
                target.setOnClickListener { touchedAt = android.os.SystemClock.uptimeMillis() }
                addView(target)
                val run = pillButton(getString(R.string.test_title), accentBlue) {}
                run.setOnClickListener {
                    val svc = AgentService.instance ?: return@setOnClickListener
                    val rect = android.graphics.Rect()
                    if (!hasWindowFocus() || !target.getGlobalVisibleRect(rect) ||
                        rect.height() != target.height || rect.width() != target.width) {
                        Toast.makeText(this@MainActivity, R.string.test_visible, Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                    val origin = IntArray(2).also { target.getLocationOnScreen(it) }
                    val x = origin[0] + target.width / 2f
                    val y = origin[1] + target.height / 2f
                    run.isEnabled = false
                    touchedAt = null
                    val began = android.os.SystemClock.uptimeMillis()
                    scope.launch {
                        val sent = kotlinx.coroutines.withTimeoutOrNull(2500L) {
                            svc.executor.testTap(x, y)
                        } == true
                        kotlinx.coroutines.delay(200)
                        val stable = target.isAttachedToWindow && hasWindowFocus() &&
                            origin.contentEquals(IntArray(2).also { target.getLocationOnScreen(it) })
                        val elapsed = (touchedAt ?: android.os.SystemClock.uptimeMillis()) - began
                        val ok = sent && touchedAt != null && elapsed in 0..2500 && stable && svc === AgentService.instance
                        L.i("PhoneDive", "PD_METRIC test_tap_ms=$elapsed ok=${if (ok) 1 else 0}")
                        Toast.makeText(this@MainActivity, if (ok) R.string.test_passed else R.string.test_uncertain, Toast.LENGTH_LONG).show()
                        run.isEnabled = true
                        if (ok) {
                            prefs.verifiedTapMs = elapsed
                            prefs.tapChecked = true
                            repeatTap = false
                            refresh()
                        }
                    }
                }
                addView(run, lp(top = 8))
                addView(setupLink(getString(R.string.btn_not_now)) { repeatTap = false; refresh() })
            }
            SetupStep.MIC -> {
                addView(setupDetail(getString(if (micBlocked) R.string.setup_mic_blocked_desc else R.string.setup_mic_desc)), lp(bottom = 10))
                addView(pillButton(getString(if (micBlocked) R.string.btn_open_app_settings else R.string.btn_allow_mic), accentBlue) {
                    if (micBlocked) openAppInfo()
                    else requestPermissions(
                        arrayOf(Manifest.permission.RECORD_AUDIO), REQ_SETUP_MIC
                    )
                })
                addView(setupLink(getString(R.string.link_type_instead)) { prefs.micMode = "type"; refresh() }, lp(top = 6))
            }
            SetupStep.AI -> {
                addView(setupDetail(getString(R.string.setup_ai_desc)), lp(bottom = 10))
                addView(aiChoice("skydive", "ChatGPT", getString(R.string.setup_ai_chatgpt_about)) {
                    signInForSetup(R.string.skydive_opening, "skydive") { skydiveAuth.signIn(this@MainActivity) }
                }, lp(bottom = 8))
                addView(aiChoice("gemini_flash", "Google Gemini (Free)", getString(R.string.setup_ai_gemini_about), getString(R.string.setup_ai_free)) {
                    showKeyEntry = !showKeyEntry
                    refresh()
                }, lp(bottom = 8))
                if (showKeyEntry) {
                    addView(setupLink(getString(R.string.link_get_free_gemini_key)) {
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/apikey")))
                    })
                    val keyField = cleanInput(getString(R.string.hint_paste_gemini_key), "", secret = true)
                    addView(keySaveRow(keyField, getString(R.string.btn_save)) {
                        keyField.text.toString().trim().takeIf { it.isNotEmpty() }?.let { saveSetupKey(it) }
                    }, lp(top = 4, bottom = 8))
                }
                if (showMoreAi) {
                    addView(aiChoice("chatgpt", getString(R.string.setup_ai_single), getString(R.string.setup_ai_single_about)) {
                        signInForSetup(R.string.toast_opening_chatgpt, "chatgpt") { chatGptAuth.signIn(this@MainActivity) }
                    })
                } else {
                    addView(setupLink(getString(R.string.setup_ai_more)) { showMoreAi = true; refresh() })
                }
            }
            SetupStep.BLOCK -> addBlockStep()
            SetupStep.ACCESS -> {
                addView(setupDetail(getString(R.string.setup_access_desc) + samsungHint()), lp(bottom = 10))
                addView(pillButton(getString(R.string.btn_open_accessibility), accentBlue) { openAccessibilitySettings() }, lp(bottom = 12))
                addGuidePicture(if (usesVivoPictures()) R.drawable.guide_vivo_switch else R.drawable.guide_switch, R.string.setup_access_desc)
                addView(setupDetail(getString(R.string.setup_picture_note)).apply { textSize = 11.5f })
                if (RestrictedSettings.mayBlock(this@MainActivity)) {
                    addView(setupLink(getString(R.string.setup_block_again)) { prefs.restrictedStage = 0; refresh() }, lp(top = 6))
                }
            }
        }
    }

    /** A wrong key would show only later, as a failed first session. */
    private fun saveSetupKey(key: String) {
        if (checkingKey) return
        checkingKey = true
        scope.launch {
            val refused = Http.geminiRefuses(key)
            checkingKey = false
            if (refused) {
                Toast.makeText(this@MainActivity, R.string.setup_key_refused, Toast.LENGTH_LONG).show()
                return@launch
            }
            prefs.geminiKey = key
            // The user explicitly chose the free Gemini setup card; activate the Flash task planner.
            prefs.provider = "gemini_flash"
            refresh()
        }
    }

    private fun signInForSetup(openingRes: Int, provider: String, signIn: suspend () -> Unit) {
        scope.launch {
            Toast.makeText(this@MainActivity, getString(openingRes), Toast.LENGTH_SHORT).show()
            runCatching { signIn() }
                .onSuccess { prefs.provider = provider; refresh() }
                .onFailure { Toast.makeText(this@MainActivity, it.message, Toast.LENGTH_LONG).show() }
        }
    }

    /** One AI to pick. The whole row is the button. */
    private fun aiChoice(provider: String, name: String, about: String, badge: String? = null, onClick: () -> Unit) =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14f), dp(13f), dp(14f), dp(13f))
            background = rounded(bgCard, 16f, strokeSubtle)
            addView(iconView(Assistants.provider(provider).icon, accentBlue), LinearLayout.LayoutParams(dp(24f), dp(24f)).apply { marginEnd = dp(12f) })
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                addView(LinearLayout(this@MainActivity).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(TextView(this@MainActivity).apply {
                        text = name; textSize = 15f; setTextColor(textPrimary); setTypeface(typeface, Typeface.BOLD)
                    })
                    if (badge != null) addView(TextView(this@MainActivity).apply {
                        text = badge; textSize = 11f; setTextColor(accentGreen); setTypeface(typeface, Typeface.BOLD)
                        setPadding(dp(8f), dp(2f), dp(8f), dp(2f))
                        background = rounded((accentGreen and 0xFFFFFF) or 0x24000000, 999f)
                    }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8f) })
                })
                addView(TextView(this@MainActivity).apply { text = about; textSize = 12.5f; setTextColor(textMuted) }, lp(top = 2))
            }, LinearLayout.LayoutParams(0, -2, 1f))
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }

    private fun samsungHint() =
        if (AccessGuide.current().isSamsung) "\n\n" + getString(R.string.setup_samsung_hint) else ""

    /**
     * Android restricts the Accessibility switch of an app from a website. App info shows the menu that removes the
     * restriction only after the user has tapped the restricted switch once, so the tap comes first. When the user
     * comes back from that tap, [continueRestriction] opens App info.
     */
    private fun LinearLayout.addBlockStep() {
        addView(setupDetail(getString(R.string.setup_block_desc)), lp(bottom = 10))
        addView(TextView(this@MainActivity).apply {
            text = getString(R.string.setup_block_steps, RestrictedSettings.menuLabel(this@MainActivity))
            textSize = 14.5f; setLineSpacing(dp(4f).toFloat(), 1f); setTextColor(textPrimary)
        }, lp(bottom = 12))
        addView(pillButton(getString(R.string.setup_step_block), accentBlue) {
            prefs.restrictedStage = 1
            Toast.makeText(this@MainActivity, R.string.setup_block_toast_tap, Toast.LENGTH_LONG).show()
            openAccessibilitySettings()
        }, lp(bottom = 12))
        val vivo = usesVivoPictures()
        addGuidePicture(if (vivo) R.drawable.guide_vivo_tap else R.drawable.guide_block_tap, R.string.setup_block_toast_tap)
        addGuidePicture(if (vivo) R.drawable.guide_vivo_allow else R.drawable.guide_block_allow, R.string.setup_step_block)
        addView(setupDetail(getString(R.string.setup_picture_note)).apply { textSize = 11.5f })
        addView(setupLink(getString(R.string.setup_block_skip_tap)) { openRestrictionMenu() }, lp(top = 6))
    }

    private fun continueRestriction() {
        if (prefs.restrictedStage == 1 && AgentService.instance == null) openRestrictionMenu()
    }

    private fun openRestrictionMenu() {
        prefs.restrictedStage = 2
        Toast.makeText(this, getString(R.string.setup_block_toast_menu, RestrictedSettings.menuLabel(this)), Toast.LENGTH_LONG).show()
        openAppInfo()
    }

    /** The vivo pictures are in English. */
    private fun usesVivoPictures() =
        android.os.Build.MANUFACTURER.equals("vivo", ignoreCase = true) && prefs.appLanguage == Strings.LANG_EN

    /** A marked screenshot of the Settings screen that the user sees next. */
    private fun LinearLayout.addGuidePicture(picture: Int, description: Int) {
        addView(ImageView(this@MainActivity).apply {
            setImageResource(picture)
            adjustViewBounds = true
            contentDescription = getString(description)
            background = rounded(Color.WHITE, 14f)
            foreground = rounded(Color.TRANSPARENT, 14f, strokeSubtle)
            clipToOutline = true
        }, lp(bottom = 8))
    }

    /** Asks GitHub for the newest version at most twice a day, or at once when the user asks. */
    private fun checkForUpdate(asked: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!asked && now - prefs.updateCheckedAt < Updates.CHECK_EVERY_MS) return
        scope.launch {
            val latest = Updates.latest()
            if (latest != null) {
                prefs.updateCheckedAt = now
                prefs.latestVersion = latest
                if (asked) prefs.laterVersion = ""
                renderUpdateCard()
            }
            if (asked) Toast.makeText(this@MainActivity, getString(when {
                latest == null -> R.string.update_no_answer
                Updates.isNewer(latest, BuildConfig.VERSION_NAME) -> R.string.update_title
                else -> R.string.update_none
            }, latest), Toast.LENGTH_LONG).show()
        }
    }

    private fun renderUpdateCard() {
        updateBox.removeAllViews()
        val latest = prefs.latestVersion
        val show = Updates.isNewer(latest, BuildConfig.VERSION_NAME) && prefs.laterVersion != latest &&
            AgentService.instance?.sessionOn != true
        updateBox.visibility = if (show) View.VISIBLE else View.GONE
        if (!show) return
        updateBox.addView(card().apply {
            addView(TextView(this@MainActivity).apply {
                text = getString(R.string.update_title, latest); textSize = 16f
                setTextColor(textPrimary); setTypeface(typeface, Typeface.BOLD)
            }, lp(bottom = 4))
            addView(setupDetail(getString(R.string.update_desc)), lp(bottom = 10))
            addView(pillButton(getString(R.string.update_button), accentBlue) {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Updates.APK_URL)))
            })
            addView(setupLink(getString(R.string.btn_not_now)) { prefs.laterVersion = latest; renderUpdateCard() }, lp(top = 6))
        }, lp(bottom = 14))
    }

    private fun batteryTipCard() = card().apply {
        addView(TextView(this@MainActivity).apply {
            text = getString(R.string.battery_tip_title); textSize = 15f
            setTextColor(textPrimary); setTypeface(typeface, Typeface.BOLD)
        }, lp(bottom = 4))
        addView(setupDetail(getString(R.string.battery_tip_desc)), lp(bottom = 10))
        addView(pillButton(getString(R.string.btn_allow), accentBlue) { requestUnrestrictedBattery() })
        addView(setupLink(getString(R.string.btn_not_now)) { prefs.dismissedBatteryTip = true; refresh() }, lp(top = 6))
    }

    private fun setupDetail(s: String) = TextView(this).apply {
        text = s; textSize = 13.5f; setTextColor(textMuted); setLineSpacing(dp(2f).toFloat(), 1f)
    }

    private fun setupLink(s: String, onClick: () -> Unit) = TextView(this).apply {
        text = s; textSize = 13.5f; gravity = Gravity.CENTER
        setTypeface(typeface, Typeface.BOLD); setTextColor(accentBlueDeep)
        setPadding(dp(8f), dp(9f), dp(8f), dp(9f))
        setOnClickListener { onClick() }
    }

    private fun renderShortcutTip(access: Boolean, mic: Boolean) {
        shortcutTipBox.removeAllViews()
        val batteryCardShows = !isBatteryUnrestricted() && !prefs.dismissedBatteryTip
        if (!access || !mic || !prefs.hasActiveCredentials || prefs.dismissedShortcutTip || batteryCardShows) {
            shortcutTipBox.visibility = View.GONE
            return
        }
        shortcutTipBox.visibility = View.VISIBLE
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        row.addView(TextView(this).apply {
            text = getString(R.string.tile_tip)
            textSize = 13.5f
            gravity = Gravity.CENTER_VERTICAL
            minHeight = dp(44f)
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(accentBlueDeep)
            setPadding(dp(8f), 0, dp(4f), 0)
            setOnClickListener { addQuickSettingsTile() }
        })
        row.addView(iconView(R.drawable.ic_close, textHint).apply {
            contentDescription = getString(R.string.btn_not_now)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            setPadding(dp(14f), dp(14f), dp(14f), dp(14f))
            setOnClickListener { prefs.dismissedShortcutTip = true; refresh() }
        }, LinearLayout.LayoutParams(dp(44f), dp(44f)))
        shortcutTipBox.addView(row, lp(top = 6))
    }

    /** Android asks the user, then adds the tile. The tip goes away when the tile is there. */
    private fun addQuickSettingsTile() {
        if (Build.VERSION.SDK_INT < 33) {
            Toast.makeText(this, R.string.shortcut_tip_desc, Toast.LENGTH_LONG).show()
            return
        }
        val bar = getSystemService(StatusBarManager::class.java) ?: return
        bar.requestAddTileService(
            ComponentName(this, StartTile::class.java),
            getString(R.string.app_name),
            Icon.createWithResource(this, R.drawable.ic_mic),
            mainExecutor,
        ) { result ->
            if (result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED ||
                result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED) {
                prefs.dismissedShortcutTip = true
                refresh()
            } else if (result >= StatusBarManager.TILE_ADD_REQUEST_ERROR_MISMATCHED_PACKAGE) {
                Toast.makeText(this, R.string.shortcut_tip_desc, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun showHelpDialog() {
        AlertDialog.Builder(this, dialogTheme).setTitle(R.string.setup_help).setMessage(R.string.setup_help_body)
            .setPositiveButton(R.string.btn_open_app_settings) { _, _ -> openAppInfo() }
            .setNeutralButton(R.string.help_preview) { _, _ ->
                val report = "PhoneDive " + BuildConfig.VERSION_NAME + " · Android API " + android.os.Build.VERSION.SDK_INT +
                    "\nControls: " + (AgentService.instance != null) +
                    "\nMicrophone permission: " + (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) +
                    "\nType only: " + (prefs.micMode == "type") + "\nTap verified: " + prefs.tapChecked +
                    (AgentService.lastFault?.let { "\nLast code: ${it.label}" } ?: "") +
                    if (prefs.verifiedTapMs >= 0) "\nPD_METRIC test_tap_ms=" + prefs.verifiedTapMs + " ok=1" else ""
                AlertDialog.Builder(this, dialogTheme).setTitle(R.string.help_preview).setMessage(report)
                    .setPositiveButton(R.string.help_copy) { _, _ ->
                        getSystemService(android.content.ClipboardManager::class.java)
                            .setPrimaryClip(android.content.ClipData.newPlainText("PhoneDive", report))
                    }.setNegativeButton(android.R.string.cancel, null).show()
            }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    /** One row of requests to tap. The practice task comes first until the user tried it. */
    private fun renderSuggestions() {
        suggestionRow.removeAllViews()
        if (!prefs.finishedPractice) {
            val label = getString(if (practiceStarted) R.string.practice_next else R.string.practice_first)
            suggestionRow.addView(suggestion(label, R.drawable.ic_calculate) {
                if (practiceStarted) prefs.finishedPractice = true else practiceStarted = true
            })
        }
        suggestionRow.addView(suggestion(getString(R.string.starter_read_screen), R.drawable.ic_chat))
        suggestionRow.addView(suggestion(getString(R.string.starter_timer), R.drawable.ic_calculate))
        suggestionRow.addView(suggestion(getString(R.string.starter_open_camera), R.drawable.ic_camera))
        suggestionRow.addView(suggestion(getString(R.string.starter_find_file), R.drawable.ic_folder))
    }

    private fun suggestion(prompt: String, icon: Int, onSent: () -> Unit = {}) = chip(prompt, icon, menu = false) {
        AgentService.instance?.let { svc ->
            onSent()
            submitRequest(svc, prompt)
            renderSuggestions()
        } ?: openAccessibilitySettings()
    }.apply { layoutParams = LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8f) } }

    // ---- Home chips: the current choice is also the control for it ----

    private fun chip(label: String, icon: Int, menu: Boolean = true, primary: Boolean = false, onClick: (View) -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(if (primary) 46f else 42f)
        setPaddingRelative(dp(if (primary) 16f else 13f), 0, dp(if (menu) 9f else 15f), 0)
        background = diveCardDrawable(d, 999f, Color.WHITE, if (primary) Color.WHITE else bgCard)
        applySkyElevation(if (primary) 5f else 2f, 0x26200D40)
        val iconSize = dp(if (primary) 20f else 17f)
        addView(iconView(icon, if (primary) accentBlueDeep else textMuted), LinearLayout.LayoutParams(iconSize, iconSize).apply { marginEnd = dp(8f) })
        contentDescription = label
        addView(TextView(this@MainActivity).apply {
            text = label
            textSize = if (primary) 15.5f else 13.5f
            maxLines = 1
            maxWidth = dp(if (primary) 220f else if (menu) 104f else 190f)
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(textPrimary)
            setTypeface(typeface, Typeface.BOLD)
        })
        if (menu) addView(iconView(R.drawable.ic_expand, textMuted), LinearLayout.LayoutParams(dp(18f), dp(18f)).apply { marginStart = dp(2f) })
        setOnClickListener {
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            onClick(this)
        }
    }

    private fun renderHeroChips() {
        heroChips.removeAllViews()
        val assistant = Assistants.provider(prefs.provider)
        heroChips.addView(chip(Assistants.currentName(prefs), assistant.icon, primary = true) { showModelSheet() },
            LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = dp(10f) })

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            clipChildren = false
            clipToPadding = false
        }
        val modes = listOf(
            Triple("live", R.string.mic_live_full, R.string.mic_live_about) to R.drawable.ic_mic,
            Triple("smart", R.string.mic_smart_name, R.string.mic_smart_about) to R.drawable.ic_tap,
            Triple("type", R.string.mic_type_full, R.string.mic_type_about) to R.drawable.ic_keyboard,
        )
        val (mode, modeIcon) = modes.firstOrNull { it.first.first == prefs.micMode } ?: modes.first()
        row.addView(chip(getString(mode.second), modeIcon) { anchor ->
            showChoices(anchor, modes.map { (m, icon) ->
                Choice(getString(m.second), getString(m.third), icon, m.first == prefs.micMode) {
                    prefs.micMode = m.first
                    AgentService.instance?.applySettings()
                    refresh()
                }
            })
        }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8f) })

        val autoLabel = getString(R.string.lang_auto)
        row.addView(chip(VoiceLanguages.displayName(prefs.languageMode, autoLabel), R.drawable.ic_language) { anchor ->
            val current = prefs.languageMode
            showChoices(anchor, VoiceLanguages.presets.map { opt ->
                Choice(if (opt.code == VoiceLanguages.AUTO_CODE) autoLabel else opt.nativeName, selected = opt.code == current) {
                    prefs.languageMode = opt.code
                    AgentService.instance?.applySettings()
                    refresh()
                }
            } + Choice(getString(R.string.option_other_language), selected = VoiceLanguages.presets.none { it.code == current }) { askCustomVoiceLanguage() })
        }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8f) })

        val yolo = prefs.yoloMode
        row.addView(chip(getString(if (yolo) R.string.badge_yolo else R.string.confirm_ask), if (yolo) R.drawable.ic_bolt else R.drawable.ic_shield) { anchor ->
            fun set(on: Boolean) {
                prefs.yoloMode = on
                AgentService.instance?.applySettings()
                refresh()
            }
            showChoices(anchor, listOf(
                Choice(getString(R.string.confirm_ask), getString(R.string.confirm_ask_about), R.drawable.ic_shield, !yolo) { set(false) },
                Choice(getString(R.string.badge_yolo), getString(R.string.confirm_yolo_about), R.drawable.ic_bolt, yolo) { set(true) },
            ))
        })
        heroChips.addView(row)
    }

    private fun showModelSheet() {
        ModelSheet(
            this, prefs, scope, chatGptAuth, skydiveAuth,
            onChanged = { refresh() },
            onAllOpenRouterModels = { showOpenRouterModelPicker(isBackup = false) },
            onMoreSettings = { setSettingsVisible(true) },
        ).show()
    }

    private fun renderFaultCard() {
        faultCardBox.removeAllViews()
        val fault = AgentService.lastFault
        if (fault == null) {
            faultCardBox.visibility = View.GONE
            return
        }
        faultCardBox.visibility = View.VISIBLE
        val cardBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16f), dp(14f), dp(16f), dp(14f))
            background = diveCardDrawable(d, 22f, 0x66D93F41, 0xEEFFFFFF.toInt())
            applySkyElevation(4f, 0x33D93F41)
        }
        val titleRes = when (fault.code) {
            60 -> R.string.fault_pd60_title
            61 -> R.string.fault_pd61_title
            62 -> R.string.fault_pd62_title
            63 -> R.string.fault_pd63_title
            65 -> R.string.fault_pd65_title
            else -> R.string.fault_pd64_title
        }
        val stepsRes = when (fault.code) {
            60 -> R.string.fault_pd60_steps
            61 -> R.string.fault_pd61_steps
            62 -> R.string.fault_pd62_steps
            63 -> R.string.fault_pd63_steps
            65 -> R.string.fault_pd65_steps
            else -> R.string.fault_pd64_steps
        }
        val headerRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        headerRow.addView(TextView(this).apply {
            text = getString(titleRes, fault.provider)
            textSize = 13.5f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(textPrimary)
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        })
        headerRow.addView(TextView(this).apply {
            text = "✕"
            textSize = 13f
            setTextColor(textMuted)
            setPadding(dp(8f), dp(2f), dp(2f), dp(2f))
            setOnClickListener { AgentService.clearFault(); refresh() }
        })
        cardBox.addView(headerRow, lp(bottom = 4))
        cardBox.addView(TextView(this).apply {
            text = fault.detail
            textSize = 12f
            setTextColor(textPrimary)
        }, lp(bottom = 4))
        cardBox.addView(mutedText(getString(stepsRes)), lp(bottom = 10))
        val btnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val (actionText, actionClick) = when (fault.fix) {
            SessionFault.Fix.SWITCH_ASSISTANT -> getString(R.string.fault_action_switch_assistant) to {
                AgentService.clearFault()
                refresh()
                showModelSheet()
            }
            SessionFault.Fix.TYPE_ONLY -> getString(R.string.link_type_instead) to {
                prefs.micMode = "type"
                AgentService.clearFault()
                AgentService.instance?.applySettings()
                refresh()
            }
            SessionFault.Fix.CHECK_CONTROLS -> getString(R.string.btn_enable_controls) to {
                AgentService.clearFault()
                openAccessibilitySettings()
            }
            SessionFault.Fix.RETRY -> getString(R.string.fault_action_try_again) to {
                AgentService.clearFault()
                handleStartOrStopTap()
            }
        }
        btnRow.addView(TextView(this).apply {
            text = actionText
            textSize = 12.5f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.WHITE)
            setPadding(dp(14f), dp(8f), dp(14f), dp(8f))
            background = diveGradientPill(d, DivePalette.SKY_START, DivePalette.SKY_DEEP)
            setOnClickListener { actionClick() }
        })
        cardBox.addView(btnRow)
        faultCardBox.addView(cardBox)
    }

    // ---- Contextual Provider Selector (Shows ONLY selected provider's settings!) ----

    private fun renderProviders() {
        providerChips.removeAllViews()
        val items = listOf(
            Triple("skydive", "Skydive", getString(if (prefs.skydiveSignedIn) R.string.provider_tag_connected else R.string.provider_tag_skydive_webrtc)),
            Triple("gemini_live", "Gemini Live", getString(R.string.provider_tag_free_voice_vision)),
            Triple("openai_realtime", "OpenAI Realtime", getString(if (prefs.openaiKey != null) R.string.provider_tag_voice_vision else R.string.provider_tag_api_key)),
            Triple("openrouter", "OpenRouter", getString(if (prefs.openrouterKey != null) R.string.provider_tag_ready else R.string.provider_tag_100_models)),
            Triple("chatgpt", "ChatGPT", getString(if (prefs.chatGptSignedIn) R.string.provider_tag_connected else R.string.provider_tag_your_plan)),
            Triple("deepseek", "DeepSeek Flash", getString(if (prefs.deepseekKey != null) R.string.provider_tag_ready else R.string.provider_tag_api_key)),
            Triple("groq", "Groq Fast", getString(if (prefs.groqKey != null) R.string.provider_tag_ready else R.string.provider_tag_api_key)),
            Triple("gemini_flash", "Gemini 3.8 Flash", getString(R.string.provider_tag_free_api)),
            Triple("claude", "Claude", getString(R.string.provider_tag_local_bridge)),
        )
        for ((id, title, tag) in items) {
            val active = prefs.provider == id
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12f), dp(11f), dp(12f), dp(11f))
                background = rounded(
                    if (active) 0x1D8B5CF6 else Color.TRANSPARENT,
                    14f,
                    if (active) 0x668B5CF6 else 0
                )
                setOnClickListener {
                    prefs.provider = id
                    if ((id == "skydive" || id == "gemini_live" || id == "openai_realtime") && prefs.micMode == "smart") {
                        prefs.micMode = "live"
                    }
                    AgentService.instance?.applySettings()
                    refresh()
                }
            }
            val dot = View(this).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(if (active) accentBlue else 0x33200D40)
                }
            }
            row.addView(dot, LinearLayout.LayoutParams(dp(9f), dp(9f)).apply { marginEnd = dp(10f) })
            row.addView(TextView(this).apply {
                text = title
                textAlignment = View.TEXT_ALIGNMENT_VIEW_START // a Latin name in an Arabic row
                textSize = 14.5f
                setTextColor(textPrimary)
                setTypeface(typeface, if (active) Typeface.BOLD else Typeface.NORMAL)
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            })
            row.addView(TextView(this).apply {
                text = tag
                textSize = 12f
                setTypeface(typeface, if (active) Typeface.BOLD else Typeface.NORMAL)
                setTextColor(if (active) accentBlueDeep else textMuted)
            })
            providerChips.addView(row, lp(bottom = 1))
            val about = when (id) {
                "skydive" -> R.string.about_skydive
                "gemini_live" -> R.string.about_gemini_live
                "openai_realtime" -> R.string.about_openai_realtime
                "chatgpt" -> R.string.about_chatgpt
                "gemini_flash" -> R.string.about_gemini_flash
                "deepseek" -> R.string.about_deepseek
                "groq" -> R.string.about_groq
                "openrouter" -> R.string.about_openrouter
                else -> R.string.about_claude
            }
            providerChips.addView(mutedText(getString(about)), lp(bottom = 7))
        }

        // Contextual config panel for ONLY the chosen provider.
        providerConfig.removeAllViews()
        providerConfig.addView(divider(), lp(bottom = 10))
        when (prefs.provider) {
            "skydive" -> {
                val btnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                val signBtn = pillButton(
                    getString(if (prefs.skydiveSignedIn) R.string.skydive_reconnect else R.string.skydive_sign_in),
                    accentGreen,
                ) {
                    scope.launch {
                        Toast.makeText(this@MainActivity, getString(R.string.skydive_opening), Toast.LENGTH_SHORT).show()
                        runCatching { skydiveAuth.signIn(this@MainActivity) }
                            .onSuccess {
                                Toast.makeText(this@MainActivity, getString(R.string.skydive_signed_in), Toast.LENGTH_SHORT).show()
                                AgentService.instance?.applySettings()
                                refresh()
                            }
                            .onFailure { Toast.makeText(this@MainActivity, it.message, Toast.LENGTH_LONG).show() }
                    }
                }
                btnRow.addView(signBtn, LinearLayout.LayoutParams(0, -2, 1f))
                if (prefs.skydiveSignedIn) {
                    btnRow.addView(pillButton(getString(R.string.btn_sign_out), accentRed) {
                        skydiveAuth.signOut()
                        AgentService.instance?.applySettings()
                        refresh()
                    }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8f) })
                }
                providerConfig.addView(btnRow, lp(bottom = 8))
                providerConfig.addView(mutedText(getString(R.string.skydive_note)))
            }
            "openai_realtime" -> {
                val models = listOf("gpt-realtime-2.1", "gpt-realtime-2.1-mini", "gpt-realtime-2")
                val bar = segmentedContainer()
                (models + prefs.openaiRealtimeModel).distinct().forEach { m ->
                    bar.addView(segmentBtn(m.removePrefix("gpt-"), prefs.openaiRealtimeModel == m) {
                        prefs.openaiRealtimeModel = m
                        AgentService.instance?.applySettings()
                        refresh()
                    })
                }
                providerConfig.addView(bar, lp(bottom = 6))
                providerConfig.addView(mutedText(getString(R.string.openai_rt_desc)), lp(bottom = 10))
                val key = cleanInput(getString(if (prefs.openaiKey != null) R.string.hint_key_saved_update else R.string.hint_openai_key), "", secret = true)
                providerConfig.addView(keySaveRow(key, getString(R.string.btn_save)) {
                    key.text.toString().trim().takeIf { it.isNotEmpty() }?.let {
                        prefs.openaiKey = it; key.setText(""); key.hint = getString(R.string.hint_key_saved)
                        AgentService.instance?.applySettings()
                        Toast.makeText(this, getString(R.string.toast_openai_key_saved), Toast.LENGTH_SHORT).show()
                        renderProviders()
                    }
                })
            }
            "openrouter" -> {
                val savedKey = prefs.openrouterKey
                val hint = if (!savedKey.isNullOrBlank()) {
                    getString(R.string.hint_key_saved_last4_fmt, savedKey.takeLast(4))
                } else {
                    getString(R.string.hint_openrouter_key)
                }
                val keyField = cleanInput(hint, "", secret = true)
                providerConfig.addView(keySaveRow(keyField, getString(R.string.btn_save)) {
                    keyField.text.toString().trim().takeIf { it.isNotEmpty() }?.let {
                        prefs.openrouterKey = it
                        keyField.setText("")
                        AgentService.instance?.applySettings()
                        Toast.makeText(this, getString(R.string.toast_openrouter_key_saved), Toast.LENGTH_SHORT).show()
                        renderProviders()
                    }
                }, lp(bottom = 6))
                val keyActions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                keyActions.addView(TextView(this).apply {
                    text = getString(R.string.link_get_openrouter_key)
                    textSize = 12.5f
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(accentBlueDeep)
                    setPadding(0, dp(4f), dp(12f), dp(6f))
                    layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                    setOnClickListener { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://openrouter.ai/keys"))) }
                })
                if (!savedKey.isNullOrBlank()) {
                    keyActions.addView(TextView(this).apply {
                        text = getString(R.string.btn_remove)
                        textSize = 12.5f
                        setTypeface(typeface, Typeface.BOLD)
                        setTextColor(accentRed)
                        setPadding(dp(8f), dp(4f), 0, dp(6f))
                        setOnClickListener {
                            prefs.openrouterKey = null
                            Toast.makeText(this@MainActivity, getString(R.string.toast_key_removed), Toast.LENGTH_SHORT).show()
                            renderProviders()
                        }
                    })
                }
                providerConfig.addView(keyActions, lp(bottom = 6))
                addOpenRouterModelPickers()
                addThinkingPicker()
            }
            "chatgpt" -> {
                val btn = pillButton(
                    getString(if (prefs.chatGptSignedIn) R.string.btn_sign_out else R.string.btn_signin_chatgpt),
                    if (prefs.chatGptSignedIn) 0xFF3A2B55.toInt() else 0xFF10A37F.toInt()
                ) {
                    if (prefs.chatGptSignedIn) {
                        scope.launch { chatGptAuth.signOut(); refresh() }
                    } else {
                        scope.launch {
                            Toast.makeText(this@MainActivity, getString(R.string.toast_opening_chatgpt), Toast.LENGTH_SHORT).show()
                            runCatching { chatGptAuth.signIn(this@MainActivity) }
                                .onSuccess { refresh() }
                                .onFailure { Toast.makeText(this@MainActivity, it.message, Toast.LENGTH_LONG).show() }
                        }
                    }
                }
                providerConfig.addView(btn, lp(bottom = 8))
                addChatGptModelPickers()
                addThinkingPicker()
                providerConfig.addView(mutedText(getString(R.string.skydive_desktop)).apply {
                    setOnClickListener {
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://help.openai.com/en/articles/20001745-using-skydive-on-mac-and-windows")))
                    }
                })
            }
            "gemini_live", "gemini_flash" -> {
                if (prefs.provider == "gemini_live") {
                    val bar = segmentedContainer()
                    GeminiLiveModels.options.forEach { model ->
                        bar.addView(segmentBtn(model.label, prefs.geminiLiveModel == model.id) {
                            prefs.geminiLiveModel = model.id
                            AgentService.instance?.applySettings()
                            refresh()
                        })
                    }
                    providerConfig.addView(bar, lp(bottom = 6))
                    providerConfig.addView(mutedText(GeminiLiveModels.description(prefs.geminiLiveModel)), lp(bottom = 8))
                }
                val key = cleanInput(getString(if (prefs.geminiKey != null) R.string.hint_key_saved_update else R.string.hint_gemini_key), "", secret = true)
                providerConfig.addView(keySaveRow(key, getString(R.string.btn_save)) {
                    key.text.toString().trim().takeIf { it.isNotEmpty() }?.let {
                        prefs.geminiKey = it; key.setText(""); key.hint = getString(R.string.hint_key_saved)
                        Toast.makeText(this, getString(R.string.toast_gemini_key_saved), Toast.LENGTH_SHORT).show()
                    }
                })
                if (prefs.provider == "gemini_flash") addThinkingPicker()
            }
            "deepseek" -> {
                val key = cleanInput(getString(if (prefs.deepseekKey != null) R.string.hint_key_saved_update else R.string.hint_deepseek_key), "", secret = true)
                providerConfig.addView(keySaveRow(key, getString(R.string.btn_save)) {
                    key.text.toString().trim().takeIf { it.isNotEmpty() }?.let {
                        prefs.deepseekKey = it; key.setText(""); key.hint = getString(R.string.hint_key_saved)
                        Toast.makeText(this, getString(R.string.toast_deepseek_key_saved), Toast.LENGTH_SHORT).show()
                    }
                })
                addThinkingPicker()
            }
            "groq" -> {
                val savedKey = prefs.groqKey
                val keyField = cleanInput(
                    if (!savedKey.isNullOrBlank()) "Groq key saved · paste to replace" else getString(R.string.hint_groq_key),
                    "", secret = true
                )
                val modelField = cleanInput(getString(R.string.hint_groq_model), prefs.groqModel)
                providerConfig.addView(keySaveRow(keyField, getString(R.string.btn_save)) {
                    keyField.text.toString().trim().takeIf { it.isNotEmpty() }?.let {
                        prefs.groqKey = it
                        keyField.setText("")
                        AgentService.instance?.applySettings()
                        Toast.makeText(this, "Groq API key saved securely", Toast.LENGTH_SHORT).show()
                    }
                }, lp(bottom = 6))
                providerConfig.addView(keySaveRow(modelField, getString(R.string.btn_save)) {
                    val modelId = modelField.text.toString().trim()
                    if (modelId.isNotBlank() && modelId.contains('/')) {
                        prefs.groqModel = modelId
                        AgentService.instance?.applySettings()
                        Toast.makeText(this, getString(R.string.toast_saved), Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(this, "Enter a Groq model ID such as openai/gpt-oss-120b", Toast.LENGTH_LONG).show()
                    }
                }, lp(bottom = 8))
                providerConfig.addView(mutedText("Groq provides fast text reasoning. It does not replace Gemini Live voice or camera vision."))
                addThinkingPicker()
            }
            "claude" -> {
                val m = cleanInput(getString(R.string.hint_claude_model), prefs.claudeModel)
                val e = cleanInput(getString(R.string.hint_claude_effort), prefs.claudeEffort)
                val u = cleanInput(getString(R.string.hint_bridge_url), prefs.bridgeUrl)
                providerConfig.addView(m, lp(bottom = 6))
                providerConfig.addView(e, lp(bottom = 6))
                providerConfig.addView(keySaveRow(u, getString(R.string.btn_save)) {
                    prefs.claudeModel = m.text.toString().trim().ifEmpty { "sonnet" }
                    prefs.claudeEffort = e.text.toString().trim().ifEmpty { "low" }
                    prefs.bridgeUrl = u.text.toString().trim().ifEmpty { "http://127.0.0.1:8765" }
                    Toast.makeText(this, getString(R.string.toast_saved), Toast.LENGTH_SHORT).show()
                })
            }
        }
        // Global Automatic Backup Failover selector (for all turn-based providers)
        if (prefs.provider != "skydive" && prefs.provider != "gemini_live" && prefs.provider != "openai_realtime") {
            addBackupProviderPicker()
        }
        addLocalBrainControls()
    }

    // ---- Segmented Voice & TTS Controls ----

    private fun renderVoiceControls() {
        responseStyleBar.removeAllViews()
        listOf(
            "natural" to R.string.style_natural,
            "direct" to R.string.style_direct,
            "professional" to R.string.style_professional,
        ).forEach { (id, labelRes) ->
            responseStyleBar.addView(segmentBtn(getString(labelRes), prefs.responseStyle == id) {
                prefs.responseStyle = id
                AgentService.instance?.applySettings()
                renderVoiceControls()
            })
        }
        responseStyleHint.text = getString(when (prefs.responseStyle) {
            "direct" -> R.string.hint_style_direct
            "professional" -> R.string.hint_style_professional
            else -> R.string.hint_style_natural
        })

        responseLengthBar.removeAllViews()
        listOf(
            "brief" to R.string.length_brief,
            "balanced" to R.string.length_balanced,
            "detailed" to R.string.length_detailed,
        ).forEach { (id, labelRes) ->
            responseLengthBar.addView(segmentBtn(getString(labelRes), prefs.responseLength == id) {
                prefs.responseLength = id
                AgentService.instance?.applySettings()
                renderVoiceControls()
            })
        }
        responseLengthHint.text = getString(when (prefs.responseLength) {
            "brief" -> R.string.hint_length_brief
            "detailed" -> R.string.hint_length_detailed
            else -> R.string.hint_length_balanced
        })

        voiceSpeedBar.removeAllViews()
        val speedChoices = listOf(0.9f, 1.0f, 1.1f, 1.2f, 1.3f, 1.4f, 1.5f)
        speedChoices.forEach { speed ->
            voiceSpeedBar.addView(segmentBtn(
                String.format(Locale.US, "%.1fx", speed),
                kotlin.math.abs(prefs.voiceSpeed - speed) < 0.025f
            ) {
                prefs.voiceSpeed = speed
                AgentService.instance?.voice?.tts?.applyVoiceSettings()
                renderVoiceControls()
            })
        }
        voiceSpeedHint.text = getString(R.string.hint_voice_speed)

        micBar.removeAllViews()
        micBar.addView(segmentBtn(getString(R.string.mic_live), true) {
            prefs.micMode = "live"
            prefs.dictationModeEnabled = false
            AgentService.instance?.applySettings()
            refresh()
        })
        micHint.text = getString(if (prefs.micMode == "live") R.string.mic_hint_live else R.string.mic_hint_smart)

        busyBar.removeAllViews()
        listOf("steer" to getString(R.string.busy_steer), "queue" to getString(R.string.busy_queue)).forEach { (id, label) ->
            busyBar.addView(segmentBtn(label, prefs.whileBusy == id) {
                prefs.whileBusy = id
                renderVoiceControls()
            })
        }
        busyHint.text = getString(if (prefs.whileBusy == "queue") R.string.busy_queue_hint else R.string.busy_steer_hint)

        langBar.removeAllViews()
        val autoLabel = getString(R.string.lang_auto)
        val currentLangCode = prefs.languageMode
        val currentLangDisplay = VoiceLanguages.displayName(currentLangCode, autoLabel)
        langBar.addView(pickerField(currentLangDisplay) {
            val presets = VoiceLanguages.presets
            val labels = presets.map { opt ->
                when {
                    opt.code == VoiceLanguages.AUTO_CODE -> autoLabel
                    opt.nativeName.equals(opt.englishName, ignoreCase = true) -> opt.nativeName
                    else -> "${opt.nativeName} (${opt.englishName})"
                }
            } + getString(R.string.option_other_language)
            val checked = presets.indexOfFirst { it.code == currentLangCode }
            AlertDialog.Builder(this, dialogTheme)
                .setTitle(getString(R.string.dialog_voice_language_title))
                .setSingleChoiceItems(labels.toTypedArray(), checked) { d, which ->
                    d.dismiss()
                    if (which < presets.size) {
                        prefs.languageMode = presets[which].code
                        AgentService.instance?.applySettings()
                        refresh()
                    } else {
                        askCustomVoiceLanguage()
                    }
                }
                .setNegativeButton(getString(R.string.btn_cancel), null)
                .show()
        })
        langHint.text = if (currentLangCode == VoiceLanguages.AUTO_CODE) {
            getString(R.string.lang_hint_auto)
        } else {
            getString(R.string.lang_hint_locked_fmt, currentLangDisplay)
        }

        pauseBar.removeAllViews()
        val pauses = listOf(200, 300, 350, 450, 600, 800, 1200, 1800, 2500)
        (pauses + prefs.pauseMs).distinct().sorted().forEach { ms ->
            pauseBar.addView(segmentBtn(getString(R.string.pause_seconds_fmt, ms / 1000f), prefs.pauseMs == ms) {
                prefs.pauseMs = ms
                renderVoiceControls()
            })
        }
        pauseHint.text = getString(when {
            prefs.geminiKey.isNullOrBlank() -> R.string.pause_hint_no_key
            AgentService.instance?.voice?.engineName == "android" -> R.string.pause_hint_android_fallback
            else -> R.string.pause_hint_gemini
        })

        ttsBar.removeAllViews()
        buildList {
            add("off" to getString(R.string.tts_off))
            add("gemini_tts" to getString(R.string.tts_gemini))
            add("elevenlabs_tts" to "ElevenLabs · Natural Voice")
            // Do not offer Android's offline/system voice while Gemini Live is selected.
            if (prefs.provider != "gemini_live") add("system" to getString(R.string.tts_system))
        }.forEach { (id, label) ->
            ttsBar.addView(segmentBtn(label, prefs.ttsMode == id) {
                prefs.ttsMode = id
                renderVoiceControls()
            })
        }
        ttsHint.text = when (prefs.ttsMode) {
            "elevenlabs_tts" -> "ElevenLabs custom voice. Free API only; the app checks your Free-tier quota before each audio chunk."
            else -> getString(when (prefs.ttsMode) {
                "gemini_tts" -> R.string.hint_tts_gemini
                "system" -> R.string.hint_tts_system
                else -> R.string.hint_tts_off
            })
        }
        ttsExtra.removeAllViews()
        if (prefs.ttsMode == "elevenlabs_tts") {
            ttsExtra.addView(rowLabel("ElevenLabs Free setup"), lp(bottom = 6))
            ttsExtra.addView(mutedText("Use a voice you created with Voice Design in your own ElevenLabs account. Community Voice Library voices are not available through the Free API. Free-plan TTS requires attribution and is for personal, non-commercial use."), lp(bottom = 8))
            ttsExtra.addView(
                pillButton(if (prefs.elevenLabsKey.isNullOrBlank()) "Add ElevenLabs API key" else "Update ElevenLabs API key", accentBlue) {
                    showElevenLabsKeyDialog()
                },
                lp(bottom = 6)
            )
            ttsExtra.addView(
                pillButton(if (prefs.elevenLabsVoiceId.isBlank()) "Add custom Voice ID" else "Update custom Voice ID", accentBlue) {
                    showElevenLabsVoiceIdDialog()
                },
                lp(bottom = 6)
            )
            ttsExtra.addView(
                pillButton("Preview ElevenLabs voice", accentGreen) {
                    val started = AgentService.instance?.voice?.tts?.previewElevenLabsVoice { ok ->
                        if (!ok) Toast.makeText(this@MainActivity, "ElevenLabs preview failed. Check your Free quota, API key and Voice ID.", Toast.LENGTH_LONG).show()
                    } ?: false
                    if (!started) Toast.makeText(this@MainActivity, "Add your ElevenLabs API key and saved custom Voice ID first.", Toast.LENGTH_LONG).show()
                },
                lp(bottom = 8)
            )
        }
        if (prefs.provider == "gemini_live" || prefs.ttsMode == "gemini_tts") {
            val voices = GeminiVoiceCatalog.all
            ttsExtra.addView(rowLabel(getString(R.string.label_assistant_voice)), lp(bottom = 6))
            val selected = voices.indexOfFirst { it.name == prefs.geminiVoice }.coerceAtLeast(0)
            ttsExtra.addView(pickerField(voices[selected].label) {
                AlertDialog.Builder(this, dialogTheme)
                    .setTitle(R.string.dialog_gemini_voice)
                    .setSingleChoiceItems(voices.map { it.label }.toTypedArray(), selected) { dialog, which ->
                        dialog.dismiss()
                        prefs.geminiVoice = voices[which].name
                        AgentService.instance?.applySettings()
                        renderVoiceControls()
                    }
                    .setNegativeButton(R.string.btn_cancel, null)
                    .show()
            }, lp(bottom = 4))
            ttsExtra.addView(mutedText(getString(R.string.hint_gemini_voice)), lp(bottom = 8))
            ttsExtra.addView(
                pillButton("Preview selected voice", accentBlue) {
                    val started = AgentService.instance?.voice?.tts?.previewGeminiVoice(prefs.geminiVoice) { ok ->
                        if (!ok) Toast.makeText(this@MainActivity, "Voice preview failed. Check your Gemini connection.", Toast.LENGTH_LONG).show()
                    } ?: false
                    if (!started) Toast.makeText(this@MainActivity, "Gemini voice preview needs an active service and saved Gemini key.", Toast.LENGTH_LONG).show()
                },
                lp(bottom = 8)
            )
        }
        if (prefs.provider == "openai_realtime") {
            val voices = listOf(
                "marin" to "Marin · Natural · Recommended",
                "cedar" to "Cedar · Natural · Recommended",
                "alloy" to "Alloy",
                "ash" to "Ash",
                "ballad" to "Ballad",
                "coral" to "Coral",
                "echo" to "Echo",
                "sage" to "Sage",
                "shimmer" to "Shimmer",
                "verse" to "Verse",
            )
            ttsExtra.addView(rowLabel(getString(R.string.label_assistant_voice)), lp(bottom = 6))
            val selected = voices.indexOfFirst { it.first == prefs.openaiVoice }.coerceAtLeast(0)
            ttsExtra.addView(pickerField(voices[selected].second) {
                AlertDialog.Builder(this, dialogTheme)
                    .setTitle(R.string.dialog_openai_voice)
                    .setSingleChoiceItems(voices.map { it.second }.toTypedArray(), selected) { dialog, which ->
                        dialog.dismiss()
                        prefs.openaiVoice = voices[which].first
                        AgentService.instance?.applySettings()
                        renderVoiceControls()
                    }
                    .setNegativeButton(R.string.btn_cancel, null)
                    .show()
            }, lp(bottom = 4))
            ttsExtra.addView(mutedText(getString(R.string.hint_openai_voice)), lp(bottom = 8))
        }
        if (prefs.ttsMode == "system") {
            ttsExtra.addView(TextView(this).apply {
                text = getString(R.string.link_offline_voice)
                textSize = 12.5f
                setTextColor(accentBlueDeep)
                setPaddingRelative(dp(2f), dp(4f), 0, dp(4f))
                setOnClickListener {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://k2-fsa.github.io/sherpa/onnx/tts/apk-engine.html")))
                }
            })
        }
    }

    private fun showElevenLabsKeyDialog() {
        val input = EditText(this).apply {
            hint = "Paste API key here"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
        }
        AlertDialog.Builder(this, dialogTheme)
            .setTitle("ElevenLabs API key")
            .setMessage("The key is stored encrypted with Android Keystore. Never share it in chat.")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                val value = input.text.toString().trim()
                if (value.isNotBlank()) {
                    prefs.elevenLabsKey = value
                    Toast.makeText(this, "ElevenLabs key saved securely on this device.", Toast.LENGTH_SHORT).show()
                    renderVoiceControls()
                }
            }
            .setNeutralButton("Remove saved key") { _, _ ->
                prefs.elevenLabsKey = null
                renderVoiceControls()
            }
            .setNegativeButton(R.string.btn_cancel, null)
            .show()
    }

    private fun showElevenLabsVoiceIdDialog() {
        val input = EditText(this).apply {
            hint = "Your saved Voice Design ID"
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine(true)
            setText(prefs.elevenLabsVoiceId)
        }
        AlertDialog.Builder(this, dialogTheme)
            .setTitle("ElevenLabs custom Voice ID")
            .setMessage("Save the Voice Design voice in ElevenLabs first, then paste its Voice ID here. Free API does not accept Community Voice Library IDs.")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                val value = input.text.toString().trim()
                if (value.isBlank() || value.matches(Regex("[A-Za-z0-9_-]{10,80}"))) {
                    prefs.elevenLabsVoiceId = value
                    renderVoiceControls()
                } else {
                    Toast.makeText(this, "That Voice ID format is not valid.", Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton(R.string.btn_cancel, null)
            .show()
    }

    // ---- Compact Permission Rows ----

    private fun openDraqeeTools() {
        val uri = Uri.parse(DraqeeTools.DIRECTORY_URL)
        runCatching {
            CustomTabsIntent.Builder().setShowTitle(true).build().launchUrl(this, uri)
        }.onFailure {
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, uri)) }
                .onFailure { Toast.makeText(this, "No browser app is available.", Toast.LENGTH_SHORT).show() }
        }
    }

    private fun openLiveCamera() {
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startActivity(Intent(this, CameraVisionActivity::class.java))
        } else if (prefs.cameraPermissionAsked && !shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)) {
            AlertDialog.Builder(this, dialogTheme)
                .setTitle(R.string.label_live_camera_permission)
                .setMessage(R.string.camera_permission_denied)
                .setPositiveButton(R.string.btn_open_app_settings) { _, _ -> openAppInfo() }
                .setNegativeButton(R.string.btn_cancel, null)
                .show()
        } else {
            prefs.cameraPermissionAsked = true
            requestPermissions(arrayOf(Manifest.permission.CAMERA), REQ_CAMERA)
        }
    }

    private fun renderPermissions() {
        permList.removeAllViews()
        optionalPermList.removeAllViews()
        val access = AgentService.instance != null
        val mic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val battery = isBatteryUnrestricted()
        val assist = getSystemService(RoleManager::class.java)?.isRoleHeld(RoleManager.ROLE_ASSISTANT) == true
        val notif = PhoneBrain.isEnabled(this)

        permList.addView(accessRow(
            getString(R.string.perm_accessibility), access, getString(R.string.hint_accessibility_permission)
        ) { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) })
        permList.addView(divider())
        permList.addView(accessRow(
            getString(R.string.perm_microphone), mic, getString(R.string.hint_microphone_permission)
        ) { requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_SETUP_MIC) })
        permList.addView(divider())
        permList.addView(accessRow(
            getString(R.string.perm_battery), battery, getString(R.string.hint_battery_permission)
        ) { requestUnrestrictedBattery() })
        permList.addView(divider())
        val backgroundVoiceOn = AgentService.instance?.let { it.sessionOn && prefs.micMode == "live" } == true
        permList.addView(accessRow(
            getString(R.string.perm_background_voice), backgroundVoiceOn,
            getString(R.string.hint_background_voice)
        ) { toggleBackgroundVoiceSession() })

        val notifications = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        optionalPermList.addView(accessRow(
            getString(R.string.perm_session_notifications), notifications,
            getString(R.string.hint_session_notifications)
        ) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_POST_NOTIFICATIONS)
            }
        })
        optionalPermList.addView(divider())

        val camera = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        optionalPermList.addView(accessRow(
            getString(R.string.label_live_camera_permission), camera, getString(R.string.hint_camera_permission)
        ) { openLiveCamera() })
        optionalPermList.addView(divider())
        optionalPermList.addView(accessRow(getString(R.string.allow_screens), prefs.screenshotConsent, getString(R.string.hint_screens_permission)) {
            if (prefs.screenshotConsent) {
                prefs.screenshotConsent = false
                AgentService.instance?.takeIf { it.sessionOn && prefs.provider == "skydive" }?.endSession("permission revoked")
                refresh()
            } else {
                AlertDialog.Builder(this, dialogTheme).setTitle(R.string.allow_screens).setMessage(R.string.allow_screens_hint)
                    .setPositiveButton(R.string.btn_allow) { _, _ -> prefs.screenshotConsent = true; refresh() }
                    .setNegativeButton(android.R.string.cancel, null).show()
            }
        })
        optionalPermList.addView(divider())
        optionalPermList.addView(accessRow(getString(R.string.perm_assistant), assist, getString(R.string.hint_assistant_permission)) {
            val rm = getSystemService(RoleManager::class.java)
            if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_ASSISTANT)) {
                startActivityForResult(rm.createRequestRoleIntent(RoleManager.ROLE_ASSISTANT), 42)
            } else startActivity(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS))
        })
        optionalPermList.addView(divider())
        optionalPermList.addView(accessRow(getString(R.string.perm_notifications), notif, getString(R.string.hint_notifications_permission)) {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        })
    }

    private fun renderMemory() {
        macrosContainer.removeAllViews()
        val macros = memory.allMacros()
        if (macros.isEmpty()) macrosContainer.addView(mutedText(getString(R.string.empty_routines)))
        else macros.take(8).forEach { m ->
            val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(4f), 0, dp(4f)) }
            r.addView(TextView(this).apply {
                text = "${m.name} (${m.steps.size})"; textSize = 13f; setTextColor(textPrimary)
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            })
            r.addView(TextView(this).apply {
                text = "✕"; textSize = 13f; setTextColor(accentRed); setPaddingRelative(dp(8f), dp(2f), dp(4f), dp(2f))
                setOnClickListener { memory.deleteMacro(m.name); renderMemory() }
            })
            macrosContainer.addView(r)
        }

        notesContainer.removeAllViews()
        val notes = memory.allAppNotes()
        if (notes.isEmpty()) notesContainer.addView(mutedText(getString(R.string.empty_notes)))
        else notes.forEach { (k, v) ->
            val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(4f), 0, dp(4f)) }
            r.addView(TextView(this).apply {
                text = "$k: $v"; textSize = 13f; setTextColor(textPrimary)
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            })
            r.addView(TextView(this).apply {
                text = "✕"; textSize = 13f; setTextColor(accentRed); setPaddingRelative(dp(8f), dp(2f), dp(4f), dp(2f))
                setOnClickListener { memory.setAppNote(k, ""); renderMemory() }
            })
            notesContainer.addView(r)
        }
    }

    // ---- Sunlit Frosted UI Building Blocks ----

    private fun rounded(color: Int, radiusDp: Float, stroke: Int = 0) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(radiusDp).toFloat()
        if (stroke != 0) setStroke(dp(1f), stroke)
    }

    private fun iconBadge(glyph: String, hue: DivePalette.Hue, sizeDp: Float = 34f) = TextView(this).apply {
        text = glyph
        textSize = (sizeDp * 0.44f).coerceIn(12f, 16f)
        gravity = Gravity.CENTER
        setTextColor(textPrimary)
        background = diveBadgeDrawable(d, hue, sizeDp * 0.32f)
    }

    private fun card() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(space(16f), space(14f), space(16f), space(14f))
        background = diveCardDrawable(d, 24f)
        applySkyElevation(4f)
    }

    private fun sectionLabel(s: String) = TextView(this).apply {
        text = s; textSize = 12.5f; letterSpacing = 0.03f; setTextColor(textMuted)
        setTypeface(typeface, Typeface.BOLD); setPaddingRelative(dp(6f), 0, 0, 0)
    }

    /** Adaptive reasoning selector for turn-based models. */
    private fun addThinkingPicker() {
        providerConfig.addView(rowLabel(getString(R.string.label_thinking)), lp(top = 10, bottom = 6))
        val bar = segmentedContainer()
        val options = listOf(
            "auto" to getString(R.string.thinking_auto),
            "off" to getString(R.string.thinking_off),
            "low" to getString(R.string.thinking_low),
        )
        for ((value, label) in options) {
            bar.addView(segmentBtn(label, prefs.thinkingMode == value) {
                prefs.thinkingMode = value
                renderProviders()
            })
        }
        providerConfig.addView(bar, lp(bottom = 4))
        providerConfig.addView(mutedText(getString(when (prefs.thinkingMode) {
            "off" -> R.string.thinking_hint_off
            "low" -> R.string.thinking_hint_low
            else -> R.string.thinking_hint_auto
        })), lp(bottom = 6))
    }

    private fun addOpenRouterModelPickers() {
        val models = prefs.openrouterModels
        val mainId = prefs.openrouterModel
        val matchedPreset = OpenRouterPreset.matching(mainId)
        val presetHeader = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        presetHeader.addView(rowLabel(getString(R.string.openrouter_preset_label)), LinearLayout.LayoutParams(0, -2, 1f))
        if (matchedPreset == null) {
            presetHeader.addView(TextView(this).apply {
                text = getString(R.string.openrouter_preset_custom)
                textSize = 11.5f
                setTextColor(accentBlue)
            })
        }
        providerConfig.addView(presetHeader, lp(top = 4, bottom = 6))
        val presetBar = segmentedContainer()
        listOf(
            OpenRouterPreset.FASTEST to R.string.openrouter_preset_fastest,
            OpenRouterPreset.BALANCED to R.string.openrouter_preset_balanced,
            OpenRouterPreset.CAREFUL to R.string.openrouter_preset_careful,
        ).forEach { (preset, labelRes) ->
            presetBar.addView(segmentBtn(getString(labelRes), matchedPreset == preset) {
                prefs.openrouterModel = preset.modelId
                if (prefs.openrouterBackupModel.isBlank()) prefs.openrouterBackupModel = preset.backupModelId
                AgentService.instance?.applySettings()
                refresh()
            })
        }
        providerConfig.addView(presetBar, lp(bottom = 10))
        if (OpenRouterStats.requests > 0) {
            val avg = OpenRouterStats.avgStepSeconds?.let { String.format(Locale.US, "%.1fs", it) } ?: "–"
            providerConfig.addView(mutedText(getString(R.string.openrouter_session_tally, OpenRouterStats.requests, avg, OpenRouterStats.totalUsd)), lp(bottom = 4))
        }
        OpenRouterStats.remainingCreditUsd?.let { credit ->
            providerConfig.addView(TextView(this).apply {
                text = getString(R.string.openrouter_credit_remaining, credit)
                textSize = 11.5f
                setTextColor(accentGreen)
            }, lp(bottom = 8))
        }
        if (!prefs.openrouterKey.isNullOrBlank() && OpenRouterStats.remainingCreditUsd == null) {
            val k = prefs.openrouterKey!!
            scope.launch {
                OpenRouterPlanner(k, mainId).warm("")
                if (OpenRouterStats.remainingCreditUsd != null && prefs.provider == "openrouter") renderProviders()
            }
        }

        val mainInfo = models.firstOrNull { it.id == mainId }
        val mainDisplay = buildString {
            append(mainInfo?.name ?: mainId)
            val price = mainInfo?.pricingLabel
            if (!price.isNullOrBlank()) append("  ·  ").append(price)
        }

        providerConfig.addView(rowLabel(getString(R.string.label_main_model)), lp(top = 4, bottom = 6))
        providerConfig.addView(pickerField(mainDisplay) {
            showOpenRouterModelPicker(isBackup = false)
        }, lp(bottom = 8))

        val backupId = prefs.openrouterBackupModel
        val backupInfo = models.firstOrNull { it.id == backupId }
        val backupDisplay = if (backupId.isBlank()) {
            getString(R.string.option_none)
        } else {
            buildString {
                append(backupInfo?.name ?: backupId)
                val price = backupInfo?.pricingLabel
                if (!price.isNullOrBlank()) append("  ·  ").append(price)
            }
        }
        providerConfig.addView(rowLabel(getString(R.string.label_backup_model)), lp(bottom = 6))
        providerConfig.addView(pickerField(backupDisplay) {
            showOpenRouterModelPicker(isBackup = true)
        }, lp(bottom = 6))

        providerConfig.addView(TextView(this).apply {
            text = getString(R.string.btn_refresh_list)
            textSize = 13f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(accentBlueDeep)
            setPadding(0, dp(6f), 0, dp(6f))
            setOnClickListener {
                text = getString(R.string.btn_refreshing)
                isEnabled = false
                scope.launch {
                    runCatching { OpenRouterCatalog.fetchModels(prefs.openrouterKey) }
                        .onSuccess { fetched ->
                            prefs.openrouterModelsJson = OpenRouterModelInfo.listToJson(fetched)
                            Toast.makeText(this@MainActivity, getString(R.string.toast_models_count, fetched.size), Toast.LENGTH_SHORT).show()
                        }
                        .onFailure { Toast.makeText(this@MainActivity, it.message, Toast.LENGTH_LONG).show() }
                    renderProviders()
                }
            }
        }, lp(bottom = 4))
    }

    /** Searchable dark OpenRouter model picker with Vision filter, pricing tags, and Custom ID option. */
    private fun showOpenRouterModelPicker(isBackup: Boolean) {
        val allModels = prefs.openrouterModels
        val selectedId = if (isBackup) prefs.openrouterBackupModel else prefs.openrouterModel
        var visionOnly = true
        var query = ""

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16f), dp(12f), dp(16f), dp(8f))
            setBackgroundColor(bgPage)
        }
        val searchField = cleanInput(getString(R.string.hint_search_models), "")
        container.addView(searchField, lp(bottom = 8))

        val filterBar = segmentedContainer()
        val listContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(-1, dp(340f))
            addView(listContainer)
        }

        lateinit var dialog: AlertDialog

        fun renderFilterAndList() {
            filterBar.removeAllViews()
            filterBar.addView(segmentBtn(getString(R.string.filter_vision_only), visionOnly) {
                visionOnly = true
                renderFilterAndList()
            })
            filterBar.addView(segmentBtn(getString(R.string.filter_all_models), !visionOnly) {
                visionOnly = false
                renderFilterAndList()
            })

            listContainer.removeAllViews()
            if (isBackup && query.isBlank()) {
                val noneActive = selectedId.isBlank()
                listContainer.addView(openRouterRow(
                    title = getString(R.string.option_none),
                    subtitle = "",
                    badge = "",
                    active = noneActive
                ) {
                    prefs.openrouterBackupModel = ""
                    AgentService.instance?.applySettings()
                    dialog.dismiss()
                    renderProviders()
                }, lp(bottom = 4))
            }

            val q = query.trim().lowercase(Locale.US)
            val filtered = allModels.filter { m ->
                (!visionOnly || m.supportsVision) &&
                    (q.isEmpty() || m.id.lowercase(Locale.US).contains(q) || m.name.lowercase(Locale.US).contains(q))
            }.take(80)

            if (filtered.isEmpty()) {
                listContainer.addView(mutedText(getString(R.string.empty_model_search)), lp(top = 12, bottom = 12))
            } else {
                for (m in filtered) {
                    val active = m.id == selectedId
                    val badge = buildString {
                        if (m.supportsVision) append(getString(R.string.badge_vision))
                        if (m.pricingLabel.isNotBlank()) {
                            if (isNotEmpty()) append(" · ")
                            append(m.pricingLabel)
                        }
                    }
                    listContainer.addView(openRouterRow(m.name, m.id, badge, active) {
                        if (isBackup) prefs.openrouterBackupModel = m.id else prefs.openrouterModel = m.id
                        AgentService.instance?.applySettings()
                        dialog.dismiss()
                        refresh()
                    }, lp(bottom = 4))
                }
            }
        }

        container.addView(filterBar, lp(bottom = 10))
        container.addView(scroll, lp(bottom = 8))

        val customBtn = TextView(this).apply {
            text = getString(R.string.option_other_model)
            textSize = 13.5f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(accentBlueDeep)
            gravity = Gravity.CENTER
            setPadding(dp(8f), dp(10f), dp(8f), dp(6f))
            setOnClickListener {
                dialog.dismiss()
                askCustomOpenRouterModel(isBackup)
            }
        }
        container.addView(customBtn)

        searchField.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                query = s?.toString().orEmpty()
                renderFilterAndList()
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        dialog = AlertDialog.Builder(this, dialogTheme)
            .setTitle(getString(if (isBackup) R.string.label_backup_model else R.string.dialog_openrouter_model_title))
            .setView(container)
            .setNegativeButton(getString(R.string.btn_cancel), null)
            .create()
        renderFilterAndList()
        dialog.show()
    }

    private fun openRouterRow(title: String, subtitle: String, badge: String, active: Boolean, onClick: () -> Unit) =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            background = rounded(
                if (active) 0x1D8B5CF6 else bgField,
                12f,
                if (active) accentBlue else strokeSubtle
            )
            setOnClickListener { onClick() }
            val topRow = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            topRow.addView(TextView(this@MainActivity).apply {
                text = (if (active) "✓ " else "") + title
                textSize = 13.5f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(if (active) accentBlueDeep else textPrimary)
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(6f) }
            })
            if (badge.isNotBlank()) {
                topRow.addView(TextView(this@MainActivity).apply {
                    text = badge
                    textSize = 11f
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(if (active) accentBlueDeep else accentGreen)
                })
            }
            addView(topRow)
            if (subtitle.isNotBlank()) {
                addView(TextView(this@MainActivity).apply {
                    text = subtitle
                    textSize = 11.5f
                    setTextColor(textMuted)
                    setPadding(0, dp(2f), 0, 0)
                })
            }
        }

    private fun askCustomOpenRouterModel(isBackup: Boolean) {
        val current = if (isBackup) prefs.openrouterBackupModel else prefs.openrouterModel
        val field = cleanInput("provider/model-id", current)
        AlertDialog.Builder(this, dialogTheme)
            .setTitle(getString(R.string.dialog_other_model_title))
            .setView(field)
            .setPositiveButton(getString(R.string.btn_use)) { _, _ ->
                val id = field.text.toString().trim()
                if (id.isNotEmpty() || isBackup) {
                    if (isBackup) prefs.openrouterBackupModel = id else prefs.openrouterModel = id
                    AgentService.instance?.applySettings()
                    refresh()
                }
            }
            .setNegativeButton(getString(R.string.btn_cancel), null)
            .show()
    }

    /** Optional offline model download; the model is stored separately from the APK. */
    private fun addLocalBrainControls() {
        // This optional runtime must never be loaded while the main JARVIS screen starts.
        // The provider settings page is hidden during normal launch, so initialise it only
        // when the user actually opens Settings.
        if (!showingSettings) return

        providerConfig.addView(divider(), lp(top = 10, bottom = 10))
        providerConfig.addView(rowLabel("ON-DEVICE OFFLINE BRAIN"), lp(bottom = 6))

        // LiteRT-LM is an optional native runtime. Some device/runtime combinations can
        // throw linkage errors while loading it; report that feature as unavailable rather
        // than letting an optional feature close the whole JARVIS activity.
        val runtimeStatus = try {
            LocalBrain.deviceSupported(this) to LocalBrain.isInstalled(this)
        } catch (failure: Throwable) {
            android.util.Log.e("SadhikJarvis", "Offline Brain runtime unavailable", failure)
            providerConfig.addView(
                mutedText("Offline Brain is unavailable on this device. JARVIS main features remain available."),
                lp(bottom = 8)
            )
            return
        }
        val supported = runtimeStatus.first
        val ready = runtimeStatus.second
        val explanation = when {
            !supported -> "Not enabled: Local Brain needs a 4 GB physical-RAM phone. Extended RAM does not count."
            ready -> "Offline Q&A model is downloaded. Say “Local Brain, your question” to use it any time, even when internet is available."
            else -> "Download the Qwen3 mini model once (${LocalBrain.MODEL_SIZE_LABEL}). After download, say “Local Brain, your question” for offline Q&A. Wi-Fi recommended."
        }
        providerConfig.addView(mutedText(explanation), lp(bottom = 8))
        if (!supported || ready) return

        val progress = TextView(this).apply {
            text = "Model not downloaded"
            textSize = 12f
            setTextColor(textMuted)
            setPadding(0, dp(3f), 0, dp(8f))
        }
        providerConfig.addView(progress, lp(bottom = 4))
        var downloadButton: Button? = null
        val button = pillButton("Download Offline Brain · ~347 MB", accentGreen) {
            AlertDialog.Builder(this, dialogTheme)
                .setTitle("Download Offline Brain?")
                .setMessage("This downloads about 347 MB to this phone. The model is not included in the APK and will stay on this phone.")
                .setPositiveButton("Download") { _, _ ->
                    downloadButton?.isEnabled = false
                    progress.text = "Starting model download…"
                    scope.launch {
                        try {
                            LocalBrain.download(this@MainActivity) { done, total ->
                                runOnUiThread {
                                    val doneMb = done / 1_000_000
                                    val totalMb = if (total > 0) total / 1_000_000 else 347
                                    progress.text = "Downloading offline model: $doneMb / $totalMb MB"
                                }
                            }
                            progress.text = "Offline Brain ready. Say “Local Brain, your question” to use it any time."
                            Toast.makeText(this@MainActivity, "Offline Brain downloaded", Toast.LENGTH_LONG).show()
                            AgentService.instance?.applySettings()
                        } catch (e: Exception) {
                            progress.text = "Download failed: ${e.message ?: "check storage and internet"}"
                            downloadButton?.isEnabled = true
                        }
                    }
                }
                .setNegativeButton(getString(R.string.btn_cancel), null)
                .show()
        }
        downloadButton = button
        providerConfig.addView(button, lp(bottom = 8))
    }

    private fun backupOptions() = listOf(
            "auto" to getString(R.string.backup_auto),
            "off" to getString(R.string.backup_off),
            "openrouter" to "OpenRouter",
            "gemini_flash" to "Gemini Flash",
            "deepseek" to "DeepSeek",
            "chatgpt" to "ChatGPT",
            "claude" to "Claude",
        )

    private fun addBackupProviderPicker() {
        val options = backupOptions()
        val currentLabel = options.firstOrNull { it.first == prefs.backupProvider }?.second ?: prefs.backupProvider
        providerConfig.addView(divider(), lp(top = 8, bottom = 10))
        providerConfig.addView(rowLabel(getString(R.string.label_backup_provider)), lp(bottom = 6))
        providerConfig.addView(pickerField(currentLabel) {
            val labels = options.map { it.second }.toTypedArray()
            val idx = options.indexOfFirst { it.first == prefs.backupProvider }
            AlertDialog.Builder(this, dialogTheme)
                .setTitle(getString(R.string.dialog_backup_provider_title))
                .setSingleChoiceItems(labels, idx) { d, which ->
                    d.dismiss()
                    prefs.backupProvider = options[which].first
                    AgentService.instance?.applySettings()
                    refresh()
                }
                .setNegativeButton(getString(R.string.btn_cancel), null)
                .show()
        }, lp(bottom = 4))
        providerConfig.addView(mutedText(getString(R.string.hint_backup_provider)), lp(bottom = 4))
    }

    private fun addChatGptModelPickers() {
        val models = prefs.chatGptModels
        val model = prefs.chatGptModel
        val info = models.firstOrNull { it.id == model }
        val efforts = info?.efforts?.ifEmpty { null } ?: ChatGptModelInfo.STANDARD_EFFORTS
        val effort = prefs.chatGptEffectiveEffort(model)

        providerConfig.addView(rowLabel(getString(R.string.label_model)), lp(top = 4, bottom = 6))
        providerConfig.addView(pickerField(info?.name ?: model) {
            val names = models.map { it.name } + getString(R.string.option_other_model)
            AlertDialog.Builder(this, dialogTheme)
                .setTitle(getString(R.string.dialog_chatgpt_model_title))
                .setSingleChoiceItems(names.toTypedArray(), models.indexOfFirst { it.id == model }) { d, which ->
                    d.dismiss()
                    if (which < models.size) {
                        prefs.chatGptModel = models[which].id
                        AgentService.instance?.applySettings()
                        refresh()
                    } else askCustomChatGptModel()
                }
                .setNegativeButton(getString(R.string.btn_cancel), null)
                .show()
        }, lp(bottom = 4))
        val hint = when {
            models.isEmpty() && prefs.chatGptSignedIn -> getString(R.string.hint_no_model_list_refresh)
            models.isEmpty() -> getString(R.string.hint_signin_model_list)
            info == null -> getString(R.string.hint_model_not_in_list)
            else -> info.description
        }
        if (hint.isNotBlank()) providerConfig.addView(mutedText(hint), lp(bottom = 10))

        providerConfig.addView(rowLabel(getString(R.string.label_reasoning)), lp(bottom = 6))
        providerConfig.addView(pickerField(effortLabel(effort)) {
            AlertDialog.Builder(this, dialogTheme)
                .setTitle(getString(R.string.dialog_reasoning_title))
                .setSingleChoiceItems(efforts.map { effortLabel(it) }.toTypedArray(), efforts.indexOf(effort)) { d, which ->
                    d.dismiss()
                    prefs.setChatGptEffort(model, efforts[which])
                    AgentService.instance?.applySettings()
                    renderProviders()
                }
                .setNegativeButton(getString(R.string.btn_cancel), null)
                .show()
        }, lp(bottom = 4))
        providerConfig.addView(mutedText(getString(R.string.hint_reasoning_slower)), lp(bottom = 8))

        if (prefs.chatGptSignedIn) {
            providerConfig.addView(TextView(this).apply {
                text = getString(R.string.btn_refresh_list); textSize = 13f; setTypeface(typeface, Typeface.BOLD)
                setTextColor(accentBlueDeep); setPadding(0, dp(6f), 0, dp(6f))
                setOnClickListener {
                    text = getString(R.string.btn_refreshing); isEnabled = false
                    scope.launch {
                        runCatching { chatGptAuth.refreshModels() }
                            .onSuccess { Toast.makeText(this@MainActivity, getString(R.string.toast_models_count, it.size), Toast.LENGTH_SHORT).show() }
                            .onFailure { Toast.makeText(this@MainActivity, it.message, Toast.LENGTH_LONG).show() }
                        renderProviders()
                    }
                }
            }, lp(bottom = 4))
        }
    }

    private fun askCustomVoiceLanguage() {
        val initial = if (prefs.languageMode == VoiceLanguages.AUTO_CODE) "" else prefs.languageMode
        val field = cleanInput(getString(R.string.hint_custom_language_code), initial)
        AlertDialog.Builder(this, dialogTheme)
            .setTitle(getString(R.string.dialog_other_language_title))
            .setView(field)
            .setPositiveButton(getString(R.string.btn_use)) { _, _ ->
                val raw = field.text.toString().trim()
                if (raw.isNotEmpty()) {
                    prefs.languageMode = VoiceLanguages.normalize(raw)
                    AgentService.instance?.applySettings()
                    refresh()
                }
            }
            .setNegativeButton(getString(R.string.btn_cancel), null)
            .show()
    }

    private fun askCustomChatGptModel() {
        val field = cleanInput(getString(R.string.hint_custom_model_id), prefs.chatGptModel)
        AlertDialog.Builder(this, dialogTheme)
            .setTitle(getString(R.string.dialog_other_model_title))
            .setView(field)
            .setPositiveButton(getString(R.string.btn_use)) { _, _ ->
                val id = field.text.toString().trim()
                if (id.isNotEmpty()) {
                    prefs.chatGptModel = id
                    AgentService.instance?.applySettings()
                    refresh()
                }
            }
            .setNegativeButton(getString(R.string.btn_cancel), null)
            .show()
    }

    private fun effortLabel(e: String) = when (e.lowercase(Locale.US)) {
        "xhigh" -> getString(R.string.effort_xhigh)
        "high" -> getString(R.string.effort_high)
        "medium" -> getString(R.string.effort_medium)
        "low" -> getString(R.string.effort_low)
        "minimal" -> getString(R.string.effort_minimal)
        "none" -> getString(R.string.effort_none)
        else -> e.replaceFirstChar { it.uppercase() }
    }

    private fun pickerField(value: String, onClick: () -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(13f), dp(11f), dp(13f), dp(11f))
        background = diveFieldDrawable(d, 14f)
        setOnClickListener { onClick() }
        addView(TextView(this@MainActivity).apply {
            textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            text = value; textSize = 14f; setTextColor(textPrimary)
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        })
        addView(TextView(this@MainActivity).apply { text = "▾"; textSize = 14f; setTextColor(textMuted) })
    }

    private fun rowLabel(s: String) = TextView(this).apply {
        text = s; textSize = 13f; setTextColor(textMuted); setTypeface(typeface, Typeface.BOLD)
    }

    private fun mutedText(s: String) = TextView(this).apply {
        text = s; textSize = 12f; setTextColor(textHint)
    }

    private fun divider() = View(this).apply {
        setBackgroundColor(strokeSubtle)
        layoutParams = LinearLayout.LayoutParams(-1, dp(1f))
    }

    private fun segmentedContainer() = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(dp(3f), dp(3f), dp(3f), dp(3f))
        background = rounded(0x100C1E38, 14f, strokeSubtle)
    }

    private fun segmentBtn(label: String, active: Boolean, onClick: () -> Unit) = TextView(this).apply {
        text = label; textSize = 13f; gravity = Gravity.CENTER
        setTypeface(typeface, if (active) Typeface.BOLD else Typeface.NORMAL)
        setTextColor(if (active) Color.WHITE else textPrimary)
        setPadding(0, dp(9f), 0, dp(9f))
        background = if (active) diveGradientPill(d, DivePalette.SKY_START, DivePalette.SKY_DEEP, 11f) else null
        layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        setOnClickListener { onClick() }
    }

    private fun accessRow(title: String, enabled: Boolean, description: String? = null, onClick: () -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(2f), dp(10f), dp(2f), dp(10f))
        setOnClickListener { onClick() }
        val line = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(this@MainActivity).apply {
                textAlignment = View.TEXT_ALIGNMENT_VIEW_START
                text = title
                textSize = 14f
                setTextColor(textPrimary)
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            })
            addView(TextView(this@MainActivity).apply {
                text = getString(if (enabled) R.string.status_on else R.string.btn_enable)
                textSize = 12.5f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(if (enabled) accentGreen else accentBlueDeep)
            })
        }
        addView(line)
        if (!description.isNullOrBlank()) addView(mutedText(description), lp(top = 2))
    }

    private fun switchRow(title: String, checked: Boolean, description: String? = null, onChange: (Boolean) -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(2f), dp(6f), dp(2f), dp(6f))
        val line = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(this@MainActivity).apply {
                text = title
                textSize = 14f
                setTextColor(textPrimary)
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            })
            addView(Switch(this@MainActivity).apply {
                isChecked = checked
                setOnCheckedChangeListener { _, v -> onChange(v) }
            })
        }
        addView(line)
        if (!description.isNullOrBlank()) addView(mutedText(description), lp(top = 1))
    }

    private fun cleanInput(hint: String, value: String, secret: Boolean = false) = EditText(this).apply {
        this.hint = hint; setText(value); isSingleLine = true
        setHintTextColor(textHint); setTextColor(textPrimary); textSize = 14f
        setPadding(dp(13f), dp(10f), dp(13f), dp(10f))
        background = diveFieldDrawable(d, 14f)
        if (secret) maskSecret()
    }

    private fun keySaveRow(field: EditText, btnLabel: String, onSave: () -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        addView(field, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8f) })
        addView(TextView(this@MainActivity).apply {
            text = btnLabel; textSize = 13f; setTypeface(typeface, Typeface.BOLD); setTextColor(Color.WHITE)
            setPadding(dp(15f), dp(10f), dp(15f), dp(10f))
            background = diveGradientPill(d, DivePalette.SKY_START, DivePalette.SKY_DEEP, 14f)
            setOnClickListener { onSave() }
        })
    }

    private fun pillButton(label: String, color: Int, large: Boolean = false, onClick: () -> Unit) = Button(this).apply {
        text = label; isAllCaps = false; textSize = if (large) 16.5f else 15f; setTextColor(Color.WHITE)
        setTypeface(typeface, Typeface.BOLD); gravity = Gravity.CENTER
        minHeight = dp(if (large) 58f else 50f)
        background = when (color) {
            accentBlue -> diveGradientPill(d, DivePalette.SKY_START, DivePalette.SKY_DEEP)
            accentRed -> diveGradientPill(d, DivePalette.CORAL, DivePalette.CORAL_DEEP)
            accentGreen -> diveGradientPill(d, DivePalette.SEA_LIGHT, DivePalette.SEA)
            else -> rounded(color, 999f)
        }
        applySkyElevation(if (large) 5f else 3f, if (color == accentRed) 0x45D93F41 else 0x458B5CF6)
        setPadding(dp(20f), dp(if (large) 15f else 12f), dp(20f), dp(if (large) 15f else 12f))
        setOnClickListener { onClick() }
    }

    private fun lp(top: Int = 0, bottom: Int = 0) =
        LinearLayout.LayoutParams(-1, -2).apply { topMargin = space(top.toFloat()); bottomMargin = space(bottom.toFloat()) }

    private fun applyAccent(index: Int) {
        val (main, start, deep) = listOf(
            Triple(0xFF5B4DF5, 0xFF4F6BFF, 0xFF5B34D6),
            Triple(0xFF1D6FE0, 0xFF2684FF, 0xFF1552B5),
            Triple(0xFF0B8457, 0xFF12A36D, 0xFF086B45),
            Triple(0xFFC2560C, 0xFFE06A14, 0xFF9E4308),
            Triple(0xFFC02670, 0xFFE0388A, 0xFF99185A),
        )[index]
        DivePalette.SKY_BLUE = main.toInt()
        DivePalette.SKY_START = start.toInt()
        DivePalette.SKY_DEEP = deep.toInt()
    }

    private fun space(v: Float) = dp(v * prefs.uiSpacing / 100f)

    private fun applyFont(view: View) {
        val family = prefs.uiFont
        if (family.isEmpty()) return
        if (view is TextView) {
            val style = view.typeface?.style ?: Typeface.NORMAL
            val wanted = Typeface.create(Typeface.create(family, Typeface.NORMAL), style)
            if (view.typeface != wanted) view.typeface = wanted
        } else if (view is android.view.ViewGroup) {
            for (i in 0 until view.childCount) applyFont(view.getChildAt(i))
        }
    }

    private val shareRequest = ShareRequest()

    companion object {
        @Volatile private var activeActivity: MainActivity? = null

        /**
         * Launches an app from the resumed JARVIS Activity when it is visible. Android allows
         * this foreground Activity launch without relying on background-start exemptions.
         */
        fun launchAppFromForeground(component: ComponentName): Boolean {
            val activity = activeActivity ?: return false
            if (activity.isFinishing || activity.isDestroyed) return false
            return runCatching {
                val intent = Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_LAUNCHER)
                    .setComponent(component)
                    .addFlags(Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
                activity.startActivity(intent)
                true
            }.getOrElse { error ->
                L.w("Apps", "foreground launch failed for ${component.flattenToShortString()}: ${error.message ?: error.javaClass.simpleName}")
                false
            }
        }

        fun updateVoiceLevel(level: Float) {
            val activity = activeActivity ?: return
            activity.runOnUiThread {
                if (activeActivity === activity) {
                    activity.voiceFlowView.setAudioLevel(level)
                }
            }
        }

        fun updateVoiceActivity(listening: Boolean, speaking: Boolean) {
            val activity = activeActivity ?: return
            activity.runOnUiThread {
                if (activeActivity === activity) {
                    activity.voiceFlowView.setVoiceActivity(listening, speaking)
                }
            }
        }

        // Avatar integration intentionally removed: JARVIS is voice-only.
        fun updateAvatarExpression(text: String) = Unit

        fun sendSpatialRealAudio(bytes: ByteArray): Boolean = false

        fun endSpatialRealTurn() = Unit

        fun interruptSpatialRealAvatar() = Unit

        const val REQ_MIC_AND_START = 101
        const val REQ_SETUP_MIC = 102
        const val REQ_MEDIA_PROJECTION = 103
        const val REQ_LOCAL_VPN = 106
        const val REQ_CAMERA = 104
        const val REQ_POST_NOTIFICATIONS = 105
        const val STATE_SHOWING_SETTINGS = "showing_settings"
        const val EXTRA_WAKE_COMMAND = "wake_command"
    }
}
