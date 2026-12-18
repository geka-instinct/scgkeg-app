package com.geka.scgkeg

import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import org.json.JSONObject

/**
 * v0.3.9 additions: auto-reactivation choices, export/import of all
 * saved data, and per-device custom names (bound to MAC).
 *
 * Preference keys (SharedPreferences "scgkeg"):
 *  auto_boot (Boolean, default true — preserves the pre-existing
 *    guarded boot-restore behaviour until the user turns it off)
 *  auto_hotspot (Boolean, default true)
 *  restore_mode ("previous" | "fresh", default "previous")
 *  devname_<mac> (String custom device name)
 *  supervisor_was_running (Boolean, pre-existing: the supervisor was
 *    on / is wanted on — reactivation never resurrects a supervisor
 *    the user deliberately stopped)
 */
object Features {

    const val KEY_AUTO_BOOT = "auto_boot"
    const val KEY_AUTO_HOTSPOT = "auto_hotspot"
    const val KEY_RESTORE_MODE = "restore_mode"
    const val MODE_PREVIOUS = "previous"
    const val MODE_FRESH = "fresh"
    private const val NAME_PREFIX = "devname_"

    fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences("scgkeg", Context.MODE_PRIVATE)

    fun autoBoot(p: SharedPreferences): Boolean = p.getBoolean(KEY_AUTO_BOOT, true)
    fun autoHotspot(p: SharedPreferences): Boolean =
        p.getBoolean(KEY_AUTO_HOTSPOT, true)
    /** Supervisor wanted-on: desired flag is authoritative once it
     *  exists (a deliberate stop clears it); was_running is only the
     *  legacy fallback for installs predating the desired flag. */
    fun supervisorWanted(p: SharedPreferences): Boolean =
        if (p.contains("supervisor_desired"))
            p.getBoolean("supervisor_desired", false)
        else p.getBoolean("supervisor_was_running", false)

    fun restoreMode(p: SharedPreferences): String =
        p.getString(KEY_RESTORE_MODE, MODE_PREVIOUS)
            ?.takeIf { it == MODE_FRESH } ?: MODE_PREVIOUS

    // ---- per-device names -------------------------------------------------

    fun deviceName(p: SharedPreferences, mac: String): String? =
        p.getString(NAME_PREFIX + mac.lowercase(), null)
            ?.takeIf { it.isNotBlank() }

    fun setDeviceName(p: SharedPreferences, mac: String, name: String?) {
        val e = p.edit()
        if (name.isNullOrBlank()) e.remove(NAME_PREFIX + mac.lowercase())
        else e.putString(NAME_PREFIX + mac.lowercase(), name.trim().take(40))
        e.apply()
    }

    /** All custom names, mac -> name. */
    fun allDeviceNames(p: SharedPreferences): Map<String, String> =
        p.all.entries.mapNotNull { (k, v) ->
            if (k.startsWith(NAME_PREFIX) && v is String && v.isNotBlank())
                k.removePrefix(NAME_PREFIX) to v else null
        }.toMap()

    // ---- auto-reactivation --------------------------------------------------

    /**
     * One lock coordinates reactivation against deliberate stops
     * (audit M26). Stop paths MUST go through [stopSupervisor] /
     * [markSupervisorStopped] (and cancel their watcher): they take
     * this lock and record desired=false first, so either the stop
     * lands first and reactivation re-checks wanted inside the lock
     * and aborts, or reactivation finishes first and the stop then
     * stops what it started. A stop that bypasses this API is still
     * caught by the wanted re-checks before/after the start below,
     * as long as it records supervisor_desired=false.
     */
    private val reactivateLock = Any()

    @Volatile private var stopGeneration = 0L

    /** Reactivation outcome with the data the UI needs to word the
     *  claim honestly (audit L15): a verified supervisor pid +
     *  heartbeat is NOT yet a completed first reconcile, so
     *  [reconcilePending] stays true in "previous" mode and the
     *  message says limits WILL be reconciled, never that they
     *  already were. [appQuotasCleared] is the fresh-mode count. */
    data class ReactivationResult(
        val ok: Boolean,
        val messageKey: String,
        val fresh: Boolean = false,
        val supervisorVerified: Boolean = false,
        val reconcilePending: Boolean = false,
        val appQuotasCleared: Int = 0,
        val stoppedByUser: Boolean = false
    )

