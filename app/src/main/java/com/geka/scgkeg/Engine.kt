package com.geka.scgkeg

import android.content.Context
import java.io.File

/**
 * The SCGKEG shell engine, forked from the KernelSU module at commit
 * b7d685a, with the portal files from PR #54 (c8ea12e) plus the
 * documented app adaptations (see ADAPTATIONS.md), shipped as APK
 * assets. App-side scripts (upload-method trials, hotspot config
 * read) ship separately under assets/app-scripts and install to a
 * sibling directory, so the engine tree stays exactly what
 * ADAPTATIONS.md says it is. On first root use it is extracted to
 * the app-private files dir, then installed by root to
 * /data/adb/scgkeg-app/engine with its own state dir
 * /data/adb/scgkeg-app/state. It never reads or writes the module's
 * /data/adb/ksu/scgkeg state: the app and the module are independent.
 *
 * Adaptation is by environment only (the engine already honours these):
 * SCGKEG_ROOT, SCGKEG_STATE_DIR and friends. Shaping logic is untouched.
 * See ADAPTATIONS.md.
 */
object Engine {
    const val INSTALL_DIR = "/data/adb/scgkeg-app"
    const val ENGINE_DIR = "$INSTALL_DIR/engine"
    const val APP_SCRIPTS_DIR = "$INSTALL_DIR/app-scripts"
    const val STATE_DIR = "$INSTALL_DIR/state"
    // Names the exact composition so an older install is refreshed:
    // module main b7d685a + portal PR #54 c8ea12e + app enforce switch.
    const val ENGINE_VERSION = "b7d685a+pr54-c8ea12e+enforce1+audit0315"
    const val APP_SCRIPTS_VERSION = "v0.3.15-1"

    private const val ENV =
        "SCGKEG_ROOT=$ENGINE_DIR SCGKEG_STATE_DIR=$STATE_DIR " +
            "SCGKEG_CONFIG_DIR=$STATE_DIR/config SCGKEG_DATA_DIR=$STATE_DIR/data " +
            "SCGKEG_RUN_DIR=$STATE_DIR/run SCGKEG_LOG_DIR=$STATE_DIR/log"

    /** Files that must exist after extraction for the install to be sane. */
    private val SENTINELS = listOf(
        "module.prop", "service.sh", "scripts/common.sh", "scripts/portal.sh",
        "webroot-portal/cgi-bin/register", "webroot-portal/cgi-bin/ping"
    )

    /**
     * Extracts assets/engine to filesDir/engine (app-private, no root) and
     * verifies the result. Throws IllegalStateException naming the exact
     * missing/empty file instead of letting install fail opaquely later.
     */
    fun extractAssets(context: Context): File {
        val dest = File(context.filesDir, "engine")
        val stamp = File(dest, ".version")
        if (stamp.exists() && stamp.readText().trim() == ENGINE_VERSION &&
            SENTINELS.all { File(dest, it).let { f -> f.isFile && f.length() > 0 } }
        ) {
            extractAppScripts(context)
            return dest
        }
        dest.deleteRecursively()
        copyAssetDir(context, "engine", dest)
        val missing = SENTINELS.filter {
            val f = File(dest, it); !f.isFile || f.length() == 0L
        }
        check(missing.isEmpty()) {
            "engine asset extraction incomplete, missing/empty: ${missing.joinToString(", ")}"
        }
        stamp.writeText(ENGINE_VERSION)
        extractAppScripts(context)
        return dest
    }

    /** App-side scripts, extracted beside the engine with their own
     *  version stamp (assets/app-scripts -> filesDir/app-scripts). */
    fun extractAppScripts(context: Context): File {
        val dest = File(context.filesDir, "app-scripts")
        val stamp = File(dest, ".version")
        val needed = listOf("upload_methods.sh", "hotspot_config.sh")
        if (stamp.exists() && stamp.readText().trim() == APP_SCRIPTS_VERSION &&
            needed.all { File(dest, it).let { f -> f.isFile && f.length() > 0 } }
        ) return dest
        dest.deleteRecursively()
        copyAssetDir(context, "app-scripts", dest)
        val missing = needed.filter {
            val f = File(dest, it); !f.isFile || f.length() == 0L
        }
        check(missing.isEmpty()) {
            "app-scripts extraction incomplete, missing/empty: ${missing.joinToString(", ")}"
        }
        stamp.writeText(APP_SCRIPTS_VERSION)
        return dest
    }

