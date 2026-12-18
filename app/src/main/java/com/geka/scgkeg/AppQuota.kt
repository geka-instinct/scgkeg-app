package com.geka.scgkeg

import android.content.Context
import android.content.SharedPreferences
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * App-level quotas for the periods the engine does not have:
 * two-months (60 days) and custom N days per device, and every
 * global quota period (the engine quotas are per-device only and
 * only daily/weekly/monthly). Day/week/month per-device quotas stay
 * on the real engine mechanism (quotas.sh) and never come here.
 *
 * Accounting reads the same daily rows the engine folds:
 * data/analytics.devices (day|mac|down|up|drops) per device and
 * data/analytics.daily (day|iface|rx|tx; tx = to clients =
 * download, rx = from clients = upload) globally. Retention is 62
 * days, so custom periods are capped at 60 days — beyond that the
 * usage history itself is pruned and any total would be a lie.
 *
 * Enforcement is honest about its limits, and the UI says so: it
 * runs from the app (foreground refresh + background service loop),
 * so it needs the supervisor (accounting samples) and the app
 * background service alive. If both die, an exceeded quota simply
 * stops being re-asserted; a throttle already applied stays until
 * the next evaluation, clear, or manual remove. Download throttles
 * at 100% like the engine; upload is counted only, no upload action
 * (same as the engine, policed-traffic lower bound).
 *
 * A device app-quota and an engine quota are mutually exclusive
 * (setting one clears the other in the UI).
 *
 * Timer/block safety (audit M14, mirroring quotas.sh): every
 * quota-driven apply/remove runs with SCGKEG_TIMER_INTERNAL=1, so it
 * can never cancel a running timer record, and firing/re-asserting
 * is DEFERRED while a device/global timer is running or a soft
 * block (recorded 1 kbit/s, throttle above it) is in force — the
 * timer/block owns the rate until it ends, then the next evaluation
 * fires. Restoring is likewise deferred while a timer runs, and a
 * restore never overwrites a rate that is neither the quota throttle
 * nor the recorded previous rate: a real limit the user set after
 * the throttle fired (or a block) is kept, not erased (audit H7).
 *
 * Clear safety (audit H7/M13): counting classes are removed only
 * when the recorded rate is still exactly the unlimited counting
 * ceiling and no timer is running (down) — a real limit set later
 * is never deleted by clearing a quota. Clearing an ACTIVE quota
 * whose restore cannot be verified yet (device offline, timer
 * running, restore failed) keeps the record as clearPending: it no
 * longer fires or counts, evaluateAll retries the restore/cleanup
 * until it is verified, and only then is the record deleted, so a
 * throttle is never stranded with nothing left to lift it.
 */
object AppQuota {

    /** key = lowercase MAC, or "global". */
    data class Conf(
        val key: String,
        val periodDays: Int,
        val downBytes: Long,
        val upBytes: Long,
        val throttleKbps: Long,
        val startEpochDay: Long,
        val active: Boolean,
        val prevKbps: Long,      // -1 = no limit / counting class
        val countingDown: Boolean,
        val countingUp: Boolean,
        /** User cleared this quota but the restore/cleanup is not
         *  verified yet; the record is only a restore obligation. */
        val clearPending: Boolean = false
    )

    /** Anchored (not calendar) window data for the UI (audit L7):
     *  the window starts on the day the quota was set (UTC), rolls
     *  forward whole [Conf.periodDays] periods, and usage earlier
     *  on the anchor day is included. [resetDate] is the first day
     *  of the next window. */
    data class WindowInfo(
        val key: String,
        val periodDays: Int,
        val startEpochDay: Long,
        val resetEpochDay: Long,
        val startDate: LocalDate,
        val resetDate: LocalDate,
        val anchored: Boolean = true
    )

    /** Audit L8: firing would RAISE the current real limit. */
    data class ThrottleWarning(
        val key: String,
        val throttleKbps: Long,
        val currentKbps: Long,
        val widensLimit: Boolean
    )

    /** Per-quota outcome of one evaluation pass. [failure] is an
     *  attempted install/apply/restore that did not verify;
     *  [deferred] is timer/block/offline ownership, retried later. */
    data class QuotaEval(
        val key: String,
        val log: String,
        val failure: Boolean = false,
        val deferred: Boolean = false
    )

    data class EvalOutcome(
        val log: String,
        val perQuota: List<QuotaEval>
    ) {
        val failures: Int get() = perQuota.count { it.failure }
        fun forKey(key: String): QuotaEval? =
            perQuota.firstOrNull { it.key == key }
    }

