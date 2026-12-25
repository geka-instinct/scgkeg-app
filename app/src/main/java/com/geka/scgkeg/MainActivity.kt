package com.geka.scgkeg

import android.animation.LayoutTransition
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipDescription
import android.os.PersistableBundle
import android.view.WindowManager
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.text.Editable
import android.text.TextWatcher
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.graphics.Rect
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import rikka.shizuku.Shizuku
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * SCGKEG app — nine state-preserving pages (Overview, Bandwidth,
 * Devices, Portal, Traffic, Quotas, Diagnostics, Settings, Appearance) with independent identity and navigation
 * preferences. Navigation can use bottom tabs, a rail, horizontal lanes,
 * a dock, or a section selector. Each page stays attached while switching,
 * with expandable detail cards and primary actions kept visible.
 *
 * Honest privilege model, shown in the UI and enforced in code: root
 * (CAP_NET_ADMIN) does everything. Shizuku's power depends on its real
 * uid: shell 2000 is monitor-only (cannot write tc/iptables, limit
 * controls stay disabled with the reason shown), but uid 0 — Shizuku
 * started via root, as on GEKA's device — has full root power and engine
 * commands route through it when direct su is unavailable. Every button
 * calls a real engine command; nothing here claims a limit is enforced.
 * Every raw output carries a plain-language summary above it AND the
 * same meaning in simple language directly below the code lines,
 * derived from parsed values, with the verbatim text under "technical
 * details". Language: English by default, 12 languages in the About
 * picker (Egyptian Arabic and Persian are RTL). UI is
 * programmatic (no
 * AndroidX/Material AAR in the offline build); the design system lives
 * in res/values colors + themes, light and dark following the system.
 */
class MainActivity : Activity() {

    private val root = RootShell()
    /** Privileged runner actually in use: direct su, or Shizuku-as-root. */
    @Volatile private var shell: Shell = root
    @Volatile private var shizukuUid = -1
    /** UI language code (I18n.LANGS). English is the default on a
     *  fresh install; an existing saved choice is kept. */
    private var lang = "en"
    private val plainAr: Boolean get() = lang == "ar-EG"
    /** code output view -> meaning view directly below the code lines */
    private val meaningOf = mutableMapOf<TextView, TextView>()
    /** code view -> last (label, result), for meaning refresh/dedupe */
    private val lastPlain = mutableMapOf<TextView, Pair<String, ShellResult>>()
    private val hintViews = mutableListOf<TextView>()
    private val io = Executors.newSingleThreadExecutor { r ->
        Thread(r, "scgkeg-io").apply { isDaemon = true }
    }

    // Dashboard views
    private lateinit var privilegeText: TextView
    private lateinit var rootChip: TextView
    private lateinit var shizukuChip: TextView
    private lateinit var hotspotValue: TextView
    private lateinit var gatewayValue: TextView
    private lateinit var portalValue: TextView
    private lateinit var supervisorValue: TextView
    private lateinit var qosText: TextView
    private lateinit var updatedText: TextView
    private lateinit var dashOutput: TextView

    // Devices views
    private lateinit var devicesBox: LinearLayout
    private lateinit var devicesEmpty: TextView
    private lateinit var devicesOutput: TextView

    // Limits views
    private lateinit var limitsOutput: TextView
    private lateinit var quotaOutput: TextView
    private lateinit var timersText: TextView
    private lateinit var quotasText: TextView
    private lateinit var capabilitiesText: TextView

    // Portal views
    private lateinit var portalStateText: TextView
    private lateinit var portalMethodText: TextView
    private lateinit var portalOutput: TextView
    private lateinit var portalEnforceText: TextView
    private var portalEnforceOpenBtn: Button? = null
    private var portalEnforceBlockBtn: Button? = null
    private lateinit var portalReplyText: TextView
    private lateinit var qrWifiImage: ImageView
    private lateinit var qrRegImage: ImageView
    private lateinit var qrRegLinkText: TextView
    private lateinit var wifiSourceText: TextView
    private var wifiSsidInput: EditText? = null
    private var wifiPassInput: EditText? = null
    private lateinit var qrWifiNoteText: TextView
    private lateinit var qrRegNoteText: TextView
    private var wifiSecurityChoice: Qr.WifiSecurity = Qr.WifiSecurity.UNKNOWN
    private var wifiHiddenChoice: Boolean? = null
    private var wifiSavedSsid = ""
    private var wifiSavedPassword = ""
    private var wifiSourceKind = "saved"
    private var wifiSourceAtMs = 0L
    private var wifiAutoReadDone = false
    private var wifiReadInFlight = false
    private var wifiSecuritySpinner: Spinner? = null
    private var wifiHiddenSpinner: Spinner? = null
    @Volatile private var lastGateway = ""
    @Volatile private var lastPortalState = ""
    @Volatile private var lastPortalServer = "off"
    // About upload-method trial views
    private lateinit var uploadOutput: TextView
    private lateinit var uploadStateText: TextView
    // Privacy lock views/state
    private lateinit var lockOverlay: LinearLayout
    private lateinit var lockHintText: TextView
    private lateinit var lockErrorText: TextView
    private lateinit var lockStatusText: TextView
    private var lockInput: EditText? = null
    private var lockBioBtn: Button? = null
    private var lockChoiceType = "pin"
    private var lockChoiceBio = false
    private var lockChoiceTiming = "background"
    private var lockChoiceDeviceCred = true
    private lateinit var lockForgotBtn: Button
    private lateinit var lockOverlayRecoveryText: TextView
    private lateinit var lockCardRecoveryText: TextView

    // Diagnostics views
    private lateinit var diagOutput: TextView
    private lateinit var settingsText: TextView
    private lateinit var versionText: TextView
    private lateinit var analyticsText: TextView
    private lateinit var historyText: TextView
    private lateinit var logsText: TextView

    private lateinit var busyBar: ProgressBar
    private val rootOnlyButtons = mutableListOf<Button>()
    private var busyCount = 0

    private val sections = mutableListOf<View>()
    private val navItems = mutableListOf<LinearLayout>()
    private var currentSection = 0
    private var visualIdentity = UiIdentity.LEGACY
    private var navigationStyle = UiNavigation.TABS
    private var navSpinner: Spinner? = null
    private var horizontalNavScroll: HorizontalScrollView? = null

    @Volatile private var rootOk = false
    @Volatile private var engineReady = false
    @Volatile private var supervisorRunning = false
    @Volatile private var privilegeChecked = false
    @Volatile private var supervisorChecked = false
    @Volatile private var lastUploadTrialRaw = ""
    private var autoRefreshed = false
    private val privilegeBusy = java.util.concurrent.atomic.AtomicBoolean(false)
    @Volatile private var privilegePending = false
    // Live updates: foreground polling of one batched engine snapshot.
    private val liveHandler = Handler(Looper.getMainLooper())
    @Volatile private var foreground = false
    @Volatile private var liveEnabled = true
    @Volatile private var liveIntervalSec = 3
    private val statusInFlight = java.util.concurrent.atomic.AtomicBoolean(false)
    @Volatile private var pendingManualRefresh = false
    @Volatile private var lastLiveOkAt = 0L
    @Volatile private var liveFailures = 0
    @Volatile private var liveCycle = 0
    @Volatile private var lastPrivilegeProbeAt = 0L
    private var lastDevicesOutput: String? = null
    /** Open device-card sections ("mac|down" etc.), collapsed by default. */
    private val expandedSections = mutableSetOf<String>()
    /** MACs whose name editor is currently slid open. */
    private val nameEditing = mutableSetOf<String>()
    /** Chosen quota period per MAC (daily/weekly/monthly). */
    private val quotaPeriodChoice = mutableMapOf<String, String>()
    private val suppressedDeviceInputs = mutableSetOf<String>()
    /** Last prefilled value per input tag; typed text differing from
     *  it is user-edited (dirty) and live polling must not overwrite. */
    private val prefillBaseline = mutableMapOf<String, String>()
    /** Last Apply-all summary per device key, kept across re-renders. */
    private val applySummaries = mutableMapOf<String, String>()
    private var globalApplySummary: String? = null
    // Global-limits form (Limits tab), updated in place by polling.
    private var globalDownInput: EditText? = null
    private var globalUpInput: EditText? = null
    private var globalTimerRateInput: EditText? = null
    private var globalTimerDurInput: EditText? = null
    private var globalDownSec: LinearLayout? = null
    private var globalUpSec: LinearLayout? = null
    private var globalTimerSec: LinearLayout? = null
    private var globalSummaryView: TextView? = null
    private var globalQuotaSec: LinearLayout? = null
    private var globalQuotaDownInput: EditText? = null
    private var globalQuotaUpInput: EditText? = null
    private var globalQuotaThrInput: EditText? = null
    private var globalQuotaDaysInput: EditText? = null
    private var globalQuotaPeriod: String = "daily"
    private var globalQuotaSpinner: Spinner? = null
    private var globalQuotaSyncing = false
    @Volatile private var lastAppQuotaEvalAt = 0L
    private var intervalInputRef: EditText? = null
    private val settingToggleBtns = mutableMapOf<String, Pair<Button, Button>>()
    private lateinit var liveText: TextView
    private lateinit var liveStateText: TextView
    private val liveTick = object : Runnable {
        override fun run() {
            if (!foreground) return
            if (liveEnabled) {
                if (rootOk && engineReady) refreshStatus(live = true)
                else if (System.currentTimeMillis() - lastPrivilegeProbeAt > 10_000) {
                    lastPrivilegeProbeAt = System.currentTimeMillis()
                    refreshPrivilege()
                }
            }
            updateLiveIndicator()
            val backoff = when {
                liveFailures <= 0 -> 1
                liveFailures == 1 -> 2
                liveFailures == 2 -> 4
                else -> 8
            }
            val delay = (liveIntervalSec * backoff).coerceAtMost(30) * 1000L
            liveHandler.postDelayed(this, delay)
        }
    }
    private val liveAgeTick = object : Runnable {
        override fun run() {
            if (!foreground) return
            updateLiveIndicator()
            updatePermRows()
            liveHandler.postDelayed(this, 1000L)
        }
    }

