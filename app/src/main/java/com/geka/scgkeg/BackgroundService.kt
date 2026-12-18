package com.geka.scgkeg

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import java.util.concurrent.Executors

/**
 * Foreground service that keeps SCGKEG visibly running in the background
 * while the engine supervisor is on: persistent notification with live
 * state and a Stop action, survives swiping the app away. The supervisor
 * itself is a detached root shell process; this service is the Android
 * side that stops the OEM from treating the app as dead and gives the
 * user an always-available stop. A partial wake lock is held only while
 * this service runs, so the supervisor heartbeat is not starved by Doze.
 * Honest limit: some OEMs/KernelSU setups can still kill background work;
 * the notification disappearing is the visible sign.
 *
 * Audit v0.3.14 fixes living here:
 *  - H3/H5: a periodic portal health tick + upload-trial reconcile
 *    runs from this service every ~30 s, independent of whether the
 *    supervisor process is alive or wanted, and once at boot/start
 *    (stale trial / portal gate reconciliation). Entrypoints are the
 *    defensive best-effort calls in Engine (upload_methods.sh
 *    reconcile, portal.sh health-tick; absent = reported no-op).
 *  - M23/M24(service): notification Stop and stopWith() are verified
 *    stops. Desired-on is cleared and the service stops itself ONLY
 *    after a live probe confirms no service.sh process remains; any
 *    failure keeps the notification with a sticky error state and
 *    leaves desired untouched.
 *  - M26(service): a stop request arms Engine's stop gate and
 *    suppresses this service's watcher/health loop while it runs, so
 *    an in-flight reactivation cannot resurrect the supervisor
 *    behind the stop.
 *  - L11 note: the notification Stop action works while the app's
 *    privacy lock is locked. That is deliberate and narrow: it only
 *    stops the supervisor (verified, as above); it does not unlock
 *    the app, show any data, or change any setting. Anyone holding
 *    the unlocked phone could stop the supervisor from the app
 *    anyway; the lock protects the app's screens, not this stop.
 *  - L13/L14: the notification text comes from a live pid/heartbeat
 *    probe (Engine.supervisorProbe), never from assumption or cached
 *    prefs; start() failures are returned and recorded, not swallowed.
 */