    private const val PREFIX = "appquota:"
    const val MAX_DAYS = 60
    const val UNLIMITED_KBPS = 100000L // engine counting ceiling
    const val SOFT_BLOCK_KBPS = 1L

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences("scgkeg", Context.MODE_PRIVATE)

    fun todayEpochDay(): Long =
        LocalDate.now(ZoneOffset.UTC).toEpochDay()

    fun isValidKey(key: String): Boolean =
        key == "global" ||
            key.matches(Regex("[0-9a-f]{2}(:[0-9a-f]{2}){5}"))

    fun get(context: Context, key: String): Conf? {
        val raw = prefs(context).getString(PREFIX + key, null) ?: return null
        val f = raw.split('|')
        if (f.size < 9) return null
        return Conf(
            key,
            f[0].toIntOrNull() ?: return null,
            f[1].toLongOrNull() ?: 0,
            f[2].toLongOrNull() ?: 0,
            f[3].toLongOrNull() ?: 0,
            f[4].toLongOrNull() ?: todayEpochDay(),
            f[5] == "1",
            f[6].toLongOrNull() ?: -1,
            f[7] == "1",
            f[8] == "1",
            // Field 10 added later; old records simply lack it.
            f.getOrNull(9) == "1"
        )
    }

    fun all(context: Context): List<Conf> =
        prefs(context).all.keys
            .filter { it.startsWith(PREFIX) }
            .mapNotNull { get(context, it.removePrefix(PREFIX)) }

    /** Quotas the UI should show as set (excludes clear-pending
     *  restore obligations, which are not quotas any more). */
    fun visible(context: Context): List<Conf> =
        all(context).filter { !it.clearPending }

    fun pendingClears(context: Context): List<Conf> =
        all(context).filter { it.clearPending }

    private fun encode(c: Conf): String =
        "${c.periodDays}|${c.downBytes}|${c.upBytes}|${c.throttleKbps}|" +
            "${c.startEpochDay}|${if (c.active) 1 else 0}|${c.prevKbps}|" +
            "${if (c.countingDown) 1 else 0}|" +
            "${if (c.countingUp) 1 else 0}|" +
            "${if (c.clearPending) 1 else 0}"

    private fun save(context: Context, c: Conf) {
        prefs(context).edit().putString(PREFIX + c.key, encode(c)).apply()
    }

    /** Window start after rolling whole periods forward to today. */
    fun rolledStart(c: Conf, today: Long = todayEpochDay()): Long {
        if (c.periodDays <= 0 || today < c.startEpochDay + c.periodDays)
            return c.startEpochDay
        val periods = (today - c.startEpochDay) / c.periodDays
        return c.startEpochDay + periods * c.periodDays
    }

    fun windowInfo(c: Conf, today: Long = todayEpochDay()): WindowInfo {
        val start = rolledStart(c, today)
        val reset = start + c.periodDays.coerceAtLeast(1)
        return WindowInfo(
            c.key, c.periodDays, start, reset,
            LocalDate.ofEpochDay(start), LocalDate.ofEpochDay(reset))
    }

    /** True when [kbps] is the counting ceiling, not a real limit:
     *  the UI must not display/prefill it as a user limit (L8). */
    fun isCountingRate(kbps: Long?): Boolean = kbps == UNLIMITED_KBPS

    /** The rate to display as the user's limit, or null when the
     *  recorded rate is only this quota's counting class. */
    fun displayRateKbps(c: Conf?, currentKbps: Long?): Long? =
        if (currentKbps == null || isCountingRate(currentKbps)) null
        else currentKbps

    /** Pure warning check (L8): null when firing cannot widen. */
    fun throttleWarning(c: Conf, currentKbps: Long?): ThrottleWarning? {
        if (currentKbps == null || currentKbps <= 0 ||
            isCountingRate(currentKbps) || c.throttleKbps <= currentKbps)
            return null
        return ThrottleWarning(c.key, c.throttleKbps, currentKbps, true)
    }

    /** Live variant: reads the recorded current rate first. */
    fun throttleWarningLive(shell: Shell, c: Conf,
                            ip: String?): ThrottleWarning? {
        val current = if (c.key == "global") globalKbps(shell)
            else ip?.let { devicePolicyKbps(shell, it) }
        return throttleWarning(c, current)
    }

