package dev.xiaomivnfixer.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import java.net.Inet4Address
import java.net.InetAddress
import java.util.concurrent.Executor

class PairingService : Service() {

    // Direct executor avoids RejectedExecutionException when NsdManager posts unregister callbacks asynchronously.
    private val nsdExecutor = Executor { task -> runCatching { task.run() } }
    private var nsdManager: NsdManager? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private var activeInfoCallback: Any? = null
    private var multicastLock: WifiManager.MulticastLock? = null

    @Volatile
    private var discoveredHost: String? = null
    @Volatile
    private var discoveredPort: Int = -1

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopDiscoveryAndSelf()
            return START_NOT_STICKY
        }
        startForegroundCompat(buildPairingNotification(this, host = null, port = -1))
        LocalAdbManager.setWaitingPairing(null)
        startPairingDiscovery()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        stopNsd()
        LocalAdbManager.markDisconnectedIfNotConnected()
        super.onDestroy()
    }

    private fun startPairingDiscovery() {
        stopNsd()
        val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        multicastLock = runCatching {
            wm?.createMulticastLock("xiaomi_vn_fixer_pair")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        }.getOrNull()

        val nm = getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return
        nsdManager = nm

        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) = Unit
            override fun onDiscoveryStopped(serviceType: String) = Unit
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                runCatching { nm.stopServiceDiscovery(this) }
            }
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
            override fun onServiceLost(serviceInfo: NsdServiceInfo) = Unit

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                resolveServiceCompat(nm, serviceInfo)
            }
        }
        discoveryListener = listener
        runCatching {
            nm.discoverServices(SERVICE_TYPE_PAIRING, NsdManager.PROTOCOL_DNS_SD, listener)
        }
    }

    private fun resolveServiceCompat(nm: NsdManager, info: NsdServiceInfo) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val prev = activeInfoCallback as? NsdManager.ServiceInfoCallback
            if (prev != null) runCatching { nm.unregisterServiceInfoCallback(prev) }
            val cb = object : NsdManager.ServiceInfoCallback {
                override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) = Unit
                override fun onServiceLost() = Unit
                override fun onServiceInfoCallbackUnregistered() = Unit
                override fun onServiceUpdated(updated: NsdServiceInfo) {
                    val host = pickBestHost(updated.hostAddresses)
                    onPairingPortFound(host, updated.port)
                }
            }
            activeInfoCallback = cb
            runCatching { nm.registerServiceInfoCallback(info, nsdExecutor, cb) }
        } else {
            @Suppress("DEPRECATION")
            runCatching {
                nm.resolveService(info, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
                    override fun onServiceResolved(resolved: NsdServiceInfo) {
                        @Suppress("DEPRECATION")
                        val host = resolved.host?.hostAddress
                        onPairingPortFound(host, resolved.port)
                    }
                })
            }
        }
    }

    private fun onPairingPortFound(host: String?, port: Int) {
        if (!FixerLogic.isValidPort(port)) return
        if (port == discoveredPort && host == discoveredHost) return
        discoveredHost = host
        discoveredPort = port
        LocalAdbManager.setWaitingPairing(port)
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIF_ID, buildPairingNotification(this, host, port))
    }

    private fun stopNsd() {
        val nm = nsdManager
        if (nm != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val cb = activeInfoCallback as? NsdManager.ServiceInfoCallback
                if (cb != null) runCatching { nm.unregisterServiceInfoCallback(cb) }
                activeInfoCallback = null
            }
            discoveryListener?.let { l -> runCatching { nm.stopServiceDiscovery(l) } }
            discoveryListener = null
        }
        runCatching {
            if (multicastLock?.isHeld == true) multicastLock?.release()
        }
        multicastLock = null
    }

    private fun stopDiscoveryAndSelf() {
        stopNsd()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        stopSelf()
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    companion object {
        private const val SERVICE_TYPE_PAIRING = "_adb-tls-pairing._tcp"
        private const val CHANNEL_ID = "wireless_adb_pairing_v2"
        private const val NOTIF_ID = 7001
        private const val RESULT_NOTIF_ID = 7002
        const val ACTION_REPLY = "dev.xiaomivnfixer.app.ACTION_PAIR_REPLY"
        const val ACTION_STOP = "dev.xiaomivnfixer.app.ACTION_PAIR_STOP"
        const val KEY_PAIRING_CODE = "pairing_code"
        const val EXTRA_HOST = "extra_host"
        const val EXTRA_PORT = "extra_port"

        fun pickBestHost(addresses: List<InetAddress>): String? {
            val ipv4 = addresses.firstOrNull { it is Inet4Address && !it.isLoopbackAddress }
                ?: addresses.firstOrNull { it is Inet4Address }
            return (ipv4 ?: addresses.firstOrNull())?.hostAddress
        }

        fun start(context: Context) {
            val intent = Intent(context, PairingService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, PairingService::class.java))
        }

        fun showProgress(context: Context, message: String) {
            ensureChannel(context)
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val notif = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_menu_send)
                .setContentTitle("Xiaomi VN Fixer")
                .setContentText(message)
                .setOngoing(true)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .build()
            nm.notify(NOTIF_ID, notif)
        }

        fun showResult(context: Context, message: String, stopService: Boolean) {
            ensureChannel(context)
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (stopService) {
                stop(context)
                nm.cancel(NOTIF_ID)
            }
            val openPi = PendingIntent.getActivity(
                context,
                0,
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val notif = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_menu_send)
                .setContentTitle("Xiaomi VN Fixer")
                .setContentText(message)
                .setStyle(NotificationCompat.BigTextStyle().bigText(message))
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setContentIntent(openPi)
                .build()
            nm.notify(RESULT_NOTIF_ID, notif)
        }

        private fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "Nhập mã ghép nối 6 số",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "Bật thông báo ưu tiên cao để nhập mã ghép nối ADB không dây"
                    enableVibration(true)
                }
                nm.createNotificationChannel(channel)
            }
        }

        private fun buildPairingNotification(context: Context, host: String?, port: Int): Notification {
            val found = FixerLogic.isValidPort(port)
            val label = if (found) "Nhập mã 6 số (cổng $port)" else "Nhập: Cổng Mã6Số (vd: 41235 123456)"
            val actionTitle = if (found) "Nhập mã 6 số" else "Nhập Cổng & Mã"

            val remoteInput = RemoteInput.Builder(KEY_PAIRING_CODE)
                .setLabel(label)
                .build()

            val replyIntent = Intent(context, PairingReplyReceiver::class.java).apply {
                action = ACTION_REPLY
                putExtra(EXTRA_HOST, host)
                putExtra(EXTRA_PORT, port)
            }
            val mutableFlag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                PendingIntent.FLAG_MUTABLE
            } else {
                0
            }
            val replyPi = PendingIntent.getBroadcast(
                context,
                201,
                replyIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or mutableFlag
            )
            val replyAction = NotificationCompat.Action.Builder(
                android.R.drawable.ic_menu_send,
                actionTitle,
                replyPi
            )
                .addRemoteInput(remoteInput)
                .setAllowGeneratedReplies(false)
                .setShowsUserInterface(false)
                .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
                .build()

            val stopPi = PendingIntent.getBroadcast(
                context,
                202,
                Intent(context, PairingReplyReceiver::class.java).setAction(ACTION_STOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val title = if (found) {
                "Đã thấy cổng ghép nối ($port)"
            } else {
                "Đang chờ mở 'Ghép nối bằng mã'..."
            }
            val body = if (found) {
                "Bấm '$actionTitle' bên dưới để gõ 6 số đang hiện trên màn hình."
            } else {
                "Mở Gỡ lỗi không dây → Ghép nối bằng mã. Hoặc bấm '$actionTitle' gõ: Cổng Mã6Số."
            }

            return NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_menu_send)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .setOngoing(true)
                .setOnlyAlertOnce(!found)
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .addAction(replyAction)
                .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Dừng", stopPi)
                .build()
        }
    }
}
