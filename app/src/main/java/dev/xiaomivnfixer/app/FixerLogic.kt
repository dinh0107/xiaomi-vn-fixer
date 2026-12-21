package dev.xiaomivnfixer.app

object FixerLogic {
    private val PACKAGE_REGEX = Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+$")
    private val PAIRING_CODE_REGEX = Regex("^\\d{6}$")
    const val EXIT_MARKER = "__RC:"

    val ALLOWED_APP_LOCALES: Set<String> = setOf("vi-VN,en-GB,en-US", "vi-VN,en-US", "vi-VN", "en-US", "empty")
    val ALLOWED_SYSTEM_LOCALES: Set<String> = setOf("vi-VN,en-GB,en-US", "en-US,vi-VN", "vi-VN,en-US", "vi-VN", "en-US")

    // Verified on HyperOS 4: packageinstaller lacks vi and falls back cleanly under en-US;
    // other Xiaomi apps either ship native `vi` (Gallery/Notes/Clock/Weather/etc.) or fall back via `en-GB,en-US`.
    val EN_ONLY_FALLBACK_PACKAGES: Set<String> = setOf("com.miui.packageinstaller")

    private val CHINA_VENDOR_PREFIXES: List<String> = listOf(
        "com.miui.",
        "com.xiaomi.",
        "com.lbe.",
        "com.mfashiongallery.",
        "com.milink.",
        "com.bsp.",
        "miui.",
        "com.sohu.inputmethod.",
        "com.baidu.input",
        "com.iflytek.inputmethod."
    )

    // Safe-to-disable China-only apps that contain ONLY Chinese strings/feeds (never bootloop packages, 100% reversible).
    val SAFE_CHINA_ONLY_PACKAGES: List<String> = listOf(
        "com.miui.personalassistant",
        "com.miui.newhome",
        "com.miui.voiceassist",
        "com.xiaomi.aiasst.service",
        "com.miui.contentextension",
        "com.mfashiongallery.emag",
        "com.miui.yellowpage",
        "com.miui.systemAdSolution",
        "com.miui.analytics",
        "com.miui.hybrid",
        "com.miui.hybrid.accessory",
        "com.xiaomi.gamecenter"
    )

    // Chinese preinstalled IMEs — only hidden if Gboard is installed so the phone never loses its keyboard.
    val CHINA_IME_PACKAGES: List<String> = listOf(
        "com.sohu.inputmethod.sogou.xiaomi",
        "com.baidu.input_mi",
        "com.iflytek.inputmethod.miui"
    )

    // Non-critical Xiaomi UI apps safe to force-stop after locale switch so English takes effect immediately.
    val SAFE_RESTART_UI_PACKAGES: List<String> = listOf(
        "com.miui.packageinstaller",
        "com.android.settings",
        "com.miui.securitycenter",
        "com.miui.gallery",
        "com.android.fileexplorer",
        "com.miui.notes",
        "com.android.mms",
        "com.android.contacts",
        "com.android.deskclock",
        "com.android.calendar",
        "com.miui.calculator",
        "com.miui.weather2",
        "com.android.thememanager",
        "com.android.updater"
    )

    val FCM_PACKAGES: List<String> = listOf(
        "com.google.android.gms",
        "com.google.android.gsf",
        "com.google.android.ims",
        "com.android.vending"
    )

    val GOOGLE_LOCALE_PACKAGES: Set<String> = setOf(
        "com.android.vending",
        "com.android.chrome",
        "com.google.android.gms",
        "com.google.android.gm",
        "com.google.android.apps.maps",
        "com.google.android.youtube",
        "com.google.android.apps.photos",
        "com.google.android.apps.docs",
        "com.google.android.inputmethod.latin",
        "com.google.android.calendar",
        "com.google.android.keep",
        "com.google.android.contacts",
        "com.google.android.dialer",
        "com.google.android.apps.wellbeing",
        "com.google.android.permissioncontroller",
        "com.android.permissioncontroller"
    )