    /** Usage (down, up) bytes inside the current window, from the
     *  engine's daily rows text. */
    fun usage(c: Conf, dailyRows: String,
              today: Long = todayEpochDay()): Pair<Long, Long> {
        val start = rolledStart(c, today)
        var down = 0L
        var up = 0L
        for (line in dailyRows.lines()) {
            val f = line.split('|')
            if (f.size < 4) continue
            val day = try {
                LocalDate.parse(f[0].trim()).toEpochDay()
            } catch (_: Exception) { continue }
            if (day < start || day > today) continue
            if (c.key == "global") {
                // day|iface|rx|tx — tx to clients = download.
                down += f[3].trim().toLongOrNull() ?: 0
                up += f[2].trim().toLongOrNull() ?: 0
            } else {
                if (f[1].trim().lowercase() != c.key) continue
                down += f[2].trim().toLongOrNull() ?: 0
                up += f[3].trim().toLongOrNull() ?: 0
            }
        }
        return down to up
    }

    // ---- engine access ----------------------------------------------------

    /**
     * Runs an engine script exactly like Engine.run, plus
     * SCGKEG_TIMER_INTERNAL=1 (the quotas.sh qos() pattern): a
     * quota-driven apply/remove must never cancel a timer record.
     * Args are built only from validated IPs/rates in this file.
     */
    private fun runInternal(shell: Shell, script: String,
                            args: String): ShellResult {
        require(script.matches(Regex("[a-z_]+\\.sh"))) { "bad script" }
        require(!args.contains(Regex("[;|&`$\\\\\\n]"))) { "bad args" }
        val env = "SCGKEG_TIMER_INTERNAL=1 " +
            "SCGKEG_ROOT=${Engine.ENGINE_DIR} " +
            "SCGKEG_STATE_DIR=${Engine.STATE_DIR} " +
            "SCGKEG_CONFIG_DIR=${Engine.STATE_DIR}/config " +
            "SCGKEG_DATA_DIR=${Engine.STATE_DIR}/data " +
            "SCGKEG_RUN_DIR=${Engine.STATE_DIR}/run " +
            "SCGKEG_LOG_DIR=${Engine.STATE_DIR}/log"
        return shell.exec(
            "$env /system/bin/sh ${Engine.ENGINE_DIR}/scripts/$script $args",
            timeoutSec = 60)
    }

    private fun devicePolicyKbps(shell: Shell, ip: String): Long? {
        val r = shell.exec(
            "awk -F'|' -v ip=$ip '\$1==ip{print \$2; exit}' " +
                "${Engine.STATE_DIR}/data/qos.devices 2>/dev/null",
            timeoutSec = 15)
        return r.output.trim().toLongOrNull()
    }

    private fun deviceUpKbps(shell: Shell, ip: String): Long? {
        val r = shell.exec(
            "awk -F'|' -v ip=$ip '\$1==ip{print \$2; exit}' " +
                "${Engine.STATE_DIR}/data/qos.devices.up 2>/dev/null",
            timeoutSec = 15)
        return r.output.trim().toLongOrNull()
    }

    private fun globalKbps(shell: Shell): Long? {
        val r = shell.exec(
            "sed -n 's/^LIMIT_KPS=//p' " +
                "${Engine.STATE_DIR}/data/global.conf 2>/dev/null | head -n 1",
            timeoutSec = 15)
        return r.output.trim().toLongOrNull()?.takeIf { it > 0 }
    }

    private fun ipForMac(shell: Shell, mac: String): String? {
        val r = Engine.run(shell, "device_manager.sh", "list")
        for (line in r.output.lines()) {
            val f = line.split('|')
            if (f.size >= 3 && f[2].trim().lowercase() == mac)
                return f[1].trim().takeIf { it.matches(Regex("[0-9.]+")) }
        }
        return null
    }

    /**
     * Running timer records, scope|key, from data/timers.conf
     * (scope|key|expires_epoch|action|previous|rate). Expired rows
     * the supervisor has not consumed yet do not count, matching
     * quotas.sh quota_timer_for_ip.
     */
    private fun runningTimers(shell: Shell): Set<String> {
        val r = shell.exec(
            "cat ${Engine.STATE_DIR}/data/timers.conf 2>/dev/null",
            timeoutSec = 15)
        val now = System.currentTimeMillis() / 1000
        return r.output.lines().mapNotNull { line ->
            val f = line.split('|')
            if (f.size >= 3 && (f[2].trim().toLongOrNull() ?: 0) > now)
                "${f[0].trim()}|${f[1].trim()}" else null
        }.toSet()
    }

    private fun timerRunning(timers: Set<String>, c: Conf,
                             ip: String?): Boolean =
        if (c.key == "global") "global|global" in timers
        else ip != null && "device|$ip" in timers