    /** Records a deliberate stop under the coordination lock.
     *  Callers also cancel their watcher / stop the service. */
    fun markSupervisorStopped(context: Context) {
        synchronized(reactivateLock) {
            stopGeneration++
            prefs(context).edit()
                .putBoolean("supervisor_was_running", false)
                .putBoolean("supervisor_desired", false).commit()
        }
    }

    /**
     * Deliberate stop, coordinated with reactivation: desired is
     * recorded false under the lock BEFORE [stopAction] runs, so a
     * reactivation queued behind this stop re-checks wanted and
     * aborts instead of resurrecting the supervisor (M26).
     * Blocking; background thread.
     */
    fun stopSupervisor(context: Context,
                       stopAction: () -> ShellResult): ShellResult =
        synchronized(reactivateLock) {
            stopGeneration++
            prefs(context).edit()
                .putBoolean("supervisor_was_running", false)
                .putBoolean("supervisor_desired", false).commit()
            stopAction()
        }

    /** Runs [block] under the same coordination lock (e.g. import
     *  stop/apply/restart) so it cannot interleave a reactivation. */
    fun <T> coordinateSupervisorChange(block: () -> T): T =
        synchronized(reactivateLock) { block() }

    /** Live supervisor probe (audit M27): identity-checked pid +
     *  heartbeat freshness, read from the device NOW — never a
     *  cached UI flag. [alive] is what an import must stop;
     *  [heartbeatFresh] additionally proves it is cycling. */
    data class SupervisorProbe(
        val alive: Boolean,
        val heartbeatFresh: Boolean,
        val raw: String
    )

    fun probeSupervisorLive(shell: Shell): SupervisorProbe {
        val run = "${Engine.STATE_DIR}/run"
        val r = shell.exec(
            "pid=\$(cat $run/service.pid 2>/dev/null); echo pid=\$pid; " +
                "echo heartbeat=\$(cat $run/service.heartbeat 2>/dev/null); " +
                "echo now=\$(date +%s 2>/dev/null); " +
                "echo interval=\$(sed -n 's/^interval=//p' " +
                "${Engine.STATE_DIR}/config/settings.conf 2>/dev/null | head -n 1); " +
                "if [ -n \"\$pid\" ] && kill -0 \$pid 2>/dev/null && " +
                "tr '\\0' ' ' < /proc/\$pid/cmdline 2>/dev/null | " +
                "grep -qF \"${Engine.ENGINE_DIR}/service.sh\"; " +
                "then echo supervisor=alive; " +
                "else echo supervisor=not-running; fi",
            timeoutSec = 15)
        val alive = r.output.contains("supervisor=alive")
        fun field(name: String): Long? = r.output.lineSequence()
            .firstOrNull { it.startsWith("$name=") }
            ?.substringAfter('=')?.trim()?.toLongOrNull()
        val hb = field("heartbeat")
        val now = field("now") ?: (System.currentTimeMillis() / 1000)
        val interval = field("interval") ?: 30L
        val fresh = alive && hb != null &&
            hb >= now - maxOf(180L, interval * 3 + 60)
        return SupervisorProbe(alive, fresh, r.output.trim())
    }

    fun supervisorRunningLive(shell: Shell): Boolean =
        probeSupervisorLive(shell).alive

    /**
     * Reactivates the supervisor after reboot / hotspot restart.
     * Guarded: the caller must have probed root; here the engine
     * install is re-verified before anything is applied, and
     * supervisorWanted is re-checked INSIDE the lock (before the
     * fresh clears, before the start, and after it) so a manual
     * stop that landed while the caller was checking can never be
     * undone by this reactivation (M26). Mode "previous" keeps
     * saved limits/settings (the supervisor reconciles them onto
     * the hotspot on its first cycle); mode "fresh" clears global
     * and per-device limits AND app quotas first so the user sets
     * new ones (device names and portal registrations are kept
     * either way). Blocking; background thread.
     */
    fun reactivateDetailed(context: Context,
                           shell: Shell): ReactivationResult =
        synchronized(reactivateLock) {
            reactivateLocked(context, shell)
        }

    fun reactivate(context: Context, shell: Shell): Pair<Boolean, String> {
        val r = reactivateDetailed(context, shell)
        return r.ok to r.messageKey
    }