    // China-ROM Xiaomi system apps lack vi-VN and default to Chinese (values/) under vi-VN; pin them to en-US.
    val MIUI_ENGLISH_FALLBACK_PACKAGES: Set<String> = setOf(
        "com.miui.packageinstaller",
        "com.miui.securitycenter",
        "com.lbe.security.miui",
        "com.miui.permcenter",
        "com.android.settings",
        "com.miui.home",
        "com.miui.gallery",
        "com.android.fileexplorer",
        "com.android.mms",
        "com.android.contacts",
        "com.android.incallui",
        "com.miui.notes",
        "com.android.deskclock",
        "com.android.calendar",
        "com.miui.calculator",
        "com.miui.weather2",
        "com.android.camera",
        "com.miui.powerkeeper",
        "com.miui.cleanmaster",
        "com.miui.screenrecorder",
        "com.android.thememanager",
        "com.android.updater"
    )

    val PRIORITY_APPS: Set<String> = setOf(
        "com.zing.zalo",
        "com.facebook.orca",
        "com.facebook.katana",
        "org.telegram.messenger",
        "com.whatsapp",
        "com.viber.voip",
        "com.instagram.android",
        "com.ss.android.ugc.trill",
        "com.discord",
        "jp.naver.line.android",
        "com.microsoft.teams",
        "com.Slack",
        "com.google.android.gm",
        "com.microsoft.office.outlook",
        "com.google.android.calendar",
        "com.google.android.apps.meetings",
        "us.zoom.videomeetings",
        "com.shopee.vn",
        "com.lazada.android",
        "com.grabtaxi.passenger",
        "vn.be.app",
        "vn.xanhsm.customer",
        "com.vnid",
        "com.VCB",
        "vn.com.techcombank.bb.app",
        "com.mbmobile",
        "com.vnpay.bidv",
        "com.vietinbank.ipay",
        "com.vnpay.vpbankonline",
        "mobile.acb.com.vn",
        "com.tpb.mb.gprsandroid",
        "com.mservice.momotransfer",
        "vn.com.vng.zalopay",
        "com.htetz.zyper"
    )

    val STANDARD_ALLOW_OPS: List<String> = listOf(
        "RUN_IN_BACKGROUND",
        "RUN_ANY_IN_BACKGROUND",
        "WAKE_LOCK",
        "START_FOREGROUND"
    )

    // Xiaomi MIUI/HyperOS vendor ops: 10008 = OP_AUTO_START, 10021 = OP_BACKGROUND_START_ACTIVITY.
    val MIUI_ALLOW_OPS: List<String> = listOf("10008", "10021")

    // Safe PowerKeeper appops restriction to stop HyperOS from wiping MILLET/GMS whitelists (never disable/uninstall powerkeeper).
    val POWERKEEPER_RESTRICT_OPS: List<String> = listOf(
        "WRITE_SETTINGS",
        "GET_USAGE_STATS",
        "RUN_IN_BACKGROUND"
    )

    fun isValidPackage(pkg: String): Boolean =
        pkg.length in 3..255 && PACKAGE_REGEX.matches(pkg)

    fun isValidAppLocale(tag: String): Boolean = tag in ALLOWED_APP_LOCALES

    fun isValidSystemLocales(tags: String): Boolean = tags in ALLOWED_SYSTEM_LOCALES

    fun isValidPairingCode(code: String): Boolean = PAIRING_CODE_REGEX.matches(code.trim())

    fun isValidPort(port: Int): Boolean = port in 1..65535

    /**
     * Accepts either a 6-digit pairing code (using [discoveredPort]) or "port code" / "port:code".
     */
    fun parsePairingReply(input: String, discoveredPort: Int): Pair<Int, String>? {
        val tokens = input.trim().split(Regex("[\\s:\\-,/]+")).filter { it.isNotEmpty() }
        if (tokens.size == 1 && isValidPairingCode(tokens[0]) && isValidPort(discoveredPort)) {
            return discoveredPort to tokens[0]
        }
        if (tokens.size == 2) {
            val p1 = tokens[0].toIntOrNull()
            val p2 = tokens[1].toIntOrNull()
            if (p1 != null && isValidPort(p1) && isValidPairingCode(tokens[1])) {
                return p1 to tokens[1]
            }
            if (p2 != null && isValidPort(p2) && isValidPairingCode(tokens[0])) {
                return p2 to tokens[0]
            }
        }
        return null
    }

