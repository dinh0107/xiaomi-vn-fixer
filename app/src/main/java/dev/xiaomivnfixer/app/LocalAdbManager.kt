package dev.xiaomivnfixer.app

import android.content.Context
import android.content.res.Configuration
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.LocaleList
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import io.github.muntashirakon.adb.AdbPairingRequiredException
import io.github.muntashirakon.adb.AdbStream
import io.github.muntashirakon.adb.android.AndroidUtils
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicReference
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.File
import java.math.BigInteger
import java.net.Inet4Address
import java.net.NetworkInterface
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.cert.Certificate
import java.security.cert.CertificateFactory
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Date
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit

sealed interface AdbState {
    data object Disconnected : AdbState
    data class WaitingPairing(val discoveredPort: Int? = null) : AdbState
    data object Connecting : AdbState
    data class Connected(val host: String) : AdbState
    data class NeedsPairing(val message: String) : AdbState
    data class Error(val message: String) : AdbState
}

data class ShellResult(val exitCode: Int, val output: String) {
    val ok: Boolean
        get() = exitCode == 0 && !FixerLogic.isSecurityDenial(output)
}

private class KeyStoreAdbManager(context: Context) : AbsAdbConnectionManager() {
    private val privateKey: PrivateKey
    private val certificate: Certificate

    init {
        setApi(Build.VERSION.SDK_INT)
        setTimeout(10, TimeUnit.SECONDS)
        setThrowOnUnauthorised(true)

        val keyFile = File(context.filesDir, "adb_key.pk8")
        val certFile = File(context.filesDir, "adb_cert.der")

        val loaded = if (keyFile.exists() && certFile.exists()) {
            runCatching {
                val kf = KeyFactory.getInstance("RSA")
                val pk = kf.generatePrivate(PKCS8EncodedKeySpec(keyFile.readBytes()))
                val cf = CertificateFactory.getInstance("X.509")
                val crt = certFile.inputStream().use { cf.generateCertificate(it) }
                pk to crt
            }.getOrNull()
        } else {
            null
        }

        if (loaded != null) {
            privateKey = loaded.first
            certificate = loaded.second
        } else {
            val kpg = KeyPairGenerator.getInstance("RSA")
            kpg.initialize(2048)
            val kp = kpg.generateKeyPair()
            val now = Date()
            val expiry = Date(now.time + 10L * 365 * 24 * 60 * 60 * 1000)
            val dn = X500Name("CN=XiaomiVNFixer")
            val builder = JcaX509v3CertificateBuilder(
                dn,
                BigInteger.valueOf(System.currentTimeMillis()),
                now,
                expiry,
                dn,
                kp.public
            )
            val signer = JcaContentSignerBuilder("SHA256withRSA").build(kp.private)
            val crt = JcaX509CertificateConverter().getCertificate(builder.build(signer))

            keyFile.writeBytes(kp.private.encoded)
            certFile.writeBytes(crt.encoded)
            privateKey = kp.private
            certificate = crt
        }
    }

    override fun getPrivateKey(): PrivateKey = privateKey
    override fun getCertificate(): Certificate = certificate
    override fun getDeviceName(): String = "XiaomiVNFixer"
}

object LocalAdbManager {
    private val _state = MutableStateFlow<AdbState>(AdbState.Disconnected)
    val state: StateFlow<AdbState> = _state.asStateFlow()

    private val execMutex = Mutex()
    @Volatile
    private var manager: KeyStoreAdbManager? = null

    private fun getOrCreate(context: Context): KeyStoreAdbManager {
        return manager ?: synchronized(this) {
            manager ?: KeyStoreAdbManager(context.applicationContext).also { manager = it }
        }
    }

    fun setWaitingPairing(port: Int?) {
        if (_state.value !is AdbState.Connected) {
            _state.value = AdbState.WaitingPairing(port)
        }
    }

    fun markDisconnectedIfNotConnected() {
        val current = _state.value
        if (current is AdbState.WaitingPairing) {
            _state.value = AdbState.Disconnected
        }
    }