    private fun reactivateLocked(context: Context,
                                 shell: Shell): ReactivationResult {
        val generationAtEntry = stopGeneration
        fun stoppedByUser(): Boolean =
            stopGeneration != generationAtEntry ||
                !supervisorWanted(prefs(context))
        val fail = ReactivationResult(false,
            "⚠️ Auto-reactivation failed (root/engine). Open the app.")
        if (stoppedByUser())
            return ReactivationResult(false,
                "Supervisor stays stopped: it was stopped by the user.",
                stoppedByUser = true)
        if (Engine.checkInstalled(shell) != Engine.InstallState.CURRENT)
            return fail
        val fresh = restoreMode(prefs(context)) == MODE_FRESH
        var appQuotasCleared = 0
        if (fresh) {
            if (stoppedByUser())
                return ReactivationResult(false,
                    "Supervisor stays stopped: it was stopped by the user.",
                    fresh = true, stoppedByUser = true)
            // Fresh means limits actually cleared: any clear failure
            // is reported, never dressed up as a fresh start.
            val clears = listOf(
                Engine.run(shell, "qos_engine.sh", "clear-global"),
                Engine.run(shell, "qos_engine.sh", "clear-global-up"),
                Engine.run(shell, "device_manager.sh", "clear"),
                // Quotas/timers/bind records would otherwise
                // resurrect limits after a "fresh" start.
                shell.exec(
                    "rm -f ${Engine.STATE_DIR}/data/quotas.conf " +
                        "${Engine.STATE_DIR}/data/quotas.state " +
                        "${Engine.STATE_DIR}/data/timers.conf " +
                        "${Engine.STATE_DIR}/data/device.bind",
                    timeoutSec = 15))
            if (clears.any { it.exitCode != 0 }) return fail
            // App quotas live in prefs, not engine files (M12): the
            // policy clears above already removed any throttle/
            // counting class they installed, so dropping the
            // records now strands nothing. Count is reported.
            appQuotasCleared = AppQuota.clearAllRecords(context)
        }
        if (stoppedByUser())
            return ReactivationResult(false,
                "Supervisor stays stopped: it was stopped by the user.",
                fresh = fresh, appQuotasCleared = appQuotasCleared,
                stoppedByUser = true)
        // Verified start: live pid + fresh heartbeat, or failure
        // with diagnostics — never success on a spawn alone.
        val st = Engine.startSupervisor(shell)
        if (st.exitCode != 0 || !st.output.contains("supervisor=alive"))
            return fail.copy(fresh = fresh,
                appQuotasCleared = appQuotasCleared)
        if (stoppedByUser()) {
            // A stop landed during the start and bypassed the lock
            // (desired=false recorded): undo this start instead of
            // overwriting the user's stop with desired=true.
            shell.exec(
                "mkdir -p ${Engine.STATE_DIR}/run; " +
                    "touch ${Engine.STATE_DIR}/run/stop; " +
                    "pid=\$(cat ${Engine.STATE_DIR}/run/service.pid 2>/dev/null); " +
                    "if [ -n \"\$pid\" ] && " +
                    "tr '\\0' ' ' < /proc/\$pid/cmdline 2>/dev/null | " +
                    "grep -qF \"${Engine.ENGINE_DIR}/service.sh\"; " +
                    "then kill -TERM \$pid 2>/dev/null; fi; " +
                    "echo stop requested pid=\$pid",
                timeoutSec = 15)
            return ReactivationResult(false,
                "Supervisor stays stopped: it was stopped by the user.",
                fresh = fresh, appQuotasCleared = appQuotasCleared,
                stoppedByUser = true)
        }
        prefs(context).edit().putBoolean("supervisor_was_running", true)
            .putBoolean("supervisor_desired", true).apply()
        // L15: pid+heartbeat verified, first reconcile NOT yet
        // proven — the wording must not claim restored limits.
        return ReactivationResult(
            ok = true,
            messageKey = if (fresh)
                "✅ Reactivated fresh: limits and app quotas cleared — set new limits when ready."
            else
                "✅ Reactivated: supervisor verified running; previous limits and settings will be reconciled on its first cycle.",
            fresh = fresh,
            supervisorVerified = true,
            reconcilePending = !fresh,
            appQuotasCleared = appQuotasCleared)
    }

    // ---- export / import ----------------------------------------------------

