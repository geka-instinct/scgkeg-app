package com.geka.scgkeg

import kotlin.math.abs

/**
 * Plain-language layer: turns raw engine/Shizuku output into a summary an
 * ordinary user understands — what it means, good/bad/normal, and what to
 * do — in Egyptian Arabic (default, GEKA is the user) or simple English.
 * Summaries are derived only from values actually parsed out of the
 * output; when parsing fails the summary says so plainly and the raw
 * verbatim text stays available under "technical details".
 */
object Plain {

    // ---- humanizers -------------------------------------------------------

    fun rateKbps(kbps: Double, ar: Boolean): String = when {
        kbps >= 1000 -> trimNum(kbps / 1000) + if (ar) " ميجابت/ثانية" else " Mbps"
        kbps >= 1 -> trimNum(kbps) + if (ar) " كيلوبت/ثانية" else " Kbps"
        else -> trimNum(kbps * 1000) + if (ar) " بت/ثانية" else " bps"
    }

    /** Parses engine rate tokens: 512, 512k, 1.5M, 256kbit/s, 2048 kbit/s. */
    fun parseRateKbps(token: String): Double? {
        val m = Regex("""([0-9]+(?:\.[0-9]+)?)\s*([kKmM])?(?:bit/s)?""")
            .matchEntire(token.trim()) ?: return null
        val v = m.groupValues[1].toDoubleOrNull() ?: return null
        return when (m.groupValues[2].lowercase()) {
            "m" -> v * 1000
            else -> v
        }
    }

    fun bytes(n: Long, ar: Boolean): String = when {
        n >= 1_000_000_000 -> trimNum(n / 1e9) + if (ar) " جيجا" else " GB"
        n >= 1_000_000 -> trimNum(n / 1e6) + if (ar) " ميجا" else " MB"
        n >= 1_000 -> trimNum(n / 1e3) + if (ar) " كيلوبايت" else " KB"
        else -> "$n" + if (ar) " بايت" else " B"
    }

    fun duration(sec: Long, ar: Boolean): String = when {
        sec <= 0 -> if (ar) "انتهى" else "expired"
        sec < 60 -> if (ar) "$sec ثانية" else "${sec}s"
        sec < 3600 -> {
            val m = sec / 60; val s = sec % 60
            if (ar) "$m دقيقة" + if (s > 0) " و$s ثانية" else ""
            else "${m}m" + if (s > 0) " ${s}s" else ""
        }
        sec < 86400 -> {
            val h = sec / 3600; val m = (sec % 3600) / 60
            if (ar) "$h ساعة" + if (m > 0) " و$m دقيقة" else ""
            else "${h}h" + if (m > 0) " ${m}m" else ""
        }
        else -> {
            val d = sec / 86400; val h = (sec % 86400) / 3600
            if (ar) "$d يوم" + if (h > 0) " و$h ساعة" else ""
            else "${d}d" + if (h > 0) " ${h}h" else ""
        }
    }

    private fun trimNum(v: Double): String =
        if (abs(v - v.toLong()) < 0.05) v.toLong().toString()
        else String.format(java.util.Locale.US, "%.1f", v)

    private fun kv(output: String, key: String): String? =
        Regex("""(?:^|[\s])${Regex.escape(key)}=([^\s]+)""")
            .find(output)?.groupValues?.get(1)

    private fun lineValue(output: String, prefix: String): String? =
        output.lineSequence().firstOrNull { it.startsWith(prefix) }
            ?.substringAfter(':')?.trim()

    // ---- generic entry: dispatch by the label the UI ran ------------------

    fun explain(label: String, result: ShellResult, ar: Boolean): String {
        val out = result.output
        val l = label.lowercase()
        if (result.timedOut) return if (ar)
            "⏳ العملية أخدت وقت طويل وما خلصتش، فالحالة مش معروفة. جرّب تاني، ولو اتكررت افتح التفاصيل التقنية."
        else "⏳ This took too long and did not finish, so the state is unknown. Try again; if it repeats, open the technical details."
        return try {
            when {
                l.contains("install engine") -> install(out, result.exitCode, ar)
                l.contains("shizuku") -> shizuku(out, result.exitCode, ar)
                l.contains("doctor") && !l.contains("portal") -> doctor(out, ar)
                l.contains("portal diagnose") -> portalDiagnose(out, ar)
                l.contains("portal status") -> portalStatus(out, ar)
                l.contains("portal list") -> portalList(out, ar)
                l.contains("portal pending") -> portalPending(out, ar)
                l.contains("trial-report") || l.contains("trial report") -> trialReport(out, ar)
                l.contains("trial-evidence") || l.contains("trial evidence") -> trialEvidence(out, ar)
                l.startsWith("portal ") -> portalAction(l, out, result.exitCode, ar)
                l.startsWith("upload ") -> uploadAction(l, out, result.exitCode, ar)
                l.contains("offload") -> offload(out, ar)
                l.contains("kernel-state") -> kernelState(out, ar)
                l.contains("connectivity") -> connectivity(out, ar)
                l.contains("traffic proof") -> proof(out, ar)
                l.contains("supervisor") -> supervisor(l, out, result.exitCode, ar)
                l.contains("timers list") -> timers(out, ar)
                l.contains("quotas list") -> quotas(out, ar)
                l.contains("quota usage") -> quotaUsage(out, result.exitCode, ar)
                l.contains("capabilities") -> capabilities(out, ar)
                l.contains("analytics history") -> analyticsHistory(out, ar)
                l.contains("analytics") -> analytics(out, ar)
                l.contains("engine log") -> log(out, ar)
                l.contains("diag export") -> diagExport(out, result.exitCode, ar)
                l.contains("database") -> database(l, out, result.exitCode, ar)
                l == "settings" -> settings(out, ar)
                l.startsWith("set ") -> settingSet(l, result.exitCode, ar)
                l.contains("module.prop") -> version(out, ar)
                l.contains("qos_engine.sh status") -> qosStatus(out, ar)
                else -> action(l, out, result.exitCode, ar)
            }
        } catch (_: Exception) {
            unparsed(ar)
        }
    }

    private fun unparsed(ar: Boolean): String = if (ar)
        "ℹ️ ما قدرناش نفسّر الناتج ده تلقائيًا. الناتج الخام موجود في التفاصيل التقنية تحت."
    else "ℹ️ We could not interpret this output automatically. The raw output is in the technical details below."

    private fun failed(ar: Boolean, what: String = ""): String = if (ar)
        "❌ العملية فشلت${if (what.isNotEmpty()) " ($what)" else ""}. السبب مكتوب في التفاصيل التقنية تحت."
    else "❌ This failed${if (what.isNotEmpty()) " ($what)" else ""}. The reason is in the technical details below."

    // ---- individual explainers --------------------------------------------

