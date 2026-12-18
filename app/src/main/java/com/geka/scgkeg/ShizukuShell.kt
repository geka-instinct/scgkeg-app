package com.geka.scgkeg

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.system.Os
import android.system.OsConstants
import rikka.shizuku.Shizuku
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * Shizuku path. The uid depends on how the user started the service:
 * shell uid 2000 (monitor-only: no CAP_NET_ADMIN, tc/iptables writes fail
 * with EPERM) or root uid 0 when Shizuku was started via root — then it
 * has full power and CAN run engine commands. The UI must read the actual
 * uid and never claim monitor-only when uid is 0 (GEKA's device runs
 * Shizuku as root, proven 2026-12-16).
 *
 * Timeout contract (v0.3.15, audit H2): every exec carries a timeout.
 * The AIDL interface has no timeout parameter, so the client prefixes
 * the command with a `#scgkeg-timeout=SECONDS` directive line that
 * [ShellUserService] strips and enforces in its own process: on
 * expiry it TERM/KILLs the command's whole process tree and returns
 * `[timed-out=1]`. The client additionally bounds the binder call
 * itself (timeout + 5 s grace) so a wedged service can never block
 * the caller forever; that path reports timed out / state unknown.
 */
object ShizukuShell {
    @Volatile private var service: IShellService? = null
    @Volatile private var binding = false
    @Volatile var lastError: String? = null
        private set

    const val MANAGER_PACKAGE = "moe.shizuku.manager"
    const val TIMEOUT_PREFIX = "#scgkeg-timeout="

    private val binderExecutor = Executors.newCachedThreadPool { r ->
        Thread(r, "scgkeg-shizuku").apply { isDaemon = true }
    }

    enum class State { NOT_INSTALLED, NOT_RUNNING, NOT_GRANTED, GRANTED }

    fun binderAlive(): Boolean = try { Shizuku.pingBinder() } catch (_: Throwable) { false }

    fun managerInstalled(context: Context): Boolean = try {
        context.packageManager.getPackageInfo(MANAGER_PACKAGE, 0); true
    } catch (_: Exception) { false }

    /**
     * Truthful state: binder presence decides running vs not; the manager
     * package check only distinguishes "not installed" from "installed but
     * service stopped". Never report NOT_RUNNING when a binder is alive.
     */
    fun state(context: Context): State = when {
        binderAlive() ->
            if (permissionGranted()) State.GRANTED else State.NOT_GRANTED
        managerInstalled(context) -> State.NOT_RUNNING
        else -> State.NOT_INSTALLED
    }