    /** Soft block in force that firing would lift (M14). A throttle
     *  of 1 kbit/s itself is the block rate, so it never "lifts". */
    private fun blockInForce(c: Conf, currentKbps: Long?): Boolean =
        currentKbps == SOFT_BLOCK_KBPS && c.throttleKbps > SOFT_BLOCK_KBPS

    // ---- set / clear --------------------------------------------------------

    /**
     * Sets (or edits) an app quota. Editing amounts/throttle with
     * the same period keeps the window anchor; a new period
     * re-anchors to today. The quota is saved, then evaluated once
     * (counting-class install + immediate throttle if already over).
     * Returns a REAL failure (exit 1) when a counting install or the
     * throttle apply was attempted and did not verify — the quota
     * stays saved and evaluateAll keeps retrying, and the log says
     * so. Device offline / timer / block deferral is not a failure:
     * it is logged as pending and installs/fires when possible.
     * Blocking; background thread.
     */
    fun set(context: Context, shell: Shell, key: String, periodDays: Int,
            downBytes: Long, upBytes: Long, throttleKbps: Long,
            ip: String?): ShellResult {
        val k = key.lowercase()
        if (!isValidKey(k) || periodDays !in 1..MAX_DAYS ||
            downBytes < 0 || upBytes < 0 ||
            (downBytes > 0 && throttleKbps <= 0))
            return ShellResult(2, "app quota refused: invalid values " +
                "for $key (period 1..$MAX_DAYS days, throttle > 0)")
        val existing = get(context, k)
        val start = if (existing != null && !existing.clearPending &&
            existing.periodDays == periodDays) existing.startEpochDay
            else todayEpochDay()
        val conf = Conf(
            k, periodDays, downBytes, upBytes, throttleKbps, start,
            // Re-setting over a clear-pending/active record keeps the
            // restore obligation (active + recorded previous rate).
            existing?.active ?: false,
            existing?.prevKbps ?: -1,
            existing?.countingDown ?: false,
            existing?.countingUp ?: false,
            clearPending = false)
        save(context, conf)
        val log = StringBuilder()
        val w = windowInfo(conf)
        log.append("app quota set for $k: ${periodDays}d down=" +
            "$downBytes up=$upBytes throttle=${throttleKbps}kbit/s " +
            "(app-enforced); window ${w.startDate} to ${w.resetDate} " +
            "UTC (anchored to the set day, resets ${w.resetDate})\n")
        throttleWarningLive(shell, conf, ip)?.let {
            log.append("warning: throttle ${it.throttleKbps}kbit/s is " +
                "higher than the current limit ${it.currentKbps}kbit/s; " +
                "when this quota fires it will RAISE the limit\n")
        }
        if (k != "global" && ip == null)
            log.append("device offline: counting class and any " +
                "throttle install when it returns\n")
        val outcome = evaluateAllDetailed(context, shell)
        val mine = outcome.forKey(k)
        if (mine != null && mine.log.isNotBlank())
            log.append(mine.log).append('\n')
        val failed = mine?.failure == true
        if (failed)
            log.append("app quota $k is saved but NOT fully installed; " +
                "it retries on every evaluation\n")
        return ShellResult(if (failed) 1 else 0,
            log.toString().trim())
    }

    private enum class RestoreResult {
        RESTORED, KEPT_CURRENT, DEFERRED, FAILED
    }

    private data class RestoreOutcome(
        val result: RestoreResult, val message: String)