    /**
     * Engine state files that carry user data worth moving to another
     * phone: global limits, device registry, per-device limits/quotas/
     * timers, engine settings, portal registrations. Relative to the
     * app state dir. Nothing else is ever read or written by
     * export/import (allowlist on both sides), and no secrets exist in
     * these files (portal rows are mac|label|first|last|state; any
     * extra fields are stripped on export).
     */
    val ENGINE_FILES = listOf(
        "config/settings.conf",
        "data/global.conf",
        "data/global.up.conf",
        "data/devices.conf",
        "data/qos.devices",
        "data/qos.devices.up",
        "data/device.bind",
        "data/quotas.conf",
        "data/quotas.state",
        "data/timers.conf",
        "data/qos.devices.v6",
        "data/qos.devices.up.v6",
        "data/devices.v6",
        "data/portal/clients.tsv"
    )

    const val EXPORT_FORMAT = "scgkeg-app-export"
    const val EXPORT_VERSION = 1
    const val MAX_IMPORT_BYTES = 1_000_000

    /** Result of reading the allowlisted engine files: [files]
     *  present (possibly empty), [absent] provably not there, and
     *  [failures] present-but-unreadable or probe-failed. A partial
     *  export must never be silent (audit M25): callers must
     *  surface [failures] and must not claim a complete export. */
    data class EngineFilesRead(
        val files: Map<String, String>,
        val absent: List<String>,
        val failures: List<String>
    ) {
        val partial: Boolean get() = failures.isNotEmpty()
    }

    fun readEngineFilesDetailed(shell: Shell): EngineFilesRead {
        val out = mutableMapOf<String, String>()
        val absent = mutableListOf<String>()
        val failures = mutableListOf<String>()
        for (rel in ENGINE_FILES) {
            val path = "${Engine.STATE_DIR}/$rel"
            val r = shell.exec(
                "if [ -e $path ]; then cat $path; " +
                    "else echo __SCGKEG_ABSENT__; fi",
                timeoutSec = 20)
            when {
                r.exitCode != 0 -> failures += rel
                r.output.trim() == "__SCGKEG_ABSENT__" -> absent += rel
                else -> out[rel] = sanitizeForExport(rel, r.output)
            }
        }
        return EngineFilesRead(out, absent, failures)
    }

    /** Files-only form kept for compatibility; new callers must
     *  use [readEngineFilesDetailed] so partial reads surface. */
    fun readEngineFiles(shell: Shell): Map<String, String> =
        readEngineFilesDetailed(shell).files

    private fun sanitizeForExport(rel: String, content: String): String {
        if (rel == "config/settings.conf") {
            // portal_enforce (block unregistered devices) never
            // travels: an imported file must not cut a phone's
            // guests off. It is stripped on export AND on import
            // (parseImport runs this too), so the receiving phone
            // always starts with internet open for unregistered.
            return content.lines()
                .filter { !it.trim().startsWith("portal_enforce=") }
                .joinToString("\n")
        }
        if (rel != "data/portal/clients.tsv") return content
        // Keep mac|label|first|last|state only — never export extra
        // fields (a future cookie id must not travel in a backup).
        return content.lines().filter { it.isNotBlank() }.joinToString("\n") {
            it.split('|').take(5).joinToString("|")
        }
    }

    /** App-quota definitions as JSON (audit M12). Enforcement
     *  state never travels: active/previous/counting are reset by
     *  [AppQuota.exportable]. */
    private fun appQuotasJson(context: Context): JSONObject {
        val out = JSONObject()
        for (c in AppQuota.exportable(context)) {
            out.put(c.key, JSONObject()
                .put("periodDays", c.periodDays)
                .put("downBytes", c.downBytes)
                .put("upBytes", c.upBytes)
                .put("throttleKbps", c.throttleKbps)
                .put("startEpochDay", c.startEpochDay))
        }
        return out
    }

    /**
     * Builds the export JSON, including app quotas (M12).
     * [engineFiles] from [readEngineFilesDetailed].
     * Deliberately NOT exported: the Wi-Fi SSID/password saved for
     * the join QR (wifi_ssid/wifi_password preferences) and
     * portal_enforce (stripped in sanitizeForExport). A backup file
     * must never carry the hotspot password or a block-guests switch.
     */
    fun buildExport(context: Context, read: EngineFilesRead): String =
        buildExportInternal(context, read.files, read.failures)

    fun buildExport(context: Context,
                    engineFiles: Map<String, String>): String =
        buildExportInternal(context, engineFiles, emptyList())

