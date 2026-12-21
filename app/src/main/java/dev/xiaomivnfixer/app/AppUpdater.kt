package dev.xiaomivnfixer.app

import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executor

data class UpdateInfo(
    val versionCode: Int,
    val versionName: String,
    val apkUrl: String,
    val sha256: String,
    val notes: String
)

data class UpdateCheckOutcome(
    val resolvedUrl: String,
    val update: UpdateInfo?,
    val switchedServer: Boolean
)

sealed interface SmartInstallResult {
    data object SilentAdbSucceeded : SmartInstallResult
    data class FallbackInstallerLaunched(val reason: String?) : SmartInstallResult
    data object NeedsUnknownSourcesPermission : SmartInstallResult
    data class SilentBlocked(val message: String) : SmartInstallResult
    data class Failed(val message: String) : SmartInstallResult
}

object AppUpdater {
    const val OTA_MDNS_SERVICE_TYPE = "_xiaomivn-ota._tcp"
    private const val PREFS_NAME = "updater_prefs"
    private const val KEY_SERVER_URL = "server_url"
    private const val KEY_AUTO_UPDATE = "auto_silent_update"
    private const val UPDATE_PUBLIC_SUBDIR = "XiaomiVNUpdate"

    private val _installStatus = MutableStateFlow<String?>(null)
    val installStatus: StateFlow<String?> = _installStatus.asStateFlow()

    private val _pendingConfirmIntent = MutableStateFlow<Intent?>(null)
    val pendingConfirmIntent: StateFlow<Intent?> = _pendingConfirmIntent.asStateFlow()

    fun reportInstallStatus(message: String?) {
        _installStatus.value = message
    }

    fun reportPendingConfirmIntent(intent: Intent?) {
        _pendingConfirmIntent.value = intent
    }

