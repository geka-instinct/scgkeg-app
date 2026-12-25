package com.geka.scgkeg

/**
 * Full UI language support, 12 languages. English is the base/default
 * language (fresh installs start in English; an existing saved choice
 * is kept). Tables are keyed by the English source string; Egyptian
 * Arabic lives in [AR] below, the other ten languages in Lang*.kt
 * files. Proper names (SCGKEG, Shizuku, KernelSU), MAC/IP/paths and raw
 * engine output stay untranslated and LTR. Plain-language summaries
 * are generated in Egyptian Arabic or English by Plain.kt; for the
 * other languages the English summary is rendered through
 * [translatePlain], whose sentence templates (with $placeholders for
 * the parsed values) are part of every language table. The build-time
 * gate scripts/check-i18n.py fails if any key is missing in any
 * language.
 */
object I18n {

    /** One selectable language. [native] is its own spelling of its
     *  name, [flag] its country flag emoji (Egypt for Arabic). */
    data class Lang(val code: String, val englishName: String,
                    val native: String, val flag: String, val rtl: Boolean)

    /** Sorted alphabetically by English name (GEKA's order rule). */
    val LANGS: List<Lang> = listOf(
        Lang("zh", "Chinese", "中文", "🇨🇳", false),
        Lang("nl", "Dutch", "Nederlands", "🇳🇱", false),
        Lang("ar-EG", "Egyptian Arabic", "مصري", "🇪🇬", true),
        Lang("en", "English", "English", "🇬🇧", false),
        Lang("fr", "French", "Français", "🇫🇷", false),
        Lang("de", "German", "Deutsch", "🇩🇪", false),
        Lang("it", "Italian", "Italiano", "🇮🇹", false),
        Lang("ja", "Japanese", "日本語", "🇯🇵", false),
        Lang("ko", "Korean", "한국어", "🇰🇷", false),
        Lang("fa", "Persian", "فارسی", "🇮🇷", true),
        Lang("ru", "Russian", "Русский", "🇷🇺", false),
        Lang("es", "Spanish", "Español", "🇪🇸", false)
    )

    fun lang(code: String): Lang = LANGS.firstOrNull { it.code == code }
        ?: LANGS.first { it.code == "en" }

    /** Language names written in each display language, keyed by
     *  display-language code then target-language code. */
    private val NAMES: Map<String, Map<String, String>> = mapOf(
        "en" to mapOf("zh" to "Chinese", "nl" to "Dutch", "ar-EG" to "Egyptian Arabic",
            "en" to "English", "fr" to "French", "de" to "German", "it" to "Italian",
            "ja" to "Japanese", "ko" to "Korean", "fa" to "Persian", "ru" to "Russian",
            "es" to "Spanish"),
        "ar-EG" to mapOf("zh" to "الصينية", "nl" to "الهولندية", "ar-EG" to "العربية المصرية",
            "en" to "الإنجليزية", "fr" to "الفرنسية", "de" to "الألمانية", "it" to "الإيطالية",
            "ja" to "اليابانية", "ko" to "الكورية", "fa" to "الفارسية", "ru" to "الروسية",
            "es" to "الإسبانية"),
        "es" to mapOf("zh" to "Chino", "nl" to "Neerlandés", "ar-EG" to "Árabe egipcio",
            "en" to "Inglés", "fr" to "Francés", "de" to "Alemán", "it" to "Italiano",
            "ja" to "Japonés", "ko" to "Coreano", "fa" to "Persa", "ru" to "Ruso",
            "es" to "Español"),
        "it" to mapOf("zh" to "Cinese", "nl" to "Olandese", "ar-EG" to "Arabo egiziano",
            "en" to "Inglese", "fr" to "Francese", "de" to "Tedesco", "it" to "Italiano",
            "ja" to "Giapponese", "ko" to "Coreano", "fa" to "Persiano", "ru" to "Russo",
            "es" to "Spagnolo"),
        "fr" to mapOf("zh" to "Chinois", "nl" to "Néerlandais", "ar-EG" to "Arabe égyptien",
            "en" to "Anglais", "fr" to "Français", "de" to "Allemand", "it" to "Italien",
            "ja" to "Japonais", "ko" to "Coréen", "fa" to "Persan", "ru" to "Russe",
            "es" to "Espagnol"),
        "de" to mapOf("zh" to "Chinesisch", "nl" to "Niederländisch", "ar-EG" to "Ägyptisches Arabisch",
            "en" to "Englisch", "fr" to "Französisch", "de" to "Deutsch", "it" to "Italienisch",
            "ja" to "Japanisch", "ko" to "Koreanisch", "fa" to "Persisch", "ru" to "Russisch",
            "es" to "Spanisch"),
        "nl" to mapOf("zh" to "Chinees", "nl" to "Nederlands", "ar-EG" to "Egyptisch Arabisch",
            "en" to "Engels", "fr" to "Frans", "de" to "Duits", "it" to "Italiaans",
            "ja" to "Japans", "ko" to "Koreaans", "fa" to "Perzisch", "ru" to "Russisch",
            "es" to "Spaans"),
        "ru" to mapOf("zh" to "Китайский", "nl" to "Нидерландский", "ar-EG" to "Египетский арабский",
            "en" to "Английский", "fr" to "Французский", "de" to "Немецкий", "it" to "Итальянский",
            "ja" to "Японский", "ko" to "Корейский", "fa" to "Персидский", "ru" to "Русский",
            "es" to "Испанский"),
        "zh" to mapOf("zh" to "中文", "nl" to "荷兰语", "ar-EG" to "埃及阿拉伯语",
            "en" to "英语", "fr" to "法语", "de" to "德语", "it" to "意大利语",
            "ja" to "日语", "ko" to "韩语", "fa" to "波斯语", "ru" to "俄语",
            "es" to "西班牙语"),
        "ja" to mapOf("zh" to "中国語", "nl" to "オランダ語", "ar-EG" to "エジプトアラビア語",
            "en" to "英語", "fr" to "フランス語", "de" to "ドイツ語", "it" to "イタリア語",
            "ja" to "日本語", "ko" to "韓国語", "fa" to "ペルシア語", "ru" to "ロシア語",
            "es" to "スペイン語"),
        "ko" to mapOf("zh" to "중국어", "nl" to "네덜란드어", "ar-EG" to "이집트 아랍어",
            "en" to "영어", "fr" to "프랑스어", "de" to "독일어", "it" to "이탈리아어",
            "ja" to "일본어", "ko" to "한국어", "fa" to "페르시아어", "ru" to "러시아어",
            "es" to "스페인어"),
        "fa" to mapOf("zh" to "چینی", "nl" to "هلندی", "ar-EG" to "عربی مصری",
            "en" to "انگلیسی", "fr" to "فرانسوی", "de" to "آلمانی", "it" to "ایتالیایی",
            "ja" to "ژاپنی", "ko" to "کره‌ای", "fa" to "فارسی", "ru" to "روسی",
            "es" to "اسپانیایی")
    )

    /** Picker label, e.g. `Egyptian Arabic (مصري) 🇪🇬` in English UI:
     *  name in the display language, own spelling in parentheses, flag. */
    fun label(target: Lang, displayCode: String): String {
        val shown = NAMES[displayCode]?.get(target.code) ?: target.englishName
        return "$shown (${target.native}) ${target.flag}"
    }

    private fun table(code: String): Map<String, String>? = when (code) {
        "en" -> null
        "ar-EG" -> AR
        "es" -> LangEs.MAP
        "it" -> LangIt.MAP
        "fr" -> LangFr.MAP
        "de" -> LangDe.MAP
        "nl" -> LangNl.MAP
        "ru" -> LangRu.MAP
        "zh" -> LangZh.MAP
        "ja" -> LangJa.MAP
        "ko" -> LangKo.MAP
        "fa" -> LangFa.MAP
        else -> null
    }

    // No dot in the placeholder charset: "$v." is placeholder $v plus a
    // sentence period, and eating the period glued it mid-sentence in
    // translations that place the value before the verb.
    private val PLACEHOLDER = Regex("""\$\{[^}]+\}|\$[A-Za-z_][A-Za-z0-9_]*""")

    /** Compiled template patterns per language: key template -> regex. */
    private val patternCache = mutableMapOf<String, List<Pair<Regex, String>>>()

    private fun patterns(code: String, table: Map<String, String>):
            List<Pair<Regex, String>> = patternCache.getOrPut(code) {
        table.entries.filter { it.key.contains('$') }
            .sortedByDescending { it.key.length }
            .map { (key, value) ->
                val sb = StringBuilder("^")
                var last = 0
                for (m in PLACEHOLDER.findAll(key)) {
                    sb.append(Regex.escape(key.substring(last, m.range.first)))
                    sb.append("(.+?)")
                    last = m.range.last + 1
                }
                sb.append(Regex.escape(key.substring(last))).append("$")
                Regex(sb.toString(), RegexOption.DOT_MATCHES_ALL) to value
            }
    }

    private fun fill(template: String, values: List<String>): String {
        var i = 0
        return PLACEHOLDER.replace(template) {
            if (i < values.size) values[i++] else it.value
        }
    }

    /** Translate English fragments inside a captured template value
     *  (e.g. "unlimited", "per day", "the global limit for all
     *  devices") so they do not stay English inside a translated
     *  sentence. Captured values are English source text, so short
     *  fragments are safe to replace as whole words here. */
    private fun translateCaptured(value: String,
                                  table: Map<String, String>): String {
        table[value]?.let { return it }
        var out = value
        for ((key, v) in table.entries
                .filter { !it.key.contains('$') }
                .sortedByDescending { it.key.length }) {
            if (key.length >= 12) {
                if (out.contains(key)) out = out.replace(key, v)
            } else if (key.length >= 2) {
                out = Regex("\\b" + Regex.escape(key) + "\\b")
                    .replace(out, Regex.escapeReplacement(v))
            }
        }
        return out
    }

    /** Translate one UI string (exact key, else $template match). */
    fun tr(en: String, code: String): String {
        val table = table(code) ?: return en
        table[en]?.let { return it }
        if (!en.contains('$')) {
            for ((regex, value) in patterns(code, table)) {
                val m = regex.matchEntire(en) ?: continue
                return fill(value, m.groupValues.drop(1)
                    .map { translateCaptured(it, table) })
            }
        }
        return en
    }

    /**
     * Render an English plain-language summary (Plain.kt) in [code]:
     * whole lines first, then sentence templates inside a line.
     * Values parsed from the engine (rates, counts, MACs) pass through
     * the $placeholders unchanged.
     */
    fun translatePlain(text: String, code: String): String {
        val table = table(code) ?: return text
        if (code == "ar-EG") return text
        return text.lines().joinToString("\n") { line ->
            var out = tr(line, code)
            if (out == line) {
                for ((regex, value) in patterns(code, table)) {
                    // A template ending in a placeholder cannot be
                    // substring-matched: the trailing capture would
                    // swallow one character and corrupt the value.
                    if (regex.pattern.endsWith("(.+?)$")) continue
                    // Substring form of the anchored template pattern.
                    val sub = Regex(regex.pattern.removePrefix("^").removeSuffix("$"),
                        RegexOption.DOT_MATCHES_ALL)
                    val m = sub.find(out) ?: continue
                    out = out.substring(0, m.range.first) +
                        fill(value, m.groupValues.drop(1)
                            .map { translateCaptured(it, table) }) +
                        out.substring(m.range.last + 1)
                }
                // Exact fragment keys (short phrases inside a sentence).
                for ((key, value) in table.entries
                        .filter { !it.key.contains('$') && it.key.length >= 12 }
                        .sortedByDescending { it.key.length }) {
                    if (out.contains(key)) out = out.replace(key, value)
                }
            }
            out
        }
    }

