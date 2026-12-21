package dev.xiaomivnfixer.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class FixerLogicTest {
    @Test
    fun packageValidationBlocksInjection() {
        assertTrue(FixerLogic.isValidPackage("com.zing.zalo"))
        assertTrue(FixerLogic.isValidPackage("vn.com.techcombank.bb.app"))
        assertFalse(FixerLogic.isValidPackage("com.zing.zalo; rm -rf /"))
        assertFalse(FixerLogic.isValidPackage("bad"))
        assertFalse(FixerLogic.isValidPackage("com.a/b"))
    }

    @Test
    fun localeAndPairingValidation() {
        assertTrue(FixerLogic.isValidSystemLocales("vi-VN,en-US"))
        assertTrue(FixerLogic.isValidAppLocale("vi-VN"))
        assertTrue(FixerLogic.isValidAppLocale("empty"))
        assertFalse(FixerLogic.isValidAppLocale("vi-VN; id"))

        assertTrue(FixerLogic.isValidPairingCode("123456"))
        assertFalse(FixerLogic.isValidPairingCode("12345"))
        assertFalse(FixerLogic.isValidPairingCode("12ab56"))
        assertTrue(FixerLogic.isValidPort(41235))
        assertFalse(FixerLogic.isValidPort(0))
        assertFalse(FixerLogic.isValidPort(70000))

        assertEquals(41235 to "654321", FixerLogic.parsePairingReply("654321", 41235))
        assertEquals(41235 to "654321", FixerLogic.parsePairingReply("41235 654321", -1))
        assertEquals(41235 to "654321", FixerLogic.parsePairingReply("41235:654321", -1))
        assertEquals(41235 to "654321", FixerLogic.parsePairingReply("654321 41235", -1))
        assertEquals(null, FixerLogic.parsePairingReply("654321", -1))
        assertEquals(null, FixerLogic.parsePairingReply("abc", 41235))
    }

    @Test
    fun shellOutputParserExtractsExitCodeAndSecurityErrors() {
        val (code0, body0) = FixerLogic.parseShellOutput("vi-VN,en-US\r\n__RC:0\r\n")
        assertEquals(0, code0)
        assertEquals("vi-VN,en-US", body0)

        val (code1, body1) = FixerLogic.parseShellOutput("SecurityException: Permission denial\n__RC:255\n")
        assertEquals(255, code1)
        assertTrue(FixerLogic.isSecurityDenial(body1))

        assertTrue(FixerLogic.hasCompleteExitSentinel("__RC:0\n"))
        assertTrue(FixerLogic.hasCompleteExitSentinel("ok\r\n\r\n__RC:0\r\n"))
        assertTrue(FixerLogic.hasCompleteExitSentinel("err\n__RC:255\n"))
        assertFalse(FixerLogic.hasCompleteExitSentinel("ok\n__RC:"))
        assertFalse(FixerLogic.hasCompleteExitSentinel("ok\n__RC:0"))
        assertFalse(FixerLogic.hasCompleteExitSentinel("inline__RC:0\n"))
        assertFalse(FixerLogic.hasCompleteExitSentinel(""))
    }

    @Test
    fun parsersExtractPackagesWhitelistAndKeyValues() {
        val pkgs = FixerLogic.parsePackageList("package:com.zing.zalo\r\npackage:com.google.android.gms\r\npackage:invalid\n")
        assertEquals(setOf("com.zing.zalo", "com.google.android.gms"), pkgs)

        val wl = FixerLogic.parseDeviceIdleWhitelist("system,com.google.android.gms,10001\nuser,com.zing.zalo,10234\n")
        assertEquals(setOf("com.google.android.gms", "com.zing.zalo"), wl)

        val kv = FixerLogic.parseKeyValues("model=Xiaomi 14\nlocales=vi-VN,en-US\nfreezer=disabled\n")
        assertEquals("Xiaomi 14", kv["model"])
        assertEquals("vi-VN,en-US", kv["locales"])
        assertEquals("disabled", kv["freezer"])
    }

    @Test
    fun resolveTargetsSeparatesFcmAndPriorityWithoutDuplicates() {
        val installed = setOf(
            "com.google.android.gms",
            "com.google.android.gsf",
            "com.zing.zalo",
            "com.facebook.orca",
            "com.miui.powerkeeper"
        )
        val (fcm, apps) = FixerLogic.resolveTargets(installed)
        assertEquals(listOf("com.google.android.gms", "com.google.android.gsf"), fcm)
        assertEquals(listOf("com.zing.zalo", "com.facebook.orca"), apps)
        assertFalse("com.miui.powerkeeper" in apps)
    }

    @Test
    fun batchCommandsFilterInvalidPackagesAndParseCount() {
        val locCmd = FixerLogic.buildBatchLocaleCommand(listOf("com.zing.zalo", "bad;cmd", "com.facebook.orca"), "vi-VN")
        assertTrue("com.zing.zalo com.facebook.orca" in locCmd)
        assertFalse("bad;cmd" in locCmd)

        val kaCmd = FixerLogic.buildBatchKeepAliveCommand(listOf("com.zing.zalo"), allow = true, includeMiuiOps = false)
        assertTrue("dumpsys deviceidle whitelist +\$p" in kaCmd)
        assertTrue("AUTO_REVOKE_PERMISSIONS_IF_UNUSED ignore" in kaCmd)
        assertFalse("10008" in kaCmd)

        assertEquals(17, FixerLogic.parseBatchOkCount("some log\nBATCH_OK=17\n"))
    }

    @Test
    fun updateUrlNormalizationAndResolution() {
        assertEquals("http://192.168.1.93:8765", FixerLogic.normalizeBaseUrl(" http://192.168.1.93:8765/ "))
        assertEquals(null, FixerLogic.normalizeBaseUrl("ftp://192.168.1.93"))
        assertEquals(null, FixerLogic.normalizeBaseUrl("192.168.1.93:8765"))
        assertEquals(
            "http://192.168.1.93:8765/XiaomiVNFixer.apk",
            FixerLogic.resolveApkUrl("http://192.168.1.93:8765/", "/XiaomiVNFixer.apk")
        )
        assertEquals(
            "https://example.com/a.apk",
            FixerLogic.resolveApkUrl("http://192.168.1.93:8765", "https://example.com/a.apk")
        )
        assertEquals(
            listOf("http://192.168.1.93:8765", "http://192.168.1.8:8765", "http://192.168.1.25:8765"),
            AppUpdater.buildCandidateUrls(
                configuredUrl = "http://192.168.1.93:8765/",
                defaultUrl = "http://192.168.1.8:8765",
                discoveredUrl = "http://192.168.1.25:8765"
            )
        )
        assertEquals(
            listOf("http://192.168.1.8:8765"),
            AppUpdater.buildCandidateUrls("bad-url", "http://192.168.1.8:8765", "http://192.168.1.8:8765/")
        )

        val silentCmd = LocalAdbManager.buildSilentInstallCommand(
            "/storage/emulated/0/Download/XiaomiVNUpdate/XiaomiVNFixer_update.apk",
            "dev.xiaomivnfixer.app"
        )
        assertTrue(silentCmd != null && "setsid sh -c '" in silentCmd)
        assertTrue(silentCmd != null && "-i dev.xiaomivnfixer.app" in silentCmd)
        assertTrue(silentCmd != null && "am start -n dev.xiaomivnfixer.app/.MainActivity" in silentCmd)
        assertEquals(null, LocalAdbManager.buildSilentInstallCommand("/sdcard/a;rm -rf /", "dev.xiaomivnfixer.app"))
    }

    @Test
    fun milletListParsesMergesAndRemovesSafely() {
        assertTrue(FixerLogic.parseMilletList("null").isEmpty())
        assertTrue(FixerLogic.parseMilletList("  ").isEmpty())

        val merged = FixerLogic.mergeMilletList(
            existingRaw = "com.tencent.mm, bad;pkg, com.zing.zalo",
            add = listOf("com.google.android.gms", "com.zing.zalo", "org.telegram.messenger"),
            remove = listOf("com.zing.zalo")
        )
        assertEquals("com.tencent.mm,com.google.android.gms,org.telegram.messenger", merged)
    }

    @Test
    fun miuiEnglishFallbackContainsPackageInstallerAndDoesNotOverlapGoogleVi() {
        assertTrue("com.miui.packageinstaller" in FixerLogic.MIUI_ENGLISH_FALLBACK_PACKAGES)
        assertTrue("com.android.settings" in FixerLogic.MIUI_ENGLISH_FALLBACK_PACKAGES)
        assertTrue((FixerLogic.GOOGLE_LOCALE_PACKAGES intersect FixerLogic.MIUI_ENGLISH_FALLBACK_PACKAGES).isEmpty())

        val all = setOf(
            "com.zing.zalo",
            "com.vnid",
            "com.google.android.apps.photos",
            "com.android.vending",
            "com.miui.packageinstaller",
            "com.miui.cloudservice",
            "com.xiaomi.account",
            "com.android.systemui",
            "com.miui.personalassistant",
            "com.sohu.inputmethod.sogou.xiaomi"
        )
        val user = setOf("com.zing.zalo", "com.vnid", "com.sohu.inputmethod.sogou.xiaomi")
        val (viChain, enOnly) = FixerLogic.classifyLocaleTargets(all, user)
        assertEquals(listOf("com.miui.packageinstaller"), enOnly)
        assertTrue("com.zing.zalo" in viChain)
        assertTrue("com.vnid" in viChain)
        assertTrue("com.android.vending" in viChain)
        assertTrue("com.miui.cloudservice" in viChain)
        assertTrue("com.android.systemui" in viChain)
        assertTrue(FixerLogic.isValidAppLocale("vi-VN,en-GB,en-US"))
        assertTrue(FixerLogic.isValidSystemLocales("vi-VN,en-GB,en-US"))

        // China IMEs are only included in safe bloat when Gboard or Laban Key is present.
        assertEquals(listOf("com.miui.personalassistant"), FixerLogic.resolveSafeChinaBloat(all))
        assertEquals(
            listOf("com.miui.personalassistant", "com.sohu.inputmethod.sogou.xiaomi"),
            FixerLogic.resolveSafeChinaBloat(all + "com.vng.inputmethod.labankey")
        )
        assertFalse("com.miui.powerkeeper" in FixerLogic.SAFE_CHINA_ONLY_PACKAGES)
        assertFalse("com.miui.packageinstaller" in FixerLogic.SAFE_CHINA_ONLY_PACKAGES)
        assertFalse("com.miui.securitycenter" in FixerLogic.SAFE_CHINA_ONLY_PACKAGES)
    }

    @Test
    fun themeCatalogSanitizesLocalMtzNamesAndFormatsSizes() {
        assertEquals("Snow_Viet.mtz", ThemeCatalog.sanitizeMtzFileName("Snow_Viet.mtz"))
        assertEquals("My_Theme.mtz", ThemeCatalog.sanitizeMtzFileName("/download/My:Theme"))
        assertEquals("HyperOS.mtz", ThemeCatalog.sanitizeMtzFileName("HyperOS.mtz"))
        assertEquals("512 B", ThemeCatalog.formatSize(512L))
        assertEquals("31 KB", ThemeCatalog.formatSize(31 * 1024L))
        assertEquals("2.5 MB", ThemeCatalog.formatSize((2.5 * 1024 * 1024).toLong()))
    }

    @Test
    fun generalizedNotificationCloudPickerAndImeLogic() {
        // Exact token merge keeps OEM tokens and does not collide gm vs gms.
        val mergedAlarm = FixerLogic.mergeCommaTokens(
            existingRaw = "com.android.providers.calendar, myapplication, com.google.android.gms",
            add = listOf("com.google.android.gm", "com.zing.zalo", "bad;cmd"),
            remove = listOf("com.zing.zalo")
        )
        assertEquals("com.android.providers.calendar,myapplication,com.google.android.gms,com.google.android.gm", mergedAlarm)

        // Cloud Media Provider merge keeps Mi Gallery (when installed) + adds Google Photos.
        val mergedCloud = FixerLogic.mergeCloudProviders(
            existingRaw = "com.miui.gallery",
            installedPackages = setOf("com.miui.gallery", "com.google.android.apps.photos")
        )
        assertEquals("com.miui.gallery,com.google.android.apps.photos", mergedCloud)
        assertTrue(FixerLogic.isGooglePhotosCloudAllowed(mergedCloud))
        assertFalse(FixerLogic.isGooglePhotosCloudAllowed("com.miui.gallery"))

        // Non-Xiaomi / AOSP phone without Mi Gallery still unlocks Google Photos cleanly.
        val aospCloud = FixerLogic.mergeCloudProviders(
            existingRaw = "null",
            installedPackages = setOf("com.google.android.apps.photos")
        )
        assertEquals("com.google.android.apps.photos", aospCloud)

        // Extra user-protected apps are preserved while China bloat is excluded.
        val installed = setOf(
            "com.google.android.gms",
            "com.zing.zalo",
            "itelecom.vn.myitel",
            "com.miui.newhome"
        )
        val (fcm, apps) = FixerLogic.resolveTargets(installed, extraProtected = setOf("itelecom.vn.myitel", "com.miui.newhome"))
        assertEquals(listOf("com.google.android.gms"), fcm)
        assertEquals(listOf("com.zing.zalo", "itelecom.vn.myitel"), apps)

        // Batch keep-alive includes closed-app wake ops (unstop, app_hibernation, USE_FULL_SCREEN_INTENT) and all 4 MIUI ops.
        val kaCmd = FixerLogic.buildBatchKeepAliveCommand(listOf("com.zing.zalo"), allow = true, includeMiuiOps = true)
        assertTrue("SCHEDULE_EXACT_ALARM allow" in kaCmd)
        assertTrue("USE_FULL_SCREEN_INTENT allow" in kaCmd)
        assertTrue("cmd package unstop --user 0 \$p" in kaCmd)
        assertTrue("cmd app_hibernation set-state \$p false" in kaCmd)
        assertTrue("10008 allow" in kaCmd)
        assertTrue("10020 allow" in kaCmd)
        assertTrue("10021 allow" in kaCmd)
        assertTrue("10053 allow" in kaCmd)
        assertTrue("RUN_ANY_IN_BACKGROUND" in FixerLogic.POWERKEEPER_RESTRICT_OPS)

        // Vietnamese keyboard detection supports Gboard, Laban Key, and SwiftKey without treating them as Chinese IMEs.
        assertTrue(FixerLogic.isChinaIme("com.sohu.inputmethod.sogou.xiaomi/.SogouIME"))
        assertFalse(FixerLogic.isChinaIme("com.vng.inputmethod.labankey/.LatinIME"))
        assertEquals(
            "com.vng.inputmethod.labankey",
            FixerLogic.pickPreferredVietnameseIme(setOf("com.vng.inputmethod.labankey"))?.first
        )
        assertEquals(
            listOf("com.sohu.inputmethod.sogou.xiaomi"),
            FixerLogic.resolveSafeChinaBloat(setOf("com.sohu.inputmethod.sogou.xiaomi", "com.touchtype.swiftkey"))
        )
    }
}