    private fun copyAssetDir(context: Context, assetPath: String, dest: File) {
        val children = context.assets.list(assetPath) ?: return
        if (children.isEmpty()) {
            dest.parentFile?.mkdirs()
            context.assets.open(assetPath).use { input ->
                dest.outputStream().use { input.copyTo(it) }
            }
            return
        }
        dest.mkdirs()
        for (child in children) copyAssetDir(context, "$assetPath/$child", File(dest, child))
    }

    /**
     * Installs the extracted engine to [ENGINE_DIR] via root, step by step.
     * Every step is its own single-line command (no line continuations: a
     * flattened `\<newline>` becomes an escaped space operand and breaks
     * chmod — that was the v0.2.0 "Engine install failed" bug), each step's
     * exit code and output are logged, and the first failure stops the
     * install with the step name and the shell's own error text, never a
     * bare "failed". Idempotent; safe to call on every app start.
     */
    fun install(root: Shell, extracted: File): ShellResult {
        val src = extracted.absolutePath
        val appSrc = File(extracted.parentFile, "app-scripts").absolutePath
        val steps = listOf(
            "mkdir install dirs" to
                "mkdir -p $ENGINE_DIR $APP_SCRIPTS_DIR $STATE_DIR $STATE_DIR/config $STATE_DIR/data $STATE_DIR/run $STATE_DIR/log",
            "copy engine files" to "cp -r $src/. $ENGINE_DIR/",
            "copy app scripts" to "cp -r $appSrc/. $APP_SCRIPTS_DIR/",
            "chmod app scripts" to "chmod 0755 $APP_SCRIPTS_DIR/*.sh",
            "syntax check upload_methods.sh" to
                "/system/bin/sh -n $APP_SCRIPTS_DIR/upload_methods.sh",
            "syntax check hotspot_config.sh" to
                "/system/bin/sh -n $APP_SCRIPTS_DIR/hotspot_config.sh",
            "write app-scripts stamp" to
                "printf %s $APP_SCRIPTS_VERSION > $APP_SCRIPTS_DIR/.scgkeg-app-scripts-version",
            "chmod scripts + cgi" to
                "chmod 0755 $ENGINE_DIR/service.sh $ENGINE_DIR/scripts/*.sh " +
                "$ENGINE_DIR/webroot-portal/cgi-bin/register $ENGINE_DIR/webroot-portal/cgi-bin/ping",
            "verify module.prop" to "test -s $ENGINE_DIR/module.prop",
            "verify scripts executable" to
                "test -x $ENGINE_DIR/service.sh && test -x $ENGINE_DIR/scripts/common.sh && " +
                "test -x $ENGINE_DIR/webroot-portal/cgi-bin/register && " +
                "test -x $ENGINE_DIR/webroot-portal/cgi-bin/ping",
            "syntax check service.sh" to "/system/bin/sh -n $ENGINE_DIR/service.sh",
            "syntax check common.sh" to "/system/bin/sh -n $ENGINE_DIR/scripts/common.sh",
            "count installed scripts" to "ls $ENGINE_DIR/scripts/*.sh | wc -l",
            "write version stamp" to
                "printf %s $ENGINE_VERSION > $ENGINE_DIR/.scgkeg-engine-version"
        )
        val log = StringBuilder()
        for ((name, cmd) in steps) {
            val r = root.exec(cmd, timeoutSec = 30)
            log.append("[${if (r.exitCode == 0) "ok" else "FAIL"}] $name (exit=${r.exitCode})")
            if (r.output.isNotBlank()) log.append("\n").append(r.output.trim())
            log.append("\n")
            if (r.exitCode != 0) {
                return ShellResult(
                    r.exitCode,
                    "install failed at step \"$name\":\n$log".trimEnd(),
                    r.timedOut
                )
            }
        }
        log.append("ENGINE-OK")
        return ShellResult(0, log.toString())
    }

    enum class InstallState { CURRENT, OUTDATED, MISSING }