    fun permissionGranted(): Boolean = try {
        binderAlive() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (_: Throwable) { false }

    fun requestPermission(requestCode: Int) {
        try { Shizuku.requestPermission(requestCode) } catch (_: Throwable) {}
    }

    /** Blocking bind; call from a background thread. */
    fun bind(context: Context): Boolean {
        if (service != null) return true
        if (!permissionGranted() || binding) return service != null
        binding = true
        val latch = CountDownLatch(1)
        val conn = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                service = IShellService.Stub.asInterface(binder)
                latch.countDown()
            }
            override fun onServiceDisconnected(name: ComponentName?) {
                service = null
                knownUid = -1
            }
        }
        return try {
            val args = Shizuku.UserServiceArgs(
                ComponentName(context.packageName, ShellUserService::class.java.name)
            ).daemon(false).processNameSuffix("shizuku").version(1)
            Shizuku.bindUserService(args, conn)
            latch.await(10, TimeUnit.SECONDS)
            if (service == null) lastError = "bind timed out after 10s"
            service != null
        } catch (t: Throwable) {
            // NoClassDefFoundError etc. are Errors, not Exceptions: they
            // must surface as an explicit UI error, never crash the app.
            lastError = "${t.javaClass.simpleName}: ${t.message}"
            false
        } finally {
            binding = false
        }
    }

    /**
     * Blocking command in the Shizuku process (uid decides its power),
     * bounded by [timeoutSec]: the service kills the command tree at
     * the deadline, and the binder call itself is abandoned after a
     * 5 s grace. Either way the result is timedOut, never success.
     */
    fun exec(command: String, timeoutSec: Long = 30): ShellResult {
        val svc = service ?: return ShellResult(-1, "Shizuku service not bound")
        val bounded = timeoutSec.coerceIn(1, 3600)
        val wrapped = "$TIMEOUT_PREFIX$bounded\n$command"
        val future = binderExecutor.submit(Callable { svc.exec(wrapped) })
        val raw = try {
            future.get(bounded + 5, TimeUnit.SECONDS)
        } catch (e: TimeoutException) {
            future.cancel(false)
            // The service should have killed the command at the
            // deadline; if the binder still has not answered, treat
            // the service as wedged and force a rebind next time.
            service = null
            knownUid = -1
            return ShellResult(-1,
                "Shizuku exec timed out after ${bounded}s; command tree " +
                    "kill was requested in the service, result unknown - " +
                    "verify state before retrying",
                timedOut = true)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            future.cancel(false)
            return ShellResult(-1, "Shizuku exec interrupted; result unknown",
                timedOut = true)
        } catch (t: Throwable) {
            service = null
            knownUid = -1
            return ShellResult(-1,
                "Shizuku exec failed: ${t.javaClass.simpleName}: ${t.cause?.message ?: t.message}")
        }
        val timedOut = raw.contains("\n[timed-out=1]")
        val cleaned = raw.replace("\n[timed-out=1]", "")
        val idx = cleaned.lastIndexOf("\n[exit=")
        return if (idx >= 0) {
            val code = cleaned.substring(idx + 7).trimEnd(']').trim().toIntOrNull() ?: -1
            ShellResult(code, cleaned.substring(0, idx), timedOut = timedOut)
        } else {
            ShellResult(if (timedOut) -1 else 0, cleaned, timedOut = timedOut)
        }
    }

    /** Uid read bounded by a short binder timeout; -1 if unknown. */
    fun uid(): Int {
        val svc = service ?: return -1
        val future = binderExecutor.submit(Callable { svc.uid })
        return try {
            future.get(5, TimeUnit.SECONDS)
        } catch (_: Throwable) {
            future.cancel(false)
            -1
        }
    }

    @Volatile var knownUid: Int = -1
        private set

    /**
     * Binds (blocking, background thread) and records the real uid.
     * Returns the uid, or -1 when unavailable.
     */
    fun probeUid(context: Context): Int {
        if (!bind(context)) { knownUid = -1; return -1 }
        knownUid = uid()
        return knownUid
    }

    /** Engine-command runner, valid only when [knownUid] == 0. */
    val rootShell: Shell = object : Shell {
        override fun exec(command: String, timeoutSec: Long): ShellResult {
            // Hard guard: uid 2000 (shell) must never receive engine
            // commands, even if it was root when this shell was chosen
            // and Shizuku later restarted as shell. Re-read the live
            // uid (bounded) instead of trusting the cached one.
            val liveUid = uid()
            if (liveUid != 0) {
                knownUid = liveUid
                return ShellResult(-1,
                    "Shizuku is not running as root (uid=$liveUid); " +
                        "engine command not sent. Re-check privilege on the Dashboard.")
            }
            knownUid = 0
            return exec(command, timeoutSec)
        }
    }
}

/** Runs in the Shizuku-spawned process (uid 2000 shell, or 0 if Shizuku runs as root). */
class ShellUserService : IShellService.Stub {
    constructor() : super()
    @Suppress("unused") constructor(context: Context) : super()