    /**
     * An active app-quota throttle (and its counting classes) also
     * sits in the engine policy files as a recorded rate. Exporting
     * those rows verbatim would install the throttle on the target
     * as a plain limit with no quota state to lift it, so they are
     * rewritten to the quota's recorded previous rate (or dropped
     * when there was none) — the quota definition itself travels
     * in appQuotas and re-fires on the target if still over.
     */
    private fun sanitizeAppQuotaPolicies(
        context: Context,
        engineFiles: Map<String, String>): Map<String, String> {
        val quotas = AppQuota.all(context)
        if (quotas.isEmpty()) return engineFiles
        val out = engineFiles.toMutableMap()
        // Global active throttle in data/global.conf.
        quotas.firstOrNull { it.key == "global" && it.active }?.let { q ->
            out["data/global.conf"]?.let { conf ->
                out["data/global.conf"] = conf.lines().mapNotNull { line ->
                    if (!line.trim().startsWith("LIMIT_KPS=")) line
                    else {
                        val rate = line.substringAfter('=').trim()
                            .toLongOrNull()
                        when {
                            rate != q.throttleKbps -> line
                            q.prevKbps > 0 -> "LIMIT_KPS=${q.prevKbps}"
                            else -> null
                        }
                    }
                }.joinToString("\n")
            }
        }
        // Device rows: bind kind|mac|kbps|ip maps quota MAC -> IP.
        val bind = out["data/device.bind"]?.lines()
            ?.filter { it.isNotBlank() } ?: emptyList()
        fun boundIp(kind: String, mac: String): String? =
            bind.map { it.split('|') }.firstOrNull {
                it.size >= 4 && it[0] == kind &&
                    it[1].lowercase() == mac
            }?.get(3)?.trim()
        fun rewriteRows(rel: String, ip: String, fromRate: Long,
                        toRate: Long?) {
            out[rel]?.let { content ->
                out[rel] = content.lines().filter { it.isNotBlank() }
                    .mapNotNull { line ->
                        val f = line.split('|')
                        if (f.size < 2 || f[0].trim() != ip ||
                            f[1].trim().toLongOrNull() != fromRate) line
                        else if (toRate == null) null
                        else (listOf(f[0], toRate.toString()) +
                            f.drop(2)).joinToString("|")
                    }.joinToString("\n")
            }
        }
        fun rewriteBind(kind: String, mac: String, fromRate: Long,
                        toRate: Long?) {
            out["data/device.bind"]?.let { content ->
                out["data/device.bind"] = content.lines()
                    .filter { it.isNotBlank() }.mapNotNull { line ->
                        val f = line.split('|')
                        if (f.size < 4 || f[0] != kind ||
                            f[1].lowercase() != mac ||
                            f[2].trim().toLongOrNull() != fromRate) line
                        else if (toRate == null) null
                        else (listOf(f[0], f[1], toRate.toString()) +
                            f.drop(3)).joinToString("|")
                    }.joinToString("\n")
            }
        }
        for (q in quotas) {
            if (q.key == "global") continue
            val prev = q.prevKbps.takeIf { it > 0 }
            if (q.active) {
                boundIp("down", q.key)?.let { ip ->
                    rewriteRows("data/qos.devices", ip, q.throttleKbps,
                        prev)
                }
                rewriteBind("down", q.key, q.throttleKbps, prev)
            } else if (q.countingDown) {
                boundIp("down", q.key)?.let { ip ->
                    rewriteRows("data/qos.devices", ip,
                        AppQuota.UNLIMITED_KBPS, null)
                }
                rewriteBind("down", q.key, AppQuota.UNLIMITED_KBPS,
                    null)
            }
            if (q.countingUp) {
                boundIp("up", q.key)?.let { ip ->
                    rewriteRows("data/qos.devices.up", ip,
                        AppQuota.UNLIMITED_KBPS, null)
                }
                rewriteBind("up", q.key, AppQuota.UNLIMITED_KBPS, null)
            }
        }
        return out
    }