    /**
     * Checks the installed engine without reinstalling: sentinels present
     * and executable, plus the version stamp written by [install]. An
     * install from before the stamp existed (sentinels fine, no stamp)
     * reads OUTDATED so it is refreshed once, automatically, then reads
     * CURRENT on every later open. Blocking; background thread.
     */
    fun checkInstalled(root: Shell): InstallState {
        val r = root.exec(
            "test -s $ENGINE_DIR/module.prop && test -x $ENGINE_DIR/service.sh && " +
                "test -x $ENGINE_DIR/scripts/common.sh && " +
                "test -x $ENGINE_DIR/scripts/portal.sh && " +
                "test -x $ENGINE_DIR/webroot-portal/cgi-bin/register && " +
                "test -x $ENGINE_DIR/webroot-portal/cgi-bin/ping && " +
                "test -x $APP_SCRIPTS_DIR/upload_methods.sh && " +
                "test -x $APP_SCRIPTS_DIR/hotspot_config.sh; echo sentinels=\$?; " +
                "echo stamp=\$(cat $ENGINE_DIR/.scgkeg-engine-version 2>/dev/null); " +
                "echo appstamp=\$(cat $APP_SCRIPTS_DIR/.scgkeg-app-scripts-version 2>/dev/null)",
            timeoutSec = 20)
        if (r.timedOut || !r.output.contains("sentinels=0")) return InstallState.MISSING
        val stamp = r.output.lineSequence()
            .firstOrNull { it.startsWith("stamp=") }
            ?.substringAfter('=')?.trim().orEmpty()
        val appStamp = r.output.lineSequence()
            .firstOrNull { it.startsWith("appstamp=") }
            ?.substringAfter('=')?.trim().orEmpty()
        return if (stamp == ENGINE_VERSION &&
            appStamp == APP_SCRIPTS_VERSION) InstallState.CURRENT
        else InstallState.OUTDATED
    }

    /** Runs one app-side script (assets/app-scripts) as root with
     *  the same state environment as the engine. */
    fun runAppScript(root: Shell, script: String, args: String = "",
                     timeoutSec: Long = 60): ShellResult {
        require(script.matches(Regex("[a-z_]+\\.sh"))) { "bad script name" }
        require(!args.contains(Regex("[;|&`$\\\\\n]"))) { "bad args" }
        return root.exec(
            "$ENV SCGKEG_APP_SCRIPTS_DIR=$APP_SCRIPTS_DIR " +
                "/system/bin/sh $APP_SCRIPTS_DIR/$script $args", timeoutSec)
    }

    /** Runs one engine script as root with the app state environment. */
    fun run(root: Shell, script: String, args: String = "", timeoutSec: Long = 60): ShellResult {
        require(script.matches(Regex("[a-z_]+\\.sh"))) { "bad script name" }
        require(!args.contains(Regex("[;|&`$\\\\\n]"))) { "bad args" }
        return root.exec("$ENV /system/bin/sh $ENGINE_DIR/scripts/$script $args", timeoutSec)
    }