    private val AR: Map<String, String> = mapOf(
        "Appearance" to "المظهر",
        "Choose a visual identity and a navigation style independently; each is saved separately." to "اختار هوية بصرية وطريقة تنقل بشكل مستقل؛ كل اختيار بيتحفظ لوحده.",
        "Visual identity" to "الهوية البصرية",
        "Selected" to "المحدد",
        "Choose visual identity" to "اختيار الهوية البصرية",
        "Navigation style" to "طريقة التنقل",
        "Choose navigation style" to "اختيار طريقة التنقل",
        "Legacy" to "Legacy",
        "Signal" to "Signal",
        "Prism" to "Prism",
        "Field" to "Field",
        "Terminal" to "Terminal",
        "Tabs" to "تبويبات",
        "Rail" to "شريط جانبي",
        "Lanes" to "مسارات",
        "Dock" to "شريط سفلي",
        "Selector" to "قائمة اختيار",
        "Go to section" to "الانتقال إلى قسم",
        // tabs / header
        "Dashboard" to "الرئيسية", "Devices" to "الأجهزة", "Limits" to "الحدود",
        "Portal" to "البورتال", "Diagnose" to "التشخيص", "About" to "حول",
        "Hotspot traffic control" to "التحكم في سرعة الهوت سبوت",
        "Standalone app fork of the SCGKEG engine. Independent from the KernelSU module." to
            "تطبيق مستقل من محرك SCGKEG، مالوش علاقة بموديول KernelSU.",
        // privileges / permissions
        "Privileges" to "الصلاحيات", "Permissions" to "الصلاحيات والعمل في الخلفية",
        "✅ All permissions granted" to "✅ كل الصلاحيات ممنوحة",
        "Permissions needing attention" to "صلاحيات محتاجة انتباهك",

        "Root: unknown" to "الروت: غير معروف", "Shizuku: unknown" to "Shizuku: غير معروف",
        "Root: full control" to "الروت: تحكم كامل", "Root: granted" to "الروت: ممنوح",
        "Root: unavailable" to "الروت: مش متاح",
        "Shizuku: root (uid 0)" to "Shizuku: روت (uid 0)",
        "Shizuku: monitor-only (uid 2000)" to "Shizuku: مراقبة بس (uid 2000)",
        "Shizuku: not granted" to "Shizuku: مش مصرّح",
        "Shizuku: not running" to "Shizuku: مش شغال",
        "Shizuku: not installed" to "Shizuku: مش مثبّت",
        "Enable root + install engine" to "تفعيل الروت + تثبيت المحرك",
        "Reinstall engine" to "إعادة تثبيت المحرك",
        "Request Shizuku" to "طلب Shizuku", "Shizuku ✓" to "Shizuku ✓",
        "What each privilege can do" to "كل صلاحية تقدر تعمل إيه",
        "Root (CAP_NET_ADMIN): full control — tc HTB download shaping, iptables upload policing and portal rules, supervisor, doctor.\n\nShizuku: power depends on how it was started. As shell (uid 2000) it is monitor-only — no CAP_NET_ADMIN, cannot write tc/iptables or limit hotspot clients, only read tethering and neighbour state. Started via root (uid 0) it has full root power and engine commands run through it. The chip above shows the real uid.\n\nThe app engine keeps its own state under /data/adb/scgkeg-app and never reads or writes the KernelSU module's state. Do not run app limits and module limits on the same hotspot at the same time." to
            "الروت (CAP_NET_ADMIN): تحكم كامل — تشكيل سرعة التنزيل tc HTB، وحد الرفع iptables وقواعد البورتال، والمشرف، والدكتور.\n\nShizuku: قوته حسب طريقة تشغيله. بصلاحية shell (uid 2000) للمراقبة بس — ما يقدرش يكتب tc/iptables ولا يحدد سرعة أجهزة الهوت سبوت، بيقرأ حالة الهوت سبوت والجيران بس. ولو اشتغل بروت (uid 0) بيبقى تحكم كامل وأوامر المحرك بتمشي عن طريقه. الشريحة اللي فوق بتعرض الـ uid الحقيقي.\n\nمحرك التطبيق ليه حالته الخاصة في /data/adb/scgkeg-app ومش بيقرأ ولا بيكتب حالة موديول KernelSU. ما تشغّلش حدود التطبيق وحدود الموديول على نفس الهوت سبوت في نفس الوقت.",
        "Every permission the app needs, its current state, and a one-tap fix. Granted permissions are remembered: reopening the app restores them automatically instead of asking from scratch." to
            "كل صلاحية التطبيق محتاجها وحالتها الحالية وزر إصلاح بضغطة واحدة. الصلاحيات الممنوحة بتتحفظ: فتح التطبيق تاني بيرجعها لوحده بدل ما يطلبها من الأول.",
        "Root + engine" to "الروت + المحرك", "Fix root / engine" to "إصلاح الروت / المحرك",
        "Fix Shizuku" to "إصلاح Shizuku", "Notifications" to "الإشعارات",
        "Allow notifications" to "السماح بالإشعارات",
        "Battery exemption" to "استثناء البطارية",
        "Allow background battery" to "السماح ببطارية الخلفية",
        "Background work" to "العمل في الخلفية",
        "Start background service" to "تشغيل خدمة الخلفية",
        "Background: while the supervisor runs, a persistent notification shows its state with a Stop button, and the service survives swiping the app away. Battery exemption stops the system from putting it to sleep. Some phones can still kill background work; if the notification disappears, reopen the app. After a reboot the app tries to restore the supervisor only if it was running." to
            "الخلفية: طول ما المشرف شغال، إشعار ثابت بيعرض حالته وفيه زر إيقاف، والخدمة بتفضل شغالة حتى لو قفلت التطبيق من القائمة. استثناء البطارية بيمنع النظام ينيمها. بعض الموبايلات لسه ممكن تقتل شغل الخلفية؛ لو الإشعار اختفى افتح التطبيق تاني. وبعد إعادة التشغيل التطبيق بيحاول يرجع المشرف بس لو كان شغال قبلها.",
        "✅ Granted, engine installed — restored automatically" to "✅ ممنوح والمحرك مثبّت — بيترجع لوحده",
        "⚠️ Root granted, engine not installed yet" to "⚠️ الروت ممنوح بس المحرك لسه مش مثبّت",
        "⚠️ Not granted yet" to "⚠️ لسه مش ممنوح",
        "✅ Authorized, running as root (uid 0)" to "✅ مصرّح وشغال بروت (uid 0)",
        "ℹ️ Authorized, monitor-only (uid 2000)" to "ℹ️ مصرّح، مراقبة بس (uid 2000)",
        "⚠️ Not connected yet" to "⚠️ لسه مش متصل",
        "✅ Allowed" to "✅ مسموحة",
        "⚠️ Not allowed — the background notification will not show" to "⚠️ مش مسموحة — إشعار الخلفية مش هيظهر",
        "✅ Exempt — system will not put the supervisor to sleep" to "✅ مستثنى — النظام مش هينيم المشرف",
        "⚠️ Not exempt — the system may stop background work" to "⚠️ مش مستثنى — النظام ممكن يوقف شغل الخلفية",
        "✅ Running — notification with Stop is showing" to "✅ شغال — الإشعار بزر الإيقاف ظاهر",
        "ℹ️ Service running, supervisor stopped" to "ℹ️ الخدمة شغالة والمشرف واقف",
        "⚠️ Supervisor running without background service" to "⚠️ المشرف شغال من غير خدمة خلفية",
        "ℹ️ Stopped — starts automatically with the supervisor" to "ℹ️ واقف — بيشتغل لوحده مع المشرف",
        "Notifications already allowed" to "الإشعارات مسموحة أصلًا",
        "Battery exemption already granted" to "استثناء البطارية ممنوح أصلًا",
        "Open system battery settings for SCGKEG and allow background work" to
            "افتح إعدادات بطارية النظام لـ SCGKEG واسمح بالعمل في الخلفية",
        // status / supervisor / stop
        "Status" to "الحالة", "HOTSPOT" to "الهوت سبوت", "GATEWAY" to "البوابة",
        "PORTAL" to "البورتال", "SUPERVISOR" to "المشرف",
        "Not read yet — enable root, then refresh." to "لسه ما اتقراش — فعّل الروت وبعدين حدّث.",
        "Refresh status" to "تحديث الحالة",
        "Overview" to "نظرة عامة",
        "Settings" to "الإعدادات",
        "⏸ Live updates off — enable on the Appearance page or tap Refresh status." to "⏸ التحديثات المباشرة متوقفة — فعّلها في صفحة المظهر أو اضغط تحديث الحالة.",
        "Live updates" to "التحديث اللايف",
        "Live on" to "لايف شغال", "Live off" to "لايف مقفول",
        "Update every" to "حدّث كل",
        "2s" to "ثانيتين", "3s" to "3 ثواني",
        "5s" to "5 ثواني", "10s" to "10 ثواني",
        "Live updates on" to "التحديث اللايف اشتغل",
        "Live updates off" to "التحديث اللايف اتقفل",
        "While the app is open, all information updates by itself every few seconds — hotspot, devices, limits, portal, supervisor — with no manual refresh. Polling pauses in the background to save battery and resumes instantly when you return." to
            "طول ما التطبيق مفتوح، كل المعلومات بتتحدث لوحدها كل كام ثانية — الهوت سبوت والأجهزة والحدود والبورتال والمشرف — من غير تحديث يدوي. القراءة بتقف في الخلفية لتوفير البطارية وبترجع فورًا لما ترجع للتطبيق.",
 "Start supervisor" to "تشغيل المشرف",
        "Shizuku monitor read" to "قراءة مراقبة Shizuku",
        "⏹ Stop" to "⏹ إيقاف", "Stop" to "إيقاف",
        "Stop the supervisor only (installed limits stay), or stop it and clear all limits (global + per-device)?" to
            "توقف المشرف بس (الحدود المركّبة تفضل)، ولا توقفه وتمسح كل الحدود (العامة وبتاعة كل جهاز)؟",
        "Stop + clear limits" to "إيقاف + مسح الحدود",
        "Stop supervisor only" to "إيقاف المشرف بس", "Cancel" to "إلغاء",
        "✅ Stopped" to "✅ اتوقف",
        "⚠️ Supervisor still running — see output" to "⚠️ المشرف لسه شغال — شوف الناتج",
        "QoS status (engine, verbatim)" to "حالة QoS (المحرك، بالنص)",
        "Supervisor and checks" to "المشرف والفحوصات",
        "Supervisor status" to "حالة المشرف", "Stop supervisor" to "إيقاف المشرف",
        "Connectivity test" to "اختبار الاتصال", "Traffic proof (10s)" to "إثبات الترافيك (10 ثواني)",
        "Tethering offload" to "تفريغ الهوت سبوت (Offload)",
        "Hardware tethering offload can bypass upload policing. Status is read from the engine; ensure applies the engine's own offload management (manage_offload setting)." to
            "التفريغ العتادي للهوت سبوت ممكن يعدي من حد الرفع. الحالة بتتقرأ من المحرك، وزر التأكيد بيطبق إدارة المحرك نفسه للتفريغ (إعداد manage_offload).",
        "Offload status" to "حالة التفريغ", "Ensure offload policy" to "تأكيد سياسة التفريغ",
        "Kernel QoS state (incl. IPv6)" to "حالة QoS في الكيرنل (شامل IPv6)",
        "Live tc/iptables state as the engine reads it back, including IPv6 coverage. Verbatim engine output." to
            "حالة tc/iptables الحية زي ما المحرك بيقراها، شامل تغطية IPv6. ناتج المحرك بالنص.",
        "running" to "شغال", "engine ready" to "المحرك جاهز", "not installed" to "مش مثبّت",
        "off / unknown" to "مقفول / غير معروف", "unknown" to "غير معروف",
        "Read at" to "اتقرأ الساعة", "portal:" to "البورتال:",
        "State:" to "الحالة:", "mode:" to "الوضع:", "Trial method:" to "طريقة التجربة:",
        // devices
        "Connected devices" to "الأجهزة المتصلة",
        "Per-device limits are bound by MAC. Tap a device to expand its details and limit controls." to
            "حدود كل جهاز مربوطة بالـ MAC. دوس على الجهاز لتوسيع تفاصيله وكنترولات حدوده.",
        "Refresh devices" to "تحديث الأجهزة", "Clear all limits" to "مسح كل الحدود",
        "No devices yet. Enable root on the Dashboard, then refresh." to
            "مفيش أجهزة لسه. فعّل الروت من الرئيسية وبعدين حدّث.",
        "No devices recorded (hotspot off, or none connected)." to
            "مفيش أجهزة مسجلة (الهوت سبوت مقفول أو مفيش حد متصل).",
        "Apply limit" to "تطبيق الحد", "Remove limit" to "إزالة الحد",
        "Apply upload limit" to "تطبيق حد الرفع", "Remove upload limit" to "إزالة حد الرفع",
        "Block device" to "حظر الجهاز", "Unblock / cancel timer" to "فك الحظر / إلغاء التايمر",
        "Set daily quota (throttle 256k)" to "ضبط كوتا يومية (تخفيض لـ 256k)",
        "Clear quota" to "مسح الكوتا", "Quota usage" to "استهلاك الكوتا",
        "MAC must look like aa:bb:cc:dd:ee:ff" to "الـ MAC لازم يبقى شكله aa:bb:cc:dd:ee:ff",
        "Quota must be MB numbers (0 = unlimited)" to "الكوتا لازم أرقام بالميجا (0 = بلا حد)",
        // limits
        "Global limits" to "الحدود العامة", "Apply" to "تطبيق", "Clear" to "مسح",
        "Timed global limit" to "حد عام مؤقت",
        "Apply a global download limit for a duration (e.g. 30m, 2h), then the engine restores the previous policy." to
            "طبّق حد تنزيل عام لمدة (مثلًا 30m أو 2h)، وبعدها المحرك بيرجع السياسة اللي قبلها.",
        "Start timer" to "بدء التايمر", "Cancel global timer" to "إلغاء التايمر العام",
        "Duration must look like 30m or 2h" to "المدة لازم تبقى شبه 30m أو 2h",
        "Timers, quotas, capabilities" to "التايمرات والكوتا والقدرات",
        "Active timers" to "التايمرات الشغالة", "Refresh timers" to "تحديث التايمرات",
        "Quotas" to "الكوتا", "Refresh quotas" to "تحديث الكوتا",
        "Device capabilities" to "قدرات الجهاز",
        "Rate must look like 512, 512k or 1.5M" to "السرعة لازم تبقى شبه 512 أو 512k أو 1.5M",
        // portal
        "Captive portal" to "بوابة التسجيل (البورتال)", "Portal status" to "حالة البورتال",
        "State: not read yet." to "الحالة: لسه ما اتقرتش.",
        "Trial method: not read yet." to "طريقة التجربة: لسه ما اتقرتش.",
        "Enable" to "تفعيل", "Disable" to "تعطيل",
        "Trial interception method" to "طريقة اعتراض التجربة",
        "Saved method for the one-device trial. Tap one to save it; the engine validates it." to
            "الطريقة المحفوظة لتجربة الجهاز الواحد. دوس واحدة لحفظها، والمحرك بيتحقق منها.",
        "Registrations and trial" to "التسجيلات والتجربة",
        "Registered devices" to "الأجهزة المسجلة", "Pending devices" to "الأجهزة المعلقة",
        "Register MAC" to "تسجيل MAC", "Unregister MAC" to "إلغاء تسجيل MAC",
        "Start trial (2 min)" to "بدء التجربة (دقيقتين)", "Stop trial" to "إيقاف التجربة",
        "Trial report" to "تقرير التجربة", "Trial evidence" to "أدلة التجربة",
        "Portal diagnose" to "تشخيص البورتال",
        "Rules, counters, neighbours and CGI log, verbatim from the engine." to
            "القواعد والعدادات والجيران وسجل CGI، بالنص من المحرك.",
        // diagnostics
        "Diagnostics" to "التشخيص", "Run doctor" to "تشغيل الدكتور",
        "Export diag bundle" to "تصدير حزمة التشخيص",
        "Analytics" to "التحليلات", "Refresh analytics" to "تحديث التحليلات",
        "Analytics history" to "سجل التحليلات",
        "Usage and logs" to "الاستخدام والسجلات",
        "Engine log (last 100 lines)" to "سجل المحرك (آخر 100 سطر)",
        "Refresh log" to "تحديث السجل",
        "Engine database" to "قاعدة بيانات المحرك",
        "Backup database" to "نسخ احتياطي لقاعدة البيانات",
        "Repair database" to "إصلاح قاعدة البيانات",
        "Backup or repair the engine state database. Repair is the engine's own consistency pass." to
            "نسخ احتياطي أو إصلاح قاعدة بيانات حالة المحرك. الإصلاح هو فحص الاتساق بتاع المحرك نفسه.",
        "Root + installed engine required to read this. Enable root on the Dashboard first." to
            "محتاج روت + محرك مثبّت لقراءة ده. فعّل الروت من الرئيسية الأول.",
        "Reading from engine…" to "جاري القراءة من المحرك…",
        "Root + installed engine required to read the log." to "محتاج روت + محرك مثبّت لقراءة السجل.",
        "Reading log…" to "جاري قراءة السجل…",
        // about / settings / language
        "SCGKEG app v\$version — standalone app fork of the SCGKEG engine (main b7d685a). Root does the shaping; Shizuku's power follows its real uid and the app says which." to
            "تطبيق SCGKEG v\$version — فورك مستقل من محرك SCGKEG (main b7d685a). الروت هو اللي بيشكّل السرعة، وقوة Shizuku حسب الـ uid الحقيقي والتطبيق بيقولك أنهي.",
        "Telegram channel: t.me/SCGKEG" to "قناة تيليجرام: t.me/SCGKEG",
        "Telegram: @GEKA_EP" to "تيليجرام: @GEKA_EP",
        "Could not open Telegram link" to "ما قدرناش نفتح لينك تيليجرام",
        "How the app is put together" to "التطبيق مبني إزاي",
        "The shell engine ships inside the APK and is installed by root to /data/adb/scgkeg-app/engine with its own state directory. The app is a frontend over the existing engine scripts; shaping logic is unchanged from the module. Sections: Dashboard (privileges and status), Devices (per-device MAC-bound limits), Limits (global rates, timers, quotas, capabilities), Portal (preview, trial method, registered devices), Diagnostics (doctor, analytics, logs)." to
            "محرك الشيل جوه الـ APK وبيتثبّت بالروت في /data/adb/scgkeg-app/engine بحالة خاصة بيه. التطبيق واجهة فوق سكربتات المحرك الموجودة، ومنطق التشكيل زي الموديول من غير تغيير. الأقسام: الرئيسية (الصلاحيات والحالة)، الأجهزة (حدود كل جهاز بالـ MAC)، الحدود (سرعات عامة وتايمرات وكوتا وقدرات)، البورتال (معاينة وطريقة تجربة وأجهزة مسجلة)، التشخيص (دكتور وتحليلات وسجلات).",
        "Honest limits" to "حدود صريحة",
        "Plain-language summaries" to "اللغة والشرح المبسّط",
        "Engine settings" to "إعدادات المحرك", "Current settings" to "الإعدادات الحالية",
        "Refresh settings" to "تحديث الإعدادات", "Save interval" to "حفظ الفترة",
        "Interval must be a number of seconds" to "الفترة لازم تبقى رقم بالثواني",
        "Manage tethering offload" to "إدارة تفريغ الهوت سبوت",
        "Strict dual-stack (IPv6)" to "ازدواج صارم (IPv6)",
        "Allow replacing foreign qdisc" to "السماح باستبدال qdisc غريب",
        "On" to "تشغيل", "Off" to "إيقاف",
        "Version" to "الإصدار", "Engine and app version" to "إصدار المحرك والتطبيق",
        "App v\$version (versionCode \$code). Engine forked from module main b7d685a. In-app update checking is not available: the module update channel belongs to the KernelSU module, and this app is updated by installing a newer APK." to
            "التطبيق v\$version (versionCode \$code). المحرك فورك من main b7d685a بتاع الموديول. مفيش فحص تحديث جوه التطبيق: قناة التحديث بتاعة موديول KernelSU، والتطبيق ده بيتحدث بتثبيت APK أجدد.",
        // hints / inputs
        "down e.g. 2M" to "تنزيل مثلًا 2M", "up e.g. 512k" to "رفع مثلًا 512k",
        "up e.g. 256k" to "رفع مثلًا 256k", "rate e.g. 1M" to "سرعة مثلًا 1M",
        "duration e.g. 30m" to "مدة مثلًا 30m", "daily down MB" to "تنزيل يومي بالميجا",
        "daily up MB" to "رفع يومي بالميجا", "interval sec e.g. 30" to "فترة بالثواني مثلًا 30",
        "MAC aa:bb:cc:dd:ee:ff" to "MAC aa:bb:cc:dd:ee:ff",
        // toasts / misc
        "Not read yet." to "لسه ما اتقراش.",
        "Engine output will appear here." to "ناتج المحرك هيظهر هنا.",
        "Expand to read active timers from the engine." to "وسّع لقراءة التايمرات الشغالة من المحرك.",
        "Expand to read quotas from the engine." to "وسّع لقراءة الكوتا من المحرك.",
        "Expand to probe what this device supports." to "وسّع لفحص اللي الجهاز ده بيدعمه.",
        "Expand to read usage analytics from the engine." to "وسّع لقراءة تحليلات الاستخدام من المحرك.",
        "Expand to read the engine log." to "وسّع لقراءة سجل المحرك.",
        "Expand or refresh to read current settings." to "وسّع أو حدّث لقراءة الإعدادات الحالية.",
        "Expand to read engine version." to "وسّع لقراءة إصدار المحرك.",
        "Technical details (raw output)" to "التفاصيل التقنية (الناتج الخام)",
        "Request Shizuku first." to "اطلب Shizuku الأول.",
        "Shizuku authorized but user service failed to bind." to "Shizuku مصرّح بس خدمة المستخدم فشلت تتربط.",
        "Shizuku is running but not authorized — tap Request Shizuku first." to "Shizuku شغال بس مش مصرّح — دوس طلب Shizuku الأول.",
        "Shizuku service is not running — start it in the Shizuku app, then retry." to "خدمة Shizuku مش شغالة — شغّلها من تطبيق Shizuku وبعدين حاول تاني.",
        "Shizuku app is not installed. Monitor-only path unavailable." to "تطبيق Shizuku مش مثبّت. طريق المراقبة مش متاح.",
        "Engine installed" to "المحرك اتثبّت",
        "Engine install failed — see Diagnostics" to "تثبيت المحرك فشل — شوف التشخيص",
        "Root + engine required" to "محتاج روت + محرك",
        "Root not granted, and Shizuku is not running as root" to "الروت مش ممنوح، وShizuku مش شغال بروت",
        "Shizuku already authorized (root, uid 0)" to "Shizuku مصرّح أصلًا (روت، uid 0)",
        "Shizuku already authorized (monitor-only)" to "Shizuku مصرّح أصلًا (مراقبة بس)",
        "Shizuku service is not running — start it in the Shizuku app" to
            "خدمة Shizuku مش شغالة — شغّلها من تطبيق Shizuku",
        "Shizuku app is not installed" to "تطبيق Shizuku مش مثبّت",

        // v0.3.9: language picker, meaning-under-code, expandable sections
        "Language" to "اللغة",
        "Choose language" to "اختار اللغة",
        "Full app language: interface, plain summaries and notifications. English is the default; your choice is saved." to
            "لغة التطبيق كاملة: الواجهة والشرح المبسّط والإشعارات. الإنجليزية هي الافتراضية، واختيارك بيتحفظ.",
        "What this means" to "معنى ده إيه",
        "Meaning of the code above, in simple language:" to "معنى الكود اللي فوق بلغة بسيطة:",
        "Not read yet. Enable root on the Dashboard, then refresh." to
            "لسه ما قريناش ده. فعّل الروت من الداشبورد وبعدين حدّث.",
        "⏳ Checking saved permissions…" to "⏳ جاري التحقق من الصلاحيات المحفوظة…",
        "Needs root + installed engine. Without root these controls stay disabled; Shizuku as shell is monitor-only, but Shizuku running as root (uid=0) gives full control." to
            "محتاج روت + محرك مثبّت. من غير روت الكنترولات دي بتفضل مقفولة؛ Shizuku بصلاحية shell للمراقبة بس، لكن لو شغال بروت (uid=0) يقدر يتحكم بالكامل.",
        "IP:" to "IP:", "MAC:" to "MAC:",
        "Interface:" to "الواجهة:", "Policy:" to "السياسة:", "Quota:" to "الكوتا:",
        "Timer:" to "التايمر:", "Vendor:" to "الشركة:", "Last seen:" to "آخر ظهور:",
        "Badge:" to "الشارة:",
        "Shizuku: granted (uid \$uid)" to "Shizuku: مصرّح (uid \$uid)",
        "⏸ Live updates off — enable in About or tap Refresh status." to
            "⏸ التحديث اللايف مقفول — فعّله من حول أو دوس تحديث الحالة.",
        "⏸ Live waiting for root + engine — enable them and it runs by itself." to
            "⏸ اللايف مستني الروت + المحرك — فعّلهم وهيمشي لوحده.",
        "● Live — first read in progress…" to "● لايف — جاري أول قراءة…",
        "⚠️ Last successful update \${ageSec}s ago — reads failing, retrying slowly." to
            "⚠️ آخر تحديث ناجح من \${ageSec} ثانية — القراءة بتفشل وبنعيد المحاولة ببطء.",
        "● Live — updated \${ageSec}s ago, no manual refresh needed." to
            "● لايف — آخر تحديث من \${ageSec} ثانية، من غير تحديث يدوي.",
        "⚠️ Last updated \${ageSec}s ago." to "⚠️ آخر تحديث من \${ageSec} ثانية.",
        "Restoring the supervisor after reboot…" to "جاري استعادة المشرف بعد إعادة التشغيل…",
        "⚠️ Could not restore the supervisor after reboot (root/engine). Open the app." to
            "⚠️ ما قدرناش نستعيد المشرف بعد إعادة التشغيل (روت/محرك). افتح التطبيق.",
        "Supervisor is running and watching hotspot limits. Tap Stop to stop it." to
            "المشرف شغال وبيتابع حدود الهوت سبوت. دوس إيقاف لوقفه.",
        "SCGKEG supervisor state and Stop" to "حالة مشرف SCGKEG وزر الإيقاف",
        "Upload policing can be bypassed by hardware tethering offload on some devices; the engine status/doctor report says honestly whether it holds." to
            "حد الرفع ممكن يتعدى بالتفريغ العتادي على بعض الأجهزة؛ حالة المحرك وتقرير الدكتور بيقولوا بصراحة إن كان ماسك ولا لا.",
        "Auto-reactivation" to "إعادة التفعيل التلقائي",
        "Auto-activate on device reboot" to "تفعيل تلقائي عند إعادة تشغيل الجهاز",
        "Auto-activate when the hotspot restarts" to "تفعيل تلقائي عند إعادة تشغيل الهوت سبوت",
        "When reactivating" to "عند إعادة التفعيل",
        "Restore previous limits and settings" to "استعادة الحدود والإعدادات السابقة",
        "Start fresh (clear limits, set new ones)" to "بداية جديدة (مسح الحدود وضبط حدود جديدة)",
        "Restore keeps your saved global and per-device limits and turns the supervisor back on. Start fresh clears the limits first, so nothing is limited until you set new limits. Device names and portal registrations are kept either way." to "الاستعادة بتحافظ على حدودك العامة وحدود كل جهاز وبتشغّل المشرف تاني. البداية الجديدة بتمسح الحدود الأول، فمفيش حاجة هتتحدد لحد ما تضبط حدود جديدة. أسماء الأجهزة وتسجيلات البوابة بتفضل موجودة في الحالتين.",
        "Reactivation only happens if the supervisor was on before. Root and the engine are checked first; the notification says what was restored or why it failed. If a toggle is off, activation stays manual." to "إعادة التفعيل بتحصل بس لو المشرف كان شغال قبل كده. الروت والمحرك بيتم فحصهم الأول؛ والإشعار بيقول إيه اللي اتستعاد أو فشل ليه. لو المفتاح مقفول، التفعيل بيبقى يدوي.",
        "✅ Reactivated: previous limits and settings restored." to "✅ تمت إعادة التفعيل: الحدود والإعدادات السابقة اتستعادت.",
        "✅ Reactivated fresh: limits cleared — set new limits when ready." to "✅ تمت إعادة التفعيل من جديد: الحدود اتمسحت — اضبط حدود جديدة لما تكون جاهز.",
        "⚠️ Auto-reactivation failed (root/engine). Open the app." to "⚠️ إعادة التفعيل التلقائي فشلت (روت/محرك). افتح التطبيق.",
        "Backup: export / import" to "النسخ الاحتياطي: تصدير / استيراد",
        "Export all saved data" to "تصدير كل البيانات المحفوظة",
        "Import saved data" to "استيراد البيانات المحفوظة",
        "Export saves device names, per-device and global limits, quotas, portal registrations, engine settings and app settings (including language) to one JSON file you can move to another phone. No passwords are included, but device names and MAC addresses are — keep the file private." to "التصدير بيحفظ أسماء الأجهزة وحدود كل جهاز والحدود العامة والحصص وتسجيلات البوابة وإعدادات المحرك وإعدادات التطبيق (بما فيها اللغة) في ملف JSON واحد تقدر تنقله لموبايل تاني. مفيش كلمات سر مضمّنة، بس أسماء الأجهزة وعناوين MAC موجودة — خلي الملف خاص ومتشاركهوش.",
        "Import replaces the current saved data with the file's data. You see a summary first and confirm before anything changes." to "الاستيراد بيستبدل البيانات المحفوظة الحالية ببيانات الملف. هتشوف ملخص الأول وتأكد قبل ما أي حاجة تتغير.",
        "Choose where to save the export file." to "اختار مكان حفظ ملف التصدير.",
        "✅ Export saved." to "✅ تم حفظ التصدير.",
        "⚠️ Export failed — see output." to "⚠️ التصدير فشل — شوف الناتج.",
        "⚠️ Import file is too large or not an SCGKEG export." to "⚠️ ملف الاستيراد كبير زيادة أو مش ملف تصدير من SCGKEG.",
        "Import preview — this will replace current saved data:" to "معاينة الاستيراد — ده هيستبدل البيانات المحفوظة الحالية:",
        "Device names:" to "أسماء الأجهزة:",
        "Device records:" to "سجلات الأجهزة:",
        "Portal registrations:" to "تسجيلات البوابة:",
        "Settings files:" to "ملفات الإعدادات:",
        "Apply import" to "تطبيق الاستيراد",
        "✅ Import applied." to "✅ تم تطبيق الاستيراد.",
        "⚠️ Import finished with errors — see output." to "⚠️ الاستيراد خلص بأخطاء — شوف الناتج.",
        "Device name (e.g. Ahmed's phone)" to "اسم الجهاز (مثلًا: موبايل أحمد)",
        "Save name" to "حفظ الاسم",
        "Clear name" to "مسح الاسم",
        "✅ Name saved for this device." to "✅ تم حفظ الاسم للجهاز ده.",
        "Name cleared." to "تم مسح الاسم.",
        "Name:" to "الاسم:",
        "Custom name:" to "الاسم المخصص:",
        "Device names in this output:" to "أسماء الأجهزة في الناتج ده:",
        "Warnings and notices" to "التحذيرات والتنبيهات",
        "Tap a notice to jump to its control; it flashes for 5 seconds." to "دوس على أي تنبيه عشان تروح للكنترول بتاعه؛ هيومض لمدة 5 ثواني.",
        "No warnings or notices right now." to "مفيش تحذيرات أو تنبيهات دلوقتي.",
        "⚠️ Supervisor start failed — it is not running. See the real output below." to "⚠️ بدء المشرف فشل — هو مش شغال. شوف الناتج الحقيقي تحت.",
        "✅ Supervisor verified running (pid + heartbeat)." to "✅ المشرف شغال ومتأكد (pid + نبضة).",
        "⚠️ Start was requested but the supervisor is not verified running yet. Check the output below." to "⚠️ اتطلب البدء بس المشرف مش متأكد إنه شغال لسه. شوف الناتج تحت.",
        "GitHub app repo: github.com/geka-instinct/scgkeg-app" to "ريبو التطبيق على GitHub: github.com/geka-instinct/scgkeg-app",
        "GitHub module repo: github.com/geka-instinct/scgkeg" to "ريبو الموديول على GitHub: github.com/geka-instinct/scgkeg",
        "Could not open link" to "ما قدرناش نفتح اللينك",
        "Copy" to "نسخ",
        "Copy all device information" to "نسخ كل معلومات الجهاز",
        "Copy all devices information" to "نسخ معلومات كل الأجهزة",
        "Copied: \$label" to "تم النسخ: \$label",
        "Copied all device information." to "تم نسخ كل معلومات الجهاز.",
        "Copied all devices information." to "تم نسخ معلومات كل الأجهزة.",
        "No device information to copy yet." to "مفيش معلومات أجهزة لنسخها لسه.",
        "FAQ" to "الأسئلة الشائعة",
        "Frequently asked questions" to "الأسئلة الشائعة",
        "Tap a question to expand its answer in your display language." to "دوس أي سؤال عشان توسع إجابته بلغة العرض بتاعتك.",
        "The current warnings and notices for this reading are grouped at the top of the page; the code above is the exact engine evidence." to "التحذيرات والتنبيهات الحالية للقراءة دي مجمعة فوق الصفحة؛ والكود اللي فوق هو دليل المحرك الدقيق.",
        "Edit device name" to "تعديل اسم الجهاز",
        "Device information" to "معلومات الجهاز",
        "Download limit" to "حد التنزيل",
        "Upload limit" to "حد الرفع",
        "Quota" to "الكوتا",
        "Block / unblock" to "الحظر / فك الحظر",
        "No limit set" to "مفيش حد محطوط",
        "No quota set" to "مفيش كوتا محطوطة",
        "Not blocked" to "مش محظور",
        "Blocked" to "محظور",
        "Current:" to "الحالي:",
        "unlimited" to "غير محدود",
        "Timer optional: e.g. 30m. Empty = permanent. When a timer ends, the previous limit returns." to "المؤقّت اختياري: مثلًا 30m. فاضي = دائم. لما المؤقّت يخلص، الحد اللي قبله بيرجع.",
        "Cancel timer (keep limit)" to "إلغاء المؤقّت (الحد يفضل)",
        "No IPv4 address right now — limit controls need the device connected." to "مفيش عنوان IPv4 دلوقتي — كنترولات الحد محتاجة الجهاز متصل.",
        "No upload timer: the engine has no timed upload limit, so this limit stays until you remove it. Download limits can be timed." to "مفيش مؤقّت رفع: المحرك معندوش حد رفع مؤقّت، فالحد ده هيفضل لحد ما تشيله. حدود التنزيل ممكن تبقى مؤقّتة.",
        "Quota period" to "فترة الكوتا",
        "Daily" to "يومي",
        "Weekly" to "أسبوعي",
        "Monthly" to "شهري",
        "down MB (0 = unlimited)" to "تنزيل MB (0 = غير محدود)",
        "up MB (0 = unlimited)" to "رفع MB (0 = غير محدود)",
        "throttle e.g. 256k" to "تخفيض مثلًا 256k",
        "day e.g. 1" to "يوم مثلًا 1",
        "Throttle rate when the download quota is exceeded; cycle start day (1-31) is monthly only." to "سرعة التخفيض لما كوتا التنزيل تخلص؛ يوم بداية الدورة (1-31) للشهري بس.",
        "Set quota" to "حط الكوتا",
        "Cycle day must be 1 to 31" to "يوم الدورة لازم من 1 لـ 31",
        "Quota resets: daily at UTC midnight, weekly Monday 00:00 UTC, monthly on the cycle day 00:00 UTC. Download quota throttles when exceeded; upload quota is counted only (policed traffic), with no upload action." to "الكوتا بتتصفّر: اليومي نص الليل UTC، والأسبوعي الاتنين 00:00 UTC، والشهري في يوم الدورة 00:00 UTC. كوتا التنزيل بتخفّض السرعة لما تخلص؛ كوتا الرفع بتتحسب بس (الترافيك المراقب) من غير إجراء رفع.",
        "Quota needs the device MAC address, which is not known for this record." to "الكوتا محتاجة عنوان MAC بتاع الجهاز، وهو مش معروف للسجل ده.",
        "Download used:" to "التنزيل المستخدم:",
        "Upload used:" to "الرفع المستخدم:",
        "Quota action active" to "إجراء الكوتا شغال",
        "Optional block duration (empty = until you unblock)." to "مدة الحظر اختيارية (فاضي = لحد ما تفك الحظر).",
        "Unblock device" to "فك حظر الجهاز",
        "Unblock removes the block limit. Cancel timer only stops the countdown and keeps the current limit." to "فك الحظر بيشيل حد الحظر. إلغاء المؤقّت بيوقف العد بس وبيسيب الحد الحالي.",
        "Apply all changes" to "طبّق كل التغييرات",
        "Apply result:" to "نتيجة التطبيق:",
        "applied" to "اتطبّق",
        "unchanged" to "من غير تغيير",
        "failed" to "فشل",
        "left unchanged (empty)" to "اتساب من غير تغيير (فاضي)",
        "Empty fields stay unchanged. Remove and Clear buttons are separate and really clear." to "الخانات الفاضية بتفضل من غير تغيير. أزرار الإزالة والمسح لوحدها وبتمسح فعلًا.",
        "Global download limit" to "حد التنزيل العام",
        "Global upload limit" to "حد الرفع العام",
        "Clear download limit" to "مسح حد التنزيل",
        "Clear upload limit" to "مسح حد الرفع",
        "Timer needs both a rate and a duration" to "المؤقّت محتاج سرعة ومدة مع بعض",
        "Per-device quotas are set in each device card on the Devices tab." to "كوتا كل جهاز بتتحط في كارت الجهاز نفسه في تبويب الأجهزة.",
        "Day" to "يوم",
        "Week" to "أسبوع",
        "Month" to "شهر",
        "Month (30 days)" to "شهر (30 يوم)",
        "Two months (60 days)" to "شهرين (60 يوم)",
        "Custom" to "مخصص",
        "custom days e.g. 45" to "أيام مخصصة مثلًا 45",
        "Custom period must be 1 to 60 days" to "الفترة المخصصة لازم من 1 لـ 60 يوم",
        "Global quota" to "الكوتا العامة",
        "Clear global quota" to "مسح الكوتا العامة",
        "Two-months and custom quotas are enforced by the app itself (needs the supervisor and the app background service running); day, week and month use the engine. Custom is at most 60 days because usage history is kept 62 days." to "كوتا الشهرين والمخصص التطبيق نفسه بينفذها (محتاجة المشرف وخدمة التطبيق في الخلفية شغالين)؛ اليوم والأسبوع والشهر بيستخدموا المحرك. المخصص أقصاه 60 يوم لأن سجل الاستخدام بيتحفظ 62 يوم.",
        "Global quota is enforced by the app itself (needs the supervisor and the app background service running); month means 30 days from the start day. Download throttles when exceeded; upload is counted only." to "الكوتا العامة التطبيق نفسه بينفذها (محتاجة المشرف وخدمة التطبيق في الخلفية شغالين)؛ الشهر يعني 30 يوم من يوم البداية. التنزيل بيخفّض لما يخلص؛ الرفع بيتحسب بس.",
    "Internet for unregistered devices" to "الإنترنت لغير المسجلين",
    "Open (default)" to "مفتوح (الافتراضي)",
    "Blocked until registered" to "مقطوع حتى يسجّلوا",
    "Block unregistered" to "اقطع عن غير المسجلين",
    "The trial showed the page on my device" to "التجربة أظهرت الصفحة على جهازي",
    "Guest QR codes" to "أكواد QR للضيوف",
    "1. Join Wi-Fi" to "١. الانضمام للواي فاي",
    "2. Registration page" to "٢. صفحة التسجيل",
    "Copy registration link" to "نسخ رابط التسجيل",
    "Copy SSID" to "نسخ اسم الشبكة",
    "Copy password" to "نسخ كلمة السر",
    "Registration link copied." to "رابط التسجيل اتنسخ.",
    "SSID copied." to "اسم الشبكة اتنسخ.",
    "Password copied." to "كلمة السر اتنسخت.",
    "Registration link: not known yet." to "رابط التسجيل: لسه مش معروف.",
    "Registration link:" to "رابط التسجيل:",
    "Registration link (portal is off; enable it first):" to "رابط التسجيل (البورتال مقفول؛ فعّله الأول):",
    "Registration link: not known yet. Turn the hotspot and portal on, then refresh." to "رابط التسجيل: لسه مش معروف. شغّل الهوت سبوت والبورتال وبعدين حدّث.",
    "Wi-Fi name and password for the join code" to "اسم وكلمة سر الواي فاي لكود الانضمام",
    "Wi-Fi name (SSID)" to "اسم الواي فاي (SSID)",
    "Wi-Fi password" to "كلمة سر الواي فاي",
    "Save Wi-Fi details" to "حفظ بيانات الواي فاي",
    "Read from hotspot config" to "القراءة من إعدادات الهوت سبوت",
    "Wi-Fi details saved." to "بيانات الواي فاي اتحفظت.",
    "Wi-Fi details read from hotspot config." to "بيانات الواي فاي اتقرأت من إعدادات الهوت سبوت.",
    "Hotspot config not readable; type it once." to "إعدادات الهوت سبوت مش مقروءة؛ اكتبها مرة واحدة.",
    "Source: not read yet." to "المصدر: لسه ما اتقراش.",
    "Source: typed by you, saved on this phone only." to "المصدر: كتبته بنفسك، محفوظ على الموبايل ده بس.",
    "Source: read live from the hotspot config." to "المصدر: اتقرأ مباشرة من إعدادات الهوت سبوت.",
    "Source: this ROM does not expose the hotspot password; type it once below." to "المصدر: الروم ده مش بيظهر كلمة سر الهوت سبوت؛ اكتبها مرة تحت.",
    "Delete registration" to "حذف التسجيل",
    "Probe reply: not read yet." to "رد المسبار: لسه ما اتقراش.",
    "Probe reply:" to "رد المسبار:",
    "Reply 200" to "رد 200",
    "Reply 302" to "رد 302",
    "Upload limit methods (trials)" to "طرق حد الرفع (تجارب)",
    "Probe this phone" to "فحص الموبايل ده",
    "Trial counters" to "عدّادات التجربة",
    "Stop trial and restore" to "إيقاف التجربة والاستعادة",
    "Method 1: hardware acceleration off + upstream limit" to "الطريقة ١: إطفاء تسريع الهاردوير + حد على الصاعد",
    "Method 2: BPF offload off + per-device limits" to "الطريقة ٢: إطفاء BPF offload + حدود كل جهاز",
    "Method 3: own eBPF program (documented only)" to "الطريقة ٣: برنامج eBPF خاص (توثيق فقط)",
    "Method 4: own access point (documented only)" to "الطريقة ٤: نقطة وصول خاصة (توثيق فقط)",
    "Trial rate kbit/s e.g. 2048" to "سرعة التجربة kbit/s مثلًا 2048",
    "Start method 1 trial (5 min)" to "بدء تجربة الطريقة ١ (٥ دقائق)",
    "Start method 2 trial (5 min)" to "بدء تجربة الطريقة ٢ (٥ دقائق)",
    "Probe eBPF capability" to "فحص قدرة eBPF",
    "Probe own-AP capability" to "فحص قدرة نقطة الوصول الخاصة",
    "Expand or refresh to read trial state." to "وسّع أو حدّث لقراءة حالة التجربة.",
    "Blocked: unregistered devices have no internet until they register." to "مقطوع: غير المسجلين ملهمش نت حتى يسجّلوا.",
    "Blocking requested, but the gate is not armed right now; internet is open (fail-open). See portal status." to "القطع مطلوب، بس البوابة مش مسلّحة دلوقتي؛ النت مفتوح (fail-open). شوف حالة البورتال.",
    "Open: unregistered devices get internet directly." to "مفتوح: غير المسجلين بياخدوا نت مباشرة.",
    "Unregistered devices will see the registration page and get no internet until they register. Registered devices are not affected. If the page server dies, internet opens by itself." to "غير المسجلين هيشوفوا صفحة التسجيل ومش هيوصلهم نت حتى يسجّلوا. المسجلين مش هيتأثروا. لو خادم الصفحة وقع، النت هيتفتح لوحده.",
    "Automatic sign-in is not proven on this phone yet: a guest may get no internet and no page, and must scan the registration QR. Unregistered devices will be blocked until they register. If the page server dies, internet opens by itself." to "ظهور التسجيل التلقائي لسه مش مثبت على الموبايل ده: الضيف ممكن يبقى بلا نت وبلا صفحة، ولازم يمسح QR التسجيل. غير المسجلين هيتقطع عنهم حتى يسجّلوا. لو خادم الصفحة وقع، النت هيتفتح لوحده.",
    "Preview serves the registration page without intercepting traffic. Blocking unregistered devices is a separate switch below and is open by default. Fail-open: if the health check fails, the gate is removed first and the net stays open." to "المعاينة بتقدم صفحة التسجيل من غير اعتراض حركة. قطع النت عن غير المسجلين مفتاح منفصل تحت ومفتوح افتراضيًا. الفتح الآمن: لو فحص الصحة فشل، البوابة بتتشال الأول والنت يفضل مفتوح.",
    "Open: any device that joins gets internet directly; the registration page works by link and QR only. Blocked: an unregistered device sees the registration page and gets no internet until it registers. If the page server dies, the gate is removed first and internet opens by itself." to "مفتوح: أي جهاز يتصل ياخد نت مباشرة؛ صفحة التسجيل بالرابط وQR بس. مقطوع: غير المسجل يشوف صفحة التسجيل ومفيش نت حتى يسجل. لو خادم الصفحة وقع، البوابة بتتشال الأول والنت يتفتح لوحده.",
    "Warning: automatic sign-in appearance is not proven on this phone yet. Run the one-device trial first; if the page did not appear by itself, guests can still use the QR codes below." to "تحذير: ظهور التسجيل التلقائي لسه مش مثبت على الموبايل ده. شغّل تجربة الجهاز الواحد الأول؛ لو الصفحة ما ظهرتش لوحدها، الضيوف يقدروا يستخدموا أكواد QR تحت.",
    "One QR code carries one thing only, so there are two: first the guest joins the Wi-Fi, then the phone should show the registration page by itself if interception works. If it does not, the guest scans the second code. Both work over the hotspot with no internet needed." to "كود QR واحد بيحمل حاجة واحدة بس، ففيه اتنين: الأول الضيف ينضم للواي فاي، وبعدين الموبايل المفروض يظهر صفحة التسجيل لوحده لو الاعتراض شغال. لو ما ظهرتش، الضيف يمسح الكود التاني. الاتنين بيشتغلوا على الهوت سبوت من غير نت.",
    "Warning: anyone who scans the Wi-Fi code learns the hotspot password. Show it only to guests you trust. The password is never included in export files." to "تحذير: أي حد يمسح كود الواي فاي هيعرف كلمة سر الهوت سبوت. ورّيه بس لضيوف تثق فيهم. كلمة السر مش بتتحط أبدًا في ملفات التصدير.",
    "The app first tries to read the system hotspot name and password with root. If your ROM does not expose them, type them once here; they are saved on this phone only and excluded from export." to "التطبيق بيحاول الأول يقرأ اسم وكلمة سر هوت سبوت النظام بالروت. لو الروم مش بيظهرهم، اكتبهم مرة هنا؛ بيتحفظوا على الموبايل ده بس ومستبعدين من التصدير.",
    "No server can force a guest phone to show the sign-in window; that is the guest system decision. These methods make every signal say captive portal: plain HTTP is answered with the page, HTTPS fails fast, DNS stays honest. One device, two minutes, counters, then cleanup. Change one thing at a time." to "مفيش خادم يقدر يجبر موبايل الضيف يظهر نافذة التسجيل؛ ده قرار نظام الضيف. الطرق دي بتخلي كل إشارة تقول بوابة أسيرة: HTTP العادي بيرد بالصفحة، HTTPS بيفشل بسرعة، DNS صادق. جهاز واحد، دقيقتين، عدّادات، وبعدين تنظيف. غيّر حاجة واحدة كل مرة.",
    "all-http-redirect (recommended): every plain-HTTP request from the trial device goes to the page, registered devices are exempt first, DNS is allowed and counted, HTTPS is reset. redirect: only the documentation address 192.0.2.1 (safe baseline). redirect-all: every HTTP request, no companions. probe: redirect-all plus HTTPS reset. probe-ips: only known probe addresses (they move; diagnosis only). redirect-altport: page on port 8080 (is port 80 the problem?). dnat-gateway / dnat-loopback: same capture with a written destination address (diagnosis; a stale address breaks it)." to "all-http-redirect (موصى بها): كل طلب HTTP من جهاز التجربة يروح للصفحة، المسجلين مستثنيين الأول، DNS مسموح ومعدود، HTTPS بيترفض. redirect: عنوان التوثيق 192.0.2.1 بس (خط أساس آمن). redirect-all: كل HTTP بلا رفقاء. probe: redirect-all + رفض HTTPS. probe-ips: عناوين مسبار معروفة بس (بتتحرك؛ تشخيص فقط). redirect-altport: صفحة على 8080 (هل المنفذ 80 المشكلة؟). dnat-gateway / dnat-loopback: نفس الالتقاط بعنوان وجهة مكتوب (تشخيص؛ عنوان قديم يكسرها).",
    "How to tell it worked: reconnect the trial device without opening any link. Success is the sign-in notice appearing by itself, plus trial counters moving (redirect, DNS, HTTPS) and a page receipt from that device in the trial report. Counters moving with no notice means the capture works but the guest system stayed silent; try the other reply style below, then use the QR codes." to "إزاي تعرف إنها اشتغلت: وصّل جهاز التجربة من غير فتح أي رابط. النجاح ظهور إشعار التسجيل لوحده، مع تحرك عدّادات التجربة (redirect وDNS وHTTPS) وإيصال صفحة من الجهاز في تقرير التجربة. عدّادات بتتحرك بلا إشعار يعني الالتقاط شغال بس نظام الضيف صامت؛ جرّب أسلوب الرد التاني تحت، وبعدين استخدم QR.",
    "200 serves the page in place of the probe reply. 302 redirects the guest to the registration page address. Some phones answer one and ignore the other; the trial decides." to "200 بيقدم الصفحة مكان رد المسبار. 302 بيحوّل الضيف لعنوان صفحة التسجيل. بعض الموبايلات ترد على واحد وتتجاهل التاني؛ التجربة تحسم.",
    "Documented, not switchable here: dns-wildcard (answer every DNS name with the gateway) is stage 2 only, because it needs a supervised local resolver and breaks with strict Private DNS. Own access point with DHCP option 114 needs an HTTPS certificate for the portal page and a second Wi-Fi stack, so it is a future product, not a switch. TPROXY, NFQUEUE, ARP spoofing and rogue DHCP are rejected: they risk the phone routing or other guests for no gain." to "موثّق، مش قابل للتبديل هنا: dns-wildcard (الرد على كل اسم DNS بالبوابة) مرحلة تانية فقط، لأنه محتاج محلّل محلي مراقب وبيتكسر مع Private DNS الصارم. نقطة وصول خاصة بـ DHCP option 114 محتاجة شهادة HTTPS لصفحة البوابة ومكدس واي فاي تاني، فهي منتج مستقبلي مش مفتاح. TPROXY وNFQUEUE وARP spoofing وrogue DHCP مرفوضة: بتخاطر بتوجيه الموبايل أو ضيوف تانيين بلا مكسب.",
    "Trial arms the saved interception method against one device for two minutes, then cleans up. Delete registration removes the record entirely so the device can retest from zero." to "التجربة بتسلّح طريقة الاعتراض المحفوظة ضد جهاز واحد لدقيقتين، وبعدين تنظف. حذف التسجيل بيشيل السجل كليًا عشان الجهاز يعيد الاختبار من الصفر.",
    "On some phones hotspot upload bypasses the shaper (hardware acceleration, then BPF offload), so the upload limit is installed but does not hold. Try one method at a time on your device: each trial lasts five minutes, shows counters, and reverts by itself. It worked only if the shaper counter sees at least 95% of the upload and the client speed falls to the limit; a lower percentage is shown honestly." to "على بعض الموبايلات رفع الهوت سبوت بيعدّي المُشكِّل (تسريع هاردوير، وبعده BPF offload)، فحد الرفع مركّب بس مش ماسك. جرّب طريقة واحدة كل مرة على جهازك: كل تجربة خمس دقائق، بتوري عدّادات، وبترجع لوحدها. نجحت بس لو عدّاد المُشكِّل شاف ٩٥٪ على الأقل من الرفع وسرعة العميل نزلت للحد؛ النسبة الأقل بتتعرض بصدق.",
    "What: turns off tethering hardware acceleration (the official developer-options switch, previous value saved and restored), then shapes upload on the upstream interface where BPF-redirected hotspot packets still pass. Global limit only: after NAT, IPv4 clients cannot be told apart there, and the phone own traffic shares the limit, so keep the phone idle during the proof upload. Risks: more battery and heat while tethering; you may need to restart the hotspot once after the switch flips. How to tell: upload from one client; pass-through at least 95% and speed near the trial rate means it works on this phone." to "إيه: بيطفي تسريع الهاردوير للتثبيت (مفتاح خيارات المطوّر الرسمي، القيمة السابقة بتتحفظ وتترجع)، وبعدين يشكّل الرفع على واجهة الصاعد حيث حزم BPF لسه بتعدّي. حد عام بس: بعد NAT عملاء IPv4 ما بيتميزوش هناك، وحركة الموبايل نفسه بتشارك الحد، فخلي الموبايل فاضي وقت رفع الإثبات. مخاطر: بطارية وحرارة أكثر أثناء التثبيت؛ ممكن تحتاج تعيد تشغيل الهوت سبوت مرة بعد قلب المفتاح. إزاي تعرف: ارفع من عميل واحد؛ مرور ٩٥٪ على الأقل وسرعة قرب معدل التجربة يعني شغالة على الموبايل ده.",
    "What: hardware acceleration off, plus removing the system BPF tethering filter from the hotspot interface so packets return to the normal kernel path where per-device upload limits apply. A watchdog re-removes it if the system re-adds it during the trial. Risks: this touches a system component; restore tries to re-add the exact filter and otherwise needs one hotspot restart (internet works meanwhile). How to tell: set a per-device upload limit first, upload from that device, and watch the counters and its speed." to "إيه: تسريع الهاردوير مطفي، مع حذف فلتر BPF بتاع النظام من واجهة الهوت سبوت عشان الحزم ترجع لمسار النواة العادي حيث حدود رفع كل جهاز بتشتغل. مراقب بيعيد حذفه لو النظام رجّعه أثناء التجربة. مخاطر: ده بيمس مكوّن نظام؛ الاستعادة بتحاول ترجع الفلتر بالضبط وإلا تحتاج إعادة تشغيل هوت سبوت مرة (النت شغال في الأثناء). إزاي تعرف: حط حد رفع لجهاز الأول، ارفع منه، وراقب العدّادات وسرعته.",
    "A small eBPF program on the hotspot ingress, ahead of the system program, could police each device before BPF offload grabs the packet (hardware acceleration must still be off). It is not shipped here: an unverified program can drop all hotspot traffic and must be built and load-tested per kernel first. The probe below only reports what this phone exposes." to "برنامج eBPF صغير على مدخل الهوت سبوت، قبل برنامج النظام، يقدر يضبط كل جهاز قبل ما BPF offload يخطف الحزمة (تسريع الهاردوير لازم يفضل مطفي). مش مشحون هنا: برنامج غير متحقق ممكن يسقط كل حركة الهوت سبوت ولازم يتبني ويتختبر تحميله لكل نواة الأول. الفحص تحت بيقول بس الموبايل ده بيظهر إيه.",
    "Running our own hostapd access point would avoid registering the hotspot with the system, so no offload would be programmed for it. It is also the riskiest: driver concurrency, SELinux and a missing dnsmasq can break the phone Wi-Fi until reboot. This build only probes for hostapd/dnsmasq/iw; it never starts an access point." to "تشغيل نقطة وصول hostapd خاصة بينا هيتجنب تسجيل الهوت سبوت عند النظام، فمفيش offload هيتبرمج له. وهي الأخطر: تزامن التعريف وSELinux وغياب dnsmasq ممكن يكسر واي فاي الموبايل حتى إعادة الإقلاع. البناء ده بيفحص بس عن hostapd/dnsmasq/iw؛ عمره ما بيبدأ نقطة وصول.",
    "Rejected, with reasons: killing ipacm or touching /dev/ipa (can break mobile data itself), NOTRACK (breaks NAT), accounting maps (count only, no rate), GRO/GSO switches (do not change the offload path), and IFB or NFQUEUE alone (same bypassed point; useful only after a method above brings traffic back to the kernel)." to "مرفوض، بالأسباب: قتل ipacm أو لمس /dev/ipa (ممكن يكسر بيانات الخليوي نفسها)، NOTRACK (بيكسر NAT)، خرائط المحاسبة (عدّ بس، لا معدل)، مفاتيح GRO/GSO (مش بتغير مسار offload)، وIFB أو NFQUEUE لوحدهما (نفس النقطة المتجاوزة؛ مفيدة بس بعد طريقة فوق ترجع الحركة للنواة).",
    "QR codes are generated offline by the Nayuki QR Code generator (MIT license, included in the app)." to "أكواد QR بتتولد أوفلاين بمولّد Nayuki QR Code (رخصة MIT، مضمّنة في التطبيق).",
    "• Boot/hotspot auto-reactivation follows your About toggles; if they are off, start the supervisor manually.\n• Uninstalling does not remove /data/adb/scgkeg-app or tc/iptables rules — clear limits first.\n• Upload policing can be bypassed by hardware tethering offload on some devices; doctor reports whether it holds, and the upload-method trials above measure which fix your phone honours.\n• Automatic portal sign-in is not proven yet. Blocking unregistered devices is off by default and only on when you switch it; the QR codes work either way.\n• Shizuku as shell (uid 2000) cannot limit hotspot clients; Shizuku running as root (uid 0) can, and the app routes engine commands through it then." to "• إعادة التفعيل بعد الإقلاع/الهوت سبوت حسب مفاتيح حول؛ لو مقفولة شغّل المشرف يدويًا.\n• إلغاء التثبيت مش بيشيل /data/adb/scgkeg-app ولا قواعد tc/iptables — امسح الحدود الأول.\n• ضبط الرفع ممكن يتعدى بتفريغ الهاردوير على بعض الأجهزة؛ الدكتور بيقول إن كان ماسك، وتجارب طرق الرفع فوق بتقيس أنهي إصلاح موبايلك بيحترمه.\n• تسجيل البورتال التلقائي لسه مش مثبت. قطع غير المسجلين مطفي افتراضيًا وبيشتغل بس لما تبدّله؛ أكواد QR شغالة في الحالتين.\n• Shizuku كـ shell (uid 2000) مش بيقدر يحدد عملاء الهوت سبوت؛ Shizuku كروت (uid 0) يقدر، والتطبيق بيمرر أوامر المحرك عن طريقه وقتها.",
    "SCGKEG app v\${appVersionName()} — standalone app fork of the SCGKEG engine (module main b7d685a plus portal PR #54). Root does the shaping; Shizuku's power follows its real uid and the app says which." to "تطبيق SCGKEG إصدار v\${appVersionName()} — نسخة تطبيق مستقلة من محرك SCGKEG (موديول main b7d685a مع بوابة PR #54). الروت بيعمل التشكيل؛ قوة Shizuku حسب uid الحقيقي والتطبيق بيقول أنهي.",
    "App v\${appVersionName()} (versionCode \${appVersionCode()}). Engine: module main b7d685a plus portal PR #54 (c8ea12e) with the app enforce switch. In-app update checking is not available: the module update channel belongs to the KernelSU module, and this app is updated by installing a newer APK." to "التطبيق v\${appVersionName()} (versionCode \${appVersionCode()}). المحرك: موديول main b7d685a مع بوابة PR #54 (c8ea12e) ومفتاح قطع التطبيق. فحص التحديث داخل التطبيق مش متاح: قناة تحديث الموديول بتاعة موديول KernelSU، والتطبيق ده بيتحدث بتثبيت APK أحدث.",
    "Privacy lock" to "قفل الخصوصية",
    "SCGKEG is locked" to "SCGKEG مقفول",
    "Enter your PIN to open the app." to "اكتب PIN عشان تفتح التطبيق.",
    "Enter your password to open the app." to "اكتب كلمة السر عشان تفتح التطبيق.",
    "PIN or password" to "PIN أو كلمة سر",
    "Unlock" to "فتح القفل",
    "Use fingerprint or face" to "استخدم البصمة أو الوجه",
    "Unlock SCGKEG" to "فتح قفل SCGKEG",
    "Confirm it is you" to "أكّد إنك إنت",
    "Use PIN or password" to "استخدم PIN أو كلمة سر",
    "Too many wrong tries. Wait a few seconds and try again." to "محاولات غلط كتير. استنى ثواني وجرّب تاني.",
    "Wrong PIN or password." to "PIN أو كلمة السر غلط.",
    "Wrong current PIN or password." to "PIN أو كلمة السر الحالية غلط.",
    "Biometric unlock did not work. Use your PIN or password." to "فتح البصمة/الوجه ما اشتغلش. استخدم PIN أو كلمة السر.",
    "Biometric unlock needs Android 9 or newer on this phone." to "فتح البصمة/الوجه محتاج أندرويد ٩ أو أحدث على الموبايل ده.",
    "No fingerprint or face is enrolled on this phone yet." to "مفيش بصمة أو وجه مسجل على الموبايل ده لسه.",
    "This phone has no fingerprint or face hardware." to "الموبايل ده ملوش عتاد بصمة أو وجه.",
    "Biometric unlock is not available right now." to "فتح البصمة/الوجه مش متاح دلوقتي.",
    "Optional lock for opening this app: PIN or password, fingerprint or face where the phone supports it. Off by default. It protects opening the app only; it does not encrypt the root engine files, and anyone with root on this phone can read them. The secret is stored only as a salted hash and is never included in export files." to "قفل اختياري لفتح التطبيق: PIN أو كلمة سر، وبصمة أو وجه حيث الموبايل يدعم. مطفي افتراضيًا. بيحمي فتح التطبيق بس؛ مش بيشفّر ملفات محرك الروت، وأي حد معاه روت على الموبايل يقدر يقراها. السر بيتحفظ كبصمة مملّحة بس ومش بيتحط أبدًا في ملفات التصدير.",
    "Lock: off" to "القفل: مطفي",
    "Lock: on" to "القفل: شغال",
    "Secret type" to "نوع السر",
    "PIN" to "PIN",
    "Password" to "كلمة سر",
    "New PIN or password" to "PIN أو كلمة سر جديدة",
    "Repeat new PIN or password" to "كرر PIN أو كلمة السر الجديدة",
    "Current PIN or password" to "PIN أو كلمة السر الحالية",
    "Fingerprint or face" to "بصمة أو وجه",
    "Biometric on" to "البصمة/الوجه شغال",
    "Biometric off" to "البصمة/الوجه مطفي",
    "Lock timing" to "توقيت القفل",
    "Immediately" to "فورًا",
    "On background" to "عند الخلفية",
    "After 1 min" to "بعد دقيقة",
    "After 5 min" to "بعد ٥ دقائق",
    "After 15 min" to "بعد ١٥ دقيقة",
    "Changing or disabling the lock needs your current PIN, password or biometric first." to "تغيير أو تعطيل القفل محتاج PIN أو كلمة السر الحالية أو البصمة/الوجه الأول.",
    "Save lock settings" to "حفظ إعدادات القفل",
    "Disable lock" to "تعطيل القفل",
    "Choose a PIN or password first." to "اختار PIN أو كلمة سر الأول.",
    "PIN must be 4 to 12 digits." to "PIN لازم ٤ لـ ١٢ رقم.",
    "Password must be at least 6 characters." to "كلمة السر لازم ٦ حروف على الأقل.",
    "The two secrets do not match." to "السرين مش متطابقين.",
    "Enter your current PIN or password first." to "اكتب PIN أو كلمة السر الحالية الأول.",
    "Privacy lock saved." to "قفل الخصوصية اتحفظ.",
    "Lock is already off." to "القفل مطفي أصلًا.",
    "Privacy lock disabled." to "قفل الخصوصية اتعطّل.",
    "hash wrapped by Android Keystore" to "البصمة ملفوفة بـ Android Keystore",
    "salted hash" to "بصمة مملّحة",
    "🔒 Internet is blocked for unregistered devices until they register; registered devices work normally." to "🔒 النت مقطوع عن غير المسجلين حتى يسجّلوا؛ المسجلين شغالين عادي.",
    "⚠️ Blocking is requested but the gate is not armed right now, so internet is open for everyone (fail-open)." to "⚠️ القطع مطلوب بس البوابة مش مسلّحة دلوقتي، فالنت مفتوح للكل (fail-open).",
    "🔒 Internet is now blocked for unregistered devices until they register. Registered devices work normally, and if the page server dies internet opens by itself." to "🔒 النت اتقطع عن غير المسجلين حتى يسجّلوا. المسجلين شغالين عادي، ولو خادم الصفحة وقع النت هيتفتح لوحده.",
    "✅ Internet is open for unregistered devices. The registration page works by link and QR only." to "✅ النت مفتوح لغير المسجلين. صفحة التسجيل بالرابط وQR بس.",
    "✅ Probe reply style saved. It will be used in the next trial." to "✅ أسلوب رد المسبار اتحفظ. هيتستخدم في التجربة الجاية.",
    "✅ Registration deleted entirely. The device can retest from zero." to "✅ التسجيل اتحذف كليًا. الجهاز يقدر يعيد الاختبار من الصفر.",
    "✅ Portal enabled. The supervisor runs it in preview: the registration page works by link and QR, and internet stays open for unregistered devices until you switch blocking on yourself. Automatic interception is tested with the one-device trial." to "✅ البورتال اتفعّل. المشرف بيشغّله معاينة: صفحة التسجيل بالرابط وQR، والنت مفتوح لغير المسجلين لحد ما تبدّل مفتاح القطع بنفسك. الاعتراض التلقائي بيتجرّب بزر التجربة على جهاز واحد.",
    "❌ The trial was refused or failed, and the reason is in the technical details. Nothing was changed silently." to "❌ التجربة اترفضت أو فشلت، والسبب في التفاصيل التقنية. مفيش حاجة اتغيرت بصمت.",
    "🧪 Upload method trial started for five minutes and reverts by itself. Upload from one client, then read the counters: success is at least 95% pass-through and client speed near the limit." to "🧪 تجربة طريقة الرفع بدأت لخمس دقائق وبترجع لوحدها. ارفع من عميل واحد وبعدين اقرأ العدّادات: النجاح مرور ٩٥٪ على الأقل وسرعة قرب الحد.",
    "✅ Trial stopped and previous settings restored. Check the restore line in the details if a hotspot restart is needed." to "✅ التجربة وقفت واتستعادت الإعدادات السابقة. شوف سطر restore لو محتاج إعادة تشغيل هوت سبوت.",
    "🔎 This is a read-only probe of the upload layers on this phone; no settings were changed." to "🔎 ده فحص قراءة بس لطبقات الرفع على الموبايل ده؛ مفيش إعدادات اتغيرت.",
    "✅ The shaper counter sees \$v% of the hotspot upload. This method really holds the traffic on this phone." to "✅ عدّاد المُشكِّل شايف \$v٪ من رفع الهوت سبوت. الطريقة دي ماسكة الحركة فعلًا على الموبايل ده.",
    "⚠️ The shaper counter sees only \$v% of the upload; the rest bypasses control, so the limit is partial." to "⚠️ عدّاد المُشكِّل شايف \$v٪ بس من الرفع؛ الباقي بيعدّي بره التحكم، فالحد جزئي.",
    "❌ The shaper counter sees only \$v% of the upload; this method does not hold on this phone." to "❌ عدّاد المُشكِّل شايف \$v٪ بس من الرفع؛ الطريقة دي مش ماسكة على الموبايل ده.",
    "ℹ️ Upload trial state is in the technical details. Upload from one client, then read the counters again." to "ℹ️ حالة تجربة الرفع في التفاصيل التقنية. ارفع من عميل واحد وبعدين اقرأ العدّادات تاني.",
        " Limits and settings will be reconciled on the first supervisor cycle; they are not restored yet." to " الحدود والإعدادات هتتصالح في أول دورة مشرف؛ لسه ما اتستعادتش.",
        "1 · Join Wi-Fi" to "١ · الانضمام للواي فاي",
        "2 · Register" to "٢ · التسجيل",
        "A guest scans the first code to join your hotspot, then the second code to open the registration page. One QR carries one thing, so joining and registering are two scans. The Wi-Fi password inside the first QR is readable by anyone who photographs it." to "الضيف يمسح الكود الأول عشان ينضم للهوت سبوت، وبعدين الكود التاني عشان يفتح صفحة التسجيل. كل QR شايل حاجة واحدة، فالانضمام والتسجيل مسحتين. كلمة سر الواي فاي جوه الكود الأول أي حد يصوّره يقدر يقراها.",
        "A legacy plaintext password is still present because encrypted migration failed; save again to retry." to "لسه فيه كلمة سر قديمة بنص صريح لأن الترحيل المشفر فشل؛ احفظ تاني للمحاولة.",
        "A recovery code exists for this lock. It is the only way back if you forget the secret and cannot use biometric or phone code." to "فيه كود استرداد للقفل ده. هو الطريق الوحيد للرجوع لو نسيت السر ومش قادر تستخدم البصمة/الوجه أو رمز الهاتف.",
        "After 1 min in background" to "بعد دقيقة في الخلفية",
        "After 15 min in background" to "بعد ١٥ دقيقة في الخلفية",
        "After 3 wrong tries the lock waits 30 seconds, and each further wrong try doubles the wait up to 30 minutes. Changing the phone clock does not shorten the wait." to "بعد ٣ محاولات غلط القفل يستنى ٣٠ ثانية، وكل محاولة غلط بعدها بتضاعف الانتظار لحد ٣٠ دقيقة. تغيير ساعة الهاتف مش بيقصّر الانتظار.",
        "After 5 min in background" to "بعد ٥ دقائق في الخلفية",
        "Android keystore unavailable right now." to "Android Keystore مش متاح دلوقتي.",
        "Another authentication is already running." to "فيه مصادقة تانية شغالة أصلًا.",
        "App quota" to "كوتا التطبيق",
        "App quotas (replace current):" to "كوتات التطبيق (تستبدل الحالية):",
        "App quotas cleared:" to "كوتات تطبيق اتمسحت:",
        "Automatic sign-in is not proven on this phone yet: a guest may get no internet and no page, and must scan the registration QR. Unregistered devices will be blocked until they register. The gate always uses all-http-redirect. IPv6 may bypass if v6 blocking is incomplete, and strict Private DNS is cut while blocked. If the page server dies, health checks try to remove the gate and verify it; failed removal is reported as still possibly blocked." to "تسجيل الدخول التلقائي مش مثبت على الموبايل ده لسه: الضيف ممكن يبقى من غير نت ومن غير صفحة، ولازم يمسح QR التسجيل. غير المسجلين هيتحجبوا لحد ما يسجّلوا. البوابة دايمًا all-http-redirect. IPv6 ممكن يعدي لو حجب v6 ناقص، وPrivate DNS الصارم بيتقطع أثناء الحجب. لو خادم الصفحة وقع، فحوصات الصحة بتحاول تشيل البوابة وتتأكد؛ فشل الإزالة بيتقال كاحتمال حجب لسه.",
        "Background: while the supervisor runs, a persistent notification shows its live probed state with a verified Stop button, and the service survives swiping the app away. It also runs portal health and upload reconcile checks. Notification Stop works while the privacy lock is locked; it only stops the supervisor. Battery exemption stops the system from putting it to sleep. Some phones can still kill background work; if the notification disappears, reopen the app. After a reboot the app reconciles leftover trial/portal state, then restores the supervisor only if it was wanted on." to "الخلفية: أثناء تشغيل المشرف، إشعار ثابت بيوري حالته المفحوصة حيًا بزر إيقاف متأكد، والخدمة بتفضل بعد مسح التطبيق من الشاشة. كمان بتشغّل فحوصات صحة البورتال ومصالحة الرفع. إيقاف الإشعار شغال وقفل الخصوصية مقفول؛ هو بيوقف المشرف بس. إعفاء البطارية بيمنع النظام ينيمها. بعض الهواتف ممكن تقتل شغل الخلفية؛ لو الإشعار اختفى افتح التطبيق تاني. بعد إعادة التشغيل التطبيق بيصالح بقايا التجربة/البورتال، وبعدين يرجّع المشرف بس لو كان مطلوب شغال.",
        "Biometric unlock needs Android 9 or newer on this phone; only the app PIN or password opens it." to "فتح البصمة/الوجه محتاج Android 9 أو أحدث على الموبايل ده؛ PIN أو كلمة سر التطبيق بس اللي تفتحه.",
        "Blocked until registered is intercepting now. Registered devices are exempt; an unregistered guest's system may or may not show the page by itself, so keep the registration QR ready." to "الحجب لحد التسجيل بيعترض دلوقتي. المسجلين مستثنيين؛ نظام الضيف غير المسجل ممكن يوري الصفحة لوحده أو لا، فخلي QR التسجيل جاهز.",
        "Blocked until registered is requested but not intercepting right now. It arms only when the hotspot and page server are verified; until then guests are not blocked by this gate." to "الحجب لحد التسجيل مطلوب بس مش بيعترض دلوقتي. بيُسلّح بس لما الهوت سبوت وخادم الصفحة يتأكدوا؛ لحد وقتها الضيوف مش محجوبين بالبوابة دي.",
        "Blocking:" to "الحجب:",
        "Changing type without a new secret only works if your current secret already fits the new type; otherwise enter a new secret." to "تغيير النوع من غير سر جديد يشتغل بس لو سرك الحالي يناسب النوع الجديد أصلًا؛ غير كده اكتب سر جديد.",
        "Checking for leftover trial/portal state after reboot…" to "جاري فحص بقايا حالة التجربة/البورتال بعد إعادة التشغيل…",
        "Checking supervisor state…" to "جاري فحص حالة المشرف…",
        "Checks that passed: \$v." to "فحوصات عدّت: \$v.",
        "Clients may lose internet during this trial until you stop it or restart the hotspot. Restore re-adds every deleted tethering filter and verifies each; if restore is incomplete, a hotspot restart is needed. Set a per-device upload limit first, or the proof verdict will be inconclusive." to "العملاء ممكن يفقدوا النت أثناء التجربة دي لحد ما توقفها أو تعيد تشغيل الهوت سبوت. الاستعادة بترجع كل فلتر tethering اتحذف وبتتأكد من كل واحد؛ لو الاستعادة ناقصة لازم إعادة تشغيل هوت سبوت. اضبط حد رفع لكل جهاز الأول، وإلا حكم الإثبات هيبقى غير حاسم.",
        "Copy recovery code" to "نسخ كود الاسترداد",
        "Disable lock with recovery code" to "تعطيل القفل بكود الاسترداد",
        "Download rule: \$v · Upload rule: \$w." to "قاعدة التنزيل: \$v · قاعدة الرفع: \$w.",
        "Empty fields stay unchanged, with explicit exceptions: a quota needs both amounts (fill both, or clear both), its throttle and custom days cannot be empty, and a timer needs both rate and duration. Those cases fail that section by name instead of silently guessing. Remove and Clear buttons are separate and really clear." to "الحقول الفارغة تفضل من غير تغيير، باستثناءات صريحة: الكوتا محتاجة المبلغين (املى الاتنين أو امسح الاتنين)، والخنق والأيام المخصصة مش ممكن يبقوا فاضيين، والمؤقت محتاج المعدل والمدة. الحالات دي بتفشل القسم باسمه بدل التخمين الصامت. أزرار الإزالة والمسح منفصلة وبتمسح فعلًا.",
        "Empty fields stay unchanged, with explicit exceptions: a quota needs both amounts, its throttle, custom days and monthly cycle day cannot be empty, and a duration without a rate fails by name. An empty block duration in Apply leaves block state unchanged; the Block button with empty duration blocks until unblock. Remove and Clear buttons are separate and really clear." to "الحقول الفارغة تفضل من غير تغيير، باستثناءات صريحة: الكوتا محتاجة المبلغين، والخنق والأيام المخصصة ويوم دورة الشهر مش ممكن يبقوا فاضيين، والمدة من غير معدل بتفشل بالاسم. مدة حجب فارغة في التطبيق تسيب حالة الحجب زي ما هي؛ زر الحجب بمدة فارغة بيحجب لحد فك الحجب. أزرار الإزالة والمسح منفصلة وبتمسح فعلًا.",
        "Enable lock" to "تفعيل القفل",
        "Enable privacy lock?" to "تفعيل قفل الخصوصية؟",
        "Engine quota" to "كوتا المحرك",
        "Engine quota resets: daily at UTC midnight, weekly Monday 00:00 UTC, monthly on the cycle day 00:00 UTC. App quota windows are anchored to the day set (UTC) and the reset date is shown above. Download quota throttles when exceeded; upload quota is counted only, with no upload action. Device quotas count IPv4 traffic only; IPv6 may not be counted. If a timer or block owns the rate, quota firing/restore is deferred and the Apply summary says so." to "كوتا المحرك بتتصفر: يوميًا منتصف ليل UTC، أسبوعيًا الاثنين ٠٠:٠٠ UTC، شهريًا يوم الدورة ٠٠:٠٠ UTC. نوافذ كوتا التطبيق مثبتة ليوم الضبط (UTC) وتاريخ التصغير ظاهر فوق. كوتا التنزيل بتخنق عند التجاوز؛ كوتا الرفع بتتحسب بس. كوتات الأجهزة بتحسب IPv4 بس. لو مؤقت أو حجب ماسك المعدل، تشغيل/استعادة الكوتا بيتأجل وملخص التطبيق بيقول كده.",
        "Enter the recovery code, then choose a new PIN or password. Resetting consumes the code and issues a fresh one shown once. Or disable the lock with the code instead." to "اكتب كود الاسترداد، وبعدين اختار PIN أو كلمة سر جديدة. إعادة الضبط بتستهلك الكود وبتصدر واحد جديد يظهر مرة واحدة. أو عطّل القفل بالكود بدل كده.",
        "Export partial anyway" to "تصدير جزئي على أي حال",
        "Export saves device names, per-device and global limits, engine and app quotas, portal registrations, engine settings and app settings (including language) to one JSON file you can move to another phone. The Wi-Fi SSID and password, the privacy-lock secret and recovery code, and the block-unregistered switch are never included. Device names and MAC addresses are included — keep the file private. If any engine file cannot be read, the export is partial and you are warned before saving." to "التصدير بيحفظ أسماء الأجهزة وحدود كل جهاز والعامة وكوتات المحرك والتطبيق وتسجيلات البورتال وإعدادات المحرك والتطبيق (بما فيها اللغة) في ملف JSON واحد تنقله لموبايل تاني. اسم وكلمة سر الواي فاي وسر قفل الخصوصية وكود الاسترداد ومفتاح حجب غير المسجلين مش بيتحطوا أبدًا. أسماء الأجهزة وعناوين MAC موجودة — خلي الملف خاص. لو أي ملف محرك ما اتقراش، التصدير جزئي وبتتحذر قبل الحفظ.",
        "Fingerprint or face here is weak biometric, and the prompt also accepts this phone's screen-lock PIN, pattern or password. Anyone who knows the phone unlock code can open SCGKEG and can also change or disable this lock without the app PIN or password." to "البصمة أو الوجه هنا بيومتري ضعيف، والمطالبة بتقبل كمان PIN أو نمط أو كلمة سر قفل شاشة الهاتف. أي حد يعرف رمز فتح الهاتف يقدر يفتح SCGKEG ويقدر كمان يغيّر أو يعطّل القفل ده من غير PIN أو كلمة سر التطبيق.",
        "Fingerprint or face here is weak biometric. The phone screen-lock code is not accepted by this prompt on Android 9." to "البصمة أو الوجه هنا بيومتري ضعيف. رمز قفل شاشة الهاتف مش مقبول في المطالبة دي على Android 9.",
        "Fingerprint or face here is weak biometric. The phone screen-lock code is not accepted, because you turned that off; changing or disabling this lock needs the app PIN or password, or biometric." to "البصمة أو الوجه هنا بيومتري ضعيف. رمز قفل شاشة الهاتف مش مقبول لأنك قفلته؛ تغيير أو تعطيل القفل محتاج PIN أو كلمة سر التطبيق أو البصمة/الوجه.",
        "Forgot PIN or password? Use recovery code" to "نسيت PIN أو كلمة السر؟ استخدم كود الاسترداد",
        "Full gate method: all-http-redirect" to "طريقة البوابة الكاملة: all-http-redirect",
        "Gate method: all-http-redirect; saved method is trial only" to "طريقة البوابة: all-http-redirect؛ الطريقة المحفوظة للتجربة بس",
        "Global quota is enforced by the app itself (needs the supervisor and the app background service running). Its window is anchored, not calendar: it starts the day you set it (UTC), includes earlier usage that day, and rolls every period; the header shows the reset date. Download throttles when exceeded; upload is counted only. If a timer or block is running, firing is deferred until it ends and the Apply summary says so." to "الكوتا العامة التطبيق نفسه بينفذها (محتاجة المشرف وخدمة خلفية التطبيق شغالين). نافذتها مثبتة مش تقويمية: بتبدأ يوم ما تضبطها (UTC)، وبتشمل استخدام أبكر في اليوم ده، وبتلف كل فترة؛ العنوان بيوري تاريخ التصغير. التنزيل بيخنق عند التجاوز؛ الرفع بيتحسب بس. لو مؤقت أو حجب شغال، التشغيل بيتأجل لحد ما ينتهي وملخص التطبيق بيقول كده.",
        "Hidden SSID: hidden" to "SSID مخفي: مخفي",
        "Hidden SSID: unknown" to "SSID مخفي: غير معروف",
        "Hidden SSID: visible" to "SSID مخفي: ظاهر",
        "Hotspot name (SSID)" to "اسم الهوت سبوت (SSID)",
        "Hotspot password" to "كلمة سر الهوت سبوت",
        "Hotspot security and visibility" to "أمان الهوت سبوت وظهوره",
        "I saved it" to "حفظته",
        "IPv6 blocking is not complete; some guests may bypass over IPv6." to "حجب IPv6 مش كامل؛ بعض الضيوف ممكن يعدّوا عبر IPv6.",
        "IPv6:" to "IPv6:",
        "Immediately locks on any pause, even partial covering. Background and timeout timings cover the screen in recents at once; the timeout is only the background absence before the secret is required again. Recreating the app always locks. The system document picker trip does not relock. Backgrounding during authentication cancels that attempt." to "بيقفل فورًا عند أي إيقاف مؤقت، حتى تغطية جزئية. توقيتات الخلفية والمهلة بتغطي الشاشة في الأخيرات فورًا؛ المهلة هي غياب الخلفية بس قبل ما السر يطلب تاني. إعادة إنشاء التطبيق بتقفل دايمًا. رحلة منتقي مستندات النظام مش بتقفل تاني. الذهاب للخلفية أثناء المصادقة بيلغي المحاولة دي.",
        "Immediately on any pause" to "فورًا عند أي إيقاف مؤقت",
        "Import replaces the current saved data, including app quotas, with the file's data. Wi-Fi details and the privacy lock on this phone are not changed by import. You see a summary first, including app-quota count and any partial-export warning, and confirm before anything changes." to "الاستيراد بيستبدل البيانات المحفوظة الحالية، بما فيها كوتات التطبيق، ببيانات الملف. تفاصيل الواي فاي وقفل الخصوصية على الموبايل ده مش بيتغيروا بالاستيراد. بتشوف ملخص الأول، بما فيه عدد كوتات التطبيق وأي تحذير تصدير جزئي، وبتأكد قبل أي تغيير.",
        "Importing it would replace current data with this incomplete set." to "استيراده هيستبدل البيانات الحالية بالمجموعة الناقصة دي.",
        "Keystore key lost: the secret cannot verify; use biometric, phone code or recovery code." to "مفتاح Keystore ضاع: السر مش هيتأكد؛ استخدم البصمة/الوجه أو رمز الهاتف أو كود الاسترداد.",
        "Limits and settings will be reconciled on the first supervisor cycle; they are not restored yet." to "الحدود والإعدادات هتتصالح في أول دورة مشرف؛ لسه ما اتستعادتش.",
        "Needs root + installed engine to read the hotspot config" to "محتاج روت + محرك مثبّت لقراءة إعدادات الهوت سبوت",
        "No current registration link: start the portal preview or blocking first" to "مفيش رابط تسجيل حالي: شغّل معاينة البورتال أو الحجب الأول",
        "No lock secret is set." to "مفيش سر قفل مضبوط.",
        "No password to copy" to "مفيش كلمة سر للنسخ",
        "No recovery code exists for this lock." to "مفيش كود استرداد للقفل ده.",
        "No recovery code exists for this older lock. If you forget the secret and cannot use biometric or phone code, clearing app data is the only way back and it destroys saved names, Wi-Fi details and app quotas." to "مفيش كود استرداد للقفل القديم ده. لو نسيت السر ومش قادر تستخدم البصمة/الوجه أو رمز الهاتف، مسح بيانات التطبيق هو الطريق الوحيد وبيضيّع الأسماء المحفوظة وتفاصيل الواي فاي وكوتات التطبيق.",
        "No registration QR: no current gateway is known. Start the portal preview or blocking with the hotspot on." to "مفيش QR تسجيل: مفيش بوابة حالية معروفة. شغّل معاينة البورتال أو الحجب والهوت سبوت شغال.",
        "On some phones hotspot upload bypasses the shaper (hardware acceleration, then BPF offload), so the upload limit is installed but does not hold. Try one method at a time on your device: each trial lasts five minutes and shows counters. A verified watchdog plus reconcile revert it; if the watchdog dies or restore is incomplete, the app says so instead of claiming success. It worked only when the verdict says proof_verdict=proven: pass-through 95-110% with enough data and client speed near the limit. Over 100% or too little data is never success." to "على بعض الهواتف رفع الهوت سبوت بيعدي بره المُشكِّل (تسريع عتاد وبعدين BPF offload)، فحد الرفع مركّب بس مش ماسك. جرّب طريقة واحدة كل مرة على جهازك: كل تجربة خمس دقائق وبتوري عدّادات. مراقب متأكد + مصالحة بيرجعوها؛ لو المراقب مات أو الاستعادة ناقصة التطبيق بيقول كده بدل ادعاء النجاح. اشتغلت بس لما الحكم يقول proof_verdict=proven: مرور ٩٥-١١٠٪ ببيانات كفاية وسرعة عميل قرب الحد. فوق ١٠٠٪ أو بيانات قليلة عمره نجاح.",
        "One more wrong try waits" to "محاولة غلط كمان تستنى",
        "Open: any device that joins gets internet directly; registration works by link and QR only." to "مفتوح: أي جهاز ينضم بياخد نت مباشرة؛ التسجيل بالرابط وQR بس.",
        "Open: any device that joins gets internet directly; the registration page works by link and QR only. Blocked: an unregistered device gets no internet until it registers; whether its system shows the registration page by itself is its own decision and is not guaranteed, so the registration QR is the fallback. The gate always uses all-http-redirect. If the page server dies, health checks and the watchdog try to remove the gate and verify it (fail-open); a failed removal is shown as still possibly blocked, never as open. IPv6 may bypass if v6 blocking is incomplete, and strict Private DNS is cut while a guest is blocked." to "مفتوح: أي جهاز ينضم بياخد نت مباشرة؛ صفحة التسجيل بالرابط وQR بس. محجوب: جهاز غير مسجل مالوش نت لحد ما يسجل؛ ظهور صفحة التسجيل لوحده قرار نظامه ومش مضمون، فـQR التسجيل هو البديل. البوابة دايمًا all-http-redirect. لو خادم الصفحة وقع، فحوصات الصحة والمراقب بيحاولوا يشيلوا البوابة ويتأكدوا (fail-open)؛ فشل الإزالة بيظهر كاحتمال حجب لسه، عمره ما يتقال مفتوح. IPv6 ممكن يعدي لو حجب v6 ناقص، وPrivate DNS الصارم بيتقطع أثناء الحجب.",
        "Partial export" to "تصدير جزئي",
        "Partial export: these files were unreadable on the source phone and are missing:" to "تصدير جزئي: الملفات دي ما اتقرتش على موبايل المصدر وناقصة:",
        "Password copied; clipboard clears in 60 seconds" to "كلمة السر اتنسخت؛ الحافظة بتتمسح بعد ٦٠ ثانية",
        "Phone code allowed" to "رمز الهاتف مسموح",
        "Phone code not allowed" to "رمز الهاتف غير مسموح",
        "Phone screen-lock code" to "رمز قفل شاشة الهاتف",
        "Portal watchdog is dead; fail-open relies on health checks and the supervisor." to "مراقب البورتال ميت؛ الفتح الآمن معتمد على فحوصات الصحة والمشرف.",
        "Preview serves the registration page by link and QR without intercepting traffic. Blocking unregistered devices is a separate switch below and is open by default; the blocking gate always uses all-http-redirect, while the saved method below is for the one-device trial only. Fail-open: if the health check fails, the gate is removed first and verified, and a failed removal is reported instead of being called open. No server can force a guest phone to show the sign-in window." to "المعاينة بتقدم صفحة التسجيل بالرابط وQR من غير اعتراض حركة. حجب غير المسجلين مفتاح منفصل تحت ومفتوح افتراضيًا؛ بوابة الحجب دايمًا all-http-redirect، والطريقة المحفوظة تحت لتجربة الجهاز الواحد بس. الفتح الآمن: لو فحص الصحة فشل، البوابة بتتشال الأول وبتتأكد، وفشل الإزالة بيتقال بدل ما يتقال مفتوح. مفيش خادم يقدر يجبر موبايل ضيف يوري نافذة تسجيل الدخول.",
        "Private DNS:" to "Private DNS:",
        "Reactivation only happens if the supervisor was wanted on before; a manual stop wins over a queued reactivation. Root and the engine are checked first and the supervisor start is verified; the notification says what will reconcile or why it failed. If a toggle is off, activation stays manual." to "إعادة التفعيل بتحصل بس لو المشرف كان مطلوب شغال قبل كده؛ إيقاف يدوي بيكسب إعادة تفعيل في الانتظار. الروت والمحرك بيتفحصوا الأول وبدء المشرف بيتأكد؛ الإشعار بيقول إيه هيتصالح أو ليه فشل. لو مفتاح مقفول، التفعيل يفضل يدوي.",
        "Read hotspot config" to "قراءة إعدادات الهوت سبوت",
        "Read the real state from portal status (rules and blocking), not from the button that was tapped." to "اقرأ الحالة الحقيقية من حالة البورتال (القواعد والحجب)، مش من الزر اللي اتداس.",
        "Recovery code copied; clipboard clears in 60 seconds" to "كود الاسترداد اتنسخ؛ الحافظة بتتمسح بعد ٦٠ ثانية",
        "Recovery code: none for this older lock. Regenerate one now while you can still authenticate." to "كود الاسترداد: مفيش للقفل القديم ده. جدّد واحد دلوقتي وانت لسه قادر تصادق.",
        "Recovery code: set. Regenerating shows a fresh code once and invalidates the old one." to "كود الاسترداد: مضبوط. التجديد بيوري كود جديد مرة واحدة وبيبطل القديم.",
        "Regenerate recovery code" to "تجديد كود الاسترداد",
        "Registration link (page not answering right now):" to "رابط التسجيل (الصفحة مش بترد دلوقتي):",
        "Registration link copied" to "رابط التسجيل اتنسخ",
        "Removal failed: the gate may still block guests. Run health check or Stop, then read the status." to "الإزالة فشلت: البوابة ممكن تفضل تحجب الضيوف. شغّل فحص الصحة أو الإيقاف، وبعدين اقرأ الحالة.",
        "Reset with recovery code" to "إعادة الضبط بكود الاسترداد",
        "Restore keeps your saved global and per-device limits and turns the supervisor back on; they are reconciled on its first cycle, not restored instantly. Start fresh clears limits and app quotas first, so nothing is limited until you set new ones. Device names, portal registrations, Wi-Fi details and the privacy lock are kept either way." to "الاستعادة بتخلي حدودك العامة ولكل جهاز المحفوظة وبتشغّل المشرف تاني؛ بيتصالحوا في أول دورة، مش بيستعادوا فورًا. البدء من جديد بيمسح الحدود وكوتات التطبيق الأول، فمفيش حاجة محدودة لحد ما تضبط جديد. أسماء الأجهزة وتسجيلات البورتال وتفاصيل الواي فاي وقفل الخصوصية بيضلوا في الحالتين.",
        "Root: checking…" to "الروت: جاري الفحص…",
        "Rules:" to "القواعد:",
        "SSID copied" to "SSID اتنسخ",
        "Save your recovery code now" to "احفظ كود الاسترداد دلوقتي",
        "Saved lock data is corrupt; use biometric, phone code or recovery code." to "بيانات القفل المحفوظة تالفة؛ استخدم البصمة/الوجه أو رمز الهاتف أو كود الاسترداد.",
        "Saved method for the one-device trial only. Tap one to save it; the engine validates it. The full blocking gate always uses all-http-redirect, even if another trial method is the one that worked." to "الطريقة المحفوظة لتجربة الجهاز الواحد بس. دوس واحدة لحفظها؛ المحرك بيتحقق منها. بوابة الحجب الكاملة دايمًا all-http-redirect حتى لو طريقة تجربة تانية هي اللي اشتغلت.",
        "Security: OWE" to "الأمان: OWE",
        "Security: OWE transition" to "الأمان: انتقال OWE",
        "Security: WEP" to "الأمان: WEP",
        "Security: WPA" to "الأمان: WPA",
        "Security: WPA2" to "الأمان: WPA2",
        "Security: WPA2/WPA3" to "الأمان: WPA2/WPA3",
        "Security: WPA3-SAE" to "الأمان: WPA3-SAE",
        "Security: open (no password)" to "الأمان: مفتوح (من غير كلمة سر)",
        "Security: unknown" to "الأمان: غير معروف",
        "Server:" to "الخادم:",
        "Shizuku: checking…" to "Shizuku: جاري الفحص…",
        "Source: hotspot config could not be read; showing saved values, which may be stale if the hotspot changed" to "المصدر: إعدادات الهوت سبوت ما اتقرتش؛ عرض قيم محفوظة ممكن تبقى قديمة لو الهوت سبوت اتغير",
        "Source: hotspot config read partially; the saved password was kept, not overwritten" to "المصدر: إعدادات الهوت سبوت اتقرت جزئيًا؛ كلمة السر المحفوظة فضلت، ما اتكتبتش فوقها",
        "Source: read live from the hotspot config" to "المصدر: مقروء حيًا من إعدادات الهوت سبوت",
        "Source: saved values; not read live yet in this session" to "المصدر: قيم محفوظة؛ لسه ما اتقرتش حيًا في الجلسة دي",
        "Source: typed and saved by you" to "المصدر: مكتوب ومحفوظ منك",
        "Stop the supervisor only (installed limits stay), or stop it and clear all limits (global + per-device)? Stopping also takes the portal gate down fail-open; the blocked setting is kept for the next start. Upload/portal safety reconcile continues through the background health check." to "توقف المشرف بس (الحدود المركّبة تفضل)، ولا توقفه وتمسح كل الحدود (عامة + لكل جهاز)؟ الإيقاف كمان بينزّل بوابة البورتال fail-open؛ إعداد الحجب بيضل للبدء الجاي. مصالحة أمان الرفع/البورتال بتكمل عبر فحص صحة الخلفية.",
        "Stopping supervisor…" to "جاري إيقاف المشرف…",
        "Strict Private DNS is cut while a guest is blocked." to "Private DNS الصارم بيتقطع أثناء حجب الضيف.",
        "Supervisor stays stopped: it was stopped by the user." to "المشرف يفضل واقف: المستخدم وقّفه.",
        "That authentication was interrupted by backgrounding, so it did not unlock. Try again." to "المصادقة دي اتقطعت بالذهاب للخلفية، فما فتحتش. حاول تاني.",
        "That authentication was interrupted by backgrounding, so nothing changed." to "المصادقة دي اتقطعت بالذهاب للخلفية، فمفيش حاجة اتغيرت.",
        "The Android keystore is unavailable right now, so the PIN or password cannot verify yet. Try again, or use fingerprint, face, phone code or the recovery code." to "Android Keystore مش متاح دلوقتي، فـPIN أو كلمة السر مش هيتأكدوا لسه. حاول تاني، أو استخدم البصمة/الوجه أو رمز الهاتف أو كود الاسترداد.",
        "The Android keystore is unavailable right now; try again later or use biometric, phone code or the recovery code." to "Android Keystore مش متاح دلوقتي؛ حاول بعدين أو استخدم البصمة/الوجه أو رمز الهاتف أو كود الاسترداد.",
        "The keystore key for this lock is lost, so the correct PIN or password can no longer verify. Use fingerprint, face, phone code or the recovery code." to "مفتاح Keystore للقفل ده ضاع، فـPIN أو كلمة السر الصح مش هيتأكدوا تاني. استخدم البصمة/الوجه أو رمز الهاتف أو كود الاسترداد.",
        "The keystore key is lost; this secret can never verify. Use biometric, phone code or the recovery code." to "مفتاح Keystore ضاع؛ السر ده عمره ما هيتأكد. استخدم البصمة/الوجه أو رمز الهاتف أو كود الاسترداد.",
        "The password is stored encrypted with the Android keystore, never in exports. Copying it marks the clipboard sensitive and clears it after 60 seconds if unchanged. Typed but unsaved values are marked, and the QR uses the typed values shown." to "كلمة السر محفوظة مشفرة بـAndroid Keystore، عمرها ما تبقى في التصدير. نسخها بيعلّم الحافظة حساسة ويمسحها بعد ٦٠ ثانية لو ما اتغيرتش. القيم المكتوبة غير المحفوظة متعلمة، وQR بيستخدم القيم المكتوبة الظاهرة.",
        "The saved lock data is corrupt, so the PIN or password cannot verify. Use fingerprint, face, phone code or the recovery code." to "بيانات القفل المحفوظة تالفة، فـPIN أو كلمة السر مش هيتأكدوا. استخدم البصمة/الوجه أو رمز الهاتف أو كود الاسترداد.",
        "The saved lock data is corrupt; use biometric, phone code or the recovery code." to "بيانات القفل المحفوظة تالفة؛ استخدم البصمة/الوجه أو رمز الهاتف أو كود الاسترداد.",
        "The supervisor is not running right now. The gate watchdog and background health check still try to fail open, but starting the supervisor first is safer." to "المشرف مش شغال دلوقتي. مراقب البوابة وفحص صحة الخلفية لسه بيحاولوا الفتح الآمن، بس بدء المشرف الأول أأمن.",
        "These engine files could not be read, so the export would be incomplete and is labelled partial inside the file:" to "ملفات المحرك دي ما اتقرتش، فالتصدير هيبقى ناقص ومتعلم جزئي جوه الملف:",
        "This ROM does not expose the hotspot config; saved values kept" to "الروم ده مش بيكشف إعدادات الهوت سبوت؛ القيم المحفوظة فضلت",
        "This code is shown only once and is not stored in the app. Write it somewhere safe outside the phone. Anyone with it can reset or disable this lock. The previous recovery code no longer works." to "الكود ده بيظهر مرة واحدة بس ومش محفوظ في التطبيق. اكتبه في مكان آمن بره الهاتف. أي حد معاه يقدر يعيد ضبط القفل أو يعطّله. كود الاسترداد السابق ما عادش شغال.",
        "To change the secret type, enter your current secret or a new secret first." to "عشان تغيّر نوع السر، اكتب سرك الحالي أو سر جديد الأول.",
        "Too many wrong tries. Wait" to "محاولات غلط كتير. استنى",
        "Trial arms the saved interception method against one device for two minutes; expiry and cleanup run through the health check, watchdog and supervisor, and failed cleanup is reported explicitly. Delete registration removes the record entirely so the device can retest from zero." to "التجربة بتسلّح طريقة الاعتراض المحفوظة ضد جهاز واحد لدقيقتين؛ انتهاؤها وتنضيفها بيتنفذوا بفحص الصحة والمراقب والمشرف، وفشل التنضيف بيتقال صراحة. حذف التسجيل بيشيل السجل كليًا فالجهاز يقدر يعيد الاختبار من الصفر.",
        "Trial method (one-device trial only):" to "طريقة التجربة (تجربة جهاز واحد بس):",
        "Unsaved typed values: the QR uses the typed values shown, not the saved ones. Tap Save Wi-Fi details to keep them." to "قيم مكتوبة غير محفوظة: QR بيستخدم القيم المكتوبة الظاهرة، مش المحفوظة. دوس حفظ تفاصيل الواي فاي عشان تخليها.",
        "Use fingerprint, face or phone code" to "استخدم البصمة أو الوجه أو رمز الهاتف",
        "Warning: automatic sign-in appearance is not proven on this phone yet, and marking the trial below is your own report, not proof for every guest device. Run the one-device trial first; if the page did not appear by itself, guests can still use the QR codes below." to "تحذير: ظهور تسجيل الدخول التلقائي مش مثبت على الموبايل ده لسه، وتعليم التجربة تحت تقريرك انت، مش إثبات لكل جهاز ضيف. شغّل تجربة الجهاز الواحد الأول؛ لو الصفحة ما ظهرتش لوحدها، الضيوف لسه يقدروا يستخدموا أكواد QR تحت.",
        "Watchdog:" to "المراقب:",
        "What: hardware acceleration off, plus removing only the system BPF tethering filters from the hotspot interface so packets return to the normal kernel path where per-device upload limits apply. A verified watchdog re-removes them if the system re-adds them during the trial. Risks: this touches a system component and clients may lose internet until you stop the trial or restart the hotspot. Restore re-adds every deleted tethering filter and verifies each; if that fails it reports restore=incomplete and a hotspot restart is needed. How to tell: set a per-device upload limit first, upload from that device, and read the police counters and proof_verdict; without a per-device limit the verdict is inconclusive." to "إيه: تسريع العتاد مقفول، بالإضافة لإزالة فلاتر BPF tethering بتاعة النظام بس من واجهة الهوت سبوت فالحزم ترجع لمسار النواة الطبيعي حيث حدود رفع كل جهاز تنطبق. مراقب متأكد بيعيد إزالتها لو النظام رجّعها أثناء التجربة. مخاطر: ده بيلمس مكوّن نظام والعملاء ممكن يفقدوا النت لحد ما توقف التجربة أو تعيد تشغيل الهوت سبوت. الاستعادة بترجع كل فلتر tethering اتحذف وبتتأكد من كل واحد؛ لو فشلت بتقول restore=incomplete ولازم إعادة تشغيل هوت سبوت. إزاي تعرف: اضبط حد رفع لجهاز الأول، ارفع من الجهاز ده، واقرأ عدّادات police وحكم proof_verdict؛ من غير حد لكل جهاز الحكم غير حاسم.",
        "What: turns off tethering hardware acceleration (the official developer-options switch; the previous value is saved before the trial and restored with read-back, including after a reboot by reconcile; a failed restore is reported), then shapes upload on the upstream interface where BPF-redirected hotspot packets still pass. Global limit only: after NAT, IPv4 clients cannot be told apart there, and the phone own traffic shares the limit, so keep the phone idle during the proof upload. Risks: more battery and heat while tethering; you may need to restart the hotspot once after the switch flips, and clients may lose internet until you stop the trial or restart the hotspot. How to tell: upload from one client; only proof_verdict=proven (95-110% pass-through with enough data and speed near the trial rate) means it works on this phone." to "إيه: بيقفل تسريع عتاد الربط (مفتاح خيارات المطور الرسمي؛ القيمة السابقة بتتحفظ قبل التجربة وبتستعاد بقراءة راجعة، بما فيها بعد إعادة تشغيل بالمصالحة؛ فشل الاستعادة بيتقال)، وبعدين بيشكّل الرفع على واجهة المنبع حيث حزم هوت سبوت BPF لسه بتعدي. حد عام بس: بعد NAT عملاء IPv4 مش بيتميزوا هناك، وحركة الهاتف نفسه بتشارك الحد، فخلي الهاتف هادي أثناء رفع الإثبات. مخاطر: بطارية وحرارة أكتر أثناء الربط؛ ممكن تحتاج تعيد تشغيل الهوت سبوت مرة بعد قلب المفتاح، والعملاء ممكن يفقدوا النت لحد ما توقف التجربة أو تعيد تشغيل الهوت سبوت. إزاي تعرف: ارفع من عميل واحد؛ proof_verdict=proven بس (مرور ٩٥-١١٠٪ ببيانات كفاية وسرعة قرب معدل التجربة) يعني اشتغلت على الموبايل ده.",
        "When fully in background" to "لما يبقى في الخلفية كليًا",
        "Wi-Fi details and privacy lock on this phone stay unchanged; block-unregistered is not imported." to "تفاصيل الواي فاي وقفل الخصوصية على الموبايل ده يضلوا زي ما هما؛ حجب غير المسجلين مش بيستورد.",
        "Wi-Fi join QR" to "QR الانضمام للواي فاي",
        "You marked that the trial showed the page on your device; that is your report, not a guarantee for every guest. Unregistered devices will have no internet until they register, and their system may or may not show the registration page by itself; the registration QR is the fallback. Registered devices are exempt. The gate always uses all-http-redirect. IPv6 may bypass if v6 blocking is incomplete, and strict Private DNS is cut while blocked. If the page server dies, health checks try to remove the gate and verify it; failed removal is reported as still possibly blocked." to "انت علّمت إن التجربة وريت الصفحة على جهازك؛ ده تقريرك، مش ضمان لكل ضيف. غير المسجلين مالهمش نت لحد ما يسجّلوا، ونظامهم ممكن يوري صفحة التسجيل لوحده أو لا؛ QR التسجيل هو البديل. المسجلين مستثنيين. البوابة دايمًا all-http-redirect. IPv6 ممكن يعدي لو حجب v6 ناقص، وPrivate DNS الصارم بيتقطع أثناء الحجب. لو خادم الصفحة وقع، فحوصات الصحة بتحاول تشيل البوابة وتتأكد؛ فشل الإزالة بيتقال كاحتمال حجب لسه.",
        "You will be shown a recovery code once. If you forget the secret and lose that code, and biometric or phone code cannot open the app, clearing app data is the only way back and it destroys saved names, Wi-Fi details and app quotas." to "هيتوريك كود استرداد مرة واحدة. لو نسيت السر وضيعت الكود، والبصمة/الوجه أو رمز الهاتف مش قادرين يفتحوا التطبيق، مسح بيانات التطبيق هو الطريق الوحيد وبيضيّع الأسماء المحفوظة وتفاصيل الواي فاي وكوتات التطبيق.",
        "Your current secret does not fit the new type. Enter a new secret for it instead; nothing was saved." to "سرك الحالي مش بيناسب النوع الجديد. اكتب سر جديد له بدل كده؛ مفيش حاجة اتحفظت.",
        "anchored window" to "نافذة مثبتة",
        "applied but read-back does not match yet" to "اتطبق بس القراءة الراجعة لسه مش مطابقة",
        "armed on record but rules/blocking are incomplete" to "مسلّح في السجل بس القواعد/الحجب ناقصين",
        "clear pending: restore still owed" to "المسح معلق: الاستعادة لسه مطلوبة",
        "counting only (quota), no user limit" to "عدّ بس (كوتا)، مفيش حد مستخدم",
        "degraded; read rules/blocking in the status below" to "متدهور؛ اقرأ القواعد/الحجب في الحالة تحت",
        "hours ago" to "ساعات فاتت",
        "intercepting now (all-http-redirect); page appearance is the guest system's decision" to "بيعترض دلوقتي (all-http-redirect)؛ ظهور الصفحة قرار نظام الضيف",
        "just now" to "لسه دلوقتي",
        "minutes ago" to "دقائق فاتت",
        "preview page answering; traffic not intercepted" to "صفحة المعاينة بترد؛ الحركة مش معترضة",
        "resets" to "بيتصفر",
        "saved, deferred until the timer/block ends or the device returns" to "اتحفظ، مؤجل لحد ما المؤقت/الحجب ينتهي أو الجهاز يرجع",
        "seconds, then try again." to "ثواني، وبعدين حاول تاني.",
        "seconds." to "ثواني.",
        "the page is not answering right now, so the link may not open yet" to "الصفحة مش بترد دلوقتي، فالرابط ممكن ما يفتحش لسه",
        "ℹ️ A guest using strict Private DNS will have it cut while blocked, so their device may say no internet instead of showing the sign-in page; the registration QR is the fallback." to "ℹ️ ضيف بيستخدم Private DNS صارم هيتقطع وهو محجوب، فجهازه ممكن يقول مفيش نت بدل ما يوري صفحة التسجيل؛ QR التسجيل هو البديل.",
        "ℹ️ Engine proof verdict: \$v." to "ℹ️ حكم إثبات المحرك: \$v.",
        "ℹ️ Inconclusive: no per-device upload limit was detected on the hotspot, so method 2 has nothing to prove. Set a per-device upload limit first, then repeat." to "ℹ️ غير حاسمة: مفيش حد رفع لكل جهاز اتكشف على الهوت سبوت، فالطريقة ٢ مفيش حاجة تثبتها. اضبط حد رفع لجهاز الأول وبعدين عيد.",
        "ℹ️ Inconclusive: the counter sees the traffic but the upload never reached near the limit, so throttling is not proven. Upload something bigger or faster." to "ℹ️ غير حاسمة: العدّاد شايف الحركة بس الرفع ما وصلش قرب الحد، فالخنق مش مثبت. ارفع حاجة أكبر أو أسرع.",
        "ℹ️ No trial was running, so no settings were restored. This is not a restore success." to "ℹ️ مفيش تجربة كانت شغالة، فمفيش إعدادات اتستعادت. ده مش نجاح استعادة.",
        "ℹ️ No upload trial is running now." to "ℹ️ مفيش تجربة رفع شغالة دلوقتي.",
        "ℹ️ Not enough data to judge: upload at least 1 MiB from one client with the phone idle, then read the counters again. No success is claimed yet." to "ℹ️ بيانات مش كفاية للحكم: ارفع على الأقل 1 MiB من عميل واحد والهاتف هادي، وبعدين اقرأ العدّادات تاني. مفيش نجاح متقال لسه.",
        "ℹ️ Shizuku is running with uid=\$v." to "ℹ️ Shizuku شغال بـuid=\$v.",
        "ℹ️ The internal engine profile says \$v; that is the embedded engine composition number, not the app version and not a sign the app is old. The real app version is above in About, and updating is installing a newer APK over it." to "ℹ️ ملف المحرك الداخلي بيقول \$v؛ ده رقم تركيبة المحرك المدمج، مش نسخة التطبيق ومش علامة إن التطبيق قديم. نسخة التطبيق الحقيقية فوق في حول، والتحديث تثبيت APK أجدد فوقه.",
        "ℹ️ The portal (device sign-in page) is off and no blocking rules are present. Devices connect and get internet directly, with no sign-in page." to "ℹ️ البورتال (صفحة تسجيل دخول الأجهزة) مقفول ومفيش قواعد حظر. الأجهزة بتتصل وتدخل نت على طول من غير صفحة تسجيل.",
        "ℹ️ The portal is in preview: the registration page works by link and QR only, no device traffic is intercepted, and internet is open for unregistered devices." to "ℹ️ البورتال في المعاينة: صفحة التسجيل بالرابط وQR بس، مفيش حركة أجهزة معترضة، والنت مفتوح لغير المسجلين.",
        "ℹ️ The portal is not running and there is no actual blocking; devices have normal internet." to "ℹ️ البورتال مش شغال ومفيش حظر فعلي؛ الأجهزة داخلة نت عادي.",
        "ℹ️ Trial stopped, and the restore line in the details is the restore verdict; do not assume everything is back without reading it." to "ℹ️ التجربة وقفت، وسطر restore في التفاصيل هو حكم الاستعادة؛ ما تعتمدش إن كل حاجة رجعت من غير ما تقراه.",
        "ℹ️ Upload trial state is in the technical details. Upload from one client, then read the counters again; the verdict comes from proof_verdict only." to "ℹ️ حالة تجربة الرفع في التفاصيل التقنية. ارفع من عميل واحد وبعدين اقرأ العدّادات تاني؛ الحكم من proof_verdict بس.",
        "⏳ Checking live…" to "⏳ جاري الفحص حيًا…",
        "⏳ Checking root, engine and supervisor live…" to "⏳ جاري فحص الروت والمحرك والمشرف حيًا…",
        "⚠️ \$v device(s) are connected but not registered yet. They are blocked only if the gate is really armed (state=armed, rules present and blocking=yes in portal status); otherwise their internet is open." to "⚠️ \$v جهاز متصل ولسه ما سجّلش. دول محجوبين بس لو البوابة مسلّحة فعليًا (state=armed والقواعد موجودة وblocking=yes في حالة البورتال)؛ غير كده النت مفتوح لهم.",
        "⚠️ Background service failed to start — see warnings" to "⚠️ خدمة الخلفية فشلت تبدأ — شوف التحذيرات",
        "⚠️ Before you enable it: if you forget the secret and lose the recovery code, and biometric or phone code cannot open it, there is no way back except clearing app data, which destroys saved names, Wi-Fi details and app quotas. The recovery code is shown only once when you save; store it outside the phone. Screenshots are blocked while the lock is enabled. The notification Stop button still works while locked; it only stops the supervisor and shows or changes nothing else." to "⚠️ قبل ما تفعّله: لو نسيت السر وضيعت كود الاسترداد، والبصمة/الوجه أو رمز الهاتف مش قادرين يفتحوه، مفيش طريق رجوع إلا مسح بيانات التطبيق، وده بيضيّع الأسماء المحفوظة وتفاصيل الواي فاي وكوتات التطبيق. كود الاسترداد بيظهر مرة واحدة بس لما تحفظ؛ خزّنه بره الهاتف. لقطات الشاشة محجوبة والقفل مفعّل. زر إيقاف الإشعار لسه شغال والقفل مقفول؛ بيوقف المشرف بس ومش بيوري أو يغيّر حاجة تانية.",
        "⚠️ Blocking is requested in settings but the gate is not really armed right now, so do not rely on unregistered devices being blocked." to "⚠️ الحجب مطلوب في الإعدادات بس البوابة مش مسلّحة فعليًا دلوقتي، فما تعتمدش إن غير المسجلين محجوبين.",
        "⚠️ Both an app quota and an engine quota exist for this device. Both are shown and both can act; clear one if that was not intended." to "⚠️ فيه كوتا تطبيق وكوتا محرك للجهاز ده. الاتنين ظاهرين والاتنين يقدروا يتصرفوا؛ امسح واحدة لو ده مش مقصود.",
        "⚠️ Cannot check the supervisor (no root). Open the app." to "⚠️ مش قادرين نفحص المشرف (مفيش روت). افتح التطبيق.",
        "⚠️ Export blocked: it would contain private keys. See output." to "⚠️ التصدير اتحجب: كان هيحتوي مفاتيح خاصة. شوف الناتج.",
        "⚠️ Hotspot config read, but your unsaved typed values were kept. Save or clear them, then read again." to "⚠️ إعدادات الهوت سبوت اتقرت، بس قيمك المكتوبة غير المحفوظة فضلت. احفظها أو امسحها وبعدين اقرأ تاني.",
        "⚠️ Hotspot read partially; saved password kept" to "⚠️ الهوت سبوت اتقرأ جزئيًا؛ كلمة السر المحفوظة فضلت",
        "⚠️ Hotspot read, but the password could not be stored encrypted; the previous saved password was kept." to "⚠️ الهوت سبوت اتقرأ، بس كلمة السر ما اتخزنتش مشفرة؛ كلمة السر المحفوظة السابقة فضلت.",
        "⚠️ IPv6 blocking is not complete (v6=\$v), so IPv6 traffic may pass without registering. A guest's strict Private DNS is also cut while blocked." to "⚠️ حجب IPv6 مش كامل (v6=\$v)، فحركة IPv6 ممكن تعدي من غير تسجيل. Private DNS الصارم عند الضيف بيتقطع كمان أثناء الحجب.",
        "⚠️ IPv6 blocking is not complete (v6=\$v): IPv6 devices or traffic may get internet without registering, so blocking does not cover every path." to "⚠️ حجب IPv6 مش كامل (v6=\$v): أجهزة أو حركة IPv6 ممكن تاخد نت من غير تسجيل، فالحجب مش بيغطي كل الطرق.",
        "⚠️ Import applied, but the background service failed to start. See warnings." to "⚠️ الاستيراد اتطبق، بس خدمة الخلفية فشلت تبدأ. شوف التحذيرات.",
        "⚠️ Invalid measurement (\$v): the phone's own traffic or mismatched counters dominated the measurement, which proves neither success nor failure. Repeat with the phone idle and one client uploading." to "⚠️ قياس غير صالح (\$v): حركة الهاتف نفسه أو عدّادات مش متطابقة غلبت القياس، وده مش إثبات نجاح ولا فشل. عيد والهاتف هادي وعميل واحد بيرفع.",
        "⚠️ Leftover trial/portal cleanup after reboot failed. Open the app." to "⚠️ تنضيف بقايا التجربة/البورتال بعد إعادة التشغيل فشل. افتح التطبيق.",
        "⚠️ No hard failures, but \$v warning(s) (detail lines are not in this output)." to "⚠️ مفيش مشاكل قاطعة، بس فيه \$v تنبيه (سطور التفاصيل مش في الناتج ده).",
        "⚠️ No hard failures, but \$v warning(s): \$w. Things mostly work; these are known limits." to "⚠️ مفيش مشاكل قاطعة، بس فيه \$v تنبيه: \$w. الشغل ماشي غالبًا؛ دي حدود معروفة.",
        "⚠️ Partial export saved; some engine files were missing. See output." to "⚠️ تصدير جزئي اتحفظ؛ بعض ملفات المحرك ناقصة. شوف الناتج.",
        "⚠️ Partial: only part of the upload passes through control and the rest bypasses it, so the limit is not complete." to "⚠️ جزئية: جزء بس من الرفع بيعدي على التحكم والباقي بيهرب، فالحد مش كامل.",
        "⚠️ Password was not saved: the encrypted vault failed. Nothing was written in plaintext." to "⚠️ كلمة السر ما اتحفظتش: الخزنة المشفرة فشلت. مفيش حاجة اتكتبت بنص صريح.",
        "⚠️ Portal state: \$v, but actual blocking cannot be confirmed, so do not rely on internet being open or blocked." to "⚠️ حالة البورتال: \$v، بس الحجب الفعلي مش مؤكد، فما تعتمدش إن النت مفتوح أو محجوب.",
        "⚠️ Portal/upload safety check failed — open the app." to "⚠️ فحص أمان البورتال/الرفع فشل — افتح التطبيق.",
        "⚠️ Privacy lock settings were not saved." to "⚠️ إعدادات قفل الخصوصية ما اتحفظتش.",
        "⚠️ Privacy lock was not disabled." to "⚠️ قفل الخصوصية ما اتعطّلش.",
        "⚠️ Privacy lock was not saved." to "⚠️ قفل الخصوصية ما اتحفظش.",
        "⚠️ Recovery code was not regenerated." to "⚠️ كود الاسترداد ما اتجدّدش.",
        "⚠️ Restore failed and is still owed (phase=restore_failed). Press Stop or reopen this page to reconcile, and restart the hotspot if the details say so." to "⚠️ الاستعادة فشلت ولسه مطلوبة (phase=restore_failed). دوس إيقاف أو افتح الصفحة تاني للمصالحة، وأعد تشغيل الهوت سبوت لو التفاصيل قالت كده.",
        "⚠️ Restore is incomplete and state is kept for follow-up. Restart the hotspot if the details say so, then open this page again (status reconciles) or press Stop to retry. Do not start another trial until this is clean." to "⚠️ الاستعادة ناقصة والحالة محفوظة للمتابعة. أعد تشغيل الهوت سبوت لو التفاصيل قالت كده، وبعدين افتح الصفحة تاني (الحالة بتصالح) أو دوس إيقاف للمحاولة تاني. ما تبدأش تجربة جديدة لحد ما تنضف.",
        "⚠️ Stop failed — the supervisor may still be running. Open the app." to "⚠️ الإيقاف فشل — المشرف ممكن يفضل شغال. افتح التطبيق.",
        "⚠️ Stop was not verified; the supervisor may still be running. See output." to "⚠️ الإيقاف ما اتأكدش؛ المشرف ممكن يفضل شغال. شوف الناتج.",
        "⚠️ Supervisor is not running. Open the app to start it, or tap Stop to dismiss." to "⚠️ المشرف مش شغال. افتح التطبيق عشان تشغّله، أو دوس إيقاف للرفض.",
        "⚠️ Supervisor process is alive but its heartbeat is stale — it may be hung. Open the app." to "⚠️ عملية المشرف حية بس نبضتها قديمة — ممكن تكون معلقة. افتح التطبيق.",
        "⚠️ Supervisor stop was requested but stopping is not verified yet. Wait for the status probe; do not rely on the request alone." to "⚠️ إيقاف المشرف اتطلب بس الوقوف لسه مش متأكد. استنى فحص الحالة؛ ما تعتمدش على الطلب لوحده.",
        "⚠️ Supervisor stopped and verified, but clearing limits failed. See output." to "⚠️ المشرف وقف واتأكد، بس مسح الحدود فشل. شوف الناتج.",
        "⚠️ Supervisor verified running, but the background service failed to start. See warnings." to "⚠️ المشرف متأكد شغال، بس خدمة الخلفية فشلت تبدأ. شوف التحذيرات.",
        "⚠️ The auto-revert watchdog is dead (watchdog=dead). Opening the app, the supervisor and the background service reconcile an expired trial, but do not leave the trial unwatched." to "⚠️ مراقب الرجوع التلقائي ميت (watchdog=dead). فتح التطبيق والمشرف وخدمة الخلفية بيصالحوا تجربة منتهية، بس ما تسيبش التجربة من غير متابعة.",
        "⚠️ The fail-open watchdog is dead. Health checks from the supervisor, the background service and the app still try to open the gate if the server dies, but do not rely on one watcher." to "⚠️ مراقب الفتح الآمن ميت. فحوصات الصحة من المشرف وخدمة الخلفية والتطبيق لسه بتحاول تفتح البوابة لو الخادم وقع، بس ما تعتمدش على مراقب واحد.",
        "⚠️ The hotspot is on \$v but its last recorded error is \$w." to "⚠️ الهوت سبوت شغال على \$v بس آخر خطأ مسجل له \$w.",
        "⚠️ The page server process exists but is not answering the local check, so do not rely on the sign-in page opening for a guest." to "⚠️ عملية خادم الصفحة موجودة بس مش بترد على الفحص المحلي، فما تعتمدش إن صفحة التسجيل هتفتح لضيف.",
        "⚠️ The portal hit a problem and the gate is open (fail-open) with no actual blocking, so devices have normal internet now." to "⚠️ البورتال فيه مشكلة والبوابة مفتوحة (fail-open) من غير حجب فعلي، فالأجهزة داخلة نت عادي دلوقتي.",
        "⚠️ The portal is recorded armed but its rules are not complete or not actually blocking (rules=\$v, blocking=\$w), so do not rely on unregistered devices being blocked. The health check will repair it or open the gate." to "⚠️ البورتال مسجل مسلّح بس قواعده مش كاملة أو مش بتحجب فعليًا (rules=\$v، blocking=\$w)، فما تعتمدش إن غير المسجلين محجوبين. فحص الصحة هيصلحها أو يفتح البوابة.",
        "⚠️ The sign-in page server is not proven running and answering (server=\$v, probe=\$w)." to "⚠️ خادم صفحة التسجيل مش مثبت شغال وبيرد (server=\$v، probe=\$w).",
        "⚠️ The sign-in page server is off." to "⚠️ خادم صفحة التسجيل واقف.",
        "⚠️ There are \$v warning(s) in the limit state (details below)." to "⚠️ فيه \$v تنبيه في حالة الحدود (التفاصيل تحت).",
        "⚠️ There are \$v warning(s), no hard errors." to "⚠️ فيه \$v تنبيه، مفيش أخطاء قاطعة.",
        "⚠️ This quota throttle is higher than the current download limit, so firing would raise (widen) the limit, not lower it." to "⚠️ خنق الكوتا ده أعلى من حد التنزيل الحالي، فتشغيله هيرفع (يوسّع) الحد مش هيقلله.",
        "⚠️ Trial reconciliation reported a problem (\$v). Check the details before any new trial." to "⚠️ مصالحة التجربة قالت مشكلة (\$v). شوف التفاصيل قبل أي تجربة جديدة.",
        "⚠️ gate removal failed; guests may still be blocked" to "⚠️ إزالة البوابة فشلت؛ الضيوف ممكن يفضلوا محجوبين",
        "✅ Blocking is off and gate removal was verified before the setting was saved. Internet is open for unregistered devices and the registration page works by link and QR." to "✅ الحجب مقفول وإزالة البوابة اتأكدت قبل حفظ الإعداد. النت مفتوح لغير المسجلين وصفحة التسجيل بالرابط وQR.",
        "✅ Device registered. If the blocking gate is armed it is exempt from it; whether a sign-in page shows is its own system's decision." to "✅ الجهاز اتسجّل. لو بوابة الحجب مسلّحة فهو مستثنى؛ ظهور صفحة تسجيل قرار نظام جهازه.",
        "✅ Device unregistered. It counts as unregistered, and is blocked only if the blocking gate is really armed." to "✅ الجهاز اتشال من التسجيل. بيتحسب غير مسجل، وبيتحجب بس لو بوابة الحجب مسلّحة فعليًا.",
        "✅ Granted, engine installed — verified live" to "✅ ممنوح، المحرك مثبّت — متأكد حيًا",
        "✅ Hotspot config read live" to "✅ إعدادات الهوت سبوت اتقرت حيًا",
        "✅ One-device trial method saved: \$v. This is for the trial only; the full blocking gate always uses all-http-redirect whatever the trial method is." to "✅ طريقة تجربة الجهاز الواحد اتحفظت: \$v. دي للتجربة بس؛ بوابة الحجب الكاملة دايمًا all-http-redirect مهما كانت طريقة التجربة.",
        "✅ Probe reply style saved. It will be used by the next trial and gate; it is not proof the page will appear by itself." to "✅ أسلوب رد المسبار اتحفظ. هيتستخدم في التجربة والبوابة الجاية؛ مش إثبات إن الصفحة هتظهر لوحدها.",
        "✅ Proven on this phone: the counters saw the traffic and the speed stayed near the limit. This proves this trial only, not every network or device." to "✅ مثبتة على الهاتف ده: العدّادات شافت الحركة والسرعة فضلت قرب الحد. ده إثبات التجربة دي بس، مش كل شبكة أو جهاز.",
        "✅ Quota set with the period and throttle rate you chose. Download throttles when exhausted; upload is counted only. Device quotas are IPv4-only, and if a timer or block is running the quota firing may be deferred until it ends." to "✅ الكوتا اتضبطت بالفترة ومعدل الخنق اللي اخترتهم. التنزيل بيخنق عند النفاد؛ الرفع بيتحسب بس. كوتات الأجهزة IPv4 بس، ولو مؤقت أو حجب شغال تشغيل الكوتا ممكن يتأجل لحد ما ينتهي.",
        "✅ Reactivated: supervisor verified running; previous limits and settings will be reconciled on its first cycle." to "✅ أعيد التفعيل: المشرف متأكد شغال؛ الحدود والإعدادات السابقة هتتصالح في أول دورة.",
        "✅ Registered portal devices: \$v. These are exempt from the blocking gate if it is really armed; if the gate is open, everyone has internet anyway." to "✅ أجهزة البورتال المسجلة: \$v. دول مستثنيين من بوابة الحجب لو مسلّحة فعليًا؛ لو البوابة مفتوحة الكل داخل نت أصلًا.",
        "✅ Registration deleted, and if the gate is armed the device exemption was removed and verified. The device can retest from zero." to "✅ التسجيل اتحذف، ولو البوابة مسلّحة استثناء الجهاز اتشال واتأكد. الجهاز يقدر يعيد الاختبار من الصفر.",
        "✅ Stopped and verified" to "✅ وقف واتأكد",
        "✅ Supervisor stop is verified by a live probe: no supervisor process remains. Installed limits stay as they are until you change them, and the portal gate is taken down fail-open on stop." to "✅ إيقاف المشرف متأكد بفحص حي: مفيش عملية مشرف فاضلة. الحدود المركّبة تفضل زي ما هي لحد ما تغيّرها، وبوابة البورتال بتتقفل fail-open عند الإيقاف.",
        "✅ The hotspot is on and healthy on \$v." to "✅ الهوت سبوت شغال وسليم على \$v.",
        "✅ The phone is connected to the router (\$v) and the link is alive." to "✅ الهاتف متصل بالراوتر (\$v) والرابط حي.",
        "✅ The portal is off, its rule removal was verified, and the block switch is back to open. Every device gets normal internet with no sign-in page." to "✅ البورتال مقفول، إزالة قواعده اتأكدت، ومفتاح الحجب رجع مفتوح. كل جهاز بياخد نت عادي من غير صفحة تسجيل.",
        "✅ The portal setting is on and converged now: preview by link and QR with internet open, or the blocking gate if the block switch is on and the health check passed. The real state is in portal status above." to "✅ إعداد البورتال شغال واتقارب دلوقتي: معاينة بالرابط وQR والنت مفتوح، أو بوابة الحجب لو مفتاح الحجب شغال وفحص الصحة عدى. الحالة الحقيقية في حالة البورتال فوق.",
        "✅ The sign-in page server is running and answering a local check from this phone itself. A local check does not prove the guest device path works." to "✅ خادم صفحة التسجيل شغال وبيرد على فحص محلي من الهاتف نفسه. الفحص المحلي مش إثبات إن طريق جهاز الضيف شغال.",
        "✅ The supervisor is running, verified by a live process and a heartbeat \$vs old (acceptance window up to \$ws for the configured cycle, so an accepted heartbeat is not necessarily just written)." to "✅ المشرف شغال، متأكد بعملية حية ونبضة عمرها \$v ثانية (نافذة قبول لحد \$w ثانية للدورة المضبوطة، فالنبضة المقبولة مش لازم تكون لسه مكتوبة).",
        "✅ The supervisor is running, verified by a live process and a heartbeat \$vs old (acceptance window up to \$ws for the configured cycle, so an accepted heartbeat is not necessarily just written); it was already running." to "✅ المشرف شغال، متأكد بعملية حية ونبضة عمرها \$v ثانية (نافذة قبول لحد \$w ثانية للدورة المضبوطة، فالنبضة المقبولة مش لازم تكون لسه مكتوبة)؛ كان شغال أصلًا.",
        "✅ The supervisor is running, verified by a live process and a heartbeat." to "✅ المشرف شغال، متأكد بعملية حية ونبضة.",
        "✅ Trial stopped and its rule removal was verified. Internet is back to normal for the trial device." to "✅ التجربة وقفت وإزالة قواعدها اتأكدت. النت رجع عادي للجهاز التجريبي.",
        "✅ Trial stopped and restore is complete and verified by read-back (restore=complete), including the previous hardware-acceleration value." to "✅ التجربة وقفت والاستعادة كاملة ومتأكدة بالقراءة الراجعة (restore=complete)، بما فيها قيمة تسريع العتاد السابقة.",
        "✅ Wi-Fi details saved (password encrypted)" to "✅ تفاصيل الواي فاي اتحفظت (كلمة السر مشفرة)",
        "❌ Not proven: the counter or the speed says the limit is not holding on this phone with this method." to "❌ مش مثبتة: العدّاد أو السرعة بيقولوا إن الحد مش ماسك على الهاتف ده بالطريقة دي.",
        "❌ Portal rule removal could not be verified and unregistered devices may still be blocked. Internet is NOT confirmed open; check the details and run the health check or disable the portal again." to "❌ إزالة قواعد البورتال ما اتأكدتش وغير المسجلين ممكن يفضلوا محجوبين. النت مش مؤكد مفتوح؛ شوف التفاصيل وشغّل فحص الصحة أو عطّل البورتال تاني.",
        "❌ Portal rule removal failed and rules are still in the system, so unregistered devices may still be blocked. Internet is NOT confirmed open; run the health check again or disable the portal and verify." to "❌ إزالة قواعد البورتال فشلت ولسه فيه قواعد في النظام، فغير المسجلين ممكن يفضلوا محجوبين. النت مش مؤكد مفتوح؛ شغّل فحص الصحة تاني أو عطّل البورتال واتأكد.",
        "❌ Supervisor stop was not verified and it may still be running. The wanted-on state was left unchanged; check the details and do not rely on it being stopped." to "❌ إيقاف المشرف ما اتأكدش وممكن يفضل شغال. حالة التشغيل المطلوبة فضلت زي ما هي؛ شوف التفاصيل وما تعتمدش إنه وقف.",
        "❌ The check found \$v real problem(s) (detail lines are not in this output). Open the technical details or run the check again." to "❌ الفحص لقى \$v مشكلة حقيقية (سطور التفاصيل مش في الناتج ده). افتح التفاصيل التقنية أو شغّل الفحص تاني.",
        "❌ The check found \$v real problem(s): \$w. These need fixing; details below." to "❌ الفحص لقى \$v مشكلة حقيقية: \$w. دول محتاجين إصلاح؛ التفاصيل تحت.",
        "❌ The portal is degraded and still really blocking. This is not a successful fail-open; the health check or disabling the portal must remove the rules and verify it." to "❌ البورتال متدهور ولسه بيحجب فعليًا. ده مش fail-open ناجح؛ فحص الصحة أو تعطيل البورتال لازم يشيل القواعد ويتأكد.",
        "❌ The portal is down but blocking rules are still really present, so unregistered devices may stay cut off." to "❌ البورتال واقف بس قواعد الحجب لسه موجودة فعليًا، فغير المسجلين ممكن يفضلوا مقطوعين.",
        "❌ The portal is in preview but blocking rules are still really there; that leftover must be removed and verified before internet can be called open." to "❌ البورتال في المعاينة بس قواعد الحجب لسه موجودة فعليًا؛ البقايا دي لازم تتشال وتتأكد قبل ما النت يتقال مفتوح.",
        "❌ The portal is off in settings but blocking rules are still really there. Internet is not open for unregistered devices until removal is verified." to "❌ البورتال مقفول في الإعدادات بس قواعد الحجب لسه موجودة فعليًا. النت مش مفتوح لغير المسجلين لحد ما الإزالة تتأكد.",
        "❌ The trial failed, and everything it changed was put back and verified by read-back." to "❌ التجربة فشلت، وكل اللي غيرته رجع واتأكد بالقراءة الراجعة.",
        "❌ The trial was refused before any change, and nothing was changed." to "❌ التجربة اترفضت قبل أي تغيير، ومفيش حاجة اتغيرت.",
        "❌ The trial was refused or failed. The changed/restore line in the details says what changed and what was put back; do not assume nothing changed without reading it." to "❌ التجربة اترفضت أو فشلت. سطر changed/restore في التفاصيل بيقول اتغير إيه ورجع إيه؛ ما تعتمدش إن مفيش حاجة اتغيرت من غير ما تقراه.",
        "❌ There are \$v error line(s) in view. If something is not working, look here first." to "❌ فيه \$v سطر خطأ ظاهر. لو حاجة مش شغالة، شوف هنا الأول.",
        "📱 Devices connected to the hotspot right now: \$v." to "📱 الأجهزة المتصلة بالهوت سبوت دلوقتي: \$v.",
        "📱 Devices known to the engine: \$v." to "📱 الأجهزة المعروفة للمحرك: \$v.",
        "📱 Devices registered in the portal: \$v." to "📱 الأجهزة المسجلة في البورتال: \$v.",
        "📱 Per-device download limits: \$v." to "📱 حدود تنزيل كل جهاز: \$v.",
        "📱 Per-device upload limits: \$v." to "📱 حدود رفع كل جهاز: \$v.",
        "📱 Usage is split across \$v device(s) today (details below)." to "📱 الاستخدام متقسم على \$v جهاز النهاردة (التفاصيل تحت).",
        "🔎 This is a read-only probe of the upload layers on this phone; no settings were changed. Documented-only methods stay read-only." to "🔎 ده فحص قراءة بس لطبقات الرفع على الهاتف ده؛ مفيش إعدادات اتغيرت. الطرق الموثقة بس بتفضل قراءة فقط.",
        "🔒 The blocking gate armed after the page-server health check: unregistered devices have no internet until they register, and registered devices are exempt. The page appearing by itself is the guest system's decision and is not guaranteed; the registration QR is always the fallback. The gate always uses all-http-redirect. If the server dies, the health check and watchdog try to remove the gate and verify it (fail-open), and a failed removal is reported instead of being called open." to "🔒 بوابة الحجب اتسلّحت بعد فحص صحة خادم الصفحة: غير المسجلين مالهمش نت لحد ما يسجّلوا، والمسجلين مستثنيين. ظهور الصفحة لوحده قرار نظام الضيف ومش مضمون؛ QR التسجيل دايمًا البديل. البوابة دايمًا all-http-redirect. لو الخادم وقع، فحص الصحة والمراقب بيحاولوا يشيلوا البوابة ويتأكدوا (fail-open)، وفشل الإزالة بيتقال بدل ما يتقال مفتوح.",
        "🔒 The blocking gate is really armed (rules present and blocking): unregistered devices have no internet until they register, and registered devices are exempt. Whether the sign-in page appears by itself is the guest system's decision and is not guaranteed; if it does not, scan the registration QR. The gate always uses all-http-redirect; the saved method is for the one-device trial only." to "🔒 بوابة الحجب مسلّحة فعليًا (القواعد موجودة وبتحجب): غير المسجلين مالهمش نت لحد ما يسجّلوا، والمسجلين مستثنيين. ظهور صفحة التسجيل لوحده قرار نظام الضيف ومش مضمون؛ لو ما ظهرتش امسح QR التسجيل. البوابة دايمًا all-http-redirect؛ الطريقة المحفوظة لتجربة الجهاز الواحد بس.",
        "🧪 A one-device interception trial is running now (method \$v). Its expiry and cleanup run through the health check and watchdog, and a failed removal is reported explicitly." to "🧪 فيه تجربة اعتراض جهاز واحد شغالة دلوقتي (طريقة \$v). انتهاؤها وتنضيفها بيتنفذوا بفحص الصحة والمراقب، وفشل الإزالة بيتقال صراحة.",
        "🧪 Method 1 trial started for \$v with the auto-revert watchdog verified alive; opening the app or the supervisor also reconciles an expired trial. Upload from one client with the phone idle, then read the counters: success is proof_verdict=proven only (95-110% pass-through and speed near the limit), never a percentage alone. The limit is global and the phone's own traffic shares it." to "🧪 تجربة الطريقة ١ بدأت لمدة \$v ومراقب الرجوع التلقائي متأكد حي؛ فتح التطبيق أو المشرف بيصالح تجربة منتهية كمان. ارفع من عميل واحد والهاتف هادي وبعدين اقرأ العدّادات: النجاح proof_verdict=proven بس (مرور ٩٥-١١٠٪ وسرعة قرب الحد)، عمره نسبة لوحدها. الحد عام وحركة الهاتف نفسه بتشاركه.",
        "🧪 Method 1 trial started with the auto-revert watchdog verified alive; opening the app or the supervisor also reconciles an expired trial. Upload from one client with the phone idle, then read the counters: success is proof_verdict=proven only (95-110% pass-through and speed near the limit), never a percentage alone. The limit is global and the phone's own traffic shares it." to "🧪 تجربة الطريقة ١ بدأت ومراقب الرجوع التلقائي متأكد حي؛ فتح التطبيق أو المشرف بيصالح تجربة منتهية كمان. ارفع من عميل واحد والهاتف هادي وبعدين اقرأ العدّادات: النجاح proof_verdict=proven بس (مرور ٩٥-١١٠٪ وسرعة قرب الحد)، عمره نسبة لوحدها. الحد عام وحركة الهاتف نفسه بتشاركه.",
        "🧪 Method 2 trial started for \$v with the auto-revert watchdog verified alive. On some phones clients may lose internet during this trial until it stops or the hotspot restarts. Proof comes from the per-device police counters and proof_verdict, not method 1 pass-through. Restore re-adds every deleted tethering filter and verifies each, or says a hotspot restart is needed." to "🧪 تجربة الطريقة ٢ بدأت لمدة \$v ومراقب الرجوع التلقائي متأكد حي. على بعض الهواتف العملاء ممكن يفقدوا النت أثناء التجربة لحد ما تقف أو الهوت سبوت يعاد تشغيله. الإثبات من عدّادات police لكل جهاز وproof_verdict، مش مرور الطريقة ١. الاستعادة بترجع كل فلتر tethering اتحذف وبتتأكد من كل واحد، أو بتقول لازم إعادة تشغيل هوت سبوت.",
        "🧪 Method 2 trial started with the auto-revert watchdog verified alive. On some phones clients may lose internet during this trial until it stops or the hotspot restarts. Proof comes from the per-device police counters and proof_verdict, not method 1 pass-through. Restore re-adds every deleted tethering filter and verifies each, or says a hotspot restart is needed." to "🧪 تجربة الطريقة ٢ بدأت ومراقب الرجوع التلقائي متأكد حي. على بعض الهواتف العملاء ممكن يفقدوا النت أثناء التجربة لحد ما تقف أو الهوت سبوت يعاد تشغيله. الإثبات من عدّادات police لكل جهاز وproof_verdict، مش مرور الطريقة ١. الاستعادة بترجع كل فلتر tethering اتحذف وبتتأكد من كل واحد، أو بتقول لازم إعادة تشغيل هوت سبوت.",
        "🧪 Saved trial interception method: \$v." to "🧪 طريقة اعتراض التجربة المحفوظة: \$v.",
        "🧪 The trial is running on one device (\$v) with method \$w, \$x left. Expiry runs through the health check, watchdog and supervisor; if cleanup fails it is reported explicitly, never claimed cleaned." to "🧪 التجربة شغالة على جهاز واحد (\$v) بطريقة \$w، فاضل \$x. الانتهاء بيتنفذ بفحص الصحة والمراقب والمشرف؛ لو التنضيف فشل بيتقال صراحة، عمره ما يتقال اتنضف.",
        "🧪 The trial is running on one device (\$v) with method \$w. Expiry runs through the health check, watchdog and supervisor; if cleanup fails it is reported explicitly, never claimed cleaned." to "🧪 التجربة شغالة على جهاز واحد (\$v) بطريقة \$w. الانتهاء بيتنفذ بفحص الصحة والمراقب والمشرف؛ لو التنضيف فشل بيتقال صراحة، عمره ما يتقال اتنضف.",
        "🧪 Trial started on the chosen device for two minutes. Reconnect that device without opening any link manually, wait a minute, then check the trial report. Expiry runs through the health check and watchdog, and failed cleanup is reported explicitly." to "🧪 التجربة بدأت على الجهاز المختار لدقيقتين. أعد توصيل الجهاز ده من غير ما تفتح أي رابط يدوي، استنى دقيقة، وبعدين شوف تقرير التجربة. الانتهاء بيتنفذ بفحص الصحة والمراقب، وفشل التنضيف بيتقال صراحة.",
        "Bandwidth" to "عرض النطاق",
        "Traffic" to "حركة المرور",
        "The shell engine ships inside the APK and is installed by root to /data/adb/scgkeg-app/engine with its own state directory. The app is a frontend over the existing engine scripts; shaping logic is unchanged from the module. The app presents nine independent pages matching the module's information architecture." to "محرك الشِلّ مرفق داخل ملف APK، والروت بيثبّته في /data/adb/scgkeg-app/engine بمجلد حالة خاص بيه. التطبيق واجهة لسكريبتات المحرك الحالية؛ منطق تشكيل السرعة ما اتغيرش عن الموديول. التطبيق بيعرض تسع صفحات مستقلة مطابقة لبنية المعلومات بتاعة الموديول.",
        "Nothing to copy" to "لا حاجة للنسخ",
    )
}