    private lateinit var enableButton: Button
    private lateinit var shizukuButton: Button
    private val permStateViews = mutableMapOf<String, TextView>()
    private val REQ_EXPORT = 3001
    private val REQ_IMPORT = 3002
    private lateinit var backupOutput: TextView
    // Warnings/notices center state (raw reads notices derive from)
    private data class NoticeViews(val section: Int?,
                                   val summary: TextView,
                                   val box: LinearLayout)
    private val noticeViews = mutableListOf<NoticeViews>()
    private var noticesSignature: String? = null
    private var currentNoticeTexts: Set<String> = emptySet()
    private var lastDeviceCount = -1
    private var lastLimitedDeviceCount = 0
    private var lastDevicesCopyAll = ""
    private val noticeTargets = mutableMapOf<String, View>()
    @Volatile private var lastIfaceRaw = ""
    @Volatile private var lastPortalRaw = ""
    @Volatile private var lastQosRaw = ""
    @Volatile private var doctorFails = -1
    @Volatile private var doctorWarns = -1
    @Volatile private var quotaWarning = false
    @Volatile private var pendingExportJson: String? = null
    @Volatile private var pendingExportPartial: List<String> = emptyList()
    @Volatile private var lastIfaceUp: Boolean? = null
    private val reactivating = java.util.concurrent.atomic.AtomicBoolean(false)
    private lateinit var dashPermBox: LinearLayout
    private lateinit var dashPermSummary: TextView
    private var dashPermSignature: String? = null
    private lateinit var aboutPermBox: LinearLayout
    private var aboutPermSignature: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val savedPrefs = getSharedPreferences("scgkeg", MODE_PRIVATE)
        lang = savedPrefs.getString("lang", null)
            ?: if (savedPrefs.contains("plain_ar"))
                if (savedPrefs.getBoolean("plain_ar", true)) "ar-EG" else "en"
            // Existing install from the Arabic-default era that never
            // toggled language has no plain_ar either; other saved
            // state proves it is not a fresh install, so it keeps
            // Arabic instead of silently flipping to English.
            else if (listOf("root_ok", "engine_ready", "shizuku_uid",
                    "supervisor_was_running", "supervisor_desired")
                    .any { savedPrefs.contains(it) }) "ar-EG"
            else "en" // fresh install: English is the base language
        if (!savedPrefs.contains("lang"))
            savedPrefs.edit().putString("lang", lang)
                .putBoolean("plain_ar", lang == "ar-EG").apply()
        visualIdentity = UiIdentity.from(savedPrefs.getString("ui_identity", "legacy"))
        navigationStyle = UiNavigation.from(savedPrefs.getString("ui_navigation", "tabs"))
        val savedPageVersion = savedPrefs.getInt("ui_page_version", 0)
        val savedSection = savedPrefs.getInt("ui_current_section", 0)
        currentSection = if (savedPageVersion >= 1) savedSection.coerceIn(0, 8)
            else when (savedSection) {
                0 -> 0 // Dashboard -> Overview
                1 -> 2 // Devices stays Devices
                2 -> 1 // Limits -> Bandwidth
                3 -> 3 // Portal stays Portal
                4 -> 6 // Diagnostics -> Admin
                5 -> 7 // About -> Settings
                else -> 0
            }
        if (savedPageVersion < 1)
            savedPrefs.edit().putInt("ui_page_version", 1).apply()
        liveEnabled = prefs().getBoolean("live_enabled", true)
        liveIntervalSec = prefs().getInt("live_interval_sec", 3)
            .takeIf { it in listOf(2, 3, 5, 10) } ?: 3
        setContentView(buildUi())
        // Migrate a legacy plaintext Wi-Fi password into the
        // keystore vault before anything reads it (M19). Failure
        // leaves the plaintext for a later retry and the QR card
        // says so; it is never silently claimed encrypted.
        SecretVault.migratePlaintext(prefs(), "wifi_password")
        val lockDecision = AppLock.onActivityCreated(prefs())
        applyLockDecision(lockDecision, autoBiometric = true)
        restoreCachedState()
        updatePermRows()
        Shizuku.addRequestPermissionResultListener(shizukuPermListener)
        // Binder delivery is asynchronous; without these listeners the chip
        // froze on whatever pingBinder() said during onCreate.
        Shizuku.addBinderReceivedListenerSticky(shizukuBinderListener)
        Shizuku.addBinderDeadListener(shizukuDeadListener)
        refreshPrivilege()
    }

    private val shizukuPermListener =
        Shizuku.OnRequestPermissionResultListener { _, _ -> refreshPrivilege() }
    private val shizukuBinderListener =
        Shizuku.OnBinderReceivedListener { refreshPrivilege() }
    private val shizukuDeadListener =
        Shizuku.OnBinderDeadListener { refreshPrivilege() }

    override fun onDestroy() {
        // Language/live changes recreate the activity; without removal
        // every recreate leaked an activity + view tree via Shizuku.
        try { Shizuku.removeRequestPermissionResultListener(shizukuPermListener) }
        catch (_: Exception) {}
        try { Shizuku.removeBinderReceivedListener(shizukuBinderListener) }
        catch (_: Exception) {}
        try { Shizuku.removeBinderDeadListener(shizukuDeadListener) }
        catch (_: Exception) {}
        liveHandler.removeCallbacks(liveTick)
        liveHandler.removeCallbacks(liveAgeTick)
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        foreground = true
        // Privacy lock decisions come only from AppLock's state
        // machine (M21): backgrounding stamps monotonic time even
        // mid-auth and invalidates the auth token, so a cancelled
        // prompt or slow verification can never unlock afterwards.
        applyLockDecision(AppLock.onActivityForeground(prefs()),
            autoBiometric = true)
        if (::shizukuChip.isInitialized) refreshPrivilege()
        // Live: instant refresh on return, then poll while foreground.
        liveHandler.removeCallbacks(liveTick)
        liveHandler.removeCallbacks(liveAgeTick)
        if (liveEnabled && rootOk && engineReady) refreshStatus(live = true)
        liveHandler.postDelayed(liveTick, liveIntervalSec * 1000L)
        liveHandler.post(liveAgeTick)
    }

    override fun onPause() {
        // No polling in background / screen off: battery honesty.
        foreground = false
        applyLockDecision(AppLock.onActivityPause(prefs()),
            autoBiometric = false)
        liveHandler.removeCallbacks(liveTick)
        liveHandler.removeCallbacks(liveAgeTick)
        super.onPause()
    }

    override fun onStop() {
        // Always stamps background time in AppLock, even while
        // authenticating, and covers the UI for recents.
        applyLockDecision(AppLock.onActivityStop(prefs()),
            autoBiometric = false)
        super.onStop()
    }

    /** Live indicator: green dot + age, or plain stale/off reason. */
    private fun updateLiveIndicator() {
        if (!::liveText.isInitialized) return
        val ageSec = if (lastLiveOkAt == 0L) -1
            else (System.currentTimeMillis() - lastLiveOkAt) / 1000
        liveText.text = when {
            !liveEnabled -> tr("⏸ Live updates off — enable on the Appearance page or tap Refresh status.")
            !rootOk || !engineReady -> tr("⏸ Live waiting for root + engine — enable them and it runs by itself.")
            ageSec < 0 -> tr("● Live — first read in progress…")
            liveFailures > 0 -> tr("⚠️ Last successful update ${ageSec}s ago — reads failing, retrying slowly.")
            ageSec <= liveIntervalSec + 2 -> tr("● Live — updated ${ageSec}s ago, no manual refresh needed.")
            else -> tr("⚠️ Last updated ${ageSec}s ago.")
        }
        if (::liveStateText.isInitialized) liveStateText.text = liveText.text
    }

    // ---- design helpers ---------------------------------------------------

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    private fun isNightMode(): Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    private fun color(id: Int): Int {
        val name = try { resources.getResourceEntryName(id) } catch (_: Exception) { "" }
        return UiCustomization.color(visualIdentity, isNightMode(), name) ?: getColor(id)
    }

    private fun toast(msg: String) =
        Toast.makeText(this, I18n.tr(msg, lang), Toast.LENGTH_LONG).show()

    private fun roundedBg(fill: Int, radiusDp: Int, stroke: Int? = null): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            val identityRadius = if (radiusDp <= 0 || radiusDp >= 999) radiusDp
                else UiCustomization.cornerRadius(visualIdentity, radiusDp)
            cornerRadius = dp(identityRadius).toFloat()
            setColor(fill)
            if (stroke != null) setStroke(dp(1), stroke)
        }

    private fun icon(id: Int, sizeDp: Int = 22, tint: Int = R.color.primary): ImageView =
        ImageView(this).apply {
            setImageResource(id)
            drawable?.mutate()?.setTint(color(tint))
            layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
            contentDescription = null
        }

    private fun text(s: String, size: Float, colorId: Int = R.color.on_surface,
                     bold: Boolean = false): TextView = TextView(this).apply {
        text = I18n.tr(s, lang); textSize = size; setTextColor(color(colorId))
        typeface = when {
            visualIdentity == UiIdentity.TERMINAL && size >= 16f ->
                Typeface.create(Typeface.MONOSPACE, if (bold) Typeface.BOLD else Typeface.NORMAL)
            visualIdentity == UiIdentity.FIELD && bold ->
                Typeface.create(Typeface.SERIF, Typeface.BOLD)
            bold -> Typeface.DEFAULT_BOLD
            else -> typeface
        }
        setLineSpacing(0f, 1.15f)
    }

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = roundedBg(color(R.color.surface), 16, color(R.color.outline))
        setPadding(dp(16), dp(14), dp(16), dp(14))
        elevation = dp(UiCustomization.cardElevationDp(visualIdentity)).toFloat()
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(12) }
    }

    private fun sectionHeader(iconId: Int, title: String): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(icon(iconId))
            addView(text(title, 17f, bold = true).apply {
                setPadding(dp(10), 0, 0, 0)
            })
        }

    private fun chip(label: String): TextView = TextView(this).apply {
        text = I18n.tr(label, lang); textSize = 12f; typeface = Typeface.DEFAULT_BOLD
        setTextColor(color(R.color.on_surface_muted))
        background = roundedBg(color(R.color.surface_variant), 999)
        setPadding(dp(10), dp(4), dp(10), dp(4))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(8); marginEnd = dp(8) }
    }

    private fun setChip(chip: TextView, label: String, state: Int) {
        // state: 0 neutral, 1 ok, 2 warn, 3 error
        chip.text = I18n.tr(label, lang)
        val (bg, fg) = when (state) {
            1 -> R.color.primary_container to R.color.on_primary_container
            2 -> R.color.warning_container to R.color.warning
            3 -> R.color.warning_container to R.color.error
            else -> R.color.surface_variant to R.color.on_surface_muted
        }
        chip.background = roundedBg(color(bg), 999)
        chip.setTextColor(color(fg))
    }

    private fun button(label: String, iconId: Int? = null, primary: Boolean = false,
                       rootOnly: Boolean = false, onClick: () -> Unit): Button =
        Button(this).apply {
            text = I18n.tr(label, lang); textSize = 14f; isAllCaps = false
            typeface = Typeface.DEFAULT_BOLD
            minHeight = dp(48); minimumHeight = dp(48)
            setPadding(dp(16), dp(8), dp(16), dp(8))
            if (primary) {
                background = roundedBg(color(R.color.primary), 12)
                setTextColor(color(R.color.on_primary))
            } else {
                background = roundedBg(color(R.color.surface), 12, color(R.color.outline))
                setTextColor(color(R.color.on_surface))
            }
            if (iconId != null) {
                val d = getDrawable(iconId)?.mutate()
                d?.setTint(color(if (primary) R.color.on_primary else R.color.primary))
                d?.setBounds(0, 0, dp(20), dp(20))
                setCompoundDrawables(d, null, null, null)
                compoundDrawablePadding = dp(8)
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10); marginEnd = dp(8) }
            setOnClickListener { onClick() }
            if (rootOnly) { isEnabled = false; alpha = 0.45f; rootOnlyButtons.add(this) }
        }

    private fun row(vararg views: View): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        views.forEach { addView(it) }
    }

    private fun rateInput(hint: String): EditText = EditText(this).apply {
        this.hint = I18n.tr(hint, lang)
        inputType = InputType.TYPE_CLASS_TEXT
        textSize = 15f
        setTextColor(color(R.color.on_surface))
        setHintTextColor(color(R.color.on_surface_muted))
        background = roundedBg(color(R.color.surface_variant), 12, color(R.color.outline))
        setPadding(dp(14), dp(10), dp(14), dp(10))
        minHeight = dp(48)
        layoutParams = LinearLayout.LayoutParams(dp(140), ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = dp(10); marginEnd = dp(8) }
    }

    private fun codeText(initial: String): TextView = TextView(this).apply {
        textSize = 12f; typeface = Typeface.MONOSPACE
        setTextColor(color(R.color.code_text))
        background = roundedBg(color(R.color.code_bg), 12)
        setPadding(dp(14), dp(12), dp(14), dp(12))
        setTextIsSelectable(true)
        text = I18n.tr(initial, lang)
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(12) }
    }

    /** Plain-language summary block shown above raw output. */
    private fun plainView(initial: String): TextView = TextView(this).apply {
        textSize = 14f
        setTextColor(color(R.color.on_surface))
        background = roundedBg(color(R.color.primary_container), 12)
        setPadding(dp(14), dp(12), dp(14), dp(12))
        setLineSpacing(0f, 1.2f)
        text = initial
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(12) }
    }

    private fun plainWaiting(): String =
        "ℹ️ " + tr("Not read yet. Enable root on the Dashboard, then refresh.")

    /**
     * Output block: verbatim raw output inside a collapsed
     * "technical details" expandable, and directly BELOW the code
     * lines the meaning of that reading in simple language. There is
     * deliberately no plain-summary block above the code any more:
     * warnings/notices live only in the grouped card at the top of
     * each page (general group on the Dashboard), and the meaning
     * below the code is deduplicated against those notices.
     */
    private fun outputBlock(code: TextView): LinearLayout {
        val meaning = plainView(meaningText(plainWaiting()))
        meaningOf[code] = meaning
        val (details, detailsBody) = expandable(R.drawable.ic_logs,
            "Technical details (raw output)")
        detailsBody.addView(code)
        detailsBody.addView(meaning)
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(details)
        }
    }

    private fun normalizeNoticeLine(line: String): String =
        line.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

    /** Simple-language meaning lines with every line already shown
     *  in the grouped notices removed, so nothing repeats. */
    private fun dedupedMeaning(summary: String): String {
        val noticeNorm = currentNoticeTexts.map { normalizeNoticeLine(it) }
            .filter { it.length > 12 }
        val kept = summary.lineSequence().map { it.trim() }
            .filter { it.isNotEmpty() }
            .filter { line ->
                val n = normalizeNoticeLine(line)
                n.length <= 12 || noticeNorm.none { notice ->
                    n == notice || n.contains(notice) || notice.contains(n)
                }
            }.toList()
        return if (kept.isEmpty())
            tr("The current warnings and notices for this reading are grouped at the top of the page; the code above is the exact engine evidence.")
        else kept.joinToString("\n")
    }

    private fun meaningText(plain: String): String =
        "💡 " + tr("Meaning of the code above, in simple language:") + "\n" +
            dedupedMeaning(plain)

    private fun setPlain(code: TextView, label: String, result: ShellResult) {
        if (!meaningOf.containsKey(code)) return
        lastPlain[code] = label to result
        val summary = plainText(Plain.explain(label, result, plainAr))
        meaningOf[code]?.text = meaningText(summary)
    }

    /** Re-render meanings after notices change so dedupe stays exact. */
    private fun refreshMeanings() {
        for ((code, pair) in lastPlain) {
            val summary = plainText(Plain.explain(pair.first, pair.second, plainAr))
            meaningOf[code]?.text = meaningText(summary)
        }
    }

    /** Keep meaning-under-code in sync on waiting states. */
    private fun setPlainWaiting(code: TextView) {
        meaningOf[code]?.text = meaningText(plainWaiting())
    }

    private fun statCard(iconId: Int, label: String): Pair<LinearLayout, TextView> {
        val value = text("—", 15f, bold = true).apply { setPadding(0, dp(6), 0, 0) }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg(color(R.color.surface_variant), 14)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            addView(row(icon(iconId, 20), text(label, 12f, R.color.on_surface_muted, bold = true)
                .apply { setPadding(dp(8), 0, 0, 0) }))
            addView(value)
        }
        return box to value
    }

    /**
     * Expandable detail block: a tappable header (icon + title + chevron)
     * over a body container. Collapsed by default; the chevron rotates and
     * the parent animates the size change. [onFirstExpand] runs once, the
     * first time the user opens it (lazy engine reads live there).
     */
    private fun expandable(iconId: Int, title: String, expandedByDefault: Boolean = false,
                           onFirstExpand: (() -> Unit)? = null,
                           onToggle: ((Boolean) -> Unit)? = null): Pair<LinearLayout, LinearLayout> {
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (expandedByDefault) View.VISIBLE else View.GONE
        }
        val chevron = icon(R.drawable.ic_expand, 24, R.color.on_surface_muted).apply {
            rotation = if (expandedByDefault) 180f else 0f
        }
        var fired = expandedByDefault
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48)
            isClickable = true
            isFocusable = true
            contentDescription = title
            addView(icon(iconId))
            addView(text(title, 15f, bold = true).apply {
                setPadding(dp(10), 0, 0, 0)
                layoutParams = LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            addView(chevron)
            setOnClickListener {
                val opening = body.visibility != View.VISIBLE
                body.visibility = if (opening) View.VISIBLE else View.GONE
                chevron.animate().rotation(if (opening) 180f else 0f).setDuration(180).start()
                onToggle?.invoke(opening)
                if (opening && !fired) { fired = true; onFirstExpand?.invoke() }
            }
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutTransition = LayoutTransition().apply {
                enableTransitionType(LayoutTransition.CHANGING)
                setDuration(180)
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
            addView(header)
            addView(body)
            tag = body
        }
        return container to body
    }

    private fun setBusy(busy: Boolean) {
        runOnUiThread {
            busyCount = (busyCount + if (busy) 1 else -1).coerceAtLeast(0)
            busyBar.visibility = if (busyCount > 0) View.VISIBLE else View.INVISIBLE
        }
    }

    private fun rootHintText(): String = tr(
        "Needs root + installed engine. Without root these controls stay " +
            "disabled; Shizuku as shell is monitor-only, but Shizuku running " +
            "as root (uid=0) gives full control.")

    private fun rootHint(): TextView = text(rootHintText(),
        12f, R.color.on_surface_muted).apply {
        setPadding(0, dp(10), 0, 0)
        hintViews.add(this)
    }

    // ---- UI construction: independent identity + navigation systems --------

    private data class NavigationPage(val icon: Int, val label: String)

    private fun navigationPages() = listOf(
        NavigationPage(R.drawable.ic_dashboard, "Overview"),
        NavigationPage(R.drawable.ic_speed, "Bandwidth"),
        NavigationPage(R.drawable.ic_devices, "Devices"),
        NavigationPage(R.drawable.ic_portal, "Portal"),
        NavigationPage(R.drawable.ic_speed, "Traffic"),
        NavigationPage(R.drawable.ic_speed, "Quotas"),
        NavigationPage(R.drawable.ic_doctor, "Diagnostics"),
        NavigationPage(R.drawable.ic_settings, "Settings"),
        NavigationPage(R.drawable.ic_info, "Appearance")
    )

    private fun navigationItem(index: Int, style: UiNavigation): LinearLayout {
        val page = navigationPages()[index]
        val lane = style == UiNavigation.LANES
        val item = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            minimumHeight = dp(52)
            isClickable = true
            isFocusable = true
            contentDescription = tr(page.label)
            if (lane) {
                addView(text(page.label, 13f, R.color.on_surface_muted, bold = true).apply {
                    gravity = Gravity.CENTER
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    setPadding(dp(12), dp(8), dp(12), dp(8))
                })
                background = roundedBg(color(R.color.surface_variant), 999)
            } else {
                addView(icon(page.icon, if (style == UiNavigation.RAIL) 22 else 23,
                    R.color.on_surface_muted))
                addView(text(page.label, if (style == UiNavigation.RAIL) 10f else 11f,
                    R.color.on_surface_muted, bold = true).apply {
                    gravity = Gravity.CENTER
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    setPadding(0, dp(2), 0, 0)
                })
            }
            setOnClickListener { selectSection(index) }
        }
        item.layoutParams = when (style) {
            UiNavigation.TABS -> LinearLayout.LayoutParams(
                dp(76), ViewGroup.LayoutParams.WRAP_CONTENT)
            UiNavigation.RAIL -> LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(68)).apply {
                topMargin = dp(3); bottomMargin = dp(3)
            }
            UiNavigation.LANES -> LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginStart = dp(4); marginEnd = dp(4)
            }
            UiNavigation.DOCK -> LinearLayout.LayoutParams(
                dp(68), ViewGroup.LayoutParams.WRAP_CONTENT)
            UiNavigation.SELECTOR -> LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        navItems.add(item)
        return item
    }

    private fun horizontalNavigation(style: UiNavigation, dock: Boolean): View =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundedBg(color(R.color.surface), 0)
            if (dock) elevation = dp(3).toFloat()
            setPadding(dp(4), dp(5), dp(4), dp(7))
            val strip = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                navigationPages().indices.forEach {
                    addView(navigationItem(it, style))
                }
            }
            val scroll = HorizontalScrollView(this@MainActivity).apply {
                isFillViewport = false
                isHorizontalFadingEdgeEnabled = true
                setFadingEdgeLength(dp(20))
                clipToPadding = false
                addView(strip)
            }
            horizontalNavScroll = scroll
            addView(scroll, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

    private fun railNavigation(): View = ScrollView(this).apply {
        isFillViewport = true
        isVerticalFadingEdgeEnabled = true
        setFadingEdgeLength(dp(16))
        setPadding(dp(4), dp(8), dp(4), dp(8))
        val strip = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL
            navigationPages().indices.forEach { addView(navigationItem(it, UiNavigation.RAIL)) }
        }
        addView(strip)
    }

    private fun lanesNavigation(): View = HorizontalScrollView(this).apply {
        this@MainActivity.horizontalNavScroll = this
        isFillViewport = false
        isHorizontalFadingEdgeEnabled = true
        setFadingEdgeLength(dp(16))
        clipToPadding = false
        setPadding(dp(8), dp(4), dp(8), dp(2))
        val strip = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            navigationPages().indices.forEach { addView(navigationItem(it, UiNavigation.LANES)) }
        }
        addView(strip)
    }

    private fun selectorNavigation(): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(16), dp(2), dp(16), dp(4))
        addView(text("Go to section", 13f, R.color.on_surface_muted, bold = true),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val labels = navigationPages().map { tr(it.label) }
        val spinner = Spinner(this@MainActivity).apply {
            adapter = ArrayAdapter(this@MainActivity,
                android.R.layout.simple_spinner_item, labels).also {
                it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            }
            background = roundedBg(color(R.color.surface), 12, color(R.color.outline))
            setPadding(dp(10), dp(4), dp(10), dp(4))
            contentDescription = tr("Go to section")
            setSelection(currentSection, false)
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: View?,
                                           position: Int, id: Long) {
                    if (position != currentSection) selectSection(position)
                }
                override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            }
        }
        navSpinner = spinner
        addView(spinner, LinearLayout.LayoutParams(dp(190), dp(48)))
    }

    private fun buildUi(): View {
        navItems.clear()
        navSpinner = null
        horizontalNavScroll = null
        val rootLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(color(R.color.bg))
            layoutDirection = if (I18n.lang(lang).rtl) View.LAYOUT_DIRECTION_RTL
                else View.LAYOUT_DIRECTION_LTR
        }

        // Header (always visible)
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(20), dp(16), dp(4))
            addView(row(
                ImageView(this@MainActivity).apply {
                    setImageResource(R.mipmap.ic_launcher)
                    layoutParams = LinearLayout.LayoutParams(dp(52), dp(52))
                    contentDescription = "SCGKEG"
                },
                LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(14), 0, 0, 0)
                    addView(text("SCGKEG", 26f, bold = true))
                    addView(TextView(this@MainActivity).apply {
                        text = "by GEKA"
                        textSize = 15f
                        setTextColor(color(R.color.brand_green))
                        typeface = Typeface.create("cursive", Typeface.ITALIC)
                        letterSpacing = 0.02f
                        includeFontPadding = false
                        textDirection = View.TEXT_DIRECTION_LTR
                        setPadding(dp(82), 0, 0, dp(2))
                    })
                    addView(text("Hotspot traffic control", 14f, R.color.on_surface_muted))
                }
            ))
            busyBar = ProgressBar(this@MainActivity, null,
                android.R.attr.progressBarStyleHorizontal).apply {
                isIndeterminate = true
                visibility = View.INVISIBLE
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(4)).apply { topMargin = dp(10) }
            }
            addView(busyBar)
        }
        rootLayout.addView(header)

        // All nine page trees remain attached, preserving forms and scroll positions.
        val frame = FrameLayout(this)
        sections.clear()
        sections.add(sectionScroll(buildDashboard()))
        sections.add(sectionScroll(buildBandwidth()))
        sections.add(sectionScroll(buildDevices()))
        sections.add(sectionScroll(buildPortal()))
        sections.add(sectionScroll(buildTraffic()))
        sections.add(sectionScroll(buildQuotas()))
        sections.add(sectionScroll(buildAdmin()))
        sections.add(sectionScroll(buildSettings()))
        sections.add(sectionScroll(buildAppearance()))
        sections.forEachIndexed { i, v ->
            v.visibility = if (i == currentSection) View.VISIBLE else View.GONE
            frame.addView(v)
        }

        when (navigationStyle) {
            UiNavigation.RAIL -> {
                val body = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                body.addView(railNavigation(), LinearLayout.LayoutParams(dp(78),
                    ViewGroup.LayoutParams.MATCH_PARENT))
                body.addView(frame, LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.MATCH_PARENT, 1f))
                rootLayout.addView(body, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            }
            UiNavigation.LANES -> {
                rootLayout.addView(lanesNavigation(), LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                rootLayout.addView(frame, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            }
            UiNavigation.SELECTOR -> {
                rootLayout.addView(selectorNavigation(), LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                rootLayout.addView(frame, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            }
            UiNavigation.TABS, UiNavigation.DOCK -> {
                rootLayout.addView(frame, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
                rootLayout.addView(horizontalNavigation(navigationStyle,
                    dock = navigationStyle == UiNavigation.DOCK), LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            }
        }
        selectSection(currentSection)
        lockOverlay = buildLockOverlay()
        window.statusBarColor = color(R.color.bg)
        window.navigationBarColor = color(R.color.bg)
        return FrameLayout(this).apply {
            addView(rootLayout)
            addView(lockOverlay)
        }
    }

    private fun sectionScroll(page: LinearLayout): ScrollView = ScrollView(this).apply {
        setBackgroundColor(color(R.color.bg))
        isFillViewport = true
        layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        addView(page)
    }

    private fun sectionPage(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(8), dp(16), dp(28))
    }

    private fun selectSection(index: Int) {
        if (sections.isEmpty()) return
        currentSection = index.coerceIn(0, sections.lastIndex)
        prefs().edit().putInt("ui_current_section", currentSection).apply()
        sections.forEachIndexed { i, v ->
            v.visibility = if (i == currentSection) View.VISIBLE else View.GONE
        }
        navItems.forEachIndexed { i, item ->
            val selected = i == currentSection
            val dockSelected = selected && navigationStyle == UiNavigation.DOCK
            val iconTint = if (dockSelected) R.color.on_primary else if (selected)
                R.color.primary else R.color.on_surface_muted
            val labelTint = if (dockSelected) R.color.on_primary else if (selected)
                R.color.on_primary_container else R.color.on_surface_muted
            if (item.childCount == 2) {
                (item.getChildAt(0) as ImageView).drawable?.mutate()?.setTint(color(iconTint))
                (item.getChildAt(1) as TextView).setTextColor(color(labelTint))
            } else {
                (item.getChildAt(0) as TextView).setTextColor(color(labelTint))
            }
            item.background = when {
                selected && dockSelected -> roundedBg(color(R.color.primary), 14)
                selected -> roundedBg(color(R.color.primary_container), 14)
                navigationStyle == UiNavigation.LANES ->
                    roundedBg(color(R.color.surface_variant), 999)
                else -> null
            }
        }
        navSpinner?.let { if (it.selectedItemPosition != currentSection)
            it.setSelection(currentSection, false) }
        if (navigationStyle == UiNavigation.TABS ||
            navigationStyle == UiNavigation.DOCK ||
            navigationStyle == UiNavigation.LANES) {
            horizontalNavScroll?.post { scrollActiveNavigationItemIntoView() }
        }
        // Switching tabs reads that tab's data immediately, live.
        if (foreground && liveEnabled && rootOk && engineReady)
            refreshStatus(live = true)
        // Portal open auto-reads the hotspot config (M17) so the
        // join QR is not silently stale; typed-but-unsaved edits
        // are never overwritten by the read.
        if (currentSection == 3 && foreground) refreshWifiConfig(auto = true)
    }

    private fun scrollActiveNavigationItemIntoView() {
        val scroll = horizontalNavScroll ?: return
        val item = navItems.getOrNull(currentSection) ?: return
        if (scroll.width <= 0 || item.width <= 0) return
        item.requestRectangleOnScreen(Rect(0, 0, item.width, item.height), true)
    }

    // ---- Dashboard --------------------------------------------------------

    private fun buildDashboard(): LinearLayout {
        val page = sectionPage()
        page.addView(text(
            "Standalone app fork of the SCGKEG engine. Independent from the KernelSU module.",
            13f, R.color.on_surface_muted))

        page.addView(buildNoticesCard())

        page.addView(card().apply {
            addView(sectionHeader(R.drawable.ic_root, "Privileges"))
            rootChip = chip("Root: unknown")
            shizukuChip = chip("Shizuku: unknown")
            addView(row(rootChip, shizukuChip))
            privilegeText = text("", 14f).apply { setPadding(0, dp(10), 0, 0) }
            addView(privilegeText)
            enableButton = button("Enable root + install engine", R.drawable.ic_root, primary = true) { enableRoot() }
            noticeTargets["root"] = enableButton
            shizukuButton = button("Request Shizuku", R.drawable.ic_bolt) { requestShizuku() }
            addView(row(enableButton, shizukuButton))
            val (details, detailsBody) = expandable(R.drawable.ic_info, "What each privilege can do")
            detailsBody.addView(text(
                "Root (CAP_NET_ADMIN): full control — tc HTB download shaping, " +
                    "iptables upload policing and portal rules, supervisor, doctor.\n\n" +
                    "Shizuku: power depends on how it was started. As shell " +
                    "(uid 2000) it is monitor-only — no CAP_NET_ADMIN, cannot " +
                    "write tc/iptables or limit hotspot clients, only read " +
                    "tethering and neighbour state. Started via root (uid 0) " +
                    "it has full root power and engine commands run through " +
                    "it. The chip above shows the real uid.\n\n" +
                    "The app engine keeps its own state under /data/adb/scgkeg-app and " +
                    "never reads or writes the KernelSU module's state. Do not run app " +
                    "limits and module limits on the same hotspot at the same time.",
                13f, R.color.on_surface_muted).apply { setPadding(0, dp(4), 0, dp(6)) })
            addView(details)
        })

        page.addView(buildPermissionsCard())

        page.addView(card().apply {
            addView(sectionHeader(R.drawable.ic_dashboard, "Status"))
            val (hotBox, hotVal) = statCard(R.drawable.ic_wifi, "HOTSPOT")
            val (gwBox, gwVal) = statCard(R.drawable.ic_portal, "GATEWAY")
            hotspotValue = hotVal; gatewayValue = gwVal
            addView(row(hotBox, View(this@MainActivity).apply {
                layoutParams = LinearLayout.LayoutParams(dp(10), 1)
            }, gwBox).apply { setPadding(0, dp(12), 0, 0) })
            val (porBox, porVal) = statCard(R.drawable.ic_portal, "PORTAL")
            val (supBox, supVal) = statCard(R.drawable.ic_play, "SUPERVISOR")
            portalValue = porVal; supervisorValue = supVal
            addView(row(porBox, View(this@MainActivity).apply {
                layoutParams = LinearLayout.LayoutParams(dp(10), 1)
            }, supBox).apply { setPadding(0, dp(10), 0, 0) })
            updatedText = text("Not read yet — enable root, then refresh.",
                12f, R.color.on_surface_muted).apply { setPadding(0, dp(10), 0, 0) }
            addView(updatedText)
            liveText = text("Live updates", 12f, R.color.primary, bold = true)
                .apply { setPadding(0, dp(6), 0, 0) }
            addView(liveText)
            val startSupBtn = button("Start supervisor", R.drawable.ic_play, rootOnly = true) { startSupervisorUi() }
            noticeTargets["supervisor"] = startSupBtn
            noticeTargets["status"] = this
            addView(row(
                button("Refresh status", R.drawable.ic_refresh, primary = true, rootOnly = true) { refreshStatus() },
                startSupBtn
            ))
            addView(row(
                button("Shizuku monitor read", R.drawable.ic_bolt) { shizukuRead(dashOutput) },
                button("⏹ Stop", R.drawable.ic_stop, rootOnly = true) { stopFlow() }
            ))
            val (qosDetails, qosBody) = expandable(R.drawable.ic_speed, "QoS status (engine, verbatim)")
            qosText = codeText("Not read yet.")
            qosBody.addView(outputBlock(qosText))
            addView(qosDetails)
            dashOutput = codeText("Engine output will appear here.")
            addView(outputBlock(dashOutput))
        })

        page.addView(card().apply {
            val (supDetails, supBody) = expandable(R.drawable.ic_play, "Supervisor and checks")
            supBody.addView(row(
                button("Supervisor status", R.drawable.ic_info, rootOnly = true) {
                    runEngine("supervisor status", dashOutput) { supervisorStatus() }
                },
                button("Stop supervisor", R.drawable.ic_stop, rootOnly = true) {
                    doStop(false)
                }
            ))
            supBody.addView(row(
                button("Connectivity test", R.drawable.ic_wifi, rootOnly = true) {
                    runEngine("connectivity test", dashOutput) {
                        Engine.run(shell, "connectivity.sh", "test", timeoutSec = 90)
                    }
                },
                button("Traffic proof (10s)", R.drawable.ic_speed, rootOnly = true) {
                    runEngine("traffic proof", dashOutput) {
                        Engine.run(shell, "proof.sh", "10", timeoutSec = 90)
                    }
                }
            ))
            val (offload, offloadBody) = expandable(R.drawable.ic_warning, "Tethering offload") {
                loadInto(dashOutput, "offload status") {
                    Engine.run(shell, "offload.sh", "status")
                }
            }
            offloadBody.addView(text(
                "Hardware tethering offload can bypass upload policing. " +
                    "Status is read from the engine; ensure applies the engine's " +
                    "own offload management (manage_offload setting).",
                12f, R.color.on_surface_muted).apply { setPadding(0, dp(4), 0, 0) })
            offloadBody.addView(row(
                button("Offload status", R.drawable.ic_info, rootOnly = true) {
                    runEngine("offload status", dashOutput) {
                        Engine.run(shell, "offload.sh", "status")
                    }
                },
                button("Ensure offload policy", R.drawable.ic_check, rootOnly = true) {
                    runEngine("offload ensure", dashOutput) {
                        Engine.run(shell, "offload.sh", "ensure")
                    }
                }
            ))
            supBody.addView(offload)
            val (kernel, kernelBody) = expandable(R.drawable.ic_logs, "Kernel QoS state (incl. IPv6)") {
                loadInto(dashOutput, "kernel-state") {
                    Engine.run(shell, "qos_engine.sh", "kernel-state")
                }
            }
            kernelBody.addView(text(
                "Live tc/iptables state as the engine reads it back, " +
                    "including IPv6 coverage. Verbatim engine output.",
                12f, R.color.on_surface_muted).apply { setPadding(0, dp(4), 0, dp(6)) })
            supBody.addView(kernel)
            addView(supDetails)
        })
        return page
    }

    // ---- Devices ----------------------------------------------------------

    private fun buildDevices(): LinearLayout {
        val page = sectionPage()
        page.addView(buildNoticesCard(1))
        page.addView(card().apply {
            noticeTargets["devices"] = this
            addView(sectionHeader(R.drawable.ic_devices, "Connected devices"))
            addView(text("Per-device limits are bound by MAC. Tap a device to " +
                "expand its details and limit controls.",
                13f, R.color.on_surface_muted).apply { setPadding(0, dp(8), 0, 0) })
            addView(row(
                button("Refresh devices", R.drawable.ic_refresh, primary = true, rootOnly = true) { refreshStatus() },
                button("Clear all limits", R.drawable.ic_stop, rootOnly = true) {
                    runEngine("clear device limits", devicesOutput) {
                        Engine.run(shell, "device_manager.sh", "clear")
                    }
                }
            ))
            addView(button("Copy all devices information", R.drawable.ic_copy) {
                copyText(lastDevicesCopyAll, "Copied all devices information.")
            })
            devicesEmpty = text(
                "No devices yet. Enable root on the Dashboard, then refresh.",
                14f, R.color.on_surface_muted).apply { setPadding(0, dp(10), 0, 0) }
            addView(devicesEmpty)
            devicesBox = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                layoutTransition = LayoutTransition().apply {
                    enableTransitionType(LayoutTransition.CHANGING)
                    setDuration(180)
                }
            }
            addView(devicesBox)
            addView(rootHint())
            devicesOutput = codeText("Engine output will appear here.")
            addView(outputBlock(devicesOutput))
        })
        return page
    }

    // ---- Bandwidth ---------------------------------------------------------

    private fun buildBandwidth(): LinearLayout {
        val page = sectionPage()
        page.addView(buildNoticesCard(1))
        page.addView(card().apply {
            noticeTargets["limits"] = this
            addView(sectionHeader(R.drawable.ic_speed, "Bandwidth"))

            val (downSec, downBody) = expandable(R.drawable.ic_download,
                "Global download limit")
            globalDownSec = downSec
            val downInput = rateInput("down e.g. 2M")
            globalDownInput = downInput
            downBody.addView(row(downInput))
            downBody.addView(row(button("Clear download limit", rootOnly = true) {
                runEngine("clear-global", limitsOutput) {
                    Engine.run(shell, "qos_engine.sh", "clear-global")
                }
            }))
            addView(downSec)

            val (upSec, upBody) = expandable(R.drawable.ic_upload,
                "Global upload limit")
            globalUpSec = upSec
            val upInput = rateInput("up e.g. 512k")
            globalUpInput = upInput
            upBody.addView(row(upInput))
            upBody.addView(row(button("Clear upload limit", rootOnly = true) {
                runEngine("clear-global-up", limitsOutput) {
                    Engine.run(shell, "qos_engine.sh", "clear-global-up")
                }
            }))
            upBody.addView(text(
                "Upload policing can be bypassed by hardware tethering offload on some " +
                    "devices; the engine status/doctor report says honestly whether it holds.",
                12f, R.color.on_surface_muted).apply { setPadding(0, dp(10), 0, 0) })
            addView(upSec)

            val (timedSec, timedBody) = expandable(R.drawable.ic_refresh,
                "Timed global limit")
            globalTimerSec = timedSec
            timedBody.addView(text("Apply a global download limit for a duration " +
                "(e.g. 30m, 2h), then the engine restores the previous policy.",
                13f, R.color.on_surface_muted).apply { setPadding(0, dp(8), 0, 0) })
            val timedRate = rateInput("rate e.g. 1M")
            val timedDur = rateInput("duration e.g. 30m")
            globalTimerRateInput = timedRate
            globalTimerDurInput = timedDur
            timedBody.addView(row(timedRate, timedDur))
            timedBody.addView(row(button("Cancel global timer", R.drawable.ic_stop,
                rootOnly = true) {
                runEngine("cancel global timer", limitsOutput) {
                    Engine.run(shell, "timers.sh", "cancel global")
                }
            }))
            addView(timedSec)

            val summaryView = plainView(globalApplySummary ?: "").apply {
                visibility = if (globalApplySummary != null)
                    View.VISIBLE else View.GONE
            }
            globalSummaryView = summaryView
            addView(button("Apply all changes", R.drawable.ic_check,
                primary = true, rootOnly = true) {
                val downText = downInput.text.toString().trim()
                val upText = upInput.text.toString().trim()
                val timerRate = timedRate.text.toString().trim()
                val timerDur = timedDur.text.toString().trim()
                val curDown = prefillBaseline["global:down"]
                    ?.removeSuffix("k")?.toLongOrNull()
                val curUp = prefillBaseline["global:up"]
                    ?.removeSuffix("k")?.toLongOrNull()
                val plans = mutableListOf<ApplyPlan>()
                plans += when {
                    downText.isEmpty() -> ApplyPlan(
                        "Global download limit", skipStatus = "empty")
                    rateKbps(downText) == null -> ApplyPlan(
                        "Global download limit", skipStatus = "failed",
                        reason = "Rate must look like 512, 512k or 1.5M")
                    rateKbps(downText) == curDown ->
                        ApplyPlan("Global download limit")
                    else -> ApplyPlan("Global download limit",
                        run = { Engine.run(shell, "qos_engine.sh",
                            "apply-global $downText") },
                        verify = {
                            val want = rateKbps(downText)
                            val got = shell.exec(
                                "sed -n 's/^LIMIT_KPS=//p' " +
                                    "${Engine.STATE_DIR}/data/global.conf 2>/dev/null | head -n 1",
                                timeoutSec = 15).output.trim()
                                .toLongOrNull()
                            if (got == want) null
                            else "saved LIMIT_KPS=$got, wanted $want"
                        })
                }
                plans += when {
                    upText.isEmpty() -> ApplyPlan(
                        "Global upload limit", skipStatus = "empty")
                    rateKbps(upText) == null -> ApplyPlan(
                        "Global upload limit", skipStatus = "failed",
                        reason = "Rate must look like 512, 512k or 1.5M")
                    rateKbps(upText) == curUp ->
                        ApplyPlan("Global upload limit")
                    else -> ApplyPlan("Global upload limit",
                        run = { Engine.run(shell, "qos_engine.sh",
                            "apply-global-up $upText") },
                        verify = {
                            val want = rateKbps(upText)
                            val got = shell.exec(
                                "sed -n 's/^LIMIT_KPS=//p' " +
                                    "${Engine.STATE_DIR}/data/global.up.conf 2>/dev/null | head -n 1",
                                timeoutSec = 15).output.trim()
                                .toLongOrNull()
                            if (got == want) null
                            else "saved LIMIT_KPS=$got, wanted $want"
                        })
                }
                // Timer last: a manual global apply cancels a running
                // timer in the engine, so a newly set timer must win.
                plans += when {
                    timerRate.isEmpty() && timerDur.isEmpty() -> ApplyPlan(
                        "Timed global limit", skipStatus = "empty")
                    timerRate.isEmpty() || timerDur.isEmpty() -> ApplyPlan(
                        "Timed global limit", skipStatus = "failed",
                        reason = "Timer needs both a rate and a duration")
                    rateKbps(timerRate) == null -> ApplyPlan(
                        "Timed global limit", skipStatus = "failed",
                        reason = "Rate must look like 512, 512k or 1.5M")
                    !timerDur.matches(Regex("[0-9]+[smhd]")) -> ApplyPlan(
                        "Timed global limit", skipStatus = "failed",
                        reason = "Duration must look like 30m or 2h")
                    else -> ApplyPlan("Timed global limit",
                        run = { Engine.run(shell, "timers.sh",
                            "global $timerRate $timerDur") })
                }
                applyAllUi("apply all global", limitsOutput,
                    summaryView, null, plans)
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(10) }
            })
            addView(summaryView)
            addView(rootHint())
            limitsOutput = codeText("Engine output will appear here.")
            addView(outputBlock(limitsOutput))
        })

        page.addView(card().apply {
            val (timers, timersBody) = expandable(R.drawable.ic_refresh, "Active timers") {
                loadInto(timersText, "timers list") {
                    Engine.run(shell, "timers.sh", "list")
                }
            }
            timersText = codeText("Expand to read active timers from the engine.")
            timersBody.addView(outputBlock(timersText))
            timersBody.addView(button("Refresh timers", R.drawable.ic_refresh,
                rootOnly = true) {
                loadInto(timersText, "timers list") {
                    Engine.run(shell, "timers.sh", "list")
                }
            })
            addView(timers)
        })
        return page
    }

    // ---- Quotas ------------------------------------------------------------

    private fun buildQuotas(): LinearLayout {
        val page = sectionPage()
        page.addView(buildNoticesCard(5))
        page.addView(card().apply {
            addView(sectionHeader(R.drawable.ic_speed, "Quotas"))
            // App-enforced global quota; its form and Apply action live
            // on this page, independently from bandwidth limits.
            val (gQuotaSec, gQuotaBody) = expandable(R.drawable.ic_speed,
                "Global quota")
            globalQuotaSec = gQuotaSec
            noticeTargets["quotas"] = gQuotaSec
            val gConf = AppQuota.get(this@MainActivity, "global")
            globalQuotaPeriod = when {
                gConf == null -> "daily"
                gConf.periodDays == 1 -> "daily"
                gConf.periodDays == 7 -> "weekly"
                gConf.periodDays == 30 -> "monthly"
                gConf.periodDays == 60 -> "twomonths"
                else -> "custom"
            }
            val gValues = listOf("daily", "weekly", "monthly",
                "twomonths", "custom")
            val gDown = rateInput("down MB (0 = unlimited)").apply {
                setText(gConf?.let { exactMbText(it.downBytes) } ?: "")
                layoutParams = LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                ).apply { topMargin = dp(10); marginEnd = dp(8) }
            }
            val gUp = rateInput("up MB (0 = unlimited)").apply {
                setText(gConf?.let { exactMbText(it.upBytes) } ?: "")
                layoutParams = LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                ).apply { topMargin = dp(10); marginEnd = dp(8) }
            }
            val gDays = rateInput("custom days e.g. 45").apply {
                setText(gConf?.takeIf {
                    it.periodDays !in listOf(1, 7, 30, 60) }
                    ?.periodDays?.toString() ?: "")
                layoutParams = LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                ).apply { topMargin = dp(10); marginEnd = dp(8) }
            }
            val gThr = rateInput("throttle e.g. 256k").apply {
                setText(gConf?.let { it.throttleKbps.toString() + "k" }
                    ?: "256k")
                layoutParams = LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                ).apply { topMargin = dp(10); marginEnd = dp(8) }
            }
            globalQuotaDownInput = gDown; globalQuotaUpInput = gUp
            globalQuotaThrInput = gThr; globalQuotaDaysInput = gDays
            prefillBaseline["global:qdown"] = gDown.text.toString()
            prefillBaseline["global:qup"] = gUp.text.toString()
            prefillBaseline["global:qthr"] = gThr.text.toString()
            prefillBaseline["global:qdays"] = gDays.text.toString()
            prefillBaseline["global:qperiod"] = globalQuotaPeriod
            fun syncGDays() {
                gDays.visibility = if (globalQuotaPeriod == "custom")
                    View.VISIBLE else View.GONE
            }
            val gSpinner = periodSpinner(
                listOf("Day", "Week", "Month (30 days)",
                    "Two months (60 days)", "Custom"),
                gValues.indexOf(globalQuotaPeriod)) { idx ->
                if (!globalQuotaSyncing) {
                    globalQuotaPeriod = gValues[idx]
                    syncGDays()
                }
            }
            globalQuotaSpinner = gSpinner
            syncGDays()
            val summaryView = plainView(applySummaries["global-quota"] ?: "").apply {
                visibility = if (applySummaries.containsKey("global-quota"))
                    View.VISIBLE else View.GONE
            }
            gQuotaBody.addView(row(gDown, gSpinner))
            gQuotaBody.addView(row(gUp, gDays))
            gQuotaBody.addView(row(gThr))
            gQuotaBody.addView(row(button("Clear global quota", rootOnly = true) {
                setBusy(true)
                io.execute {
                    val r = AppQuota.clear(this@MainActivity, shell,
                        "global", null)
                    setBusy(false)
                    runOnUiThread {
                        showOutput(quotaOutput, "global quota clear", r)
                        if (r.exitCode == 0) {
                            globalQuotaDownInput?.setText("")
                            globalQuotaUpInput?.setText("")
                            globalQuotaDaysInput?.setText("")
                            globalQuotaThrInput?.setText("256k")
                            globalQuotaPeriod = "daily"
                            globalQuotaSyncing = true
                            globalQuotaSpinner?.setSelection(0)
                            globalQuotaSyncing = false
                            prefillBaseline["global:qdown"] = ""
                            prefillBaseline["global:qup"] = ""
                            prefillBaseline["global:qdays"] = ""
                            prefillBaseline["global:qthr"] = "256k"
                            prefillBaseline["global:qperiod"] = "daily"
                            gDays.visibility = View.GONE
                            applySummaries.remove("global-quota")
                            summaryView.text = ""
                            summaryView.visibility = View.GONE
                        }
                    }
                    refreshStatus()
                }
            }))
            gQuotaBody.addView(text(
                "Global quota is enforced by the app itself (needs the supervisor and the app background service running). Its window is anchored, not calendar: it starts the day you set it (UTC), includes earlier usage that day, and rolls every period; the header shows the reset date. Download throttles when exceeded; upload is counted only. If a timer or block is running, firing is deferred until it ends and the Apply summary says so.",
                12f, R.color.on_surface_muted).apply {
                setPadding(0, dp(8), 0, 0)
            })
            addView(gQuotaSec)
            addView(text(
                "Empty fields stay unchanged, with explicit exceptions: a quota needs both amounts (fill both, or clear both), its throttle and custom days cannot be empty, and a timer needs both rate and duration. Those cases fail that section by name instead of silently guessing. Remove and Clear buttons are separate and really clear.",
                12f, R.color.on_surface_muted).apply { setPadding(0, dp(12), 0, 0) })
            addView(button("Apply", R.drawable.ic_check, primary = true,
                rootOnly = true) {
                applyAllUi("Apply", quotaOutput, summaryView, "global-quota",
                    listOf(globalQuotaApplyPlan()))
            })
            addView(summaryView)
            addView(rootHint())
            quotaOutput = codeText("Engine output will appear here.")
            addView(outputBlock(quotaOutput))
        })

        page.addView(card().apply {
            addView(text(
                "Per-device quotas are set in each device card on the Devices tab.",
                12f, R.color.on_surface_muted).apply { setPadding(0, dp(8), 0, 0) })
            val (quotas, quotasBody) = expandable(R.drawable.ic_info, "Quotas") {
                loadInto(quotasText, "quotas list") {
                    Engine.run(shell, "quotas.sh", "list")
                }
            }
            quotasText = codeText("Expand to read quotas from the engine.")
            quotasBody.addView(outputBlock(quotasText))
            quotasBody.addView(button("Refresh quotas", R.drawable.ic_refresh,
                rootOnly = true) {
                loadInto(quotasText, "quotas list") {
                    Engine.run(shell, "quotas.sh", "list")
                }
            })
            addView(quotas)
        })
        return page
    }

    private fun globalQuotaApplyPlan(): ApplyPlan {
        val gConfNow = AppQuota.get(this, "global")
            ?.takeIf { !it.clearPending }
        val gDownText = globalQuotaDownInput?.text?.toString()?.trim().orEmpty()
        val gUpText = globalQuotaUpInput?.text?.toString()?.trim().orEmpty()
        val gThrText = globalQuotaThrInput?.text?.toString()?.trim().orEmpty()
        val gDaysVal = globalQuotaDaysInput?.text?.toString()
            ?.trim()?.toIntOrNull()
        val gPeriodDays = when (globalQuotaPeriod) {
            "daily" -> 1; "weekly" -> 7; "monthly" -> 30
            "twomonths" -> 60; else -> gDaysVal
        }
        val gDownBytes = mbToBytes(gDownText)
        val gUpBytes = mbToBytes(gUpText)
        val gThrKbps = rateKbps(gThrText)
        val curDown = prefillBaseline["global:down"]
            ?.removeSuffix("k")?.toLongOrNull()
        val gNote = if (curDown != null && gThrKbps != null &&
            gThrKbps > curDown && gDownBytes != null && gDownBytes > 0)
            "Warning: this throttle is higher than the current global download limit, so firing would raise (widen) the limit, not lower it."
        else ""
        return when {
            gDownText.isEmpty() && gUpText.isEmpty() -> ApplyPlan(
                "Global quota", skipStatus = "empty")
            gDownText.isEmpty() || gUpText.isEmpty() -> ApplyPlan(
                "Global quota", skipStatus = "failed",
                reason = "Quota needs both amounts: fill both down and up (0 = unlimited), or clear both to leave it unchanged")
            gDownBytes == null || gUpBytes == null -> ApplyPlan(
                "Global quota", skipStatus = "failed",
                reason = "Quota must be MB numbers (0 = unlimited)")
            globalQuotaPeriod == "custom" && gDaysVal == null -> ApplyPlan(
                "Global quota", skipStatus = "failed",
                reason = "Custom days cannot be empty: enter 1 to 60 days")
            globalQuotaPeriod == "custom" && gDaysVal !in 1..60 -> ApplyPlan(
                "Global quota", skipStatus = "failed",
                reason = "Custom period must be 1 to 60 days")
            gThrText.isEmpty() && gDownBytes > 0 -> ApplyPlan(
                "Global quota", skipStatus = "failed",
                reason = "Throttle cannot be empty when a download quota is set: enter a rate like 256k")
            gDownBytes > 0 && gThrKbps == null -> ApplyPlan(
                "Global quota", skipStatus = "failed",
                reason = "Rate must look like 512, 512k or 1.5M")
            gConfNow != null && gPeriodDays != null &&
                gConfNow.periodDays == gPeriodDays &&
                gDownBytes == gConfNow.downBytes &&
                gUpBytes == gConfNow.upBytes &&
                (gThrKbps ?: 0) == gConfNow.throttleKbps ->
                ApplyPlan("Global quota", note = gNote)
            else -> ApplyPlan("Global quota",
                run = { AppQuota.set(this, shell, "global", gPeriodDays!!,
                    gDownBytes!!, gUpBytes!!, gThrKbps ?: 0, null) },
                note = gNote,
                verify = {
                    val now = AppQuota.get(this, "global")
                    if (now != null && !now.clearPending &&
                        now.periodDays == gPeriodDays &&
                        now.downBytes == gDownBytes &&
                        now.upBytes == gUpBytes) null
                    else "saved app quota does not match the form yet"
                })
        }
    }

    // ---- Portal -----------------------------------------------------------

    private fun buildPortal(): LinearLayout {
        val page = sectionPage()
        page.addView(buildNoticesCard(3))
        page.addView(card().apply {
            addView(sectionHeader(R.drawable.ic_portal, "Captive portal"))
            portalStateText = text("State: not read yet.", 14f, bold = true)
                .apply { setPadding(0, dp(10), 0, 0) }
            addView(portalStateText)
            noticeTargets["portal"] = portalStateText
            portalMethodText = text("Trial method: not read yet.",
                13f, R.color.on_surface_muted).apply { setPadding(0, dp(4), 0, 0) }
            addView(portalMethodText)
            addView(text(
                "Preview serves the registration page by link and QR without intercepting traffic. " +
                    "Blocking unregistered devices is a separate switch below and is " +
                    "open by default; the blocking gate always uses all-http-redirect, " +
                    "while the saved method below is for the one-device trial only. " +
                    "Fail-open: if the health check fails, the gate is removed first " +
                    "and verified, and a failed removal is reported instead of being " +
                    "called open. No server can force a guest phone to show the " +
                    "sign-in window.",
                12f, R.color.on_surface_muted).apply { setPadding(0, dp(10), 0, 0) })
            addView(row(
                button("Portal status", R.drawable.ic_refresh, primary = true, rootOnly = true) {
                    refreshPortal()
                },
                button("Enable", R.drawable.ic_play, rootOnly = true) {
                    runEngine("portal enable", portalOutput) {
                        Engine.run(shell, "portal.sh", "enable")
                    }
                },
                button("Disable", R.drawable.ic_stop, rootOnly = true) {
                    runEngine("portal disable", portalOutput) {
                        Engine.run(shell, "portal.sh", "disable")
                    }
                }
            ))
            addView(row(
                button("Registered devices", R.drawable.ic_devices, rootOnly = true) {
                    runEngine("portal list", portalOutput) {
                        Engine.run(shell, "portal.sh", "list")
                    }
                },
                button("Trial report", R.drawable.ic_info, rootOnly = true) {
                    runEngine("portal trial-report", portalOutput) {
                        Engine.run(shell, "portal.sh", "trial-report")
                    }
                }
            ))
            addView(rootHint())
        })

        // Internet for unregistered devices: GEKA's explicit switch.
        // Default open; the visual state follows engine truth
        // (status enforce= + state=), never the tap alone.
        page.addView(card().apply {
            addView(sectionHeader(R.drawable.ic_warning,
                "Internet for unregistered devices"))
            portalEnforceText = text("Not read yet.", 14f, bold = true)
                .apply { setPadding(0, dp(10), 0, 0) }
            addView(portalEnforceText)
            noticeTargets["portal-enforce"] = portalEnforceText
            addView(text(
                "Open: any device that joins gets internet directly; the " +
                    "registration page works by link and QR only. Blocked: an " +
                    "unregistered device gets no internet until it registers; " +
                    "whether its system shows the registration page by itself is " +
                    "its own decision and is not guaranteed, so the registration " +
                    "QR is the fallback. The gate always uses all-http-redirect. " +
                    "If the page server dies, health checks and the watchdog try " +
                    "to remove the gate and verify it (fail-open); a failed " +
                    "removal is shown as still possibly blocked, never as open. " +
                    "IPv6 may bypass if v6 blocking is incomplete, and strict " +
                    "Private DNS is cut while a guest is blocked.",
                13f, R.color.on_surface_muted).apply { setPadding(0, dp(8), 0, 0) })
            val openBtn = button("Open (default)", primary = true, rootOnly = true) {
                runEngine("portal enforce-set 0", portalOutput) {
                    Engine.run(shell, "portal.sh", "enforce-set 0")
                }
            }
            val blockBtn = button("Blocked until registered", rootOnly = true) {
                confirmEnforce()
            }
            portalEnforceOpenBtn = openBtn
            portalEnforceBlockBtn = blockBtn
            addView(row(openBtn, blockBtn))
            addView(text(
                "Warning: automatic sign-in appearance is not proven on this " +
                    "phone yet, and marking the trial below is your own report, " +
                    "not proof for every guest device. Run the one-device trial " +
                    "first; if the page did not appear by itself, guests can " +
                    "still use the QR codes below.",
                12f, R.color.on_surface_muted).apply { setPadding(0, dp(10), 0, 0) })
            var provenBtn: Button? = null
            fun refreshProven() {
                val proven = prefs().getBoolean("portal_trial_proven", false)
                provenBtn?.let { restyleToggle(it, proven) }
            }
            provenBtn = button("The trial showed the page on my device") {
                val now = !prefs().getBoolean("portal_trial_proven", false)
                prefs().edit().putBoolean("portal_trial_proven", now).apply()
                refreshProven()
            }
            addView(provenBtn!!)
            refreshProven()
        })

        // Two QR codes side by side: join Wi-Fi, then register.
        page.addView(buildQrCard())

        page.addView(card().apply {
            val (methodDetails, methodBody) = expandable(R.drawable.ic_settings, "Trial interception method")
            methodBody.addView(text("Saved method for the one-device trial only. " +
                "Tap one to save it; the engine validates it. The full blocking " +
                "gate always uses all-http-redirect, even if another trial " +
                "method is the one that worked.",
                13f, R.color.on_surface_muted).apply { setPadding(0, dp(8), 0, 0) })
            methodBody.addView(text(
                "No server can force a guest phone to show the sign-in window; " +
                    "that is the guest system decision. These methods make every " +
                    "signal say captive portal: plain HTTP is answered with the " +
                    "page, HTTPS fails fast, DNS stays honest. One device, two " +
                    "minutes, counters, then cleanup. Change one thing at a time.",
                13f, R.color.on_surface_muted).apply { setPadding(0, dp(8), 0, 0) })
            val methods = listOf("all-http-redirect", "redirect", "redirect-all",
                "probe", "probe-ips", "redirect-altport", "dnat-gateway",
                "dnat-loopback")
            var methodRow: LinearLayout? = null
            methods.forEachIndexed { i, method ->
                if (i % 2 == 0) {
                    methodRow = row()
                    methodBody.addView(methodRow)
                }
                methodRow?.addView(button(method, rootOnly = true) {
                    runEngine("portal method-set $method", portalOutput) {
                        Engine.run(shell, "portal.sh", "method-set $method")
                    }
                })
            }
            methodBody.addView(text(
                "all-http-redirect (recommended): every plain-HTTP request from " +
                    "the trial device goes to the page, registered devices are " +
                    "exempt first, DNS is allowed and counted, HTTPS is reset. " +
                    "redirect: only the documentation address 192.0.2.1 (safe " +
                    "baseline). redirect-all: every HTTP request, no companions. " +
                    "probe: redirect-all plus HTTPS reset. probe-ips: only known " +
                    "probe addresses (they move; diagnosis only). " +
                    "redirect-altport: page on port 8080 (is port 80 the problem?). " +
                    "dnat-gateway / dnat-loopback: same capture with a written " +
                    "destination address (diagnosis; a stale address breaks it).",
                12f, R.color.on_surface_muted).apply { setPadding(0, dp(10), 0, 0) })
            methodBody.addView(text(
                "How to tell it worked: reconnect the trial device without " +
                    "opening any link. Success is the sign-in notice appearing " +
                    "by itself, plus trial counters moving (redirect, DNS, " +
                    "HTTPS) and a page receipt from that device in the trial " +
                    "report. Counters moving with no notice means the capture " +
                    "works but the guest system stayed silent; try the other " +
                    "reply style below, then use the QR codes.",
                12f, R.color.on_surface_muted).apply { setPadding(0, dp(8), 0, 0) })
            // Probe reply style 200 / 302.
            portalReplyText = text("Probe reply: not read yet.",
                13f, bold = true).apply { setPadding(0, dp(12), 0, 0) }
            methodBody.addView(portalReplyText)
            methodBody.addView(text(
                "200 serves the page in place of the probe reply. 302 redirects " +
                    "the guest to the registration page address. Some phones " +
                    "answer one and ignore the other; the trial decides.",
                12f, R.color.on_surface_muted).apply { setPadding(0, dp(6), 0, 0) })
            methodBody.addView(row(
                button("Reply 200", rootOnly = true) {
                    runEngine("portal reply-set 200", portalOutput) {
                        Engine.run(shell, "portal.sh", "reply-set 200")
                    }
                },
                button("Reply 302", rootOnly = true) {
                    runEngine("portal reply-set 302", portalOutput) {
                        Engine.run(shell, "portal.sh", "reply-set 302")
                    }
                }
            ))
            methodBody.addView(text(
                "Documented, not switchable here: dns-wildcard (answer every " +
                    "DNS name with the gateway) is stage 2 only, because it " +
                    "needs a supervised local resolver and breaks with strict " +
                    "Private DNS. Own access point with DHCP option 114 needs " +
                    "an HTTPS certificate for the portal page and a second " +
                    "Wi-Fi stack, so it is a future product, not a switch. " +
                    "TPROXY, NFQUEUE, ARP spoofing and rogue DHCP are rejected: " +
                    "they risk the phone routing or other guests for no gain.",
                12f, R.color.on_surface_muted).apply { setPadding(0, dp(10), 0, 0) })
            val (diag, diagBody) = expandable(R.drawable.ic_doctor, "Portal diagnose") {
                loadInto(portalOutput, "portal diagnose") {
                    Engine.run(shell, "portal.sh", "diagnose", timeoutSec = 90)
                }
            }
            diagBody.addView(text(
                "Rules, counters, neighbours and CGI log, verbatim from the engine.",
                12f, R.color.on_surface_muted).apply { setPadding(0, dp(4), 0, 0) })
            methodBody.addView(diag)
            addView(methodDetails)
            portalOutput = codeText("Engine output will appear here.")
            addView(outputBlock(portalOutput))
        })

        page.addView(card().apply {
            val (regDetails, regBody) = expandable(R.drawable.ic_devices, "Registrations and trial")
            regBody.addView(row(
                button("Pending devices", R.drawable.ic_devices, rootOnly = true) {
                    runEngine("portal pending", portalOutput) {
                        Engine.run(shell, "portal.sh", "pending")
                    }
                },
                button("Trial evidence", R.drawable.ic_info, rootOnly = true) {
                    runEngine("portal trial-evidence", portalOutput) {
                        Engine.run(shell, "portal.sh", "trial-evidence")
                    }
                }
            ))
            val macInput = rateInput("MAC aa:bb:cc:dd:ee:ff").apply {
                layoutParams = LinearLayout.LayoutParams(dp(220),
                    ViewGroup.LayoutParams.WRAP_CONTENT)
                    .apply { topMargin = dp(10); marginEnd = dp(8) }
            }
            regBody.addView(row(macInput))
            regBody.addView(row(
                button("Register MAC", primary = true, rootOnly = true) {
                    validMac(macInput)?.let { mac ->
                        runEngine("portal register $mac", portalOutput) {
                            Engine.run(shell, "portal.sh", "register $mac")
                        }
                    }
                },
                button("Unregister MAC", rootOnly = true) {
                    validMac(macInput)?.let { mac ->
                        runEngine("portal unregister $mac", portalOutput) {
                            Engine.run(shell, "portal.sh", "unregister $mac")
                        }
                    }
                },
                button("Delete registration", rootOnly = true) {
                    validMac(macInput)?.let { mac ->
                        runEngine("portal delete $mac", portalOutput) {
                            Engine.run(shell, "portal.sh", "delete $mac")
                        }
                    }
                }
            ))
            regBody.addView(row(
                button("Start trial (2 min)", R.drawable.ic_play, rootOnly = true) {
                    validMac(macInput)?.let { mac ->
                        runEngine("portal trial $mac", portalOutput) {
                            Engine.run(shell, "portal.sh", "trial $mac")
                        }
                    }
                },
                button("Stop trial", R.drawable.ic_stop, rootOnly = true) {
                    runEngine("portal trial-stop", portalOutput) {
                        Engine.run(shell, "portal.sh", "trial-stop")
                    }
                }
            ))
            regBody.addView(text(
                "Trial arms the saved interception method against one device " +
                    "for two minutes; expiry and cleanup run through the health " +
                    "check, watchdog and supervisor, and failed cleanup is " +
                    "reported explicitly. Delete registration removes the record " +
                    "entirely so the device can retest from zero.",
                12f, R.color.on_surface_muted).apply { setPadding(0, dp(10), 0, 0) })
            regBody.addView(rootHint())
            addView(regDetails)
        })
        return page
    }

    /** Confirm before blocking unregistered devices, naming the
     *  trial state honestly. The engine still health-checks the
     *  page server before any rule and rolls the switch back to
     *  open if arming fails. */
    private fun confirmEnforce() {
        val proven = prefs().getBoolean("portal_trial_proven", false)
        val supNote = if (supervisorRunning) ""
            else "\n\n" + tr("The supervisor is not running right now. The gate watchdog and background health check still try to fail open, but starting the supervisor first is safer.")
        val msg = (if (proven)
            tr("You marked that the trial showed the page on your device; that is your report, not a guarantee for every guest. Unregistered devices will have no internet until they register, and their system may or may not show the registration page by itself; the registration QR is the fallback. Registered devices are exempt. The gate always uses all-http-redirect. IPv6 may bypass if v6 blocking is incomplete, and strict Private DNS is cut while blocked. If the page server dies, health checks try to remove the gate and verify it; failed removal is reported as still possibly blocked.")
        else
            tr("Automatic sign-in is not proven on this phone yet: a guest may get no internet and no page, and must scan the registration QR. Unregistered devices will be blocked until they register. The gate always uses all-http-redirect. IPv6 may bypass if v6 blocking is incomplete, and strict Private DNS is cut while blocked. If the page server dies, health checks try to remove the gate and verify it; failed removal is reported as still possibly blocked.")) + supNote
        AlertDialog.Builder(this)
            .setTitle(tr("Blocked until registered"))
            .setMessage(msg)
            .setPositiveButton(tr("Block unregistered")) { _, _ ->
                runEngine("portal enforce-set 1", portalOutput) {
                    val en = Engine.run(shell, "portal.sh", "enable")
                    if (en.exitCode != 0) en
                    else Engine.run(shell, "portal.sh", "enforce-set 1")
                }
            }
            .setNegativeButton(tr("Cancel"), null)
            .show()
    }

    /** Two QR codes side by side: join Wi-Fi, then register. */
    private fun buildQrCard(): LinearLayout {
        // Saved values: SSID/security/hidden in prefs, password only
        // in the keystore vault (M19). SSID is never trimmed: a
        // leading/trailing space can be part of the real name.
        wifiSavedSsid = prefs().getString("wifi_ssid", "") ?: ""
        wifiSavedPassword = SecretVault.read(prefs(), "wifi_password")
            ?: ""
        wifiSecurityChoice = Qr.WifiSecurity.parse(
            prefs().getString("wifi_security", "unknown"))
        wifiHiddenChoice = when (prefs().getString("wifi_hidden",
            "unknown")) {
            "yes" -> true; "no" -> false; else -> null
        }
        wifiSourceKind = prefs().getString("wifi_source", "saved")
            ?: "saved"
        wifiSourceAtMs = prefs().getLong("wifi_source_at", 0L)
        return card().apply {
            addView(sectionHeader(R.drawable.ic_portal, "Guest QR codes"))
            addView(text(
                "A guest scans the first code to join your hotspot, then the " +
                    "second code to open the registration page. One QR carries " +
                    "one thing, so joining and registering are two scans. " +
                    "The Wi-Fi password inside the first QR is readable by " +
                    "anyone who photographs it.",
                13f, R.color.on_surface_muted).apply {
                setPadding(0, dp(8), 0, 0) })
            wifiSourceText = text("", 12f, R.color.on_surface_muted)
                .apply { setPadding(0, dp(8), 0, 0) }
            addView(wifiSourceText)
            val (wifiSec, wifiBody) = expandable(R.drawable.ic_wifi,
                "Wi-Fi join QR", expandedByDefault = true)
            addView(wifiSec)
            val ssidIn = EditText(this@MainActivity).apply {
                hint = tr("Hotspot name (SSID)")
                inputType = InputType.TYPE_CLASS_TEXT
                textSize = 15f
                setTextColor(color(R.color.on_surface))
                setHintTextColor(color(R.color.on_surface_muted))
                background = roundedBg(color(R.color.surface_variant), 12,
                    color(R.color.outline))
                setPadding(dp(14), dp(10), dp(14), dp(10))
                minHeight = dp(48)
                setText(wifiSavedSsid)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT)
                    .apply { topMargin = dp(10) }
            }
            val passIn = EditText(this@MainActivity).apply {
                hint = tr("Hotspot password")
                inputType = InputType.TYPE_CLASS_TEXT or
                    InputType.TYPE_TEXT_VARIATION_PASSWORD
                textSize = 15f
                setTextColor(color(R.color.on_surface))
                setHintTextColor(color(R.color.on_surface_muted))
                background = roundedBg(color(R.color.surface_variant), 12,
                    color(R.color.outline))
                setPadding(dp(14), dp(10), dp(14), dp(10))
                minHeight = dp(48)
                setText(wifiSavedPassword)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT)
                    .apply { topMargin = dp(8) }
            }
            wifiSsidInput = ssidIn; wifiPassInput = passIn
            val watcher = object : TextWatcher {
                override fun afterTextChanged(e: Editable?) = updateQr()
                override fun beforeTextChanged(c: CharSequence?,
                    a: Int, b: Int, d: Int) {}
                override fun onTextChanged(c: CharSequence?,
                    a: Int, b: Int, d: Int) {}
            }
            ssidIn.addTextChangedListener(watcher)
            passIn.addTextChangedListener(watcher)
            wifiBody.addView(ssidIn)
            wifiBody.addView(passIn)
            // Security + hidden are part of the QR truth (M18): a
            // secured hotspot with an empty password must never
            // become an open-network QR.
            val secValues = listOf(Qr.WifiSecurity.UNKNOWN,
                Qr.WifiSecurity.OPEN, Qr.WifiSecurity.WPA,
                Qr.WifiSecurity.WPA2, Qr.WifiSecurity.WPA2_WPA3,
                Qr.WifiSecurity.WPA3_SAE, Qr.WifiSecurity.WEP,
                Qr.WifiSecurity.OWE, Qr.WifiSecurity.OWE_TRANSITION)
            val secLabels = listOf("Security: unknown",
                "Security: open (no password)", "Security: WPA",
                "Security: WPA2", "Security: WPA2/WPA3",
                "Security: WPA3-SAE", "Security: WEP",
                "Security: OWE", "Security: OWE transition")
            wifiBody.addView(text("Hotspot security and visibility",
                12f, R.color.on_surface_muted, bold = true).apply {
                setPadding(0, dp(10), 0, 0) })
            wifiBody.addView(Spinner(this@MainActivity).apply {
                wifiSecuritySpinner = this
                adapter = ArrayAdapter(this@MainActivity,
                    android.R.layout.simple_spinner_item,
                    secLabels.map { tr(it) }).apply {
                    setDropDownViewResource(
                        android.R.layout.simple_spinner_dropdown_item) }
                setSelection(secValues.indexOf(wifiSecurityChoice)
                    .coerceAtLeast(0))
                layoutParams = LinearLayout.LayoutParams(dp(230),
                    ViewGroup.LayoutParams.WRAP_CONTENT)
                    .apply { topMargin = dp(6) }
                onItemSelectedListener =
                    object : AdapterView.OnItemSelectedListener {
                        override fun onItemSelected(p: AdapterView<*>?,
                            v: View?, pos: Int, id: Long) {
                            wifiSecurityChoice = secValues[pos]
                            updateQr()
                        }
                        override fun onNothingSelected(
                            p: AdapterView<*>?) {}
                    }
            })
            val hidLabels = listOf("Hidden SSID: unknown",
                "Hidden SSID: hidden", "Hidden SSID: visible")
            wifiBody.addView(Spinner(this@MainActivity).apply {
                wifiHiddenSpinner = this
                adapter = ArrayAdapter(this@MainActivity,
                    android.R.layout.simple_spinner_item,
                    hidLabels.map { tr(it) }).apply {
                    setDropDownViewResource(
                        android.R.layout.simple_spinner_dropdown_item) }
                setSelection(when (wifiHiddenChoice) {
                    null -> 0; true -> 1; false -> 2 })
                layoutParams = LinearLayout.LayoutParams(dp(230),
                    ViewGroup.LayoutParams.WRAP_CONTENT)
                    .apply { topMargin = dp(6) }
                onItemSelectedListener =
                    object : AdapterView.OnItemSelectedListener {
                        override fun onItemSelected(p: AdapterView<*>?,
                            v: View?, pos: Int, id: Long) {
                            wifiHiddenChoice = when (pos) {
                                1 -> true; 2 -> false; else -> null }
                            updateQr()
                        }
                        override fun onNothingSelected(
                            p: AdapterView<*>?) {}
                    }
            })
            addView(row(
                button("Read hotspot config", R.drawable.ic_refresh,
                    rootOnly = true) { refreshWifiConfig() },
                button("Save Wi-Fi details") { saveWifiDetails() }))
            addView(row(
                button("Copy SSID") {
                    copyText(wifiSsid(), tr("SSID copied")) },
                button("Copy password") {
                    val pw = wifiPassword()
                    if (pw.isEmpty())
                        toast("No password to copy")
                    else copyText(pw,
                        tr("Password copied; clipboard clears in 60 seconds"),
                        sensitive = true)
                },
                button("Copy registration link") {
                    val url = Qr.registrationUrl(lastGateway)
                    if (lastGateway.isEmpty())
                        toast("No current registration link: start the portal preview or blocking first")
                    else copyText(url,
                        tr("Registration link copied") +
                            if (lastPortalState in listOf("preview",
                                    "armed") &&
                                lastPortalServer == "alive") ""
                            else " — " + tr("the page is not answering right now, so the link may not open yet"))
                }))
            addView(text(
                "The password is stored encrypted with the Android keystore, " +
                    "never in exports. Copying it marks the clipboard " +
                    "sensitive and clears it after 60 seconds if unchanged. " +
                    "Typed but unsaved values are marked, and the QR uses " +
                    "the typed values shown.",
                12f, R.color.on_surface_muted).apply {
                setPadding(0, dp(8), 0, 0) })
            val qrRow = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT)
                    .apply { topMargin = dp(12) }
            }
            fun qrColumn(caption: String): Pair<LinearLayout, ImageView> {
                val img = ImageView(this@MainActivity).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(150),
                        dp(150)).apply { gravity = Gravity.CENTER_HORIZONTAL }
                    setBackgroundColor(android.graphics.Color.WHITE)
                    setPadding(dp(6), dp(6), dp(6), dp(6))
                    contentDescription = tr(caption)
                }
                val col = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    addView(img)
                    addView(text(caption, 12f, R.color.on_surface_muted,
                        bold = true).apply {
                        gravity = Gravity.CENTER
                        setPadding(dp(6), dp(6), dp(6), 0) })
                }
                return col to img
            }
            val (joinCol, joinImg) = qrColumn("1 · Join Wi-Fi")
            val (regCol, regImg) = qrColumn("2 · Register")
            qrWifiImage = joinImg; qrRegImage = regImg
            qrRow.addView(joinCol); qrRow.addView(regCol)
            addView(qrRow)
            qrWifiNoteText = text("", 12f, R.color.warning).apply {
                setPadding(0, dp(8), 0, 0) }
            qrRegNoteText = text("", 12f, R.color.warning).apply {
                setPadding(0, dp(4), 0, 0) }
            addView(qrWifiNoteText)
            addView(qrRegNoteText)
            updateQr()
        }
    }

    private fun wifiUnsaved(): Boolean =
        wifiSsid() != wifiSavedSsid ||
            wifiPassword() != wifiSavedPassword ||
            wifiSecurityChoice != Qr.WifiSecurity.parse(
                prefs().getString("wifi_security", "unknown")) ||
            wifiHiddenChoice != when (prefs().getString(
                "wifi_hidden", "unknown")) {
                "yes" -> true; "no" -> false; else -> null }

    private fun saveWifiDetails() {
        val ssid = wifiSsid(); val pw = wifiPassword()
        // Password goes to the keystore vault only; a failed vault
        // write is reported, never a plaintext fallback (M19).
        val stored = if (pw.isEmpty()) {
            SecretVault.clear(prefs(), "wifi_password"); true
        } else SecretVault.store(prefs(), "wifi_password", pw)
        if (!stored) {
            toast("⚠️ Password was not saved: the encrypted vault failed. Nothing was written in plaintext.")
            return
        }
        prefs().edit()
            .putString("wifi_ssid", ssid)
            .putString("wifi_security", wifiSecurityChoice.token())
            .putString("wifi_hidden", when (wifiHiddenChoice) {
                true -> "yes"; false -> "no"; else -> "unknown" })
            .putString("wifi_source", "typed")
            .putLong("wifi_source_at", System.currentTimeMillis())
            .apply()
        wifiSavedSsid = ssid; wifiSavedPassword = pw
        wifiSourceKind = "typed"
        wifiSourceAtMs = System.currentTimeMillis()
        toast("✅ Wi-Fi details saved (password encrypted)")
        updateQr()
    }

    /** Exact typed SSID: never trimmed. */
    private fun wifiSsid(): String =
        wifiSsidInput?.text?.toString() ?: wifiSavedSsid

    private fun wifiPassword(): String =
        wifiPassInput?.text?.toString() ?: wifiSavedPassword

    private fun syncWifiSpinners() {
        val secValues = listOf(Qr.WifiSecurity.UNKNOWN,
            Qr.WifiSecurity.OPEN, Qr.WifiSecurity.WPA,
            Qr.WifiSecurity.WPA2, Qr.WifiSecurity.WPA2_WPA3,
            Qr.WifiSecurity.WPA3_SAE, Qr.WifiSecurity.WEP,
            Qr.WifiSecurity.OWE, Qr.WifiSecurity.OWE_TRANSITION)
        wifiSecuritySpinner?.setSelection(
            secValues.indexOf(wifiSecurityChoice).coerceAtLeast(0))
        wifiHiddenSpinner?.setSelection(when (wifiHiddenChoice) {
            null -> 0; true -> 1; false -> 2 })
    }

    private fun wifiSourceLine(): String {
        val age = if (wifiSourceAtMs <= 0L) ""
            else {
                val mins = (System.currentTimeMillis() -
                    wifiSourceAtMs) / 60000L
                " · " + when {
                    mins < 1 -> tr("just now")
                    mins < 60 -> mins.toString() + " " +
                        tr("minutes ago")
                    else -> (mins / 60).toString() + " " +
                        tr("hours ago")
                }
            }
        val base = when (wifiSourceKind) {
            "read" -> tr("Source: read live from the hotspot config") + age
            "read-partial" -> tr("Source: hotspot config read partially; the saved password was kept, not overwritten") + age
            "read-failed" -> tr("Source: hotspot config could not be read; showing saved values, which may be stale if the hotspot changed") + age
            "read-conflict" -> tr("⚠️ Hotspot config read, but your unsaved typed values were kept. Save or clear them, then read again.") + age
            "typed" -> tr("Source: typed and saved by you") + age
            else -> tr("Source: saved values; not read live yet in this session")
        }
        val vault = if (SecretVault.hasPlaintext(prefs(),
                "wifi_password"))
            "\n⚠️ " + tr("A legacy plaintext password is still present because encrypted migration failed; save again to retry.")
        else ""
        return base + vault +
            if (wifiUnsaved())
                "\n⚠️ " + tr("Unsaved typed values: the QR uses the typed values shown, not the saved ones. Tap Save Wi-Fi details to keep them.")
            else ""
    }

    private fun updateQr() {
        if (!::qrWifiImage.isInitialized) return
        if (::wifiSourceText.isInitialized)
            wifiSourceText.text = wifiSourceLine()
        val result = Qr.wifiPayloadResult(wifiSsid(), wifiPassword(),
            wifiSecurityChoice, wifiHiddenChoice)
        qrWifiImage.setImageBitmap(
            result.payload?.let { Qr.bitmap(it, 420) })
        if (::qrWifiNoteText.isInitialized) {
            qrWifiNoteText.text = when {
                result.payload == null -> "⚠️ " + tr(when (result.refusal) {
                    "secured-password-missing" ->
                        "No join QR: this is a secured hotspot but the password is empty. An open-network QR would be wrong, so none is shown."
                    "security-unknown-password-missing" ->
                        "No join QR: security is unknown and the password is empty, so the app cannot tell an open hotspot from a secured one. Read the config or pick the security."
                    "owe-unsupported" ->
                        "No join QR: pure OWE cannot be expressed in a standard Wi-Fi QR."
                    else ->
                        "No join QR: enter the hotspot name (SSID) first, or read the hotspot config."
                })
                result.warnings.isNotEmpty() || !result.exact ->
                    "⚠️ " + result.warnings.joinToString(" ") {
                        tr(when (it) {
                            "transition-uses-wpa2-payload" ->
                                "WPA2/WPA3 transition is encoded as WPA2; some phones may still join with WPA3."
                            "security-unknown-best-effort" ->
                                "Security unknown: the QR is a best-effort WPA guess and may not join."
                            "password-ignored-for-open" ->
                                "The password is ignored because the security is open."
                            "hidden-unknown" ->
                                "Hidden state unknown: if this SSID is hidden, the QR may not join."
                            "unusual-password-length" ->
                                "The password length is unusual for this security type; check it."
                            else -> "This QR is a best effort and may not join every phone."
                        })
                    }
                else -> ""
            }
        }
        val url = Qr.registrationUrl(lastGateway)
        val regReady = lastGateway.isNotEmpty() &&
            lastPortalState in listOf("preview", "armed") &&
            lastPortalServer == "alive"
        qrRegImage.setImageBitmap(
            if (regReady) Qr.bitmap(url, 420) else null)
        if (::qrRegLinkText.isInitialized) {
            qrRegLinkText.text = when {
                lastGateway.isEmpty() -> tr("Registration link: not known yet. Turn the hotspot and portal on, then refresh.")
                regReady -> tr("Registration link:") + " " + url
                else -> tr("Registration link (page not answering right now):") + " " + url
            }
        }
        if (::qrRegNoteText.isInitialized) {
            qrRegNoteText.text = if (regReady) ""
                else "⚠️ " + tr(when {
                    lastGateway.isEmpty() ->
                        "No registration QR: no current gateway is known. Start the portal preview or blocking with the hotspot on."
                    lastPortalState !in listOf("preview", "armed") ->
                        "No registration QR: the portal is not running, so the link would not open. Start preview or blocking first."
                    else ->
                        "No registration QR: the page server is not answering right now, so the link would not open yet."
                })
        }
    }

    /**
     * Read the live hotspot config (M17/M18). A partial read never
     * overwrites the saved password with empty, unsaved typed
     * edits are never overwritten, and failure keeps saved values
     * with a stale label.
     */
    private fun refreshWifiConfig(auto: Boolean = false) {
        if (wifiReadInFlight) return
        if (!rootOk || !engineReady) {
            if (!auto)
                toast("Needs root + installed engine to read the hotspot config")
            return
        }
        val now = System.currentTimeMillis()
        if (auto && wifiAutoReadDone && now - wifiSourceAtMs < 60000L)
            return
        wifiReadInFlight = true
        io.execute {
            val r = Engine.runAppScript(shell, "hotspot_config.sh")
            wifiReadInFlight = false
            val f = r.output.lineSequence().mapNotNull {
                val i = it.indexOf('=')
                if (i > 0) it.substring(0, i) to
                    it.substring(i + 1) else null
            }.toMap()
            fun b64(key: String): String? = f[key]?.takeIf {
                it.isNotEmpty() }?.let {
                try { String(android.util.Base64.decode(it,
                    android.util.Base64.DEFAULT),
                    Charsets.UTF_8) } catch (_: Exception) { null } }
            val found = f["found"] ?: "no"
            val ssid = b64("ssid_b64")
            val password = b64("password_b64")
            val security = Qr.WifiSecurity.parse(f["security"])
            val hidden = when (f["hidden"]) {
                "yes" -> true; "no" -> false; else -> null }
            runOnUiThread {
                wifiAutoReadDone = true
                if (found == "no" || ssid == null) {
                    wifiSourceKind = "read-failed"
                    wifiSourceAtMs = System.currentTimeMillis()
                    prefs().edit()
                        .putString("wifi_source", wifiSourceKind)
                        .putLong("wifi_source_at", wifiSourceAtMs)
                        .apply()
                    if (!auto) toast(
                        "This ROM does not expose the hotspot config; saved values kept")
                    updateQr()
                    return@runOnUiThread
                }
                if (wifiUnsaved() && ssid != wifiSsid()) {
                    wifiSourceKind = "read-conflict"
                    wifiSourceAtMs = System.currentTimeMillis()
                    toast("⚠️ Hotspot config read, but your unsaved typed values were kept. Save or clear them, then read again.")
                    updateQr()
                    return@runOnUiThread
                }
                // Password: only a known present password replaces
                // the saved one; partial never overwrites (M18).
                var vaultOk = true
                val newPassword = when {
                    f["password_present"] == "yes" &&
                        password != null -> password
                    f["password_known"] == "yes" &&
                        !security.needsPassword -> ""
                    else -> wifiSavedPassword
                }
                if (newPassword != wifiSavedPassword) {
                    vaultOk = if (newPassword.isEmpty()) {
                        SecretVault.clear(prefs(), "wifi_password")
                        true
                    } else SecretVault.store(prefs(),
                        "wifi_password", newPassword)
                }
                wifiSavedSsid = ssid
                if (vaultOk) wifiSavedPassword = newPassword
                wifiSecurityChoice = security
                wifiHiddenChoice = hidden
                wifiSourceKind =
                    if (found == "partial") "read-partial" else "read"
                wifiSourceAtMs = System.currentTimeMillis()
                prefs().edit()
                    .putString("wifi_ssid", ssid)
                    .putString("wifi_security", security.token())
                    .putString("wifi_hidden", when (hidden) {
                        true -> "yes"; false -> "no"
                        else -> "unknown" })
                    .putString("wifi_source", wifiSourceKind)
                    .putLong("wifi_source_at", wifiSourceAtMs)
                    .apply()
                wifiSsidInput?.setText(ssid)
                wifiPassInput?.setText(wifiSavedPassword)
                syncWifiSpinners()
                if (!vaultOk) toast(
                    "⚠️ Hotspot read, but the password could not be stored encrypted; the previous saved password was kept.")
                else if (!auto) {
                    val msg = if (found == "partial")
                        "⚠️ Hotspot read partially; saved password kept"
                    else "✅ Hotspot config read live"
                    toast(msg)
                }
                updateQr()
            }
        }
    }

    /** Portal truth from one status line: enforce switch, reply
     *  style, gateway for the QR/link. Visual state follows the
     *  engine, so a refused arm shows open again with its reason
     *  in the output block. */
    private fun updatePortalTruth(portalLine: String) {
        fun field(k: String) = Regex("(?:^|\\s)" + k + "=([^\\s]+)")
            .find(portalLine)?.groupValues?.get(1)
        val state = field("state") ?: "down"
        val gateway = field("gateway")
        val enforce = field("enforce") == "yes"
        val enabled = field("enabled") == "yes"
        val reply = field("reply")
        val rules = field("rules")
        val blocking = field("blocking")
        val removal = field("removal")
        val server = field("server") ?: "off"
        val watchdog = field("watchdog")
        val v6 = field("v6")
        val privateDns = field("private_dns")
        lastPortalState = state
        lastPortalServer = server
        // Stale gateway never survives a down/disabled portal (L9).
        lastGateway = if (!enabled || state == "down" ||
            gateway == null || gateway == "none") "" else gateway
        if (::portalStateText.isInitialized) {
            // Raw status line stays visible in portal output; this
            // header is the plain truth summary.
            val intercepting = state == "armed" &&
                rules == "present" && blocking == "yes"
            portalStateText.text = tr("State:") + " " + when {
                removal == "failed" ->
                    tr("⚠️ gate removal failed; guests may still be blocked")
                intercepting ->
                    tr("intercepting now (all-http-redirect); page appearance is the guest system's decision")
                state == "armed" ->
                    tr("armed on record but rules/blocking are incomplete")
                state == "preview" && server == "alive" ->
                    tr("preview page answering; traffic not intercepted")
                state == "degraded" ->
                    tr("degraded; read rules/blocking in the status below")
                else -> state
            } + "\n" + tr("Gate method: all-http-redirect; saved method is trial only") +
                "\n" + tr("Server:") + " " + server +
                " · " + tr("Rules:") + " " + (rules ?: "?") +
                " · " + tr("Blocking:") + " " + (blocking ?: "?") +
                " · " + tr("Watchdog:") + " " + (watchdog ?: "?") +
                "\n" + tr("IPv6:") + " " + (v6 ?: "?") +
                " · " + tr("Private DNS:") + " " +
                (privateDns ?: "?") +
                if (intercepting && privateDns == "blocked")
                    "\n⚠️ " + tr("Strict Private DNS is cut while a guest is blocked.")
                else "" +
                if (intercepting && v6 != "enforced")
                    "\n⚠️ " + tr("IPv6 blocking is not complete; some guests may bypass over IPv6.")
                else "" +
                if (watchdog == "dead")
                    "\n⚠️ " + tr("Portal watchdog is dead; fail-open relies on health checks and the supervisor.")
                else "" +
                "\n" + portalLine.trim()
        }
        if (::portalEnforceText.isInitialized) {
            portalEnforceText.text = when {
                removal == "failed" ->
                    "⚠️ " + tr("Removal failed: the gate may still block guests. Run health check or Stop, then read the status.")
                enforce && state == "armed" &&
                    rules == "present" && blocking == "yes" ->
                    "🔒 " + tr("Blocked until registered is intercepting now. Registered devices are exempt; an unregistered guest's system may or may not show the page by itself, so keep the registration QR ready.")
                enforce ->
                    "⚠️ " + tr("Blocked until registered is requested but not intercepting right now. It arms only when the hotspot and page server are verified; until then guests are not blocked by this gate.")
                else ->
                    "🔓 " + tr("Open: any device that joins gets internet directly; registration works by link and QR only.")
            }
            portalEnforceOpenBtn?.let { restyleToggle(it, !enforce) }
            portalEnforceBlockBtn?.let {
                restyleToggle(it, enforce && state == "armed" &&
                    rules == "present" && blocking == "yes") }
        }
        if (::portalReplyText.isInitialized && reply != null)
            portalReplyText.text = tr("Probe reply:") + " " + reply
        updateQr()
    }

    // ---- Traffic -----------------------------------------------------------

    private fun buildTraffic(): LinearLayout {
        val page = sectionPage()
        page.addView(buildNoticesCard(4))
        page.addView(card().apply {
            addView(sectionHeader(R.drawable.ic_speed, "Traffic"))
            val (analytics, analyticsBody) = expandable(R.drawable.ic_speed,
                "Analytics") {
                loadInto(analyticsText, "analytics status + devices") {
                    val status = Engine.run(shell, "analytics.sh", "status")
                    val devices = Engine.run(shell, "analytics.sh", "devices")
                    ShellResult(status.exitCode,
                        "-- status --\n${status.output}\n-- devices today --\n${devices.output}")
                }
            }
            analyticsText = codeText("Expand to read usage analytics from the engine.")
            analyticsBody.addView(outputBlock(analyticsText))
            analyticsBody.addView(button("Refresh analytics", R.drawable.ic_refresh,
                rootOnly = true) {
                loadInto(analyticsText, "analytics status + devices") {
                    val status = Engine.run(shell, "analytics.sh", "status")
                    val devices = Engine.run(shell, "analytics.sh", "devices")
                    ShellResult(status.exitCode,
                        "-- status --\n${status.output}\n-- devices today --\n${devices.output}")
                }
            })
            historyText = codeText("Engine output will appear here.")
            analyticsBody.addView(button("Analytics history", R.drawable.ic_info,
                rootOnly = true) {
                runEngine("analytics history daily", historyText) {
                    Engine.run(shell, "analytics.sh", "history daily")
                }
            })
            analyticsBody.addView(outputBlock(historyText))
            addView(analytics)
        })
        return page
    }

    // ---- Admin / Diagnostics ---------------------------------------------

    private fun buildAdmin(): LinearLayout {
        val page = sectionPage()
        page.addView(buildNoticesCard(6))
        page.addView(card().apply {
            noticeTargets["doctor"] = this
            addView(sectionHeader(R.drawable.ic_doctor, "Diagnostics"))
            addView(row(
                button("Run doctor", R.drawable.ic_doctor, primary = true,
                    rootOnly = true) {
                    runEngine("doctor", diagOutput) {
                        Engine.run(shell, "doctor.sh", "", timeoutSec = 120)
                    }
                },
                button("Portal diagnose", R.drawable.ic_portal, rootOnly = true) {
                    runEngine("portal diagnose", diagOutput) {
                        Engine.run(shell, "portal.sh", "diagnose", timeoutSec = 90)
                    }
                }
            ))
            addView(button("Shizuku monitor read", R.drawable.ic_bolt) {
                shizukuRead(diagOutput)
            })
            addView(button("Export diag bundle", R.drawable.ic_logs,
                rootOnly = true) {
                runEngine("diag export", diagOutput) {
                    Engine.run(shell, "diag_export.sh", "", timeoutSec = 120)
                }
            })
            val (db, dbBody) = expandable(R.drawable.ic_settings, "Engine database")
            dbBody.addView(text(
                "Backup or repair the engine state database. " +
                    "Repair is the engine's own consistency pass.",
                12f, R.color.on_surface_muted).apply { setPadding(0, dp(4), 0, 0) })
            dbBody.addView(row(
                button("Backup database", rootOnly = true) {
                    runEngine("database backup", diagOutput) {
                        Engine.run(shell, "database.sh", "backup")
                    }
                },
                button("Repair database", rootOnly = true) {
                    runEngine("database repair", diagOutput) {
                        Engine.run(shell, "database.sh", "repair")
                    }
                }
            ))
            addView(db)
            addView(rootHint())
            diagOutput = codeText("Engine output will appear here.")
            addView(outputBlock(diagOutput))
        })

        page.addView(card().apply {
            addView(sectionHeader(R.drawable.ic_check, "Device capabilities"))
            val (caps, capsBody) = expandable(R.drawable.ic_check,
                "Device capabilities") {
                loadInto(capabilitiesText, "capabilities") {
                    Engine.run(shell, "qos_engine.sh", "capabilities")
                }
            }
            capabilitiesText = codeText("Expand to probe what this device supports.")
            capsBody.addView(outputBlock(capabilitiesText))
            addView(caps)
        })

        page.addView(card().apply {
            addView(sectionHeader(R.drawable.ic_logs, "Usage and logs"))
            val (logs, logsBody) = expandable(R.drawable.ic_logs,
                "Engine log (last 100 lines)") { loadLogs() }
            logsText = codeText("Expand to read the engine log.")
            logsBody.addView(outputBlock(logsText))
            logsBody.addView(button("Refresh log", R.drawable.ic_refresh,
                rootOnly = true) { loadLogs() })
            addView(logs)
        })
        return page
    }

    /** Clickable link row (icon + underlined label, 48dp target)
     *  opening the link in its app or the browser. */
    private fun linkRow(label: String, url: String, iconRes: Int): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48)
            background = roundedBg(color(R.color.surface_variant), 12)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
            isClickable = true; isFocusable = true
            contentDescription = tr(label)
            addView(icon(iconRes, 24))
            addView(text(label, 14f, R.color.primary, bold = true).apply {
                setPadding(dp(10), 0, 0, 0)
                paintFlags = paintFlags or Paint.UNDERLINE_TEXT_FLAG
                // Keep the URL/handle readable LTR inside Arabic layout.
                textDirection = View.TEXT_DIRECTION_LTR
            })
            setOnClickListener {
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                } catch (e: Exception) {
                    toast("Could not open link")
                }
            }
        }

    private fun buildAppearance(): LinearLayout {
        val page = sectionPage()
        page.addView(buildNoticesCard(8))
        page.addView(card().apply {
            addView(sectionHeader(R.drawable.ic_settings, "Appearance"))
            addView(text(
                "Choose a visual identity and a navigation style independently; each is saved separately.",
                13f, R.color.on_surface_muted).apply { setPadding(0, dp(8), 0, 0) })
            addView(text("Visual identity", 14f, bold = true)
                .apply { setPadding(0, dp(10), 0, 0) })
            addView(row(
                text("Selected", 13f, R.color.on_surface_muted)
                    .apply { setPaddingRelative(0, 0, dp(8), 0) },
                text(visualIdentity.label, 13f, bold = true)
            ).apply { setPadding(0, dp(4), 0, 0) })
            addView(button("Choose visual identity", primary = true) {
                showIdentityPicker()
            })
            addView(text("Navigation style", 14f, bold = true)
                .apply { setPadding(0, dp(8), 0, 0) })
            addView(row(
                text("Selected", 13f, R.color.on_surface_muted)
                    .apply { setPaddingRelative(0, 0, dp(8), 0) },
                text(navigationStyle.label, 13f, bold = true)
            ).apply { setPadding(0, dp(4), 0, 0) })
            addView(button("Choose navigation style") { showNavigationPicker() })
        })

        page.addView(card().apply {
            addView(sectionHeader(R.drawable.ic_info, "Language"))
            addView(text(
                "Full app language: interface, plain summaries and " +
                    "notifications. English is the default; your choice is saved.",
                13f, R.color.on_surface_muted).apply { setPadding(0, dp(8), 0, 0) })
            addView(button(I18n.label(I18n.lang(lang), lang) + "  ▾",
                primary = true) { showLanguagePicker() })
        })

        page.addView(card().apply {
            val (liveDetails, liveBody) = expandable(R.drawable.ic_refresh,
                "Live updates")
            noticeTargets["live"] = liveDetails
            liveBody.addView(text(
                "While the app is open, all information updates by itself " +
                    "every few seconds — hotspot, devices, limits, portal, " +
                    "supervisor — with no manual refresh. Polling pauses in " +
                    "the background to save battery and resumes instantly " +
                    "when you return.",
                13f, R.color.on_surface_muted).apply { setPadding(0, dp(8), 0, 0) })
            liveStateText = text("Live updates", 13f, R.color.primary, bold = true)
                .apply { setPadding(0, dp(8), 0, 0) }
            liveBody.addView(liveStateText)
            liveBody.addView(row(
                button("Live on", primary = liveEnabled) { setLive(true, liveIntervalSec) },
                button("Live off", primary = !liveEnabled) { setLive(false, liveIntervalSec) }
            ))
            liveBody.addView(text("Update every", 13f, bold = true)
                .apply { setPadding(0, dp(10), 0, 0) })
            liveBody.addView(row(
                button("2s", primary = liveIntervalSec == 2) { setLive(liveEnabled, 2) },
                button("3s", primary = liveIntervalSec == 3) { setLive(liveEnabled, 3) },
                button("5s", primary = liveIntervalSec == 5) { setLive(liveEnabled, 5) },
                button("10s", primary = liveIntervalSec == 10) { setLive(liveEnabled, 10) }
            ))
            addView(liveDetails)
        })
        return page
    }

    private fun buildSettings(): LinearLayout {
        val page = sectionPage()
        page.addView(buildNoticesCard(7))
        page.addView(buildAutoReactCard())
        page.addView(buildBackupCard())
        page.addView(buildAboutPermissions())
        page.addView(buildPrivacyCard())
        page.addView(buildUploadMethodsCard())

        page.addView(card().apply {
            val (engsetDetails, engsetBody) = expandable(R.drawable.ic_settings,
                "Engine settings")
            settingsText = codeText("Expand or refresh to read current settings.")
            val (current, currentBody) = expandable(R.drawable.ic_info,
                "Current settings") { loadSettings() }
            currentBody.addView(outputBlock(settingsText))
            currentBody.addView(button("Refresh settings", R.drawable.ic_refresh,
                rootOnly = true) { loadSettings() })
            engsetBody.addView(current)
            val intervalInput = rateInput("interval sec e.g. 30")
            intervalInputRef = intervalInput
            engsetBody.addView(row(intervalInput,
                button("Save interval", rootOnly = true) {
                    val v = intervalInput.text.toString().trim()
                    if (v.matches(Regex("[0-9]+"))) {
                        runEngine("set interval $v", settingsText) {
                            Engine.run(shell, "database.sh",
                                "set settings interval $v")
                        }
                    } else toast("Interval must be a number of seconds")
                }))
            engsetBody.addView(settingToggleRow("Manage tethering offload",
                "manage_offload"))
            engsetBody.addView(settingToggleRow("Strict dual-stack (IPv6)",
                "strict_dual_stack"))
            engsetBody.addView(settingToggleRow("Allow replacing foreign qdisc",
                "allow_replace_foreign"))
            engsetBody.addView(rootHint())
            addView(engsetDetails)
        })

        page.addView(buildFaqCard())

        page.addView(card().apply {
            val (how, howBody) = expandable(R.drawable.ic_settings,
                "How the app is put together")
            howBody.addView(text(
                "The shell engine ships inside the APK and is installed by root to " +
                    "/data/adb/scgkeg-app/engine with its own state directory. The app " +
                    "is a frontend over the existing engine scripts; shaping logic is " +
                    "unchanged from the module. The app presents nine independent " +
                    "pages matching the module's information architecture.",
                13f, R.color.on_surface_muted).apply { setPadding(0, dp(4), 0, dp(6)) })
            addView(how)

            val (limits, limitsBody) = expandable(R.drawable.ic_warning, "Honest limits")
            limitsBody.addView(text(
                "• Boot/hotspot auto-reactivation follows your About toggles; if they are off, start the supervisor manually. Restored limits reconcile on the first supervisor cycle, not instantly.\n" +
                    "• Uninstalling does not remove /data/adb/scgkeg-app or tc/iptables " +
                    "rules — clear limits first.\n" +
                    "• Upload policing can be bypassed by hardware tethering offload " +
                    "on some devices. A trial counts only when proof_verdict=proven; " +
                    "restore=incomplete means a hotspot restart may be needed.\n" +
                    "• Automatic portal sign-in is not guaranteed on any guest " +
                    "device. Blocking is off by default; the gate always uses " +
                    "all-http-redirect, IPv6 may bypass if v6 blocking is " +
                    "incomplete, strict Private DNS is cut while blocked, and " +
                    "the health probe proves localhost, not the guest path. " +
                    "Removal failure is reported, never called open.\n" +
                    "• Device quotas count IPv4 only. The privacy lock protects " +
                    "opening the app only; anyone who knows the phone code can " +
                    "open it if you allow that, and a forgotten secret plus lost " +
                    "recovery code means clearing app data.\n" +
                    "• Shizuku as shell (uid 2000) cannot limit hotspot " +
                    "clients; Shizuku running as root (uid 0) can, and the " +
                    "app routes engine commands through it then.",
                13f, R.color.on_surface_muted).apply { setPadding(0, dp(4), 0, dp(6)) })
            addView(limits)
        })

        // App info and channels stay on Settings; Appearance is a separate page.
        page.addView(card().apply {
            addView(sectionHeader(R.drawable.ic_info, "About"))
            addView(text("SCGKEG app v${appVersionName()} — standalone app fork of the SCGKEG " +
                "engine (module main b7d685a plus portal PR #54). Root does the " +
                "shaping; Shizuku's power follows its real uid and the app says which.",
                14f).apply { setPadding(0, dp(10), 0, 0) })
            addView(linkRow("Telegram channel: t.me/SCGKEG",
                "https://t.me/SCGKEG", R.drawable.ic_telegram))
            addView(linkRow("Telegram: @GEKA_EP",
                "https://t.me/GEKA_EP", R.drawable.ic_telegram))
            addView(linkRow("GitHub app repo: github.com/geka-instinct/scgkeg-app",
                "https://github.com/geka-instinct/scgkeg-app", R.drawable.ic_github))
            addView(linkRow("GitHub module repo: github.com/geka-instinct/scgkeg",
                "https://github.com/geka-instinct/scgkeg", R.drawable.ic_github))
            addView(text(
                "QR codes are generated offline by the Nayuki QR Code generator " +
                    "(MIT license, included in the app).",
                12f, R.color.on_surface_muted).apply { setPadding(0, dp(10), 0, 0) })
            val (ver, verBody) = expandable(R.drawable.ic_info,
                "Engine and app version") {
                loadInto(versionText, "module.prop") {
                    shell.exec("cat ${Engine.ENGINE_DIR}/module.prop", timeoutSec = 15)
                }
            }
            versionText = codeText("Expand to read engine version.")
            verBody.addView(outputBlock(versionText))
            verBody.addView(text(
                "App v${appVersionName()} (versionCode ${appVersionCode()}). Engine: module main " +
                    "b7d685a plus portal PR #54 (c8ea12e) with the app enforce switch. " +
                    "The engine profile line v0.1.0-app / versionCode 1 in " +
                    "module.prop is an internal engine composition label, not " +
                    "the app version and not an old app. In-app update checking " +
                    "is not available: the module update channel belongs to the " +
                    "KernelSU module, and this app is updated by installing a " +
                    "newer APK.",
                12f, R.color.on_surface_muted).apply { setPadding(0, dp(8), 0, dp(6)) })
            addView(ver)
        })
        return page
    }

    // ---- privacy lock -----------------------------------------------------

    private fun buildLockOverlay(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        setBackgroundColor(color(R.color.bg))
        setPadding(dp(28), dp(28), dp(28), dp(28))
        visibility = View.GONE
        isClickable = true
        isFocusable = true
        layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT)
        addView(ImageView(this@MainActivity).apply {
            setImageResource(R.mipmap.ic_launcher)
            layoutParams = LinearLayout.LayoutParams(dp(72), dp(72))
                .apply { gravity = Gravity.CENTER_HORIZONTAL }
            contentDescription = "SCGKEG"
        })
        addView(text("SCGKEG is locked", 20f, bold = true).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(16), 0, 0)
        })
        lockHintText = text("Enter your PIN to open the app.", 14f,
            R.color.on_surface_muted).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, 0)
        }
        addView(lockHintText)
        lockInput = rateInput("PIN or password").apply {
            layoutParams = LinearLayout.LayoutParams(dp(260),
                ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(16); gravity = Gravity.CENTER_HORIZONTAL }
            gravity = Gravity.CENTER
        }
        addView(lockInput!!)
        lockErrorText = text("", 13f, R.color.error).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, 0)
        }
        addView(lockErrorText)
        addView(button("Unlock", primary = true) { unlockWithSecret() }
            .apply {
                layoutParams = LinearLayout.LayoutParams(dp(260),
                    ViewGroup.LayoutParams.WRAP_CONTENT)
                    .apply { topMargin = dp(12); gravity = Gravity.CENTER_HORIZONTAL }
            })
        lockBioBtn = button("Use fingerprint, face or phone code") {
            promptBiometric(AppLock.AuthPurpose.UNLOCK) { hideLock() }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(dp(260),
                ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(8); gravity = Gravity.CENTER_HORIZONTAL }
        }
        addView(lockBioBtn!!)
        lockOverlayRecoveryText = text("", 12f, R.color.on_surface_muted)
            .apply {
                gravity = Gravity.CENTER
                setPadding(dp(24), dp(10), dp(24), 0)
            }
        addView(lockOverlayRecoveryText)
        lockForgotBtn = button("Forgot PIN or password? Use recovery code") {
            showRecoveryDialog()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(dp(300),
                ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(8)
                    gravity = Gravity.CENTER_HORIZONTAL }
        }
        addView(lockForgotBtn)
    }

    /** Drive overlay + FLAG_SECURE from AppLock decisions only. */
    private fun applyLockDecision(decision: AppLock.LockDecision,
                                  autoBiometric: Boolean) {
        if (AppLock.enabled(prefs()) || decision.showLock)
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        if (decision.showLock) showLock(autoBiometric)
        else if (decision.hideLock) hideLock()
    }

    private fun showLock(autoBiometric: Boolean = true) {
        if (!AppLock.enabled(prefs())) return
        if (!::lockOverlay.isInitialized) return
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val pin = AppLock.secretType(prefs()) == "pin"
        val state = AppLock.secretState(prefs())
        lockHintText.text = when (state) {
            AppLock.SecretState.KEYSTORE_KEY_LOST -> tr(
                "The keystore key for this lock is lost, so the correct PIN or password can no longer verify. Use fingerprint, face, phone code or the recovery code.")
            AppLock.SecretState.KEYSTORE_UNAVAILABLE -> tr(
                "The Android keystore is unavailable right now, so the PIN or password cannot verify yet. Try again, or use fingerprint, face, phone code or the recovery code.")
            AppLock.SecretState.CORRUPT -> tr(
                "The saved lock data is corrupt, so the PIN or password cannot verify. Use fingerprint, face, phone code or the recovery code.")
            else -> tr(if (pin) "Enter your PIN to open the app."
                else "Enter your password to open the app.")
        }
        lockInput?.apply {
            setText("")
            inputType = if (pin)
                InputType.TYPE_CLASS_NUMBER or
                    InputType.TYPE_NUMBER_VARIATION_PASSWORD
            else InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        lockErrorText.text = ""
        val promptWanted = AppLock.biometricWanted(prefs()) ||
            AppLock.deviceCredentialWanted(prefs())
        val bioOk = promptWanted &&
            AppLock.biometricUnavailableReason(this, prefs()) == null
        lockBioBtn?.visibility = if (bioOk) View.VISIBLE else View.GONE
        if (::lockOverlayRecoveryText.isInitialized) {
            lockOverlayRecoveryText.text =
                if (AppLock.hasRecoveryCode(prefs()))
                    tr("A recovery code exists for this lock. It is the only way back if you forget the secret and cannot use biometric or phone code.")
                else "⚠️ " + tr("No recovery code exists for this older lock. If you forget the secret and cannot use biometric or phone code, clearing app data is the only way back and it destroys saved names, Wi-Fi details and app quotas.")
        }
        if (::lockForgotBtn.isInitialized)
            lockForgotBtn.visibility =
                if (AppLock.hasRecoveryCode(prefs()))
                    View.VISIBLE else View.GONE
        lockOverlay.visibility = View.VISIBLE
        lockOverlay.bringToFront()
        if (autoBiometric && bioOk &&
            !AppLock.authSnapshot().authenticating)
            promptBiometric(AppLock.AuthPurpose.UNLOCK) { hideLock() }
    }

    private fun hideLock() {
        if (::lockOverlay.isInitialized)
            lockOverlay.visibility = View.GONE
        lockInput?.setText("")
        if (!AppLock.enabled(prefs()))
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    private fun verifyMessage(r: AppLock.VerifyResult): String =
        when (r.status) {
            AppLock.VerifyStatus.WAIT ->
                tr("Too many wrong tries. Wait") + " " +
                    r.waitSeconds + " " + tr("seconds, then try again.")
            AppLock.VerifyStatus.WRONG ->
                tr("Wrong PIN or password.") +
                    if (r.nextWaitSeconds > 0)
                        " " + tr("One more wrong try waits") + " " +
                            r.nextWaitSeconds + " " + tr("seconds.")
                    else ""
            AppLock.VerifyStatus.KEYSTORE_KEY_LOST -> tr(
                "The keystore key is lost; this secret can never verify. Use biometric, phone code or the recovery code.")
            AppLock.VerifyStatus.KEYSTORE_UNAVAILABLE -> tr(
                "The Android keystore is unavailable right now; try again later or use biometric, phone code or the recovery code.")
            AppLock.VerifyStatus.CORRUPT -> tr(
                "The saved lock data is corrupt; use biometric, phone code or the recovery code.")
            AppLock.VerifyStatus.NO_RECOVERY_CODE -> tr(
                "No recovery code exists for this lock.")
            AppLock.VerifyStatus.NOT_SET -> tr("No lock secret is set.")
            AppLock.VerifyStatus.SUCCESS -> ""
        }

    private fun unlockWithSecret() {
        val secret = lockInput?.text?.toString().orEmpty()
        if (secret.isEmpty()) return
        val token = AppLock.beginAuth(AppLock.AuthPurpose.UNLOCK,
            AppLock.AuthKind.SECRET_ENTRY) ?: return
        io.execute {
            val result = AppLock.verifyDetailed(prefs(), secret)
            val done = AppLock.completeAuth(token, result.success)
            runOnUiThread {
                when {
                    done.accepted && done.hideLock -> hideLock()
                    result.success -> lockErrorText.text = tr(
                        "That authentication was interrupted by backgrounding, so it did not unlock. Try again.")
                    else -> lockErrorText.text = verifyMessage(result)
                }
                if (done.showLock && !done.hideLock)
                    showLock(autoBiometric = false)
            }
        }
    }

    /**
     * Framework BiometricPrompt configured only from AppLock, so
     * the disclosure on the card cannot drift from behaviour
     * (M20). The auth token dies on backgrounding (M21).
     */
    private fun promptBiometric(purpose: AppLock.AuthPurpose,
                                onSuccess: () -> Unit) {
        val reason = AppLock.biometricUnavailableReason(this, prefs())
        if (reason != null) { toast(reason); return }
        val token = AppLock.beginAuth(purpose,
            AppLock.AuthKind.BIOMETRIC_PROMPT) ?: return
        try {
            val builder = android.hardware.biometrics.BiometricPrompt
                .Builder(this)
                .setTitle(tr("Unlock SCGKEG"))
                .setSubtitle(tr("Confirm it is you"))
            val authenticators = AppLock.promptAuthenticators(prefs())
            if (authenticators != null) {
                builder.setAllowedAuthenticators(authenticators)
            } else if (Build.VERSION.SDK_INT == 29) {
                @Suppress("DEPRECATION")
                builder.setDeviceCredentialAllowed(
                    AppLock.legacyDeviceCredentialAllowed(prefs()))
            }
            if (AppLock.promptNeedsNegativeButton(prefs())) {
                builder.setNegativeButton(tr("Use PIN or password"),
                    mainExecutor) { _, _ -> AppLock.cancelAuth(token) }
            }
            builder.build().authenticate(
                android.os.CancellationSignal(), mainExecutor,
                object : android.hardware.biometrics.BiometricPrompt
                    .AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(
                        result: android.hardware.biometrics
                            .BiometricPrompt.AuthenticationResult?) {
                        val done = AppLock.completeAuth(token, true)
                        if (done.accepted &&
                            (purpose == AppLock.AuthPurpose.UNLOCK ||
                                done.authorizedChange)) onSuccess()
                        else if (done.showLock)
                            showLock(autoBiometric = false)
                    }
                    override fun onAuthenticationError(
                        errorCode: Int, errString: CharSequence?) {
                        val done = AppLock.cancelAuth(token)
                        if (done.showLock &&
                            ::lockOverlay.isInitialized &&
                            lockOverlay.visibility == View.VISIBLE)
                            lockErrorText.text = tr(
                                "Biometric unlock did not work. Use your PIN or password.")
                    }
                    override fun onAuthenticationFailed() {}
                })
        } catch (_: Exception) {
            AppLock.cancelAuth(token)
            toast("Biometric unlock is not available right now.")
        }
    }

    /** Authorize a lock change/disable with a token that
     *  backgrounding invalidates; detailed failure reasons. */
    private fun authorizeLockChange(currentSecret: String,
                                    onAuthorized: () -> Unit) {
        if (!AppLock.enabled(prefs())) { onAuthorized(); return }
        if (currentSecret.isNotEmpty()) {
            val token = AppLock.beginAuth(
                AppLock.AuthPurpose.AUTHORIZE_CHANGE,
                AppLock.AuthKind.SECRET_ENTRY) ?: run {
                toast("Another authentication is already running.")
                return
            }
            io.execute {
                val result = AppLock.verifyDetailed(prefs(),
                    currentSecret)
                val done = AppLock.completeAuth(token, result.success)
                runOnUiThread {
                    if (done.accepted && done.authorizedChange)
                        onAuthorized()
                    else toast(if (result.success)
                        "That authentication was interrupted by backgrounding, so nothing changed."
                    else verifyMessage(result))
                }
            }
            return
        }
        val promptWanted = AppLock.biometricWanted(prefs()) ||
            AppLock.deviceCredentialWanted(prefs())
        if (promptWanted &&
            AppLock.biometricUnavailableReason(this, prefs()) == null) {
            promptBiometric(AppLock.AuthPurpose.AUTHORIZE_CHANGE) {
                onAuthorized() }
            return
        }
        toast("Enter your current PIN or password first.")
    }

    /** Recovery code shown exactly once, never stored (M22). */
    private fun showRecoveryCodeModal(code: String) {
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        AlertDialog.Builder(this)
            .setTitle(tr("Save your recovery code now"))
            .setMessage(tr("This code is shown only once and is not stored in the app. Write it somewhere safe outside the phone. Anyone with it can reset or disable this lock. The previous recovery code no longer works.") +
                "\n\n" + code)
            .setPositiveButton(tr("I saved it"), null)
            .setNeutralButton(tr("Copy recovery code")) { _, _ ->
                copyText(code,
                    tr("Recovery code copied; clipboard clears in 60 seconds"),
                    sensitive = true)
            }
            .setCancelable(false)
            .show()
    }

    /** Forgot-secret flow: reset with a new secret, or disable. */
    private fun showRecoveryDialog() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        fun field(hint: String, numeric: Boolean = false) =
            EditText(this).apply {
                this.hint = tr(hint)
                inputType = if (numeric)
                    InputType.TYPE_CLASS_TEXT or
                        InputType.TYPE_TEXT_VARIATION_PASSWORD
                else InputType.TYPE_CLASS_TEXT or
                    InputType.TYPE_TEXT_VARIATION_PASSWORD
                textSize = 15f
                setTextColor(color(R.color.on_surface))
                setHintTextColor(color(R.color.on_surface_muted))
                background = roundedBg(color(R.color.surface_variant),
                    12, color(R.color.outline))
                setPadding(dp(14), dp(10), dp(14), dp(10))
                minHeight = dp(48)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT)
                    .apply { topMargin = dp(8) }
            }
        val codeIn = field("Recovery code")
        val newIn = field("New PIN or password")
        val confirmIn = field("Repeat new PIN or password")
        box.addView(text(
            "Enter the recovery code, then choose a new PIN or password. " +
                "Resetting consumes the code and issues a fresh one shown once. " +
                "Or disable the lock with the code instead.",
            13f, R.color.on_surface_muted))
        box.addView(codeIn); box.addView(newIn); box.addView(confirmIn)
        val dialog = AlertDialog.Builder(this)
            .setTitle(tr("Forgot PIN or password? Use recovery code"))
            .setView(box)
            .setPositiveButton(tr("Reset with recovery code"), null)
            .setNeutralButton(tr("Disable lock with recovery code"), null)
            .setNegativeButton(tr("Cancel"), null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener {
                    val code = codeIn.text.toString()
                    val secret = newIn.text.toString()
                    val type = AppLock.secretType(prefs())
                    val valid = AppLock.secretMatchesType(type, secret)
                    if (!valid) {
                        toast(if (type == "pin")
                            "PIN must be 4 to 12 digits."
                        else "Password must be at least 6 characters.")
                        return@setOnClickListener
                    }
                    if (secret != confirmIn.text.toString()) {
                        toast("The two secrets do not match.")
                        return@setOnClickListener
                    }
                    io.execute {
                        val r = AppLock.resetWithRecovery(prefs(), code,
                            type, secret,
                            AppLock.biometricWanted(prefs()),
                            AppLock.timing(prefs()),
                            AppLock.deviceCredentialWanted(prefs()))
                        runOnUiThread {
                            if (r.success) {
                                dialog.dismiss()
                                hideLock()
                                refreshLockStatus()
                                r.set?.recoveryCode?.let {
                                    showRecoveryCodeModal(it) }
                                toast("Privacy lock saved.")
                            } else toast(verifyMessage(r.verify))
                        }
                    }
                }
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL)
                .setOnClickListener {
                    val code = codeIn.text.toString()
                    io.execute {
                        val r = AppLock.disableWithRecovery(prefs(),
                            code)
                        runOnUiThread {
                            if (r.success) {
                                dialog.dismiss()
                                hideLock()
                                refreshLockStatus()
                                toast("Privacy lock disabled.")
                            } else toast(verifyMessage(r))
                        }
                    }
                }
        }
        dialog.show()
    }

    private fun buildPrivacyCard(): LinearLayout = card().apply {
        val (details, body) = expandable(R.drawable.ic_root,
            "Privacy lock")
        noticeTargets["privacy-lock"] = details
        body.addView(text(
            "Optional lock for opening this app: PIN or password, " +
                "fingerprint or face where the phone supports it. Off by " +
                "default. It protects opening the app only; it does not " +
                "encrypt the root engine files, and anyone with root on " +
                "this phone can read them. The secret is stored only as a " +
                "salted hash and is never included in export files.",
            13f, R.color.on_surface_muted).apply { setPadding(0, dp(8), 0, 0) })
        body.addView(text(
            "⚠️ Before you enable it: if you forget the secret and lose " +
                "the recovery code, and biometric or phone code cannot " +
                "open it, there is no way back except clearing app data, " +
                "which destroys saved names, Wi-Fi details and app quotas. " +
                "The recovery code is shown only once when you save; store " +
                "it outside the phone. Screenshots are blocked while the " +
                "lock is enabled. The notification Stop button still works " +
                "while locked; it only stops the supervisor and shows or " +
                "changes nothing else.",
            12f, R.color.warning).apply { setPadding(0, dp(8), 0, 0) })
        lockStatusText = text("Lock: off", 14f, bold = true)
            .apply { setPadding(0, dp(10), 0, 0) }
        body.addView(lockStatusText)
        lockChoiceType = AppLock.secretType(prefs())
        lockChoiceBio = AppLock.biometricWanted(prefs())
        lockChoiceTiming = AppLock.timing(prefs())
        lockChoiceDeviceCred = AppLock.deviceCredentialWanted(prefs())
        var pinBtn: Button? = null
        var passBtn: Button? = null
        var bioOnBtn: Button? = null
        var bioOffBtn: Button? = null
        var credOnBtn: Button? = null
        var credOffBtn: Button? = null
        val timingBtns = mutableMapOf<String, Button>()
        val disclosureText = text("", 12f, R.color.warning).apply {
            setPadding(0, dp(6), 0, 0) }
        lockCardRecoveryText = text("", 12f, R.color.on_surface_muted)
            .apply { setPadding(0, dp(8), 0, 0) }
        fun refreshChoices() {
            pinBtn?.let { restyleToggle(it, lockChoiceType == "pin") }
            passBtn?.let { restyleToggle(it, lockChoiceType == "password") }
            bioOnBtn?.let { restyleToggle(it, lockChoiceBio) }
            bioOffBtn?.let { restyleToggle(it, !lockChoiceBio) }
            credOnBtn?.let { restyleToggle(it, lockChoiceDeviceCred) }
            credOffBtn?.let { restyleToggle(it, !lockChoiceDeviceCred) }
            timingBtns.forEach { (k, b) ->
                restyleToggle(b, lockChoiceTiming == k) }
            // Disclosure follows the choice being made, in the exact
            // words AppLock uses for the saved setting (M20).
            disclosureText.text = tr(when {
                Build.VERSION.SDK_INT < 28 ->
                    "Biometric unlock needs Android 9 or newer on this phone; only the app PIN or password opens it."
                Build.VERSION.SDK_INT == 28 ->
                    "Fingerprint or face here is weak biometric. The phone screen-lock code is not accepted by this prompt on Android 9."
                !lockChoiceDeviceCred ->
                    "Fingerprint or face here is weak biometric. The phone screen-lock code is not accepted, because you turned that off; changing or disabling this lock needs the app PIN or password, or biometric."
                else ->
                    "Fingerprint or face here is weak biometric, and the prompt also accepts this phone's screen-lock PIN, pattern or password. Anyone who knows the phone unlock code can open SCGKEG and can also change or disable this lock without the app PIN or password."
            })
            refreshLockStatus()
        }
        body.addView(text("Secret type", 14f, bold = true)
            .apply { setPadding(0, dp(12), 0, 0) })
        pinBtn = button("PIN") { lockChoiceType = "pin"; refreshChoices() }
        passBtn = button("Password") {
            lockChoiceType = "password"; refreshChoices() }
        body.addView(row(pinBtn!!, passBtn!!))
        body.addView(text(
            "Changing type without a new secret only works if your current " +
                "secret already fits the new type; otherwise enter a new secret.",
            12f, R.color.on_surface_muted).apply { setPadding(0, dp(6), 0, 0) })
        val newSecret = rateInput("New PIN or password").apply {
            layoutParams = LinearLayout.LayoutParams(dp(260),
                ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(10); marginEnd = dp(8) }
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val confirmSecret = rateInput("Repeat new PIN or password").apply {
            layoutParams = LinearLayout.LayoutParams(dp(260),
                ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(10); marginEnd = dp(8) }
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val currentSecret = rateInput("Current PIN or password").apply {
            layoutParams = LinearLayout.LayoutParams(dp(260),
                ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(10); marginEnd = dp(8) }
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        body.addView(row(newSecret))
        body.addView(row(confirmSecret))
        body.addView(text("Fingerprint or face", 14f, bold = true)
            .apply { setPadding(0, dp(12), 0, 0) })
        val bioReason = AppLock.biometricUnavailableReason(
            this@MainActivity, prefs())
        if (bioReason != null) {
            body.addView(text(bioReason, 12f, R.color.on_surface_muted)
                .apply { setPadding(0, dp(6), 0, 0) })
        }
        bioOnBtn = button("Biometric on") {
            if (bioReason != null) toast(bioReason)
            else { lockChoiceBio = true; refreshChoices() }
        }
        bioOffBtn = button("Biometric off") {
            lockChoiceBio = false; refreshChoices() }
        body.addView(row(bioOnBtn!!, bioOffBtn!!))
        body.addView(text("Phone screen-lock code", 14f, bold = true)
            .apply { setPadding(0, dp(12), 0, 0) })
        body.addView(disclosureText)
        credOnBtn = button("Phone code allowed") {
            lockChoiceDeviceCred = true; refreshChoices() }
        credOffBtn = button("Phone code not allowed") {
            lockChoiceDeviceCred = false; refreshChoices() }
        body.addView(row(credOnBtn!!, credOffBtn!!))
        body.addView(text(AppLock.throttlePolicy().plainText,
            12f, R.color.on_surface_muted).apply {
            setPadding(0, dp(8), 0, 0) })
        body.addView(text("Lock timing", 14f, bold = true)
            .apply { setPadding(0, dp(12), 0, 0) })
        val timings = listOf(
            "immediate" to "Immediately on any pause",
            "background" to "When fully in background",
            "timeout1" to "After 1 min in background",
            "timeout5" to "After 5 min in background",
            "timeout15" to "After 15 min in background")
        var timingRow: LinearLayout? = null
        timings.forEachIndexed { i, (key, label) ->
            if (i % 2 == 0) {
                timingRow = row()
                body.addView(timingRow)
            }
            val b = button(label) {
                lockChoiceTiming = key; refreshChoices() }
            timingBtns[key] = b
            timingRow?.addView(b)
        }
        body.addView(text(
            "Immediately locks on any pause, even partial covering. " +
                "Background and timeout timings cover the screen in recents " +
                "at once; the timeout is only the background absence before " +
                "the secret is required again. Recreating the app always " +
                "locks. The system document picker trip does not relock. " +
                "Backgrounding during authentication cancels that attempt.",
            12f, R.color.on_surface_muted).apply { setPadding(0, dp(8), 0, 0) })
        body.addView(lockCardRecoveryText)
        body.addView(text(
            "Changing or disabling the lock needs your current PIN, " +
                "password or biometric first.",
            12f, R.color.on_surface_muted).apply { setPadding(0, dp(10), 0, 0) })
        body.addView(row(currentSecret))
        fun doSave(secret: String) {
            authorizeLockChange(currentSecret.text.toString()) {
                io.execute {
                    if (secret.isNotEmpty()) {
                        val r = AppLock.setSecret(prefs(),
                            lockChoiceType, secret, lockChoiceBio,
                            lockChoiceTiming, lockChoiceDeviceCred)
                        runOnUiThread {
                            if (r.saved) {
                                newSecret.setText("")
                                confirmSecret.setText("")
                                currentSecret.setText("")
                                refreshChoices()
                                toast("Privacy lock saved.")
                                r.recoveryCode?.let {
                                    showRecoveryCodeModal(it) }
                            } else toast(
                                "⚠️ Privacy lock was not saved.")
                        }
                    } else {
                        val ok = AppLock.updateOptions(prefs(),
                            lockChoiceBio, lockChoiceTiming,
                            lockChoiceType, lockChoiceDeviceCred)
                        runOnUiThread {
                            if (ok) {
                                currentSecret.setText("")
                                refreshChoices()
                                toast("Privacy lock saved.")
                            } else toast(
                                "⚠️ Privacy lock settings were not saved.")
                        }
                    }
                }
            }
        }
        body.addView(row(
            button("Save lock settings", primary = true) {
                val secret = newSecret.text.toString()
                val confirm = confirmSecret.text.toString()
                val enabling = !AppLock.enabled(prefs())
                if (enabling && secret.isEmpty()) {
                    toast("Choose a PIN or password first.")
                    return@button
                }
                if (secret.isNotEmpty()) {
                    if (!AppLock.secretMatchesType(lockChoiceType,
                            secret)) {
                        toast(if (lockChoiceType == "pin")
                            "PIN must be 4 to 12 digits."
                        else "Password must be at least 6 characters.")
                        return@button
                    }
                    if (secret != confirm) {
                        toast("The two secrets do not match.")
                        return@button
                    }
                } else if (!enabling &&
                    lockChoiceType != AppLock.secretType(prefs())) {
                    // L12: type change must be real or refused.
                    val current = currentSecret.text.toString()
                    if (current.isEmpty()) {
                        toast("To change the secret type, enter your current secret or a new secret first.")
                        return@button
                    }
                    if (!AppLock.secretMatchesType(lockChoiceType,
                            current)) {
                        toast("Your current secret does not fit the new type. Enter a new secret for it instead; nothing was saved.")
                        return@button
                    }
                }
                if (enabling) {
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle(tr("Enable privacy lock?"))
                        .setMessage(tr("You will be shown a recovery code once. If you forget the secret and lose that code, and biometric or phone code cannot open the app, clearing app data is the only way back and it destroys saved names, Wi-Fi details and app quotas."))
                        .setPositiveButton(tr("Enable lock")) { _, _ ->
                            doSave(secret) }
                        .setNegativeButton(tr("Cancel"), null)
                        .show()
                } else doSave(secret)
            },
            button("Disable lock") {
                if (!AppLock.enabled(prefs())) {
                    toast("Lock is already off.")
                    return@button
                }
                authorizeLockChange(currentSecret.text.toString()) {
                    val ok = AppLock.disable(prefs())
                    if (ok) {
                        lockChoiceBio = false
                        currentSecret.setText("")
                        hideLock()
                        refreshChoices()
                        toast("Privacy lock disabled.")
                    } else toast("⚠️ Privacy lock was not disabled.")
                }
            }
        ))
        body.addView(row(
            button("Regenerate recovery code") {
                if (!AppLock.enabled(prefs())) {
                    toast("Lock is already off.")
                    return@button
                }
                authorizeLockChange(currentSecret.text.toString()) {
                    io.execute {
                        val code = AppLock.regenerateRecoveryCode(
                            prefs())
                        runOnUiThread {
                            currentSecret.setText("")
                            refreshChoices()
                            if (code != null)
                                showRecoveryCodeModal(code)
                            else toast(
                                "⚠️ Recovery code was not regenerated.")
                        }
                    }
                }
            },
            button("Forgot PIN or password? Use recovery code") {
                if (AppLock.hasRecoveryCode(prefs()))
                    showRecoveryDialog()
                else toast("No recovery code exists for this lock.")
            }
        ))
        addView(details)
        refreshChoices()
    }

    private fun refreshLockStatus() {
        if (!::lockStatusText.isInitialized) return
        val p = prefs()
        lockStatusText.text = if (!AppLock.enabled(p)) tr("Lock: off")
        else tr("Lock: on") + " · " +
            (if (AppLock.secretType(p) == "pin") "PIN"
             else tr("Password")) +
            (if (AppLock.biometricWanted(p))
                " · " + tr("Fingerprint or face") else "") +
            (if (AppLock.deviceCredentialWanted(p))
                " · " + tr("Phone code allowed") else "") +
            " · " + tr(when (AppLock.timing(p)) {
                "immediate" -> "Immediately on any pause"
                "background" -> "When fully in background"
                "timeout1" -> "After 1 min in background"
                "timeout5" -> "After 5 min in background"
                else -> "After 15 min in background"
            }) +
            when (AppLock.secretState(p)) {
                AppLock.SecretState.KEYSTORE_KEY_LOST ->
                    "\n⚠️ " + tr("Keystore key lost: the secret cannot verify; use biometric, phone code or recovery code.")
                AppLock.SecretState.KEYSTORE_UNAVAILABLE ->
                    "\n⚠️ " + tr("Android keystore unavailable right now.")
                AppLock.SecretState.CORRUPT ->
                    "\n⚠️ " + tr("Saved lock data is corrupt; use biometric, phone code or recovery code.")
                else -> ""
            }
        if (::lockCardRecoveryText.isInitialized) {
            lockCardRecoveryText.text = when {
                !AppLock.enabled(p) -> ""
                AppLock.hasRecoveryCode(p) ->
                    tr("Recovery code: set. Regenerating shows a fresh code once and invalidates the old one.")
                else -> "⚠️ " + tr("Recovery code: none for this older lock. Regenerate one now while you can still authenticate.")
            }
        }
    }

    private fun buildUploadMethodsCard(): LinearLayout = card().apply {
        val (details, body) = expandable(R.drawable.ic_upload,
            "Upload limit methods (trials)")
        noticeTargets["upload-methods"] = details
        body.addView(text(
            "On some phones hotspot upload bypasses the shaper (hardware " +
                "acceleration, then BPF offload), so the upload limit is " +
                "installed but does not hold. Try one method at a time on " +
                "your device: each trial lasts five minutes and shows " +
                "counters. A verified watchdog plus reconcile revert it; " +
                "if the watchdog dies or restore is incomplete, the app " +
                "says so instead of claiming success. It worked only when " +
                "the verdict says proof_verdict=proven: pass-through 95-110% " +
                "with enough data and client speed near the limit. Over " +
                "100% or too little data is never success.",
            13f, R.color.on_surface_muted).apply { setPadding(0, dp(8), 0, 0) })
        uploadStateText = codeText("Expand or refresh to read trial state.")
        body.addView(outputBlock(uploadStateText))
        body.addView(row(
            button("Probe this phone", R.drawable.ic_doctor, rootOnly = true) {
                runEngine("upload probe", uploadOutput) {
                    Engine.runAppScript(shell, "upload_methods.sh", "probe",
                        timeoutSec = 90)
                }
            },
            button("Trial counters", R.drawable.ic_refresh, rootOnly = true) {
                runEngine("upload counters", uploadOutput) {
                    Engine.runAppScript(shell, "upload_methods.sh", "counters")
                }
            },
            button("Stop trial and restore", R.drawable.ic_stop, rootOnly = true) {
                runEngine("upload stop", uploadOutput) {
                    Engine.runAppScript(shell, "upload_methods.sh", "stop")
                }
            }
        ))

        // Method 1: hardware acceleration off + upstream egress HTB.
        val (m1, m1Body) = expandable(R.drawable.ic_upload,
            "Method 1: hardware acceleration off + upstream limit")
        m1Body.addView(text(
            "What: turns off tethering hardware acceleration (the official " +
                "developer-options switch; the previous value is saved before " +
                "the trial and restored with read-back, including after a " +
                "reboot by reconcile; a failed restore is reported), then " +
                "shapes upload on the upstream interface where BPF-redirected " +
                "hotspot packets still pass. Global limit only: after NAT, " +
                "IPv4 clients cannot be told apart there, and the phone own " +
                "traffic shares the limit, so keep the phone idle during the " +
                "proof upload. Risks: more battery and heat while tethering; " +
                "you may need to restart the hotspot once after the switch " +
                "flips, and clients may lose internet until you stop the " +
                "trial or restart the hotspot. How to tell: upload from one " +
                "client; only proof_verdict=proven (95-110% pass-through " +
                "with enough data and speed near the trial rate) means it " +
                "works on this phone.",
            13f, R.color.on_surface_muted).apply { setPadding(0, dp(6), 0, 0) })
        val rateInput = rateInput("Trial rate kbit/s e.g. 2048").apply {
            layoutParams = LinearLayout.LayoutParams(dp(240),
                ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(10); marginEnd = dp(8) }
            setText("2048")
        }
        m1Body.addView(row(rateInput))
        m1Body.addView(button("Start method 1 trial (5 min)",
            R.drawable.ic_play, primary = true, rootOnly = true) {
            val v = rateInput.text.toString().trim()
            if (v.matches(Regex("[0-9]+"))) {
                runEngine("upload trial-hw $v", uploadOutput) {
                    Engine.runAppScript(shell, "upload_methods.sh",
                        "trial-hw $v 300", timeoutSec = 90)
                }
            } else toast("Rate must look like 512, 512k or 1.5M")
        })
        body.addView(m1)

        // Method 2: BPF tethering offload off, per-device path back.
        val (m2, m2Body) = expandable(R.drawable.ic_upload,
            "Method 2: BPF offload off + per-device limits")
        m2Body.addView(text(
            "What: hardware acceleration off, plus removing only the " +
                "system BPF tethering filters from the hotspot interface so " +
                "packets return to the normal kernel path where per-device " +
                "upload limits apply. A verified watchdog re-removes them if " +
                "the system re-adds them during the trial. Risks: this " +
                "touches a system component and clients may lose internet " +
                "until you stop the trial or restart the hotspot. Restore " +
                "re-adds every deleted tethering filter and verifies each; " +
                "if that fails it reports restore=incomplete and a hotspot " +
                "restart is needed. How to tell: set a per-device upload " +
                "limit first, upload from that device, and read the police " +
                "counters and proof_verdict; without a per-device limit the " +
                "verdict is inconclusive.",
            13f, R.color.on_surface_muted).apply { setPadding(0, dp(6), 0, 0) })
        m2Body.addView(button("Start method 2 trial (5 min)",
            R.drawable.ic_play, primary = true, rootOnly = true) {
            AlertDialog.Builder(this@MainActivity)
                .setTitle(tr("Method 2: BPF offload off + per-device limits"))
                .setMessage(tr("Clients may lose internet during this trial until you stop it or restart the hotspot. Restore re-adds every deleted tethering filter and verifies each; if restore is incomplete, a hotspot restart is needed. Set a per-device upload limit first, or the proof verdict will be inconclusive."))
                .setPositiveButton(tr("Start method 2 trial (5 min)")) { _, _ ->
                    runEngine("upload trial-bpf", uploadOutput) {
                        Engine.runAppScript(shell, "upload_methods.sh",
                            "trial-bpf 300", timeoutSec = 90)
                    }
                }
                .setNegativeButton(tr("Cancel"), null)
                .show()
        })
        body.addView(m2)

        // Method 3: own eBPF — document-only in this build.
        val (m3, m3Body) = expandable(R.drawable.ic_info,
            "Method 3: own eBPF program (documented only)")
        m3Body.addView(text(
            "A small eBPF program on the hotspot ingress, ahead of the " +
                "system program, could police each device before BPF offload " +
                "grabs the packet (hardware acceleration must still be off). " +
                "It is not shipped here: an unverified program can drop all " +
                "hotspot traffic and must be built and load-tested per kernel " +
                "first. The probe below only reports what this phone exposes.",
            13f, R.color.on_surface_muted).apply { setPadding(0, dp(6), 0, 0) })
        m3Body.addView(button("Probe eBPF capability", rootOnly = true) {
            runEngine("upload probe-ebpf", uploadOutput) {
                Engine.runAppScript(shell, "upload_methods.sh", "probe-ebpf")
            }
        })
        body.addView(m3)

        // Method 4: own AP — document-only, probe only.
        val (m4, m4Body) = expandable(R.drawable.ic_wifi,
            "Method 4: own access point (documented only)")
        m4Body.addView(text(
            "Running our own hostapd access point would avoid registering " +
                "the hotspot with the system, so no offload would be " +
                "programmed for it. It is also the riskiest: driver " +
                "concurrency, SELinux and a missing dnsmasq can break the " +
                "phone Wi-Fi until reboot. This build only probes for " +
                "hostapd/dnsmasq/iw; it never starts an access point.",
            13f, R.color.on_surface_muted).apply { setPadding(0, dp(6), 0, 0) })
        m4Body.addView(button("Probe own-AP capability", rootOnly = true) {
            runEngine("upload probe-ownap", uploadOutput) {
                Engine.runAppScript(shell, "upload_methods.sh", "probe-ownap",
                    timeoutSec = 90)
            }
        })
        body.addView(m4)

        body.addView(text(
            "Rejected, with reasons: killing ipacm or touching /dev/ipa " +
                "(can break mobile data itself), NOTRACK (breaks NAT), " +
                "accounting maps (count only, no rate), GRO/GSO switches " +
                "(do not change the offload path), and IFB or NFQUEUE alone " +
                "(same bypassed point; useful only after a method above " +
                "brings traffic back to the kernel).",
            12f, R.color.on_surface_muted).apply { setPadding(0, dp(12), 0, 0) })
        body.addView(rootHint())
        uploadOutput = codeText("Engine output will appear here.")
        body.addView(outputBlock(uploadOutput))
        addView(details)
    }


    // ---- auto-reactivation + backup (About) -------------------------------

    private fun restyleToggle(btn: Button, primary: Boolean) {
        if (primary) {
            btn.background = roundedBg(color(R.color.primary), 12)
            btn.setTextColor(color(R.color.on_primary))
        } else {
            btn.background = roundedBg(color(R.color.surface), 12, color(R.color.outline))
            btn.setTextColor(color(R.color.on_surface))
        }
    }

    /** On/Off toggle row bound to a boolean preference, saved at once. */
    private fun prefToggleRow(label: String, key: String, default: Boolean): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(text(label, 14f, bold = true).apply { setPadding(0, dp(12), 0, 0) })
            var onBtn: Button? = null
            var offBtn: Button? = null
            fun refresh() {
                val v = prefs().getBoolean(key, default)
                onBtn?.let { restyleToggle(it, v) }
                offBtn?.let { restyleToggle(it, !v) }
            }
            onBtn = button("On") {
                prefs().edit().putBoolean(key, true).apply(); refresh()
            }
            offBtn = button("Off") {
                prefs().edit().putBoolean(key, false).apply(); refresh()
            }
            addView(row(onBtn!!, offBtn!!))
            refresh()
        }

    private fun buildAutoReactCard(): LinearLayout = card().apply {
        val (details, body) = expandable(R.drawable.ic_refresh, "Auto-reactivation")
        body.addView(prefToggleRow("Auto-activate on device reboot",
            Features.KEY_AUTO_BOOT, true))
        body.addView(prefToggleRow("Auto-activate when the hotspot restarts",
            Features.KEY_AUTO_HOTSPOT, true))
        body.addView(text("When reactivating", 14f, bold = true)
            .apply { setPadding(0, dp(14), 0, 0) })
        var prevBtn: Button? = null
        var freshBtn: Button? = null
        fun refreshMode() {
            val fresh = Features.restoreMode(prefs()) == Features.MODE_FRESH
            prevBtn?.let { restyleToggle(it, !fresh) }
            freshBtn?.let { restyleToggle(it, fresh) }
        }
        prevBtn = button("Restore previous limits and settings") {
            prefs().edit().putString(Features.KEY_RESTORE_MODE,
                Features.MODE_PREVIOUS).apply(); refreshMode()
        }
        freshBtn = button("Start fresh (clear limits, set new ones)") {
            prefs().edit().putString(Features.KEY_RESTORE_MODE,
                Features.MODE_FRESH).apply(); refreshMode()
        }
        body.addView(prevBtn!!)
        body.addView(freshBtn!!)
        refreshMode()
        body.addView(text(
            "Restore keeps your saved global and per-device limits and turns the supervisor back on; they are reconciled on its first cycle, not restored instantly. Start fresh clears limits and app quotas first, so nothing is limited until you set new ones. Device names, portal registrations, Wi-Fi details and the privacy lock are kept either way.",
            13f, R.color.on_surface_muted).apply { setPadding(0, dp(10), 0, 0) })
        body.addView(text(
            "Reactivation only happens if the supervisor was wanted on before; a manual stop wins over a queued reactivation. Root and the engine are checked first and the supervisor start is verified; the notification says what will reconcile or why it failed. If a toggle is off, activation stays manual.",
            13f, R.color.on_surface_muted).apply { setPadding(0, dp(8), 0, dp(6)) })
        addView(details)
    }

    private fun buildBackupCard(): LinearLayout = card().apply {
        val (details, body) = expandable(R.drawable.ic_logs, "Backup: export / import")
        body.addView(text(
            "Export saves device names, per-device and global limits, engine and app quotas, portal registrations, engine settings and app settings (including language) to one JSON file you can move to another phone. The Wi-Fi SSID and password, the privacy-lock secret and recovery code, and the block-unregistered switch are never included. Device names and MAC addresses are included — keep the file private. If any engine file cannot be read, the export is partial and you are warned before saving.",
            13f, R.color.on_surface_muted).apply { setPadding(0, dp(8), 0, 0) })
        body.addView(text(
            "Import replaces the current saved data, including app quotas, with the file's data. Wi-Fi details and the privacy lock on this phone are not changed by import. You see a summary first, including app-quota count and any partial-export warning, and confirm before anything changes.",
            13f, R.color.on_surface_muted).apply { setPadding(0, dp(8), 0, 0) })
        body.addView(row(
            button("Export all saved data", R.drawable.ic_download,
                primary = true, rootOnly = true) { startExport() },
            button("Import saved data", R.drawable.ic_upload,
                rootOnly = true) { startImport() }
        ))
        body.addView(rootHint())
        backupOutput = codeText("Engine output will appear here.")
        body.addView(outputBlock(backupOutput))
        addView(details)
    }

    private fun launchExportPicker() {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US)
            .format(Date())
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/json"
            putExtra(Intent.EXTRA_TITLE, "scgkeg-export-$stamp.json")
        }
        try {
            toast("Choose where to save the export file.")
            AppLock.suppressNextBackground()
            startActivityForResult(intent, REQ_EXPORT)
        } catch (e: Exception) {
            pendingExportJson = null
            pendingExportPartial = emptyList()
            toast("⚠️ Export failed — see output.")
            showOutput(backupOutput, "export",
                ShellResult(-1, "no document picker: ${e.message}"))
        }
    }

    private fun startExport() {
        if (!rootOk || !engineReady) { toast("Root + engine required"); return }
        setBusy(true)
        io.execute {
            val read = Features.readEngineFilesDetailed(shell)
            val json = Features.buildExport(this, read)
            // Defence in depth: vault/lock keys must never travel.
            val forbidden = listOf("wifi_password", "wifi_ssid",
                "lock_recovery", "lock_hash", "lock_salt",
                "_vault_iv", "_vault_ct")
                .filter { json.contains(it) }
            setBusy(false)
            runOnUiThread {
                if (forbidden.isNotEmpty()) {
                    showOutput(backupOutput, "export", ShellResult(-1,
                        "export blocked: forbidden keys present: " +
                            forbidden.joinToString(",")))
                    toast("⚠️ Export blocked: it would contain private keys. See output.")
                    return@runOnUiThread
                }
                pendingExportJson = json
                pendingExportPartial = read.failures
                if (read.partial) {
                    AlertDialog.Builder(this)
                        .setTitle(tr("Partial export"))
                        .setMessage(tr("These engine files could not be read, so the export would be incomplete and is labelled partial inside the file:") +
                            "\n" + read.failures.joinToString("\n") +
                            "\n\n" + tr("Importing it would replace current data with this incomplete set."))
                        .setPositiveButton(tr("Export partial anyway")) { _, _ ->
                            launchExportPicker() }
                        .setNegativeButton(tr("Cancel")) { _, _ ->
                            pendingExportJson = null
                            pendingExportPartial = emptyList()
                        }
                        .show()
                } else launchExportPicker()
            }
        }
    }

    private fun startImport() {
        if (!rootOk || !engineReady) { toast("Root + engine required"); return }
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES,
                arrayOf("application/json", "text/plain"))
        }
        try {
            AppLock.suppressNextBackground()
            startActivityForResult(intent, REQ_IMPORT)
        } catch (e: Exception) {
            toast("⚠️ Import file is too large or not an SCGKEG export.")
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) {
            pendingExportJson = null
            pendingExportPartial = emptyList()
            return
        }
        val uri = data?.data ?: return
        when (requestCode) {
            REQ_EXPORT -> {
                val json = pendingExportJson ?: return
                pendingExportJson = null
                val partial = pendingExportPartial
                pendingExportPartial = emptyList()
                io.execute {
                    val result = try {
                        contentResolver.openOutputStream(uri)?.use {
                            it.write(json.toByteArray(Charsets.UTF_8))
                        } ?: throw IllegalStateException("no output stream")
                        ShellResult(0, "export written: ${json.length} bytes" +
                            if (partial.isEmpty()) ""
                            else "\npartial=true failedFiles=" +
                                partial.joinToString(","))
                    } catch (e: Exception) {
                        ShellResult(-1, "export write failed: ${e.message}")
                    }
                    runOnUiThread {
                        showOutput(backupOutput, "export", result)
                        toast(when {
                            result.exitCode != 0 ->
                                "⚠️ Export failed — see output."
                            partial.isNotEmpty() ->
                                "⚠️ Partial export saved; some engine files were missing. See output."
                            else -> "✅ Export saved."
                        })
                    }
                }
            }
            REQ_IMPORT -> io.execute {
                val text = try {
                    contentResolver.openInputStream(uri)?.use { input ->
                        val buf = java.io.ByteArrayOutputStream()
                        val chunk = ByteArray(8192)
                        var total = 0
                        while (true) {
                            val n = input.read(chunk)
                            if (n < 0) break
                            total += n
                            if (total > Features.MAX_IMPORT_BYTES) break
                            buf.write(chunk, 0, n)
                        }
                        if (total > Features.MAX_IMPORT_BYTES) null
                        else String(buf.toByteArray(), Charsets.UTF_8)
                    }
                } catch (_: Exception) { null }
                val (parsed, error) = if (text == null)
                    null to "⚠️ Import file is too large or not an SCGKEG export."
                else Features.parseImport(text)
                runOnUiThread {
                    if (parsed == null) {
                        toast(error ?: "⚠️ Import file is too large or not an SCGKEG export.")
                        showOutput(backupOutput, "import",
                            ShellResult(-1, "validation failed"))
                    } else {
                        val langName = parsed.appSettings?.optString("lang", "")
                            .orEmpty()
                        val summary = tr("Import preview — this will replace current saved data:") +
                            "\n• " + tr("Device names:") + " ${parsed.deviceNames.size}" +
                            "\n• " + tr("Device records:") + " ${parsed.deviceRecords}" +
                            "\n• " + tr("Portal registrations:") +
                            " ${parsed.portalRegistrations}" +
                            "\n• " + tr("Settings files:") +
                            " ${parsed.engineFiles.size}" +
                            "\n• " + tr("App quotas (replace current):") +
                            " ${parsed.appQuotaCount}" +
                            (if (parsed.partialFailedFiles.isNotEmpty())
                                "\n⚠️ " + tr("Partial export: these files were unreadable on the source phone and are missing:") +
                                    " " + parsed.partialFailedFiles
                                        .joinToString(", ")
                             else "") +
                            "\n• " + tr("Wi-Fi details and privacy lock on this phone stay unchanged; block-unregistered is not imported.") +
                            (if (langName.isNotEmpty())
                                "\n• " + tr("Language") + ": $langName" else "") +
                            parsed.previewDetails.joinToString("") {
                                "\n• $it" }
                        AlertDialog.Builder(this)
                            .setTitle(tr("Import saved data"))
                            .setMessage(summary)
                            .setPositiveButton(tr("Apply import")) { _, _ ->
                                applyImportUi(parsed)
                            }
                            .setNegativeButton(tr("Cancel"), null)
                            .show()
                    }
                }
            }
        }
    }

    private fun applyImportUi(parsed: Features.ImportData) {
        setBusy(true)
        io.execute {
            var shown: ShellResult? = null
            var bgError: String? = null
            // Live probe + stop/apply/restart under one coordination
            // lock (M26/M27): never a cached flag, never half-import
            // under a cycling supervisor, explicit restart only.
            Features.coordinateSupervisorChange {
                val probe = Features.probeSupervisorLive(shell)
                val wasRunning = probe.alive
                if (wasRunning) {
                    val stop = BackgroundService.stopWith(shell,
                        noteStopGate = false)
                    if (stop.exitCode != 0 ||
                        !stop.output.contains("stop=verified")) {
                        shown = ShellResult(1,
                            "import aborted: supervisor stop was not verified, nothing was imported\n" +
                                stop.output)
                        return@coordinateSupervisorChange
                    }
                    supervisorRunning = false
                }
                val result = Features.applyImport(this, shell, parsed)
                if (!wasRunning) {
                    shown = result
                    return@coordinateSupervisorChange
                }
                Engine.clearStopGate()
                val rs = Engine.startSupervisor(shell,
                    overrideStopGate = true)
                supervisorRunning = rs.exitCode == 0 &&
                    rs.output.contains("supervisor=alive")
                if (supervisorRunning) {
                    prefs().edit()
                        .putBoolean("supervisor_desired", true).apply()
                    if (!BackgroundService.start(this))
                        bgError = BackgroundService.lastStartError
                            ?: prefs().getString(
                                "bg_service_start_error", null)
                    shown = result
                } else {
                    shown = ShellResult(1, result.output +
                        "\nsupervisor restart after import FAILED:\n" +
                        rs.output)
                }
            }
            setBusy(false)
            val result = shown ?: ShellResult(1, "import did not run")
            runOnUiThread {
                showOutput(backupOutput, "import", result)
                toast(when {
                    result.exitCode != 0 ->
                        "⚠️ Import finished with errors — see output."
                    bgError != null ->
                        "⚠️ Import applied, but the background service failed to start. See warnings."
                    else -> "✅ Import applied."
                })
                lastDevicesOutput = null
                val newLang = prefs().getString("lang", lang)
                if (newLang != lang) recreate() else refreshStatus()
            }
        }
    }

    // ---- warnings / notices center ----------------------------------------

    private data class Notice(val id: String, val text: String,
                              val section: Int, val target: String)

    /** Notice text in UI language: Arabic native, English template
     *  rendered through the language tables for the rest. */
    private fun noticeText(ar: String, en: String): String =
        if (plainAr) ar else plainText(en)

    /**
     * Grouped warnings/notices card. [section] null = Dashboard
     * general group (every notice); otherwise only that page's
     * notices, at the top of the page. These are the ONLY notice
     * blocks in the app — lower sections carry no repeated notices.
     */
    private fun buildNoticesCard(section: Int? = null): LinearLayout = card().apply {
        val (details, body) = expandable(R.drawable.ic_warning,
            "Warnings and notices", expandedByDefault = true)
        val summary = text("No warnings or notices right now.",
            13f, R.color.on_surface_muted).apply { setPadding(0, dp(2), 0, 0) }
        addView(summary)
        body.addView(text(
            "Tap a notice to jump to its control; it flashes for 5 seconds.",
            12f, R.color.on_surface_muted).apply { setPadding(0, dp(6), 0, 0) })
        val box = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL
        }
        body.addView(box)
        addView(details)
        noticeViews.add(NoticeViews(section, summary, box))
    }

    /** Copy [value] to the clipboard with a plain confirmation.
     *  Empty values say so instead of copying nothing silently. */
    private fun copyText(value: String, doneMsg: String,
                         sensitive: Boolean = false) {
        if (value.isEmpty()) { toast("Nothing to copy"); return }
        val cm = getSystemService(ClipboardManager::class.java)
        val clip = ClipData.newPlainText("scgkeg", value)
        if (sensitive) {
            clip.description.extras = PersistableBundle().apply {
                putBoolean("android.content.extra.IS_SENSITIVE", true)
            }
        }
        cm.setPrimaryClip(clip)
        toast(doneMsg)
        if (sensitive) {
            // Auto-clear after 60s, only if the clipboard still
            // holds exactly this value (M19).
            liveHandler.postDelayed({
                try {
                    val cur = cm.primaryClip?.takeIf {
                        it.itemCount > 0 }?.getItemAt(0)
                        ?.coerceToText(this)?.toString()
                    if (cur == value) cm.setPrimaryClip(
                        ClipData.newPlainText("", ""))
                } catch (_: Exception) {}
            }, 60000L)
        }
    }

    /** FAQ in About: every topic expandable, shown in the current
     *  display language (all 12 languages in Faq*.kt). */
    private fun buildFaqCard(): LinearLayout = card().apply {
        val (details, body) = expandable(R.drawable.ic_info,
            "Frequently asked questions")
        body.addView(text(
            "Tap a question to expand its answer in your display language.",
            12f, R.color.on_surface_muted).apply { setPadding(0, dp(6), 0, 0) })
        for (topic in Faq.TOPICS) {
            val (q, qBody) = expandable(R.drawable.ic_info,
                Faq.title(topic, lang))
            qBody.addView(text(Faq.body(topic, lang), 13f,
                R.color.on_surface_muted).apply {
                setPadding(0, dp(4), 0, dp(8))
            })
            body.addView(q)
        }
        addView(details)
    }

    /**
     * Collects every current warning/notice (positive and negative)
     * into the one Dashboard center, deduplicated by id — the same
     * supervisor warning that used to appear twice on screen is one
     * notice here. Each notice knows its section + controlling
     * element; tapping navigates, scrolls and flashes it for 5 s.
     */
    private fun updateNotices() {
        if (noticeViews.isEmpty()) return
        runOnUiThread {
            val notices = mutableListOf<Notice>()
            fun add(id: String, ar: String, en: String, section: Int, target: String) {
                if (notices.none { it.id == id })
                    notices += Notice(id, noticeText(ar, en), section, target)
            }
            val bgError = BackgroundService.lastStartError
                ?: prefs().getString("bg_service_start_error", null)
            if (bgError != null) add("bg-service",
                "⚠️ خدمة الخلفية فشلت تبدأ: $bgError — الإشعار وفحوصات السلامة الخلفية ممكن ما يشتغلوش. افتح التطبيق وحاول تاني.",
                "⚠️ Background service failed to start: $bgError — the notification and background health checks may not run. Open the app and try again.",
                7, "background")
            if (!privilegeChecked) {
                add("root-checking",
                    "⏳ جاري التحقق من الروت والمحرك دلوقتي، مش من حالة محفوظة.",
                    "⏳ Checking root and engine live now, not from saved state.",
                    0, "root")
            } else if (!rootOk || !engineReady) {
                add("root",
                    "⚠️ الروت/المحرك مش جاهزين — الكنترولات مقفولة لحد ما تفعّلهم.",
                    "⚠️ Root not granted yet. Tap \"Enable root + install engine\" once and approve in KernelSU; after that it is remembered and never re-asked.",
                    0, "root")
            } else if (!supervisorChecked) {
                add("supervisor-checking",
                    "⏳ جاري التحقق من المشرف دلوقتي.",
                    "⏳ Checking the supervisor live now.",
                    0, "supervisor")
            } else if (supervisorRunning) {
                add("supervisor",
                    "✅ المشرف شغال وبيتابع.",
                    "✅ Supervisor is running and watching.", 0, "supervisor")
            } else {
                add("supervisor",
                    "⚠️ المشرف واقف، فمحدش بيتابع الأجهزة الجديدة. شغّله من الداشبورد.",
                    "⚠️ Supervisor is stopped, so new devices are not watched. Start it from the Dashboard.",
                    0, "supervisor")
            }
            val missing = permDefs().filter { !it.granted }
            if (missing.isNotEmpty()) {
                add("permissions",
                    "⚠️ فيه صلاحيات ناقصة: " + missing.joinToString("، ") { tr(it.title) },
                    "⚠️ Permissions needing attention: " +
                        missing.joinToString(", ") { tr(it.title) },
                    0, "permissions")
            } else {
                add("permissions-ok", "✅ كل الصلاحيات ممنوحة",
                    "✅ All permissions granted", 0, "permissions")
            }
            val iface = lastIfaceRaw.trim()
            if (iface.isNotEmpty()) {
                val on = !iface.contains("unknown") && !iface.contains("off") &&
                    iface != "<none>"
                if (on) add("hotspot", "✅ الهوت سبوت شغال على $iface.",
                    "✅ Hotspot is on ($iface).", 0, "status")
                else add("hotspot",
                    "ℹ️ الهوت سبوت مش شغال دلوقتي (أو مش قادرين نكتشفه). شغّله من إعدادات الموبايل وبعدين حدّث الحالة.",
                    "ℹ️ The hotspot is off right now (or cannot be detected). Turn it on in phone settings, then refresh.",
                    0, "status")
            }
            val qos = lastQosRaw
            if (qos.isNotEmpty()) {
                when {
                    qos.contains("Mode: none") -> add("no-limits",
                        "ℹ️ مفيش حد سرعة عام شغال دلوقتي على الهوت سبوت.",
                        "ℹ️ No global speed limit is active on the hotspot right now.",
                        1, "limits")
                    qos.contains("Mode: devices-only") -> add("no-limits",
                        "ℹ️ مفيش حد سرعة عام شغال دلوقتي على الهوت سبوت، الحدود شغالة على أجهزة بعينها بس.",
                        "ℹ️ No global speed limit is active on the hotspot right now; limits apply to specific devices only.",
                        1, "limits")
                    qos.contains("not applied") -> add("not-applied",
                        "⚠️ فيه حد محفوظ بس مش مطبّق فعليًا دلوقتي. المشرف المفروض يصلحه في دورته الجاية؛ لو فضل كده شغّل الدكتور.",
                        "⚠️ A limit is saved but not actually applied right now. The supervisor should repair it next cycle; if it stays, run the doctor.",
                        0, "supervisor")
                }
                if (qos.contains("differs from the saved policy"))
                    add("live-differs",
                        "⚠️ الحالة الفعلية مختلفة عن المحفوظة، والدورة الجاية هتصلحها.",
                        "⚠️ Live state differs from the saved policy; the next cycle repairs it.",
                        1, "limits")
                if (qos.contains("NOT enforced"))
                    add("upload-bypass",
                        "❌ حد الرفع مركّب بس مش ماسك فعليًا، الحركة بتعدّي بره التحكم (تسريع هاردوير غالبًا).",
                        "❌ The upload limit is installed but NOT actually holding; traffic bypasses control (likely hardware offload).",
                        0, "status")
                else if (qos.contains("unverified"))
                    add("upload-unverified",
                        "⚠️ حد الرفع مركّب بس لسه مش متأكدين إنه ماسك فعليًا.",
                        "⚠️ The upload limit is installed but not yet verified to hold.",
                        0, "status")
                val warnCount = qos.lineSequence()
                    .count { it.contains("WARNING") }
                if (warnCount > 0) add("qos-warnings",
                    "⚠️ فيه $warnCount تحذير في حالة الحدود (التفاصيل تحت).",
                    "⚠️ There are $warnCount warning(s) in the limit state (details below).",
                    1, "limits")
            }
            val portal = lastPortalRaw
            if (portal.isNotEmpty()) {
                fun pf(k: String) = Regex("(?:^|\\s)" + k + "=([^\\s]+)")
                    .find(portal)?.groupValues?.get(1)
                val pState = pf("state")
                val intercepting = pState == "armed" &&
                    pf("rules") == "present" &&
                    pf("blocking") == "yes"
                when {
                    pf("removal") == "failed" -> add("portal",
                        "❌ إزالة بوابة البورتال فشلت؛ الضيوف ممكن يفضلوا محجوبين. ده مش مفتوح. شغّل فحص السلامة أو أوقف المشرف واقرأ الحالة.",
                        "❌ Portal gate removal failed; guests may still be blocked. This is not open. Run the health check or stop the supervisor, then read the status.",
                        3, "portal")
                    intercepting -> add("portal",
                        "🔒 البورتال بيحجب غير المسجلين دلوقتي (all-http-redirect). ظهور صفحة التسجيل قرار نظام الضيف ومش مضمون؛ خلي QR التسجيل جاهز.",
                        "🔒 The portal is blocking unregistered devices now (all-http-redirect). Whether the sign-in page appears is the guest system's decision and is not guaranteed; keep the registration QR ready.",
                        3, "portal")
                    pState == "armed" -> add("portal",
                        "⚠️ البورتال مسجل مسلّح بس القواعد/الحجب ناقصين، فالاعتراض مش مؤكد. اقرأ rules/blocking في الحالة.",
                        "⚠️ The portal is recorded armed but rules/blocking are incomplete, so interception is not proven. Read rules/blocking in the status.",
                        3, "portal")
                    pState == "degraded" -> add("portal",
                        "⚠️ البورتال متدهور. النت مفتوح بس لو blocking=no؛ لو blocking=yes ففيه بقايا حاجبة. اقرأ الحالة قبل ما تصدق أي حاجة.",
                        "⚠️ The portal is degraded. Internet is open only if blocking=no; if blocking=yes a blocking leftover remains. Read the status before trusting either.",
                        3, "portal")
                    pf("enabled") == "no" -> add("portal",
                        "ℹ️ البورتال مقفول. الأجهزة بتتصل وتدخل نت على طول من غير صفحة تسجيل.",
                        "ℹ️ The portal is off. Devices connect and get internet directly, with no sign-in page.",
                        3, "portal")
                    pState == "preview" -> add("portal",
                        "ℹ️ البورتال في وضع المعاينة: صفحة التسجيل بالرابط وQR بس، ومفيش اعتراض لحركة الأجهزة.",
                        "ℹ️ The portal is in preview: the registration page works by link and QR only; no device traffic is intercepted.",
                        3, "portal")
                    pState == "down" -> add("portal",
                        "ℹ️ البورتال مش شغال دلوقتي. النت مفتوح بس لو blocking=no في الحالة.",
                        "ℹ️ The portal is not running right now. Internet is open only if blocking=no in the status.",
                        3, "portal")
                }
                if (pf("server") in listOf("dead", "unanswering",
                        "unverified") && pf("enabled") == "yes")
                    add("portal-server",
                        "⚠️ خادم صفحة التسجيل مش بيرد بشكل مؤكد. البوابة مفتوحة بس لو إزالتها اتأكدت وblocking=no؛ غير كده الضيوف ممكن يفضلوا محجوبين.",
                        "⚠️ The sign-in page server is not answering verifiably. The gate is open only if its removal was verified and blocking=no; otherwise guests may still be blocked.",
                        3, "portal")
                if (pf("watchdog") == "dead")
                    add("portal-watchdog",
                        "⚠️ واتشدوج البورتال ميت؛ الفتح الآمن معتمد على فحوصات السلامة والمشرف وخدمة الخلفية.",
                        "⚠️ Portal watchdog is dead; fail-open relies on health checks, the supervisor and the background service.",
                        3, "portal")
                if (intercepting && pf("v6") != "enforced")
                    add("portal-v6",
                        "⚠️ حجب IPv6 مش كامل؛ بعض الضيوف ممكن يعدّوا عبر IPv6.",
                        "⚠️ IPv6 blocking is not complete; some guests may bypass over IPv6.",
                        3, "portal")
                if (intercepting && pf("private_dns") == "blocked")
                    add("portal-dns",
                        "⚠️ Private DNS الصارم مقطوع أثناء حجب الضيف، فبعض الأجهزة ممكن تبان من غير نت خالص.",
                        "⚠️ Strict Private DNS is cut while a guest is blocked, so some devices may look completely offline.",
                        3, "portal")
            }
            val uploadTrial = lastUploadTrialRaw
            if (uploadTrial.contains("phase=restore_failed") ||
                uploadTrial.contains("restore=incomplete"))
                add("upload-restore",
                    "❌ استرجاع تجربة الرفع ناقص. ما تبدأش تجربة تانية؛ دوس إيقاف التجربة أو أعد تشغيل الهوت سبوت واقرأ الحالة.",
                    "❌ Upload trial restore is incomplete. Do not start another trial; stop the trial or restart the hotspot, then read the status.",
                    7, "upload-methods")
            else if (uploadTrial.contains("watchdog=dead"))
                add("upload-watchdog",
                    "⚠️ واتشدوج تجربة الرفع ميت؛ الاسترجاع التلقائي مش مضمون. أوقف التجربة يدويًا واقرأ restore=complete.",
                    "⚠️ Upload trial watchdog is dead; automatic revert is not guaranteed. Stop the trial manually and read restore=complete.",
                    7, "upload-methods")
            if (lastDeviceCount == 0) add("devices",
                "ℹ️ مفيش أجهزة متصلة أو مسجلة دلوقتي. شغّل الهوت سبوت ووصّل جهاز وبعدين حدّث.",
                "ℹ️ No devices connected or recorded right now. Turn the hotspot on, connect a device, then refresh.",
                2, "devices")
            else if (lastDeviceCount > 0) {
                if (lastLimitedDeviceCount > 0) add("devices",
                    "📱 الأجهزة المسجلة: $lastDeviceCount، منهم $lastLimitedDeviceCount عليه حد سرعة خاص. دوس على أي جهاز لتفاصيله وكنترولاته.",
                    "📱 Devices recorded: $lastDeviceCount, $lastLimitedDeviceCount with a personal speed limit. Tap a device for its details and controls.",
                    2, "devices")
                else add("devices",
                    "📱 الأجهزة المسجلة: $lastDeviceCount. مفيش حدود خاصة على أي جهاز. دوس على أي جهاز لتفاصيله وكنترولاته.",
                    "📱 Devices recorded: $lastDeviceCount. No personal limits on any device. Tap a device for its details and controls.",
                    2, "devices")
            }
            if (quotaWarning) add("quota",
                "⚠️ قربت تخلّص الكوتا (عدّيت 90%).",
                "⚠️ Almost out of quota (over 90% used).",
                5, "quotas")
            if (doctorFails > 0) add("doctor",
                "❌ الفحص لقى $doctorFails مشكلة حقيقية (سطور التفاصيل مش ظاهرة في الناتج ده). افتح التفاصيل التقنية أو شغّل الفحص تاني.",
                "❌ The check found $doctorFails real problem(s) (detail lines are not in this output). Open the technical details or run the check again.",
                6, "doctor")
            else if (doctorWarns > 0) add("doctor",
                "⚠️ مفيش مشاكل قاطعة، بس فيه $doctorWarns تنبيه (سطور التفاصيل مش ظاهرة في الناتج ده).",
                "⚠️ No hard failures, but $doctorWarns warning(s) (detail lines are not in this output).",
                6, "doctor")
            else if (doctorFails == 0 && doctorWarns == 0) add("doctor-ok",
                "✅ الفحص نضيف: كل الفحوصات عدّت من غير مشاكل ولا تنبيهات.",
                "✅ Clean check: everything passed with no problems or warnings.",
                6, "doctor")
            if (!liveEnabled) add("live-off",
                "⏸ التحديث اللايف مقفول — فعّله من حول أو دوس تحديث الحالة.",
                "⏸ Live updates off — enable on the Appearance page or tap Refresh status.",
                8, "live")

            val signature = notices.joinToString("|") { it.id + "=" + it.text }
            if (signature == noticesSignature) return@runOnUiThread
            noticesSignature = signature
            currentNoticeTexts = notices.map { it.text }.toSet()
            for (view in noticeViews) {
                val shown = if (view.section == null) notices
                    else notices.filter { it.section == view.section }
                val warnN = shown.count {
                    it.text.startsWith("⚠️") || it.text.startsWith("❌") }
                view.summary.text = if (shown.isEmpty())
                    tr("No warnings or notices right now.")
                else tr("Warnings and notices") + " (${shown.size})" +
                    if (warnN > 0) " · ⚠️ $warnN" else ""
                view.box.removeAllViews()
                for (notice in shown) {
                    view.box.addView(LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        minimumHeight = dp(48)
                        isClickable = true; isFocusable = true
                        background = roundedBg(color(R.color.surface_variant), 12)
                        setPadding(dp(12), dp(10), dp(12), dp(10))
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { topMargin = dp(8) }
                        addView(text(notice.text, 13f).apply {
                            layoutParams = LinearLayout.LayoutParams(
                                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                        })
                        addView(text("›", 20f, R.color.on_surface_muted, bold = true))
                        setOnClickListener { goToNotice(notice) }
                    })
                }
            }
            // Meanings under code must not repeat these notices.
            refreshMeanings()
        }
    }

    /** Navigate to the notice's section, scroll its control into
     *  view and flash-highlight it for 5 seconds. */
    private fun goToNotice(notice: Notice) {
        selectSection(notice.section)
        val target = noticeTargets[notice.target] ?: return
        // Reveal collapsed expandable targets (permissions/quotas/
        // live) so the actual control is visible, not just its header.
        (target.tag as? View)?.visibility = View.VISIBLE
        val scroll = sections.getOrNull(notice.section) as? ScrollView ?: return
        scroll.post {
            var y = 0
            var v: View? = target
            while (v != null && v.parent !== scroll) {
                y += v.top
                v = v.parent as? View
            }
            scroll.smoothScrollTo(0, (y - dp(16)).coerceAtLeast(0))
            flashHighlight(target)
        }
    }

    private val flashHandler = Handler(Looper.getMainLooper())
    private val flashOriginals = mutableMapOf<View, android.graphics.drawable.Drawable?>()
    private val flashRunnables = mutableMapOf<View, Runnable>()

    private fun flashHighlight(target: View) {
        flashRunnables.remove(target)?.let { flashHandler.removeCallbacks(it) }
        val original = if (flashOriginals.containsKey(target))
            flashOriginals[target] else target.background
        flashOriginals[target] = original
        val flash = roundedBg(color(R.color.warning_container), 14,
            color(R.color.warning))
        var step = 0
        val runnable = object : Runnable {
            override fun run() {
                if (step >= 10) {
                    target.background = original
                    flashOriginals.remove(target)
                    flashRunnables.remove(target)
                    return
                }
                target.background = if (step % 2 == 0) flash else original
                step++
                flashHandler.postDelayed(this, 500)
            }
        }
        flashRunnables[target] = runnable
        flashHandler.post(runnable)
    }

    private fun setLive(enabled: Boolean, intervalSec: Int) {
        liveEnabled = enabled
        liveIntervalSec = intervalSec
        prefs().edit().putBoolean("live_enabled", enabled)
            .putInt("live_interval_sec", intervalSec).apply()
        liveFailures = 0
        updateLiveIndicator()
        if (foreground) {
            liveHandler.removeCallbacks(liveTick)
            if (enabled) {
                if (rootOk && engineReady) refreshStatus(live = true)
                liveHandler.postDelayed(liveTick, intervalSec * 1000L)
            }
        }
        toast(if (enabled) "Live updates on" else "Live updates off")
        // Rebuild so toggle/interval button highlighting is truthful.
        recreate()
    }

    private fun showIdentityPicker() {
        val choices = UiIdentity.entries
        AlertDialog.Builder(this)
            .setTitle(tr("Choose visual identity"))
            .setSingleChoiceItems(choices.map { tr(it.label) }.toTypedArray(),
                choices.indexOf(visualIdentity)) { dialog, which ->
                val selected = choices[which]
                dialog.dismiss()
                if (selected != visualIdentity) {
                    visualIdentity = selected
                    prefs().edit().putString("ui_identity", selected.key).apply()
                    recreate()
                }
            }
            .setNegativeButton(tr("Cancel"), null)
            .show()
    }

    private fun showNavigationPicker() {
        val choices = UiNavigation.entries
        AlertDialog.Builder(this)
            .setTitle(tr("Choose navigation style"))
            .setSingleChoiceItems(choices.map { tr(it.label) }.toTypedArray(),
                choices.indexOf(navigationStyle)) { dialog, which ->
                val selected = choices[which]
                dialog.dismiss()
                if (selected != navigationStyle) {
                    navigationStyle = selected
                    prefs().edit().putString("ui_navigation", selected.key).apply()
                    recreate()
                }
            }
            .setNegativeButton(tr("Cancel"), null)
            .show()
    }

    /** Language dropdown: alphabetical list, each entry labelled in
     *  the current display language with its own spelling + flag. */
    private fun showLanguagePicker() {
        val labels = I18n.LANGS.map { I18n.label(it, lang) }.toTypedArray()
        val current = I18n.LANGS.indexOfFirst { it.code == lang }
        AlertDialog.Builder(this)
            .setTitle(tr("Choose language"))
            .setSingleChoiceItems(labels, current) { dialog, which ->
                dialog.dismiss()
                setLang(I18n.LANGS[which].code)
            }
            .setNegativeButton(tr("Cancel"), null)
            .show()
    }

    private fun setLang(code: String) {
        if (code == lang) return
        lang = code
        getSharedPreferences("scgkeg", MODE_PRIVATE).edit()
            .putString("lang", code)
            .putBoolean("plain_ar", code == "ar-EG").apply()
        // Recreate so every label, tab, dialog and layout direction
        // switch together. State restores automatically.
        recreate()
    }

    private fun validMac(input: EditText): String? {
        val v = input.text.toString().trim().lowercase()
        if (!v.matches(Regex("[0-9a-f]{2}(:[0-9a-f]{2}){5}"))) {
            toast("MAC must look like aa:bb:cc:dd:ee:ff")
            return null
        }
        return v
    }

    private fun supervisorStatus(): ShellResult = shell.exec(
        "pid=\$(cat ${Engine.STATE_DIR}/run/service.pid 2>/dev/null); " +
            "echo pid=\$pid; " +
            "if [ -n \"\$pid\" ] && kill -0 \$pid 2>/dev/null && " +
            "tr '\\0' ' ' < /proc/\$pid/cmdline 2>/dev/null | grep -qF \"${Engine.ENGINE_DIR}/service.sh\"; " +
            "then echo supervisor=alive; " +
            "else echo supervisor=not-running; fi; " +
            "echo heartbeat=\$(cat ${Engine.STATE_DIR}/run/service.heartbeat 2>/dev/null)",
        timeoutSec = 15)

    private fun supervisorStop(): ShellResult = BackgroundService.stopWith(shell)

    private fun loadSettings() {
        loadInto(settingsText, "settings") {
            val keys = listOf("interval", "manage_offload", "strict_dual_stack",
                "allow_replace_foreign", "portal", "portal_method",
                "portal_reply", "portal_enforce")
            val out = StringBuilder()
            for (key in keys) {
                val r = Engine.run(shell, "database.sh", "get settings $key")
                out.append(key).append("=")
                    .append(r.output.trim().ifEmpty { "(unset)" }).append("\n")
            }
            ShellResult(0, out.toString().trimEnd())
        }
    }

    private fun settingToggleRow(label: String, key: String): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(text(label, 14f, bold = true).apply { setPadding(0, dp(12), 0, 0) })
            val onBtn = button("On", rootOnly = true) {
                runEngine("set $key=1", settingsText) {
                    Engine.run(shell, "database.sh", "set settings $key 1")
                }
            }
            val offBtn = button("Off", rootOnly = true) {
                runEngine("set $key=0", settingsText) {
                    Engine.run(shell, "database.sh", "set settings $key 0")
                }
            }
            // Current value is highlighted from the live settings
            // read (updateGlobalUi/settings handling in refresh).
            settingToggleBtns[key] = onBtn to offBtn
            addView(row(onBtn, offBtn))
        }

    private fun validRate(input: EditText): String? {
        val v = input.text.toString().trim()
        if (!v.matches(Regex("[0-9]+(\\.[0-9]+)?[kKmM]?"))) {
            toast("Rate must look like 512, 512k or 1.5M")
            return null
        }
        return v
    }

    // ---- persistence: restore last truth, then verify live ----------------

    private fun prefs() = getSharedPreferences("scgkeg", MODE_PRIVATE)

    /** Opens with the last known state instead of blank "unknown". */
    private fun restoreCachedState() {
        // Cached state is never shown as truth (L14): chips start
        // at checking, root controls stay disabled, and the
        // supervisor is unknown until a live probe/snapshot.
        rootOk = false
        engineReady = false
        shizukuUid = -1
        supervisorRunning = false
        privilegeChecked = false
        supervisorChecked = false
        setChip(rootChip, "Root: checking…", 0)
        setChip(shizukuChip, "Shizuku: checking…", 0)
        rootOnlyButtons.forEach { it.isEnabled = false; it.alpha = 0.45f }
        privilegeText.text = tr("⏳ Checking root, engine and supervisor live…")
        privilegeText.visibility = View.VISIBLE
    }

    private fun saveCachedState() {
        prefs().edit()
            .putBoolean("root_ok", rootOk)
            .putBoolean("engine_ready", engineReady)
            .putInt("shizuku_uid", shizukuUid)
            .putBoolean("supervisor_was_running", supervisorRunning)
            .apply()
    }

    private fun tr(en: String): String = I18n.tr(en, lang)

    /** Real installed version, so About can never go stale. */
    private fun appVersionName(): String = try {
        packageManager.getPackageInfo(packageName, 0).versionName ?: "?"
    } catch (_: Exception) { "?" }

    private fun appVersionCode(): Long = try {
        val info = packageManager.getPackageInfo(packageName, 0)
        if (Build.VERSION.SDK_INT >= 28) info.longVersionCode
        else @Suppress("DEPRECATION") info.versionCode.toLong()
    } catch (_: Exception) { -1L }

    /** Render an English/Arabic plain summary in the UI language. */
    private fun plainText(s: String): String =
        if (lang == "en" || plainAr) s else I18n.translatePlain(s, lang)

    // ---- permissions card ---------------------------------------------------

    /** One permission: key, title, fix, granted?, plain state text. */
    private data class PermDef(
        val key: String, val title: String, val fixLabel: String,
        val granted: Boolean, val state: String, val fix: () -> Unit
    )

    private fun permDefs(): List<PermDef> = listOf(
        PermDef("root", "Root + engine", "Fix root / engine",
            privilegeChecked && rootOk && engineReady,
            when {
                !privilegeChecked -> tr("⏳ Checking live…")
                rootOk && engineReady ->
                    tr("✅ Granted, engine installed — verified live")
                rootOk -> tr("⚠️ Root granted, engine not installed yet")
                else -> tr("⚠️ Not granted yet")
            }) { enableRoot() },
        PermDef("shizuku", "Shizuku", "Fix Shizuku",
            privilegeChecked && (shizukuUid == 0 || shizukuUid == 2000),
            when {
                !privilegeChecked -> tr("⏳ Checking live…")
                shizukuUid == 0 -> tr("✅ Authorized, running as root (uid 0)")
                shizukuUid == 2000 -> tr("ℹ️ Authorized, monitor-only (uid 2000)")
                else -> tr("⚠️ Not connected yet")
            }) { requestShizuku() },
        PermDef("notifications", "Notifications", "Allow notifications",
            notificationsGranted(),
            if (notificationsGranted()) tr("✅ Allowed")
            else tr("⚠️ Not allowed — the background notification will not show")
        ) { requestNotifications() },
        PermDef("battery", "Battery exemption", "Allow background battery",
            batteryExempt(),
            if (batteryExempt())
                tr("✅ Exempt — system will not put the supervisor to sleep")
            else tr("⚠️ Not exempt — the system may stop background work")
        ) { requestBatteryExemption() },
        PermDef("background", "Background work", "Start background service",
            // Stopped-with-supervisor-stopped is normal (starts by itself);
            // only supervisor-running-without-service needs attention.
            BackgroundService.running ||
                (supervisorChecked && !supervisorRunning),
            when {
                BackgroundService.lastStartError != null ||
                    prefs().getString("bg_service_start_error",
                        null) != null ->
                    tr("⚠️ Background service failed to start — see warnings")
                !supervisorChecked -> tr("⏳ Checking live…")
                BackgroundService.running && supervisorRunning ->
                    tr("✅ Running — notification with Stop is showing")
                BackgroundService.running ->
                    tr("ℹ️ Service running, supervisor stopped")
                supervisorRunning ->
                    tr("⚠️ Supervisor running without background service")
                else -> tr("ℹ️ Stopped — starts automatically with the supervisor")
            }) {
            requestNotifications()
            if (!BackgroundService.start(this@MainActivity))
                toast("⚠️ Background service failed to start — see warnings")
            updatePermRows()
            updateNotices()
        }
    )

    private fun permRowView(def: PermDef, registerState: Boolean): LinearLayout {
        val state = text(def.state, 13f, R.color.on_surface_muted)
        if (registerState) permStateViews[def.key] = state
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(text(def.title, 14f, bold = true).apply { setPadding(0, dp(12), 0, 0) })
            addView(state)
            if (!def.granted) addView(button(def.fixLabel) { def.fix() })
        }
    }

    /**
     * Dashboard permissions card: ONLY permissions not yet granted/active,
     * each with its one-tap fix. When everything is granted the card is a
     * single plain line — the full list lives in About (expandable).
     * Live: granting one removes its row here immediately.
     */
    private fun buildPermissionsCard(): LinearLayout = card().apply {
        noticeTargets["permissions"] = this
        // Expandable like About's, primary state always visible in the
        // summary line; body holds only the missing permissions.
        val (details, body) = expandable(R.drawable.ic_root, "Permissions")
        dashPermSummary = text("", 13f, R.color.on_surface_muted)
            .apply { setPadding(0, dp(2), 0, 0) }
        addView(dashPermSummary)
        dashPermBox = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL
        }
        body.addView(dashPermBox)
        addView(details)
    }

    /** About: full permissions list, expandable, collapsed by default. */
    private fun buildAboutPermissions(): LinearLayout = card().apply {
        val (details, body) = expandable(R.drawable.ic_root, "Permissions")
        body.addView(text(
            "Every permission the app needs, its current state, and a one-tap fix. " +
                "Granted permissions are remembered: reopening the app restores them " +
                "automatically instead of asking from scratch.",
            13f, R.color.on_surface_muted).apply { setPadding(0, dp(8), 0, 0) })
        aboutPermBox = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL
        }
        body.addView(aboutPermBox)
        for (def in permDefs()) aboutPermBox.addView(permRowView(def, true))
        body.addView(text(
            "Background: while the supervisor runs, a persistent notification " +
                "shows its live probed state with a verified Stop button, and " +
                "the service survives swiping the app away. It also runs portal " +
                "health and upload reconcile checks. Notification Stop works " +
                "while the privacy lock is locked; it only stops the supervisor. " +
                "Battery exemption stops the system from putting it to sleep. " +
                "Some phones can still kill background work; if the notification " +
                "disappears, reopen the app. After a reboot the app reconciles " +
                "leftover trial/portal state, then restores the supervisor only " +
                "if it was wanted on.",
            12f, R.color.on_surface_muted).apply { setPadding(0, dp(10), 0, dp(6)) })
        addView(details)
    }

    private fun notificationsGranted(): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED

    private fun requestNotifications() {
        if (Build.VERSION.SDK_INT >= 33 && !notificationsGranted()) {
            requestPermissions(
                arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 2001)
        } else toast(tr("Notifications already allowed"))
        updatePermRows()
    }

    private fun batteryExempt(): Boolean {
        val pm = getSystemService(PowerManager::class.java)
        return pm?.isIgnoringBatteryOptimizations(packageName) == true
    }

    private fun requestBatteryExemption() {
        if (batteryExempt()) { toast(tr("Battery exemption already granted")); return }
        try {
            startActivity(Intent(
                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                Uri.parse("package:$packageName")))
        } catch (_: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (_: Exception) {
                toast(tr("Open system battery settings for SCGKEG and allow background work"))
            }
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int,
                                            permissions: Array<out String>,
                                            grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        updatePermRows()
    }

    private fun updatePermRows() {
        runOnUiThread {
            val defs = permDefs()
            // About full list: rebuild on any state/granted change so fix
            // buttons appear/disappear live; expandable state is preserved
            // (only the inner box is rebuilt).
            if (::aboutPermBox.isInitialized) {
                val sig = defs.joinToString(",") {
                    it.key + ":" + it.granted + ":" + it.state }
                if (sig != aboutPermSignature) {
                    aboutPermSignature = sig
                    aboutPermBox.removeAllViews()
                    for (def in defs) aboutPermBox.addView(permRowView(def, true))
                }
            }
            // Dashboard: only missing permissions; rebuild only on change.
            if (!::dashPermBox.isInitialized) return@runOnUiThread
            val missing = defs.filter { !it.granted }
            if (::dashPermSummary.isInitialized) dashPermSummary.text =
                if (missing.isEmpty()) tr("✅ All permissions granted")
                else tr("Permissions needing attention") + " (${missing.size})"
            updateNotices()
            val signature = missing.joinToString(",") { it.key + ":" + it.state }
            if (signature == dashPermSignature) return@runOnUiThread
            dashPermSignature = signature
            dashPermBox.removeAllViews()
            if (missing.isEmpty()) {
                dashPermBox.addView(text("✅ All permissions granted",
                    14f, R.color.primary, bold = true)
                    .apply { setPadding(0, dp(8), 0, dp(4)) })
            } else {
                dashPermBox.addView(text("Permissions needing attention",
                    13f, R.color.on_surface_muted).apply { setPadding(0, dp(8), 0, 0) })
                for (def in missing) dashPermBox.addView(permRowView(def, false))
            }
        }
    }

    // ---- supervisor start / stop -------------------------------------------

    private fun startSupervisorUi() {
        if (!rootOk || !engineReady) { toast(tr("Root + engine required")); return }
        requestNotifications()
        setBusy(true)
        io.execute {
            // Explicit user start clears the stop gate (M26) and
            // success means live pid + heartbeat inside the engine.
            Engine.clearStopGate()
            val r = Engine.startSupervisor(shell,
                overrideStopGate = true)
            supervisorRunning = r.exitCode == 0 &&
                r.output.contains("supervisor=alive")
            supervisorChecked = true
            if (supervisorRunning)
                prefs().edit().putBoolean("supervisor_desired", true)
                    .putBoolean("supervisor_was_running", true).apply()
            saveCachedState()
            val age = Regex("heartbeat_age=([0-9]+)")
                .find(r.output)?.groupValues?.get(1)
            val window = Regex("heartbeat_window=([0-9]+)")
                .find(r.output)?.groupValues?.get(1)
            setBusy(false)
            runOnUiThread {
                showOutput(dashOutput, "supervisor", r)
                if (supervisorRunning) {
                    val bgOk = BackgroundService.start(this)
                    toast(if (!bgOk)
                        "⚠️ Supervisor verified running, but the background service failed to start. See warnings."
                    else "✅ Supervisor verified running (pid + heartbeat" +
                        if (age != null)
                            ", heartbeat age ${age}s within ${window ?: "?"}s window)."
                        else ").")
                } else {
                    toast("⚠️ Supervisor start failed — it is not running. See the real output below.")
                }
                updatePermRows()
                updateNotices()
            }
            refreshStatus()
        }
    }

    /** Prominent stop: supervisor only, or supervisor + clear all limits. */
    private fun stopFlow() {
        AlertDialog.Builder(this)
            .setTitle(tr("Stop"))
            .setMessage(tr(
                "Stop the supervisor only (installed limits stay), or stop it " +
                    "and clear all limits (global + per-device)? Stopping also " +
                    "takes the portal gate down fail-open; the blocked setting " +
                    "is kept for the next start. Upload/portal safety reconcile " +
                    "continues through the background health check."))
            .setPositiveButton(tr("Stop + clear limits")) { _, _ -> doStop(true) }
            .setNeutralButton(tr("Stop supervisor only")) { _, _ -> doStop(false) }
            .setNegativeButton(tr("Cancel"), null)
            .show()
    }

    private fun doStop(clearLimits: Boolean) {
        setBusy(true)
        io.execute {
            val log = StringBuilder()
            var clearFailed = false
            if (clearLimits) {
                for ((label, script, args) in listOf(
                    Triple("clear-global", "qos_engine.sh", "clear-global"),
                    Triple("clear-global-up", "qos_engine.sh", "clear-global-up"),
                    Triple("clear device limits", "device_manager.sh", "clear")
                )) {
                    val r = Engine.run(shell, script, args)
                    if (r.exitCode != 0 || r.timedOut) clearFailed = true
                    log.append("[$label exit=${r.exitCode}] ${r.output.trim()}\n")
                }
            }
            // Coordinated deliberate stop (M26): desired is recorded
            // false under the lock before stopping so reactivation
            // cannot resurrect it. If the stop is not verified, the
            // previous wanted state is restored and reported; the
            // stop gate still prevents an immediate restart race.
            val wasWanted = Features.supervisorWanted(prefs())
            val stop = Features.stopSupervisor(this) {
                BackgroundService.stopWith(shell)
            }
            log.append(stop.output.trim())
            val probe = Features.probeSupervisorLive(shell)
            supervisorRunning = probe.alive
            supervisorChecked = true
            val verified = stop.exitCode == 0 &&
                stop.output.contains("stop=verified") && !probe.alive
            if (verified) {
                prefs().edit()
                    .putBoolean("supervisor_desired", false)
                    .putBoolean("supervisor_was_running", false).apply()
            } else if (wasWanted) {
                prefs().edit()
                    .putBoolean("supervisor_desired", true).apply()
            }
            setBusy(false)
            runOnUiThread {
                if (verified) BackgroundService.stop(this)
                showOutput(dashOutput, "stop supervisor",
                    ShellResult(if (verified && !clearFailed) 0 else 1,
                        log.toString().trim()))
                toast(when {
                    !verified ->
                        "⚠️ Stop was not verified; the supervisor may still be running. See output."
                    clearFailed ->
                        "⚠️ Supervisor stopped and verified, but clearing limits failed. See output."
                    else -> "✅ Stopped and verified"
                })
                updatePermRows()
                updateNotices()
            }
            refreshStatus()
        }
    }

    // ---- privilege handling ----------------------------------------------

    private fun requestShizuku() {
        when (ShizukuShell.state(this)) {
            ShizukuShell.State.GRANTED ->
                toast(if (shizukuUid == 0) "Shizuku already authorized (root, uid 0)"
                    else "Shizuku already authorized (monitor-only)")
            ShizukuShell.State.NOT_GRANTED ->
                ShizukuShell.requestPermission(1001)
            ShizukuShell.State.NOT_RUNNING -> {
                toast("Shizuku service is not running — start it in the Shizuku app")
                openShizukuManager()
            }
            ShizukuShell.State.NOT_INSTALLED ->
                toast("Shizuku app is not installed")
        }
        refreshPrivilege()
    }

    private fun openShizukuManager() {
        try {
            val intent = packageManager.getLaunchIntentForPackage(
                ShizukuShell.MANAGER_PACKAGE)
            if (intent != null) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(intent)
            }
        } catch (_: Exception) { /* toast already explained the state */ }
    }

    /**
     * Auto-restore on every open/resume: silently probe the remembered
     * root grant (KernelSU remembers it), fall back to Shizuku-as-root,
     * check the installed engine sentinel and install only if missing or
     * outdated, read Shizuku's real uid. Nothing is re-asked when already
     * granted; the Enable button remains only as fix/reinstall.
     */
    private fun refreshPrivilege() {
        if (!privilegeBusy.compareAndSet(false, true)) {
            privilegePending = true
            return
        }
        io.execute {
            try {
                val shizukuState = ShizukuShell.state(this)
                val shizukuGranted = shizukuState == ShizukuShell.State.GRANTED
                if (shizukuGranted) shizukuUid = ShizukuShell.probeUid(this)
                else if (shizukuState != ShizukuShell.State.NOT_GRANTED) shizukuUid = -1

                var ok = root.probe()
                if (ok) shell = root
                else if (shizukuUid == 0) { shell = ShizukuShell.rootShell; ok = true }
                rootOk = ok

                if (ok) {
                    when (Engine.checkInstalled(shell)) {
                        Engine.InstallState.CURRENT -> engineReady = true
                        Engine.InstallState.OUTDATED, Engine.InstallState.MISSING -> {
                            val install = try {
                                Engine.install(shell, Engine.extractAssets(this))
                            } catch (e: Exception) {
                                ShellResult(-1,
                                    "install failed at step \"extract assets\": ${e.message}")
                            }
                            engineReady = install.exitCode == 0 &&
                                install.output.contains("ENGINE-OK")
                            runOnUiThread { showOutput(dashOutput, "install engine", install) }
                        }
                    }
                } else engineReady = false
                saveCachedState()

                val uid = shizukuUid
                val ar = plainAr
                val text = buildString {
                    if (rootOk && engineReady) append(
                        if (ar) "✅ المحرك مثبّت والتحكم كامل (حدود السرعة). الصلاحيات محفوظة وبتترجع لوحدها كل مرة تفتح التطبيق."
                        else "✅ Engine installed — full control (tc/iptables). Permissions are saved and restored automatically on every open.")
                    if (shizukuGranted && uid == 0) {
                        if (isNotEmpty()) append("\n")
                        append(if (ar)
                            "✅ Shizuku شغال بصلاحيات روت كاملة (uid=0): يقدر ينفّذ أوامر المحرك ويتحكم في الحدود زي الروت المباشر."
                        else "Shizuku is running as root (uid=0): full power, " +
                            "engine commands can run through it like direct root.")
                    } else if (shizukuGranted && uid == 2000) {
                        if (isNotEmpty()) append("\n")
                        append(if (ar)
                            "ℹ️ Shizuku شغال بصلاحية shell (uid=2000): للمراقبة وقراءة الحالة بس، ومش يقدر يغيّر حدود السرعة."
                        else "Shizuku is monitor-only (shell uid 2000, no CAP_NET_ADMIN: " +
                            "cannot change tc/iptables limits).")
                    } else if (shizukuState == ShizukuShell.State.NOT_GRANTED) {
                        if (isNotEmpty()) append("\n")
                        append(if (ar)
                            "⚠️ Shizuku شغال بس لسه ما صرّحتش للتطبيق — دوس «Request Shizuku» مرة واحدة وهيتحفظ."
                        else "Shizuku is running but not authorized yet — " +
                            "tap Request Shizuku once and it will be remembered.")
                    } else if (shizukuState == ShizukuShell.State.NOT_RUNNING) {
                        if (isNotEmpty()) append("\n")
                        append(if (ar)
                            "⚠️ تطبيق Shizuku مثبّت بس خدمته مش شغالة — شغّلها من تطبيق Shizuku، والحالة هنا هتتحدث لوحدها."
                        else "Shizuku app is installed but its service is not " +
                            "running — start it in the Shizuku app; this chip " +
                            "updates by itself when the service comes up.")
                    } else if (shizukuState == ShizukuShell.State.NOT_INSTALLED) {
                        if (isNotEmpty()) append("\n")
                        append(if (ar)
                            "ℹ️ تطبيق Shizuku مش مثبّت؛ الروت المباشر لسه يدّي تحكم كامل."
                        else "Shizuku app is not installed; root still gives " +
                            "full control.")
                    }
                    if (!rootOk) {
                        if (isNotEmpty()) append("\n")
                        append(if (ar)
                            "⚠️ الروت مش ممنوح لسه. دوس «Enable root + install engine» مرة واحدة ووافق في KernelSU، وبعدها هيتحفظ ومش هيتطلب تاني."
                        else "⚠️ Root not granted yet. Tap \"Enable root + install " +
                            "engine\" once and approve in KernelSU; after that it " +
                            "is remembered and never re-asked.")
                    }
                }
                privilegeChecked = true
                runOnUiThread {
                    privilegeText.text = plainText(text)
                    privilegeText.visibility = if (text.isBlank()) View.GONE else View.VISIBLE
                    setChip(rootChip, when {
                        rootOk && engineReady -> "Root: full control"
                        rootOk -> "Root: granted"
                        else -> "Root: unavailable"
                    }, if (rootOk) 1 else 3)
                    setChip(shizukuChip, when {
                        shizukuGranted && uid == 0 -> "Shizuku: root (uid 0)"
                        shizukuGranted && uid == 2000 -> "Shizuku: monitor-only (uid 2000)"
                        shizukuGranted -> "Shizuku: granted (uid $uid)"
                        shizukuState == ShizukuShell.State.NOT_GRANTED -> "Shizuku: not granted"
                        shizukuState == ShizukuShell.State.NOT_RUNNING -> "Shizuku: not running"
                        else -> "Shizuku: not installed"
                    }, when {
                        shizukuGranted && uid == 0 -> 1
                        shizukuGranted -> 2
                        else -> 0
                    })
                    rootOnlyButtons.forEach {
                        it.isEnabled = engineReady
                        it.alpha = if (engineReady) 1f else 0.45f
                    }
                    enableButton.text = tr(
                        if (rootOk && engineReady) "Reinstall engine"
                        else "Enable root + install engine")
                    shizukuButton.isEnabled = !shizukuGranted
                    shizukuButton.alpha = if (shizukuGranted) 0.45f else 1f
                    shizukuButton.text = tr(
                        if (shizukuGranted) "Shizuku ✓" else "Request Shizuku")
                    updatePermRows()
                }
                if (rootOk && engineReady && currentSection == 3)
                    runOnUiThread { refreshWifiConfig(auto = true) }
                if (rootOk && engineReady && !autoRefreshed) {
                    autoRefreshed = true
                    refreshStatus()
                }
            } finally {
                privilegeBusy.set(false)
                if (privilegePending) {
                    privilegePending = false
                    refreshPrivilege()
                }
            }
        }
    }

    /** Explicit fix/reinstall path; normal opens auto-restore instead. */
    private fun enableRoot() {
        setBusy(true)
        io.execute {
            var ok = root.probe()
            if (ok) shell = root
            else if (ShizukuShell.probeUid(this) == 0) {
                shizukuUid = 0
                shell = ShizukuShell.rootShell
                ok = true
            }
            rootOk = ok
            if (!ok) {
                saveCachedState()
                setBusy(false)
                runOnUiThread {
                    toast(tr("Root not granted, and Shizuku is not running as root"))
                    refreshPrivilege()
                }
                return@execute
            }
            val install = try {
                Engine.install(shell, Engine.extractAssets(this))
            } catch (e: Exception) {
                ShellResult(-1, "install failed at step \"extract assets\": ${e.message}")
            }
            engineReady = install.exitCode == 0 && install.output.contains("ENGINE-OK")
            saveCachedState()
            setBusy(false)
            runOnUiThread {
                toast(
                    if (engineReady) tr("Engine installed")
                    else install.output.lineSequence().firstOrNull()
                        ?.take(120) ?: tr("Engine install failed — see Diagnostics")
                )
                showOutput(dashOutput, "install engine", install)
                refreshPrivilege()
            }
            if (engineReady) refreshStatus()
        }
    }

    // ---- engine reads / actions ------------------------------------------

    /** Runs an engine action, shows output in [target], then refreshes. */
    private fun runEngine(label: String, target: TextView, block: () -> ShellResult) {
        if (!rootOk || !engineReady) { toast("Root + engine required"); return }
        setBusy(true)
        io.execute {
            val result = block()
            setBusy(false)
            runOnUiThread { showOutput(target, label, result) }
            refreshStatus()
        }
    }

    /** Lazy read for expandable details: fills [target] with engine output. */
    private fun loadInto(target: TextView, label: String, block: () -> ShellResult) {
        if (!rootOk || !engineReady) {
            target.text = tr("Root + installed engine required to read this. Enable root on the Dashboard first.")
            setPlainWaiting(target)
            return
        }
        target.text = tr("Reading from engine…")
        setBusy(true)
        io.execute {
            val result = block()
            setBusy(false)
            runOnUiThread { showOutput(target, label, result) }
        }
    }

    private fun loadLogs() {
        if (!rootOk || !engineReady) {
            logsText.text = tr("Root + installed engine required to read the log.")
            setPlainWaiting(logsText)
            return
        }
        logsText.text = tr("Reading log…")
        setBusy(true)
        io.execute {
            val result = shell.exec(
                "tail -n 100 ${Engine.STATE_DIR}/log/scgkeg.log 2>/dev/null || echo '(no log yet)'",
                timeoutSec = 20)
            setBusy(false)
            runOnUiThread { showOutput(logsText, "engine log", result) }
        }
    }

    /**
     * One batched live snapshot applied in place. Live polls never stack:
     * if a read is already in flight the tick is skipped (the next tick
     * reads fresher state anyway); a manual refresh during a poll runs
     * right after it. No busy bar on live polls, no scroll/input reset:
     * unchanged outputs are not rewritten and the device list re-renders
     * only when its content actually changed.
     */
    private fun refreshStatus(live: Boolean = false) {
        if (!rootOk || !engineReady) return
        if (!statusInFlight.compareAndSet(false, true)) {
            if (!live) pendingManualRefresh = true
            return
        }
        if (!live) setBusy(true)
        val cycle = ++liveCycle
        // Secondary sections: the visible tab every cycle, everything
        // every 5th cycle so switching tabs never shows stale summaries.
        val secondary = mutableSetOf<String>()
        when (currentSection) {
            1 -> secondary += "timers"
            3 -> secondary += "portalmode"
            4 -> secondary += "analytics"
            5 -> secondary += "quotas"
            6 -> secondary += listOf("capabilities", "log")
            7 -> secondary += listOf("settings", "upload")
        }
        if (cycle % 5 == 0) secondary += listOf(
            "timers", "quotas", "capabilities", "analytics", "log",
            "settings", "portalmode", "upload")
        io.execute {
            val snap = Engine.liveSnapshot(shell, secondary)
            val sec = parseSnapshot(snap.output)
            val ok = !snap.timedOut && sec.containsKey("iface") &&
                sec.containsKey("devices") && sec.containsKey("done")
            if (!live) setBusy(false)
            statusInFlight.set(false)
            if (pendingManualRefresh) {
                pendingManualRefresh = false
                refreshStatus()
            }
            if (!ok) {
                liveFailures++
                runOnUiThread { updateLiveIndicator() }
                return@execute
            }
            liveFailures = 0
            lastLiveOkAt = System.currentTimeMillis()
            if (System.currentTimeMillis() - lastAppQuotaEvalAt > 60_000 &&
                AppQuota.all(this).isNotEmpty()) {
                lastAppQuotaEvalAt = System.currentTimeMillis()
                try { AppQuota.evaluateAll(this, shell) }
                catch (_: Exception) { /* next cycle retries */ }
            }
            val iface = sec["iface"].orEmpty()
            val gateway = sec["gateway"].orEmpty()
            val qos = sec["qos"].orEmpty()
            val portal = sec["portal"].orEmpty()
            val method = sec["method"].orEmpty()
            val devices = sec["devices"].orEmpty()
            supervisorRunning = sec["supervisor"].orEmpty()
                .contains("supervisor=alive")
            supervisorChecked = true
            lastUploadTrialRaw = sec["uploadtrial"].orEmpty()
            saveCachedState()
            val stamp = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
            val deviceRows = devices.lines().count { it.contains('|') } - 1
            lastIfaceRaw = iface; lastPortalRaw = portal; lastQosRaw = qos
            runOnUiThread {
                hotspotValue.text = iface.trim().ifEmpty { tr("off / unknown") }
                gatewayValue.text = gateway.trim().ifEmpty { tr("unknown") }
                portalValue.text = portal.trim().lines().firstOrNull()
                    ?.take(40)?.ifEmpty { tr("unknown") } ?: "unknown"
                val supLine = qos.lineSequence()
                    .firstOrNull { it.startsWith("Supervisor:") }
                    ?.substringAfter(':')?.trim()
                supervisorValue.text = if (supervisorRunning) tr("running")
                    else supLine ?: if (engineReady) tr("engine ready") else tr("not installed")
                if (supervisorRunning && !BackgroundService.running &&
                    !BackgroundService.start(this))
                    updateNotices()
                // Hotspot restart detection: iface down -> up while the
                // app is alive, supervisor wanted on, toggle on.
                val ifaceUp = iface.trim().let {
                    it.isNotEmpty() && !it.contains("unknown") &&
                        !it.contains("off") && it != "<none>" }
                val wasUp = lastIfaceUp
                lastIfaceUp = ifaceUp
                if (wasUp == false && ifaceUp &&
                    Features.autoHotspot(prefs()) &&
                    Features.supervisorWanted(prefs()) &&
                    reactivating.compareAndSet(false, true)) {
                    io.execute {
                        val r = Features.reactivateDetailed(
                            this@MainActivity, shell)
                        reactivating.set(false)
                        runOnUiThread {
                            toast(tr(r.messageKey) +
                                if (r.reconcilePending)
                                    " " + tr("Limits and settings will be reconciled on the first supervisor cycle; they are not restored yet.")
                                else "" +
                                if (r.fresh && r.appQuotasCleared > 0)
                                    " " + tr("App quotas cleared:") +
                                        " ${r.appQuotasCleared}"
                                else "")
                            if (r.ok &&
                                !BackgroundService.start(
                                    this@MainActivity))
                                toast("⚠️ Background service failed to start — see warnings")
                            updateNotices()
                        }
                        refreshStatus()
                    }
                }
                updatePermRows()
                updatedText.text = tr("Read at") + " $stamp · " + tr("portal:") + " " + portal.trim().ifEmpty { tr("unknown") }
                // Notices are grouped at the top of each page and
                // generally on the Dashboard; no summary block here
                // repeats them below the status cards.
                showOutput(qosText, "qos_engine.sh status", ShellResult(0, qos))
                val mode = sec["portalmode"]?.trim()
                portalStateText.text = tr("State:") + " ${portal.trim().ifEmpty { tr("unknown") }}" +
                    if (mode != null) " · " + tr("mode:") + " ${mode.ifEmpty { tr("unknown") }}" else ""
                portalMethodText.text =
                    tr("Trial method (one-device trial only):") +
                        " ${method.trim().ifEmpty { tr("unknown") }}" +
                        "\n" + tr("Full gate method: all-http-redirect")
                updatePortalTruth(portal)
                sec["uploadtrial"]?.let { up ->
                    if (::uploadStateText.isInitialized)
                        uploadStateText.text = up.trim()
                            .ifEmpty { tr("unknown") }
                }
                // last_seen changes every poll; comparing raw output
                // rebuilt every device card every 3s and stole typing
                // focus. Compare ignoring LAST_SEEN (field 8), and
                // defer a re-render while a device input has focus.
                val devQuota = sec["devquota"].orEmpty()
                val devUp = sec["devup"].orEmpty()
                val devQuotaConf = sec["devquotaconf"].orEmpty()
                val globalState = sec["globalstate"].orEmpty()
                val devDaily = sec["devdaily"].orEmpty()
                val globalDaily = sec["globaldaily"].orEmpty()
                val devicesSig = devices.lines().joinToString("\n") { line ->
                    val f = line.split('|')
                    if (f.size > 8) f.mapIndexed { i, v ->
                        when (i) {
                            7 -> "" // last_seen changes every poll
                            // Timer remaining at minute granularity, so
                            // a running timer does not rebuild the
                            // cards every poll for its seconds digit.
                            8 -> v.replace(Regex("^(\\d+)m\\d{2}s$"), "\$1m")
                                .replace(Regex("^\\d+s$"), "0m")
                            else -> v
                        }
                    }.joinToString("|") else line
                } + "\n@@quota@@\n" + quotaSignature(devQuota) +
                    "\n@@up@@\n" + devUp.trim()
                if (devicesSig != lastDevicesOutput &&
                    currentFocus !is EditText) {
                    lastDevicesOutput = devicesSig
                    renderDevices(devices, devQuota, devUp, devQuotaConf,
                        devDaily)
                }
                // Secondary live sections (only those read this cycle).
                sec["timers"]?.let { showOutput(timersText, "timers list", ShellResult(0, it)) }
                sec["quotas"]?.let { showOutput(quotasText, "quotas list", ShellResult(0, it)) }
                sec["capabilities"]?.let {
                    showOutput(capabilitiesText, "capabilities", ShellResult(0, it)) }
                sec["analytics"]?.let {
                    showOutput(analyticsText, "analytics status + devices",
                        ShellResult(0, it.replace("--devices--", "-- devices today --"))) }
                sec["log"]?.let { showOutput(logsText, "engine log", ShellResult(0, it)) }
                sec["settings"]?.let {
                    showOutput(settingsText, "settings", ShellResult(0, it))
                    // Prefill interval + highlight engine-setting
                    // toggles with their current values, without
                    // overwriting a dirty (user-edited) input.
                    for (line in it.lines()) {
                        val kv = line.split('=', limit = 2)
                        if (kv.size != 2) continue
                        val v = kv[1].trim()
                        if (kv[0].trim() == "interval" &&
                            v.matches(Regex("[0-9]+")))
                            prefillInput(intervalInputRef,
                                "settings:interval", v)
                        settingToggleBtns[kv[0].trim()]?.let { (on, off) ->
                            restyleToggle(on, v == "1")
                            restyleToggle(off, v == "0")
                        }
                    }
                }
                if (globalState.isNotEmpty())
                    updateGlobalUi(globalState, globalDaily)
                updateLiveIndicator()
                updateNotices()
            }
        }
    }

    /** Splits @@SCGKEG:<name>@@ sections of a live snapshot. */
    private fun parseSnapshot(raw: String): Map<String, String> {
        val out = mutableMapOf<String, String>()
        var name: String? = null
        val buf = StringBuilder()
        fun flush() {
            name?.let { out[it] = buf.toString().trimEnd('\n') }
            buf.setLength(0)
        }
        for (line in raw.lines()) {
            val m = Regex("^@@SCGKEG:([a-z]+)@@$").matchEntire(line.trim())
            if (m != null) {
                flush()
                name = m.groupValues[1]
            } else if (name != null) buf.append(line).append('\n')
        }
        flush()
        return out
    }

    private fun refreshPortal() {
        if (!rootOk || !engineReady) { toast("Root + engine required"); return }
        setBusy(true)
        io.execute {
            val status = Engine.run(shell, "portal.sh", "status")
            val mode = Engine.run(shell, "portal.sh", "preview-mode")
            val method = Engine.run(shell, "portal.sh", "method")
            setBusy(false)
            runOnUiThread {
                portalStateText.text = tr("State:") + " ${status.output.trim().ifEmpty { tr("unknown") }}" +
                    " · " + tr("mode:") + " ${mode.output.trim().ifEmpty { tr("unknown") }}"
                portalMethodText.text =
                    tr("Trial method:") + " ${method.output.trim().ifEmpty { tr("unknown") }}"
                updatePortalTruth(status.output)
                portalValue.text = status.output.trim().lines().firstOrNull()
                    ?.take(40)?.ifEmpty { tr("unknown") } ?: "unknown"
                showOutput(portalOutput, "portal status", ShellResult(
                    status.exitCode,
                    "status: ${status.output.trim()}\n" +
                        "preview-mode: ${mode.output.trim()}\n" +
                        "method: ${method.output.trim()}"))
            }
        }
    }

    /**
     * Global-limits form live update: section headers show current
     * values, inputs are prefilled with existing settings, and a
     * dirty (user-edited) input is never overwritten by polling.
     * Input format (snapshot globalstate): global.conf lines, then
     * --up--, global.up.conf lines, then --timers--, timers list.
     */
    private fun updateGlobalUi(raw: String, globalDaily: String = "") {
        val parts = raw.split("--up--", "--timers--")
        fun limitKbps(conf: String): String? = conf.lines()
            .firstOrNull { it.startsWith("LIMIT_KPS=") }
            ?.substringAfter('=')?.trim()
            ?.takeIf { it.matches(Regex("[0-9]+")) && it != "0" }
        val downKbps = limitKbps(parts.getOrElse(0) { "" })
        val upKbps = limitKbps(parts.getOrElse(1) { "" })
        val globalTimer = parts.getOrElse(2) { "" }.lines()
            .map { it.split('|') }
            .firstOrNull { it.size >= 3 && it[0] == "global" }
            ?.get(2)?.toLongOrNull()?.takeIf { it > 0 }
        setExpandableTitle(globalDownSec, tr("Global download limit") +
            " — " + (downKbps?.let { "$it kbit/s" } ?: tr("No limit set")))
        setExpandableTitle(globalUpSec, tr("Global upload limit") +
            " — " + (upKbps?.let { "$it kbit/s" } ?: tr("No limit set")))
        setExpandableTitle(globalTimerSec, tr("Timed global limit") +
            " — " + if (globalTimer != null)
                tr("Timer:") + " " + (globalTimer / 60).toString() + "m"
                else tr("No limit set"))
        prefillInput(globalDownInput, "global:down",
            downKbps?.let { it + "k" } ?: "")
        prefillInput(globalUpInput, "global:up",
            upKbps?.let { it + "k" } ?: "")
        // Counting class is not a user limit (L8).
        val gConfAll = AppQuota.get(this, "global")
        val gConf = gConfAll?.takeIf { !it.clearPending }
        val displayDown = AppQuota.displayRateKbps(gConf,
            downKbps?.toLongOrNull())
        if (upKbps?.toLongOrNull() == AppQuota.UNLIMITED_KBPS) {
            setExpandableTitle(globalUpSec,
                tr("Global upload limit") + " — " +
                    tr("counting only (quota), no user limit"))
            prefillInput(globalUpInput, "global:up", "")
        }
        if (gConf != null && downKbps?.toLongOrNull() ==
                AppQuota.UNLIMITED_KBPS) {
            setExpandableTitle(globalDownSec,
                tr("Global download limit") + " — " +
                    tr("counting only (quota), no user limit"))
            prefillInput(globalDownInput, "global:down", "")
        }
        setExpandableTitle(globalQuotaSec, tr("Global quota") + " — " +
            when {
                gConfAll?.clearPending == true ->
                    tr("clear pending: restore still owed")
                gConf == null -> tr("No quota set")
                else -> {
                    val (dUsed, _) = AppQuota.usage(gConf, globalDaily)
                    val win = AppQuota.windowInfo(gConf)
                    gConf.periodDays.toString() + "d · " +
                        fmtMb(dUsed) + "/" +
                        (if (gConf.downBytes == 0L) tr("unlimited")
                         else fmtMb(gConf.downBytes)) +
                        " · " + tr("resets") + " " + win.resetDate +
                        if (gConf.active)
                            " · " + tr("Quota action active") else ""
                }
            })
        // M11: quota fields follow saved truth unless user-edited.
        prefillInput(globalQuotaDownInput, "global:qdown",
            gConf?.let { exactMbText(it.downBytes) } ?: "")
        prefillInput(globalQuotaUpInput, "global:qup",
            gConf?.let { exactMbText(it.upBytes) } ?: "")
        prefillInput(globalQuotaThrInput, "global:qthr",
            gConf?.let { it.throttleKbps.toString() + "k" } ?: "256k")
        prefillInput(globalQuotaDaysInput, "global:qdays",
            gConf?.takeIf { it.periodDays !in listOf(1, 7, 30, 60) }
                ?.periodDays?.toString() ?: "")
        val wantPeriod = when {
            gConf == null -> "daily"
            gConf.periodDays == 1 -> "daily"
            gConf.periodDays == 7 -> "weekly"
            gConf.periodDays == 30 -> "monthly"
            gConf.periodDays == 60 -> "twomonths"
            else -> "custom"
        }
        if (globalQuotaPeriod == prefillBaseline["global:qperiod"] &&
            globalQuotaPeriod != wantPeriod) {
            globalQuotaPeriod = wantPeriod
            globalQuotaSyncing = true
            globalQuotaSpinner?.setSelection(
                listOf("daily", "weekly", "monthly", "twomonths",
                    "custom").indexOf(wantPeriod))
            globalQuotaSyncing = false
            globalQuotaDaysInput?.visibility =
                if (wantPeriod == "custom") View.VISIBLE else View.GONE
        }
        prefillBaseline["global:qperiod"] = wantPeriod
    }

    /** One device's quota as read from `quotas.sh status`. */
    private data class QuotaInfo(
        val period: String, val downUsed: Long, val downAllow: Long,
        val downPct: Int, val upUsed: Long, val upAllow: Long,
        val upPct: Int, val actionActive: Boolean, val action: String)

    private fun parseQuotaStatus(raw: String): Map<String, QuotaInfo> {
        val re = Regex("""^(\S+) \((daily|weekly|monthly)\): down (\d+)/(\d+) bytes \((\d+)%\), up (\d+)/(\d+) bytes \((\d+)%, policed traffic only\), (action active|action on exceed): (\S+)""")
        val out = mutableMapOf<String, QuotaInfo>()
        for (line in raw.lines()) {
            val m = re.find(line.trim()) ?: continue
            val g = m.groupValues
            out[g[1].lowercase()] = QuotaInfo(
                g[2], g[3].toLong(), g[4].toLong(), g[5].toInt(),
                g[6].toLong(), g[7].toLong(), g[8].toInt(),
                g[9] == "action active", g[10])
        }
        return out
    }

    /** Signature of quota state for re-render decisions: allowances,
     *  period, percent buckets and action state, but not the raw used
     *  bytes (those change with every packet and would rebuild every
     *  device card on every poll). */
    private fun quotaSignature(raw: String): String =
        parseQuotaStatus(raw).entries.sortedBy { it.key }.joinToString("\n") {
            val q = it.value
            "${it.key}|${q.period}|${q.downAllow}|${q.downPct}|" +
                "${q.upAllow}|${q.upPct}|${q.actionActive}|${q.action}"
        }

    private fun fmtMb(bytes: Long): String {
        if (bytes <= 0) return "0 MB"
        val mb = bytes / 1_000_000.0
        val s = if (mb >= 100) String.format(Locale.US, "%.0f", mb)
            else String.format(Locale.US, "%.1f", mb).removeSuffix(".0")
        return "$s MB"
    }

    /** Period dropdown (floating list) beside a quota amount. */
    private fun periodSpinner(labels: List<String>, initial: Int,
                              onPick: (Int) -> Unit): Spinner =
        Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity,
                android.R.layout.simple_spinner_item,
                labels.map { tr(it) }).apply {
                setDropDownViewResource(
                    android.R.layout.simple_spinner_dropdown_item)
            }
            background = roundedBg(color(R.color.surface), 12,
                color(R.color.outline))
            setPadding(dp(12), dp(10), dp(12), dp(10))
            minimumHeight = dp(48)
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            ).apply { topMargin = dp(10); marginEnd = dp(8) }
            setSelection(initial.coerceIn(0, labels.size - 1))
            onItemSelectedListener = object :
                AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?,
                        view: View?, position: Int, id: Long) =
                    onPick(position)
                override fun onNothingSelected(parent: AdapterView<*>?) {}
            }
        }

    /** Titled expandable section inside a device card, collapsed by
     *  default, with the current value summarized in its header. The
     *  open/closed state survives live re-renders. */
    private fun deviceSection(key: String, iconId: Int, title: String,
                              summary: String): Pair<LinearLayout, LinearLayout> {
        val header = tr(title) + " — " + summary
        return expandable(iconId, header,
            expandedByDefault = key in expandedSections,
            onToggle = { open ->
                if (open) expandedSections.add(key)
                else expandedSections.remove(key)
            })
    }

    /** Root-only button belonging to a device card render. */
    private fun deviceButton(label: String, iconId: Int? = null,
                             primary: Boolean = false,
                             onClick: () -> Unit): Button {
        val b = button(label, iconId, primary = primary) { onClick() }
        b.tag = "device"
        if (!engineReady) { b.isEnabled = false; b.alpha = 0.45f }
        rootOnlyButtons.add(b)
        return b
    }

    /** Rate text (512, 512k, 1.5M) to kbit/s, engine conversion. */
    private fun rateKbps(v: String): Long? {
        val m = Regex("([0-9]+(?:\\.[0-9]+)?)([kKmM]?)").matchEntire(v.trim())
            ?: return null
        val mult = if (m.groupValues[2].equals("m", true)) 1024.0 else 1.0
        val kbps = Math.round(m.groupValues[1].toDouble() * mult)
        return if (kbps > 0) kbps else null
    }

    /** Exact MB text for a byte amount: 400 bytes is "0.0004",
     *  never rounded to "0" (= unlimited) by prefill (M15). */
    private fun exactMbText(bytes: Long): String =
        java.math.BigDecimal(bytes).movePointLeft(6)
            .stripTrailingZeros().toPlainString()

    /** Exact MB input to bytes, or null. Decimal MB, as displayed. */
    private fun mbToBytes(text: String): Long? = try {
        val v = java.math.BigDecimal(text.trim())
        if (v.signum() < 0) null
        else v.movePointRight(6)
            .setScale(0, java.math.RoundingMode.HALF_UP).toLong()
    } catch (_: Exception) { null }

    /** One section of an Apply-all: run it, or report why it is
     *  skipped (unchanged / empty / failed validation). */
    private data class ApplyPlan(
        val title: String,
        val run: (() -> ShellResult)? = null,
        val skipStatus: String = "unchanged",
        val reason: String = "",
        /** Extra honest note shown under this section's line. */
        val note: String = "",
        /** Optional read-back after a successful run: null = the
         *  saved state matches, otherwise why it does not (L17). */
        val verify: (() -> String?)? = null)

    /**
     * Runs every changed section of a form, in order, and reports a
     * plain per-section summary: applied / unchanged / left unchanged
     * (empty) / failed with the engine's reason. A partial failure is
     * reported as partial, never as all-success.
     */
    private fun applyAllUi(label: String, target: TextView,
                           summaryView: TextView, storeKey: String?,
                           plans: List<ApplyPlan>) {
        if (!rootOk || !engineReady) { toast("Root + engine required"); return }
        setBusy(true)
        io.execute {
            val lines = mutableListOf<String>()
            val raw = StringBuilder()
            var anyFailed = false
            for (plan in plans) {
                val title = tr(plan.title)
                if (plan.run == null) {
                    lines += when (plan.skipStatus) {
                        "empty" -> "⏭️ $title: " +
                            tr("left unchanged (empty)")
                        "failed" -> {
                            anyFailed = true
                            "❌ $title: " + tr("failed") +
                                if (plan.reason.isNotEmpty())
                                    " — " + tr(plan.reason) else ""
                        }
                        else -> "⏭️ $title: " + tr("unchanged")
                    }
                    continue
                }
                val r = plan.run.invoke()
                raw.append(title).append(": ")
                    .append(r.output.trim().ifEmpty { "(no output)" })
                    .append("\n")
                if (r.exitCode == 0 && !r.timedOut) {
                    // Deferred is not applied (M14): a quota that
                    // waits for a timer/block/offline device, or a
                    // clear still owed a restore, says so.
                    val deferred = Regex(
                        "(?i)deferred|clear is pending|install when it returns|pending:")
                        .containsMatchIn(r.output)
                    val verifyFail = try { plan.verify?.invoke() }
                        catch (e: Exception) { e.message }
                    when {
                        verifyFail != null -> {
                            anyFailed = true
                            lines += "⚠️ $title: " +
                                tr("applied but read-back does not match yet") +
                                " — " + verifyFail
                        }
                        deferred -> lines += "⏳ $title: " +
                            tr("saved, deferred until the timer/block ends or the device returns")
                        else -> lines += "✅ $title: " + tr("applied")
                    }
                    if (plan.note.isNotEmpty())
                        lines += "   " + tr(plan.note)
                } else {
                    anyFailed = true
                    val why = r.output.trim().lineSequence()
                        .firstOrNull { it.isNotBlank() }?.take(140)
                        ?: "exit=${r.exitCode}"
                    lines += "❌ $title: " + tr("failed") + " — " + why
                }
            }
            val summary = tr("Apply result:") + "\n" + lines.joinToString("\n")
            setBusy(false)
            runOnUiThread {
                if (storeKey != null) applySummaries[storeKey] = summary
                else globalApplySummary = summary
                summaryView.text = summary
                summaryView.visibility = View.VISIBLE
                showOutput(target, label, ShellResult(
                    if (anyFailed) 1 else 0, raw.toString().trim()))
            }
            refreshStatus()
        }
    }

    /** Updates an expandable's header title in place (live values). */
    private fun setExpandableTitle(container: LinearLayout?, title: String) {
        val header = container?.getChildAt(0) as? LinearLayout ?: return
        (header.getChildAt(1) as? TextView)?.text = title
    }

    /** Prefill an input from current truth unless the user edited it
     *  (dirty = current text differs from the last prefill). */
    private fun prefillInput(input: EditText?, tag: String, value: String) {
        input ?: return
        val current = input.text.toString()
        val base = prefillBaseline[tag]
        if (base == null || current == base) {
            if (current != value) input.setText(value)
        }
        prefillBaseline[tag] = value
    }

    /** Device-card input whose typed text survives live re-renders. */
    private fun deviceInput(tag: String, hint: String,
                            saved: Map<String, String>,
                            default: String = ""): EditText =
        rateInput(hint).apply {
            this.tag = tag
            // Prefill with the existing setting; keep typed text when
            // it differs from the last prefill (dirty = user-edited,
            // polling/re-renders must not overwrite it).
            val userText = saved[tag]
            val base = prefillBaseline[tag]
            setText(when {
                userText == null -> default
                base != null && userText == base -> default
                else -> userText
            })
            prefillBaseline[tag] = default
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            ).apply { topMargin = dp(10); marginEnd = dp(8) }
        }

    private fun renderDevices(listOutput: String, quotaStatus: String = "",
                              upRows: String = "", quotaConf: String = "",
                              dailyRows: String = "") {
        // Preserve typed-but-unapplied inputs, the focused input and
        // its cursor across live re-renders, so a refresh never loses
        // what the user is typing (name editing included).
        val savedInputs = mutableMapOf<String, String>()
        fun collect(v: View) {
            if (v is EditText && (v.tag as? String)?.startsWith("devinput:") == true &&
                (v.tag as String) !in suppressedDeviceInputs)
                savedInputs[v.tag as String] = v.text.toString()
            if (v is ViewGroup) for (i in 0 until v.childCount) collect(v.getChildAt(i))
        }
        collect(devicesBox)
        suppressedDeviceInputs.clear()
        val focused = currentFocus as? EditText
        val focusedTag = (focused?.tag as? String)
            ?.takeIf { it.startsWith("devinput:") }
        val focusedSel = focused?.selectionStart ?: -1
        // Drop buttons belonging to the previous render so the registry
        // does not grow stale views.
        rootOnlyButtons.removeAll { it.tag == "device" }
        devicesBox.removeAllViews()
        val rows = listOutput.lines().filter { it.contains('|') }.drop(1)
        devicesEmpty.visibility = if (rows.isEmpty()) View.VISIBLE else View.GONE
        if (rows.isEmpty()) {
            devicesEmpty.text = tr("No devices recorded (hotspot off, or none connected).")
            lastDeviceCount = 0
            lastLimitedDeviceCount = 0
            lastDevicesCopyAll = ""
            return
        }
        val quotas = parseQuotaStatus(quotaStatus)
        // Quota definitions: mac|period|down_bytes|up_bytes|action|
        // throttle_kbps|cycle_day — the prefill/change-detection truth.
        data class QuotaConf(val period: String, val downBytes: Long,
            val upBytes: Long, val throttleKbps: Long, val cycle: Int)
        val quotaConfs = mutableMapOf<String, QuotaConf>()
        for (line in quotaConf.lines()) {
            val f = line.split('|')
            if (f.size >= 7) quotaConfs[f[0].trim().lowercase()] = QuotaConf(
                f[1].trim(), f[2].trim().toLongOrNull() ?: 0,
                f[3].trim().toLongOrNull() ?: 0,
                f[5].trim().toLongOrNull() ?: 0,
                f[6].trim().toIntOrNull() ?: 1)
        }
        fun mbText(bytes: Long): String = exactMbText(bytes)
        // Per-device upload policy rows: ip|kbps|prio|iface|ts.
        val upByIp = mutableMapOf<String, String>()
        for (line in upRows.lines()) {
            val f = line.split('|')
            if (f.size >= 2 && f[0].trim().matches(Regex("[0-9.]+")))
                upByIp[f[0].trim()] = f[1].trim()
        }
        val limited = rows.count { r ->
            val pol = r.split('|').getOrNull(5)?.trim().orEmpty()
            val kbps = pol.removeSuffix("kps").toLongOrNull()
            pol.isNotEmpty() && pol != "-" &&
                !pol.contains("none", ignoreCase = true) &&
                !AppQuota.isCountingRate(kbps)
        }
        lastDeviceCount = rows.size
        lastLimitedDeviceCount = limited
        val allDeviceTexts = mutableListOf<String>()
        for (rowLine in rows) {
            val f = rowLine.split('|')
            // ID|IP|MAC|STATE|INTERFACE|POLICY|QUOTA|LAST_SEEN|TIMER|VENDOR|NAME|BADGE
            val ip = f.getOrNull(1)?.trim().orEmpty()
            val mac = f.getOrNull(2)?.trim().orEmpty()
            val state = f.getOrNull(3)?.trim().orEmpty()
            val iface = f.getOrNull(4)?.trim().orEmpty()
            val policy = f.getOrNull(5)?.trim().orEmpty()
            val quotaField = f.getOrNull(6)?.trim().orEmpty()
            val lastSeen = f.getOrNull(7)?.trim().orEmpty()
            val timer = f.getOrNull(8)?.trim().orEmpty()
            val vendor = f.getOrNull(9)?.trim().orEmpty()
            val name = f.getOrNull(10)?.trim().orEmpty()
            val badge = f.getOrNull(11)?.trim().orEmpty()
            val devKey = mac.ifEmpty { ip }
            val hasIp = ip.matches(Regex("[0-9.]+"))
            val hasMac = mac.matches(Regex("(?i)[0-9a-f]{2}(:[0-9a-f]{2}){5}"))
            val timerActive = timer.isNotEmpty() && timer != "-"
            val policyKbps = policy.removeSuffix("kps").toLongOrNull()
            val countingDown = AppQuota.isCountingRate(policyKbps)
            val downRate = if (countingDown)
                tr("counting only (quota), no user limit")
            else policy.takeIf { it.isNotEmpty() && it != "-" }
                ?.replace("kps", " kbit/s")
            val upKbpsRaw = upByIp[ip]?.toLongOrNull()
            val upRate = if (AppQuota.isCountingRate(upKbpsRaw))
                tr("counting only (quota), no user limit")
            else upByIp[ip]?.let { "$it kbit/s" }
            val quota = quotas[mac.lowercase()]
            val blocked = policy == "1kps"

            val deviceCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = roundedBg(color(R.color.surface_variant), 14)
                setPadding(dp(14), dp(10), dp(14), dp(12))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(10) }
                layoutTransition = LayoutTransition().apply {
                    enableTransitionType(LayoutTransition.CHANGING)
                    setDuration(180)
                }
            }
            val customName = if (mac.isNotEmpty())
                Features.deviceName(prefs(), mac) else null
            val displayName = customName ?: name.ifEmpty { mac.ifEmpty { ip } }

            // ---- Card header: name + state, pencil to edit the name ----
            // The name field is NOT a permanent part of the card: it
            // slides down only while editing and hides again on save.
            val nameEditor = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                visibility = if (mac in nameEditing) View.VISIBLE else View.GONE
            }
            val headerRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(icon(R.drawable.ic_devices))
                addView(LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                    ).apply { marginStart = dp(10) }
                    val titleText = displayName +
                        if (state.isNotEmpty()) " · $state" else ""
                    addView(text(titleText, 16f, bold = true))
                    val subText = listOf(mac, ip)
                        .filter { it.isNotEmpty() }.joinToString(" · ")
                    if (subText.isNotEmpty()) addView(
                        text(subText, 12f, R.color.on_surface_muted).apply {
                            textDirection = View.TEXT_DIRECTION_LTR
                        })
                })
                if (hasMac) addView(ImageView(this@MainActivity).apply {
                    setImageResource(R.drawable.ic_edit)
                    drawable?.mutate()?.setTint(color(R.color.primary))
                    background = roundedBg(color(R.color.surface), 12,
                        color(R.color.outline))
                    setPadding(dp(12), dp(12), dp(12), dp(12))
                    layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
                    isClickable = true
                    isFocusable = true
                    contentDescription = tr("Edit device name")
                    setOnClickListener {
                        if (mac in nameEditing) {
                            nameEditing.remove(mac)
                            nameEditor.visibility = View.GONE
                            currentFocus?.clearFocus()
                        } else {
                            nameEditing.add(mac)
                            nameEditor.visibility = View.VISIBLE
                            val input = nameEditor.findViewWithTag<EditText>(
                                "devinput:$mac:name")
                            input?.requestFocus()
                            input?.setSelection(input.text.length)
                        }
                    }
                })
            }
            deviceCard.addView(headerRow)
            if (hasMac) {
                val nameInput = deviceInput("devinput:$mac:name",
                    "Device name (e.g. Ahmed's phone)", savedInputs,
                    customName ?: "")
                nameEditor.addView(row(nameInput))
                nameEditor.addView(row(
                    button("Save name", primary = true) {
                        val v = nameInput.text.toString().trim()
                            .replace(Regex("[\\n\\r|]"), " ").take(40)
                        if (v.isEmpty()) {
                            Features.setDeviceName(prefs(), mac, null)
                            toast("Name cleared.")
                        } else {
                            Features.setDeviceName(prefs(), mac, v)
                            toast("✅ Name saved for this device.")
                        }
                        nameEditing.remove(mac)
                        nameEditor.visibility = View.GONE
                        nameInput.clearFocus()
                        lastDevicesOutput = null
                        refreshStatus()
                    },
                    button("Clear name") {
                        Features.setDeviceName(prefs(), mac, null)
                        toast("Name cleared.")
                        nameEditing.remove(mac)
                        nameEditor.visibility = View.GONE
                        nameInput.clearFocus()
                        lastDevicesOutput = null
                        refreshStatus()
                    }))
                deviceCard.addView(nameEditor)
            }

            // ---- Device information (copy per line + copy all) ----
            val fields = listOf(
                "Name:" to displayName,
                "Custom name:" to (customName ?: ""),
                "IP:" to ip, "MAC:" to mac,
                "State:" to state.ifEmpty { "-" },
                "Interface:" to iface.ifEmpty { "-" },
                "Policy:" to if (countingDown)
                    tr("counting only (quota), no user limit")
                    else policy.ifEmpty { "-" },
                "Quota:" to (quota?.let {
                    "${it.period} down ${fmtMb(it.downUsed)}/" +
                        "${if (it.downAllow == 0L) tr("unlimited") else fmtMb(it.downAllow)}" +
                        " (${it.downPct}%)"
                } ?: quotaField.ifEmpty { "-" }),
                "Timer:" to timer.ifEmpty { "-" },
                "Vendor:" to vendor.ifEmpty { "-" },
                "Last seen:" to lastSeen.ifEmpty { "-" },
                "Badge:" to badge
            ).filter { it.second.isNotEmpty() }
            val deviceText = fields.joinToString("\n") {
                tr(it.first) + " " + it.second
            }
            allDeviceTexts.add(deviceText)
            val (infoSec, infoBody) = deviceSection("$devKey|info",
                R.drawable.ic_info, "Device information",
                listOfNotNull(state.ifEmpty { null },
                    vendor.ifEmpty { null }).joinToString(" · "))
            infoBody.addView(plainView(
                plainText(Plain.deviceSummary(state,
                    if (countingDown) "-" else policy, quotaField,
                    timer, badge, plainAr))))
            for ((label, value) in fields) {
                infoBody.addView(LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    val lineText = tr(label) + " " + value
                    addView(text(lineText, 13f,
                        R.color.on_surface_muted).apply {
                        setTextIsSelectable(true)
                        textDirection = View.TEXT_DIRECTION_LTR
                        layoutParams = LinearLayout.LayoutParams(
                            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    })
                    addView(button("Copy", R.drawable.ic_copy) {
                        copyText(value, "Copied: " + tr(label))
                    }.apply {
                        textSize = 12f
                        setPadding(dp(10), dp(4), dp(10), dp(4))
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { topMargin = dp(4); marginStart = dp(8) }
                        contentDescription = tr("Copy") + " " + tr(label)
                    })
                })
            }
            infoBody.addView(button("Copy all device information",
                R.drawable.ic_copy) {
                copyText(deviceText, "Copied all device information.")
            })
            deviceCard.addView(infoSec)

            // Input refs for the single Apply-all at the card end.
            var rateInRef: EditText? = null
            var durInRef: EditText? = null
            var upInRef: EditText? = null
            var qDownRef: EditText? = null
            var qUpRef: EditText? = null
            var qThrRef: EditText? = null
            var qCycleRef: EditText? = null
            var blockDurRef: EditText? = null
            var qDaysRef: EditText? = null
            var periodRef = "daily"
            val conf = quotaConfs[mac.lowercase()]
            val appConf = if (hasMac) AppQuota.get(this, mac.lowercase())
                else null

            // ---- Download limit + its timer ----
            // Real engine timer: timers.sh device IP RATE DURATION
            // restores the previous limit when it ends; the remaining
            // time comes from the device list TIMER field.
            val downSummary = (downRate ?: tr("No limit set")) +
                if (timerActive) " · " + tr("Timer:") + " " + timer else ""
            val (downSec, downBody) = deviceSection("$devKey|down",
                R.drawable.ic_download, "Download limit", downSummary)
            val downCurrent = tr("Current:") + " " + downSummary
            downBody.addView(text(downCurrent, 13f,
                R.color.on_surface_muted).apply { setPadding(0, dp(6), 0, 0) })
            if (hasIp) {
                val rateIn = deviceInput("devinput:$mac:rate",
                    "rate e.g. 1M", savedInputs,
                    if (countingDown) ""
                    else policy.removeSuffix("kps").takeIf {
                        policy.isNotEmpty() && policy != "-" }
                        ?.let { it + "k" } ?: "")
                val durIn = deviceInput("devinput:$mac:dur",
                    "duration e.g. 30m", savedInputs)
                rateInRef = rateIn; durInRef = durIn
                downBody.addView(row(rateIn, durIn))
                downBody.addView(text(
                    "Timer optional: e.g. 30m. Empty = permanent. When a timer ends, the previous limit returns.",
                    12f, R.color.on_surface_muted).apply {
                    setPadding(0, dp(8), 0, 0)
                })
                downBody.addView(row(
                    deviceButton("Remove limit") {
                        runEngine("remove device $ip", devicesOutput) {
                            Engine.run(shell, "device_manager.sh",
                                "remove $ip")
                        }
                    }))
                if (timerActive) downBody.addView(
                    deviceButton("Cancel timer (keep limit)",
                        R.drawable.ic_stop) {
                        runEngine("cancel timer $ip", devicesOutput) {
                            Engine.run(shell, "timers.sh", "cancel $ip")
                        }
                    })
            } else {
                downBody.addView(text(
                    "No IPv4 address right now — limit controls need the device connected.",
                    13f, R.color.on_surface_muted).apply {
                    setPadding(0, dp(8), 0, 0)
                })
            }
            deviceCard.addView(downSec)

            // ---- Upload limit (no engine timer exists for upload) ----
            val upSummary = upRate ?: tr("No limit set")
            val (upSec, upBody) = deviceSection("$devKey|up",
                R.drawable.ic_upload, "Upload limit", upSummary)
            val upCurrent = tr("Current:") + " " + upSummary
            upBody.addView(text(upCurrent, 13f,
                R.color.on_surface_muted).apply { setPadding(0, dp(6), 0, 0) })
            if (hasIp) {
                val upIn = deviceInput("devinput:$mac:up",
                    "up e.g. 256k", savedInputs,
                    if (AppQuota.isCountingRate(upKbpsRaw)) ""
                    else upByIp[ip]?.let { it + "k" } ?: "")
                upInRef = upIn
                // Disabled on purpose, with the reason under it: the
                // engine has no timed upload limit, so a working-
                // looking timer here would be a lie.
                val upDur = rateInput("duration e.g. 30m").apply {
                    isEnabled = false
                    alpha = 0.45f
                    layoutParams = LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                    ).apply { topMargin = dp(10); marginEnd = dp(8) }
                }
                upBody.addView(row(upIn, upDur))
                upBody.addView(text(
                    "No upload timer: the engine has no timed upload limit, so this limit stays until you remove it. Download limits can be timed.",
                    12f, R.color.on_surface_muted).apply {
                    setPadding(0, dp(8), 0, 0)
                })
                upBody.addView(row(
                    deviceButton("Remove upload limit") {
                        runEngine("remove device upload $ip",
                            devicesOutput) {
                            Engine.run(shell, "qos_engine.sh",
                                "remove-device-up $ip")
                        }
                    }))
            } else {
                upBody.addView(text(
                    "No IPv4 address right now — limit controls need the device connected.",
                    13f, R.color.on_surface_muted).apply {
                    setPadding(0, dp(8), 0, 0)
                })
            }
            deviceCard.addView(upSec)

            // ---- Quota + settings ----
            // Engine truth (quotas.sh): day/week/month are real
            // calendar periods in UTC, enforced by the supervisor
            // tick. Two-months (60 days) and custom N days do not
            // exist in the engine: those are app-enforced (AppQuota)
            // with the limits stated under the section. Download
            // throttles at 100%, upload is counted only.
            val appConfVisible = appConf?.takeIf { !it.clearPending }
            val appUsage = appConfVisible?.let {
                AppQuota.usage(it, dailyRows) }
            val engineSummary = quota?.let {
                (when (it.period) {
                    "daily" -> tr("Day"); "weekly" -> tr("Week")
                    "monthly" -> tr("Month"); else -> it.period
                }) + " · " + fmtMb(it.downUsed) + "/" +
                    (if (it.downAllow == 0L) tr("unlimited")
                     else fmtMb(it.downAllow)) +
                    " (${it.downPct}%)" +
                    if (it.actionActive)
                        " · " + tr("Quota action active") else ""
            }
            val appSummary = if (appConfVisible != null &&
                    appUsage != null) {
                val win = AppQuota.windowInfo(appConfVisible)
                tr("App quota") + " " + appConfVisible.periodDays +
                    "d · " + fmtMb(appUsage.first) + "/" +
                    (if (appConfVisible.downBytes == 0L)
                        tr("unlimited")
                     else fmtMb(appConfVisible.downBytes)) +
                    " · " + tr("resets") + " " + win.resetDate +
                    if (appConfVisible.active)
                        " · " + tr("Quota action active") else ""
            } else null
            val quotaSummary = when {
                appConf?.clearPending == true ->
                    tr("clear pending: restore still owed")
                appSummary != null && engineSummary != null ->
                    appSummary + " + " + tr("Engine quota") + " " +
                        engineSummary
                appSummary != null -> appSummary
                engineSummary != null ->
                    tr("Engine quota") + " " + engineSummary
                else -> tr("No quota set")
            }
            val (quotaSec, quotaBody) = deviceSection("$devKey|quota",
                R.drawable.ic_speed, "Quota", quotaSummary)
            val quotaCurrent = tr("Current:") + " " + quotaSummary
            quotaBody.addView(text(quotaCurrent, 13f,
                R.color.on_surface_muted).apply { setPadding(0, dp(6), 0, 0) })
            if (hasMac) {
                if (appConfVisible != null && appUsage != null) {
                    val win = AppQuota.windowInfo(appConfVisible)
                    quotaBody.addView(text(
                        tr("App quota") + " (" +
                            appConfVisible.periodDays + "d, " +
                            tr("anchored window") + " " +
                            win.startDate + " → " + win.resetDate +
                            " UTC)\n" +
                            tr("Download used:") + " " +
                            fmtMb(appUsage.first) + " / " +
                            (if (appConfVisible.downBytes == 0L)
                                tr("unlimited")
                             else fmtMb(appConfVisible.downBytes)) +
                            "\n" + tr("Upload used:") + " " +
                            fmtMb(appUsage.second) + " / " +
                            (if (appConfVisible.upBytes == 0L)
                                tr("unlimited")
                             else fmtMb(appConfVisible.upBytes)),
                        13f).apply { setPadding(0, dp(8), 0, 0) })
                }
                if (quota != null) {
                    quotaBody.addView(text(
                        tr("Engine quota") + " (" + quota.period +
                            ")\n" + tr("Download used:") + " " +
                            fmtMb(quota.downUsed) + " / " +
                            (if (quota.downAllow == 0L)
                                tr("unlimited")
                             else fmtMb(quota.downAllow)) +
                            " (${quota.downPct}%)\n" +
                            tr("Upload used:") + " " +
                            fmtMb(quota.upUsed) + " / " +
                            (if (quota.upAllow == 0L)
                                tr("unlimited")
                             else fmtMb(quota.upAllow)) +
                            " (${quota.upPct}%)",
                        13f).apply { setPadding(0, dp(8), 0, 0) })
                }
                if (appConfVisible != null && quota != null)
                    quotaBody.addView(text(
                        "⚠️ Both an app quota and an engine quota exist for this device. Both are shown and both can act; clear one if that was not intended.",
                        12f, R.color.warning).apply {
                        setPadding(0, dp(8), 0, 0) })
                val throttleWarn = appConfVisible?.let {
                    AppQuota.throttleWarning(it,
                        AppQuota.displayRateKbps(it, policyKbps)) }
                if (throttleWarn != null)
                    quotaBody.addView(text(
                        "⚠️ This quota throttle is higher than the current download limit, so firing would raise (widen) the limit, not lower it.",
                        12f, R.color.warning).apply {
                        setPadding(0, dp(8), 0, 0) })
                quotaBody.addView(text("Quota period", 14f, bold = true)
                    .apply { setPadding(0, dp(12), 0, 0) })
                val periodValues = listOf("daily", "weekly", "monthly",
                    "twomonths", "custom")
                var period = quotaPeriodChoice[mac] ?: when {
                    appConfVisible != null &&
                        appConfVisible.periodDays == 60 -> "twomonths"
                    appConfVisible != null &&
                        appConfVisible.periodDays == 1 -> "daily"
                    appConfVisible != null &&
                        appConfVisible.periodDays == 7 -> "weekly"
                    appConfVisible != null &&
                        appConfVisible.periodDays == 30 -> "monthly"
                    appConfVisible != null -> "custom"
                    else -> quota?.period ?: "daily"
                }
                periodRef = period
                val qDown = deviceInput("devinput:$mac:qdown",
                    "down MB (0 = unlimited)", savedInputs,
                    appConfVisible?.let { mbText(it.downBytes) }
                        ?: conf?.let { mbText(it.downBytes) } ?: "")
                val qUp = deviceInput("devinput:$mac:qup",
                    "up MB (0 = unlimited)", savedInputs,
                    appConfVisible?.let { mbText(it.upBytes) }
                        ?: conf?.let { mbText(it.upBytes) } ?: "")
                val qDays = deviceInput("devinput:$mac:qdays",
                    "custom days e.g. 45", savedInputs,
                    appConfVisible?.takeIf {
                        it.periodDays !in listOf(1, 7, 30, 60) }
                        ?.periodDays?.toString() ?: "")
                val qThr = deviceInput("devinput:$mac:qthr",
                    "throttle e.g. 256k", savedInputs,
                    appConfVisible?.let { it.throttleKbps.toString() + "k" }
                        ?: conf?.takeIf { it.throttleKbps > 0 }
                            ?.let { it.throttleKbps.toString() + "k" }
                        ?: "256k")
                val qCycle = deviceInput("devinput:$mac:qcycle",
                    "day e.g. 1", savedInputs,
                    conf?.cycle?.toString() ?: "")
                qDownRef = qDown; qUpRef = qUp
                qThrRef = qThr; qCycleRef = qCycle; qDaysRef = qDays
                fun syncPeriodVisibility() {
                    qDays.visibility = if (period == "custom")
                        View.VISIBLE else View.GONE
                    qCycle.visibility = if (period == "monthly")
                        View.VISIBLE else View.GONE
                }
                val spinner = periodSpinner(
                    listOf("Day", "Week", "Month",
                        "Two months (60 days)", "Custom"),
                    periodValues.indexOf(period)) { idx ->
                    period = periodValues[idx]
                    periodRef = period
                    quotaPeriodChoice[mac] = period
                    syncPeriodVisibility()
                }
                syncPeriodVisibility()
                // Amount beside its period dropdown, as specified.
                quotaBody.addView(row(qDown, spinner))
                quotaBody.addView(row(qUp, qDays))
                quotaBody.addView(row(qThr, qCycle))
                quotaBody.addView(text(
                    "Throttle rate when the download quota is exceeded; cycle start day (1-31) is monthly only.",
                    12f, R.color.on_surface_muted).apply {
                    setPadding(0, dp(8), 0, 0)
                })
                quotaBody.addView(row(
                    deviceButton("Clear quota") {
                        setBusy(true)
                        io.execute {
                            val a = AppQuota.clear(this@MainActivity,
                                shell, mac.lowercase(),
                                ip.takeIf { hasIp })
                            val e = if (conf != null) Engine.run(shell,
                                "quotas.sh", "clear $mac")
                                else ShellResult(0, "")
                            val r = ShellResult(
                                if (a.exitCode != 0) a.exitCode
                                else e.exitCode,
                                (a.output + "\n" + e.output).trim())
                            setBusy(false)
                            runOnUiThread {
                                showOutput(devicesOutput,
                                    "quota clear $mac", r)
                                if (r.exitCode == 0) {
                                    // Cleared fields must not be
                                    // preserved into the re-render.
                                    listOf("qdown", "qup", "qthr",
                                        "qcycle", "qdays").forEach {
                                        suppressedDeviceInputs +=
                                            "devinput:$mac:$it" }
                                    quotaPeriodChoice.remove(mac)
                                    lastDevicesOutput = null
                                }
                            }
                            refreshStatus()
                        }
                    }))
                quotaBody.addView(deviceButton("Quota usage",
                    R.drawable.ic_info) {
                    runEngine("quota usage $mac", devicesOutput) {
                        if (appConfVisible != null) {
                            val rows = shell.exec(
                                "cat ${Engine.STATE_DIR}/data/" +
                                    "analytics.devices 2>/dev/null",
                                timeoutSec = 15).output
                            val (d, u) = AppQuota.usage(appConfVisible, rows)
                            ShellResult(0,
                                "app quota ${appConfVisible.periodDays}d: " +
                                    "down $d/${appConfVisible.downBytes} bytes, " +
                                    "up $u/${appConfVisible.upBytes} bytes" +
                                    if (appConfVisible.active)
                                        ", action active" else "")
                        } else Engine.run(shell, "quotas.sh",
                            "usage $mac")
                    }
                })
                quotaBody.addView(text(
                    "Engine quota resets: daily at UTC midnight, weekly Monday 00:00 UTC, monthly on the cycle day 00:00 UTC. App quota windows are anchored to the day set (UTC) and the reset date is shown above. Download quota throttles when exceeded; upload quota is counted only, with no upload action. Device quotas count IPv4 traffic only; IPv6 may not be counted. If a timer or block owns the rate, quota firing/restore is deferred and the Apply summary says so.",
                    12f, R.color.on_surface_muted).apply {
                    setPadding(0, dp(8), 0, 0)
                })
                quotaBody.addView(text(
                    "Two-months and custom quotas are enforced by the app itself (needs the supervisor and the app background service running); day, week and month use the engine. Custom is at most 60 days because usage history is kept 62 days.",
                    12f, R.color.on_surface_muted).apply {
                    setPadding(0, dp(8), 0, 0)
                })
            } else {
                quotaBody.addView(text(
                    "Quota needs the device MAC address, which is not known for this record.",
                    13f, R.color.on_surface_muted).apply {
                    setPadding(0, dp(8), 0, 0)
                })
            }
            deviceCard.addView(quotaSec)

            // ---- Block / unblock ----
            // Soft-block = 1 kbit/s download (timers.sh block), timed
            // or until unblocked. Unblock removes the block limit;
            // cancel-timer only stops the countdown and is kept
            // clearly separate.
            val blockSummary = when {
                blocked && timerActive ->
                    tr("Blocked") + " · " + tr("Timer:") + " " + timer
                blocked -> tr("Blocked")
                else -> tr("Not blocked")
            }
            val (blockSec, blockBody) = deviceSection("$devKey|block",
                R.drawable.ic_stop, "Block / unblock", blockSummary)
            val blockCurrent = tr("Current:") + " " + blockSummary
            blockBody.addView(text(blockCurrent, 13f,
                R.color.on_surface_muted).apply { setPadding(0, dp(6), 0, 0) })
            if (hasIp) {
                val blockDur = deviceInput("devinput:$mac:blockdur",
                    "duration e.g. 30m", savedInputs)
                blockDurRef = blockDur
                blockBody.addView(row(blockDur))
                blockBody.addView(text(
                    "Optional block duration (empty = until you unblock).",
                    12f, R.color.on_surface_muted).apply {
                    setPadding(0, dp(8), 0, 0)
                })
                blockBody.addView(row(
                    deviceButton("Block device", R.drawable.ic_stop) {
                        val d = blockDur.text.toString().trim()
                        when {
                            d.isEmpty() -> runEngine("block $ip",
                                devicesOutput) {
                                Engine.run(shell, "timers.sh", "block $ip")
                            }
                            d.matches(Regex("[0-9]+[smhd]")) -> runEngine(
                                "block $ip for $d", devicesOutput) {
                                Engine.run(shell, "timers.sh",
                                    "block $ip $d")
                            }
                            else -> toast("Duration must look like 30m or 2h")
                        }
                    },
                    deviceButton("Unblock device", R.drawable.ic_check,
                        primary = true) {
                        runEngine("unblock $ip", devicesOutput) {
                            val c = Engine.run(shell, "timers.sh",
                                "cancel $ip")
                            val r = Engine.run(shell, "device_manager.sh",
                                "remove $ip")
                            ShellResult(
                                if (c.exitCode != 0) c.exitCode
                                else r.exitCode,
                                ("timer cancel exit=${c.exitCode}: " +
                                    c.output.trim() +
                                    if (c.exitCode != 0)
                                        "\n⚠️ Timer cancel failed; the timer may reapply a limit later."
                                    else "") +
                                    "\nremove exit=${r.exitCode}: " +
                                    r.output.trim(),
                                c.timedOut || r.timedOut)
                        }
                    }))
                if (timerActive) blockBody.addView(
                    deviceButton("Cancel timer (keep limit)",
                        R.drawable.ic_stop) {
                        runEngine("cancel timer $ip", devicesOutput) {
                            Engine.run(shell, "timers.sh", "cancel $ip")
                        }
                    })
                blockBody.addView(text(
                    "Unblock removes the block limit. Cancel timer only stops the countdown and keeps the current limit.",
                    12f, R.color.on_surface_muted).apply {
                    setPadding(0, dp(8), 0, 0)
                })
            } else {
                blockBody.addView(text(
                    "No IPv4 address right now — limit controls need the device connected.",
                    13f, R.color.on_surface_muted).apply {
                    setPadding(0, dp(8), 0, 0)
                })
            }
            deviceCard.addView(blockSec)

            // ---- Single Apply for the whole card ----
            // Empty fields stay unchanged; unchanged values are
            // skipped; Remove/Clear above are the only clearing path.
            deviceCard.addView(text(
                "Empty fields stay unchanged, with explicit exceptions: a quota needs both amounts, its throttle, custom days and monthly cycle day cannot be empty, and a duration without a rate fails by name. An empty block duration in Apply leaves block state unchanged; the Block button with empty duration blocks until unblock. Remove and Clear buttons are separate and really clear.",
                12f, R.color.on_surface_muted).apply {
                setPadding(0, dp(12), 0, 0)
            })
            val summaryView = plainView(applySummaries[devKey] ?: "")
                .apply {
                    visibility = if (applySummaries.containsKey(devKey))
                        View.VISIBLE else View.GONE
                }
            val applyAllBtn = deviceButton("Apply all changes",
                R.drawable.ic_check, primary = true) {
                val plans = mutableListOf<ApplyPlan>()
                // Download (+ optional timer)
                val rateText = rateInRef?.text?.toString()?.trim().orEmpty()
                val durText = durInRef?.text?.toString()?.trim().orEmpty()
                val curDownKbps = AppQuota.displayRateKbps(
                    appConfVisible, policyKbps)
                plans += when {
                    !hasIp -> ApplyPlan("Download limit",
                        skipStatus = "empty")
                    rateText.isEmpty() && durText.isNotEmpty() ->
                        ApplyPlan("Download limit",
                            skipStatus = "failed",
                            reason = "Duration without a rate does nothing: enter a rate for the timed limit, or clear the duration")
                    rateText.isEmpty() ->
                        ApplyPlan("Download limit", skipStatus = "empty")
                    rateKbps(rateText) == null -> ApplyPlan(
                        "Download limit", skipStatus = "failed",
                        reason = "Rate must look like 512, 512k or 1.5M")
                    durText.isNotEmpty() &&
                        !durText.matches(Regex("[0-9]+[smhd]")) -> ApplyPlan(
                        "Download limit", skipStatus = "failed",
                        reason = "Duration must look like 30m or 2h")
                    durText.isEmpty() && rateKbps(rateText) == curDownKbps ->
                        ApplyPlan("Download limit")
                    durText.isEmpty() -> ApplyPlan("Download limit",
                        run = { Engine.run(shell, "device_manager.sh",
                            "apply $ip $rateText") })
                    else -> ApplyPlan("Download limit",
                        run = { Engine.run(shell, "timers.sh",
                            "device $ip $rateText $durText") })
                }
                // Upload (no timer exists in the engine)
                val upText = upInRef?.text?.toString()?.trim().orEmpty()
                val curUpKbps = AppQuota.displayRateKbps(
                    appConfVisible, upKbpsRaw)
                plans += when {
                    !hasIp || upText.isEmpty() ->
                        ApplyPlan("Upload limit", skipStatus = "empty")
                    rateKbps(upText) == null -> ApplyPlan(
                        "Upload limit", skipStatus = "failed",
                        reason = "Rate must look like 512, 512k or 1.5M")
                    rateKbps(upText) == curUpKbps ->
                        ApplyPlan("Upload limit")
                    else -> ApplyPlan("Upload limit",
                        run = { Engine.run(shell, "qos_engine.sh",
                            "apply-device-up $ip $upText") })
                }
                // Quota (+ period dropdown): exact bytes, explicit
                // empty-field exceptions, deferred/widening notes.
                val qdText = qDownRef?.text?.toString()?.trim().orEmpty()
                val quText = qUpRef?.text?.toString()?.trim().orEmpty()
                val qThrText = qThrRef?.text?.toString()?.trim().orEmpty()
                val qCycleText = qCycleRef?.text?.toString()?.trim()
                    .orEmpty()
                val qDaysText = qDaysRef?.text?.toString()?.trim().orEmpty()
                val period = periodRef
                val qdBytes = mbToBytes(qdText)
                val quBytes = mbToBytes(quText)
                val cycle = qCycleText.toIntOrNull()
                val customDays = qDaysText.toIntOrNull()
                val appDays = when (period) {
                    "twomonths" -> 60
                    "custom" -> customDays
                    else -> null
                }
                val qThrKbps = rateKbps(qThrText)
                val blockDurForNote = blockDurRef?.text?.toString()
                    ?.trim().orEmpty()
                val qNotes = mutableListOf<String>()
                if (curDownKbps != null && qThrKbps != null &&
                    qThrKbps > curDownKbps && (qdBytes ?: 0) > 0)
                    qNotes += "Warning: this throttle is higher than the current download limit, so firing would raise (widen) the limit, not lower it."
                if (timerActive || blocked || durText.isNotEmpty() ||
                    blockDurForNote.isNotEmpty())
                    qNotes += "A timer or block owns the rate, so quota firing/restore may be deferred until it ends."
                val qNote = qNotes.joinToString("\n")
                plans += when {
                    !hasMac || (qdText.isEmpty() && quText.isEmpty()) ->
                        ApplyPlan("Quota", skipStatus = "empty")
                    qdText.isEmpty() || quText.isEmpty() -> ApplyPlan(
                        "Quota", skipStatus = "failed",
                        reason = "Quota needs both amounts: fill both down and up (0 = unlimited), or clear both to leave it unchanged")
                    qdBytes == null || quBytes == null -> ApplyPlan(
                        "Quota", skipStatus = "failed",
                        reason = "Quota must be MB numbers (0 = unlimited)")
                    period == "monthly" && qCycleText.isEmpty() ->
                        ApplyPlan("Quota", skipStatus = "failed",
                            reason = "Cycle day cannot be empty for a monthly quota: enter 1 to 31")
                    period == "monthly" &&
                        (cycle == null || cycle !in 1..31) -> ApplyPlan(
                        "Quota", skipStatus = "failed",
                        reason = "Cycle day must be 1 to 31")
                    period == "custom" && qDaysText.isEmpty() ->
                        ApplyPlan("Quota", skipStatus = "failed",
                            reason = "Custom days cannot be empty: enter 1 to 60 days")
                    period == "custom" &&
                        (customDays == null || customDays !in 1..60) ->
                        ApplyPlan("Quota", skipStatus = "failed",
                            reason = "Custom period must be 1 to 60 days")
                    qThrText.isEmpty() && qdBytes > 0 -> ApplyPlan(
                        "Quota", skipStatus = "failed",
                        reason = "Throttle cannot be empty when a download quota is set: enter a rate like 256k")
                    qdBytes > 0 && qThrKbps == null -> ApplyPlan(
                        "Quota", skipStatus = "failed",
                        reason = "Rate must look like 512, 512k or 1.5M")
                    appDays != null && appConfVisible != null &&
                        conf == null &&
                        appConfVisible.periodDays == appDays &&
                        qdBytes == appConfVisible.downBytes &&
                        quBytes == appConfVisible.upBytes &&
                        (qThrKbps ?: 0) ==
                            appConfVisible.throttleKbps ->
                        ApplyPlan("Quota", note = qNote)
                    appDays != null -> ApplyPlan("Quota",
                        run = {
                            val e = if (conf != null) Engine.run(shell,
                                "quotas.sh", "clear $mac")
                                else ShellResult(0, "")
                            if (e.exitCode != 0) e else AppQuota.set(
                                this@MainActivity, shell, mac.lowercase(),
                                appDays, qdBytes, quBytes,
                                qThrKbps ?: 0, ip.takeIf { hasIp })
                        },
                        note = qNote,
                        verify = {
                            val now = AppQuota.get(this@MainActivity,
                                mac.lowercase())
                            if (now != null && !now.clearPending &&
                                now.periodDays == appDays &&
                                now.downBytes == qdBytes &&
                                now.upBytes == quBytes) null
                            else "saved app quota does not match the form yet"
                        })
                    appConfVisible == null && conf != null &&
                        conf.period == period &&
                        qdBytes == conf.downBytes &&
                        quBytes == conf.upBytes &&
                        (qThrKbps ?: 0) == conf.throttleKbps &&
                        (period != "monthly" || cycle == conf.cycle) ->
                        ApplyPlan("Quota", note = qNote)
                    else -> ApplyPlan("Quota",
                        run = {
                            val a = if (appConfVisible != null)
                                AppQuota.clear(this@MainActivity, shell,
                                    mac.lowercase(),
                                    ip.takeIf { hasIp })
                                else ShellResult(0, "")
                            if (a.exitCode != 0) a else Engine.run(shell,
                                "quotas.sh",
                                "set $mac $period $qdBytes $quBytes " +
                                    "throttle ${qThrText.ifEmpty { "256k" }} " +
                                    "${cycle ?: 1}")
                        },
                        note = qNote)
                }
                // Block state: only a filled duration acts (timed
                // block); empty leaves the block state unchanged.
                val blockDurText = blockDurRef?.text?.toString()?.trim()
                    .orEmpty()
                plans += when {
                    !hasIp || blockDurText.isEmpty() ->
                        ApplyPlan("Block / unblock", skipStatus = "empty")
                    !blockDurText.matches(Regex("[0-9]+[smhd]")) ->
                        ApplyPlan("Block / unblock", skipStatus = "failed",
                            reason = "Duration must look like 30m or 2h")
                    else -> ApplyPlan("Block / unblock",
                        run = { Engine.run(shell, "timers.sh",
                            "block $ip $blockDurText") })
                }
                applyAllUi("apply all $devKey", devicesOutput,
                    summaryView, devKey, plans)
            }
            applyAllBtn.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
            deviceCard.addView(applyAllBtn)
            deviceCard.addView(summaryView)

            devicesBox.addView(deviceCard)
        }
        lastDevicesCopyAll = allDeviceTexts.joinToString("\n\n")
        // Restore focus + cursor to the input that had them, if the
        // re-render rebuilt it.
        if (focusedTag != null) {
            fun find(v: View): EditText? {
                if (v is EditText && v.tag == focusedTag) return v
                if (v is ViewGroup) for (i in 0 until v.childCount)
                    find(v.getChildAt(i))?.let { return it }
                return null
            }
            find(devicesBox)?.let { input ->
                input.requestFocus()
                val sel = focusedSel.coerceIn(0, input.text.length)
                input.setSelection(sel)
            }
        }
    }

    private fun shizukuRead(target: TextView) {
        setBusy(true)
        io.execute {
          val result = try {
            val bound = ShizukuShell.bind(this)
            if (!bound) {
                ShellResult(-1, when (ShizukuShell.state(this)) {
                    ShizukuShell.State.NOT_INSTALLED ->
                        "Shizuku app is not installed. Monitor-only path unavailable."
                    ShizukuShell.State.NOT_RUNNING ->
                        "Shizuku service is not running — start it in the " +
                            "Shizuku app, then retry."
                    ShizukuShell.State.NOT_GRANTED ->
                        "Shizuku is running but not authorized — tap " +
                            "Request Shizuku first."
                    ShizukuShell.State.GRANTED ->
                        "Shizuku authorized but user service failed to bind." +
                            (ShizukuShell.lastError?.let { " Error: $it" } ?: "")
                })
            } else {
                val uid = ShizukuShell.uid()
                val tethering = ShizukuShell.exec(
                    "dumpsys tethering 2>/dev/null | grep -iE 'tether|softap' | head -20")
                val neigh = ShizukuShell.exec("ip neigh show 2>/dev/null | head -20")
                if (uid == 0) shizukuUid = 0
                ShellResult(0, "Shizuku uid=$uid " +
                    (if (uid == 0) "(root; full power, can write tc/iptables)"
                     else "(shell; cannot write tc/iptables)") + "\n" +
                    "-- tethering --\n${tethering.output}\n-- neighbours --\n${neigh.output}")
            }
          } catch (t: Throwable) {
            // Explicit error in UI instead of crashing the app.
            ShellResult(-1, "Shizuku monitor read failed: " +
                "${t.javaClass.simpleName}: ${t.message}")
          }
            setBusy(false)
            runOnUiThread { showOutput(target, "Shizuku monitor read", result) }
        }
    }

    private fun showOutput(target: TextView, label: String, result: ShellResult) {
        // Any list mentioning a named device (limits, portal,
        // analytics, quotas…) gets a name key under the raw lines;
        // the raw output itself stays verbatim above it.
        val lower = result.output.lowercase()
        val named = Features.allDeviceNames(prefs())
            .filter { (mac, _) -> lower.contains(mac) }
        val nameKey = if (named.isEmpty()) "" else
            "\n" + tr("Device names in this output:") + " " +
                named.entries.joinToString(", ") { "${it.value} = ${it.key}" }
        val rendered = "\$ $label  [exit=${result.exitCode}" +
            (if (result.timedOut) ", timed out — state unknown" else "") + "]\n" +
            result.output.ifEmpty { "(no output)" } + nameKey
        if (label == "doctor") {
            val m = Regex("Result:\\s*(\\d+) failure\\(s\\),\\s*(\\d+) warning")
                .find(result.output)
            doctorFails = m?.groupValues?.get(1)?.toIntOrNull()
                ?: result.output.lineSequence().count { it.startsWith("FAIL ") }
            doctorWarns = m?.groupValues?.get(2)?.toIntOrNull()
                ?: result.output.lineSequence().count { it.startsWith("WARN ") }
        }
        if (label.contains("quotas")) {
            quotaWarning = result.output.contains("exhausted", ignoreCase = true) ||
                Regex("(9\\d|100)\\s*%").containsMatchIn(result.output)
        }
        if (target.text.toString() == rendered) { updateNotices(); return }
        target.text = rendered
        setPlain(target, label, result)
        updateNotices()
    }
}