    private fun buildExportInternal(context: Context,
                                    engineFilesIn: Map<String, String>,
                                    readFailures: List<String>): String {
        val engineFiles = sanitizeAppQuotaPolicies(context, engineFilesIn)
        val p = prefs(context)
        val app = JSONObject()
            // Resolve the pre-picker plain_ar choice too, so an
            // existing Arabic user never exports as English.
            .put("lang", p.getString("lang", null)
                ?: if (p.contains("plain_ar"))
                    if (p.getBoolean("plain_ar", true)) "ar-EG" else "en"
                else "en")
            .put("live_enabled", p.getBoolean("live_enabled", true))
            .put("live_interval_sec", p.getInt("live_interval_sec", 3))
            .put(KEY_AUTO_BOOT, autoBoot(p))
            .put(KEY_AUTO_HOTSPOT, autoHotspot(p))
            .put(KEY_RESTORE_MODE, restoreMode(p))
        val names = JSONObject()
        for ((mac, name) in allDeviceNames(p)) names.put(mac, name)
        val files = JSONObject()
        for ((rel, content) in engineFiles) files.put(rel, content)
        val root = JSONObject()
            .put("format", EXPORT_FORMAT)
            .put("version", EXPORT_VERSION)
            .put("appVersion", try {
                context.packageManager
                    .getPackageInfo(context.packageName, 0).versionName
                    ?: "unknown"
            } catch (_: Exception) { "unknown" })
            .put("exportedAtEpochMs", System.currentTimeMillis())
            .put("appSettings", app)
            .put("deviceNames", names)
            .put("appQuotas", appQuotasJson(context))
            .put("engineFiles", files)
        if (readFailures.isNotEmpty()) {
            // M25: a partial export is labelled inside the file
            // itself, so importing it later cannot pretend the
            // missing files were empty on the source phone.
            val failed = org.json.JSONArray()
            for (rel in readFailures) failed.put(rel)
            root.put("partial", true).put("failedFiles", failed)
        }
        return root.toString(2)
    }

    /** Parsed + validated import, ready for preview then apply. */
    class ImportData(
        val appSettings: JSONObject?,
        val deviceNames: Map<String, String>,
        val engineFiles: Map<String, String>,
        val portalRegistrations: Int,
        val deviceRecords: Int,
        /** Technical preview lines: engine settings that matter,
         *  timers count, auto-reactivation choices in the file. */
        val previewDetails: List<String> = emptyList(),
        /** App quotas in the file (M12). Import REPLACES the
         *  current app quotas with exactly this set — an old
         *  export without the field means an empty set. */
        val appQuotas: List<AppQuota.Conf> = emptyList(),
        /** Engine files the export itself reports as unreadable
         *  (M25 partial export); preview must warn about these. */
        val partialFailedFiles: List<String> = emptyList()
    ) {
        val appQuotaCount: Int get() = appQuotas.size
    }

