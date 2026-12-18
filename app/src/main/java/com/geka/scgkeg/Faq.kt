package com.geka.scgkeg

/**
 * Frequently asked questions shown in About. Every topic exists in
 * every supported language and is displayed in the current display
 * language. English and Egyptian Arabic live here; the other ten
 * languages live in Faq<Lang>.kt files keyed by topic id.
 */
object Faq {

    data class Topic(
        val id: String,
        val titleEn: String, val bodyEn: String,
        val titleAr: String, val bodyAr: String
    )

    val TOPICS: List<Topic> = listOf(
        Topic("dashboard",
            "Dashboard: what is it and how do I use it?",
            "The Dashboard is the home screen. It shows grouped warnings and notices at the top, root and Shizuku state, hotspot, gateway, portal and supervisor state, and the main Start, Stop and Refresh controls. Tap any notice to jump to the control responsible for it; the control flashes for 5 seconds. On opening, root, Shizuku and supervisor show a checking state until live probes finish; cached success is never shown as truth.",
            "الداشبورد: إيه دي وأشغّلها إزاي؟",
            "الداشبورد هي الشاشة الرئيسية. فوقها التحذيرات والتنبيهات مجمعة، وبعدها حالة الروت وShizuku والهوت سبوت والبوابة والبورتال والمشرف، وأزرار البدء والإيقاف والتحديث الأساسية. دوس أي تنبيه عشان تروح للكنترول المسؤول عنه؛ الكنترول هيومض 5 ثواني. عند الفتح الروت وShizuku والمشرف بيظهروا حالة فحص لحد ما الفحوص الحية تخلص؛ النجاح المحفوظ مش بيظهر كحقيقة."),
        Topic("devices",
            "Devices: names, limits, blocking and copying data",
            "Devices lists every recorded hotspot client, bound by MAC address. Expand a device to name it, copy each information line or all its information together, apply download or upload limits, set a daily quota, or block and unblock it. A saved name appears wherever that device is mentioned. Empty-field exceptions are explicit: a quota needs both amounts, throttle, custom days and monthly cycle day cannot be empty, and duration without a rate fails by name. App quotas are anchored windows, IPv4-only, and timer/block deferral is shown in the Apply summary.",
            "الأجهزة: الأسماء والحدود والحظر ونسخ البيانات",
            "قائمة الأجهزة بتعرض كل جهاز مسجل على الهوت سبوت ومربوط بعنوان MAC. وسّع أي جهاز عشان تسميه، أو تنسخ كل سطر معلومة لوحده أو كل معلوماته متجمعة، أو تطبق حد تنزيل أو رفع، أو تضبط كوتا يومية، أو تحظره وتفك حظره. الاسم المحفوظ بيظهر في أي مكان الجهاز مذكور فيه. استثناءات الحقول الفاضية صريحة: الكوتا محتاجة المبلغين، والخنق والأيام المخصصة ويوم الدورة الشهرية ماينفعش فاضيين، والمدة من غير سرعة بتفشل بالاسم. كوتا التطبيق نوافذ مربوطة بيوم الضبط وIPv4 بس، وتأجيل التايمر/الحظر بيظهر في ملخص التطبيق."),
        Topic("limits",
            "Limits: global rates, timers and quotas",
            "Limits controls the global download and upload rates, timed global limits, active timers, quotas and device capabilities. Enter a rate such as 2M or 512k and tap Apply; Clear removes it. Per-device limits are set from the Devices page and take precedence for that device. Quota amounts are shown exactly, never rounded down to zero; clearing a global quota also clears its fields so the next Apply-all cannot resurrect it. A counting-only rate is labelled as counting, not as a real user limit.",
            "الحدود: السرعات العامة والتايمرات والكوتا",
            "صفحة الحدود بتتحكم في سرعة التنزيل والرفع العامة، والحدود العامة المؤقتة، والتايمرات الشغالة، والكوتا، وقدرات الجهاز. اكتب سرعة زي 2M أو 512k ودوس تطبيق؛ ومسح بيشيلها. حدود كل جهاز بتتضبط من صفحة الأجهزة وبتتقدم للجهاز ده. مبالغ الكوتا بتظهر بالظبط ومش بتتقرب لصفر؛ ومسح الكوتا العامة بيمسح حقولها كمان عشان تطبيق الكل اللي بعده ما يرجعهاش. سرعة العد بس بتتسمى عد، مش حد حقيقي للمستخدم."),
        Topic("portal",
            "Portal: registration, forcing methods and the internet switch",
            "The Portal page serves the registration page by link and QR in preview, with internet open for unregistered devices by default. Switchable forcing methods (all-http-redirect recommended, plus seven diagnostic methods and a 200/302 probe-reply choice) make the guest phone signals say captive portal; no server can force its sign-in window. Prove it first with the one-device two-minute trial: success is the sign-in notice appearing by itself plus counters moving. Only then consider the Blocked until registered switch; it is health-checked and fail-open, so if the page server dies the rules are removed and internet opens. Registered devices are exempt and get a clean probe reply. The full Blocked gate always uses all-http-redirect; the saved method is only for the one-device trial. Intercepting is claimed only when state=armed, rules=present and blocking=yes; removal=failed is never shown as open, IPv6 and strict Private DNS warnings are shown, and the local probe does not prove the guest path.",
            "البورتال: التسجيل وطرق الإجبار ومفتاح النت",
            "صفحة البورتال بتقدم صفحة التسجيل بالرابط وQR في المعاينة، والنت مفتوح لغير المسجلين افتراضيًا. طرق الإجبار القابلة للتبديل (all-http-redirect الموصى بيها، وسبع طرق تشخيصية، واختيار رد مسبار ٢٠٠/٣٠٢) بتخلي إشارات موبايل الضيف تقول بوابة أسيرة؛ ومفيش خادم يقدر يجبر نافذة تسجيل الدخول. اثبتها الأول بتجربة جهاز واحد دقيقتين: النجاح إن إشعار تسجيل الدخول يظهر لوحده والعدّادات تتحرك. بعدها بس فكّر في مفتاح القطع عن غير المسجلين؛ هو متفحص صحيًا وfail-open، فلو خادم الصفحة وقع القواعد بتتشال والنت يتفتح. المسجلين مستثنيين وبياخدوا رد مسبار نظيف. بوابة القطع الكاملة دايمًا all-http-redirect؛ والطريقة المحفوظة لتجربة الجهاز الواحد بس. الاعتراض بيتقال بس لما state=armed وrules=present وblocking=yes؛ وremoval=failed عمرها ما تظهر مفتوح، وتحذيرات IPv6 وPrivate DNS الصارم بتظهر، والمسبار المحلي مش بيثبت طريق الضيف."),
        Topic("diagnose",
            "Diagnose: doctor, analytics, logs and database",
            "Diagnose runs the engine doctor, portal diagnosis, Shizuku monitor read, diagnostics export, analytics history, usage, engine log and database backup or repair. Start with Run doctor when something looks wrong; its plain meaning appears under the code and current warnings are grouped at the top of the page.",
            "التشخيص: الدكتور والتحليلات والسجلات وقاعدة البيانات",
            "صفحة التشخيص بتشغّل دكتور المحرك، وتشخيص البورتال، وقراءة مراقبة Shizuku، وتصدير التشخيص، وسجل التحليلات، والاستخدام، وسجل المحرك، ونسخ قاعدة البيانات أو إصلاحها. ابدأ بتشغيل الدكتور لو حاجة شكلها غلط؛ معناه البسيط بيظهر تحت الكود والتحذيرات الحالية مجمعة فوق الصفحة."),
        Topic("about",
            "About: language, links, settings and this FAQ",
            "About holds the language picker, Telegram and GitHub links, auto-reactivation choices, export and import, the full permissions list, live-update settings, engine settings, version information and this FAQ. Expand a section to change its settings; choices are saved immediately.",
            "حول: اللغة والروابط والإعدادات والأسئلة الشائعة",
            "صفحة حول فيها اختيار اللغة، وروابط تيليجرام وGitHub، وخيارات إعادة التفعيل التلقائي، والتصدير والاستيراد، وقائمة الصلاحيات الكاملة، وإعدادات التحديث اللايف، وإعدادات المحرك، ومعلومات الإصدار، والأسئلة الشائعة دي. وسّع أي قسم عشان تغير إعداداته؛ الاختيارات بتتحفظ فورًا."),
        Topic("privileges",
            "Root and Shizuku: which one do I need?",
            "Root gives full control because shaping needs CAP_NET_ADMIN. Shizuku depends on its real uid: uid 2000 is monitor-only and cannot limit hotspot clients, while uid 0 has root power and engine commands can run through it. The chips show the measured state, and granted permissions are restored automatically when you reopen the app. Privilege chips start in a checking state and only show granted after the live measured uid and engine install are verified.",
            "الروت وShizuku: محتاج أنهي واحد؟",
            "الروت بيدي تحكم كامل لأن تشكيل السرعة محتاج CAP_NET_ADMIN. قوة Shizuku حسب الـ uid الحقيقي: uid 2000 للمراقبة بس ومش بيقدر يحدد أجهزة الهوت سبوت، وuid 0 بصلاحيات روت وأوامر المحرك تقدر تمشي عن طريقه. الشرائح بتعرض الحالة المقاسة، والصلاحيات الممنوحة بتترجع تلقائيًا لما تفتح التطبيق تاني. شرائح الصلاحيات بتبدأ بحالة فحص ومش بتوري ممنوح إلا بعد التحقق الحي من uid المقاس وتثبيت المحرك."),
        Topic("supervisor",
            "Supervisor, Stop and background work",
            "The supervisor watches the hotspot and devices and reapplies saved limits automatically. Start supervisor only reports success after the process and heartbeat are verified. Stop can stop only the supervisor or also clear limits. While it runs, a foreground notification shows its state with a Stop action; allow notifications and battery exemption so Android does not put it to sleep. Stop is verified by a live probe; if clearing limits fails that failure is shown separately, stopping takes the portal gate down fail-open, and heartbeat age with its acceptance window is stated.",
            "المشرف والإيقاف والعمل في الخلفية",
            "المشرف بيتابع الهوت سبوت والأجهزة وبيععيد تطبيق الحدود المحفوظة تلقائيًا. بدء المشرف مش بيقول نجاح إلا بعد التحقق من العملية والنبضة. الإيقاف يقدر يوقف المشرف بس أو يمسح الحدود كمان. وهو شغال بيظهر إشعار ثابت بحالته وزر إيقاف؛ اسمح بالإشعارات واستثناء البطارية عشان أندرويد ما ينيمهوش. الإيقاف بيتحقق بفحص حي؛ ولو مسح الحدود فشل بيظهر لوحده، والإيقاف بينزل بوابة البورتال fail-open، وعمر النبضة ونافذة قبولها بيتقالوا."),
        Topic("reactivation",
            "Auto-reactivation after reboot or hotspot restart",
            "In About you choose whether the app reactivates automatically after the phone reboots and after the hotspot restarts, or stays manual. You also choose restoring previous limits and settings or starting fresh with limits cleared. Reactivation only happens if the supervisor was wanted on, and root and engine are checked first. Restored limits are reconciled on the first supervisor cycle, not instantly; starting fresh also clears app quotas, and a manual stop wins over a queued reactivation.",
            "إعادة التفعيل التلقائي بعد إعادة التشغيل أو رجوع الهوت سبوت",
            "في حول بتختار التطبيق يعيد التفعيل تلقائيًا بعد إعادة تشغيل الموبايل وبعد رجوع الهوت سبوت ولا يفضل يدوي. وبتختار كمان استعادة الحدود والإعدادات السابقة أو بداية جديدة والحدود ممسوحة. إعادة التفعيل بتحصل بس لو المشرف كان مطلوب تشغيله، والروت والمحرك بيتم فحصهم الأول. الحدود المستعادة بتتظبط في أول دورة مشرف مش فورًا؛ والبداية الجديدة بتمسح كوتا التطبيق كمان، والإيقاف اليدوي بيكسب على إعادة تفعيل مستنية."),
        Topic("backup",
            "Export and import: moving saved data to another phone",
            "Export saves device names, device records, per-device and global limits, quotas, portal registrations, engine settings and app settings including language into one JSON file. Import shows a preview first and, after confirmation, replaces current saved data with the file data. The file contains MAC addresses and device names, so keep it private. Export and import include app quotas; a partial export is labelled and warned before saving, Wi-Fi SSID/password and the lock secret/recovery code are never exported, and import preview shows app-quota count and partial warnings.",
            "التصدير والاستيراد: نقل البيانات المحفوظة لموبايل تاني",
            "التصدير بيحفظ أسماء الأجهزة وسجلاتها وحدود كل جهاز والحدود العامة والكوتا وتسجيلات البورتال وإعدادات المحرك وإعدادات التطبيق بما فيها اللغة في ملف JSON واحد. الاستيراد بيعرض معاينة الأول، وبعد التأكيد بيستبدل البيانات المحفوظة الحالية ببيانات الملف. الملف فيه عناوين MAC وأسماء أجهزة، فخليه خاص. التصدير والاستيراد بيشملوا كوتا التطبيق؛ والتصدير الجزئي بيتلقب ويتحذر قبل الحفظ، وSSID/كلمة سر Wi-Fi وسر القفل/كود الاسترداد مش بيتصدروا أبدًا، ومعاينة الاستيراد بتوري عدد كوتا التطبيق وتحذيرات الجزئي."),
        Topic("naming-copy",
            "Naming a device and copying its information",
            "Open Devices, expand the device, type a name and tap Save name. The name then appears in device lists and summaries. In the expanded details, the copy button beside each line copies that value alone, Copy all device information copies the whole formatted record, and the page button copies every recorded device together.",
            "تسمية جهاز ونسخ معلوماته",
            "افتح الأجهزة ووسّع الجهاز واكتب اسم ودوس حفظ الاسم. الاسم هيظهر بعدها في قوائم الأجهزة والملخصات. في التفاصيل الموسعة، زر النسخ جنب كل سطر بينسخ القيمة دي لوحدها، ونسخ كل معلومات الجهاز بينسخ السجل كله منسق، وزر الصفحة بينسخ كل الأجهزة المسجلة متجمعة."),
        Topic("languages-warnings",
            "Languages, live updates and the warnings center",
            "English is the default language. About contains a picker with 12 languages, each shown with its own spelling and flag; your choice is saved and the whole interface, summaries and FAQ follow it. Information updates live while the app is open. Warnings are grouped at the top of each page and generally on the Dashboard; tap one to jump to and flash its control.",
            "اللغات والتحديث اللايف ومركز التحذيرات",
            "الإنجليزية هي اللغة الافتراضية. في حول قائمة اختيار فيها 12 لغة، وكل لغة مكتوبة باسمها الأصلي وجنبها علمها؛ اختيارك بيتحفظ والواجهة كلها والملخصات والأسئلة الشائعة بتمشي عليه. المعلومات بتتحدث لايف وانت فاتح التطبيق. التحذيرات مجمعة فوق كل صفحة وبشكل عام في الداشبورد؛ دوس أي تحذير عشان تروح لكنتروله ويومض."),
        Topic("plain-code",
            "Plain summaries and technical code: how to read them",
            "Raw engine output stays available under Technical details because it is the exact evidence. Directly below the code lines, a simple-language meaning explains that reading without repeating the grouped notices at the top. If interpretation is not possible, the app says so plainly instead of inventing a result.",
            "الملخصات البسيطة والكود التقني: أقراهم إزاي؟",
            "الناتج الخام من المحرك بيفضل موجود تحت التفاصيل التقنية لأنه الدليل الدقيق. وتحت سطور الكود مباشرة فيه معنى بلغة بسيطة بيشرح القراءة دي من غير تكرار التنبيهات المجمعة فوق. لو التفسير مش ممكن، التطبيق بيقول كده بصراحة بدل ما يخترع نتيجة."),
        Topic("honest-limits",
            "Honest limits: portal interception, upload offload and the lock",
            "Automatic portal sign-in is not proven until the one-device trial shows it on your phone; blocking stays off by default and the QR codes work either way. Upload limits can be bypassed by hardware acceleration and BPF tethering offload; the upload-method trials measure which fix your phone honours instead of claiming success. The privacy lock protects opening the app only, not the root engine files. A failed portal removal is never called open, device quotas count IPv4 only, and forgetting the lock secret plus losing the recovery code can leave clearing app data as the only way back.",
            "حدود صريحة: اعتراض البورتال وتفريغ الرفع والقفل",
            "ظهور تسجيل دخول البورتال تلقائيًا مش مثبت لحد ما تجربة الجهاز الواحد توريه على موبايلك؛ القطع مطفي افتراضيًا وQR شغال في الحالتين. حدود الرفع ممكن تتجاوز بتسريع العتاد وتفريغ BPF؛ تجارب طرق الرفع بتقيس أنهي إصلاح موبايلك بيحترمه بدل ادعاء النجاح. قفل الخصوصية بيحمي فتح التطبيق بس، مش ملفات محرك الروت. فشل إزالة البورتال عمره ما يتسمى مفتوح، وكوتا الأجهزة IPv4 بس، ونسيان سر القفل وضياع كود الاسترداد ممكن يخلي مسح بيانات التطبيق الطريق الوحيد للرجوع."),
        Topic("upload-methods",
            "Upload limit methods: trials, counters and proof",
            "In About, Upload limit methods trials tries one fix at a time for five minutes with automatic revert. Method 1 turns tethering hardware acceleration off and shapes upload on the upstream interface (global only). Method 2 turns BPF tethering offload off so per-device limits apply. Methods 3 (own eBPF) and 4 (own access point) are documented only with probes, for safety. It worked only if the shaper counter sees at least 95% of the upload and the client speed falls to the limit; lower percentages are shown honestly. Stop restores the previous settings. Success is only proof_verdict=proven (95–110% with enough data and speed near the limit); over 100% or too little data is never success, method 2 is judged by per-device police counters, clients may lose internet during a trial, and restore must read restore=complete or the app says hotspot restart may be needed.",
            "طرق حد الرفع: تجارب وعدّادات وإثبات",
            "في حول، تجارب طرق حد الرفع بتجرّب إصلاح واحد كل مرة لخمس دقائق مع رجوع تلقائي. الطريقة ١ بتطفي تسريع عتاد التوصيل وبتشكّل الرفع على واجهة المنبع (عام بس). الطريقة ٢ بتطفي تفريغ BPF عشان حدود كل جهاز تنطبق. الطريقتين ٣ (eBPF خاص) و٤ (نقطة وصول خاصة) موثقتين بس مع فحوص، للأمان. نجحت بس لو عدّاد المُشكِّل شاف ٩٥٪ على الأقل من الرفع وسرعة العميل نزلت للحد؛ النسب الأقل بتتعرض بصراحة. الإيقاف بيستعيد الإعدادات السابقة. النجاح بس proof_verdict=proven (٩٥–١١٠٪ ببيانات كفاية وسرعة قريبة للحد)؛ فوق ١٠٠٪ أو بيانات قليلة عمره نجاح، والطريقة ٢ بتتحكم بعدّادات police لكل جهاز، والعملاء ممكن يفقدوا النت أثناء التجربة، والاستعادة لازم تقرأ restore=complete وإلا التطبيق يقول ممكن إعادة تشغيل الهوت سبوت لازمة."),
        Topic("guest-qr",
            "Guest QR codes: join Wi-Fi, then registration",
            "The Portal page shows two QR codes side by side because one QR carries one thing only. The first joins the Wi-Fi (anyone scanning it learns the password, so show it only to trusted guests; the password is never in export files). After joining, the phone captive check should show registration if interception works; otherwise the guest scans the second QR, which opens the registration page over the hotspot with no internet needed. Copy buttons copy the SSID, password and link. Opening Portal auto-reads the hotspot config when root allows and labels staleness; security and hidden-SSID choices are part of the QR, a partial read never overwrites the saved password, the password is stored encrypted in Android Keystore, copying marks the clipboard sensitive with 60-second auto-clear, and unsaved typed values are marked.",
            "QR للضيوف: انضمام Wi-Fi ثم التسجيل",
            "صفحة البورتال بتعرض QRين جنب بعض لأن QR الواحد بيحمل حاجة واحدة بس. الأول بينضم للـ Wi-Fi (أي حد يمسحه هيعرف كلمة السر، فوريه لضيوف موثوقين بس؛ وكلمة السر مش في ملفات التصدير أبدًا). بعد الانضمام، فحص البوابة الأسيرة المفروض يوري التسجيل لو الاعتراض شغال؛ وإلا الضيف يمسح QR التاني اللي بيفتح صفحة التسجيل عبر الهوت سبوت من غير نت. أزرار النسخ بتنسخ الاسم وكلمة السر والرابط. فتح البورتال بيقرأ إعداد الهوت سبوت تلقائيًا لو الروت يسمح وبيسمي القدم؛ والأمان وSSID المخفي جزء من QR، والقراءة الجزئية عمرها ما تكتب فوق كلمة السر المحفوظة، وكلمة السر بتتحفظ مشفرة بـ Android Keystore، والنسخ بيعلّم الحافظة حساسة ويمسحها بعد ٦٠ ثانية، والقيم المكتوبة غير المحفوظة بتتعلّم."),
        Topic("privacy-lock",
            "Privacy lock: PIN, password, fingerprint and face",
            "The optional privacy lock in About protects opening the app with a PIN or password and, where the phone supports it, fingerprint or face with device-credential fallback. It is off by default; you choose the method and lock timing (immediately, on background, or after a timeout). Changing or disabling it needs your current authentication first. The secret is stored only as a salted hash, wrapped by Android Keystore where feasible, and never in export files. It does not encrypt the root engine files. Fingerprint/face here is weak biometric; if phone-code access is allowed, anyone knowing the phone unlock code can open SCGKEG and change or disable the lock. A recovery code is shown once when the secret is set, can be regenerated or used if forgotten, keystore-loss states are named, screenshots are blocked while the lock is enabled, and notification Stop still works while locked but only stops the supervisor.",
            "قفل الخصوصية: PIN وكلمة سر وبصمة ووجه",
            "قفل الخصوصية الاختياري في حول بيحمي فتح التطبيق بـ PIN أو كلمة سر، وحيث الموبايل يدعم بالبصمة أو الوجه مع بديل بيانات اعتماد الجهاز. مطفي افتراضيًا؛ إنت بتختار الطريقة وتوقيت القفل (فورًا، عند الخلفية، أو بعد مهلة). تغييره أو تعطيله محتاج مصادقتك الحالية الأول. السر بيتحفظ كبصمة مملّحة بس، ملفوفة بـ Android Keystore حيث ممكن، ومش في ملفات التصدير أبدًا. هو مش بيشفّر ملفات محرك الروت. البصمة/الوجه هنا بيومتري ضعيف؛ ولو كود الموبايل مسموح، أي حد عارف كود فتح الموبايل يقدر يفتح SCGKEG ويغير القفل أو يعطله. كود الاسترداد بيظهر مرة عند ضبط السر، ويقدر يتجدد أو يشتغل لو نسيت، وحالات ضياع Keystore بتتسمى، والسكرين شوت محظور والقفل شغال، وإيقاف الإشعار شغال وانت مقفول بس بيوقف المشرف بس.")
    )

    private fun pair(topic: Topic, lang: String): Pair<String, String>? =
        when (lang) {
            "es" -> FaqEs.MAP[topic.id]
            "it" -> FaqIt.MAP[topic.id]
            "fr" -> FaqFr.MAP[topic.id]
            "de" -> FaqDe.MAP[topic.id]
            "nl" -> FaqNl.MAP[topic.id]
            "ru" -> FaqRu.MAP[topic.id]
            "zh" -> FaqZh.MAP[topic.id]
            "ja" -> FaqJa.MAP[topic.id]
            "ko" -> FaqKo.MAP[topic.id]
            "fa" -> FaqFa.MAP[topic.id]
            else -> null
        }

    fun title(topic: Topic, lang: String): String = when (lang) {
        "ar-EG" -> topic.titleAr
        "en" -> topic.titleEn
        else -> pair(topic, lang)?.first ?: topic.titleEn
    }

    fun body(topic: Topic, lang: String): String = when (lang) {
        "ar-EG" -> topic.bodyAr
        "en" -> topic.bodyEn
        else -> pair(topic, lang)?.second ?: topic.bodyEn
    }
}