    private fun install(out: String, exit: Int, ar: Boolean): String = when {
        out.contains("ENGINE-OK") -> if (ar)
            "✅ المحرك اتثبّت بنجاح وكل خطوات التثبيت عدّت. التطبيق دلوقتي يقدر يتحكم في حدود الهوت سبوت."
        else "✅ The engine installed successfully; every install step passed. The app can now control hotspot limits."
        else -> {
            val step = Regex("""install failed at step "([^"]+)"""").find(out)?.groupValues?.get(1)
            if (ar) "❌ تثبيت المحرك فشل${step?.let { " في خطوة «$it»" } ?: ""}. صوّر التفاصيل التقنية وابعتها."
            else "❌ Engine install failed${step?.let { " at step \"$it\"" } ?: ""}. Screenshot the technical details and send them."
        }
    }

    /**
     * Shizuku monitor read. Fixture from GEKA's device (2026-12-16):
     * uid=0 (Shizuku started as root), wlan2 TetheredState lastError=0,
     * enableBpfOffload:true, gateway 192.168.1.1 on wlan0 REACHABLE.
     */
    fun shizuku(out: String, exit: Int, ar: Boolean): String {
        if (exit != 0 || !out.contains("uid=")) {
            return when {
                out.contains("not installed") -> if (ar)
                    "ℹ️ تطبيق Shizuku مش مثبّت على الجهاز. الروت المباشر لسه يقدر يدّي تحكم كامل."
                else "ℹ️ The Shizuku app is not installed. Direct root still gives full control."
                out.contains("not running") -> if (ar)
                    "⚠️ خدمة Shizuku مش شغالة. افتح تطبيق Shizuku وشغّل الخدمة، وبعدين ارجع هنا."
                else "⚠️ The Shizuku service is not running. Open the Shizuku app, start the service, then come back."
                out.contains("not authorized") -> if (ar)
                    "⚠️ Shizuku شغال بس لسه ما صرّحتش للتطبيق. دوس «Request Shizuku» ووافق."
                else "⚠️ Shizuku is running but this app is not authorized yet. Tap \"Request Shizuku\" and approve."
                else -> failed(ar)
            }
        }
        val uid = Regex("""uid=(\d+)""").find(out)?.groupValues?.get(1)?.toIntOrNull()
        val parts = mutableListOf<String>()
        when (uid) {
            0 -> parts += if (ar)
                "✅ Shizuku شغال بصلاحيات روت كاملة (uid=0)، يعني يقدر ينفّذ أوامر المحرك ويتحكم في الحدود زي الروت المباشر بالضبط."
            else "✅ Shizuku is running with full root power (uid=0), so it can run engine commands and control limits exactly like direct root."
            2000 -> parts += if (ar)
                "ℹ️ Shizuku شغال بصلاحية shell العادية (uid=2000): يقدر يقرأ الحالة بس، ومش يقدر يغيّر حدود السرعة. التحكم الكامل محتاج روت."
            else "ℹ️ Shizuku is running as shell (uid=2000): it can read state only and cannot change speed limits. Full control needs root."
            else -> parts += if (ar) "ℹ️ Shizuku شغال بـ uid=$uid."
            else "ℹ️ Shizuku is running with uid=$uid."
        }
        // Hotspot state from the tethering dump.
        val tethered = Regex("""(\w+).*TetheredState""").find(out)?.groupValues?.get(1)
        val lastError = Regex("""lastError=(\d+)""").find(out)?.groupValues?.get(1)?.toIntOrNull()
        when {
            tethered != null && (lastError == null || lastError == 0) -> parts += if (ar)
                "✅ الهوت سبوت شغال وسليم على $tethered."
            else "✅ The hotspot is on and healthy on $tethered."
            tethered != null -> parts += if (ar)
                "⚠️ الهوت سبوت شغال على $tethered بس آخر خطأ مسجل رقمه $lastError."
            else "⚠️ The hotspot is on $tethered but its last recorded error is $lastError."
            out.contains("TetheredState") -> parts += if (ar)
                "✅ الهوت سبوت شغال."
            else "✅ The hotspot is on."
            else -> parts += if (ar)
                "ℹ️ ما لقيناش هوت سبوت شغال في قراءة Shizuku (ممكن يكون مقفول)."
            else "ℹ️ No running hotspot found in the Shizuku read (it may be off)."
        }
        if (out.contains("enableBpfOffload:true") || out.contains("enableBpfOffload: true"))
            parts += if (ar)
                "⚠️ تسريع الشبكة بالهاردوير (BPF offload) مفعّل، وده ممكن يخلّي حد الرفع (upload) ما يمسكش على بعض الأجهزة. حد التنزيل مش بيتأثر."
            else "⚠️ Hardware network offload (BPF) is enabled, which can make the upload limit not hold on some devices. The download limit is not affected."
        // Neighbours: gateway + connected clients.
        val neigh = out.substringAfter("-- neighbours --", "")
        val reachable = neigh.lineSequence().filter { it.contains("REACHABLE") }.toList()
        val gateway = reachable.firstOrNull { it.contains("wlan0") }
            ?.trim()?.split(Regex("""\s+"""))?.firstOrNull()
        if (gateway != null) parts += if (ar)
            "✅ الموبايل متصل بالراوتر ($gateway) والاتصال حي."
        else "✅ The phone is connected to the router ($gateway) and the link is alive."
        val clients = neigh.lineSequence().count {
            it.contains("lladdr") && !it.contains("wlan0") &&
                (it.contains("REACHABLE") || it.contains("STALE") || it.contains("DELAY"))
        }
        if (clients > 0) parts += if (ar)
            "📱 الأجهزة المتصلة بالهوت سبوت دلوقتي: $clients."
        else "📱 Devices connected to the hotspot right now: $clients."
        return parts.joinToString("\n")
    }

    private fun doctor(out: String, ar: Boolean): String {
        val result = Regex("""Result:\s*(\d+) failure\(s\),\s*(\d+) warning\(s\)""").find(out)
        val fails = out.lineSequence().filter { it.startsWith("FAIL ") }
            .map { it.removePrefix("FAIL ").substringBefore(':').trim() }.toList()
        val warns = out.lineSequence().filter { it.startsWith("WARN ") }
            .map { it.removePrefix("WARN ").substringBefore(':').trim() }.toList()
        val okCount = out.lineSequence().count { it.startsWith("OK ") }
        if (result == null && fails.isEmpty() && warns.isEmpty() && okCount == 0)
            return unparsed(ar)
        val parts = mutableListOf<String>()
        val resultFails = result?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val resultWarns = result?.groupValues?.get(2)?.toIntOrNull() ?: 0
        when {
            fails.isEmpty() && resultFails > 0 -> parts += if (ar)
                "❌ الفحص لقى $resultFails مشكلة حقيقية (سطور التفاصيل مش ظاهرة في الناتج ده). افتح التفاصيل التقنية أو شغّل الفحص تاني."
            else "❌ The check found $resultFails real problem(s) (detail lines are not in this output). Open the technical details or run the check again."
            fails.isNotEmpty() -> parts += if (ar)
                "❌ الفحص لقى ${fails.size} مشكلة حقيقية: ${fails.joinToString("، ")}. دي محتاجة تتصلح، والتفاصيل تحت."
            else "❌ The check found ${fails.size} real problem(s): ${fails.joinToString(", ")}. These need fixing; details below."
            warns.isNotEmpty() -> parts += if (ar)
                "⚠️ مفيش مشاكل قاطعة، بس فيه ${warns.size} تنبيه: ${warns.joinToString("، ")}. غالبًا الشغل ماشي، والتنبيهات دي حدود معروفة."
            else "⚠️ No hard failures, but ${warns.size} warning(s): ${warns.joinToString(", ")}. Things mostly work; these are known limits."
            resultWarns > 0 -> parts += if (ar)
                "⚠️ مفيش مشاكل قاطعة، بس فيه $resultWarns تنبيه (سطور التفاصيل مش ظاهرة في الناتج ده)."
            else "⚠️ No hard failures, but $resultWarns warning(s) (detail lines are not in this output)."
            else -> parts += if (ar)
                "✅ الفحص نضيف: كل الفحوصات عدّت من غير مشاكل ولا تنبيهات."
            else "✅ Clean check: everything passed with no problems or warnings."
        }
        if (okCount > 0) parts += if (ar) "الفحوصات السليمة: $okCount."
        else "Checks that passed: $okCount."
        return parts.joinToString("\n")
    }

    fun portalStatus(out: String, ar: Boolean): String {
        val state = kv(out, "state") ?: return unparsed(ar)
        val enabled = kv(out, "enabled")
        val enforce = kv(out, "enforce")
        val server = kv(out, "server")
        val probe = kv(out, "probe")
        val rules = kv(out, "rules")
        val blocking = kv(out, "blocking")
        val removal = kv(out, "removal")
        val watchdog = kv(out, "watchdog")
        val v6 = kv(out, "v6")
        val privateDns = kv(out, "private_dns")
        val clients = kv(out, "clients")?.toIntOrNull()
        val trial = kv(out, "trial")
        val method = kv(out, "trial_method") ?: kv(out, "method")
        // Intercepting is a kernel claim, not a state-file claim:
        // only armed + rules present + blocking yes may say so, and
        // even then the guest system decides whether the sign-in
        // window appears by itself (M2).
        val intercepting = state == "armed" && rules == "present" &&
            blocking == "yes"
        val parts = mutableListOf<String>()
        if (removal == "failed") parts += if (ar)
            "❌ إزالة قواعد البورتال فشلت ولسه فيه قواعد في النظام، فالنت ممكن يفضل مقطوع عن غير المسجلين. ما تقولش إن النت مفتوح؛ شغّل فحص الصحة تاني أو وقّف البورتال واتأكد."
        else "❌ Portal rule removal failed and rules are still in the system, so unregistered devices may still be blocked. Internet is NOT confirmed open; run the health check again or disable the portal and verify."
        parts += when {
            intercepting -> if (ar)
                "🔒 بوابة الحظر مسلّحة فعلًا (القواعد موجودة وبتحظر): غير المسجلين مالهمش نت لحد ما يسجّلوا، والمسجلين مستثنيين. ظهور صفحة التسجيل لوحده قرار نظام جهاز الضيف ومش مضمون؛ لو ما ظهرتش يمسح QR التسجيل. البوابة دايمًا بطريقة all-http-redirect، وطريقة التجربة المحفوظة للتجربة بس."
            else "🔒 The blocking gate is really armed (rules present and blocking): unregistered devices have no internet until they register, and registered devices are exempt. Whether the sign-in page appears by itself is the guest system's decision and is not guaranteed; if it does not, scan the registration QR. The gate always uses all-http-redirect; the saved method is for the one-device trial only."
            state == "armed" -> if (ar)
                "⚠️ البورتال مسجل مسلّح بس القواعد مش كاملة أو مش بتحظر فعليًا (rules=$rules، blocking=$blocking)، فما تعتمدش إن غير المسجلين مقطوعين. فحص الصحة هيصلح أو يفتح البوابة."
            else "⚠️ The portal is recorded armed but its rules are not complete or not actually blocking (rules=$rules, blocking=$blocking), so do not rely on unregistered devices being blocked. The health check will repair it or open the gate."
            enabled == "no" && blocking == "yes" -> if (ar)
                "❌ البورتال مقفول في الإعدادات بس لسه فيه قواعد بتحظر فعليًا. النت مش مفتوح لغير المسجلين لحد ما الإزالة تتأكد."
            else "❌ The portal is off in settings but blocking rules are still really there. Internet is not open for unregistered devices until removal is verified."
            enabled == "no" -> if (ar)
                "ℹ️ البورتال (صفحة تسجيل الدخول للأجهزة) مقفول ومفيش قواعد حظر. الأجهزة بتتصل وتدخل نت على طول من غير صفحة تسجيل."
            else "ℹ️ The portal (device sign-in page) is off and no blocking rules are present. Devices connect and get internet directly, with no sign-in page."
            state == "preview" && blocking == "yes" -> if (ar)
                "❌ البورتال في المعاينة بس لسه فيه قواعد بتحظر فعليًا؛ دي بقايا لازم تتشال وتتأكد قبل ما نقول النت مفتوح."
            else "❌ The portal is in preview but blocking rules are still really there; that leftover must be removed and verified before internet can be called open."
            state == "preview" -> if (ar)
                "ℹ️ البورتال في وضع المعاينة: صفحة التسجيل شغالة بالرابط وQR بس، ومفيش اعتراض لحركة الأجهزة، والنت مفتوح لغير المسجلين."
            else "ℹ️ The portal is in preview: the registration page works by link and QR only, no device traffic is intercepted, and internet is open for unregistered devices."
            state == "degraded" && blocking == "yes" -> if (ar)
                "❌ البورتال متدهور ولسه بيحظر فعليًا. ده مش fail-open ناجح؛ فحص الصحة أو إيقاف البورتال لازم يشيل القواعد ويتأكد."
            else "❌ The portal is degraded and still really blocking. This is not a successful fail-open; the health check or disabling the portal must remove the rules and verify it."
            state == "degraded" && blocking == "no" -> if (ar)
                "⚠️ البورتال فيه مشكلة والبوابة مفتوحة (fail-open) ومفيش حظر فعلي، فالأجهزة داخلة نت عادي دلوقتي."
            else "⚠️ The portal hit a problem and the gate is open (fail-open) with no actual blocking, so devices have normal internet now."
            state == "down" && blocking == "yes" -> if (ar)
                "❌ البورتال واقف بس قواعد الحظر لسه موجودة فعليًا، فغير المسجلين ممكن يفضلوا مقطوعين."
            else "❌ The portal is down but blocking rules are still really present, so unregistered devices may stay cut off."
            state == "down" && blocking == "no" -> if (ar)
                "ℹ️ البورتال مش شغال ومفيش حظر فعلي، والأجهزة داخلة نت عادي."
            else "ℹ️ The portal is not running and there is no actual blocking; devices have normal internet."
            blocking == "unknown" -> if (ar)
                "⚠️ حالة البورتال: $state، بس مش قادرين نتأكد إن فيه حظر فعلي ولا لا، فما تعتمدش على إن النت مفتوح أو مقطوع."
            else "⚠️ Portal state: $state, but actual blocking cannot be confirmed, so do not rely on internet being open or blocked."
            else -> if (ar) "ℹ️ حالة البورتال: $state."
            else "ℹ️ Portal state: $state."
        }
        // Server truth: alive only when identity + a live local
        // probe both pass (portal.sh status); the probe is local to
        // this phone and does not prove the guest path (L2).
        when {
            enabled == "yes" && server == "alive" -> parts += if (ar)
                "✅ خادم صفحة التسجيل شغال وبيرد على فحص محلي من الموبايل نفسه. الفحص المحلي مش إثبات إن طريق جهاز الضيف سليم."
            else "✅ The sign-in page server is running and answering a local check from this phone itself. A local check does not prove the guest device path works."
            enabled == "yes" && server == "unanswering" -> parts += if (ar)
                "⚠️ عملية خادم الصفحة موجودة بس مش بترد على الفحص المحلي، فما تعتمدش إن صفحة التسجيل هتفتح للضيف."
            else "⚠️ The page server process exists but is not answering the local check, so do not rely on the sign-in page opening for a guest."
            enabled == "yes" && (server == "dead" || server == "unverified") -> parts += if (ar)
                "⚠️ خادم صفحة التسجيل مش مثبت إنه شغال وبيرد (server=$server، probe=$probe)."
            else "⚠️ The sign-in page server is not proven running and answering (server=$server, probe=$probe)."
            enabled == "yes" && server == "off" && state != "down" -> parts += if (ar)
                "⚠️ خادم صفحة التسجيل واقف."
            else "⚠️ The sign-in page server is off."
        }
        if (watchdog == "dead") parts += if (ar)
            "⚠️ مراقب fail-open (watchdog) واقف. فحص الصحة من المشرف وخدمة الخلفية والتطبيق لسه بيحاول يفتح البوابة لو الخادم وقع، بس ما تعتمدش على مراقب واحد."
        else "⚠️ The fail-open watchdog is dead. Health checks from the supervisor, the background service and the app still try to open the gate if the server dies, but do not rely on one watcher."
        if (intercepting && (v6 == "unavailable" || v6 == "absent" ||
                v6 == "missing" || v6 == "partial" || v6 == "unknown"))
            parts += if (ar)
                "⚠️ حظر IPv6 مش كامل (v6=$v6): أجهزة أو حركة IPv6 ممكن تدخل نت من غير تسجيل، فالحظر مش شامل كل الطرق."
            else "⚠️ IPv6 blocking is not complete (v6=$v6): IPv6 devices or traffic may get internet without registering, so blocking does not cover every path."
        if (intercepting && privateDns == "blocked") parts += if (ar)
            "ℹ️ DNS الخاص الصارم (Private DNS) عند الضيف هيتقطع وهو محظور، فجهازه ممكن يقول مفيش نت بدل ما يوري صفحة التسجيل؛ QR التسجيل هو البديل."
        else "ℹ️ A guest using strict Private DNS will have it cut while blocked, so their device may say no internet instead of showing the sign-in page; the registration QR is the fallback."
        if (clients != null) parts += if (ar)
            "📱 الأجهزة المسجلة في البورتال: $clients."
        else "📱 Devices registered in the portal: $clients."
        if (enforce == "yes" && !intercepting && removal != "failed")
            parts += if (ar)
                "⚠️ القطع مطلوب في الإعدادات بس البوابة مش مسلّحة فعليًا دلوقتي، فما تعتمدش إن غير المسجلين مقطوعين."
            else "⚠️ Blocking is requested in settings but the gate is not really armed right now, so do not rely on unregistered devices being blocked."
        if (trial == "yes") parts += if (ar)
            "🧪 فيه تجربة اعتراض شغالة دلوقتي على جهاز واحد (طريقة ${method ?: "?"}). انتهاؤها وتنضيفها بيتنفذ بفحص الصحة والمراقب، ولو الإزالة فشلت هتتقال صراحة."
        else "🧪 A one-device interception trial is running now (method ${method ?: "?"}). Its expiry and cleanup run through the health check and watchdog, and a failed removal is reported explicitly."
        return parts.joinToString("\n")
    }

    private fun portalDiagnose(out: String, ar: Boolean): String {
        val state = kv(out, "state")
        val counters = out.lineSequence().count { it.contains("pkts") || it.contains("bytes") }
        val base = if (state != null) portalStatus(out, ar) else ""
        val extra = if (ar)
            "التشخيص ده بيوري القواعد والعدادات والأجهزة المجاورة زي ما المحرك شايفها. ابعته زي ما هو لو بتبلغ عن مشكلة."
        else "This diagnosis shows the rules, counters and neighbours as the engine sees them. Send it as-is when reporting a problem."
        return listOf(base, extra).filter { it.isNotBlank() }.joinToString("\n")
    }

    private fun portalList(out: String, ar: Boolean): String {
        val rows = out.lineSequence().filter { it.contains('|') }.toList()
        if (rows.isEmpty()) return if (ar)
            "ℹ️ مفيش أجهزة مسجلة في البورتال لسه. أي جهاز هيتصل هيتعامل كغير مسجل."
        else "ℹ️ No devices are registered in the portal yet. Any connecting device counts as unregistered."
        return if (ar)
            "✅ الأجهزة المسجلة في البورتال: ${rows.size}. دول مستثنيين من بوابة الحظر لو البوابة مسلّحة فعليًا؛ لو البوابة مفتوحة الكل داخل نت أصلًا."
        else "✅ Registered portal devices: ${rows.size}. These are exempt from the blocking gate if it is really armed; if the gate is open, everyone has internet anyway."
    }

    private fun portalPending(out: String, ar: Boolean): String {
        val rows = out.lineSequence().filter { it.contains('|') }.toList()
        if (rows.isEmpty()) return if (ar)
            "✅ مفيش أجهزة متصلة ومستنية تسجيل دلوقتي."
        else "✅ No connected devices are waiting to register right now."
        return if (ar)
            "⚠️ فيه ${rows.size} جهاز متصل ولسه ما سجّلش. دول مقطوعين بس لو بوابة الحظر مسلّحة فعليًا (state=armed والقواعد موجودة وblocking=yes في حالة البورتال)؛ غير كده النت مفتوح لهم."
        else "⚠️ ${rows.size} device(s) are connected but not registered yet. They are blocked only if the gate is really armed (state=armed, rules present and blocking=yes in portal status); otherwise their internet is open."
    }

    private fun trialReport(out: String, ar: Boolean): String {
        val armed = kv(out, "trial_armed") ?: return unparsed(ar)
        if (armed != "yes") return if (ar)
            "ℹ️ مفيش تجربة اعتراض شغالة دلوقتي. النت ماشي عادي لكل الأجهزة."
        else "ℹ️ No interception trial is running now. Internet is normal for every device."
        val method = kv(out, "trial_method")
        val mac = kv(out, "trial_mac")
        val left = kv(out, "trial_seconds_left")?.toLongOrNull()
        val rule = kv(out, "trial_rule")
        val parts = mutableListOf<String>()
        parts += if (ar)
            "🧪 التجربة شغالة على جهاز واحد ($mac) بطريقة ${method ?: "?"}${left?.let { " وفاضل لها ${duration(it, true)}" } ?: ""}. انتهاؤها بيتنفذ بفحص الصحة والمراقب والمشرف؛ لو التنضيف فشل هيتقال صراحة ومش هنقول إنه اتنضف."
        else "🧪 The trial is running on one device ($mac) with method ${method ?: "?"}${left?.let { ", ${duration(it, false)} left" } ?: ""}. Expiry runs through the health check, watchdog and supervisor; if cleanup fails it is reported explicitly, never claimed cleaned."
        when (rule) {
            "present" -> parts += if (ar)
                "✅ قاعدة الاعتراض موجودة فعلًا في النظام، يعني التجربة مسلّحة بجد مش مجرد حالة مكتوبة."
            else "✅ The interception rule really exists in the system; the trial is genuinely armed."
            "absent" -> parts += if (ar)
                "❌ قاعدة الاعتراض مش موجودة رغم إن التجربة المفروض شغالة. الاعتراض مش هيحصل."
            else "❌ The interception rule is missing although the trial should be running. Interception will not happen."
            "unknown" -> parts += if (ar)
                "⚠️ مش قادرين نتأكد إن قاعدة الاعتراض موجودة."
            else "⚠️ We cannot confirm the interception rule exists."
        }
        return parts.joinToString("\n")
    }

    private fun trialEvidence(out: String, ar: Boolean): String = if (ar)
        "🧾 ده دليل التجربة الخام (قواعد وعدادات). ابعته زي ما هو مع وصف اللي حصل على الجهاز التجريبي."
    else "🧾 This is the raw trial evidence (rules and counters). Send it as-is with a description of what happened on the trial device."

    private fun portalAction(l: String, out: String, exit: Int, ar: Boolean): String {
        // Removal failure outranks every success wording (H6).
        if (out.contains("removal=failed")) return if (ar)
            "❌ إزالة قواعد البورتال ما اتأكدتش ولسه ممكن تحظر غير المسجلين. النت مش مؤكد إنه مفتوح؛ شوف التفاصيل وشغّل فحص الصحة أو وقّف البورتال تاني."
        else "❌ Portal rule removal could not be verified and unregistered devices may still be blocked. Internet is NOT confirmed open; check the details and run the health check or disable the portal again."
        if (exit != 0) return failed(ar) + "\n" + if (ar)
            "الحالة الفعلية تتقرأ من حالة البورتال (القواعد والحظر)، مش من زرار اتداس."
        else "Read the real state from portal status (rules and blocking), not from the button that was tapped."
        return when {
            l.contains("enforce-set 1") -> {
                val v6 = kv(out, "v6")
                val base = if (ar)
                    "🔒 بوابة الحظر اتسلّحت بعد فحص صحة الخادم: غير المسجلين مالهمش نت لحد ما يسجّلوا، والمسجلين مستثنيين. ظهور الصفحة لوحده قرار جهاز الضيف ومش مضمون؛ QR التسجيل بديل دايمًا. البوابة دايمًا all-http-redirect. لو الخادم وقع، فحص الصحة والمراقب بيحاولوا يشيلوا البوابة ويتأكدوا (fail-open)، ولو الإزالة فشلت هتتقال بدل ما تتقال مفتوحة."
                else "🔒 The blocking gate armed after the page-server health check: unregistered devices have no internet until they register, and registered devices are exempt. The page appearing by itself is the guest system's decision and is not guaranteed; the registration QR is always the fallback. The gate always uses all-http-redirect. If the server dies, the health check and watchdog try to remove the gate and verify it (fail-open), and a failed removal is reported instead of being called open."
                if (v6 != null && v6 != "enforced") base + "\n" + if (ar)
                    "⚠️ حظر IPv6 مش كامل (v6=$v6)، فحركة IPv6 ممكن تعدي من غير تسجيل. وDNS الخاص الصارم عند الضيف هيتقطع وهو محظور."
                else "⚠️ IPv6 blocking is not complete (v6=$v6), so IPv6 traffic may pass without registering. A guest's strict Private DNS is also cut while blocked."
                else base
            }
            l.contains("enforce-set 0") -> if (ar)
                "✅ القطع اتقفل وإزالة البوابة اتأكدت قبل حفظ الإعداد. النت مفتوح لغير المسجلين وصفحة التسجيل بالرابط وQR."
            else "✅ Blocking is off and gate removal was verified before the setting was saved. Internet is open for unregistered devices and the registration page works by link and QR."
            l.contains("reply-set") -> if (ar)
                "✅ أسلوب رد المسبار اتحفظ. هيتستخدم في التجربة والبوابة الجاية؛ هو مش إثبات إن الصفحة هتظهر لوحدها."
            else "✅ Probe reply style saved. It will be used by the next trial and gate; it is not proof the page will appear by itself."
            l.contains("delete") -> if (ar)
                "✅ التسجيل اتحذف، ولو البوابة مسلّحة فاستثناء الجهاز اتشال واتأكد. الجهاز يقدر يعيد الاختبار من الصفر."
            else "✅ Registration deleted, and if the gate is armed the device exemption was removed and verified. The device can retest from zero."
            l.contains("enable") -> if (ar)
                "✅ إعداد البورتال اتفعّل واتقارب دلوقتي: معاينة بالرابط وQR والنت مفتوح، أو بوابة حظر لو مفتاح القطع شغال وفحص الصحة عدى. الحالة الفعلية في حالة البورتال فوق."
            else "✅ The portal setting is on and converged now: preview by link and QR with internet open, or the blocking gate if the block switch is on and the health check passed. The real state is in portal status above."
            l.contains("disable") -> if (ar)
                "✅ البورتال اتقفل وإزالة قواعده اتأكدت، ومفتاح القطع رجع مفتوح. كل الأجهزة داخلة نت عادي من غير صفحة تسجيل."
            else "✅ The portal is off, its rule removal was verified, and the block switch is back to open. Every device gets normal internet with no sign-in page."
            l.contains("method-set") -> {
                val m = l.substringAfter("method-set").trim()
                if (ar) "✅ طريقة تجربة الجهاز الواحد اتحفظت: $m. دي للتجربة بس؛ بوابة الحظر الكاملة دايمًا all-http-redirect مهما كانت طريقة التجربة."
                else "✅ One-device trial method saved: $m. This is for the trial only; the full blocking gate always uses all-http-redirect whatever the trial method is."
            }
            l.contains("unregister") -> if (ar)
                "✅ الجهاز اتشال من التسجيل. هيتعامل كغير مسجل، ويتقطع بس لو بوابة الحظر مسلّحة فعليًا."
            else "✅ Device unregistered. It counts as unregistered, and is blocked only if the blocking gate is really armed."
            l.contains("register") -> if (ar)
                "✅ الجهاز اتسجّل. لو بوابة الحظر مسلّحة فهو مستثنى منها؛ ظهور أو اختفاء صفحة التسجيل قرار جهازه."
            else "✅ Device registered. If the blocking gate is armed it is exempt from it; whether a sign-in page shows is its own system's decision."
            l.contains("trial-stop") -> if (ar)
                "✅ التجربة وقفت وإزالة قواعدها اتأكدت. النت رجع عادي للجهاز التجريبي."
            else "✅ Trial stopped and its rule removal was verified. Internet is back to normal for the trial device."
            l.contains("trial") -> if (ar)
                "🧪 التجربة بدأت على الجهاز المحدد لمدة دقيقتين. افصل الجهاز ووصّله من غير ما تفتح أي رابط يدوي، واستنى دقيقة، وبعدين شوف تقرير التجربة. انتهاؤها بيتنفذ بفحص الصحة والمراقب، وفشل التنضيف بيتقال صراحة."
            else "🧪 Trial started on the chosen device for two minutes. Reconnect that device without opening any link manually, wait a minute, then check the trial report. Expiry runs through the health check and watchdog, and failed cleanup is reported explicitly."
            else -> action(l, out, exit, ar)
        }
    }

    private fun uploadAction(l: String, out: String, exit: Int,
                             ar: Boolean): String {
        val changed = kv(out, "changed")
        val restore = kv(out, "restore")
        // Failure wording keys off what the script verified, never a
        // blanket "nothing was changed" (H4/M7).
        if (exit != 0 || restore == "incomplete" ||
            changed == "rollback-INCOMPLETE-state-kept") {
            val head = when {
                changed == "no" -> if (ar)
                    "❌ التجربة اترفضت قبل أي تغيير، ومفيش حاجة اتغيرت."
                else "❌ The trial was refused before any change, and nothing was changed."
                changed == "rolled-back-verified" -> if (ar)
                    "❌ التجربة فشلت، وكل اللي غيرته رجع واتأكد بالقراءة الراجعة."
                else "❌ The trial failed, and everything it changed was put back and verified by read-back."
                restore == "incomplete" ||
                    changed == "rollback-INCOMPLETE-state-kept" -> if (ar)
                    "⚠️ الاستعادة مش كاملة ولسه فيه حالة محفوظة للمتابعة. لو التفاصيل بتقول إعادة تشغيل هوت سبوت اعملها، وبعدين افتح الصفحة دي تاني (الحالة بتصالح) أو دوس إيقاف للمحاولة تاني. ما تبدأش تجربة جديدة لحد ما تنضف."
                else "⚠️ Restore is incomplete and state is kept for follow-up. Restart the hotspot if the details say so, then open this page again (status reconciles) or press Stop to retry. Do not start another trial until this is clean."
                else -> if (ar)
                    "❌ التجربة اترفضت أو فشلت. سطر changed/restore في التفاصيل هو اللي بيقول اتغير إيه ورجع إيه؛ ما تعتمدش إن مفيش حاجة اتغيرت من غير ما تقراه."
                else "❌ The trial was refused or failed. The changed/restore line in the details says what changed and what was put back; do not assume nothing changed without reading it."
            }
            val why = out.lineSequence().firstOrNull {
                it.startsWith("refused=") || it.startsWith("note=") ||
                    it.startsWith("restore_")
            }?.take(200)
            return head + if (!why.isNullOrBlank())
                "\n" + (if (ar) "تفاصيل المحرك: $why" else "Engine detail: $why")
            else ""
        }
        val verdict = kv(out, "proof_verdict")
        val pct = kv(out, "current_passthrough_pct")
            ?: kv(out, "after_passthrough_pct")
        val policePct = kv(out, "current_police_seen_pct")
            ?: kv(out, "after_police_seen_pct")
        fun verdictText(): String? = when (verdict) {
            "proven" -> if (ar)
                "✅ مثبتة على الموبايل ده: العدّادات شافت الحركة والسرعة فضلت قرب الحد. ده إثبات التجربة دي بس، مش وعد لكل شبكة أو جهاز."
            else "✅ Proven on this phone: the counters saw the traffic and the speed stayed near the limit. This proves this trial only, not every network or device."
            "partial" -> if (ar)
                "⚠️ جزئية: جزء بس من الرفع بيعدي على التحكم والباقي بيهرب، فالحد مش كامل."
            else "⚠️ Partial: only part of the upload passes through control and the rest bypasses it, so the limit is not complete."
            "not-proven", "not-proven-rate-above-cap" -> if (ar)
                "❌ مش مثبتة: العدّاد أو السرعة بيقولوا إن الحد مش ماسك على الموبايل ده بالطريقة دي."
            else "❌ Not proven: the counter or the speed says the limit is not holding on this phone with this method."
            "insufficient-data" -> if (ar)
                "ℹ️ بيانات مش كفاية للحكم: ارفع على الأقل 1 ميجا من عميل واحد والموبايل هادي، وبعدين اقرأ العدّادات تاني. مفيش نجاح متقال لسه."
            else "ℹ️ Not enough data to judge: upload at least 1 MiB from one client with the phone idle, then read the counters again. No success is claimed yet."
            "inconclusive-not-saturated" -> if (ar)
                "ℹ️ مش حاسمة: العدّاد شايف الحركة بس الرفع ما وصلش قرب الحد، فمش مثبت إن الحد بيخنق. ارفع حاجة أكبر أو أسرع."
            else "ℹ️ Inconclusive: the counter sees the traffic but the upload never reached near the limit, so throttling is not proven. Upload something bigger or faster."
            "inconclusive-no-per-device-limit-detected" -> if (ar)
                "ℹ️ مش حاسمة: مفيش حد رفع لكل جهاز مكتشف على الهوت سبوت، فمفيش حاجة تثبتها الطريقة ٢. اضبط حد رفع لجهاز الأول وبعدين عيد."
            else "ℹ️ Inconclusive: no per-device upload limit was detected on the hotspot, so method 2 has nothing to prove. Set a per-device upload limit first, then repeat."
            "invalid-over-100", "invalid-phone-or-other-traffic",
            "invalid-counter-mismatch", "invalid-after-reboot" -> if (ar)
                "⚠️ قياس غير صالح ($verdict): حركة الموبايل نفسه أو عدّادات مش متطابقة غلبت القياس، وده مش إثبات نجاح ولا فشل. عيد بموبايل هادي وعميل واحد بيرفع."
            else "⚠️ Invalid measurement ($verdict): the phone's own traffic or mismatched counters dominated the measurement, which proves neither success nor failure. Repeat with the phone idle and one client uploading."
            null -> null
            else -> if (ar) "ℹ️ حكم الإثبات من المحرك: $verdict."
            else "ℹ️ Engine proof verdict: $verdict."
        }
        val warnings = mutableListOf<String>()
        val phase = kv(out, "phase")
        val watchdog = kv(out, "watchdog")
        if (phase == "restore_failed") warnings += if (ar)
            "⚠️ الاستعادة فشلت ولسه مطلوبة (phase=restore_failed). دوس إيقاف أو افتح الصفحة تاني للمصالحة، وأعد تشغيل الهوت سبوت لو التفاصيل قالت كده."
        else "⚠️ Restore failed and is still owed (phase=restore_failed). Press Stop or reopen this page to reconcile, and restart the hotspot if the details say so."
        if (watchdog == "dead") warnings += if (ar)
            "⚠️ مراقب الرجوع التلقائي واقف (watchdog=dead). فتح التطبيق والمشرف وخدمة الخلفية بيصالحوا التجربة المنتهية، بس ما تسيبش التجربة من غير متابعة."
        else "⚠️ The auto-revert watchdog is dead (watchdog=dead). Opening the app, the supervisor and the background service reconcile an expired trial, but do not leave the trial unwatched."
        kv(out, "reconcile_action")?.takeIf {
            it.contains("FAILED") || it.contains("failed") ||
                it == "state-unreadable"
        }?.let { warnings += if (ar)
            "⚠️ مصالحة التجربة رجعت بمشكلة ($it). شوف التفاصيل قبل أي تجربة جديدة."
        else "⚠️ Trial reconciliation reported a problem ($it). Check the details before any new trial." }
        val main = when {
            l.contains("trial-hw") -> {
                val secs = kv(out, "seconds")?.toLongOrNull()
                if (ar)
                    "🧪 تجربة الطريقة ١ بدأت${secs?.let { " لمدة ${duration(it, true)}" } ?: ""} ومراقب الرجوع متأكد إنه حي؛ فتح التطبيق أو المشرف بيصالح أي تجربة منتهية كمان. ارفع من عميل واحد والموبايل هادي وبعدين اقرأ العدّادات: النجاح حكم proof_verdict=proven بس (مرور ٩٥–١١٠٪ وسرعة قرب الحد)، مش أي نسبة لوحدها. الحد عام وحركة الموبايل نفسه بتشاركه."
                else "🧪 Method 1 trial started${secs?.let { " for ${duration(it, false)}" } ?: ""} with the auto-revert watchdog verified alive; opening the app or the supervisor also reconciles an expired trial. Upload from one client with the phone idle, then read the counters: success is proof_verdict=proven only (95-110% pass-through and speed near the limit), never a percentage alone. The limit is global and the phone's own traffic shares it."
            }
            l.contains("trial-bpf") -> {
                val secs = kv(out, "seconds")?.toLongOrNull()
                if (ar)
                    "🧪 تجربة الطريقة ٢ بدأت${secs?.let { " لمدة ${duration(it, true)}" } ?: ""} ومراقب الرجوع متأكد إنه حي. على بعض الموبايلات العملاء ممكن يفقدوا النت أثناء التجربة لحد ما تقف أو الهوت سبوت يعاد تشغيله. الإثبات من عدّادات police لكل جهاز وحكم proof_verdict، مش نسبة مرور الطريقة ١. الاستعادة بترجع كل فلتر tethering اتحذف وبتتأكد من كل واحد، أو بتقول إن إعادة تشغيل الهوت سبوت لازمة."
                else "🧪 Method 2 trial started${secs?.let { " for ${duration(it, false)}" } ?: ""} with the auto-revert watchdog verified alive. On some phones clients may lose internet during this trial until it stops or the hotspot restarts. Proof comes from the per-device police counters and proof_verdict, not method 1 pass-through. Restore re-adds every deleted tethering filter and verifies each, or says a hotspot restart is needed."
            }
            l.contains("stop") -> when {
                kv(out, "trial") == "none" -> if (ar)
                    "ℹ️ مفيش تجربة كانت شغالة، فمفيش إعدادات اتستعادت. ده مش نجاح استعادة."
                else "ℹ️ No trial was running, so no settings were restored. This is not a restore success."
                restore == "complete" -> if (ar)
                    "✅ التجربة وقفت والاستعادة كاملة ومتأكدة بالقراءة الراجعة (restore=complete)، بما فيها قيمة تسريع العتاد السابقة."
                else "✅ Trial stopped and restore is complete and verified by read-back (restore=complete), including the previous hardware-acceleration value."
                else -> if (ar)
                    "ℹ️ التجربة وقفت، وسطر restore في التفاصيل هو حكم الاستعادة؛ ما تعتمدش إن كل حاجة رجعت من غير ما تقراه."
                else "ℹ️ Trial stopped, and the restore line in the details is the restore verdict; do not assume everything is back without reading it."
            }
            l.contains("probe") -> if (ar)
                "🔎 ده فحص قراءة بس لطبقات الرفع على الموبايل ده؛ مفيش إعدادات اتغيرت. الطرق الموثقة بس بتفضل قراءة فقط."
            else "🔎 This is a read-only probe of the upload layers on this phone; no settings were changed. Documented-only methods stay read-only."
            verdict != null -> {
                val v = verdictText().orEmpty()
                val nums = listOfNotNull(
                    pct?.let { "passthrough=$it%" },
                    policePct?.let { "police_seen=$it%" }).joinToString(" · ")
                if (nums.isEmpty()) v else "$v\n$nums"
            }
            kv(out, "trial") == "none" -> if (ar)
                "ℹ️ مفيش تجربة رفع شغالة دلوقتي."
            else "ℹ️ No upload trial is running now."
            else -> if (ar)
                "ℹ️ حالة تجربة الرفع في التفاصيل التقنية. ارفع من عميل واحد وبعدين اقرأ العدّادات تاني؛ الحكم من proof_verdict بس."
            else "ℹ️ Upload trial state is in the technical details. Upload from one client, then read the counters again; the verdict comes from proof_verdict only."
        }
        return (listOf(main) + warnings).joinToString("\n")
    }

    private fun offload(out: String, ar: Boolean): String {
        val parts = mutableListOf<String>()
        val ipaLog = lineValue(out, "IPA offload in the kernel log")
        val managed = lineValue(out, "Managed by SCGKEG")
        val limits = lineValue(out, "Limits installed")
        when (ipaLog) {
            "yes" -> parts += if (ar)
                "⚠️ تسريع الهاردوير (IPA offload) شغال، وده بيعدّي حركة الرفع بره تحكم الموبايل، فحد الرفع ممكن ما يمسكش. حد التنزيل شغال عادي."
            else "⚠️ Hardware offload (IPA) is active; it routes upload traffic around the phone's control, so the upload limit may not hold. The download limit still works."
            "no" -> parts += if (ar)
                "✅ مفيش دليل إن تسريع الهاردوير بيعدّي الحركة بره التحكم، فحد الرفع المفروض يمسك."
            else "✅ No sign that hardware offload is bypassing control, so the upload limit should hold."
        }
        if (out.contains("WARNING")) parts += if (ar)
            "⚠️ فيه تحذير: التسريع اشتغل بعد ما اتقفل. اقفل الهوت سبوت وافتحه تاني وبعدين اعمل اختبار إثبات الحركة."
        else "⚠️ Warning: offload turned on after being disabled. Restart the hotspot, then run the traffic proof."
        if (managed?.startsWith("yes") == true) parts += if (ar)
            "المحرك بيدير إعداد التسريع ده بنفسه."
        else "The engine manages this offload setting itself."
        else if (managed != null) parts += if (ar)
            "المحرك مش بيدير إعداد التسريع (مقفول من الإعدادات)."
        else "The engine is not managing the offload setting (turned off in settings)."
        if (limits == "yes") parts += if (ar) "وفيه حدود سرعة مركّبة دلوقتي."
        else "Speed limits are currently installed."
        if (parts.isEmpty()) return unparsed(ar)
        return parts.joinToString("\n")
    }

    private fun kernelState(out: String, ar: Boolean): String {
        val up = kv(out, "upload"); val down = kv(out, "download")
        if (up == null && down == null) return unparsed(ar)
        fun word(v: String?, ar: Boolean): String = when (v) {
            "in-place" -> if (ar) "موجودة وسليمة ✅" else "in place and healthy ✅"
            "not-in-place" -> if (ar) "مش موجودة" else "not in place"
            "unknown" -> if (ar) "مش متأكدين منها ⚠️" else "unconfirmed ⚠️"
            "broken" -> if (ar) "موجودة بسرعة النظام مش قادر ينفذها ❌" else "present at a rate the kernel cannot honour ❌"
            else -> v ?: "?"
        }
        val head = when {
            out.startsWith("kept") -> if (ar) "✅ قواعد الحدود محفوظة في النظام زي ما هي."
            else "✅ The limit rules are kept in the system as they should be."
            out.startsWith("unknown") -> if (ar) "⚠️ مش قادرين نتأكد من قواعد الحدود في النظام."
            else "⚠️ We cannot confirm the limit rules in the system."
            else -> if (ar) "حالة قواعد الحدود في النظام:" else "Limit rules in the system:"
        }
        return head + "\n" + if (ar)
            "قاعدة التنزيل: ${word(down, true)} · قاعدة الرفع: ${word(up, true)}."
        else "Download rule: ${word(down, false)} · Upload rule: ${word(up, false)}."
    }

    private fun connectivity(out: String, ar: Boolean): String {
        val verdict = out.trim().substringBefore('|').trim()
        return when (verdict) {
            "pass" -> if (ar)
                "✅ الاتصال سليم: الموبايل واصل للراوتر والأجهزة واصلة للموبايل."
            else "✅ Connection is healthy: the phone reaches the router and devices reach the phone."
            "fail" -> if (ar)
                "❌ اختبار الاتصال فشل: فيه قطع بين الموبايل والراوتر أو بين الأجهزة والموبايل. شوف التفاصيل."
            else "❌ Connectivity test failed: a break between phone and router, or devices and phone. See details."
            "inconclusive" -> if (ar)
                "⚠️ الاختبار مش قادر يحسم: مفيش هدف يختبر عليه أو أداة الاختبار ناقصة. ده مش دليل إن النت واقع."
            else "⚠️ The test cannot decide: no target to test or the test tool is missing. This does not prove internet is down."
            else -> unparsed(ar)
        }
    }

    private fun proof(out: String, ar: Boolean): String {
        val verdict = out.lineSequence().firstOrNull { it.startsWith("Verdict:") }
            ?.removePrefix("Verdict:")?.trim()
        val tx = Regex("""to clients \(tx\): \d+ bytes = (\d+) kbit/s""").find(out)
            ?.groupValues?.get(1)?.toDoubleOrNull()
        val rx = Regex("""from clients \(rx\): \d+ bytes = (\d+) kbit/s""").find(out)
            ?.groupValues?.get(1)?.toDoubleOrNull()
        val parts = mutableListOf<String>()
        if (tx != null || rx != null) parts += if (ar)
            "📊 الحركة المقاسة في الاختبار: تنزيل للأجهزة ${tx?.let { rateKbps(it, true) } ?: "?"}، ورفع من الأجهزة ${rx?.let { rateKbps(it, true) } ?: "?"}."
        else "📊 Measured traffic: ${tx?.let { rateKbps(it, false) } ?: "?"} down to devices, ${rx?.let { rateKbps(it, false) } ?: "?"} up from devices."
        when {
            verdict == null -> {}
            verdict.contains("no meaningful traffic") -> parts += if (ar)
                "⚠️ مفيش حركة كفاية في فترة الاختبار. شغّل تحميل على الجهاز المحدود واعمل الاختبار تاني."
            else "⚠️ Not enough traffic during the test. Start a download on the limited device and run it again."
            verdict.contains("bypass") || verdict.contains("not passing through") -> parts += if (ar)
                "❌ الحركة بتعدّي بره تحكم الموبايل (تسريع هاردوير غالبًا)، فالحد مش هيمسك على الطريق ده."
            else "❌ Traffic is bypassing the phone's control (likely hardware offload), so the limit cannot hold on this path."
            verdict.contains("not-holding") || verdict.contains("above the limit") -> parts += if (ar)
                "❌ الحركة واصلة لقواعد الحد بس السرعة أعلى من الحد، يعني التحديد مش ماسك. ابعت الناتج ده للمطوّر."
            else "❌ Traffic reaches the limit rules but the rate is above the limit; shaping is not holding. Send this output to the developer."
            verdict.contains("unmatched") || verdict.contains("did not count") -> parts += if (ar)
                "❌ فيه حركة عدّت من غير ما قواعد الحد تعدّها، فالحد مش هيمسك عليها."
            else "❌ Some traffic passed without the limit rules counting it, so the limit cannot hold on it."
            else -> parts += if (ar) "النتيجة: $verdict" else "Verdict: $verdict"
        }
        if (parts.isEmpty()) return unparsed(ar)
        return parts.joinToString("\n")
    }

    private fun supervisor(l: String, out: String, exit: Int, ar: Boolean): String {
        if (out.contains("start-failed")) return if (ar)
            "❌ المشرف ما بدأش. الناتج الحقيقي للمحرك تحت — ابعته للمطوّر لو اتكرر."
        else "❌ The supervisor did not start. The real engine output is below — send it to the developer if it repeats."
        if (exit != 0) return failed(ar)
        return when {
            out.contains("stop=verified") -> if (ar)
                "✅ إيقاف المشرف متأكد بفحص حي: مفيش عملية مشرف شغالة. الحدود المركّبة بتفضل زي ما هي لحد ما تغيّرها، وبوابة البورتال بتتقفل fail-open عند الإيقاف."
            else "✅ Supervisor stop is verified by a live probe: no supervisor process remains. Installed limits stay as they are until you change them, and the portal gate is taken down fail-open on stop."
            out.contains("stop=failed") -> if (ar)
                "❌ إيقاف المشرف ما اتأكدش وممكن يفضل شغال. حالة التشغيل المطلوبة ما اتغيرتش؛ شوف التفاصيل وما تعتمدش إنه وقف."
            else "❌ Supervisor stop was not verified and it may still be running. The wanted-on state was left unchanged; check the details and do not rely on it being stopped."
            out.contains("supervisor=alive") -> {
                val age = kv(out, "heartbeat_age")
                val window = kv(out, "heartbeat_window")
                val basis = kv(out, "verified_basis")
                if (ar) "✅ المشرف شغال ومتأكد بعملية حية ونبضة${age?.let { " عمرها ${it} ثانية" } ?: ""}${window?.let { " (نافذة القبول لحد ${it} ثانية حسب فترة الدورة، فالنبضة المقبولة مش لازم تكون لسه مكتوبة دلوقتي)" } ?: ""}${if (basis == "already-running") "؛ كان شغال أصلًا" else ""}."
                else "✅ The supervisor is running, verified by a live process and a heartbeat${age?.let { " ${it}s old" } ?: ""}${window?.let { " (acceptance window up to ${it}s for the configured cycle, so an accepted heartbeat is not necessarily just written)" } ?: ""}${if (basis == "already-running") "; it was already running" else ""}."
            }
            out.contains("supervisor=not-running") -> if (ar)
                "⚠️ المشرف واقف. الحدود المركّبة لسه موجودة، بس محدش بيتابع الأجهزة الجديدة ولا بيصلح أي تغيير. دوس «Start supervisor»."
            else "⚠️ The supervisor is stopped. Installed limits remain, but nothing watches new devices or repairs changes. Tap \"Start supervisor\"."
            out.contains("stop requested") -> if (ar)
                "⚠️ اتبعت طلب إيقاف المشرف بس الوقوف مش متأكد بعد. استنى فحص الحالة؛ ما تعتمدش إنه وقف من الطلب لوحده."
            else "⚠️ Supervisor stop was requested but stopping is not verified yet. Wait for the status probe; do not rely on the request alone."
            // A bare launch echo is NOT success (2026-12-18 false
            // claim): only a verified live pid+heartbeat counts,
            // and that arrives as supervisor=alive above.
            out.contains("started") -> if (ar)
                "⚠️ اتطلب بدء المشرف، بس التشغيل مش متأكد (مفيش pid/نبضة حية). ما تثقش فيه لسه؛ شوف الناتج تحت."
            else "⚠️ Supervisor start was requested, but running was not verified (no live pid/heartbeat). Do not trust it yet; check the output below."
            else -> action(l, out, exit, ar)
        }
    }

    private fun timers(out: String, ar: Boolean): String {
        val rows = out.lineSequence().filter { it.contains('|') }.toList()
        if (rows.isEmpty()) return if (ar)
            "ℹ️ مفيش حدود مؤقتة شغالة دلوقتي. أي حد مركّبه هيفضل لحد ما تغيّره بنفسك."
        else "ℹ️ No timed limits are running. Any limit you set stays until you change it yourself."
        val parts = mutableListOf(if (ar)
            "⏱️ حدود مؤقتة شغالة: ${rows.size}." else "⏱️ Timed limits running: ${rows.size}.")
        for (row in rows.take(6)) {
            val f = row.split('|')
            val scope = f.getOrNull(0)?.trim().orEmpty()
            val key = f.getOrNull(1)?.trim().orEmpty()
            val left = f.getOrNull(2)?.trim()?.toLongOrNull()
            val who = if (scope == "global") (if (ar) "الحد العام لكل الأجهزة" else "the global limit for all devices")
                else if (ar) "جهاز $key" else "device $key"
            parts += if (ar) "• $who${left?.let { " — فاضل ${duration(it, true)} وبعدها يرجع الوضع اللي قبله" } ?: ""}."
            else "• $who${left?.let { " — ${duration(it, false)} left, then the previous setting returns" } ?: ""}."
        }
        return parts.joinToString("\n")
    }

    private fun quotas(out: String, ar: Boolean): String {
        val rows = out.lineSequence().filter { it.contains('|') }.toList()
        if (rows.isEmpty()) return if (ar)
            "ℹ️ مفيش كوتا (حد استهلاك) مضبوطة لأي جهاز. الاستهلاك مفتوح."
        else "ℹ️ No usage quota is set for any device. Usage is unlimited."
        val parts = mutableListOf(if (ar)
            "📦 كوتا مضبوطة لـ ${rows.size} جهاز:" else "📦 Quotas set for ${rows.size} device(s):")
        for (row in rows.take(6)) {
            val f = row.split('|')
            val mac = f.getOrNull(0)?.trim().orEmpty()
            val period = f.getOrNull(1)?.trim().orEmpty()
            val down = f.getOrNull(2)?.trim()?.toLongOrNull()
            val up = f.getOrNull(3)?.trim()?.toLongOrNull()
            val action = f.getOrNull(4)?.trim().orEmpty()
            val per = when (period) {
                "daily" -> if (ar) "يوميًا" else "per day"
                "monthly" -> if (ar) "شهريًا" else "per month"
                else -> period
            }
            parts += if (ar)
                "• $mac: تنزيل ${down?.let { if (it == 0L) "مفتوح" else bytes(it, true) } ?: "?"} ورفع ${up?.let { if (it == 0L) "مفتوح" else bytes(it, true) } ?: "?"} $per${if (action == "throttle") "، وبعدها السرعة بتتخنق" else if (action == "block") "، وبعدها بيتحظر" else ""}."
            else "• $mac: ${down?.let { if (it == 0L) "unlimited" else bytes(it, false) } ?: "?"} down, ${up?.let { if (it == 0L) "unlimited" else bytes(it, false) } ?: "?"} up $per${if (action == "throttle") ", then throttled" else if (action == "block") ", then blocked" else ""}."
        }
        return parts.joinToString("\n")
    }

    private fun quotaUsage(out: String, exit: Int, ar: Boolean): String {
        val row = out.lineSequence().firstOrNull { it.contains('|') }
        if (exit != 0 || row == null) return if (ar)
            "ℹ️ الجهاز ده مالوش كوتا مضبوطة، فمفيش استهلاك بيتحسب له."
        else "ℹ️ This device has no quota set, so no usage is being counted for it."
        val f = row.split('|')
        val period = f.getOrNull(1)?.trim().orEmpty()
        val downUsed = f.getOrNull(2)?.trim()?.toLongOrNull()
        val downEff = f.getOrNull(3)?.trim()?.toLongOrNull()
        val downPct = f.getOrNull(4)?.trim()
        val upUsed = f.getOrNull(5)?.trim()?.toLongOrNull()
        val upEff = f.getOrNull(6)?.trim()?.toLongOrNull()
        val upPct = f.getOrNull(7)?.trim()
        val active = f.getOrNull(8)?.trim()
        val per = when (period) {
            "daily" -> if (ar) "النهاردة" else "today"
            "monthly" -> if (ar) "الشهر ده" else "this month"
            else -> period
        }
        fun side(used: Long?, eff: Long?, pct: String?, ar: Boolean): String =
            "${used?.let { bytes(it, ar) } ?: "?"} / ${eff?.let { if (it == 0L) (if (ar) "مفتوح" else "unlimited") else bytes(it, ar) } ?: "?"}" +
                if (!pct.isNullOrBlank() && eff != null && eff > 0) " ($pct%)" else ""
        val parts = mutableListOf(if (ar)
            "📦 استهلاك الجهاز $per: تنزيل ${side(downUsed, downEff, downPct, true)}، رفع ${side(upUsed, upEff, upPct, true)}."
        else "📦 Device usage $per: down ${side(downUsed, downEff, downPct, false)}, up ${side(upUsed, upEff, upPct, false)}.")
        val pctMax = listOfNotNull(downPct?.toDoubleOrNull(), upPct?.toDoubleOrNull()).maxOrNull()
        when {
            active != null && active != "0" -> parts += if (ar)
                "⚠️ الكوتا خلصت والعقوبة شغالة دلوقتي على الجهاز ده."
            else "⚠️ The quota is exhausted and the penalty is active on this device now."
            pctMax != null && pctMax >= 90 -> parts += if (ar)
                "⚠️ قرب يخلّص الكوتا (أكتر من 90%)."
            else "⚠️ Almost out of quota (over 90% used)."
            pctMax != null && pctMax >= 80 -> parts += if (ar)
                "ℹ️ عدّى 80% من الكوتا."
            else "ℹ️ Over 80% of the quota used."
            else -> parts += if (ar) "✅ لسه في حدود الكوتا بأمان."
            else "✅ Still safely within quota."
        }
        return parts.joinToString("\n")
    }

    private fun capabilities(out: String, ar: Boolean): String {
        val htb = kv(out, "tc_htb"); val ipv6 = kv(out, "tc_ipv6")
        val clsact = kv(out, "tc_clsact"); val fq = kv(out, "tc_fq_codel")
        if (htb == null && ipv6 == null) return unparsed(ar)
        val parts = mutableListOf<String>()
        parts += if (htb == "1") {
            if (ar) "✅ الجهاز يقدر يحدّد سرعة التنزيل لكل جهاز لوحده."
            else "✅ This device can limit download speed per device."
        } else if (htb == null) {
            if (ar) "⚠️ مش متأكدين إن الجهاز يقدر يحدّد سرعة التنزيل لكل جهاز (الفحص ما رجّعش النتيجة دي)."
            else "⚠️ Per-device download limiting is unconfirmed (the probe did not return that result)."
        } else {
            if (ar) "❌ الجهاز مش قادر يحدّد سرعة التنزيل بالطريقة المعتادة (HTB مش متاح)."
            else "❌ This device cannot limit download the usual way (HTB unavailable)."
        }
        parts += when (ipv6) {
            "1" -> if (ar) "✅ حدود IPv6 مدعومة، يعني الحد بيغطي النوعين من العناوين."
            else "✅ IPv6 limits are supported, so limits cover both address types."
            "0" -> if (ar) "⚠️ حدود IPv6 مش مدعومة على الجهاز ده، فالحدود على IPv4 بس، وحركة IPv6 ممكن تعدّي من غير حد."
            else "⚠️ IPv6 limits are not supported on this device, so limits are IPv4-only and IPv6 traffic may pass unlimited."
            else -> if (ar) "⚠️ مش متأكدين إن حدود IPv6 مدعومة هنا."
            else "⚠️ IPv6 limit support here is unconfirmed."
        }
        if (clsact == "0") parts += if (ar)
            "⚠️ خطاف حدود الرفع (clsact) مش متاح، فحد الرفع ممكن ما يشتغلش."
        else "⚠️ The upload-limit hook (clsact) is unavailable, so upload limits may not work."
        if (fq != null && fq != "1" && fq != "yes") parts += if (ar)
            "ℹ️ تحسين زمن الاستجابة (fq_codel) مش متاح؛ الحدود شغالة من غيره عادي."
        else "ℹ️ Latency improvement (fq_codel) is unavailable; limits work without it."
        return parts.joinToString("\n")
    }

    private fun analytics(out: String, ar: Boolean): String {
        if (out.contains("No analytics samples")) return if (ar)
            "ℹ️ لسه مفيش قياسات استهلاك متسجلة. شغّل المشرف وسيب الهوت سبوت شغال شوية وبعدين ارجع."
        else "ℹ️ No usage measurements recorded yet. Start the supervisor, leave the hotspot on a while, then come back."
        val today = Regex("""RX ([0-9.]+) MiB, TX ([0-9.]+) MiB""").find(out)
        val age = Regex("""Sample age: (\d+)s""").find(out)?.groupValues?.get(1)?.toLongOrNull()
        val devRows = out.lineSequence().count { it.contains("down ") && it.contains("MiB") }
        val parts = mutableListOf<String>()
        if (today != null) parts += if (ar)
            "📊 استهلاك الهوت سبوت النهاردة: تنزيل ${today.groupValues[2]} ميجا للأجهزة، ورفع ${today.groupValues[1]} ميجا من الأجهزة."
        else "📊 Hotspot usage today: ${today.groupValues[2]} MiB down to devices, ${today.groupValues[1]} MiB up from devices."
        if (devRows > 0) parts += if (ar)
            "📱 الاستهلاك متقسم على $devRows جهاز النهاردة (التفاصيل تحت)."
        else "📱 Usage is split across $devRows device(s) today (details below)."
        if (age != null) parts += if (age <= 180) {
            if (ar) "✅ القياس حديث (من ${duration(age, true)})."
            else "✅ Measurement is fresh (${duration(age, false)} old)."
        } else {
            if (ar) "⚠️ آخر قياس من ${duration(age, true)}، فالأرقام ممكن تكون قديمة. المشرف شغال؟"
            else "⚠️ Last measurement is ${duration(age, false)} old, so numbers may be stale. Is the supervisor running?"
        }
        if (parts.isEmpty()) return unparsed(ar)
        return parts.joinToString("\n")
    }

    private fun analyticsHistory(out: String, ar: Boolean): String {
        val rows = out.lineSequence().filter { it.contains('|') }.toList()
        if (rows.isEmpty()) return if (ar)
            "ℹ️ مفيش سجل استهلاك يومي لسه."
        else "ℹ️ No daily usage history yet."
        val last = rows.last().split('|')
        val day = last.getOrNull(0)?.trim()
        val rx = last.getOrNull(2)?.trim()?.toLongOrNull()
        val tx = last.getOrNull(3)?.trim()?.toLongOrNull()
        return if (ar)
            "📊 سجل الاستهلاك فيه ${rows.size} يوم. آخر يوم مسجل ($day): تنزيل ${tx?.let { bytes(it, true) } ?: "?"} للأجهزة ورفع ${rx?.let { bytes(it, true) } ?: "?"} من الأجهزة."
        else "📊 Usage history has ${rows.size} day(s). Latest ($day): ${tx?.let { bytes(it, false) } ?: "?"} down to devices, ${rx?.let { bytes(it, false) } ?: "?"} up from devices."
    }

    private fun log(out: String, ar: Boolean): String {
        val lines = out.lineSequence().filter { it.isNotBlank() }.toList()
        if (lines.isEmpty() || out.contains("(no log yet)")) return if (ar)
            "ℹ️ مفيش سجل أحداث لسه. السجل بيتملى لما المحرك يشتغل ويعمل حاجة."
        else "ℹ️ No event log yet. It fills up once the engine runs and does something."
        val errors = lines.count { it.contains("ERROR") || it.contains("FAIL") }
        val warns = lines.count { it.contains("WARN") }
        val parts = mutableListOf(if (ar)
            "📜 آخر ${lines.size} سطر من سجل المحرك."
        else "📜 Last ${lines.size} lines of the engine log.")
        when {
            errors > 0 -> parts += if (ar)
                "❌ فيه $errors سطر خطأ في اللي شايفه. لو فيه حاجة مش شغالة، دي أول حتة تبص فيها."
            else "❌ There are $errors error line(s) in view. If something is not working, look here first."
            warns > 0 -> parts += if (ar)
                "⚠️ فيه $warns تنبيه، من غير أخطاء قاطعة."
            else "⚠️ There are $warns warning(s), no hard errors."
            else -> parts += if (ar) "✅ مفيش أخطاء ولا تنبيهات في السطور دي."
            else "✅ No errors or warnings in these lines."
        }
        return parts.joinToString("\n")
    }

    private fun diagExport(out: String, exit: Int, ar: Boolean): String {
        if (exit != 0) return failed(ar)
        val path = Regex("""(/[^\s]+\.txt)""").find(out)?.groupValues?.get(1)
        return if (ar)
            "✅ ملف التشخيص اتعمل${path?.let { " في $it" } ?: ""}. ابعته زي ما هو لما تبلغ عن مشكلة، هو فيه كل اللي المطوّر محتاجه."
        else "✅ Diagnostic file created${path?.let { " at $it" } ?: ""}. Send it as-is when reporting a problem; it has everything the developer needs."
    }

    private fun database(l: String, out: String, exit: Int, ar: Boolean): String {
        if (exit != 0) return failed(ar)
        return when {
            l.contains("backup") -> if (ar)
                "✅ اتعملت نسخة احتياطية من بيانات المحرك (الأجهزة والحدود والإعدادات)."
            else "✅ A backup of the engine data (devices, limits, settings) was made."
            l.contains("repair") -> if (ar)
                "✅ فحص إصلاح البيانات خلص. لو كان فيه حاجة بايظة، المحرك صلّحها أو قال عليها في التفاصيل."
            else "✅ Data repair check finished. Anything broken was fixed or named in the details."
            else -> action(l, out, exit, ar)
        }
    }

    private fun settings(out: String, ar: Boolean): String {
        fun v(key: String) = kv(out, key)
        val parts = mutableListOf<String>()
        v("interval")?.toLongOrNull()?.let {
            parts += if (ar) "⏱️ المحرك بيراجع الحالة كل $it ثانية."
            else "⏱️ The engine re-checks state every ${it}s."
        }
        fun onOff(key: String, arText: String, enText: String) {
            when (v(key)) {
                "1" -> parts += (if (ar) "✅ $arText: شغال." else "✅ $enText: on.")
                "0" -> parts += (if (ar) "ℹ️ $arText: مقفول." else "ℹ️ $enText: off.")
            }
        }
        onOff("manage_offload", "إدارة تسريع الهاردوير", "Hardware-offload management")
        onOff("strict_dual_stack", "التشدد في تغطية IPv6", "Strict IPv6 coverage")
        onOff("allow_replace_foreign", "استبدال قواعد سرعة غريبة", "Replacing foreign speed rules")
        when (v("portal")) {
            "1" -> parts += if (ar) "✅ البورتال مفعّل في الإعدادات."
            else "✅ Portal is enabled in settings."
            "0" -> parts += if (ar) "ℹ️ البورتال مقفول في الإعدادات."
            else "ℹ️ Portal is disabled in settings."
        }
        v("portal_method")?.takeIf { it != "(unset)" }?.let {
            parts += if (ar) "🧪 طريقة تجربة الاعتراض المحفوظة: $it."
            else "🧪 Saved trial interception method: $it."
        }
        if (parts.isEmpty()) return unparsed(ar)
        return parts.joinToString("\n")
    }

    private fun settingSet(l: String, exit: Int, ar: Boolean): String {
        if (exit != 0) return failed(ar)
        val key = Regex("""set (?:settings )?(\S+?)(?:=|\s)(\S+)""").find(l)
        val name = key?.groupValues?.get(1) ?: ""
        val value = key?.groupValues?.get(2) ?: ""
        val friendly = when (name) {
            "interval" -> if (ar) "فترة المراجعة بقت $value ثانية" else "check interval is now ${value}s"
            "manage_offload" -> if (ar) "إدارة تسريع الهاردوير بقت ${if (value == "1") "شغالة" else "مقفولة"}"
                else "hardware-offload management is now ${if (value == "1") "on" else "off"}"
            "strict_dual_stack" -> if (ar) "التشدد في IPv6 بقى ${if (value == "1") "شغال" else "مقفول"}"
                else "strict IPv6 is now ${if (value == "1") "on" else "off"}"
            "allow_replace_foreign" -> if (ar) "استبدال القواعد الغريبة بقى ${if (value == "1") "مسموح" else "ممنوع"}"
                else "replacing foreign rules is now ${if (value == "1") "allowed" else "blocked"}"
            else -> if (ar) "الإعداد $name بقى $value" else "setting $name is now $value"
        }
        return if (ar) "✅ اتحفظ: $friendly."
        else "✅ Saved: $friendly."
    }

    private fun version(out: String, ar: Boolean): String {
        val v = kv(out, "version"); val code = kv(out, "versionCode")
        if (v == null) return unparsed(ar)
        return if (ar)
            "ℹ️ ملف تعريف المحرك الداخلي بيقول $v${code?.let { " (رقم بناء داخلي $it)" } ?: ""}؛ ده رقم تركيبة المحرك المدمجة، مش نسخة التطبيق ولا معناه إن التطبيق قديم. نسخة التطبيق الحقيقية فوق في حول، والتحديث بتثبيت APK أحدث فوقه."
        else "ℹ️ The internal engine profile says $v${code?.let { " (internal build $it)" } ?: ""}; that is the embedded engine composition number, not the app version and not a sign the app is old. The real app version is above in About, and updating is installing a newer APK over it."
    }

    /** QoS status verbatim block (also reused for the dashboard summary). */
    fun qosStatus(out: String, ar: Boolean): String {
        val parts = mutableListOf<String>()
        val mode = lineValue(out, "Mode:")
        val saved = lineValue(out, "Saved policy:")
        val supervisor = lineValue(out, "Supervisor:")
        val upload = lineValue(out, "Upload limit:")
        val devPolicies = lineValue(out, "Device policies:")?.toIntOrNull()
        val devUp = lineValue(out, "Device upload policies:")?.toIntOrNull()
        val live = lineValue(out, "Live state:")
        when {
            mode == null -> {}
            mode == "none" || mode == "devices-only" -> parts += if (ar)
                "ℹ️ مفيش حد سرعة عام شغال دلوقتي على الهوت سبوت${if (mode == "devices-only") "، الحدود شغالة على أجهزة بعينها بس" else ""}."
            else "ℹ️ No global speed limit is active on the hotspot right now${if (mode == "devices-only") "; limits apply to specific devices only" else ""}."
            mode.startsWith("not applied") -> parts += if (ar)
                "⚠️ فيه حد محفوظ بس مش مطبّق فعليًا دلوقتي. المشرف المفروض يصلحه في دورته الجاية؛ لو فضل كده شغّل الدكتور."
            else "⚠️ A limit is saved but not actually applied right now. The supervisor should repair it next cycle; if it stays, run the doctor."
            else -> {
                val rate = saved?.let { parseRateKbps(it) }
                parts += if (ar)
                    "✅ حد التنزيل العام شغال${rate?.let { " بسرعة ${rateKbps(it, true)}" } ?: ""} لكل الأجهزة مع بعض."
                else "✅ Global download limit is active${rate?.let { " at ${rateKbps(it, false)}" } ?: ""} for all devices together."
            }
        }
        if (live != null && live.contains("differs")) parts += if (ar)
            "⚠️ الحالة الفعلية مختلفة عن المحفوظة، والدورة الجاية هتصلحها."
        else "⚠️ Live state differs from the saved policy; the next cycle repairs it."
        when {
            upload == null -> {}
            upload.startsWith("<none> (per-device") -> parts += if (ar)
                "ℹ️ مفيش حد رفع عام، حدود الرفع شغالة على أجهزة بعينها بس."
            else "ℹ️ No global upload limit; upload limits apply to specific devices only."
            upload.startsWith("<none>") -> parts += if (ar)
                "ℹ️ مفيش حد رفع (upload) مضبوط."
            else "ℹ️ No upload limit is set."
            upload.contains("NOT enforced") -> {
                val rate = Regex("""(\d+) kbit/s""").find(upload)?.groupValues?.get(1)?.toDoubleOrNull()
                parts += if (ar)
                    "❌ حد الرفع${rate?.let { " (${rateKbps(it, true)})" } ?: ""} مركّب بس مش ماسك فعليًا، الحركة بتعدّي بره التحكم (تسريع هاردوير غالبًا)."
                else "❌ The upload limit${rate?.let { " (${rateKbps(it, false)})" } ?: ""} is installed but NOT actually holding; traffic bypasses control (likely hardware offload)."
            }
            upload.contains("enforced") -> {
                val rate = Regex("""(\d+) kbit/s""").find(upload)?.groupValues?.get(1)?.toDoubleOrNull()
                parts += if (ar)
                    "✅ حد الرفع${rate?.let { " (${rateKbps(it, true)})" } ?: ""} شغال ومثبت بالاختبار إنه ماسك."
                else "✅ The upload limit${rate?.let { " (${rateKbps(it, false)})" } ?: ""} is active and probe-verified to hold."
            }
            upload.contains("unverified") -> parts += if (ar)
                "⚠️ حد الرفع مركّب بس لسه مش متأكدين إنه ماسك فعليًا."
            else "⚠️ The upload limit is installed but not yet verified to hold."
            else -> parts += if (ar) "حد الرفع: $upload" else "Upload limit: $upload"
        }
        if (devPolicies != null && devPolicies > 0) parts += if (ar)
            "📱 حدود تنزيل خاصة بـ $devPolicies جهاز."
        else "📱 Per-device download limits: $devPolicies."
        if (devUp != null && devUp > 0) parts += if (ar)
            "📱 حدود رفع خاصة بـ $devUp جهاز."
        else "📱 Per-device upload limits: $devUp."
        when {
            supervisor == null -> {}
            supervisor.startsWith("running") -> parts += if (ar)
                "✅ المشرف شغال وبيتابع."
            else "✅ Supervisor is running and watching."
            supervisor.startsWith("stale") -> parts += if (ar)
                "⚠️ المشرف شكله علّق (نبضته قديمة). وقّفه وشغّله تاني."
            else "⚠️ The supervisor looks stuck (stale heartbeat). Stop and start it again."
            supervisor.startsWith("not running") -> parts += if (ar)
                "⚠️ المشرف واقف، فمحدش بيتابع الأجهزة الجديدة. شغّله من الداشبورد."
            else "⚠️ Supervisor is stopped, so new devices are not watched. Start it from the Dashboard."
        }
        val warnings = out.lineSequence().filter { it.contains("WARNING") }.count()
        if (warnings > 0) parts += if (ar)
            "⚠️ فيه $warnings تحذير في حالة الحدود (التفاصيل تحت)."
        else "⚠️ There are $warnings warning(s) in the limit state (details below)."
        if (parts.isEmpty()) return unparsed(ar)
        return parts.joinToString("\n")
    }

    /** Dashboard one-look summary from the raw reads refreshStatus already did. */
    fun dashboardSummary(iface: String, gateway: String, portalOut: String,
                         qosOut: String, deviceCount: Int, ar: Boolean): String {
        val parts = mutableListOf<String>()
        val hotspotOn = iface.isNotBlank() && !iface.contains("unknown") &&
            !iface.contains("off") && iface != "<none>"
        parts += if (hotspotOn) {
            if (ar) "✅ الهوت سبوت شغال على $iface${if (gateway.isNotBlank() && gateway != "unknown") "، والموبايل واصل للراوتر عن طريق $gateway" else ""}."
            else "✅ Hotspot is on ($iface)${if (gateway.isNotBlank() && gateway != "unknown") ", phone reaches the router via $gateway" else ""}."
        } else {
            if (ar) "ℹ️ الهوت سبوت مش شغال دلوقتي (أو مش قادرين نكتشفه). شغّله من إعدادات الموبايل وبعدين حدّث الحالة."
            else "ℹ️ The hotspot is off right now (or cannot be detected). Turn it on in phone settings, then refresh."
        }
        parts += if (deviceCount > 0) {
            if (ar) "📱 أجهزة مسجلة عند المحرك: $deviceCount."
            else "📱 Devices known to the engine: $deviceCount."
        } else {
            if (ar) "📱 مفيش أجهزة متصلة أو مسجلة لسه."
            else "📱 No devices connected or recorded yet."
        }
        val qos = qosStatus(qosOut, ar)
        if (!qos.startsWith("ℹ️ ما قدرناش") && !qos.startsWith("ℹ️ We could not"))
            parts += qos
        val portal = portalStatus(portalOut, ar)
        if (!portal.startsWith("ℹ️ ما قدرناش") && !portal.startsWith("ℹ️ We could not"))
            parts += portal.lineSequence().first()
        return parts.joinToString("\n")
    }

    /** One device card's plain line, from its registry fields. */
    fun deviceSummary(state: String, policy: String, quota: String,
                      timer: String, badge: String, ar: Boolean): String {
        val parts = mutableListOf<String>()
        parts += when {
            state.contains("block", ignoreCase = true) || badge.contains("block", ignoreCase = true) ->
                if (ar) "🚫 الجهاز ده محظور: مش هيوصل للنت." else "🚫 This device is blocked: no internet."
            state.contains("connect", ignoreCase = true) || state.contains("active", ignoreCase = true) ||
                state.contains("reach", ignoreCase = true) ->
                if (ar) "✅ الجهاز متصل دلوقتي." else "✅ Device is connected now."
            state.isNotBlank() && state != "-" ->
                if (ar) "ℹ️ حالة الجهاز: $state." else "ℹ️ Device state: $state."
            else -> if (ar) "ℹ️ حالة الاتصال مش معروفة." else "ℹ️ Connection state unknown."
        }
        val rate = policy.takeIf { it.isNotBlank() && it != "-" }
            ?.let { Regex("""(\d+(?:\.\d+)?)\s*([kKmM])?""").find(it) }
            ?.let { parseRateKbps(it.value) }
        parts += when {
            rate != null -> if (ar)
                "🐢 حد التنزيل الخاص بيه: ${rateKbps(rate, true)}."
            else "🐢 Its own download limit: ${rateKbps(rate, false)}."
            policy.isNotBlank() && policy != "-" && !policy.contains("none", ignoreCase = true) ->
                if (ar) "🐢 سياسة الحد: $policy." else "🐢 Limit policy: $policy."
            else -> if (ar) "ℹ️ مالوش حد سرعة خاص؛ بيخضع للحد العام لو موجود."
            else "ℹ️ No personal speed limit; the global limit applies if set."
        }
        if (quota.isNotBlank() && quota != "-") parts += if (ar)
            "📦 عليه كوتا استهلاك: $quota."
        else "📦 Usage quota: $quota."
        if (timer.isNotBlank() && timer != "-") parts += if (ar)
            "⏱️ عليه حد مؤقت: $timer."
        else "⏱️ Timed limit: $timer."
        return parts.joinToString("\n")
    }

    // ---- generic action fallback -------------------------------------------

    private fun action(l: String, out: String, exit: Int, ar: Boolean): String {
        if (exit != 0) {
            val first = out.lineSequence().firstOrNull { it.isNotBlank() }?.take(140)
            return failed(ar) + if (!first.isNullOrBlank())
                (if (ar) "\nرسالة المحرك: $first" else "\nEngine said: $first") else ""
        }
        val rateToken = Regex("""(\d+(?:\.\d+)?[kKmM])\b""").find(l)?.groupValues?.get(1)
        val rate = rateToken?.let { parseRateKbps(it) }
        return when {
            l.contains("apply-global-up") -> if (ar)
                "✅ حد الرفع العام اتركّب${rate?.let { " بسرعة ${rateKbps(it, true)}" } ?: ""}. ملحوظة: على بعض الأجهزة تسريع الهاردوير بيعدّي الرفع بره التحكم، وحالة الحدود هتقول بصراحة هو ماسك ولا لا."
            else "✅ Global upload limit installed${rate?.let { " at ${rateKbps(it, false)}" } ?: ""}. Note: on some devices hardware offload bypasses upload control; the limit status will say honestly whether it holds."
            l.contains("apply-global") -> if (ar)
                "✅ حد التنزيل العام اتركّب${rate?.let { " بسرعة ${rateKbps(it, true)}" } ?: ""} على كل الأجهزة مع بعض."
            else "✅ Global download limit installed${rate?.let { " at ${rateKbps(it, false)}" } ?: ""} for all devices together."
            l.contains("clear-global-up") -> if (ar)
                "✅ حد الرفع العام اتشال. الرفع بقى مفتوح."
            else "✅ Global upload limit removed. Upload is open again."
            l.contains("clear-global") -> if (ar)
                "✅ حد التنزيل العام اتشال. التنزيل بقى مفتوح (إلا حدود الأجهزة الخاصة لو موجودة)."
            else "✅ Global download limit removed. Download is open (except per-device limits if any)."
            l.contains("clear device limits") -> if (ar)
                "✅ كل حدود الأجهزة الخاصة اتشالت."
            else "✅ All per-device limits removed."
            l.contains("remove device upload") -> if (ar)
                "✅ حد رفع الجهاز اتشال."
            else "✅ Device upload limit removed."
            l.contains("device upload") -> if (ar)
                "✅ حد رفع الجهاز اتركّب${rate?.let { " بسرعة ${rateKbps(it, true)}" } ?: ""}."
            else "✅ Device upload limit installed${rate?.let { " at ${rateKbps(it, false)}" } ?: ""}."
            l.contains("remove device") -> if (ar)
                "✅ حد الجهاز اتشال، وبقى يخضع للحد العام بس."
            else "✅ Device limit removed; only the global limit applies now."
            l.startsWith("device ") -> if (ar)
                "✅ حد تنزيل الجهاز اتركّب${rate?.let { " بسرعة ${rateKbps(it, true)}" } ?: ""}، وهو مربوط بالجهاز نفسه مش بعنوانه بس."
            else "✅ Device download limit installed${rate?.let { " at ${rateKbps(it, false)}" } ?: ""}, bound to the device itself."
            l.contains("block") && !l.contains("unblock") -> if (ar)
                "🚫 الجهاز اتحظر: مش هيوصل للنت لحد ما تفك الحظر."
            else "🚫 Device blocked: no internet until you unblock it."
            l.contains("cancel timer") -> if (ar)
                "✅ الحد المؤقت/الحظر اتلغى ورجع الوضع العادي."
            else "✅ Timed limit/block cancelled; back to normal."
            l.contains("cancel global timer") -> if (ar)
                "✅ الحد العام المؤقت اتلغى."
            else "✅ Timed global limit cancelled."
            l.contains("timed global") -> if (ar)
                "⏱️ الحد العام المؤقت بدأ${rate?.let { " بسرعة ${rateKbps(it, true)}" } ?: ""}، وبعد المدة هيرجع الوضع اللي قبله لوحده."
            else "⏱️ Timed global limit started${rate?.let { " at ${rateKbps(it, false)}" } ?: ""}; the previous setting returns by itself afterwards."
            l.contains("quota set") -> if (ar)
                "✅ الكوتا اتضبطت بالفترة ومعدل الخنق اللي اخترتهم. التنزيل بيتخنق لما يخلص؛ الرفع بيتحسب بس. كوتات الجهاز على IPv4 بس، ولو فيه مؤقت أو حظر شغال فإطلاق الكوتا ممكن يتأجل لحد ما يخلصوا."
            else "✅ Quota set with the period and throttle rate you chose. Download throttles when exhausted; upload is counted only. Device quotas are IPv4-only, and if a timer or block is running the quota firing may be deferred until it ends."
            l.contains("quota clear") -> if (ar)
                "✅ كوتا الجهاز اتشالت، واستهلاكه بقى مفتوح."
            else "✅ Device quota removed; its usage is unlimited again."
            out.isBlank() -> if (ar)
                "✅ العملية خلصت بنجاح، والمحرك ما رجّعش تفاصيل إضافية."
            else "✅ Done successfully; the engine returned no extra detail."
            else -> if (ar)
                "✅ العملية خلصت بنجاح. التفاصيل في الناتج الخام تحت."
            else "✅ Done successfully. Details are in the raw output below."
        }
    }
}