    fun isAutoUpdateEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_AUTO_UPDATE, true)

    fun setAutoUpdateEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_AUTO_UPDATE, enabled)
            .apply()
    }

    fun buildCandidateUrls(configuredUrl: String, defaultUrl: String, discoveredUrl: String? = null): List<String> {
        val out = LinkedHashSet<String>()
        FixerLogic.normalizeBaseUrl(configuredUrl)?.let { out.add(it) }
        FixerLogic.normalizeBaseUrl(defaultUrl)?.let { out.add(it) }
        discoveredUrl?.let { FixerLogic.normalizeBaseUrl(it) }?.let { out.add(it) }
        return out.toList()
    }

    fun getServerUrl(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString(KEY_SERVER_URL, BuildConfig.DEFAULT_UPDATE_URL)
            ?.trim()
            ?.ifEmpty { BuildConfig.DEFAULT_UPDATE_URL }
            ?: BuildConfig.DEFAULT_UPDATE_URL
    }

    fun setServerUrl(context: Context, url: String) {
        val normalized = FixerLogic.normalizeBaseUrl(url) ?: return
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_SERVER_URL, normalized)
            .apply()
    }

    private fun isLocalUrl(url: String): Boolean {
        val host = runCatching { URL(url).host.lowercase() }.getOrDefault("")
        return host == "localhost" || host == "127.0.0.1" || host.startsWith("192.168.") ||
            host.startsWith("10.") || host.endsWith(".local")
    }

    suspend fun checkUpdate(baseUrl: String, currentVersionCode: Int = BuildConfig.VERSION_CODE): Result<UpdateInfo?> =
        withContext(Dispatchers.IO) {
            runCatching {
                val cleanBase = FixerLogic.normalizeBaseUrl(baseUrl)
                    ?: error("Địa chỉ máy chủ không hợp lệ (phải bắt đầu bằng http:// hoặc https://)")
                val local = isLocalUrl(cleanBase)
                val conn = (URL("$cleanBase/version.json").openConnection() as HttpURLConnection).apply {
                    connectTimeout = if (local) 2500 else 8000
                    readTimeout = if (local) 3000 else 10000
                    instanceFollowRedirects = true
                    requestMethod = "GET"
                    setRequestProperty("User-Agent", "XiaomiVNFixer/${BuildConfig.VERSION_NAME}")
                }
                try {
                    val code = conn.responseCode
                    if (code != HttpURLConnection.HTTP_OK) {
                        error("Máy chủ trả về HTTP $code")
                    }
                    val body = conn.inputStream.bufferedReader().use { it.readText() }
                    val json = JSONObject(body)
                    val remoteCode = json.optInt("versionCode", 0)
                    val remoteName = json.optString("versionName", "").trim()
                    val apkPath = json.optString("apkUrl", "/XiaomiVNFixer.apk").trim()
                    val sha256 = json.optString("sha256", "").trim().lowercase()
                    val notes = json.optString("notes", "").trim()
                    if (remoteCode > currentVersionCode && remoteName.isNotEmpty()) {
                        UpdateInfo(
                            versionCode = remoteCode,
                            versionName = remoteName,
                            apkUrl = FixerLogic.resolveApkUrl(cleanBase, apkPath),
                            sha256 = sha256,
                            notes = notes
                        )
                    } else {
                        null
                    }
                } finally {
                    conn.disconnect()
                }
            }
        }

    suspend fun discoverOtaServerUrl(context: Context, timeoutMs: Long = 2500L): String? =
        withContext(Dispatchers.IO) {
            val nm = context.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return@withContext null
            val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            val lock = runCatching {
                wm?.createMulticastLock("xiaomi_vn_fixer_ota")?.apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }.getOrNull()

            val found = CompletableDeferred<String?>()
            val directExecutor = Executor { task -> runCatching { task.run() } }
            var infoCallback: Any? = null
            val listener = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(regType: String) = Unit
                override fun onDiscoveryStopped(serviceType: String) = Unit
                override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                    found.complete(null)
                }
                override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
                override fun onServiceLost(serviceInfo: NsdServiceInfo) = Unit
                override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                        val cb = object : NsdManager.ServiceInfoCallback {
                            override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) = Unit
                            override fun onServiceLost() = Unit
                            override fun onServiceInfoCallbackUnregistered() = Unit
                            override fun onServiceUpdated(updated: NsdServiceInfo) {
                                val host = PairingService.pickBestHost(updated.hostAddresses) ?: return
                                if (FixerLogic.isValidPort(updated.port)) {
                                    found.complete("http://$host:${updated.port}")
                                }
                            }
                        }
                        infoCallback = cb
                        runCatching { nm.registerServiceInfoCallback(serviceInfo, directExecutor, cb) }
                    } else {
                        @Suppress("DEPRECATION")
                        runCatching {
                            nm.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                                override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) = Unit
                                override fun onServiceResolved(resolved: NsdServiceInfo) {
                                    @Suppress("DEPRECATION")
                                    val host = resolved.host?.hostAddress ?: return
                                    if (FixerLogic.isValidPort(resolved.port)) {
                                        found.complete("http://$host:${resolved.port}")
                                    }
                                }
                            })
                        }
                    }
                }
            }
            try {
                nm.discoverServices(OTA_MDNS_SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
                withTimeoutOrNull(timeoutMs) { found.await() }
            } catch (_: Throwable) {
                null
            } finally {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    (infoCallback as? NsdManager.ServiceInfoCallback)?.let {
                        runCatching { nm.unregisterServiceInfoCallback(it) }
                    }
                }
                runCatching { nm.stopServiceDiscovery(listener) }
                runCatching { if (lock?.isHeld == true) lock.release() }
            }
        }

    /**
     * Checks configured URL first; if unreachable (e.g. Mac DHCP IP changed), falls back to
     * DEFAULT_UPDATE_URL and LAN mDNS discovery (`_xiaomivn-ota._tcp`), auto-saving the working URL.
     */
    suspend fun checkUpdateSmart(
        context: Context,
        configuredUrl: String,
        currentVersionCode: Int = BuildConfig.VERSION_CODE
    ): Result<UpdateCheckOutcome> {
        val cleanConfigured = FixerLogic.normalizeBaseUrl(configuredUrl)
        var lastErr: Throwable? = null

        val staticCandidates = buildCandidateUrls(configuredUrl, BuildConfig.DEFAULT_UPDATE_URL)
        for (candidate in staticCandidates) {
            val res = checkUpdate(candidate, currentVersionCode)
            if (res.isSuccess) {
                val switched = candidate != cleanConfigured
                if (switched) setServerUrl(context, candidate)
                return Result.success(UpdateCheckOutcome(candidate, res.getOrNull(), switched))
            }
            lastErr = res.exceptionOrNull()
        }

        val discovered = discoverOtaServerUrl(context)
        if (discovered != null && discovered !in staticCandidates) {
            val res = checkUpdate(discovered, currentVersionCode)
            if (res.isSuccess) {
                setServerUrl(context, discovered)
                return Result.success(UpdateCheckOutcome(discovered, res.getOrNull(), switchedServer = true))
            }
            lastErr = res.exceptionOrNull()
        }

        return Result.failure(lastErr ?: IllegalStateException("Không tìm thấy máy chủ cập nhật trong mạng Wi-Fi."))
    }

    suspend fun downloadAndVerify(
        context: Context,
        info: UpdateInfo,
        onProgress: suspend (Float) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
            val tempFile = File(updatesDir, "XiaomiVNFixer_downloading.apk")
            val finalFile = File(updatesDir, "XiaomiVNFixer.apk")

            val conn = (URL(info.apkUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10000
                readTimeout = 30000
                instanceFollowRedirects = true
                requestMethod = "GET"
                setRequestProperty("User-Agent", "XiaomiVNFixer/${BuildConfig.VERSION_NAME}")
            }
            try {
                if (conn.responseCode != HttpURLConnection.HTTP_OK) {
                    error("Tải APK thất bại (HTTP ${conn.responseCode})")
                }
                val totalBytes = conn.contentLengthLong
                val digest = MessageDigest.getInstance("SHA-256")
                var downloaded = 0L
                var lastPct = -1

                conn.inputStream.use { input ->
                    tempFile.outputStream().use { output ->
                        val buf = ByteArray(16 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            output.write(buf, 0, n)
                            digest.update(buf, 0, n)
                            downloaded += n
                            if (totalBytes > 0) {
                                val pct = ((downloaded * 100) / totalBytes).toInt().coerceIn(0, 100)
                                if (pct != lastPct) {
                                    lastPct = pct
                                    withContext(Dispatchers.Main) { onProgress(pct / 100f) }
                                }
                            }
                        }
                    }
                }

                // Basic APK/ZIP header check + SHA-256 verification.
                val header = tempFile.inputStream().use { s -> ByteArray(4).also { s.read(it) } }
                if (header.size < 4 || header[0] != 0x50.toByte() || header[1] != 0x4B.toByte()) {
                    tempFile.delete()
                    error("File tải về không phải APK hợp lệ")
                }
                if (info.sha256.isNotEmpty()) {
                    val actualHash = digest.digest().joinToString("") { "%02x".format(it) }
                    if (!actualHash.equals(info.sha256, ignoreCase = true)) {
                        tempFile.delete()
                        error("Lỗi kiểm tra mã SHA-256 — file tải bị hỏng")
                    }
                }
                if (finalFile.exists()) finalFile.delete()
                if (!tempFile.renameTo(finalFile)) {
                    tempFile.copyTo(finalFile, overwrite = true)
                    tempFile.delete()
                }
                withContext(Dispatchers.Main) { onProgress(1f) }
                finalFile
            } finally {
                conn.disconnect()
            }
        }
    }

    /**
     * Copies the verified APK into public `Download/XiaomiVNUpdate/` via MediaStore so local ADB
     * (`uid=2000`) can stage and silently install it without storage permissions.
     */
    private fun exportUpdateForAdb(context: Context, apkFile: File): String? = runCatching {
        val displayName = "XiaomiVNFixer_update.apk"
        val publicDir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            UPDATE_PUBLIC_SUBDIR
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val relPath = "${Environment.DIRECTORY_DOWNLOADS}/$UPDATE_PUBLIC_SUBDIR/"
            runCatching {
                resolver.delete(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    "${MediaStore.Downloads.DISPLAY_NAME}=? AND ${MediaStore.Downloads.RELATIVE_PATH}=?",
                    arrayOf(displayName, relPath)
                )
            }
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, displayName)
                put(MediaStore.Downloads.MIME_TYPE, "application/vnd.android.package-archive")
                put(MediaStore.Downloads.RELATIVE_PATH, relPath)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return@runCatching null
            resolver.openOutputStream(uri)?.use { out ->
                apkFile.inputStream().use { input -> input.copyTo(out) }
            } ?: return@runCatching null
            return@runCatching File(publicDir, displayName).absolutePath
        }
        publicDir.mkdirs()
        val dst = File(publicDir, displayName)
        apkFile.copyTo(dst, overwrite = true)
        dst.absolutePath
    }.getOrNull()

    /**
     * Tries 100% silent self-install over built-in Local ADB first (zero MIUI scan, auto-relaunches app).
     * If ADB isn't connected or Xiaomi blocks "Install via USB", falls back to PackageInstaller Session API
     * when [allowUiFallback] is true.
     */
    suspend fun installSmart(
        context: Context,
        apkFile: File,
        allowUiFallback: Boolean
    ): SmartInstallResult {
        var adbBlockedNote: String? = null
        val devOn = runCatching {
            Settings.Global.getInt(context.contentResolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1
        }.getOrDefault(false)

        if (LocalAdbManager.state.value !is AdbState.Connected && devOn) {
            LocalAdbManager.autoConnect(context, silent = true)
        }

        if (LocalAdbManager.state.value is AdbState.Connected) {
            val publicPath = withContext(Dispatchers.IO) { exportUpdateForAdb(context, apkFile) }
            if (publicPath != null) {
                val res = LocalAdbManager.silentSelfInstallApk(publicPath, context.packageName)
                if (res.exitCode == 0 || res.output.contains("Success", ignoreCase = true)) {
                    return SmartInstallResult.SilentAdbSucceeded
                }
                adbBlockedNote = if (res.output.contains("USER_RESTRICTED", ignoreCase = true) ||
                    res.output.contains("CANCELED", ignoreCase = true)
                ) {
                    "Xiaomi chặn cài ngầm vì chưa bật 'Cài đặt qua USB' (Install via USB) trong Tùy chọn nhà phát triển."
                } else {
                    "Cài ngầm ADB thất bại (${res.output.take(120)})."
                }
            }
        }

        if (!allowUiFallback) {
            return SmartInstallResult.SilentBlocked(
                adbBlockedNote ?: "Cần bật Gỡ lỗi không dây & 'Cài đặt qua USB' để tự cập nhật im lặng."
            )
        }

        val launched = launchInstall(context, apkFile)
        return if (launched) {
            SmartInstallResult.FallbackInstallerLaunched(adbBlockedNote)
        } else {
            SmartInstallResult.NeedsUnknownSourcesPermission
        }
    }

    /**
     * Installs an in-place update using Android's official PackageInstaller Session API
     * (sets USER_ACTION_NOT_REQUIRED on Android 12+ so self-updates avoid the full sideload wizard
     * after the first self-install), falling back to ACTION_VIEW if session creation fails.
     * Returns false if the user must first enable "Install unknown apps" for this app.
     */
    suspend fun launchInstall(context: Context, apkFile: File): Boolean = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            val permIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            withContext(Dispatchers.Main) { runCatching { context.startActivity(permIntent) } }
            return@withContext false
        }

        val sessionOk = runCatching {
            val installer = context.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(context.packageName)
                setSize(apkFile.length())
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    setPackageSource(PackageInstaller.PACKAGE_SOURCE_LOCAL_FILE)
                }
            }
            val sessionId = installer.createSession(params)
            installer.openSession(sessionId).use { session ->
                session.openWrite("base.apk", 0, apkFile.length()).use { out ->
                    apkFile.inputStream().use { input -> input.copyTo(out) }
                    session.fsync(out)
                }
                val callbackIntent = Intent(context, UpdateInstallReceiver::class.java)
                val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                } else {
                    PendingIntent.FLAG_UPDATE_CURRENT
                }
                val pending = PendingIntent.getBroadcast(context, sessionId, callbackIntent, flags)
                session.commit(pending.intentSender)
            }
            true
        }.getOrDefault(false)

        if (sessionOk) return@withContext true

        // Fallback to standard ACTION_VIEW if PackageInstaller session failed on a customized ROM.
        withContext(Dispatchers.Main) {
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                apkFile
            )
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { context.startActivity(installIntent) }.isSuccess
        }
    }
}