    fun getLocalIpv4Addresses(): List<String> {
        val result = LinkedHashSet<String>()
        runCatching {
            val ifaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching
            while (ifaces.hasMoreElements()) {
                val iface = ifaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        addr.hostAddress?.takeIf { it.isNotBlank() }?.let { result.add(it) }
                    }
                }
            }
        }
        result.add("127.0.0.1")
        return result.toList()
    }

    private suspend fun discoverConnectEndpoint(context: Context, timeoutMs: Long): Pair<String, Int>? {
        val nm = context.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return null
        val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val lock = runCatching {
            wm?.createMulticastLock("xiaomi_vn_fixer_connect")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        }.getOrNull()

        val localIps = getLocalIpv4Addresses().toSet()
        val found = CompletableDeferred<Pair<String, Int>?>()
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
                            val host = PairingService.pickBestHost(updated.hostAddresses) ?: "127.0.0.1"
                            if (FixerLogic.isValidPort(updated.port) && (host in localIps || localIps.size <= 1)) {
                                found.complete(host to updated.port)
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
                                val host = resolved.host?.hostAddress ?: "127.0.0.1"
                                if (FixerLogic.isValidPort(resolved.port) && (host in localIps || localIps.size <= 1)) {
                                    found.complete(host to resolved.port)
                                }
                            }
                        })
                    }
                }
            }
        }
        return try {
            nm.discoverServices("_adb-tls-connect._tcp", NsdManager.PROTOCOL_DNS_SD, listener)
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

    private fun tryConnectCandidates(mgr: KeyStoreAdbManager, hosts: List<String>, port: Int): Pair<Boolean, Throwable?> {
        var lastErr: Throwable? = null
        for (h in hosts.distinct()) {
            try {
                if (mgr.connect(h, port)) return true to null
            } catch (e: Throwable) {
                lastErr = e
            }
        }
        return false to lastErr
    }

    private suspend fun connectBestEffort(context: Context, mgr: KeyStoreAdbManager): Pair<Boolean, Throwable?> {
        val discovered = discoverConnectEndpoint(context, 4000L)
        if (discovered != null) {
            val (host, port) = discovered
            val candidates = listOf(host) + getLocalIpv4Addresses()
            val (ok, err) = tryConnectCandidates(mgr, candidates, port)
            if (ok) return true to null
            if (err is AdbPairingRequiredException) throw err
        }
        val fallbackHost = getLocalIpv4Addresses().firstOrNull()
            ?: runCatching { AndroidUtils.getHostIpAddress(context) }.getOrNull()
            ?: "127.0.0.1"
        mgr.setHostAddress(fallbackHost)
        return try {
            mgr.autoConnect(context.applicationContext, 4000L) to null
        } catch (e: AdbPairingRequiredException) {
            throw e
        } catch (e: Throwable) {
            false to e
        }
    }

    suspend fun connectDirect(context: Context, port: Int): Result<String> = withContext(Dispatchers.IO) {
        if (!FixerLogic.isValidPort(port)) {
            return@withContext Result.failure(IllegalArgumentException("Cổng kết nối không hợp lệ: $port"))
        }
        execMutex.withLock {
            val mgr = getOrCreate(context)
            if (mgr.isConnected) {
                _state.value = AdbState.Connected(mgr.hostAddress ?: "127.0.0.1")
                return@withLock Result.success("Đã kết nối sẵn.")
            }
            _state.value = AdbState.Connecting
            val hosts = getLocalIpv4Addresses()
            val (ok, err) = tryConnectCandidates(mgr, hosts, port)
            if (ok) {
                val connectedHost = mgr.hostAddress ?: hosts.first()
                _state.value = AdbState.Connected(connectedHost)
                Result.success("Đã kết nối thành công tới $connectedHost:$port")
            } else {
                val detail = when (err) {
                    is AdbPairingRequiredException -> "Máy chưa ghép nối 6 số — hãy ghép nối trước rồi mới kết nối."
                    else -> "Không kết nối được cổng $port (đã thử ${hosts.joinToString(", ")}): ${err?.message ?: "Từ chối kết nối — kiểm tra đúng cổng ở màn hình chính Gỡ lỗi không dây"}"
                }
                _state.value = AdbState.Error(detail)
                Result.failure(err ?: IllegalStateException(detail))
            }
        }
    }

    suspend fun autoConnect(context: Context, silent: Boolean = false): Boolean = withContext(Dispatchers.IO) {
        execMutex.withLock {
            val mgr = getOrCreate(context)
            if (mgr.isConnected) {
                _state.value = AdbState.Connected(mgr.hostAddress ?: "127.0.0.1")
                return@withLock true
            }
            if (!silent) _state.value = AdbState.Connecting
            try {
                val (ok, err) = connectBestEffort(context, mgr)
                if (ok) {
                    _state.value = AdbState.Connected(mgr.hostAddress ?: "127.0.0.1")
                    true
                } else {
                    if (!silent) {
                        val extra = err?.message?.let { "\nChi tiết: $it" }.orEmpty()
                        _state.value = AdbState.NeedsPairing(
                            "Không tự tìm được cổng Gỡ lỗi không dây. Hãy bật 'Wireless debugging' hoặc bấm 'Nhập tay Port' điền cổng 5 số ở màn hình chính Gỡ lỗi không dây.$extra"
                        )
                    } else if (_state.value !is AdbState.Connected) {
                        _state.value = AdbState.Disconnected
                    }
                    false
                }
            } catch (_: AdbPairingRequiredException) {
                if (!silent) {
                    _state.value = AdbState.NeedsPairing("Máy chưa ghép nối lần đầu. Bấm 'Ghép nối mã 6 số' bên dưới.")
                }
                false
            } catch (t: Throwable) {
                if (!silent) {
                    _state.value = AdbState.Error("Lỗi kết nối ADB: ${t.message ?: t.javaClass.simpleName}")
                }
                false
            }
        }
    }

    suspend fun pairAndConnect(
        context: Context,
        host: String?,
        port: Int,
        code: String
    ): Result<String> = withContext(Dispatchers.IO) {
        val cleanCode = code.trim()
        if (!FixerLogic.isValidPort(port)) {
            return@withContext Result.failure(IllegalArgumentException("Cổng (Port) không hợp lệ: $port"))
        }
        if (!FixerLogic.isValidPairingCode(cleanCode)) {
            return@withContext Result.failure(IllegalArgumentException("Mã ghép nối phải gồm đúng 6 chữ số"))
        }
        execMutex.withLock {
            val mgr = getOrCreate(context)
            _state.value = AdbState.Connecting
            runCatching {
                val candidates = (listOfNotNull(host?.takeIf { it.isNotBlank() }) + getLocalIpv4Addresses()).distinct()
                var paired = false
                val errLog = mutableListOf<String>()
                for (h in candidates) {
                    try {
                        if (mgr.pair(h, port, cleanCode)) {
                            paired = true
                            break
                        }
                    } catch (e: Throwable) {
                        errLog.add("$h:$port → ${e.message ?: e.javaClass.simpleName}")
                    }
                }
                if (!paired) {
                    val detail = errLog.joinToString(" | ").ifEmpty { "Sai mã 6 số hoặc cổng đã hết hạn" }
                    error("Ghép nối thất bại ($detail)")
                }
                val (connected, connErr) = connectBestEffort(context, mgr)
                if (connected) {
                    _state.value = AdbState.Connected(mgr.hostAddress ?: candidates.first())
                    "Ghép nối & kết nối thành công!"
                } else {
                    _state.value = AdbState.Disconnected
                    val why = connErr?.message?.let { " ($it)" }.orEmpty()
                    "Đã ghép nối xong! Bấm 'Kết nối ngay' hoặc nhập 'Cổng kết nối (5 số)' ở màn hình chính Gỡ lỗi không dây.$why"
                }
            }.onFailure { err ->
                _state.value = AdbState.Error("Ghép nối lỗi: ${err.message ?: err.javaClass.simpleName}")
            }
        }
    }

    suspend fun disconnect() = withContext(Dispatchers.IO) {
        execMutex.withLock {
            runCatching { manager?.disconnect() }
            _state.value = AdbState.Disconnected
        }
    }

    suspend fun shell(command: String, timeoutMs: Long = 15_000L): ShellResult = withContext(Dispatchers.IO) {
        execMutex.withLock {
            val mgr = manager
            if (mgr == null || !mgr.isConnected) {
                _state.value = AdbState.Disconnected
                return@withLock ShellResult(-1, "ADB chưa kết nối")
            }
            val activeStream = AtomicReference<AdbStream?>(null)
            try {
                // Raw openStream("shell:...") avoids LocalServices.SHELL double-quoting spaced commands,
                // and stopping at our __RC sentinel avoids libadb-android 3.1.1's mPendingClose read deadlock.
                val fullCmd = "$command; __xvf_rc=\$?; echo; echo ${FixerLogic.EXIT_MARKER}\$__xvf_rc"
                val raw = withTimeoutOrNull(timeoutMs) {
                    runInterruptible(Dispatchers.IO) {
                        val stream = mgr.openStream("shell:$fullCmd")
                        activeStream.set(stream)
                        stream.use { s -> readUntilSentinelOrClose(s) }
                    }
                }
                if (raw == null) {
                    runCatching { activeStream.getAndSet(null)?.close() }
                    return@withLock ShellResult(-2, "Quá thời gian phản hồi lệnh ADB (${timeoutMs / 1000}s)")
                }
                val (code, body) = FixerLogic.parseShellOutput(raw)
                ShellResult(code, body)
            } catch (t: Throwable) {
                runCatching { activeStream.getAndSet(null)?.close() }
                val msg = t.message ?: t.javaClass.simpleName
                if (!mgr.isConnected) {
                    runCatching { mgr.disconnect() }
                    _state.value = AdbState.Disconnected
                }
                ShellResult(-1, msg)
            } finally {
                runCatching { activeStream.getAndSet(null)?.close() }
            }
        }
    }

    // Works around two libadb-android 3.1.1 AdbStream.read() bugs:
    // 1) mPendingClose leaves mIsClosed=false when CLSE arrives before the last chunk is read, deadlocking the next read().
    // 2) Normal EOF throws IOException("Stream closed.") instead of returning -1.
    private fun readUntilSentinelOrClose(s: AdbStream): String {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(65536)
        while (true) {
            val n = try {
                s.read(buf, 0, buf.size)
            } catch (e: java.io.IOException) {
                if (s.isClosed) -1 else throw e
            }
            if (n < 0) break
            out.write(buf, 0, n)
            if (FixerLogic.hasCompleteExitSentinel(out.toString(Charsets.UTF_8.name()))) {
                break
            }
        }
        return out.toString(Charsets.UTF_8.name())
    }

    suspend fun getStatusSummary(): Map<String, String> {
        val script = listOf(
            "echo manufacturer=\$(getprop ro.product.manufacturer)",
            "echo brand=\$(getprop ro.product.brand)",
            "echo model=\$(getprop ro.product.marketname)",
            "echo fallback_model=\$(getprop ro.product.model)",
            "echo hyperos=\$(getprop ro.mi.os.version.name)",
            "echo miui=\$(getprop ro.miui.ui.version.name)",
            "echo sdk=\$(getprop ro.build.version.sdk)",
            "echo locales=\$(settings get system system_locales)",
            "echo persist_locale=\$(getprop persist.sys.locale)",
            "echo freezer=\$(settings get global cached_apps_freezer)",
            "echo doze_deep=\$(dumpsys deviceidle enabled deep 2>/dev/null | head -n 1)",
            "echo doze_light=\$(dumpsys deviceidle enabled light 2>/dev/null | head -n 1)",
            "echo sleep_net=\$(settings get system cloud_sleepmode_networkpolicy_enabled 2>/dev/null)",
            "echo smart_intercept=\$(settings get system perf_power_intercept_enable 2>/dev/null)",
            "echo millet=\$(settings get system MILLET_NO_RESTRICT_APP)",
            "echo pk_write=\$(cmd appops get com.miui.powerkeeper WRITE_SETTINGS 2>/dev/null | head -n 1)",
            "echo cloud_providers=\$(device_config get mediaprovider allowed_cloud_providers 2>/dev/null | head -n 1)",
            "echo fcm_connected=\$(dumpsys activity service com.google.android.gms/.gcm.GcmService 2>/dev/null | grep -m1 'Is client connected:' | awk '{print \$NF}')"
        ).joinToString("; ")
        val map = FixerLogic.parseKeyValues(shell(script).output).toMutableMap()
        if (map["model"].isNullOrBlank()) {
            map["model"] = map["fallback_model"].orEmpty()
        }
        return map
    }

    suspend fun getMilletNoRestrictPackages(): Set<String> {
        val raw = shell("settings get system MILLET_NO_RESTRICT_APP").output
        return FixerLogic.parseMilletList(raw)
    }

    suspend fun updateMilletNoRestrict(
        add: Iterable<String> = emptyList(),
        remove: Iterable<String> = emptyList()
    ): ShellResult {
        val existingRes = shell("settings get system MILLET_NO_RESTRICT_APP")
        if (!existingRes.ok) return existingRes
        val merged = FixerLogic.mergeMilletList(existingRes.output, add = add, remove = remove)
        return when {
            merged.isNotEmpty() -> shell("settings put system MILLET_NO_RESTRICT_APP '$merged'")
            add.iterator().hasNext() -> ShellResult(-1, "Không có gói hợp lệ để ghi MILLET")
            else -> shell("settings delete system MILLET_NO_RESTRICT_APP")
        }
    }

    suspend fun updatePowerAlarmWhitelist(
        add: Iterable<String> = emptyList(),
        remove: Iterable<String> = emptyList()
    ): ShellResult {
        val existingRes = shell("settings get system power_alarm_white_list")
        if (!existingRes.ok) return existingRes
        val merged = FixerLogic.mergeCommaTokens(existingRes.output, add = add, remove = remove)
        return if (merged.isEmpty()) {
            ShellResult(0, "SKIP")
        } else {
            shell("settings put system power_alarm_white_list '$merged'")
        }
    }

    suspend fun setPowerKeeperRestricted(restrict: Boolean): ShellResult {
        val hasPk = shell("pm path com.miui.powerkeeper >/dev/null 2>&1").exitCode == 0
        if (!hasPk) return ShellResult(0, "SKIP")
        val mode = if (restrict) "deny" else "allow"
        val cmd = FixerLogic.POWERKEEPER_RESTRICT_OPS.joinToString("; ") { op ->
            "cmd appops set com.miui.powerkeeper $op $mode"
        }
        return shell(cmd)
    }

    /**
     * Unlocks Google Photos as a Cloud Media Provider in Android 13+ Photo Picker across Xiaomi China ROMs
     * using sticky `device_config override` (falling back to `put` on older Android 13/14 builds).
     */
    suspend fun enableGooglePhotosCloudPicker(installedPackages: Set<String>): ShellResult {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return ShellResult(1, "Cần Android 13 trở lên để dùng trình chọn ảnh đám mây.")
        }
        if (FixerLogic.GOOGLE_PHOTOS_PACKAGE !in installedPackages) {
            return ShellResult(1, "Chưa cài Google Photos — hãy cài Google Photos từ CH Play trước.")
        }
        val existing = shell("device_config get mediaprovider allowed_cloud_providers 2>/dev/null").output
        val merged = FixerLogic.mergeCloudProviders(existing, installedPackages)
        // Use sticky override first because HyperOS resets plain `device_config put` within ~100ms.
        val applyRes = shell(
            "device_config override mediaprovider allowed_cloud_providers '$merged' 2>/dev/null " +
                "|| device_config put mediaprovider allowed_cloud_providers '$merged'"
        )
        val verified = shell("device_config get mediaprovider allowed_cloud_providers 2>/dev/null").output
        // Ensure Google Photos itself can sync & download smoothly in background.
        applyAppKeepAlive(FixerLogic.GOOGLE_PHOTOS_PACKAGE, allow = true, tryMiuiOps = true)
        updateMilletNoRestrict(add = listOf(FixerLogic.GOOGLE_PHOTOS_PACKAGE))
        return if (FixerLogic.isGooglePhotosCloudAllowed(verified)) {
            ShellResult(0, verified)
        } else {
            ShellResult(if (applyRes.ok) 1 else applyRes.exitCode, applyRes.output.ifEmpty { "ROM từ chối ghi cấu hình Cloud Picker." })
        }
    }

    /** Sends standard GMS heartbeat broadcasts to reconnect dropped FCM tunnels and checks live status. */
    suspend fun wakeAndCheckFcm(): Boolean {
        shell(
            "am broadcast -a com.google.android.intent.action.GTALK_HEARTBEAT >/dev/null 2>&1; " +
                "am broadcast -a com.google.android.intent.action.MCS_HEARTBEAT >/dev/null 2>&1; " +
                "am broadcast -a com.google.android.gms.gcm.ACTION_CHECK_QUEUE -p com.google.android.gms >/dev/null 2>&1"
        )
        kotlinx.coroutines.delay(1500L)
        val status = shell(
            "dumpsys activity service com.google.android.gms/.gcm.GcmService 2>/dev/null | grep -m1 'Is client connected:' | awk '{print \$NF}'"
        ).output.trim()
        return status.equals("true", ignoreCase = true)
    }

    suspend fun listPackages(thirdPartyOnly: Boolean): Set<String> {
        val cmd = if (thirdPartyOnly) "pm list packages -3" else "pm list packages"
        return FixerLogic.parsePackageList(shell(cmd).output)
    }

    suspend fun getDeviceIdleWhitelist(): Set<String> =
        FixerLogic.parseDeviceIdleWhitelist(shell("dumpsys deviceidle whitelist").output)

    suspend fun setSystemLocales(context: Context, localeTags: String): ShellResult {
        if (!FixerLogic.isValidSystemLocales(localeTags)) {
            return ShellResult(-1, "Mã ngôn ngữ không hợp lệ")
        }
        // Grant CHANGE_CONFIGURATION to ourselves over local ADB so LocalePicker can update live framework locale.
        shell("pm grant ${context.packageName} android.permission.CHANGE_CONFIGURATION")

        val localeList = LocaleList.forLanguageTags(localeTags)
        val liveOk = runCatching {
            val clazz = Class.forName("com.android.internal.app.LocalePicker")
            val method = clazz.getMethod("updateLocales", LocaleList::class.java)
            method.invoke(null, localeList)
            true
        }.getOrElse {
            runCatching {
                val amClass = Class.forName("android.app.ActivityManager")
                val am = amClass.getMethod("getService").invoke(null) ?: error("ActivityManager null")
                val cfg = am.javaClass.getMethod("getConfiguration").invoke(am) as Configuration
                cfg.setLocales(localeList)
                runCatching { Configuration::class.java.getField("userSetLocale").setBoolean(cfg, true) }
                val updatePersistent = am.javaClass.methods.firstOrNull {
                    it.name == "updatePersistentConfiguration" && it.parameterTypes.size == 1
                }
                if (updatePersistent != null) {
                    updatePersistent.invoke(am, cfg)
                } else {
                    am.javaClass.getMethod("updateConfiguration", Configuration::class.java).invoke(am, cfg)
                }
                true
            }.getOrDefault(false)
        }

        val settingRes = shell("settings put system system_locales $localeTags")
        return when {
            liveOk && settingRes.ok -> ShellResult(0, "$localeTags (áp dụng trực tiếp ✓)")
            liveOk -> ShellResult(0, "$localeTags (đã áp dụng trực tiếp)")
            settingRes.ok -> ShellResult(0, "$localeTags (khởi động lại máy để áp dụng)")
            else -> settingRes
        }
    }

    suspend fun setAppLocale(pkg: String, tag: String): ShellResult {
        if (!FixerLogic.isValidPackage(pkg) || !FixerLogic.isValidAppLocale(tag)) {
            return ShellResult(-1, "Tham số không hợp lệ")
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return ShellResult(0, "SKIP_SDK")
        }
        return shell("cmd locale set-app-locales $pkg --locales $tag")
    }

    suspend fun applySystemKeepAlive(enable: Boolean): Pair<Boolean, Boolean> {
        val cmds = if (enable) {
            listOf(
                "dumpsys deviceidle disable deep",
                "dumpsys deviceidle disable light",
                "settings put system perf_power_intercept_enable false",
                "settings put system perf_power_freeze_enable false",
                "settings put system cloud_sleepmode_networkpolicy_enabled off",
                "settings put system cloud_memFreeze_control 0",
                "settings put system POWER_SAVE_PRE_HIDE_MODE normal",
                "device_config set_sync_disabled_for_tests persistent",
                "device_config put activity_manager max_phantom_processes 2147483647",
                "settings put global cached_apps_freezer disabled",
                "settings put global settings_enable_monitor_phantom_procs false",
                "settings put secure qs_media_resumption 0"
            )
        } else {
            listOf(
                "dumpsys deviceidle enable",
                "settings delete system perf_power_intercept_enable",
                "settings delete system perf_power_freeze_enable",
                "settings put system cloud_sleepmode_networkpolicy_enabled on",
                "settings put system cloud_memFreeze_control 1",
                "settings put system POWER_SAVE_PRE_HIDE_MODE enhance",
                "device_config set_sync_disabled_for_tests none",
                "settings put global cached_apps_freezer default",
                "settings put global settings_enable_monitor_phantom_procs true",
                "settings put secure qs_media_resumption 1"
            )
        }
        // Run all system flags in one shell stream so Step 1 finishes in <1s without multi-stream stall risk.
        val script = buildString {
            append("ok=0; sec=0; ")
            for (c in cmds) {
                append("out=\$($c 2>&1); rc=\$?; ")
                append("if [ \$rc -eq 0 ]; then ok=\$((ok+1)); ")
                append("else case \"\$out\" in *SecurityException*|*Permission*denial*) sec=1 ;; esac; fi; ")
            }
            append("echo SYS_OK=\$ok; echo SYS_SEC=\$sec")
        }
        val r = shell(script, timeoutMs = 20_000L)
        val kv = FixerLogic.parseKeyValues(r.output)
        val okCount = kv["SYS_OK"]?.toIntOrNull() ?: 0
        val secDenied = kv["SYS_SEC"] == "1" || FixerLogic.isSecurityDenial(r.output)
        return (okCount > 0) to secDenied
    }

    suspend fun applyBatchAppLocales(
        packages: List<String>,
        localeTag: String,
        onProgress: suspend (done: Int, total: Int) -> Unit = { _, _ -> }
    ): Pair<Int, Boolean> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || packages.isEmpty()) {
            return 0 to false
        }
        var okTotal = 0
        var processed = 0
        var secDenied = false
        for (chunk in packages.chunked(20)) {
            val r = shell(FixerLogic.buildBatchLocaleCommand(chunk, localeTag))
            okTotal += FixerLogic.parseBatchOkCount(r.output)
            if (FixerLogic.isSecurityDenial(r.output)) secDenied = true
            processed += chunk.size
            withContext(Dispatchers.Main) { onProgress(processed, packages.size) }
        }
        return okTotal to secDenied
    }

    suspend fun applyBatchAppKeepAlive(
        packages: List<String>,
        allow: Boolean,
        tryMiuiOps: Boolean,
        onProgress: suspend (done: Int, total: Int) -> Unit = { _, _ -> }
    ): Triple<Int, Boolean, Boolean> {
        if (packages.isEmpty()) return Triple(0, false, false)

        // Probe MIUI vendor op once instead of failing twice per app.
        var includeMiui = false
        var miuiBlocked = false
        if (allow && tryMiuiOps) {
            val probe = shell("cmd appops set ${packages.first()} 10008 allow")
            if (probe.ok) {
                includeMiui = true
            } else {
                miuiBlocked = true
            }
        }

        var okTotal = 0
        var processed = 0
        var secDenied = false
        for (chunk in packages.chunked(8)) {
            val r = shell(FixerLogic.buildBatchKeepAliveCommand(chunk, allow, includeMiui))
            okTotal += FixerLogic.parseBatchOkCount(r.output)
            if (FixerLogic.isSecurityDenial(r.output)) secDenied = true
            processed += chunk.size
            withContext(Dispatchers.Main) { onProgress(processed, packages.size) }
        }
        return Triple(okTotal, secDenied, miuiBlocked)
    }

    suspend fun applyAppKeepAlive(pkg: String, allow: Boolean, tryMiuiOps: Boolean): String {
        if (!FixerLogic.isValidPackage(pkg)) return "ERR"
        val (okCount, secDenied, miuiBlocked) = applyBatchAppKeepAlive(listOf(pkg), allow, tryMiuiOps)
        return when {
            secDenied -> "ERR_SECURITY"
            okCount == 0 -> "ERR"
            miuiBlocked -> "OK_NO_AUTOSTART"
            else -> "OK"
        }
    }

    private val SAFE_PATH_RE = Regex("^[A-Za-z0-9/_.-]{4,240}$")

    /**
     * Builds a detached (`setsid`) shell script that silently installs [publicApkPath] via `pm install`,
     * tags [packageName] as its own installer (`-i`), cleans up, and auto-relaunches MainActivity.
     * Foreground `wait` returns immediate error output if Xiaomi blocks Install via USB without killing the app.
     */
    fun buildSilentInstallCommand(publicApkPath: String, packageName: String): String? {
        if (!SAFE_PATH_RE.matches(publicApkPath) || !FixerLogic.isValidPackage(packageName)) return null
        val tmp = "/data/local/tmp/xiaomi_vn_update.apk"
        val log = "/data/local/tmp/xiaomi_vn_ota.log"
        val worker = "cp $publicApkPath $tmp || { echo COPY_FAILED > $log; exit 2; }; " +
            "SIZE=\$(stat -c %s $tmp); " +
            "OUT=\$(pm install -r -t -i $packageName -S \"\$SIZE\" < $tmp 2>&1); RC=\$?; " +
            "rm -f $tmp $publicApkPath; " +
            "echo \"\$OUT\" > $log; " +
            "if [ \"\$RC\" -eq 0 ]; then am start -n $packageName/.MainActivity >/dev/null 2>&1; fi; " +
            "exit \"\$RC\""
        return "rm -f $log; setsid sh -c '$worker' </dev/null >/dev/null 2>&1 & PID=\$!; " +
            "wait \"\$PID\"; WRC=\$?; cat $log 2>/dev/null; rm -f $log; (exit \"\$WRC\")"
    }

    suspend fun silentSelfInstallApk(publicApkPath: String, packageName: String): ShellResult {
        val cmd = buildSilentInstallCommand(publicApkPath, packageName)
            ?: return ShellResult(1, "INVALID_PATH")
        return shell(cmd)
    }

    suspend fun restartSafeUiApps(installed: Set<String>) {
        val targets = FixerLogic.SAFE_RESTART_UI_PACKAGES.filter { it in installed }
        if (targets.isEmpty()) return
        val cmd = targets.joinToString("; ") { "am force-stop $it >/dev/null 2>&1" }
        shell(cmd)
    }

    suspend fun setChinaBloatEnabled(packages: List<String>, enable: Boolean): Pair<Int, Boolean> {
        if (packages.isEmpty()) return 0 to false
        val r = shell(FixerLogic.buildBatchPackageStateCommand(packages, enable))
        return FixerLogic.parseBatchOkCount(r.output) to FixerLogic.isSecurityDenial(r.output)
    }

    /**
     * Switches to a Vietnamese keyboard (Gboard / Laban Key / SwiftKey) only if the current
     * default IME is a preinstalled Chinese keyboard or unset, preserving the user's own choice.
     */
    suspend fun preferVietnameseKeyboardIfNeeded(installed: Set<String>): String? {
        val currentIme = shell("settings get secure default_input_method 2>/dev/null").output.trim()
        if (currentIme.isNotEmpty() && !currentIme.equals("null", ignoreCase = true) && !FixerLogic.isChinaIme(currentIme)) {
            return null
        }
        val (pkg, imeComponent) = FixerLogic.pickPreferredVietnameseIme(installed) ?: return null
        val r = shell("ime enable $imeComponent >/dev/null 2>&1; ime set $imeComponent >/dev/null 2>&1")
        if (r.exitCode != 0) return null
        return when (pkg) {
            "com.google.android.inputmethod.latin" -> "Gboard"
            "com.vng.inputmethod.labankey" -> "Laban Key"
            "com.touchtype.swiftkey" -> "SwiftKey"
            else -> pkg
        }
    }

    suspend fun disableDevOptions(): ShellResult {
        val r = shell("settings put global adb_wifi_enabled 0; settings put global adb_enabled 0; settings put global development_settings_enabled 0")
        disconnect()
        return r
    }
}