    override fun exec(command: String): String {
        // Optional first-line timeout directive from ShizukuShell;
        // default bound so no command can run forever in here.
        var timeoutSec = 120L
        var body = command
        if (body.startsWith(ShizukuShell.TIMEOUT_PREFIX)) {
            val nl = body.indexOf('\n')
            if (nl > 0) {
                timeoutSec = body.substring(ShizukuShell.TIMEOUT_PREFIX.length, nl)
                    .trim().toLongOrNull()?.coerceIn(1, 3600) ?: 120L
                body = body.substring(nl + 1)
            }
        }
        return try {
            val proc = ProcessBuilder("/system/bin/sh", "-c", body)
                .redirectErrorStream(true).start()
            val out = StringBuilder()
            var truncated = false
            val reader = Thread {
                try {
                    proc.inputStream.bufferedReader().forEachLine { line ->
                        synchronized(out) {
                            if (out.length < 1_000_000) {
                                out.append(line).append('\n')
                            } else {
                                truncated = true
                            }
                        }
                    }
                } catch (_: Exception) {}
            }.apply { isDaemon = true; start() }
            val finished = proc.waitFor(timeoutSec, TimeUnit.SECONDS)
            if (!finished) {
                killProcessTree(proc)
                reader.join(2000)
                val text = synchronized(out) { out.toString() }.trimEnd('\n')
                return text +
                    (if (truncated) "\n[output truncated at 1 MB]" else "") +
                    "\n[exit=-2]\n[timed-out=1]"
            }
            reader.join(2000)
            val text = synchronized(out) { out.toString() }.trimEnd('\n')
            text + (if (truncated) "\n[output truncated at 1 MB]" else "") +
                "\n[exit=${proc.exitValue()}]"
        } catch (e: Exception) {
            "error: ${e.message}\n[exit=-1]"
        }
    }

    /**
     * TERM then KILL the command and every descendant, found by
     * walking /proc parent links. This process runs as the same uid
     * as the command (shell or root), so the kills are permitted.
     */
    private fun killProcessTree(proc: Process) {
        val rootPid = try {
            val m = proc.javaClass.getMethod("pid")
            (m.invoke(proc) as Number).toLong()
        } catch (_: Throwable) {
            -1L
        }
        val tree = mutableListOf<Long>()
        if (rootPid > 1) {
            tree.addAll(descendantsOf(rootPid))
            tree.add(rootPid)
        }
        for (pid in tree) signal(pid, OsConstants.SIGTERM)
        try { proc.destroy() } catch (_: Exception) {}
        try { proc.waitFor(1, TimeUnit.SECONDS) } catch (_: Exception) {}
        for (pid in tree) signal(pid, OsConstants.SIGKILL)
        try { proc.destroyForcibly() } catch (_: Exception) {}
        try { proc.waitFor(2, TimeUnit.SECONDS) } catch (_: Exception) {}
    }

    private fun signal(pid: Long, sig: Int) {
        try {
            Os.kill(pid.toInt(), sig)
        } catch (_: Throwable) {
            try {
                ProcessBuilder("kill", "-$sig", pid.toString())
                    .redirectErrorStream(true).start()
                    .waitFor(2, TimeUnit.SECONDS)
            } catch (_: Exception) {}
        }
    }

    private fun descendantsOf(rootPid: Long): List<Long> {
        val children = HashMap<Long, MutableList<Long>>()
        val procDir = File("/proc")
        val entries = procDir.listFiles() ?: return emptyList()
        for (entry in entries) {
            val pid = entry.name.toLongOrNull() ?: continue
            val stat = try {
                File(entry, "stat").readText()
            } catch (_: Exception) {
                continue
            }
            // comm is parenthesised and may contain spaces/parens;
            // ppid is the second field after the closing paren.
            val afterComm = stat.substringAfterLast(") ", "")
            val ppid = afterComm.split(' ').getOrNull(1)?.toLongOrNull()
                ?: continue
            children.getOrPut(ppid) { mutableListOf() }.add(pid)
        }
        val result = mutableListOf<Long>()
        val stack = mutableListOf(rootPid)
        while (stack.isNotEmpty()) {
            val current = stack.removeAt(stack.size - 1)
            for (child in children[current].orEmpty()) {
                result.add(child)
                stack.add(child)
            }
        }
        return result
    }

    override fun getUid(): Int = android.os.Process.myUid()

    override fun destroy() {
        System.exit(0)
    }
}