    /**
     * Lifts an active throttle back to the recorded previous rate,
     * verified by read-back. Never overwrites a later real limit or
     * block (recorded rate neither throttle nor previous = kept),
     * never cancels a timer (deferred while one runs, internal env
     * on the apply), and on failure/deferral the caller keeps the
     * record so the restore is retried, never forgotten.
     */
    private fun restore(context: Context, shell: Shell, c: Conf,
                        ip: String?, timers: Set<String>): RestoreOutcome {
        if (timerRunning(timers, c, ip))
            return RestoreOutcome(RestoreResult.DEFERRED,
                "app quota ${c.key}: restore deferred, a timer is " +
                    "running and owns the rate")
        if (c.key != "global" && ip == null)
            return RestoreOutcome(RestoreResult.DEFERRED,
                "app quota ${c.key}: device offline, restore deferred")
        val current = if (c.key == "global") globalKbps(shell)
            else devicePolicyKbps(shell, ip!!)
        val prev = c.prevKbps.takeIf { it > 0 && it != UNLIMITED_KBPS }
        if (current != c.throttleKbps && current != prev) {
            // A later manual limit/block (or a manual clear) owns
            // the rate now; erasing it would be audit H7 again.
            save(context, c.copy(active = false, prevKbps = -1,
                countingDown = false))
            return RestoreOutcome(RestoreResult.KEPT_CURRENT,
                "app quota ${c.key} lifted: current rate " +
                    "${current?.toString() ?: "none"}kbit/s was set " +
                    "after the throttle and is kept")
        }
        if (current == prev) {
            save(context, c.copy(active = false, prevKbps = -1,
                countingDown = c.countingDown && prev == UNLIMITED_KBPS))
            return RestoreOutcome(RestoreResult.RESTORED,
                "app quota ${c.key} lifted: already at " +
                    "${prev?.toString() ?: "no limit"}")
        }
        val out = when {
            c.key == "global" && prev != null -> runInternal(shell,
                "qos_engine.sh", "apply-global ${prev}k")
            c.key == "global" -> runInternal(shell,
                "qos_engine.sh", "clear-global")
            prev != null -> runInternal(shell,
                "device_manager.sh", "apply $ip ${prev}k")
            else -> runInternal(shell, "device_manager.sh", "remove $ip")
        }
        val after = if (c.key == "global") globalKbps(shell)
            else devicePolicyKbps(shell, ip!!)
        if (out.exitCode != 0 || after != prev)
            return RestoreOutcome(RestoreResult.FAILED,
                "app quota ${c.key}: restore FAILED " +
                    "(exit=${out.exitCode}, recorded=" +
                    "${after?.toString() ?: "none"}, wanted=" +
                    "${prev?.toString() ?: "none"}): " +
                    out.output.trim())
        save(context, c.copy(active = false, prevKbps = -1,
            countingDown = false))
        return RestoreOutcome(RestoreResult.RESTORED,
            "app quota ${c.key} lifted: ${out.output.trim()}")
    }

    /**
     * Removes this quota's counting classes, guarded exactly like
     * quotas.sh: only when the recorded rate is still the unlimited
     * counting ceiling (and no timer runs, download side). A real
     * limit set later is kept and named. Returns (done, message);
     * done=false means retry later (offline/timer/remove failed).
     */
    private fun removeCounting(context: Context, shell: Shell, c: Conf,
                               ip: String?,
                               timers: Set<String>): Pair<Boolean, String> {
        if (c.key == "global" || (!c.countingDown && !c.countingUp))
            return true to ""
        if (ip == null)
            return false to "app quota ${c.key}: device offline, " +
                "counting-class cleanup deferred"
        val log = StringBuilder()
        var done = true
        var countingDown = c.countingDown
        var countingUp = c.countingUp
        if (c.countingDown) {
            val recorded = devicePolicyKbps(shell, ip)
            when {
                recorded == null -> countingDown = false
                recorded == UNLIMITED_KBPS &&
                    timerRunning(timers, c, ip) -> {
                    done = false
                    log.append("counting class kept for now: a timer " +
                        "is running\n")
                }
                recorded == UNLIMITED_KBPS -> {
                    val r = runInternal(shell, "device_manager.sh",
                        "remove $ip")
                    if (r.exitCode == 0 &&
                        devicePolicyKbps(shell, ip) == null) {
                        countingDown = false
                        log.append("counting class removed: " +
                            r.output.trim() + "\n")
                    } else {
                        done = false
                        log.append("counting class removal FAILED: " +
                            r.output.trim() + "\n")
                    }
                }
                else -> {
                    // Real later limit (H7): never erase it.
                    countingDown = false
                    log.append("counting class already replaced by a " +
                        "real limit ${recorded}kbit/s; kept\n")
                }
            }
        }
        if (c.countingUp) {
            val recordedUp = deviceUpKbps(shell, ip)
            when {
                recordedUp == null -> countingUp = false
                recordedUp == UNLIMITED_KBPS -> {
                    val r = runInternal(shell, "qos_engine.sh",
                        "remove-device-up $ip")
                    if (r.exitCode == 0 &&
                        deviceUpKbps(shell, ip) == null) {
                        countingUp = false
                        log.append("counting upload filter removed: " +
                            r.output.trim() + "\n")
                    } else {
                        done = false
                        log.append("counting upload filter removal " +
                            "FAILED: " + r.output.trim() + "\n")
                    }
                }
                else -> {
                    countingUp = false
                    log.append("counting upload filter already " +
                        "replaced by a real limit ${recordedUp}kbit/s; " +
                        "kept\n")
                }
            }
        }
        if (countingDown != c.countingDown || countingUp != c.countingUp)
            save(context, c.copy(countingDown = countingDown,
                countingUp = countingUp))
        return done to log.toString().trim()
    }