class BackgroundService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null
    private val io = Executors.newSingleThreadExecutor { r ->
        Thread(r, "scgkeg-bg").apply { isDaemon = true }
    }
    /** Reused so periodic probes share one su session. */
    private val rootShell = RootShell()

    /** True while a verified stop is in flight: the periodic loop
     *  must not reactivate, tick health, or overwrite the notice. */
    @Volatile private var stopInProgress = false

    // Notice state: a message that outranks the periodic live-status
    // text. Sticky (until = Long.MAX_VALUE) for failures the user
    // must act on; timed for successes/info. [noticeKind] lets the
    // health tick clear exactly its own notice on recovery.
    @Volatile private var noticeText: String? = null
    @Volatile private var noticeUntilMs = 0L
    @Volatile private var noticeKind = ""

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running = true
        lastStartError = null
        getSharedPreferences("scgkeg", MODE_PRIVATE).edit()
            .remove("bg_service_start_error").apply()
        val pm = getSystemService(PowerManager::class.java)
        wakeLock = pm?.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK, "scgkeg:supervisor"
        )?.apply { setReferenceCounted(false); acquire() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                // Foreground first (also covers a stop intent that
                // cold-started the service), then the verified stop.
                startForegroundCompat(notification(tr("Stopping supervisor…")))
                io.execute { verifiedNotificationStop() }
                return START_STICKY
            }
            ACTION_BOOT_RESTORE -> {
                val prefs = getSharedPreferences("scgkeg", MODE_PRIVATE)
                val restoring = Features.supervisorWanted(prefs) &&
                    Features.autoBoot(prefs)
                startForegroundCompat(notification(tr(
                    if (restoring) "Restoring the supervisor after reboot…"
                    else "Checking for leftover trial/portal state after reboot…")))
                io.execute { bootRestore() }
                return START_STICKY
            }
            else -> {
                // Never claim "running" before the first live probe.
                startForegroundCompat(notification(
                    tr("Checking supervisor state…")))
                startPeriodicLoop()
                return START_STICKY
            }
        }
    }

    /**
     * M23: notification Stop is a verified stop. Only a probe-confirmed
     * dead supervisor clears desired-on and stops this service; any
     * failure (no root, process survives TERM+KILL, timeout) keeps the
     * notification with a sticky error and leaves desired untouched,
     * so the state the user sees is the state that exists.
     */
    private fun verifiedNotificationStop() {
        stopInProgress = true
        val r = stopSupervisorNow(this)
        if (r.exitCode == 0 && r.output.contains("stop=verified")) {
            getSharedPreferences("scgkeg", MODE_PRIVATE).edit()
                .putBoolean("supervisor_was_running", false)
                .putBoolean("supervisor_desired", false).apply()
            stopInProgress = false
            stopSelf()
        } else {
            stopInProgress = false
            showNotice(tr(
                "⚠️ Stop failed — the supervisor may still be running. " +
                    "Open the app."), sticky = true, kind = "stop")
            startPeriodicLoop()
        }
    }

    /**
     * After reboot (H3/H5): reconcile stale upload-trial / portal
     * state FIRST and regardless of whether the supervisor is wanted
     * (a reboot during an upload trial leaves the persistent
     * tether_offload_disabled setting behind even when the supervisor
     * stays off), then restore the supervisor only if it was wanted
     * and auto-boot is on. Reconcile-only boots stop the service
     * again unless the cleanup failed, which stays visible. Root is
     * probed only when a previous privileged state exists, so a
     * never-rooted install gets no su prompt at boot.
     */
    private fun bootRestore() {
        val prefs = getSharedPreferences("scgkeg", MODE_PRIVATE)
        val wanted = Features.supervisorWanted(prefs)
        val restore = wanted && Features.autoBoot(prefs)
        val mayProbeRoot = restore ||
            prefs.getBoolean("root_ok", false) ||
            prefs.getBoolean("engine_ready", false) ||
            prefs.getInt("shizuku_uid", -1) == 0
        if (!mayProbeRoot) { stopSelf(); return }
        val shell = privilegedShell()
        if (shell == null) {
            if (restore) {
                // Keep the service (and its notification) alive so the
                // failure is actually seen; Stop dismisses it.
                showNotice(tr(
                    "⚠️ Auto-reactivation failed (root/engine). Open the app."),
                    sticky = true, kind = "boot")
                startPeriodicLoop()
            } else {
                // Nothing wanted and no root to reconcile with: do
                // not nag every boot; the next app open re-checks.
                stopSelf()
            }
            return
        }
        val rec = Engine.reconcileStaleState(shell)
        prefs.edit()
            .putString("last_boot_reconcile",
                "${System.currentTimeMillis()}\n${rec.output}")
            .apply()
        if (restore) {
            val (ok, msg) = Features.reactivate(this, shell)
            val text = if (rec.exitCode == 0) tr(msg)
                else tr(msg) + "\n" + tr(
                    "⚠️ Leftover trial/portal cleanup after reboot failed. Open the app.")
            showNotice(text, sticky = !ok || rec.exitCode != 0, kind = "boot")
            startPeriodicLoop()
        } else if (rec.exitCode != 0) {
            showNotice(tr(
                "⚠️ Leftover trial/portal cleanup after reboot failed. Open the app."),
                sticky = true, kind = "boot")
            startPeriodicLoop()
        } else {
            // Reconcile-only boot, nothing left behind, supervisor
            // not wanted: no lingering notification.
            stopSelf()
        }
    }

    /** Root shell, or Shizuku-as-root; null when neither is available. */
    private fun privilegedShell(): Shell? {
        if (rootShell.probe()) return rootShell
        if (ShizukuShell.probeUid(this) == 0) return ShizukuShell.rootShell
        return null
    }

    /**
     * Periodic loop while this service is alive (app may be closed):
     *  - hotspot-restart watcher (6 s /sys poll, as before),
     *  - app-quota evaluation (~60 s, as before),
     *  - H5/H3 health+reconcile tick (~30 s): portal health-tick and
     *    upload-trial reconcile, independent of the supervisor being
     *    alive or wanted, so fail-open and trial auto-revert do not
     *    depend on one unmonitored process,
     *  - live notification refresh from a pid/heartbeat probe.
     * Everything is suppressed while a verified stop is in flight.
     */
    @Volatile private var watcherOn = false
    @Volatile private var lastQuotaEvalAt = 0L
    @Volatile private var lastHealthTickAt = 0L
    private fun startPeriodicLoop() {
        if (watcherOn) return
        watcherOn = true
        Thread {
            var lastUp: Boolean? = null
            while (watcherOn) {
                try {
                    if (!stopInProgress) {
                        lastUp = hotspotWatchStep(lastUp)
                        quotaStep()
                        healthTickStep()
                    }
                } catch (_: Exception) { /* next cycle retries */ }
                try { Thread.sleep(6000) } catch (_: Exception) { break }
            }
        }.apply { isDaemon = true; name = "scgkeg-periodic" }.start()
    }

    /**
     * Hotspot-restart watcher step: cheap /sys/class/net poll for a
     * hotspot interface (wlan1+, ap, swlan) going down -> up. On the
     * transition, if the toggle is on and the supervisor is wanted
     * on, reactivate with the saved restore mode and say what
     * happened in the notification. The first observation never
     * triggers. Returns the new lastUp state.
     */
    private fun hotspotWatchStep(lastUp: Boolean?): Boolean? {
        val prefs = getSharedPreferences("scgkeg", MODE_PRIVATE)
        if (!Features.autoHotspot(prefs) ||
            !Features.supervisorWanted(prefs)) {
            // Disabled/unwanted period must not arm a spurious
            // down->up on re-enable.
            return null
        }
        // AP interfaces often report operstate "unknown" while up;
        // count unknown as up only with an IPv4 address assigned.
        val r = rootShell.exec(
            "for d in /sys/class/net/wlan[1-9] /sys/class/net/ap[0-9] " +
                "/sys/class/net/swlan[0-9]; do [ -e \$d ] || continue; " +
                "s=\$(cat \$d/operstate 2>/dev/null); n=\${d##*/}; " +
                "if [ \"\$s\" = up ]; then echo up; " +
                "elif [ \"\$s\" = unknown ] && " +
                "/system/bin/ip -o -4 addr show dev \$n 2>/dev/null | " +
                "grep -q ' inet '; then echo up; else echo down; fi; done",
            timeoutSec = 10)
        val up = r.output.lineSequence().any { it.trim() == "up" }
        if (lastUp == false && up) {
            val priv = privilegedShell()
            if (priv != null) {
                val (ok, msg) = Features.reactivate(this, priv)
                showNotice(tr(msg), sticky = !ok, kind = "reactivate")
            } else {
                showNotice(tr(
                    "⚠️ Auto-reactivation failed (root/engine). Open the app."),
                    sticky = true, kind = "reactivate")
            }
        }
        return up
    }

    /** App-enforced quotas (two-months/custom/global): evaluate
     *  about once a minute while this service lives; the UI states
     *  this dependency plainly. */
    private fun quotaStep() {
        if (System.currentTimeMillis() - lastQuotaEvalAt <= 60_000 ||
            AppQuota.all(this).isEmpty()) return
        lastQuotaEvalAt = System.currentTimeMillis()
        val priv = privilegedShell() ?: return
        val log = AppQuota.evaluateAll(this, priv)
        if (log.contains("exceeded") || log.contains("lifted"))
            showNotice(
                log.lineSequence().lastOrNull { it.isNotBlank() }
                    ?: tr("Checking supervisor state…"),
                sticky = false, kind = "quota")
    }

    /**
     * H5/H3 tick (~30 s, first run immediately = start
     * reconciliation): portal health + upload reconcile independent
     * of the supervisor, then a live-probe notification refresh.
     * A failing health/reconcile call is shown (and kept while it
     * keeps failing); recovery clears exactly that notice.
     */
    private fun healthTickStep() {
        val now = System.currentTimeMillis()
        if (now - lastHealthTickAt < 30_000) return
        lastHealthTickAt = now
        val shell = privilegedShell()
        if (shell == null) {
            refreshStatusNotification(null)
            return
        }
        val portal = Engine.portalHealthTick(shell)
        val upload = Engine.reconcileUploadTrial(shell)
        val failed = portal.exitCode != 0 || upload.exitCode != 0
        if (failed) {
            showNotice(tr(
                "⚠️ Portal/upload safety check failed — open the app."),
                sticky = false, kind = "health")
        } else if (noticeKind == "health") {
            noticeText = null; noticeUntilMs = 0L; noticeKind = ""
        }
        refreshStatusNotification(Engine.supervisorProbe(shell))
    }

    /** Live-status notification text from a real probe (L13/L14). */
    private fun statusText(probe: Engine.SupervisorProbe?): String {
        if (probe == null) return tr(
            "⚠️ Cannot check the supervisor (no root). Open the app.")
        val age = probe.heartbeatAgeSec
        return when {
            probe.alive && probe.heartbeatFresh ->
                tr("Supervisor is running and watching hotspot limits. Tap Stop to stop it.") +
                    " (pid=${probe.pid}, heartbeat ${age ?: "?"}s ago)"
            probe.alive -> tr(
                "⚠️ Supervisor process is alive but its heartbeat is stale — it may be hung. Open the app.") +
                    " (pid=${probe.pid}, heartbeat ${age ?: "?"}s ago, " +
                    "window ${probe.freshnessWindowSec}s)"
            else -> tr(
                "⚠️ Supervisor is not running. Open the app to start it, or tap Stop to dismiss.")
        }
    }

    private fun refreshStatusNotification(probe: Engine.SupervisorProbe?) {
        if (System.currentTimeMillis() < noticeUntilMs) return
        updateNotification(statusText(probe))
    }

    private fun showNotice(text: String, sticky: Boolean, kind: String) {
        noticeText = text
        noticeKind = kind
        noticeUntilMs = if (sticky) Long.MAX_VALUE
            else System.currentTimeMillis() + 5 * 60_000
        updateNotification(text)
    }

    /** Saved UI language; English default on fresh install. */
    private fun lang(): String {
        val prefs = getSharedPreferences("scgkeg", MODE_PRIVATE)
        return prefs.getString("lang", null)
            ?: if (prefs.contains("plain_ar"))
                if (prefs.getBoolean("plain_ar", true)) "ar-EG" else "en"
            else if (listOf("root_ok", "engine_ready", "shizuku_uid",
                    "supervisor_was_running", "supervisor_desired")
                    .any { prefs.contains(it) }) "ar-EG"
            else "en"
    }

    private fun tr(en: String): String = I18n.tr(en, lang())

    private fun startForegroundCompat(n: Notification) {
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, n)
        }
    }

    private fun updateNotification(text: String) {
        val nm = getSystemService(NotificationManager::class.java)
        nm?.notify(NOTIF_ID, notification(text))
    }

    private fun notification(text: String): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm?.getNotificationChannel(CHANNEL) == null) {
            nm?.createNotificationChannel(NotificationChannel(
                CHANNEL, "SCGKEG supervisor", NotificationManager.IMPORTANCE_LOW
            ).apply { description = tr("SCGKEG supervisor state and Stop") })
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        // L11: this Stop action intentionally works while the app
        // privacy lock is locked; it only stops the supervisor
        // (verified) and exposes/changes nothing else.
        val stop = PendingIntent.getService(
            this, 1, Intent(this, BackgroundService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("SCGKEG")
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(
                null, tr("Stop supervisor"), stop).build())
            .build()
    }

    override fun onDestroy() {
        watcherOn = false
        running = false
        try { if (wakeLock?.isHeld == true) wakeLock?.release() } catch (_: Exception) {}
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "scgkeg_supervisor"
        private const val NOTIF_ID = 4201
        const val ACTION_STOP = "com.geka.scgkeg.STOP_SUPERVISOR"
        const val ACTION_BOOT_RESTORE = "com.geka.scgkeg.BOOT_RESTORE"

        @Volatile var running: Boolean = false
            private set

        /** Last start() failure, for the UI to surface (L13);
         *  null after a successful start/onCreate. Also persisted
         *  as pref "bg_service_start_error" so it survives the
         *  process and can be shown on next open (L14). */
        @Volatile var lastStartError: String? = null
            private set

        /**
         * Starts the foreground service. Returns false and records
         * the real error (never swallowed) when Android refuses —
         * e.g. background FGS restrictions. A true return means the
         * start request was accepted; [running] confirms onCreate.
         */
        fun start(context: Context): Boolean {
            return try {
                context.startForegroundService(
                    Intent(context, BackgroundService::class.java))
                lastStartError = null
                true
            } catch (e: Exception) {
                lastStartError = "${e.javaClass.simpleName}: ${e.message}"
                try {
                    context.getSharedPreferences("scgkeg", Context.MODE_PRIVATE)
                        .edit()
                        .putString("bg_service_start_error", lastStartError)
                        .apply()
                } catch (_: Exception) { /* error already in memory */ }
                false
            }
        }

        /**
         * Dismisses the foreground service/notification ONLY. This
         * does not stop the supervisor: callers must run a verified
         * stop (stopWith/stopSupervisorNow, exit 0 + stop=verified)
         * first and call this only on success (M23/M24).
         */
        fun stop(context: Context): Boolean {
            return try {
                context.stopService(Intent(context, BackgroundService::class.java))
            } catch (_: Exception) { false }
        }

        /**
         * Blocking; background thread. Verified supervisor stop via
         * root or Shizuku-as-root. Without privilege the stop is a
         * reported failure (state unverified), never a claim.
         */
        fun stopSupervisorNow(context: Context): ShellResult {
            // Record the stop intent even without root, so a
            // concurrent reactivation cannot start behind it (M26).
            Engine.noteStopRequested()
            val root = RootShell()
            if (!root.probe()) {
                if (ShizukuShell.probeUid(context) == 0) {
                    return stopWith(ShizukuShell.rootShell)
                }
                return ShellResult(-1,
                    "stop=failed\nreason=no root available to stop " +
                        "supervisor; supervisor state unverified")
            }
            return stopWith(root)
        }

        /**
         * Verified stop (M23/M24 service half): touch the stop file,
         * TERM the identity-checked supervisor pid, poll a live
         * probe for up to ~10 s (cleanup takes the portal gate down
         * fail-open, which can take seconds), escalate to KILL
         * (identity re-checked) and poll again. Exit 0 with
         * "stop=verified" ONLY when the probe confirms no live
         * service.sh remains; otherwise exit 1 with "stop=failed"
         * and the real pid/state. A stale/reused pid is never
         * signalled. [noteStopGate] is false only for restart-stops
         * (e.g. import) that immediately start again on purpose.
         * Blocking; background thread.
         */
        fun stopWith(shell: Shell, noteStopGate: Boolean = true): ShellResult {
            if (noteStopGate) Engine.noteStopRequested()
            val run = "${Engine.STATE_DIR}/run"
            val log = StringBuilder()
            val term = shell.exec(
                "mkdir -p $run; touch $run/stop; " +
                    "pid=\$(cat $run/service.pid 2>/dev/null); echo pid=\$pid; " +
                    "if [ -n \"\$pid\" ] && kill -0 \$pid 2>/dev/null && " +
                    "tr '\\0' ' ' < /proc/\$pid/cmdline 2>/dev/null | " +
                    "grep -qF \"${Engine.ENGINE_DIR}/service.sh\"; " +
                    "then kill -TERM \$pid 2>/dev/null; echo term=sent; " +
                    "else echo term=not-running; fi",
                timeoutSec = 15)
            log.append(term.output.trim()).append("\n")
            if (term.timedOut) log.append("term=timed-out\n")
            var method = if (term.output.contains("term=sent")) "term"
                else "already-stopped"
            var probe = Engine.supervisorProbe(shell)
            // Wall-clock deadlines: a hanging probe exec must not
            // stretch the stop beyond its stated bound.
            val termDeadline = System.currentTimeMillis() + 10_000
            while (probe.alive && System.currentTimeMillis() < termDeadline) {
                Thread.sleep(500)
                probe = Engine.supervisorProbe(shell)
            }
            if (probe.alive) {
                val kill = shell.exec(
                    "pid=\$(cat $run/service.pid 2>/dev/null); echo pid=\$pid; " +
                        "if [ -n \"\$pid\" ] && kill -0 \$pid 2>/dev/null && " +
                        "tr '\\0' ' ' < /proc/\$pid/cmdline 2>/dev/null | " +
                        "grep -qF \"${Engine.ENGINE_DIR}/service.sh\"; " +
                        "then kill -KILL \$pid 2>/dev/null; echo kill=sent; " +
                        "else echo kill=not-running; fi",
                    timeoutSec = 15)
                log.append(kill.output.trim()).append("\n")
                if (kill.output.contains("kill=sent")) method = "kill"
                val killDeadline = System.currentTimeMillis() + 3_000
                while (probe.alive &&
                    System.currentTimeMillis() < killDeadline) {
                    Thread.sleep(500)
                    probe = Engine.supervisorProbe(shell)
                }
            }
            log.append(probe.raw.trim()).append("\n")
            return if (!probe.alive) {
                // Verified dead: clear stale pid/heartbeat/lock left
                // by a KILL (trap cleanup never ran) so no surface
                // can misread them as alive. The stop file stays as
                // a tombstone until the next start's prep removes it.
                shell.exec(
                    "pid=\$(cat $run/service.pid 2>/dev/null); " +
                        "if [ -z \"\$pid\" ] || ! kill -0 \$pid 2>/dev/null || " +
                        "! tr '\\0' ' ' < /proc/\$pid/cmdline 2>/dev/null | " +
                        "grep -qF \"${Engine.ENGINE_DIR}/service.sh\"; " +
                        "then rm -rf $run/service.lock; " +
                        "rm -f $run/service.pid $run/service.heartbeat; fi; " +
                        "echo stale-state-cleared",
                    timeoutSec = 15)
                ShellResult(0,
                    "stop=verified\nmethod=$method\n" +
                        "supervisor=not-running\n" + log.toString().trim())
            } else {
                ShellResult(1,
                    "stop=failed\nmethod=$method\n" +
                        "supervisor=alive\npid=${probe.pid}\n" +
                        "reason=supervisor still running after TERM+KILL; " +
                        "desired-on left unchanged\n" + log.toString().trim())
            }
        }
    }
}

/**
 * After reboot: reconcile stale upload-trial / portal state, and if
 * auto-activate is on and the supervisor was wanted on, restore it
 * (previous or fresh per About choice). The service itself re-probes
 * root + engine and only probes root at all when a previous
 * privileged state exists. Some OEMs block this; then the app simply
 * opens to the last known state and says the supervisor is stopped —
 * no false claim. A start failure is recorded for the next open.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return
        val prefs = context.getSharedPreferences("scgkeg", Context.MODE_PRIVATE)
        // Only engage when the app has ever held privilege or a
        // supervisor state: otherwise there is nothing to reconcile
        // or restore and no notification should flash at boot.
        val engaged = listOf("root_ok", "engine_ready", "shizuku_uid",
            "supervisor_desired", "supervisor_was_running")
            .any { prefs.contains(it) }
        if (!engaged) return
        try {
            context.startForegroundService(
                Intent(context, BackgroundService::class.java)
                    .setAction(BackgroundService.ACTION_BOOT_RESTORE))
        } catch (e: Exception) {
            try {
                prefs.edit().putString("bg_service_start_error",
                    "boot: ${e.javaClass.simpleName}: ${e.message}").apply()
            } catch (_: Exception) { /* honest stopped state on next open */ }
        }
    }
}