    /**
     * Validates an import file. Returns null + reason key on any
     * problem: wrong format/version, unknown engine paths, oversized
     * or malformed content. Nothing is applied here.
     */
    fun parseImport(text: String): Pair<ImportData?, String?> {
        if (text.length > MAX_IMPORT_BYTES)
            return null to "⚠️ Import file is too large or not an SCGKEG export."
        val root = try { JSONObject(text) } catch (_: Exception) {
            return null to "⚠️ Import file is too large or not an SCGKEG export."
        } catch (_: StackOverflowError) {
            return null to "⚠️ Import file is too large or not an SCGKEG export."
        }
        if (root.optString("format") != EXPORT_FORMAT ||
            root.optInt("version", -1) != EXPORT_VERSION)
            return null to "⚠️ Import file is too large or not an SCGKEG export."
        val filesObj = root.optJSONObject("engineFiles") ?: JSONObject()
        val files = mutableMapOf<String, String>()
        var enforceInFile = false
        val keys = filesObj.keys()
        while (keys.hasNext()) {
            val rel = keys.next()
            if (rel !in ENGINE_FILES)
                return null to "⚠️ Import file is too large or not an SCGKEG export."
            val content = filesObj.optString(rel, "")
            if (content.length > 200_000 || content.contains('\u0000'))
                return null to "⚠️ Import file is too large or not an SCGKEG export."
            if (rel == "config/settings.conf" && content.lines()
                    .any { it.trim().startsWith("portal_enforce=") })
                enforceInFile = true
            files[rel] = sanitizeForExport(rel, content)
        }
        val namesObj = root.optJSONObject("deviceNames") ?: JSONObject()
        val names = mutableMapOf<String, String>()
        val nkeys = namesObj.keys()
        while (nkeys.hasNext()) {
            val rawMac = nkeys.next()
            val mac = rawMac.lowercase()
            // Same sanitization as UI-entered names: no newlines,
            // separators or bidi/control characters spoofing lines.
            val name = namesObj.optString(rawMac, "").trim()
                .replace(Regex("[\\p{Cc}\\p{Cf}|]"), " ")
                .replace(Regex(" +"), " ").trim()
            if (mac.matches(Regex("[0-9a-f]{2}(:[0-9a-f]{2}){5}")) &&
                name.isNotEmpty())
                names[mac] = name.take(40)
        }
        if (names.size > 1000)
            return null to "⚠️ Import file is too large or not an SCGKEG export."
        // App quotas (M12): validated strictly — a malformed quota
        // rejects the import instead of being silently dropped.
        val quotas = mutableListOf<AppQuota.Conf>()
        val quotasObj = root.optJSONObject("appQuotas")
        if (quotasObj != null) {
            val qkeys = quotasObj.keys()
            while (qkeys.hasNext()) {
                val rawKey = qkeys.next()
                val key = rawKey.lowercase()
                val q = quotasObj.optJSONObject(rawKey)
                    ?: return null to
                        "⚠️ Import file is too large or not an SCGKEG export."
                val period = q.optInt("periodDays", -1)
                val down = q.optLong("downBytes", -1)
                val up = q.optLong("upBytes", -1)
                val throttle = q.optLong("throttleKbps", -1)
                val startDay = q.optLong("startEpochDay", -1)
                if (!AppQuota.isValidKey(key) ||
                    period !in 1..AppQuota.MAX_DAYS ||
                    down < 0 || up < 0 || throttle < 0 ||
                    (down > 0 && throttle <= 0) ||
                    startDay < 0 ||
                    startDay > AppQuota.todayEpochDay() + 366)
                    return null to
                        "⚠️ Import file is too large or not an SCGKEG export."
                quotas += AppQuota.Conf(key, period, down, up, throttle,
                    startDay, active = false, prevKbps = -1,
                    countingDown = false, countingUp = false)
            }
            if (quotas.size > 1000)
                return null to
                    "⚠️ Import file is too large or not an SCGKEG export."
        }
        val partialFailed = mutableListOf<String>()
        root.optJSONArray("failedFiles")?.let { arr ->
            for (i in 0 until arr.length()) {
                val rel = arr.optString(i, "")
                if (rel in ENGINE_FILES) partialFailed += rel
            }
        }
        val portal = files["data/portal/clients.tsv"]
            ?.lines()?.count { it.isNotBlank() } ?: 0
        val devices = files["data/devices.conf"]
            ?.lines()?.count { it.isNotBlank() } ?: 0
        val details = mutableListOf<String>()
        files["config/settings.conf"]?.let { conf ->
            val shown = conf.lines().map { it.trim() }.filter { line ->
                listOf("portal=", "allow_replace_foreign=",
                    "strict_dual_stack=", "manage_offload=",
                    "rollback_auto=", "portal_method=", "portal_reply=")
                    .any { line.startsWith(it) }
            }
            if (enforceInFile)
                details += "portal_enforce in file: NOT applied " +
                    "(internet for unregistered stays open)"
            if (shown.isNotEmpty())
                details += "settings: " + shown.joinToString(" ")
        }
        val timerRows = files["data/timers.conf"]
            ?.lines()?.count { it.isNotBlank() } ?: 0
        if (timerRows > 0) details += "timers: $timerRows"
        details += if (quotas.isEmpty())
            "app quotas: 0 (existing app quotas will be cleared)"
        else "app quotas: ${quotas.size} (replaces existing)"
        if (partialFailed.isNotEmpty())
            details += "PARTIAL export: these files could not be " +
                "read on the source phone and will be REMOVED here: " +
                partialFailed.joinToString(", ")
        root.optJSONObject("appSettings")?.let { app ->
            val auto = listOf(KEY_AUTO_BOOT, KEY_AUTO_HOTSPOT)
                .filter { app.has(it) }
                .map { "$it=${app.optBoolean(it)}" }
            val mode = app.optString(KEY_RESTORE_MODE, "")
            if (auto.isNotEmpty() || mode.isNotEmpty())
                details += (auto + if (mode.isNotEmpty())
                    listOf("$KEY_RESTORE_MODE=$mode") else emptyList())
                    .joinToString(" ")
        }
        return ImportData(root.optJSONObject("appSettings"), names, files,
            portal, devices, details, quotas, partialFailed) to null
    }