    /**
     * Clears an app quota, lifting an active throttle first.
     * Exit 0 only when the record is really gone. When the restore
     * or counting cleanup cannot be verified yet (offline, timer,
     * failure) the record stays as clearPending, exit is 1, and
     * evaluateAll finishes the clear later — the throttle is never
     * stranded (M13) and a later real limit is never erased (H7).
     */
    fun clear(context: Context, shell: Shell, key: String,
              ip: String?): ShellResult {
        val k = key.lowercase()
        val c = get(context, k)
            ?: return ShellResult(0, "no app quota for $k")
        val timers = runningTimers(shell)
        val log = StringBuilder()
        var cur = c
        if (cur.active) {
            val r = restore(context, shell, cur, ip, timers)
            log.append(r.message).append('\n')
            if (r.result == RestoreResult.DEFERRED ||
                r.result == RestoreResult.FAILED) {
                save(context, cur.copy(clearPending = true))
                log.append("app quota $k clear is pending: the " +
                    "record is kept until the restore is verified")
                return ShellResult(1, log.toString().trim())
            }
            cur = get(context, k) ?: cur.copy(active = false)
        }
        val (countingDone, countingLog) =
            removeCounting(context, shell, cur, ip, timers)
        if (countingLog.isNotBlank()) log.append(countingLog).append('\n')
        if (!countingDone) {
            val latest = get(context, k) ?: cur
            save(context, latest.copy(clearPending = true,
                active = false))
            log.append("app quota $k clear is pending: the record " +
                "is kept until cleanup is verified")
            return ShellResult(1, log.toString().trim())
        }
        prefs(context).edit().remove(PREFIX + k).apply()
        log.append("app quota cleared for $k")
        return ShellResult(0, log.toString().trim())
    }

    /** Quota definitions safe to export: clear-pending obligations
     *  never travel, and enforcement state (active/previous/
     *  counting) is reset — the receiving phone records its own
     *  previous rate when the quota fires there. */
    fun exportable(context: Context): List<Conf> =
        visible(context).map {
            it.copy(active = false, prevKbps = -1,
                countingDown = false, countingUp = false,
                clearPending = false)
        }

    /**
     * Deletes every app-quota record, returning how many there
     * were. ONLY for fresh-start after the engine policy clears
     * have already succeeded (global + per-device limits removed),
     * so no throttle/counting class is left behind by dropping the
     * records. Never call this as a standalone clear.
     */
    fun clearAllRecords(context: Context): Int {
        val keys = prefs(context).all.keys
            .filter { it.startsWith(PREFIX) }
        val e = prefs(context).edit()
        for (key in keys) e.remove(key)
        e.commit()
        return keys.size
    }

    /**
     * Import replace (M12): existing quotas are cleared through
     * the guarded [clear] first (a later real limit is kept; an
     * unverifiable restore stays clearPending), then the imported
     * definitions are saved. An imported key whose old restore is
     * still pending is skipped and reported as a failure rather
     * than overwriting the restore obligation.
     */
    fun replaceAll(context: Context, shell: Shell,
                   imported: List<Conf>): ShellResult {
        val log = StringBuilder()
        var failures = 0
        for (old in all(context)) {
            val ip = if (old.key == "global") null
                else ipForMac(shell, old.key)
            val r = clear(context, shell, old.key, ip)
            if (r.output.isNotBlank())
                log.append(r.output.trim()).append('\n')
        }
        val e = prefs(context).edit()
        var saved = 0
        for (conf in imported) {
            val pending = get(context, conf.key)
            if (pending?.clearPending == true) {
                failures++
                log.append("app quota ${conf.key} NOT imported: the " +
                    "previous quota's restore is still pending\n")
                continue
            }
            e.putString(PREFIX + conf.key, encode(conf.copy(
                active = false, prevKbps = -1, countingDown = false,
                countingUp = false, clearPending = false)))
            saved++
        }
        if (!e.commit()) failures++
        val keptPending = pendingClears(context).size
        log.append("app quotas replaced: $saved imported" +
            if (keptPending > 0)
                ", $keptPending pending clear(s) kept for restore"
            else "")
        return ShellResult(if (failures == 0) 0 else 1,
            log.toString().trim())
    }

    // ---- evaluation ---------------------------------------------------------