    /**
     * One batched live snapshot: a single shell exec runs every read the
     * live UI needs, sections separated by @@SCGKEG:<name>@@ markers, so
     * a 3-second poll costs one root round-trip instead of eight.
     * Core sections always run (device refresh, hotspot iface/gateway,
     * QoS, portal state/method, device list, supervisor pid). Secondary
     * sections run only when named in [secondary] (the visible tab, plus
     * a periodic full sweep): timers, quotas, capabilities, analytics,
     * log, settings, portalmode. Fixed command strings only; nothing
     * user-typed reaches this command.
     */
    fun liveSnapshot(shell: Shell, secondary: Set<String>): ShellResult {
        val s = "$ENGINE_DIR/scripts"
        val cmd = StringBuilder()
        cmd.append("export ").append(ENV).append("; ")
        cmd.append("sec() { echo \"@@SCGKEG:\$1@@\"; shift; \"\$@\" 2>&1; }; ")
        cmd.append("sec refresh sh -c '/system/bin/sh $s/device_manager.sh refresh >/dev/null 2>&1'; ")
        cmd.append("sec iface /system/bin/sh $s/hotspot.sh detect; ")
        cmd.append("sec gateway /system/bin/sh $s/hotspot.sh gateway; ")
        cmd.append("sec qos /system/bin/sh $s/qos_engine.sh status; ")
        cmd.append("sec portal /system/bin/sh $s/portal.sh status; ")
        cmd.append("sec method /system/bin/sh $s/portal.sh method; ")
        cmd.append("sec devices /system/bin/sh $s/device_manager.sh list; ")
        // Per-device quota state (period/usage/action) and upload
        // policy rows, so device-card section headers can show the
        // current values without extra round-trips.
        cmd.append("sec devquota /system/bin/sh $s/quotas.sh status; ")
        cmd.append("sec devup sh -c 'cat $STATE_DIR/data/qos.devices.up 2>/dev/null'; ")
        cmd.append("sec devquotaconf /system/bin/sh $s/quotas.sh list; ")
        cmd.append("sec devdaily sh -c 'cat $STATE_DIR/data/analytics.devices 2>/dev/null'; ")
        cmd.append("sec globaldaily sh -c 'cat $STATE_DIR/data/analytics.daily 2>/dev/null'; ")
        cmd.append("sec globalstate sh -c 'cat $STATE_DIR/data/global.conf 2>/dev/null; " +
            "echo --up--; cat $STATE_DIR/data/global.up.conf 2>/dev/null; " +
            "echo --timers--; /system/bin/sh $s/timers.sh list 2>/dev/null'; ")
        cmd.append("sec supervisor sh -c 'pid=\$(cat $STATE_DIR/run/service.pid 2>/dev/null); " +
            "echo pid=\$pid; if [ -n \"\$pid\" ] && kill -0 \$pid 2>/dev/null && " +
            "tr \'\\0\' \' \' < /proc/\$pid/cmdline 2>/dev/null | grep -qF \"$ENGINE_DIR/service.sh\"; " +
            "then echo supervisor=alive; else echo supervisor=not-running; fi'; ")
        if ("timers" in secondary)
            cmd.append("sec timers /system/bin/sh $s/timers.sh list; ")
        if ("quotas" in secondary)
            cmd.append("sec quotas /system/bin/sh $s/quotas.sh list; ")
        if ("capabilities" in secondary)
            cmd.append("sec capabilities /system/bin/sh $s/qos_engine.sh capabilities; ")
        if ("analytics" in secondary) {
            cmd.append("sec analytics sh -c '/system/bin/sh $s/analytics.sh status; " +
                "echo --devices--; /system/bin/sh $s/analytics.sh devices'; ")
        }
        if ("log" in secondary)
            cmd.append("sec log sh -c 'tail -n 100 $STATE_DIR/log/scgkeg.log 2>/dev/null " +
                "|| echo \"(no log yet)\"'; ")
        if ("settings" in secondary) {
            cmd.append("sec settings sh -c 'for k in interval manage_offload " +
                "strict_dual_stack allow_replace_foreign portal portal_method portal_reply portal_enforce; do " +
                "v=\$(/system/bin/sh $s/database.sh get settings \$k 2>/dev/null); " +
                "echo \"\$k=\${v:-(unset)}\"; done'; ")
        }
        if ("portalmode" in secondary)
            cmd.append("sec portalmode /system/bin/sh $s/portal.sh preview-mode; ")
        if ("upload" in secondary)
            cmd.append("sec uploadtrial $ENV /system/bin/sh " +
                "$APP_SCRIPTS_DIR/upload_methods.sh status; ")
        cmd.append("echo @@SCGKEG:done@@")
        return shell.exec(cmd.toString(), timeoutSec = 30)
    }

    // ---- supervisor live probe + heartbeat wording data (L13/L14/L19) ----

    /**
     * One live supervisor check: pid file identity (cmdline must name
     * this engine's service.sh, so a reused pid never counts) plus
     * heartbeat age against the freshness window derived from the
     * configured cycle interval. This is the data every surface must
     * word itself from — "running" only when [alive], and the
     * heartbeat claim always with its real age: an already-running
     * supervisor may legitimately be verified with a heartbeat up to
     * [freshnessWindowSec] old (max(180, interval*3+60)), which must
     * never be presented as a just-written heartbeat (L19).
     */
    data class SupervisorProbe(
        val alive: Boolean,
        val pid: String,
        val heartbeatEpoch: Long?,
        val nowEpoch: Long?,
        val intervalSec: Long,
        val stopFile: Boolean,
        val raw: String
    ) {
        val freshnessWindowSec: Long = maxOf(180L, intervalSec * 3 + 60)
        /** Seconds since the heartbeat was written; null if unknown. */
        val heartbeatAgeSec: Long?
            get() = if (heartbeatEpoch != null && nowEpoch != null)
                maxOf(0L, nowEpoch - heartbeatEpoch) else null
        val heartbeatFresh: Boolean
            get() = heartbeatAgeSec?.let { it <= freshnessWindowSec } ?: false
        /** Machine-readable lines for UI wording / raw output. */
        fun wordingLines(): String =
            "heartbeat_age=${heartbeatAgeSec?.toString() ?: "unknown"}\n" +
                "heartbeat_window=$freshnessWindowSec"
    }