    /**
     * Applies a validated import: engine files written via root
     * (base64 so content can never break out into shell), app
     * quotas replaced through the guarded [AppQuota.replaceAll]
     * (M12 — old throttles lifted/kept-pending, never stranded),
     * app settings and device names into preferences (names
     * replace the current set — a restore, not a merge). Returns
     * an English log; the caller must decide "was running" from a
     * LIVE probe ([probeSupervisorLive], M27 — never a cached UI
     * flag), stop under [coordinateSupervisorChange], and restart
     * afterwards so limits and portal state are reconciled from
     * the restored files. Blocking; background thread.
     */
    fun applyImport(context: Context, shell: Shell, data: ImportData): ShellResult {
        val log = StringBuilder()
        var failures = 0
        // App quotas replace, not merge (M12), BEFORE the engine
        // files are overwritten: clearing the old quotas must read
        // THIS phone's current recorded policies (guarded clears
        // keep later real limits and keep unverifiable restores
        // pending instead of stranding them). Imported definitions
        // are saved inactive; the next evaluation installs counting
        // classes / fires against the imported policies.
        val quotaResult = AppQuota.replaceAll(context, shell,
            data.appQuotas)
        if (quotaResult.output.isNotBlank())
            log.append(quotaResult.output.trim()).append('\n')
        if (quotaResult.exitCode != 0) failures++
        // Replace, not merge: allowlisted files absent from the
        // import are removed, so an export with no global limit
        // imported onto a phone with one really clears it.
        for (rel in ENGINE_FILES) {
            if (rel in data.engineFiles) continue
            val r = shell.exec(
                "rm -f ${Engine.STATE_DIR}/$rel && echo ok", timeoutSec = 15)
            if (r.exitCode == 0 && r.output.contains("ok"))
                log.append("[removed] $rel\n")
            else { failures++; log.append("[FAIL-remove] $rel\n") }
        }
        for ((rel, content) in data.engineFiles) {
            val dest = "${Engine.STATE_DIR}/$rel"
            val dir = dest.substringBeforeLast('/')
            val b64 = Base64.encodeToString(
                content.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
            val r = shell.exec(
                "mkdir -p $dir && printf %s $b64 | base64 -d > $dest.tmp " +
                    "&& chmod 600 $dest.tmp && mv $dest.tmp $dest && echo ok",
                timeoutSec = 20)
            if (r.exitCode == 0 && r.output.contains("ok"))
                log.append("[ok] $rel\n")
            else { failures++; log.append("[FAIL] $rel exit=${r.exitCode}\n") }
        }
        val p = prefs(context)
        val e = p.edit()
        // Replace custom names wholesale (restore semantics).
        for (mac in allDeviceNames(p).keys) e.remove(NAME_PREFIX + mac)
        for ((mac, name) in data.deviceNames) e.putString(NAME_PREFIX + mac, name)
        data.appSettings?.let { app ->
            app.optString("lang", "")
                .takeIf { code -> I18n.LANGS.any { it.code == code } }?.let {
                e.putString("lang", it).putBoolean("plain_ar", it == "ar-EG")
            }
            if (app.has("live_enabled"))
                e.putBoolean("live_enabled", app.optBoolean("live_enabled", true))
            if (app.has("live_interval_sec"))
                e.putInt("live_interval_sec",
                    app.optInt("live_interval_sec", 3)
                        .takeIf { it in listOf(2, 3, 5, 10) } ?: 3)
            if (app.has(KEY_AUTO_BOOT))
                e.putBoolean(KEY_AUTO_BOOT, app.optBoolean(KEY_AUTO_BOOT, true))
            if (app.has(KEY_AUTO_HOTSPOT))
                e.putBoolean(KEY_AUTO_HOTSPOT, app.optBoolean(KEY_AUTO_HOTSPOT, true))
            app.optString(KEY_RESTORE_MODE, "")
                .takeIf { it == MODE_PREVIOUS || it == MODE_FRESH }
                ?.let { e.putString(KEY_RESTORE_MODE, it) }
        }
        e.apply()
        log.append("device names restored: ${data.deviceNames.size}\n")
        log.append(if (failures == 0) "IMPORT-OK" else "IMPORT-PARTIAL failures=$failures")
        return ShellResult(if (failures == 0) 0 else 1, log.toString().trimEnd())
    }
}
