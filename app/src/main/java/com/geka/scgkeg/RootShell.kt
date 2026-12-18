package com.geka.scgkeg

import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.random.Random

data class ShellResult(val exitCode: Int, val output: String, val timedOut: Boolean = false)

/** A privileged command runner: direct su, or Shizuku running as root. */
interface Shell {
    fun exec(command: String, timeoutSec: Long = 30): ShellResult
}

/**
 * One long-lived `su` process. Commands are queued on a single thread and
 * delimited by a unique marker line carrying the exit code, so the app pays
 * the su startup cost once instead of per command (the old WebUI froze
 * 10-15 s per button largely because every read was a fresh root exec).
 *
 * Timeout contract (v0.3.15, audit H2): a timed-out command's whole
 * process tree is killed, not just the `su` client the app spawned.
 * The root shell's own pid is learned at session start; on timeout a
 * fresh `su -c` walks /proc from that pid and TERM/KILLs every
 * descendant plus the shell itself. Killing only the client would
 * leave the script running as root with nobody watching it — exactly
 * how a half-armed trial used to survive a UI timeout. The result is
 * still reported as timed out (state unknown), never as success, and
 * the executor is replaced so a thread stuck in a read cannot block
 * later commands. A command that never started (still queued) is
 * cancelled instead, without killing the healthy session.
 */
class RootShell : Shell {
    @Volatile private var executor = newExecutor()
    private val seq = AtomicLong(0)
    private val sessionToken =
        Random.nextLong().toString(16).replace("-", "x")

    @Volatile private var process: Process? = null
    @Volatile private var stdin: BufferedWriter? = null
    @Volatile private var stdout: BufferedReader? = null
    @Volatile private var rootShellPid: Long = -1

    @Volatile var available: Boolean? = null
        private set

    private fun newExecutor() = Executors.newSingleThreadExecutor { r ->
        Thread(r, "scgkeg-root").apply { isDaemon = true }
    }

    private fun ensureStarted(): Boolean {
        val p = process
        if (p != null && p.isAlive) return true
        return try {
            val proc = ProcessBuilder("su").redirectErrorStream(true).start()
            process = proc
            val w = BufferedWriter(OutputStreamWriter(proc.outputStream))
            val r = BufferedReader(InputStreamReader(proc.inputStream))
            stdin = w
            stdout = r
            // Learn the root shell's pid so a timeout can kill its
            // whole tree. This read happens on the executor thread;
            // if su is waiting on a permission prompt the caller's
            // timeout kills the session as before.
            val pidMarker = "__SCGKEG_PID_${sessionToken}__"
            w.write("echo $pidMarker:\$\$\n")
            w.flush()
            rootShellPid = -1
            while (true) {
                val line = r.readLine() ?: break
                if (line.startsWith("$pidMarker:")) {
                    rootShellPid =
                        line.substringAfterLast(':').trim().toLongOrNull() ?: -1
                    break
                }
                // Any banner noise before the marker is discarded.
            }
            proc.isAlive
        } catch (e: Exception) {
            process = null
            stdin = null
            stdout = null
            rootShellPid = -1
            false
        }
    }