    private fun parseProbe(out: String): SupervisorProbe {
        fun field(name: String): String? = out.lineSequence()
            .firstOrNull { it.startsWith("$name=") }
            ?.substringAfter('=')?.trim()
        return SupervisorProbe(
            alive = out.contains("supervisor=alive"),
            pid = field("pid").orEmpty(),
            heartbeatEpoch = field("heartbeat")?.toLongOrNull(),
            nowEpoch = field("now")?.toLongOrNull(),
            intervalSec = field("interval")?.toLongOrNull() ?: 30L,
            stopFile = out.contains("stopfile=yes"),
            raw = out
        )
    }

    /** Blocking live probe; background thread. Never throws. */
    fun supervisorProbe(shell: Shell): SupervisorProbe {
        val run = "$STATE_DIR/run"
        val r = shell.exec(
            "pid=\$(cat $run/service.pid 2>/dev/null); echo pid=\$pid; " +
                "echo heartbeat=\$(cat $run/service.heartbeat 2>/dev/null); " +
                "echo now=\$(date +%s 2>/dev/null); " +
                "echo interval=\$(sed -n 's/^interval=//p' $STATE_DIR/config/settings.conf 2>/dev/null | head -n 1); " +
                "if [ -n \"\$pid\" ] && kill -0 \$pid 2>/dev/null && " +
                "tr '\\0' ' ' < /proc/\$pid/cmdline 2>/dev/null | grep -qF \"$ENGINE_DIR/service.sh\"; " +
                "then echo supervisor=alive; else echo supervisor=not-running; fi; " +
                "echo stopfile=\$([ -e $run/stop ] && echo yes || echo no); " +
                "echo lock=\$([ -d $run/service.lock ] && echo yes || echo no)",
            timeoutSec = 15)
        return parseProbe(r.output)
    }

    // ---- stop gate (M26 service-side half) --------------------------------
    //
    // A stop request arms a short in-process gate that startSupervisor
    // refuses to cross. This closes the resurrection race from this
    // side: a reactivation that already passed its wanted-check
    // (hotspot watcher / boot) and is still in its pre-start phase
    // when the user stops cannot then start the supervisor and
    // re-record desired=true behind the stop. Explicit user intent
    // (Start button, import restart) must clear the gate first via
    // [clearStopGate] or pass overrideStopGate=true — that is the
    // one UI integration this needs; without it an explicit start
    // inside the window fails honestly with the reason and the
    // remaining seconds, never silently. The gate is in-memory only:
    // process death clears it, so boot restore is never blocked.
    @Volatile private var stopGateUntilMs = 0L

    fun noteStopRequested(windowMs: Long = 30_000) {
        stopGateUntilMs = maxOf(
            stopGateUntilMs, System.currentTimeMillis() + windowMs)
    }

    fun clearStopGate() { stopGateUntilMs = 0L }

    fun stopGateRemainingMs(): Long =
        maxOf(0L, stopGateUntilMs - System.currentTimeMillis())

    // ---- stale-state reconciliation entrypoints (H3/H5) -------------------
    //
    // Assumed entrypoints owned by the upload/portal scripts; called
    // defensively: absent script or absent command is a reported
    // no-op (exit 0, "<name>=absent"), never a failure and never a
    // guessed substitute command.
    //
    //   upload_methods.sh reconcile
    //     Assumed semantics: idempotent; if a trial state exists and
    //     is expired, watchdog-dead, or stale across a reboot
    //     (started before this boot), restore the saved previous
    //     tether_offload_disabled value and clear the trial state;
    //     a legitimately running trial is left alone. Safe to call
    //     at boot, at service start, and periodically.
    //   portal.sh health-tick
    //     Assumed semantics: health-only, fail-open; if the gate is
    //     armed and the server/probe is dead, remove the gate; expire
    //     a stale one-device trial; do NOT newly arm the gate or
    //     preview (arming stays with the supervisor tick / explicit
    //     user action). Safe to call periodically independent of the
    //     supervisor. (Deliberately no fallback to `portal.sh tick`
    //     here: tick also arms, which a health path must not do
    //     behind a stopped supervisor.)

