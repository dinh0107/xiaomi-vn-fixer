package dev.xiaomivnfixer.app

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Create
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Done
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.List
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Phone
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.launch
import java.io.File

private data class AppEntry(
    val packageName: String,
    val label: String,
    val inDozeWhitelist: Boolean,
    val inMilletList: Boolean,
    val isPriority: Boolean
) {
    val isNotifyProtected: Boolean
        get() = inDozeWhitelist && inMilletList
}

class MainActivity : ComponentActivity() {
    private val resumeTick = mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            XiaomiFixerTheme {
                FixerScreen(resumeTick = resumeTick.intValue)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        resumeTick.intValue += 1
    }

    override fun onDestroy() {
        if (isFinishing) {
            PairingService.stop(this)
        }
        super.onDestroy()
    }
}

@Composable
private fun FixerScreen(resumeTick: Int) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val adbState by LocalAdbManager.state.collectAsState()
    val dark = isSystemInDarkTheme()

    val greenText = if (dark) HyperColors.GreenDark else HyperColors.Green
    val amberText = if (dark) HyperColors.AmberDark else HyperColors.Amber
    val redText = if (dark) HyperColors.RedDark else HyperColors.Red
    val isConnected = adbState is AdbState.Connected
    val devOptionsEnabled = remember(resumeTick, adbState) { isDeveloperOptionsEnabled(context) }

    var selectedTab by remember { mutableIntStateOf(0) } // 0 = Việt hóa, 1 = Thông báo, 2 = Theme VN
    var statusMap by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var dozeSet by remember { mutableStateOf<Set<String>>(emptySet()) }
    var milletSet by remember { mutableStateOf<Set<String>>(emptySet()) }
    var apps by remember { mutableStateOf<List<AppEntry>>(emptyList()) }
    var query by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    var progressValue by remember { mutableStateOf<Float?>(null) }
    var progressLabel by remember { mutableStateOf<String?>(null) }
    var localeLog by remember { mutableStateOf<String?>(null) }
    var notifyLog by remember { mutableStateOf<String?>(null) }
    var connectionLog by remember { mutableStateOf<String?>(null) }

    var themeLog by remember { mutableStateOf<String?>(null) }
    var themeRefreshTick by remember { mutableIntStateOf(0) }
    val localThemes = remember(themeRefreshTick) { ThemeCatalog.listLocalThemes(context) }

    val mtzPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val imported = ThemeCatalog.importMtzUri(context, uri)
        if (imported == null) {
            themeLog = if (ThemeCatalog.openMtzUri(context, uri)) {
                "Đang mở file .mtz bằng ứng dụng hỗ trợ."
            } else {
                "Không đọc được file .mtz đã chọn."
            }
            return@rememberLauncherForActivityResult
        }
        themeRefreshTick++
        themeLog = "Đã thêm '${imported.displayName}' vào danh sách. Bấm 'Áp dụng' để nạp."
    }

    var confirmAction by remember { mutableStateOf<String?>(null) }
    var showManualPair by remember { mutableStateOf(false) }
    var manualPort by remember { mutableStateOf("") }
    var manualCode by remember { mutableStateOf("") }
    var manualConnectPort by remember { mutableStateOf("") }
    val localIpsText = remember(showManualPair, adbState) {
        LocalAdbManager.getLocalIpv4Addresses().joinToString(", ")
    }

    var updateUrl by remember { mutableStateOf(AppUpdater.getServerUrl(context)) }
    var autoUpdateEnabled by remember { mutableStateOf(AppUpdater.isAutoUpdateEnabled(context)) }
    var autoAttemptedCode by remember { mutableIntStateOf(0) }
    var updateInfo by remember { mutableStateOf<UpdateInfo?>(null) }
    var updateStatus by remember { mutableStateOf<String?>(null) }
    var lastAutoCheckMs by remember { mutableStateOf(0L) }
    var downloadProgress by remember { mutableStateOf<Float?>(null) }
    var pendingInstallFile by remember { mutableStateOf<File?>(null) }
    var showUpdateDialog by remember { mutableStateOf(false) }

    fun performUpdate(info: UpdateInfo, allowUiFallback: Boolean) {
        if (downloadProgress != null) return
        scope.launch {
            val cached = pendingInstallFile?.takeIf { it.exists() }
            val apkFile = if (cached != null) {
                cached
            } else {
                downloadProgress = 0f
                if (!allowUiFallback) {
                    updateStatus = "Phát hiện v${info.versionName} — đang tự tải & cập nhật im lặng..."
                }
                val dl = AppUpdater.downloadAndVerify(context, info) { p ->
                    downloadProgress = p
                }
                downloadProgress = null
                dl.getOrElse { err ->
                    updateStatus = "Tải bản cập nhật lỗi: ${err.message}"
                    return@launch
                }.also { pendingInstallFile = it }
            }

            updateStatus = if (isConnected) {
                "Đang cập nhật im lặng v${info.versionName} qua ADB (app sẽ tự mở lại)..."
            } else {
                "Đang cài bản cập nhật v${info.versionName}..."
            }
            when (val res = AppUpdater.installSmart(context, apkFile, allowUiFallback)) {
                SmartInstallResult.SilentAdbSucceeded ->
                    updateStatus = "Đã cập nhật im lặng v${info.versionName} — đang tự khởi động lại app..."
                is SmartInstallResult.FallbackInstallerLaunched ->
                    updateStatus = if (res.reason != null) {
                        "${res.reason} Đang chuyển sang trình cài đặt Android."
                    } else {
                        "Đang cài đặt v${info.versionName} (giữ nguyên dữ liệu & ADB)..."
                    }
                SmartInstallResult.NeedsUnknownSourcesPermission ->
                    updateStatus = "Bật 'Cho phép từ nguồn này' cho Xiaomi VN Fixer rồi bấm lại 1 lần."
                is SmartInstallResult.SilentBlocked ->
                    updateStatus = "${res.message} Bấm 'Cập nhật' để cài thủ công hoặc bật 'Cài đặt qua USB'."
                is SmartInstallResult.Failed ->
                    updateStatus = res.message
            }
        }
    }

    fun checkForUpdate(silent: Boolean) {
        scope.launch {
            if (!silent) updateStatus = "Đang dò máy chủ cập nhật trong Wi-Fi..."
            AppUpdater.checkUpdateSmart(context, updateUrl).onSuccess { outcome ->
                updateUrl = outcome.resolvedUrl
                updateInfo = outcome.update
                val autoNote = if (outcome.switchedServer) " (${outcome.resolvedUrl})" else ""
                updateStatus = when {
                    outcome.update != null -> "Đã có bản mới v${outcome.update.versionName}$autoNote"
                    !silent -> "Đang ở bản mới nhất v${BuildConfig.VERSION_NAME}$autoNote"
                    else -> null
                }
            }.onFailure { err ->
                if (!silent) {
                    updateStatus = "Không kết nối được máy chủ Mac ($updateUrl): ${err.message}"
                }
            }
        }
    }

    fun openDevSettingsSmart() {
        val alreadyOn = openDeveloperOrAboutPhone(context)
        if (!alreadyOn) {
            val hint = "Chạm 7 lần vào 'Phiên bản OS' (HyperOS) hoặc 'Số bản dựng' để bật Chế độ nhà phát triển, rồi quay lại app."
            connectionLog = hint
            Toast.makeText(context, hint, Toast.LENGTH_LONG).show()
        }
    }

    fun startPairingFlow() {
        if (!isDeveloperOptionsEnabled(context)) {
            openDevSettingsSmart()
            return
        }
        PairingService.start(context)
        openDeveloperOrAboutPhone(context)
    }

    val notifPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { startPairingFlow() }

    fun requestPairingWithPermission() {
        if (!isDeveloperOptionsEnabled(context)) {
            openDevSettingsSmart()
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            startPairingFlow()
        }
    }

    fun loadState() {
        if (adbState !is AdbState.Connected) return
        scope.launch {
            busy = true
            val info = LocalAdbManager.getStatusSummary()
            val wl = LocalAdbManager.getDeviceIdleWhitelist()
            val millet = FixerLogic.parseMilletList(info["millet"].orEmpty())
            statusMap = info
            dozeSet = wl
            milletSet = millet

            val pm = context.packageManager
            val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val resolved = pm.queryIntentActivities(launcherIntent, 0)
            val map = LinkedHashMap<String, AppEntry>()
            for (ri in resolved) {
                val pkg = ri.activityInfo?.packageName ?: continue
                if (pkg == context.packageName || pkg in map || !FixerLogic.isValidPackage(pkg)) continue
                val label = ri.loadLabel(pm)?.toString().orEmpty().ifEmpty { pkg }
                map[pkg] = AppEntry(
                    packageName = pkg,
                    label = label,
                    inDozeWhitelist = pkg in wl,
                    inMilletList = pkg in millet,
                    isPriority = pkg in FixerLogic.PRIORITY_APPS
                )
            }
            apps = map.values.sortedWith(
                compareByDescending<AppEntry> { it.isPriority }
                    .thenByDescending { it.isNotifyProtected }
                    .thenByDescending { it.inDozeWhitelist }
                    .thenBy { it.label.lowercase() }
            )
            busy = false
        }
    }

    fun runVietnameseFix() {
        if (!isConnected) {
            if (!isDeveloperOptionsEnabled(context)) openDevSettingsSmart()
            else connectionLog = "Hãy ghép nối mã 6 số hoặc bấm 'Kết nối ngay' ở trên trước."
            return
        }
        scope.launch {
            busy = true
            try {
                localeLog = null
                progressValue = 0.05f
                progressLabel = "Bước 1/5: Quét toàn bộ ứng dụng trên máy..."
                val allPkgs = LocalAdbManager.listPackages(false)
                if (allPkgs.isEmpty()) {
                    localeLog = "Mất kết nối ADB khi đọc danh sách ứng dụng — hãy bấm 'Kết nối ngay' rồi chạy lại."
                    return@launch
                }
                val userPkgs = LocalAdbManager.listPackages(true)
                val (viTargets, sysEnTargets) = FixerLogic.classifyLocaleTargets(allPkgs, userPkgs)

                progressValue = 0.12f
                progressLabel = "Bước 2/5: Đặt chuỗi ngôn ngữ chuẩn vi-VN,en-GB,en-US..."
                val sysLoc = LocalAdbManager.setSystemLocales(context, "vi-VN,en-GB,en-US")

                progressValue = 0.22f
                progressLabel = "Bước 3/5: Áp dụng Việt → Anh cho toàn bộ app (0/${viTargets.size})..."
                val (viOk, viSec) = LocalAdbManager.applyBatchAppLocales(
                    packages = viTargets,
                    localeTag = "vi-VN,en-GB,en-US"
                ) { done, total ->
                    progressValue = 0.22f + 0.62f * (done.toFloat() / total.coerceAtLeast(1))
                    progressLabel = "Bước 3/5: Áp dụng Việt → Anh (${done}/${total})..."
                }

                progressValue = 0.85f
                progressLabel = "Bước 4/5: Khóa Tiếng Anh trình cài APK..."
                val (enOk, enSec) = LocalAdbManager.applyBatchAppLocales(
                    packages = sysEnTargets,
                    localeTag = "en-US"
                ) { done, total ->
                    progressValue = 0.85f + 0.06f * (done.toFloat() / total.coerceAtLeast(1))
                    progressLabel = "Bước 4/5: Khóa English trình cài APK (${done}/${total})..."
                }

                progressValue = 0.92f
                progressLabel = "Bước 5/5: Làm mới Thư viện, Cài đặt & Màn hình chính..."
                LocalAdbManager.restartSafeUiApps(allPkgs)
                val vnImeName = LocalAdbManager.preferVietnameseKeyboardIfNeeded(allPkgs)
                val secBlocked = viSec || enSec || FixerLogic.isSecurityDenial(sysLoc.output)

                progressValue = 1f
                progressLabel = "Hoàn tất Việt hóa & sạch chữ Trung 100%"
                localeLog = buildString {
                    appendLine("Hệ thống: ${if (sysLoc.ok) sysLoc.output else "Bị chặn (${sysLoc.output})"}")
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        appendLine("Chuỗi Việt → Anh (vi-VN,en-GB,en-US): $viOk/${viTargets.size} gói • Trình cài APK (EN): $enOk/${sysEnTargets.size}")
                    }
                    if (vnImeName != null) appendLine("Bàn phím: Đã chuyển sang $vnImeName (Tiếng Việt)")
                    if (secBlocked) {
                        appendLine("Lưu ý: bật 'USB debugging (Security settings)' rồi chạy lại nếu bị chặn.")
                    }
                    append("Khởi động lại máy 1 lần nếu thanh trạng thái chưa cập nhật đủ.")
                }
            } finally {
                busy = false
                loadState()
            }
        }
    }

    val isXiaomi = statusMap["hyperos"].orEmpty().isNotEmpty() ||
        statusMap["miui"].orEmpty().isNotEmpty() ||
        listOf(
            statusMap["manufacturer"].orEmpty(),
            statusMap["brand"].orEmpty(),
            Build.MANUFACTURER.orEmpty(),
            Build.BRAND.orEmpty()
        ).any { v ->
            val lower = v.lowercase()
            "xiaomi" in lower || "redmi" in lower || "poco" in lower
        }

    fun runGooglePhotosCloudFix() {
        if (!isConnected) {
            if (!isDeveloperOptionsEnabled(context)) openDevSettingsSmart()
            else connectionLog = "Hãy ghép nối mã 6 số hoặc bấm 'Kết nối ngay' ở trên trước."
            return
        }
        scope.launch {
            busy = true
            try {
                progressValue = 0.25f
                progressLabel = "Đang mở khóa Google Photos trong trình chọn ảnh..."
                val allPkgs = LocalAdbManager.listPackages(false)
                if (allPkgs.isEmpty()) {
                    localeLog = "Mất kết nối ADB — hãy bấm 'Kết nối ngay' rồi thử lại."
                    return@launch
                }
                progressValue = 0.65f
                val res = LocalAdbManager.enableGooglePhotosCloudPicker(allPkgs)
                progressValue = 1f
                progressLabel = if (res.ok) "Đã mở khóa ảnh Google Photos" else "Không thể mở khóa Google Photos"
                localeLog = if (res.ok) {
                    val opened = openCloudMediaSettings(context)
                    if (opened) {
                        "Đã mở khóa Google Photos (${res.output}). Hãy bấm chọn 'Google Photos' trên màn hình vừa mở."
                    } else {
                        "Đã mở khóa Google Photos (${res.output}). Vào Cài đặt → Ứng dụng nghe nhìn trên đám mây để chọn Google Photos."
                    }
                } else {
                    res.output
                }
            } finally {
                busy = false
                loadState()
            }
        }
    }

    fun runNotificationFix() {
        if (!isConnected) {
            if (!isDeveloperOptionsEnabled(context)) openDevSettingsSmart()
            else connectionLog = "Hãy ghép nối mã 6 số hoặc bấm 'Kết nối ngay' ở trên trước."
            return
        }
        scope.launch {
            busy = true
            try {
                notifyLog = null
                progressValue = 0.08f
                progressLabel = "Bước 1/5: Quét ứng dụng & tắt Doze, SmartPower..."
                val allPkgs = LocalAdbManager.listPackages(false)
                if (allPkgs.isEmpty()) {
                    notifyLog = "Mất kết nối ADB khi quét ứng dụng — hãy bấm 'Kết nối ngay' rồi chạy lại."
                    return@launch
                }
                val userPkgs = LocalAdbManager.listPackages(true)
                val customProtected = (milletSet + dozeSet) intersect userPkgs
                val (fcmTargets, priorityTargets) = FixerLogic.resolveTargets(allPkgs, customProtected)
                val kaAll = fcmTargets + priorityTargets

                var secBlocked = false
                val (sysOk, sysSec) = LocalAdbManager.applySystemKeepAlive(true)
                if (sysSec) secBlocked = true

                progressValue = 0.26f
                progressLabel = "Bước 2/5: Ghi ${kaAll.size} gói vào MILLET & báo thức..."
                val milletRes = LocalAdbManager.updateMilletNoRestrict(add = kaAll)
                val alarmRes = LocalAdbManager.updatePowerAlarmWhitelist(add = kaAll)
                if (FixerLogic.isSecurityDenial(milletRes.output) || FixerLogic.isSecurityDenial(alarmRes.output)) {
                    secBlocked = true
                }

                progressValue = 0.42f
                progressLabel = "Bước 3/5: Khóa PowerKeeper ghi đè..."
                val pkRes = if (isXiaomi) {
                    LocalAdbManager.setPowerKeeperRestricted(true)
                } else {
                    ShellResult(0, "SKIP")
                }
                if (FixerLogic.isSecurityDenial(pkRes.output)) secBlocked = true

                progressValue = 0.52f
                progressLabel = "Bước 4/5: Mở đánh thức app đã đóng & miễn Doze (0/${kaAll.size})..."
                val (kaOk, kaSec, miuiBlocked) = LocalAdbManager.applyBatchAppKeepAlive(
                    packages = kaAll,
                    allow = true,
                    tryMiuiOps = isXiaomi
                ) { done, total ->
                    progressValue = 0.52f + 0.36f * (done.toFloat() / total.coerceAtLeast(1))
                    progressLabel = "Bước 4/5: Đánh thức nền & miễn Doze ($done/$total)..."
                }
                if (kaSec) secBlocked = true

                progressValue = 0.92f
                progressLabel = "Bước 5/5: Đánh thức & kiểm tra kết nối Google Push (FCM)..."
                val fcmConnected = LocalAdbManager.wakeAndCheckFcm()

                progressValue = 1f
                progressLabel = "Hoàn tất Fix thông báo 100%"
                notifyLog = buildString {
                    appendLine("Hệ thống: ${if (sysOk) "OK (Doze/SmartPower)" else "Một phần bị hạn chế"} • MILLET: ${if (milletRes.ok) "${kaAll.size} gói" else milletRes.output}")
                    if (isXiaomi) {
                        appendLine("PowerKeeper: ${if (pkRes.ok) "Đã khóa ghi đè" else pkRes.output} • Bảo vệ app đã đóng: $kaOk/${kaAll.size}")
                    } else {
                        appendLine("Miễn Doze & đánh thức nền: $kaOk/${kaAll.size} ứng dụng")
                    }
                    appendLine("Google Push (FCM): ${if (fcmConnected) "Đang kết nối (Connected ✓)" else "Chưa kết nối — kiểm tra mạng hoặc mở *#*#426#*#*"}")
                    if (secBlocked) {
                        appendLine("Lưu ý: một vài cờ global cần bật 'USB debugging (Security settings)' nếu muốn tắt thêm Freezer.")
                    }
                    if (miuiBlocked) {
                        appendLine("Bật thêm Tự khởi chạy & Không hạn chế pin cho Zalo/Messenger bên dưới.")
                    }
                    append("Đã bật Tự khởi chạy + Liên kết khởi chạy nền (10008/10053) và gỡ trạng thái stopped — vuốt đóng app không cần bấm ổ khóa vẫn nhận thông báo.")
                }
            } finally {
                busy = false
                loadState()
            }
        }
    }

    val installStatus by AppUpdater.installStatus.collectAsState()
    LaunchedEffect(installStatus) {
        val msg = installStatus ?: return@LaunchedEffect
        updateStatus = msg
        AppUpdater.reportInstallStatus(null)
    }

    val pendingConfirmIntent by AppUpdater.pendingConfirmIntent.collectAsState()
    LaunchedEffect(pendingConfirmIntent) {
        val confirm = pendingConfirmIntent ?: return@LaunchedEffect
        AppUpdater.reportPendingConfirmIntent(null)
        runCatching { context.startActivity(confirm) }
    }

    LaunchedEffect(resumeTick) {
        val now = System.currentTimeMillis()
        if (updateInfo == null && now - lastAutoCheckMs >= 10_000L) {
            lastAutoCheckMs = now
            checkForUpdate(silent = true)
        }
        if (isDeveloperOptionsEnabled(context) && adbState is AdbState.Disconnected) {
            LocalAdbManager.autoConnect(context, silent = true)
        }
    }
    LaunchedEffect(adbState) {
        if (adbState is AdbState.Connected) loadState()
    }
    LaunchedEffect(updateInfo, adbState, autoUpdateEnabled, busy) {
        val info = updateInfo ?: return@LaunchedEffect
        if (autoUpdateEnabled && adbState is AdbState.Connected && !busy &&
            downloadProgress == null && autoAttemptedCode != info.versionCode
        ) {
            autoAttemptedCode = info.versionCode
            performUpdate(info, allowUiFallback = false)
        }
    }

    val filtered = remember(apps, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) apps
        else apps.filter { it.label.lowercase().contains(q) || it.packageName.lowercase().contains(q) }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            HyperBottomBar(
                selectedTab = selectedTab,
                onSelect = { selectedTab = it }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = innerPadding.calculateTopPadding(), bottom = innerPadding.calculateBottomPadding())
        ) {
            // Authentic HyperOS Title Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 18.dp, end = 8.dp, top = 6.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = when (selectedTab) {
                        0 -> "Việt hóa"
                        1 -> "Thông báo"
                        else -> "Theme VN"
                    },
                    fontSize = 27.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onBackground
                )

                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { showUpdateDialog = true }) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            if (updateInfo != null) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.primary)
                                )
                            }
                            Text(
                                text = if (updateInfo != null) "v${updateInfo!!.versionName}" else "v${BuildConfig.VERSION_NAME}",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                color = if (updateInfo != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    IconButton(
                        enabled = !busy,
                        onClick = {
                            checkForUpdate(silent = false)
                            if (isConnected) loadState()
                            else scope.launch { LocalAdbManager.autoConnect(context) }
                        }
                    ) {
                        Icon(
                            Icons.Rounded.Refresh,
                            contentDescription = "Làm mới",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(21.dp)
                        )
                    }
                }
            }

            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 6.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Automatic Update Banner
                updateInfo?.let { info ->
                    item(key = "update_banner") {
                        HyperGroup {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    HyperSquircleIcon(Icons.Rounded.Refresh, HyperColors.Blue)
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "Bản cập nhật v${info.versionName}",
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        if (info.notes.isNotEmpty()) {
                                            Text(
                                                text = info.notes,
                                                fontSize = 12.5.sp,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    InlinePillButton(
                                        text = if (pendingInstallFile?.exists() == true) "Cài ngay" else if (isConnected) "Cập nhật ngầm" else "Cập nhật",
                                        emphasized = true,
                                        enabled = downloadProgress == null,
                                        onClick = { performUpdate(info, allowUiFallback = true) }
                                    )
                                }
                                downloadProgress?.let { p ->
                                    LinearProgressIndicator(
                                        progress = { p.coerceIn(0f, 1f) },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(4.dp)
                                            .clip(RoundedCornerShape(999.dp))
                                    )
                                }
                            }
                        }
                    }
                }

                if (updateStatus != null) {
                    item(key = "update_status") {
                        InlineMessageRow(updateStatus!!) { updateStatus = null }
                    }
                }

                // Connection status block (Tabs 0 & 1)
                if (selectedTab != 2) {
                    item(key = "conn_group") {
                        ConnectionSection(
                            state = adbState,
                            statusMap = statusMap,
                            devOptionsEnabled = devOptionsEnabled,
                            busy = busy,
                            showManualPair = showManualPair,
                            localIpsText = localIpsText,
                            manualPort = manualPort,
                            manualCode = manualCode,
                            manualConnectPort = manualConnectPort,
                            greenText = greenText,
                            amberText = amberText,
                            onManualPortChange = { manualPort = it.filter(Char::isDigit).take(5) },
                            onManualCodeChange = { manualCode = it.filter(Char::isDigit).take(6) },
                            onManualConnectPortChange = { manualConnectPort = it.filter(Char::isDigit).take(5) },
                            onToggleManual = { showManualPair = !showManualPair },
                            onStartPairing = { requestPairingWithPermission() },
                            onStopPairing = { PairingService.stop(context) },
                            onConnect = { scope.launch { LocalAdbManager.autoConnect(context) } },
                            onManualPairSubmit = {
                                val portInt = manualPort.toIntOrNull() ?: -1
                                scope.launch {
                                    busy = true
                                    val res = LocalAdbManager.pairAndConnect(context, null, portInt, manualCode)
                                    connectionLog = res.fold(onSuccess = { it }, onFailure = { "Lỗi ghép nối: ${it.message}" })
                                    busy = false
                                }
                            },
                            onManualConnectSubmit = {
                                val portInt = manualConnectPort.toIntOrNull() ?: -1
                                scope.launch {
                                    busy = true
                                    val res = LocalAdbManager.connectDirect(context, portInt)
                                    connectionLog = res.fold(onSuccess = { it }, onFailure = { "Lỗi kết nối: ${it.message}" })
                                    busy = false
                                }
                            },
                            onOpenNotifStyle = { openNotificationSettings(context) }
                        )
                    }

                    connectionLog?.let { msg ->
                        item(key = "conn_log") {
                            InlineMessageRow(msg) { connectionLog = null }
                        }
                    }
                }

                // ==================== TAB 1: VIỆT HÓA ====================
                if (selectedTab == 0) {
                    val persistLocale = statusMap["persist_locale"].orEmpty()
                    if (isConnected && persistLocale.startsWith("zh", ignoreCase = true)) {
                        item(key = "zh_warn") {
                            HyperGroup(containerColor = MaterialTheme.colorScheme.errorContainer) {
                                HyperIconRow(
                                    icon = Icons.Rounded.Warning,
                                    iconColor = HyperColors.Red,
                                    title = "Ngôn ngữ gốc còn Tiếng Trung ($persistLocale)",
                                    subtitle = "Chọn English 1 lần trong Cài đặt để sạch chữ Trung trình cài APK",
                                    titleColor = MaterialTheme.colorScheme.onErrorContainer,
                                    onClick = { openSystemLocaleSettings(context) }
                                )
                            }
                        }
                    }

                    // Primary 1-tap Việt hóa Action Card (always visible, never empty screen!)
                    item(key = "locale_primary_card") {
                        HyperGroup {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    HyperSquircleText(label = "VN", color = HyperColors.Blue, size = 42.dp)
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "Xóa sạch chữ Trung toàn máy",
                                            fontSize = 15.5.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Text(
                                            text = "Ưu tiên Tiếng Việt (Thư viện, Ghi chú, Thời tiết, app cài thêm) • Phần chưa có Việt → Tiếng Anh, sạch chữ Trung",
                                            fontSize = 12.5.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            lineHeight = 17.sp
                                        )
                                    }
                                }
                                ProgressRow(progressValue, progressLabel)
                                HyperPrimaryButton(
                                    modifier = Modifier.fillMaxWidth(),
                                    enabled = !busy,
                                    onClick = { runVietnameseFix() }
                                ) {
                                    BusyButtonLabel(
                                        busy = busy,
                                        progressValue = progressValue,
                                        idleText = if (isConnected) "Sạch chữ Trung & Việt hóa ngay" else "Xóa sạch chữ Trung (cần ADB)"
                                    )
                                }
                            }
                        }
                    }

                    localeLog?.let { msg ->
                        item(key = "locale_log") {
                            InlineMessageRow(msg) { localeLog = null }
                        }
                    }

                    // HyperOS Security style 2-column quick feature grid (always visible & useful!)
                    item(key = "locale_grid") {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            GroupTitle("Tiện ích ngôn ngữ & bảo mật")
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                HyperGridTile(
                                    icon = Icons.Rounded.Settings,
                                    iconColor = HyperColors.Indigo,
                                    title = "Ngôn ngữ máy",
                                    subtitle = "Mở Cài đặt hệ thống",
                                    onClick = { openSystemLocaleSettings(context) },
                                    modifier = Modifier.weight(1f)
                                )
                                HyperGridTile(
                                    icon = Icons.Rounded.Lock,
                                    iconColor = HyperColors.Amber,
                                    title = "Tắt Dev (VNeID)",
                                    subtitle = if (isConnected) "An toàn ngân hàng" else "Cần kết nối ADB",
                                    enabled = !busy,
                                    onClick = {
                                        if (isConnected) confirmAction = "dev"
                                        else openDevSettingsSmart()
                                    },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                HyperGridTile(
                                    icon = Icons.Rounded.Star,
                                    iconColor = HyperColors.Orange,
                                    title = "Theme Việt hóa",
                                    subtitle = "Dịch Cài đặt bằng .mtz",
                                    onClick = { selectedTab = 2 },
                                    modifier = Modifier.weight(1f)
                                )
                                HyperGridTile(
                                    icon = Icons.Rounded.Delete,
                                    iconColor = HyperColors.Red,
                                    title = "Ẩn app thuần Trung",
                                    subtitle = "App Vault, XiaoAI, Taplus",
                                    enabled = !busy,
                                    onClick = {
                                        if (isConnected) confirmAction = "hide_china_bloat"
                                        else if (!devOptionsEnabled) openDevSettingsSmart()
                                        else connectionLog = "Hãy kết nối ADB ở trên trước khi ẩn app thuần chữ Trung."
                                    },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            val gPhotosUnlocked = FixerLogic.isGooglePhotosCloudAllowed(
                                statusMap["cloud_providers"].orEmpty()
                            )
                            HyperGroup {
                                HyperIconRow(
                                    icon = Icons.Rounded.Share,
                                    iconColor = if (gPhotosUnlocked) HyperColors.Green else HyperColors.Blue,
                                    title = "Mở lấy ảnh Google Photos",
                                    subtitle = "Mở khóa đám mây Google Photos trong trình chọn ảnh ROM nội địa",
                                    valueText = when {
                                        !isConnected -> null
                                        gPhotosUnlocked -> "Đã mở"
                                        else -> "Đang khóa"
                                    },
                                    valueColor = if (gPhotosUnlocked) greenText else amberText,
                                    enabled = !busy,
                                    onClick = { runGooglePhotosCloudFix() }
                                )
                                if (isConnected) {
                                    HyperDivider()
                                    HyperIconRow(
                                        icon = Icons.Rounded.Refresh,
                                        iconColor = HyperColors.Teal,
                                        title = "Khôi phục app thuần Trung & Tiếng Anh gốc",
                                        subtitle = "Hiện lại các app nội địa đã ẩn hoặc đưa toàn bộ về en-US",
                                        enabled = !busy,
                                        onClick = { confirmAction = "restore_locale" }
                                    )
                                }
                            }
                        }
                    }

                    if (isConnected) {
                        item(key = "locale_apps_header") {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                GroupTitle("Chỉnh ngôn ngữ từng ứng dụng", "${apps.size} app")
                                HyperSearchBar(
                                    value = query,
                                    onValueChange = { query = it },
                                    placeholder = "Tìm Zalo, VNeID, ngân hàng..."
                                )
                            }
                        }

                        itemsIndexed(filtered, key = { _, it -> "loc_${it.packageName}" }) { idx, app ->
                            val shape = groupedRowShape(idx, filtered.size)
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = shape,
                                color = MaterialTheme.colorScheme.surface
                            ) {
                                Column {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 14.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        AppIconBadge(app.packageName, app.label)
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = app.label,
                                                fontSize = 14.5.sp,
                                                fontWeight = FontWeight.Medium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = app.packageName,
                                                fontSize = 12.sp,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            InlinePillButton(
                                                text = "VN",
                                                enabled = !busy && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU,
                                                onClick = {
                                                    scope.launch {
                                                        busy = true
                                                        val r = LocalAdbManager.setAppLocale(app.packageName, "vi-VN,en-GB,en-US")
                                                        localeLog = "${app.label}: ${if (r.ok) "Đã ép Tiếng Việt → Anh" else "Lỗi (${r.output})"}"
                                                        busy = false
                                                    }
                                                }
                                            )
                                            Surface(
                                                onClick = {
                                                    scope.launch {
                                                        busy = true
                                                        val r = LocalAdbManager.setAppLocale(app.packageName, "en-US")
                                                        localeLog = "${app.label}: ${if (r.ok) "Đã ép English" else "Lỗi (${r.output})"}"
                                                        busy = false
                                                    }
                                                },
                                                enabled = !busy && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU,
                                                shape = RoundedCornerShape(999.dp),
                                                color = MaterialTheme.colorScheme.surfaceVariant
                                            ) {
                                                Text(
                                                    text = "EN",
                                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                                    fontSize = 13.sp,
                                                    fontWeight = FontWeight.Medium,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                    }
                                    if (idx < filtered.lastIndex) HyperDivider(startIndent = 64.dp)
                                }
                            }
                        }
                    } else {
                        item(key = "locale_guide") {
                            HyperGroup {
                                HyperIconRow(
                                    icon = Icons.Rounded.Info,
                                    iconColor = HyperColors.Teal,
                                    title = "An toàn 100% VNeID & Ngân hàng",
                                    subtitle = "Không mở khóa Bootloader, không root. Cấu hình lưu thẳng vào hệ thống, tắt app không mất.",
                                    onClick = { openDevSettingsSmart() }
                                )
                            }
                        }
                    }
                }

                // ==================== TAB 2: THÔNG BÁO ====================
                if (selectedTab == 1) {
                    val gmsInMillet = "com.google.android.gms" in milletSet
                    val gmsInDoze = "com.google.android.gms" in dozeSet
                    val pkBlocked = statusMap["pk_write"].orEmpty().contains("deny", ignoreCase = true)
                    val fcmConnected = statusMap["fcm_connected"].orEmpty().equals("true", ignoreCase = true)
                    val sleepOptOff = (statusMap["doze_deep"].orEmpty() == "0" && statusMap["doze_light"].orEmpty() == "0") ||
                        statusMap["freezer"].orEmpty() == "disabled" ||
                        statusMap["smart_intercept"].orEmpty().equals("false", ignoreCase = true)

                    // Primary Fix Thông Báo Action Card
                    item(key = "notify_primary_card") {
                        HyperGroup {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    HyperSquircleIcon(
                                        icon = Icons.Rounded.Notifications,
                                        color = HyperColors.Green,
                                        size = 42.dp,
                                        iconSize = 22.dp
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "Fix thông báo chuyên sâu MIUI / HyperOS",
                                            fontSize = 15.5.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Text(
                                            text = "Mở đánh thức khi vuốt đóng app (10008/10053, unstop), tắt Doze/SmartPower & đánh thức Google Push (không cần bấm ổ khóa)",
                                            fontSize = 12.5.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            lineHeight = 17.sp
                                        )
                                    }
                                }
                                ProgressRow(progressValue, progressLabel)
                                HyperPrimaryButton(
                                    modifier = Modifier.fillMaxWidth(),
                                    enabled = !busy,
                                    onClick = { runNotificationFix() }
                                ) {
                                    BusyButtonLabel(
                                        busy = busy,
                                        progressValue = progressValue,
                                        idleText = if (isConnected) "Fix thông báo ngay" else "Fix thông báo (cần kết nối ADB)"
                                    )
                                }
                            }
                        }
                    }

                    notifyLog?.let { msg ->
                        item(key = "notify_log") {
                            InlineMessageRow(msg) { notifyLog = null }
                        }
                    }

                    if (isConnected) {
                        item(key = "notify_status_group") {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                GroupTitle("Trạng thái bảo vệ hệ thống", "${milletSet.size} gói MILLET")
                                HyperGroup {
                                    HyperIconRow(
                                        icon = Icons.Rounded.Notifications,
                                        iconColor = if (fcmConnected && gmsInDoze) HyperColors.Green else HyperColors.Amber,
                                        title = "Google Push (FCM)",
                                        subtitle = if (fcmConnected) "Kết nối đẩy thời gian thực đang hoạt động" else "Bấm để đánh thức lại kết nối FCM",
                                        valueText = if (fcmConnected) "Đang kết nối" else "Mất kết nối",
                                        valueColor = if (fcmConnected) greenText else amberText,
                                        enabled = !busy,
                                        onClick = {
                                            if (fcmConnected) {
                                                openFcmDiagnostics(context)
                                            } else {
                                                scope.launch {
                                                    busy = true
                                                    val ok = LocalAdbManager.wakeAndCheckFcm()
                                                    notifyLog = if (ok) {
                                                        "Đã đánh thức Google Push (FCM): Connected ✓"
                                                    } else {
                                                        "FCM chưa kết nối — hãy bấm 'Fix thông báo ngay' hoặc kiểm tra Wi-Fi/4G."
                                                    }
                                                    busy = false
                                                    loadState()
                                                }
                                            }
                                        }
                                    )
                                    HyperDivider()
                                    HyperIconRow(
                                        icon = Icons.Rounded.CheckCircle,
                                        iconColor = if (gmsInMillet) HyperColors.Green else HyperColors.Amber,
                                        title = "Danh sách MILLET Push",
                                        valueText = if (gmsInMillet) "Đã bảo vệ" else "Chưa bật",
                                        valueColor = if (gmsInMillet) greenText else amberText,
                                        onClick = { runNotificationFix() }
                                    )
                                    if (isXiaomi) {
                                        HyperDivider()
                                        HyperIconRow(
                                            icon = Icons.Rounded.Lock,
                                            iconColor = if (pkBlocked) HyperColors.Green else HyperColors.Amber,
                                            title = "Khóa PowerKeeper ghi đè",
                                            valueText = if (pkBlocked) "Đã khóa" else "Chưa khóa",
                                            valueColor = if (pkBlocked) greenText else amberText,
                                            onClick = { runNotificationFix() }
                                        )
                                    }
                                    HyperDivider()
                                    HyperIconRow(
                                        icon = Icons.Rounded.Build,
                                        iconColor = if (sleepOptOff) HyperColors.Green else HyperColors.Amber,
                                        title = "Chặn ngủ sâu (Doze & SmartPower)",
                                        valueText = if (sleepOptOff) "Đã tối ưu" else "Đang bóp nền",
                                        valueColor = if (sleepOptOff) greenText else amberText,
                                        onClick = { runNotificationFix() }
                                    )
                                }
                            }
                        }
                    }

                    // 2-column HyperOS Security style shortcuts (ALWAYS usable even without ADB!)
                    item(key = "notify_shortcuts_grid") {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            GroupTitle("Cài đặt HyperOS & Chẩn đoán")
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                HyperGridTile(
                                    icon = Icons.Rounded.PlayArrow,
                                    iconColor = HyperColors.Green,
                                    title = "Tự khởi chạy",
                                    subtitle = "Mở Autostart Xiaomi",
                                    onClick = { openHyperOsAutostart(context) },
                                    modifier = Modifier.weight(1f)
                                )
                                HyperGridTile(
                                    icon = Icons.Rounded.Favorite,
                                    iconColor = HyperColors.Orange,
                                    title = "Tiết kiệm pin",
                                    subtitle = "Chọn Không hạn chế",
                                    onClick = { openHyperOsBatterySaver(context) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                HyperGridTile(
                                    icon = Icons.Rounded.Phone,
                                    iconColor = HyperColors.Blue,
                                    title = "Kiểm tra FCM",
                                    subtitle = "Mở *#*#426#*#*",
                                    onClick = { openFcmDiagnostics(context) },
                                    modifier = Modifier.weight(1f)
                                )
                                HyperGridTile(
                                    icon = Icons.Rounded.Lock,
                                    iconColor = HyperColors.Amber,
                                    title = "Tắt Dev (VNeID)",
                                    subtitle = "Ẩn gỡ lỗi khi xong",
                                    enabled = !busy,
                                    onClick = {
                                        if (isConnected) confirmAction = "dev"
                                        else openDevSettingsSmart()
                                    },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }

                    if (isConnected) {
                        item(key = "notify_restore_row") {
                            HyperGroup {
                                HyperIconRow(
                                    icon = Icons.Rounded.Refresh,
                                    iconColor = HyperColors.Red,
                                    title = "Khôi phục quản lý pin mặc định",
                                    subtitle = "Mở lại PowerKeeper & tắt bảo vệ tùy chỉnh",
                                    titleColor = redText,
                                    enabled = !busy,
                                    onClick = { confirmAction = "restore_notify" }
                                )
                            }
                        }

                        item(key = "notify_apps_header") {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                GroupTitle("Bảo vệ thông báo từng ứng dụng", "${apps.size} app")
                                HyperSearchBar(
                                    value = query,
                                    onValueChange = { query = it },
                                    placeholder = "Tìm Zalo, Messenger, Gmail..."
                                )
                            }
                        }

                        itemsIndexed(filtered, key = { _, it -> "ntf_${it.packageName}" }) { idx, app ->
                            val shape = groupedRowShape(idx, filtered.size)
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = shape,
                                color = MaterialTheme.colorScheme.surface
                            ) {
                                Column {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 14.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        AppIconBadge(app.packageName, app.label)
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = app.label,
                                                fontSize = 14.5.sp,
                                                fontWeight = FontWeight.Medium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            val statusText = when {
                                                app.isNotifyProtected -> "Đã bảo vệ (Doze + MILLET)"
                                                app.inDozeWhitelist -> "Miễn Doze • Chưa vào MILLET"
                                                app.inMilletList -> "Vào MILLET • Chưa miễn Doze"
                                                else -> app.packageName
                                            }
                                            Text(
                                                text = statusText,
                                                fontSize = 12.sp,
                                                color = if (app.isNotifyProtected) greenText else MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        Switch(
                                            checked = app.isNotifyProtected,
                                            enabled = !busy,
                                            colors = SwitchDefaults.colors(
                                                checkedThumbColor = Color.White,
                                                checkedTrackColor = MaterialTheme.colorScheme.primary
                                            ),
                                            onCheckedChange = { enable ->
                                                scope.launch {
                                                    busy = true
                                                    val ka = LocalAdbManager.applyAppKeepAlive(app.packageName, enable, isXiaomi)
                                                    val ml = if (enable) {
                                                        LocalAdbManager.updatePowerAlarmWhitelist(add = listOf(app.packageName))
                                                        LocalAdbManager.updateMilletNoRestrict(add = listOf(app.packageName))
                                                    } else {
                                                        LocalAdbManager.updatePowerAlarmWhitelist(remove = listOf(app.packageName))
                                                        LocalAdbManager.updateMilletNoRestrict(remove = listOf(app.packageName))
                                                    }
                                                    notifyLog = "${app.label}: Doze=$ka • MILLET=${if (ml.ok) "OK" else "Lỗi"}"
                                                    busy = false
                                                    loadState()
                                                }
                                            }
                                        )
                                    }
                                    if (idx < filtered.lastIndex) HyperDivider(startIndent = 64.dp)
                                }
                            }
                        }
                    }
                }

                // ==================== TAB 3: THEME TRÊN MÁY ====================
                if (selectedTab == 2) {
                    item(key = "theme_device_card") {
                        HyperGroup {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    HyperSquircleIcon(
                                        icon = Icons.Rounded.Star,
                                        color = HyperColors.Orange,
                                        size = 42.dp,
                                        iconSize = 22.dp
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "Chủ đề có sẵn trên máy",
                                            fontSize = 15.5.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Text(
                                            text = "Mở ứng dụng Chủ đề Xiaomi để chọn và đổi giao diện đã lưu sẵn",
                                            fontSize = 12.5.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            lineHeight = 17.sp
                                        )
                                    }
                                }
                                HyperPrimaryButton(
                                    modifier = Modifier.fillMaxWidth(),
                                    onClick = {
                                        if (!ThemeCatalog.openMiThemes(context)) {
                                            themeLog = "Không tìm thấy ứng dụng Chủ đề Xiaomi trên máy này."
                                        }
                                    }
                                ) { Text("Mở Chủ đề trên máy", fontSize = 14.5.sp, fontWeight = FontWeight.Medium) }
                            }
                        }
                    }

                    themeLog?.let { msg ->
                        item(key = "theme_log") {
                            InlineMessageRow(msg) { themeLog = null }
                        }
                    }

                    item(key = "theme_local_header") {
                        GroupTitle("File .mtz trong máy", "${localThemes.size} tệp")
                    }

                    item(key = "theme_local_group") {
                        HyperGroup {
                            if (localThemes.isEmpty()) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 18.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        text = "Chưa có file .mtz nào được chọn",
                                        fontSize = 14.5.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Text(
                                        text = "Bấm nút bên dưới để chọn file .mtz có sẵn trong bộ nhớ máy và lưu lại chuyển đổi nhanh.",
                                        fontSize = 12.5.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        lineHeight = 17.sp
                                    )
                                }
                                HyperDivider(startIndent = 16.dp)
                            } else {
                                localThemes.forEachIndexed { idx, theme ->
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 14.dp, vertical = 12.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                                        ) {
                                            HyperSquircleText(label = "MTZ", color = HyperColors.Blue, size = 38.dp)
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = theme.displayName,
                                                    fontSize = 14.5.sp,
                                                    fontWeight = FontWeight.Medium,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = ThemeCatalog.formatSize(theme.sizeBytes),
                                                    fontSize = 12.sp,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            InlinePillButton(
                                                text = "Áp dụng",
                                                emphasized = true,
                                                onClick = {
                                                    when (val res = ThemeCatalog.applyMtzViaMiThemes(context, theme.file, MtzApplyMode.Standard)) {
                                                        is MtzApplyResult.Opened ->
                                                            themeLog = "Đã mở '${theme.displayName}' trong Chủ đề (${res.savedPath})."
                                                        is MtzApplyResult.Blocked ->
                                                            themeLog = if (res.themesUpdated) {
                                                                "Mi Themes bản mới đang chặn nạp .mtz. Bấm 'Gỡ cập nhật Mi Themes' ở dưới rồi thử lại."
                                                            } else {
                                                                "Mi Themes từ chối nạp trực tiếp (đã lưu sẵn tại ${res.savedPath})."
                                                            }
                                                        is MtzApplyResult.FallbackChooser ->
                                                            themeLog = "Đang mở bảng chọn cho ${res.savedPath}."
                                                    }
                                                }
                                            )
                                            IconButton(
                                                modifier = Modifier.size(30.dp),
                                                onClick = {
                                                    ThemeCatalog.deleteLocalTheme(theme.file)
                                                    themeLog = "Đã xóa '${theme.displayName}'."
                                                    themeRefreshTick++
                                                }
                                            ) {
                                                Icon(
                                                    Icons.Rounded.Delete,
                                                    contentDescription = "Xóa",
                                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                        }
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(start = 50.dp),
                                            horizontalArrangement = Arrangement.End
                                        ) {
                                            Text(
                                                text = "Thử cách 2 (Legacy)",
                                                fontSize = 12.sp,
                                                color = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(6.dp))
                                                    .clickable {
                                                        val res = ThemeCatalog.applyMtzViaMiThemes(context, theme.file, MtzApplyMode.Legacy)
                                                        themeLog = when (res) {
                                                            is MtzApplyResult.Opened -> "Đã gửi (Legacy) sang Chủ đề: ${res.savedPath}"
                                                            is MtzApplyResult.Blocked -> "Mi Themes vẫn chặn. Hãy thử 'Gỡ cập nhật Mi Themes' bên dưới."
                                                            is MtzApplyResult.FallbackChooser -> "Đang mở bảng chọn cho ${res.savedPath}."
                                                        }
                                                    }
                                                    .padding(horizontal = 4.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                    HyperDivider(startIndent = 64.dp)
                                }
                            }

                            HyperIconRow(
                                icon = Icons.Rounded.Add,
                                iconColor = HyperColors.Blue,
                                title = "Chọn file .mtz từ máy",
                                subtitle = "Thêm file theme đã tải sẵn trong bộ nhớ",
                                onClick = { mtzPicker.launch(arrayOf("*/*")) }
                            )
                            HyperDivider()
                            HyperIconRow(
                                icon = Icons.Rounded.Settings,
                                iconColor = HyperColors.Red,
                                title = "Gỡ cập nhật Mi Themes",
                                subtitle = "Chỉ dùng khi Mi Themes chặn nạp file .mtz",
                                onClick = { ThemeCatalog.openMiThemesAppInfo(context) }
                            )
                        }
                    }
                }
            }
        }
    }

    // OTA Dialog
    if (showUpdateDialog) {
        AlertDialog(
            onDismissRequest = { showUpdateDialog = false },
            shape = RoundedCornerShape(22.dp),
            title = { Text("Cập nhật ứng dụng (v${BuildConfig.VERSION_NAME})", fontSize = 17.sp, fontWeight = FontWeight.SemiBold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = updateStatus ?: "Mặc định cập nhật công khai qua GitHub Releases (chạy được trên 4G), tự dò thêm máy chủ LAN nếu cần.",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = updateUrl,
                        onValueChange = { updateUrl = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        label = { Text("Địa chỉ máy chủ cập nhật (GitHub / LAN)") }
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text("Tự cập nhật im lặng", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            Text(
                                text = "Tự tải, cài ngầm qua ADB không quét MIUI và mở lại app",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = autoUpdateEnabled,
                            onCheckedChange = {
                                autoUpdateEnabled = it
                                AppUpdater.setAutoUpdateEnabled(context, it)
                            }
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = downloadProgress == null,
                    onClick = {
                        AppUpdater.setServerUrl(context, updateUrl)
                        pendingInstallFile = null
                        showUpdateDialog = false
                        checkForUpdate(silent = false)
                    }
                ) { Text("Kiểm tra", fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { showUpdateDialog = false }) { Text("Đóng") }
            }
        )
    }

    // Confirmation dialogs
    if (confirmAction == "dev") {
        AlertDialog(
            onDismissRequest = { confirmAction = null },
            shape = RoundedCornerShape(22.dp),
            title = { Text("Tắt Tùy chọn nhà phát triển?", fontSize = 17.sp, fontWeight = FontWeight.SemiBold) },
            text = {
                Text(
                    "Tắt Gỡ lỗi USB/Wi-Fi để VNeID và ứng dụng ngân hàng không cảnh báo. Ngôn ngữ và cấu hình thông báo vẫn được giữ nguyên.",
                    fontSize = 14.sp
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmAction = null
                    scope.launch {
                        busy = true
                        val r = LocalAdbManager.disableDevOptions()
                        val msg = if (r.ok) {
                            "Đã tắt Tùy chọn nhà phát triển."
                        } else {
                            "Không tắt tự động được — hãy tắt tay trong Cài đặt bổ sung."
                        }
                        if (selectedTab == 0) localeLog = msg else notifyLog = msg
                        busy = false
                    }
                }) { Text("Tắt ngay", fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = { TextButton(onClick = { confirmAction = null }) { Text("Hủy") } }
        )
    }

    if (confirmAction == "hide_china_bloat") {
        AlertDialog(
            onDismissRequest = { confirmAction = null },
            shape = RoundedCornerShape(22.dp),
            title = { Text("Ẩn app nội địa chỉ có chữ Trung?", fontSize = 17.sp, fontWeight = FontWeight.SemiBold) },
            text = {
                Text(
                    "Tắt an toàn các app nội địa không có Tiếng Anh/Việt (App Vault màn hình trái, XiaoAI, Taplus, Tạp chí màn hình khóa, Quảng cáo MIUI, Game Center, bàn phím Trung nếu đã có Gboard).\n\n" +
                        "Không đụng ứng dụng hệ thống quan trọng (0% bootloop) và có thể khôi phục lại bất cứ lúc nào.",
                    fontSize = 13.5.sp
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmAction = null
                    scope.launch {
                        busy = true
                        progressValue = 0.25f
                        progressLabel = "Đang tìm app nội địa thuần chữ Trung..."
                        val allPkgs = LocalAdbManager.listPackages(false)
                        val bloat = FixerLogic.resolveSafeChinaBloat(allPkgs)
                        progressValue = 0.65f
                        progressLabel = "Đang ẩn ${bloat.size} app thuần chữ Trung..."
                        val (okCount, secDenied) = LocalAdbManager.setChinaBloatEnabled(bloat, enable = false)
                        val vnImeName = LocalAdbManager.preferVietnameseKeyboardIfNeeded(allPkgs)
                        progressValue = 1f
                        progressLabel = "Hoàn tất ẩn app thuần chữ Trung"
                        localeLog = buildString {
                            if (bloat.isEmpty()) {
                                append("Không thấy app nội địa thuần chữ Trung nào đang bật.")
                            } else {
                                appendLine("Đã ẩn $okCount/${bloat.size} app thuần chữ Trung an toàn.")
                            }
                            if (vnImeName != null) appendLine("Đã chuyển bàn phím mặc định sang $vnImeName.")
                            if (secDenied) append("Lưu ý: bật 'USB debugging (Security settings)' nếu bị từ chối.")
                        }
                        busy = false
                        loadState()
                    }
                }) { Text("Ẩn ngay", fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = { TextButton(onClick = { confirmAction = null }) { Text("Hủy") } }
        )
    }

    if (confirmAction == "restore_locale") {
        AlertDialog(
            onDismissRequest = { confirmAction = null },
            shape = RoundedCornerShape(22.dp),
            title = { Text("Khôi phục Tiếng Anh & app nội địa?", fontSize = 17.sp, fontWeight = FontWeight.SemiBold) },
            text = { Text("Gỡ ép ngôn ngữ từng app, đưa hệ thống về en-US và bật lại các app nội địa đã ẩn.", fontSize = 14.sp) },
            confirmButton = {
                TextButton(onClick = {
                    confirmAction = null
                    scope.launch {
                        busy = true
                        progressValue = 0.1f
                        progressLabel = "Đang bật lại app nội địa & gỡ ngôn ngữ từng app..."
                        val allPkgs = LocalAdbManager.listPackages(false)
                        LocalAdbManager.setChinaBloatEnabled(FixerLogic.SAFE_CHINA_ONLY_PACKAGES + FixerLogic.CHINA_IME_PACKAGES, enable = true)
                        val targets = allPkgs.sorted()
                        LocalAdbManager.applyBatchAppLocales(targets, "empty") { done, total ->
                            progressValue = 0.1f + 0.8f * (done.toFloat() / total.coerceAtLeast(1))
                            progressLabel = "Đang khôi phục ($done/$total)..."
                        }
                        progressValue = 0.95f
                        progressLabel = "Đặt hệ thống về en-US..."
                        val loc = LocalAdbManager.setSystemLocales(context, "en-US")
                        progressValue = 1f
                        progressLabel = "Đã khôi phục gốc 100%"
                        localeLog = "Đã khôi phục en-US (${if (loc.ok) "OK" else loc.output}) và bật lại app nội địa. Khởi động lại máy để hoàn tất."
                        busy = false
                        loadState()
                    }
                }) { Text("Khôi phục", color = redText, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = { TextButton(onClick = { confirmAction = null }) { Text("Hủy") } }
        )
    }

    if (confirmAction == "restore_notify") {
        AlertDialog(
            onDismissRequest = { confirmAction = null },
            shape = RoundedCornerShape(22.dp),
            title = { Text("Khôi phục quản lý pin gốc?", fontSize = 17.sp, fontWeight = FontWeight.SemiBold) },
            text = {
                Text("Mở lại quyền PowerKeeper, bật Doze/Freezer mặc định và gỡ miễn Doze cho app ưu tiên.", fontSize = 14.sp)
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmAction = null
                    scope.launch {
                        busy = true
                        progressValue = 0.15f
                        progressLabel = "Đang khôi phục PowerKeeper..."
                        val allPkgs = LocalAdbManager.listPackages(false)
                        val (_, priorityTargets) = FixerLogic.resolveTargets(allPkgs)
                        LocalAdbManager.setPowerKeeperRestricted(false)
                        LocalAdbManager.applySystemKeepAlive(false)
                        LocalAdbManager.updateMilletNoRestrict(remove = priorityTargets)
                        LocalAdbManager.updatePowerAlarmWhitelist(remove = priorityTargets)
                        LocalAdbManager.applyBatchAppKeepAlive(priorityTargets, allow = false, tryMiuiOps = false) { done, total ->
                            progressValue = 0.3f + 0.65f * (done.toFloat() / total.coerceAtLeast(1))
                            progressLabel = "Đang khôi phục ($done/$total)..."
                        }
                        progressValue = 1f
                        progressLabel = "Đã khôi phục mặc định"
                        notifyLog = "Đã khôi phục quản lý pin và thông báo về mặc định."
                        busy = false
                        loadState()
                    }
                }) { Text("Khôi phục", color = redText, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = { TextButton(onClick = { confirmAction = null }) { Text("Hủy") } }
        )
    }
}

private fun groupedRowShape(index: Int, total: Int): RoundedCornerShape = when {
    total <= 1 -> RoundedCornerShape(18.dp)
    index == 0 -> RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp)
    index == total - 1 -> RoundedCornerShape(bottomStart = 18.dp, bottomEnd = 18.dp)
    else -> RoundedCornerShape(0.dp)
}

@Composable
private fun HyperBottomBar(selectedTab: Int, onSelect: (Int) -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 0.dp
    ) {
        Column(modifier = Modifier.navigationBarsPadding()) {
            HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outline)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(60.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                BottomTabItem(
                    label = "Việt hóa",
                    icon = Icons.Rounded.Home,
                    selected = selectedTab == 0,
                    onClick = { onSelect(0) },
                    modifier = Modifier.weight(1f)
                )
                BottomTabItem(
                    label = "Thông báo",
                    icon = Icons.Rounded.Notifications,
                    selected = selectedTab == 1,
                    onClick = { onSelect(1) },
                    modifier = Modifier.weight(1f)
                )
                BottomTabItem(
                    label = "Theme VN",
                    icon = Icons.Rounded.Star,
                    selected = selectedTab == 2,
                    onClick = { onSelect(2) },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun BottomTabItem(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        modifier = modifier
            .fillMaxSize()
            .clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
        Spacer(Modifier.height(2.dp))
        Text(
            text = label,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = tint
        )
    }
}

@Composable
private fun HyperSearchBar(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        shape = RoundedCornerShape(999.dp),
        leadingIcon = {
            Icon(
                Icons.Rounded.Search,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(19.dp)
            )
        },
        trailingIcon = {
            if (value.isNotEmpty()) {
                IconButton(onClick = { onValueChange("") }) {
                    Icon(
                        Icons.Rounded.Clear,
                        contentDescription = "Xóa",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        },
        placeholder = { Text(placeholder, fontSize = 14.sp) },
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = MaterialTheme.colorScheme.surface,
            unfocusedContainerColor = MaterialTheme.colorScheme.surface,
            focusedBorderColor = MaterialTheme.colorScheme.primary,
            unfocusedBorderColor = Color.Transparent
        )
    )
}

@Composable
private fun ProgressRow(progressValue: Float?, progressLabel: String?) {
    if (progressValue == null || progressLabel == null) return
    val pct = (progressValue * 100f).toInt().coerceIn(0, 100)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = progressLabel,
                fontSize = 12.5.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f).padding(end = 8.dp)
            )
            Text(
                text = "$pct%",
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary
            )
        }
        LinearProgressIndicator(
            progress = { progressValue.coerceIn(0f, 1f) },
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp)
                .clip(RoundedCornerShape(999.dp))
        )
    }
}

@Composable
private fun BusyButtonLabel(busy: Boolean, progressValue: Float?, idleText: String) {
    if (busy) {
        val pct = ((progressValue ?: 0f) * 100f).toInt().coerceIn(0, 100)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(16.dp),
                strokeWidth = 2.dp,
                color = Color.White
            )
            Text(
                text = if (progressValue != null) "Đang xử lý $pct%" else "Đang tải...",
                fontSize = 14.5.sp,
                fontWeight = FontWeight.Medium
            )
        }
    } else {
        Text(idleText, fontSize = 14.5.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun InlineMessageRow(text: String, onDismiss: () -> Unit) {
    HyperGroup {
        Row(
            modifier = Modifier.padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            HyperSquircleIcon(
                icon = Icons.Rounded.Info,
                color = HyperColors.Blue,
                size = 28.dp,
                iconSize = 16.dp
            )
            Text(
                text = text,
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurface,
                lineHeight = 18.sp,
                modifier = Modifier.weight(1f).padding(top = 3.dp)
            )
            IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                Icon(
                    Icons.Rounded.Close,
                    contentDescription = "Đóng",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

@Composable
private fun ConnectionSection(
    state: AdbState,
    statusMap: Map<String, String>,
    devOptionsEnabled: Boolean,
    busy: Boolean,
    showManualPair: Boolean,
    localIpsText: String,
    manualPort: String,
    manualCode: String,
    manualConnectPort: String,
    greenText: Color,
    amberText: Color,
    onManualPortChange: (String) -> Unit,
    onManualCodeChange: (String) -> Unit,
    onManualConnectPortChange: (String) -> Unit,
    onToggleManual: () -> Unit,
    onStartPairing: () -> Unit,
    onStopPairing: () -> Unit,
    onConnect: () -> Unit,
    onManualPairSubmit: () -> Unit,
    onManualConnectSubmit: () -> Unit,
    onOpenNotifStyle: () -> Unit
) {
    if (state is AdbState.Connected) {
        val model = statusMap["model"].orEmpty().ifEmpty { state.host }
        val osLabel = statusMap["hyperos"].orEmpty().ifEmpty { statusMap["miui"].orEmpty() }.ifEmpty { "Android" }
        val loc = statusMap["locales"].orEmpty().ifEmpty { "…" }
        HyperGroup {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                HyperSquircleIcon(Icons.Rounded.Done, HyperColors.Green)
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = model,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "$osLabel • Ngôn ngữ: $loc",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = "Đã kết nối",
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = greenText
                )
            }
        }
        return
    }

    HyperGroup {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                HyperSquircleIcon(Icons.Rounded.Build, HyperColors.Amber)
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (!devOptionsEnabled) "Chế độ nhà phát triển" else "Gỡ lỗi không dây",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = when {
                                !devOptionsEnabled -> "Chưa bật"
                                state is AdbState.Disconnected -> "Chưa kết nối"
                                state is AdbState.WaitingPairing -> state.discoveredPort?.let { "Cổng $it" } ?: "Đang chờ..."
                                state is AdbState.Connecting -> "Đang kết nối..."
                                state is AdbState.NeedsPairing -> "Chưa ghép nối"
                                state is AdbState.Error -> "Lỗi kết nối"
                                else -> ""
                            },
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = amberText
                        )
                    }
                    Text(
                        text = when {
                            !devOptionsEnabled -> "Bấm nút dưới để mở Giới thiệu điện thoại → chạm 7 lần vào 'Phiên bản OS' (HyperOS) rồi quay lại app."
                            state is AdbState.NeedsPairing -> state.message
                            state is AdbState.Error -> state.message
                            state is AdbState.WaitingPairing -> state.discoveredPort?.let {
                                "Đã thấy cổng $it — kéo thanh thông báo nhập 6 số."
                            } ?: "Mở Tùy chọn nhà phát triển → Ghép nối bằng mã."
                            else -> "Ghép nối mã 6 số lần đầu • Lần sau bấm Kết nối ngay."
                        },
                        fontSize = 12.5.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        lineHeight = 17.sp,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }
            }

            if (!devOptionsEnabled) {
                HyperPrimaryButton(
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !busy,
                    onClick = onStartPairing
                ) { Text("Mở màn hình bật Chế độ nhà phát triển", fontSize = 14.sp, fontWeight = FontWeight.Medium) }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    HyperPrimaryButton(
                        modifier = Modifier.weight(1f),
                        enabled = !busy && state !is AdbState.Connecting,
                        onClick = onStartPairing
                    ) { Text("Ghép nối 6 số", fontSize = 14.sp, fontWeight = FontWeight.Medium) }
                    HyperSecondaryButton(
                        text = "Kết nối ngay",
                        modifier = Modifier.weight(1f),
                        enabled = !busy && state !is AdbState.Connecting,
                        onClick = onConnect
                    )
                }
            }
        }

        HyperDivider()
        HyperIconRow(
            icon = Icons.Rounded.List,
            iconColor = HyperColors.Indigo,
            title = if (showManualPair) "Ẩn nhập tay Port & Mã" else "Nhập tay Port & Mã 6 số",
            onClick = onToggleManual
        )

        if (showManualPair) {
            HyperDivider(startIndent = 16.dp)
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "IP máy: $localIpsText",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = manualPort,
                        onValueChange = onManualPortChange,
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        label = { Text("Cổng ghép nối", fontSize = 12.sp) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                    )
                    OutlinedTextField(
                        value = manualCode,
                        onValueChange = onManualCodeChange,
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        label = { Text("Mã 6 số", fontSize = 12.sp) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                    )
                }
                HyperPrimaryButton(
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !busy && manualPort.isNotEmpty() && manualCode.length == 6,
                    onClick = onManualPairSubmit
                ) { Text("Xác nhận ghép nối", fontSize = 14.sp, fontWeight = FontWeight.Medium) }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = manualConnectPort,
                        onValueChange = onManualConnectPortChange,
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        label = { Text("Cổng kết nối 5 số", fontSize = 12.sp) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                    )
                    HyperPrimaryButton(
                        enabled = !busy && manualConnectPort.isNotEmpty(),
                        onClick = onManualConnectSubmit
                    ) { Text("Kết nối", fontSize = 14.sp) }
                }
            }
        }

        HyperDivider()
        if (state is AdbState.WaitingPairing) {
            HyperIconRow(
                icon = Icons.Rounded.Close,
                iconColor = HyperColors.Red,
                title = "Dừng chờ ghép nối",
                onClick = onStopPairing
            )
        } else {
            HyperIconRow(
                icon = Icons.Rounded.Notifications,
                iconColor = HyperColors.Teal,
                title = "Kiểu thông báo ứng dụng",
                onClick = onOpenNotifStyle
            )
        }
    }
}

private fun isDeveloperOptionsEnabled(context: Context): Boolean = runCatching {
    Settings.Global.getInt(
        context.contentResolver,
        Settings.Global.DEVELOPMENT_SETTINGS_ENABLED,
        0
    ) == 1
}.getOrDefault(false)

/**
 * Opens Developer Options when enabled, or automatically redirects to "About phone"
 * so the user can tap 7 times on OS version / Build number to unlock it first.
 */
private fun openDeveloperOrAboutPhone(context: Context): Boolean {
    val enabled = isDeveloperOptionsEnabled(context)
    val intents = if (enabled) {
        listOf(
            Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS),
            Intent(Settings.ACTION_DEVICE_INFO_SETTINGS),
            Intent(Settings.ACTION_SETTINGS)
        )
    } else {
        listOf(
            Intent(Settings.ACTION_DEVICE_INFO_SETTINGS),
            Intent(Settings.ACTION_SETTINGS)
        )
    }
    for (intent in intents) {
        if (runCatching { context.startActivity(intent) }.isSuccess) break
    }
    return enabled
}

private fun openNotificationSettings(context: Context) {
    val intents = listOf(
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
        Intent(Settings.ACTION_SETTINGS)
    )
    for (intent in intents) {
        if (runCatching { context.startActivity(intent) }.isSuccess) return
    }
}

private fun openHyperOsAutostart(context: Context) {
    val targets = listOf(
        ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
        ComponentName("com.miui.securitycenter", "com.miui.permcenter.permissions.PermissionsEditorActivity")
    )
    for (cn in targets) {
        if (runCatching { context.startActivity(Intent().setComponent(cn)) }.isSuccess) return
    }
    runCatching { context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
}

private fun openHyperOsBatterySaver(context: Context) {
    val intent = Intent().setComponent(
        ComponentName("com.miui.powerkeeper", "com.miui.powerkeeper.ui.hiddenappsconfig.HiddenAppsConfigActivity")
    )
    if (runCatching { context.startActivity(intent) }.isFailure) {
        runCatching { context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
    }
}

private fun openFcmDiagnostics(context: Context) {
    val dial = Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode("*#*#426#*#*")))
    runCatching { context.startActivity(dial) }
}

private fun openSystemLocaleSettings(context: Context) {
    val intents = listOf(
        Intent(Settings.ACTION_LOCALE_SETTINGS),
        Intent(Settings.ACTION_SETTINGS)
    )
    for (intent in intents) {
        if (runCatching { context.startActivity(intent) }.isSuccess) return
    }
}

private fun openCloudMediaSettings(context: Context): Boolean {
    val intents = listOf(
        Intent("android.provider.action.PICK_IMAGES_SETTINGS").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    )
    for (intent in intents) {
        if (runCatching { context.startActivity(intent) }.isSuccess) return true
    }
    return false
}