    fun parseShellOutput(raw: String): Pair<Int, String> {
        val lines = raw.replace("\r\n", "\n").trimEnd('\n').split('\n')
        val last = lines.lastOrNull()?.trim().orEmpty()
        if (last.startsWith(EXIT_MARKER)) {
            val code = last.removePrefix(EXIT_MARKER).trim().toIntOrNull() ?: 0
            val body = lines.dropLast(1).joinToString("\n").trim()
            return code to body
        }
        return 0 to raw.trim()
    }

    fun isSecurityDenial(output: String): Boolean {
        val lower = output.lowercase()
        return "securityexception" in lower ||
            "permission denial" in lower ||
            "write_secure_settings" in lower ||
            "write_settings" in lower
    }

    fun parsePackageList(output: String): Set<String> =
        output.lineSequence()
            .map { it.trim() }
            .filter { it.startsWith("package:") }
            .map { it.removePrefix("package:").trim() }
            .filter { isValidPackage(it) }
            .toCollection(LinkedHashSet())

    fun parseDeviceIdleWhitelist(output: String): Set<String> {
        val result = LinkedHashSet<String>()
        output.lineSequence().forEach { raw ->
            val line = raw.trim()
            if (line.isEmpty()) return@forEach
            val parts = line.split(',')
            val candidate = if (parts.size >= 2) parts[1].trim() else line
            if (isValidPackage(candidate)) {
                result.add(candidate)
            }
        }
        return result
    }

    fun parseKeyValues(output: String): Map<String, String> {
        val map = LinkedHashMap<String, String>()
        output.lineSequence().forEach { raw ->
            val line = raw.trim()
            val idx = line.indexOf('=')
            if (idx > 0) {
                map[line.substring(0, idx).trim()] = line.substring(idx + 1).trim()
            }
        }
        return map
    }

    fun resolveTargets(allInstalled: Set<String>): Pair<List<String>, List<String>> {
        val fcm = FCM_PACKAGES.filter { it in allInstalled }
        val apps = PRIORITY_APPS.filter { it in allInstalled && it !in fcm }
        return fcm to apps
    }

    /**
     * Splits EVERY installed package into:
     * - `first` (`vi-VN,en-GB,en-US`): all user/Google/Xiaomi apps so any app with `values-vi` (including
     *   HyperOS Gallery, Notes, Clock, Weather, File Manager, Contacts, Permissions) shows Vietnamese while
     *   apps without `values-vi` fall back to `en-GB`/`en-US` instead of Chinese.
     * - `second` (`en-US`): packageinstaller pinned strictly to English.
     */
    fun classifyLocaleTargets(
        allInstalled: Set<String>,
        userInstalled: Set<String>
    ): Pair<List<String>, List<String>> {
        val viChainTargets = LinkedHashSet<String>()
        val enOnlyTargets = LinkedHashSet<String>()
        for (pkg in allInstalled) {
            if (!isValidPackage(pkg)) continue
            if (pkg in EN_ONLY_FALLBACK_PACKAGES && pkg !in userInstalled) {
                enOnlyTargets.add(pkg)
            } else {
                viChainTargets.add(pkg)
            }
        }
        return viChainTargets.sorted() to enOnlyTargets.sorted()
    }

    fun resolveSafeChinaBloat(allInstalled: Set<String>): List<String> {
        val out = SAFE_CHINA_ONLY_PACKAGES.filter { it in allInstalled }.toMutableList()
        val hasVnKeyboard = "com.google.android.inputmethod.latin" in allInstalled ||
            "com.vng.inputmethod.labankey" in allInstalled
        if (hasVnKeyboard) {
            out.addAll(CHINA_IME_PACKAGES.filter { it in allInstalled })
        }
        return out
    }