    private fun absentIfUsage(r: ShellResult, marker: String): ShellResult =
        if (r.exitCode == 2 && r.output.contains("usage:"))
            ShellResult(0, "$marker=absent (command not implemented yet)\n" +
                r.output.trim())
        else r

    /** Best-effort stale upload-trial reconciliation. Blocking. */
    fun reconcileUploadTrial(shell: Shell): ShellResult = absentIfUsage(
        shell.exec(
            "if [ -x $APP_SCRIPTS_DIR/upload_methods.sh ] && " +
                "grep -q 'reconcile' $APP_SCRIPTS_DIR/upload_methods.sh 2>/dev/null; " +
                "then $ENV SCGKEG_APP_SCRIPTS_DIR=$APP_SCRIPTS_DIR " +
                "/system/bin/sh $APP_SCRIPTS_DIR/upload_methods.sh reconcile; " +
                "else echo upload-reconcile=absent; fi",
            timeoutSec = 60),
        "upload-reconcile")

    /** Best-effort portal health/fail-open tick. Blocking. */
    fun portalHealthTick(shell: Shell): ShellResult = absentIfUsage(
        shell.exec(
            "if [ -x $ENGINE_DIR/scripts/portal.sh ] && " +
                "grep -q 'health-tick' $ENGINE_DIR/scripts/portal.sh 2>/dev/null; " +
                "then $ENV /system/bin/sh $ENGINE_DIR/scripts/portal.sh health-tick; " +
                "else echo portal-health=absent; fi",
            timeoutSec = 60),
        "portal-health")

    /**
     * Both reconciliations in one call (boot / service start).
     * Exit 0 only when both succeeded or were absent; the output
     * always carries both sections so a failure is attributable.
     * Blocking; background thread.
     */
    fun reconcileStaleState(shell: Shell): ShellResult {
        val up = reconcileUploadTrial(shell)
        val portal = portalHealthTick(shell)
        val ok = up.exitCode == 0 && portal.exitCode == 0
        return ShellResult(
            if (ok) 0 else 1,
            "upload-reconcile exit=${up.exitCode}\n${up.output.trim()}\n" +
                "portal-health exit=${portal.exitCode}\n${portal.output.trim()}")
    }