    /**
     * Kill the session and every process under the root shell.
     * The app-uid client is destroyed directly; the root tree needs
     * root, so a short-lived `su -c` does the /proc walk. Bounded:
     * the helper itself is destroyed if it does not finish in 6 s.
     */
    private fun killSessionTree() {
        val client = process
        val rootPid = rootShellPid
        process = null
        stdin = null
        stdout = null
        rootShellPid = -1
        try { client?.destroyForcibly() } catch (_: Exception) {}
        if (rootPid <= 1) return
        val script = """
            root=$rootPid
            desc() {
              for d in /proc/[0-9]*; do
                p=${'$'}{d#/proc/}
                pp=${'$'}(awk '{sub(/^.*\) /,""); print ${'$'}2}' ${'$'}d/stat 2>/dev/null)
                if [ "${'$'}pp" = "${'$'}1" ]; then echo ${'$'}p; desc ${'$'}p; fi
              done
            }
            tree="${'$'}(desc ${'$'}root) ${'$'}root"
            kill -TERM ${'$'}tree 2>/dev/null
            sleep 1
            kill -KILL ${'$'}tree 2>/dev/null
            true
        """.trimIndent()
        try {
            val helper = ProcessBuilder("su", "-c", script)
                .redirectErrorStream(true).start()
            if (!helper.waitFor(6, TimeUnit.SECONDS)) {
                try { helper.destroyForcibly() } catch (_: Exception) {}
            }
        } catch (_: Exception) {
            // Best effort: the client is dead and the caller reports
            // state unknown; upload_methods' durable intent +
            // reconcile is the recovery path for anything left.
        }
    }

    /** Blocking; call from a background thread. */
    override fun exec(command: String, timeoutSec: Long): ShellResult {
        val started = AtomicBoolean(false)
        val future = executor.submit<ShellResult> {
            started.set(true)
            execLocked(command)
        }
        return try {
            future.get(timeoutSec, TimeUnit.SECONDS)
        } catch (e: TimeoutException) {
            if (!started.get()) {
                // Still queued behind another command: cancel it so
                // it never runs late, keep the healthy session.
                future.cancel(false)
                ShellResult(-1,
                    "timed out after ${timeoutSec}s waiting for the root " +
                        "shell queue; command was cancelled before it ran",
                    timedOut = true)
            } else {
                // Kill the whole root process tree so no orphaned
                // script keeps mutating state unwatched, and swap
                // the executor in case its thread is stuck reading.
                killSessionTree()
                val old = executor
                executor = newExecutor()
                old.shutdownNow()
                ShellResult(-1,
                    "timed out after ${timeoutSec}s; root process tree " +
                        "killed, result unknown - verify state before retrying",
                    timedOut = true)
            }
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            if (started.get()) killSessionTree()
            future.cancel(false)
            ShellResult(-1, "interrupted; result unknown", timedOut = true)
        } catch (e: Exception) {
            ShellResult(-1, "root shell error: ${e.message}")
        }
    }

    private fun execLocked(command: String): ShellResult {
        if (!ensureStarted()) {
            available = false
            return ShellResult(-1, "su could not be started (no root?)")
        }
        val id = seq.incrementAndGet()
        val marker = "__SCGKEG_DONE_${sessionToken}_${id}__"
        return try {
            val w = stdin!!
            w.write(command)
            w.write("\necho $marker:\$?\n")
            w.flush()
            val sb = StringBuilder()
            var truncated = false
            val reader = stdout!!
            while (true) {
                val line = reader.readLine()
                    ?: return ShellResult(-1, sb.toString() + "\n[root shell closed]").also {
                        killSessionTree()
                    }
                if (line.startsWith("$marker:")) {
                    val code = line.substringAfterLast(':').trim().toIntOrNull() ?: -1
                    val out = sb.toString().trimEnd('\n') +
                        if (truncated) "\n[output truncated at 1 MB]" else ""
                    return ShellResult(code, out)
                }
                if (sb.length < 1_000_000) {
                    sb.append(line).append('\n')
                } else {
                    truncated = true
                }
            }
            @Suppress("UNREACHABLE_CODE") ShellResult(-1, "")
        } catch (e: Exception) {
            killSessionTree()
            ShellResult(-1, "root shell I/O error: ${e.message}")
        }
    }

    /** Probes root once: uid must be 0. Result is cached in [available]. */
    fun probe(): Boolean {
        val r = exec("id -u", timeoutSec = 20)
        val ok = !r.timedOut && r.exitCode == 0 && r.output.trim() == "0"
        available = ok
        if (!ok) killSessionTree()
        return ok
    }
}