    /**
     * Installs counting classes for a device quota with no policy
     * yet, so analytics actually counts its traffic — including a
     * quota set while the device was offline, once it returns
     * (M13, like quotas.sh quota_ensure_counting). Never installs
     * over a running timer (the timed rate already counts, and an
     * unlimited class would lift it). Returns (conf, log, failure).
     */
    private fun ensureCounting(context: Context, shell: Shell, c: Conf,
                               ip: String?,
                               timers: Set<String>): Triple<Conf, String, Boolean> {
        if (c.key == "global" || ip == null) return Triple(c, "", false)
        if (timerRunning(timers, c, ip)) return Triple(c, "", false)
        var cur = c
        val log = StringBuilder()
        var failure = false
        if (cur.downBytes > 0 && !cur.active &&
            devicePolicyKbps(shell, ip) == null) {
            val r = runInternal(shell, "qos_engine.sh",
                "apply-device $ip ${UNLIMITED_KBPS}k")
            if (r.exitCode == 0 &&
                devicePolicyKbps(shell, ip) == UNLIMITED_KBPS) {
                cur = cur.copy(countingDown = true)
                log.append("counting class installed\n")
            } else {
                failure = true
                log.append("counting class install FAILED: " +
                    r.output.trim() + "\n")
            }
        }
        if (cur.upBytes > 0 && deviceUpKbps(shell, ip) == null) {
            val r = runInternal(shell, "qos_engine.sh",
                "apply-device-up $ip ${UNLIMITED_KBPS}k")
            if (r.exitCode == 0 &&
                deviceUpKbps(shell, ip) == UNLIMITED_KBPS) {
                cur = cur.copy(countingUp = true)
                log.append("counting upload filter installed\n")
            } else {
                failure = true
                log.append("counting upload filter install FAILED: " +
                    r.output.trim() + "\n")
            }
        }
        if (cur != c) save(context, cur)
        return Triple(cur, log.toString().trim(), failure)
    }