    /**
     * Starts the engine supervisor (service.sh) detached AND verifies
     * it: success is returned only when the pid file names a live
     * service.sh process with a fresh heartbeat. The old version
     * echoed "started" as soon as the background job was spawned, so
     * a supervisor that exited instantly (stale lock with no pid
     * file, a dying previous supervisor still holding the lock after
     * Stop, not-root) still read as success in the UI — GEKA's
     * 2026-12-18 false-success screenshot. Now: a provably stale lock
     * is cleared first, the process is detached with setsid (nohup
     * fallback) and stdin closed so it survives the su/Shizuku
     * session, and failure returns exit 1 with the real diagnostics
     * (launch output, pid/lock/stop state, supervisor.out and
     * service.log tails) instead of a claim. Blocking; background
     * thread. Idempotent: an already-running supervisor verifies.
     */
    fun startSupervisor(root: Shell,
                        overrideStopGate: Boolean = false): ShellResult {
        // M26: a stop requested moments ago wins over any start that
        // is not an explicit user action (see stop gate above). This
        // also covers the already-running verification: a dying
        // supervisor must not be re-claimed as a successful start.
        val gateMs = stopGateRemainingMs()
        if (gateMs > 0 && !overrideStopGate) {
            return ShellResult(1,
                "start-refused=stop-gate\n" +
                    "supervisor=not-running\n" +
                    "a stop was requested ${gateMs / 1000 + 1}s ago; refusing " +
                    "to resurrect the supervisor behind it. An explicit " +
                    "user start must clear the gate first " +
                    "(Engine.clearStopGate).")
        }
        val run = "$STATE_DIR/run"
        fun probe(): SupervisorProbe = supervisorProbe(root)
        // Alive = pid file names a live service.sh process. After a
        // launch we additionally require a heartbeat written at/after
        // launch time, so a leftover pid/heartbeat can never pass.
        // (An already-running supervisor with a long configured
        // interval may legitimately have an older heartbeat.)
        fun verified(p: SupervisorProbe,
                     minHeartbeat: Long? = null): Boolean {
            if (!p.alive) return false
            val hb = p.heartbeatEpoch ?: return false
            if (minHeartbeat != null) return hb >= minHeartbeat - 5
            // Already-running path: a live pid with an ancient
            // heartbeat is a hung supervisor, not a verified one.
            // Freshness window follows the configured cycle interval;
            // the accepted age is reported (heartbeat_age) so the UI
            // never words an old-but-in-window heartbeat as fresh.
            return p.heartbeatFresh
        }
        val before = probe()
        if (verified(before) && !before.stopFile)
            return ShellResult(0, "supervisor=alive (already running)\n" +
                "verified_basis=already-running\n" +
                before.wordingLines() + "\n" + before.raw.trim())
        // A dying previous supervisor (Stop tapped, trap waiting on
        // its sleep) still holds the lock; give it a few seconds to
        // exit instead of launching a second instance that bounces
        // off the lock and leaves nothing running.
        if (before.alive && before.stopFile) {
            var waited = 0
            while (waited < 10) {
                Thread.sleep(500); waited++
                if (!probe().alive) break
            }
        }
        // Clear the stop file and a provably stale lock (lock dir
        // whose pid is missing/dead/not service.sh — service.sh
        // itself refuses to recover the no-pid case). Never touch a
        // lock owned by a live supervisor.
        val prep = root.exec(
            "mkdir -p $STATE_DIR/log $run; rm -f $run/stop; " +
                "pid=\$(cat $run/service.pid 2>/dev/null); " +
                "if [ -d $run/service.lock ]; then " +
                "if [ -z \"\$pid\" ] || ! kill -0 \$pid 2>/dev/null || " +
                "! tr '\\0' ' ' < /proc/\$pid/cmdline 2>/dev/null | grep -qF \"$ENGINE_DIR/service.sh\"; " +
                "then rm -rf $run/service.lock; rm -f $run/service.pid $run/service.heartbeat; " +
                "echo cleared-stale-lock pid=\$pid; fi; fi; echo prepared",
            timeoutSec = 15)
        val launchEpoch = probe().nowEpoch
            ?: (System.currentTimeMillis() / 1000)
        val launch = root.exec(
            "if command -v setsid >/dev/null 2>&1; then " +
                "$ENV setsid /system/bin/sh $ENGINE_DIR/service.sh " +
                "</dev/null >$STATE_DIR/log/supervisor.out 2>&1 & " +
                "else $ENV nohup /system/bin/sh $ENGINE_DIR/service.sh " +
                "</dev/null >$STATE_DIR/log/supervisor.out 2>&1 & fi; " +
                "echo launch-pid=\$!",
            timeoutSec = 15)
        var last = probe()
        repeat(14) {
            if (verified(last, launchEpoch)) return ShellResult(0,
                "supervisor=alive\nstarted-verified\n" +
                    "verified_basis=fresh-launch\n" +
                    last.wordingLines() + "\n" +
                    prep.output.trim() + "\n" + launch.output.trim() + "\n" +
                    last.raw.trim())
            Thread.sleep(500)
            last = probe()
        }
        if (verified(last, launchEpoch)) return ShellResult(0,
            "supervisor=alive\nstarted-verified\n" +
                "verified_basis=fresh-launch\n" +
                last.wordingLines() + "\n" +
                prep.output.trim() + "\n" + launch.output.trim() + "\n" +
                last.raw.trim())
        val diag = root.exec(
            "echo --- supervisor.out ---; tail -n 30 $STATE_DIR/log/supervisor.out 2>/dev/null; " +
                "echo --- service.log ---; tail -n 30 $STATE_DIR/log/service.log 2>/dev/null; " +
                "echo --- run dir ---; ls -la $run 2>/dev/null",
            timeoutSec = 15)
        return ShellResult(1,
            "start-failed: supervisor not verified running\n" +
                prep.output.trim() + "\n" + launch.output.trim() + "\n" +
                last.raw.trim() + "\n" + diag.output.trim())
    }
}