    fun buildBatchPackageStateCommand(packages: List<String>, enable: Boolean): String {
        val safePkgs = packages.filter { isValidPackage(it) }
        require(safePkgs.isNotEmpty()) { "Empty package batch" }
        val list = safePkgs.joinToString(" ")
        val op = if (enable) "pm enable" else "pm disable-user --user 0"
        return "ok=0; for p in $list; do $op \$p >/dev/null 2>&1 && ok=\$((ok+1)); done; echo BATCH_OK=\$ok"
    }

    fun buildBatchLocaleCommand(packages: List<String>, localeTag: String): String {
        require(isValidAppLocale(localeTag)) { "Invalid locale tag" }
        val safePkgs = packages.filter { isValidPackage(it) }
        require(safePkgs.isNotEmpty()) { "Empty package batch" }
        val list = safePkgs.joinToString(" ")
        return "ok=0; for p in $list; do cmd locale set-app-locales \$p --locales $localeTag >/dev/null 2>&1 && ok=\$((ok+1)); done; echo BATCH_OK=\$ok"
    }

    fun buildBatchKeepAliveCommand(packages: List<String>, allow: Boolean, includeMiuiOps: Boolean): String {
        val safePkgs = packages.filter { isValidPackage(it) }
        require(safePkgs.isNotEmpty()) { "Empty package batch" }
        val list = safePkgs.joinToString(" ")
        val wlSign = if (allow) "+" else "-"
        val opMode = if (allow) "allow" else "default"
        val revokeMode = if (allow) "ignore" else "default"
        val opsPart = STANDARD_ALLOW_OPS.joinToString("; ") { op ->
            "cmd appops set \$p $op $opMode >/dev/null 2>&1"
        }
        val bucketPart = if (allow) "am set-standby-bucket \$p active >/dev/null 2>&1; " else ""
        val miuiPart = if (allow && includeMiuiOps) {
            MIUI_ALLOW_OPS.joinToString("; ") { op -> "cmd appops set \$p $op allow >/dev/null 2>&1" } + "; "
        } else ""
        return "ok=0; for p in $list; do dumpsys deviceidle whitelist $wlSign\$p >/dev/null 2>&1 && ok=\$((ok+1)); " +
            "$bucketPart$opsPart; cmd appops set \$p AUTO_REVOKE_PERMISSIONS_IF_UNUSED $revokeMode >/dev/null 2>&1; " +
            "${miuiPart}done; echo BATCH_OK=\$ok"
    }

    fun parseBatchOkCount(output: String): Int =
        parseKeyValues(output)["BATCH_OK"]?.toIntOrNull() ?: 0

    fun normalizeBaseUrl(raw: String): String? {
        val trimmed = raw.trim().trimEnd('/')
        if (!trimmed.startsWith("http://") && !trimmed.startsWith("https://")) return null
        if (trimmed.length <= 8 || trimmed.any { it.isWhitespace() }) return null
        return trimmed
    }

    fun resolveApkUrl(baseUrl: String, apkPath: String): String {
        val clean = apkPath.trim()
        if (clean.startsWith("http://") || clean.startsWith("https://")) return clean
        val normalizedBase = baseUrl.trimEnd('/')
        val path = if (clean.startsWith("/")) clean else "/$clean"
        return "$normalizedBase$path"
    }

    fun parseMilletList(raw: String): LinkedHashSet<String> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.equals("null", ignoreCase = true)) return LinkedHashSet()
        return trimmed.split(',')
            .map { it.trim() }
            .filter { isValidPackage(it) }
            .toCollection(LinkedHashSet())
    }

    fun mergeMilletList(
        existingRaw: String,
        add: Iterable<String> = emptyList(),
        remove: Iterable<String> = emptyList()
    ): String {
        val set = parseMilletList(existingRaw)
        for (pkg in add) {
            if (isValidPackage(pkg)) set.add(pkg)
        }
        for (pkg in remove) {
            set.remove(pkg)
        }
        return set.joinToString(",")
    }
}