    /**
     * Evaluates every app quota once: finish pending clears, roll
     * the window, install counting classes for devices that have
     * returned, sum usage, fire/re-assert the download throttle at
     * 100% (deferred while a timer/block owns the rate), restore
     * below it. Blocking; background thread.
     */
    fun evaluateAllDetailed(context: Context, shell: Shell): EvalOutcome {
        val confs = all(context)
        if (confs.isEmpty()) return EvalOutcome("", emptyList())
        val timers = runningTimers(shell)
        val today = todayEpochDay()
        var deviceRows: String? = null
        var globalRows: String? = null
        val results = mutableListOf<QuotaEval>()
        for (orig in confs) {
            val log = StringBuilder()
            var failure = false
            var deferred = false
            var c = orig
            val ip = if (c.key == "global") null
                else ipForMac(shell, c.key)

            if (c.clearPending) {
                // Restore obligation only: never fires/counts again.
                val r = clear(context, shell, c.key, ip)
                if (r.output.isNotBlank())
                    log.append(r.output.trim()).append('\n')
                if (r.exitCode != 0) deferred = true
                results += QuotaEval(c.key, log.toString().trim(),
                    failure = false, deferred = deferred)
                continue
            }

            val rolled = rolledStart(c, today)
            if (rolled != c.startEpochDay) {
                if (c.active) {
                    val r = restore(context, shell, c, ip, timers)
                    log.append(r.message).append('\n')
                    if (r.result == RestoreResult.FAILED) failure = true
                    if (r.result == RestoreResult.DEFERRED)
                        deferred = true
                    c = get(context, c.key) ?: c
                }
                c = c.copy(startEpochDay = rolled)
                save(context, c)
                val w = windowInfo(c, today)
                log.append("app quota ${c.key}: new ${c.periodDays}d " +
                    "period started ${w.startDate}, resets " +
                    "${w.resetDate} UTC\n")
            }

            val (counted, countingLog, countingFailed) =
                ensureCounting(context, shell, c, ip, timers)
            c = counted
            if (countingLog.isNotBlank())
                log.append(countingLog).append('\n')
            if (countingFailed) failure = true
            if (c.key != "global" && ip == null &&
                (c.downBytes > 0 || c.upBytes > 0)) {
                deferred = true
                log.append("app quota ${c.key}: device offline, " +
                    "counting/throttle pending its return\n")
            }

            val rows = if (c.key == "global") {
                if (globalRows == null) globalRows = shell.exec(
                    "cat ${Engine.STATE_DIR}/data/analytics.daily " +
                        "2>/dev/null", timeoutSec = 15).output
                globalRows!!
            } else {
                if (deviceRows == null) deviceRows = shell.exec(
                    "cat ${Engine.STATE_DIR}/data/analytics.devices " +
                        "2>/dev/null", timeoutSec = 15).output
                deviceRows!!
            }
            val (downUsed, _) = usage(c, rows, today)
            val exceeded = c.downBytes > 0 && downUsed >= c.downBytes
            val current = if (c.key == "global") globalKbps(shell)
                else ip?.let { devicePolicyKbps(shell, it) }
            val timerOwns = timerRunning(timers, c, ip)
            val blockOwns = blockInForce(c, current)

            when {
                exceeded && (timerOwns || blockOwns) -> {
                    // M14: defer like the engine; the timer/block
                    // is never cancelled or lifted by a quota.
                    deferred = true
                    log.append("app quota ${c.key} over quota, " +
                        "throttle deferred: " +
                        (if (timerOwns) "a timer is running"
                         else "the device is blocked") +
                        "; it applies when that ends\n")
                }
                exceeded && !c.active -> {
                    if (c.key != "global" && ip == null) {
                        deferred = true
                        log.append("app quota ${c.key} over quota, " +
                            "throttle pending: device offline\n")
                    } else {
                        val prev = current
                            ?.takeIf { it != UNLIMITED_KBPS } ?: -1
                        val r = if (c.key == "global")
                            runInternal(shell, "qos_engine.sh",
                                "apply-global ${c.throttleKbps}k")
                        else runInternal(shell, "device_manager.sh",
                            "apply $ip ${c.throttleKbps}k")
                        val after = if (c.key == "global")
                            globalKbps(shell)
                        else devicePolicyKbps(shell, ip!!)
                        if (r.exitCode == 0 && after == c.throttleKbps) {
                            save(context, c.copy(active = true,
                                prevKbps = prev))
                            log.append("app quota ${c.key} exceeded: " +
                                "download throttled to " +
                                "${c.throttleKbps}kbit/s\n")
                        } else {
                            failure = true
                            log.append("app quota ${c.key} exceeded " +
                                "but throttle FAILED " +
                                "(exit=${r.exitCode}, recorded=" +
                                "${after?.toString() ?: "none"}): " +
                                r.output.trim() + "\n")
                        }
                    }
                }
                exceeded && c.active -> {
                    // Re-assert: a manual change does not silently
                    // lift an exceeded quota; Clear quota is the
                    // escape. Timer/block deferral handled above.
                    if (current != c.throttleKbps) {
                        if (c.key != "global" && ip == null) {
                            deferred = true
                        } else {
                            val r = if (c.key == "global")
                                runInternal(shell, "qos_engine.sh",
                                    "apply-global ${c.throttleKbps}k")
                            else runInternal(shell,
                                "device_manager.sh",
                                "apply $ip ${c.throttleKbps}k")
                            val after = if (c.key == "global")
                                globalKbps(shell)
                            else devicePolicyKbps(shell, ip!!)
                            if (r.exitCode == 0 &&
                                after == c.throttleKbps)
                                log.append("app quota ${c.key}: " +
                                    "throttle re-asserted\n")
                            else {
                                failure = true
                                log.append("app quota ${c.key}: " +
                                    "throttle re-assert FAILED: " +
                                    r.output.trim() + "\n")
                            }
                        }
                    }
                }
                !exceeded && c.active -> {
                    val r = restore(context, shell, c, ip, timers)
                    log.append(r.message).append('\n')
                    if (r.result == RestoreResult.FAILED) failure = true
                    if (r.result == RestoreResult.DEFERRED)
                        deferred = true
                    if (r.result == RestoreResult.RESTORED ||
                        r.result == RestoreResult.KEPT_CURRENT) {
                        // Counting must resume in the same pass, not
                        // a cycle later, or usage goes uncounted.
                        val latest = get(context, c.key) ?: c
                        val (recounted, recountLog, recountFailed) =
                            ensureCounting(context, shell, latest, ip,
                                timers)
                        c = recounted
                        if (recountLog.isNotBlank())
                            log.append(recountLog).append('\n')
                        if (recountFailed) failure = true
                    }
                }
            }
            results += QuotaEval(c.key, log.toString().trim(),
                failure, deferred)
        }
        return EvalOutcome(
            results.map { it.log }.filter { it.isNotBlank() }
                .joinToString("\n"),
            results)
    }

    /** Log-only form kept for existing callers. */
    fun evaluateAll(context: Context, shell: Shell): String =
        evaluateAllDetailed(context, shell).log
}
