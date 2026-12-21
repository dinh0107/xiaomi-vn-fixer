package dev.xiaomivnfixer.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.RemoteInput
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class PairingReplyReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            PairingService.ACTION_STOP -> {
                PairingService.stop(context)
            }
            PairingService.ACTION_REPLY -> {
                val rawText = RemoteInput.getResultsFromIntent(intent)
                    ?.getCharSequence(PairingService.KEY_PAIRING_CODE)
                    ?.toString()
                    .orEmpty()
                val discoveredPort = intent.getIntExtra(PairingService.EXTRA_PORT, -1)
                val discoveredHost = intent.getStringExtra(PairingService.EXTRA_HOST)

                val parsed = FixerLogic.parsePairingReply(rawText, discoveredPort)
                if (parsed == null) {
                    val hint = if (discoveredPort > 0) {
                        "Mã không hợp lệ ('$rawText'). Hãy nhập đúng 6 chữ số."
                    } else {
                        "Chưa tự dò được cổng. Hãy nhập dạng: Cổng Mã6Số (ví dụ: 41235 123456)."
                    }
                    PairingService.showResult(context, hint, stopService = false)
                    return
                }

                val (port, code) = parsed
                PairingService.showProgress(context, "Đang ghép nối cổng $port với mã $code...")
                val pending = goAsync()
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        val res = LocalAdbManager.pairAndConnect(context.applicationContext, discoveredHost, port, code)
                        val msg = res.fold(
                            onSuccess = { "$it Bấm vào đây để quay lại Xiaomi VN Fixer tối ưu 1 chạm." },
                            onFailure = { "Thất bại: ${it.message}. Mở mã ghép nối mới và thử lại." }
                        )
                        PairingService.showResult(context, msg, stopService = res.isSuccess)
                    } finally {
                        pending.finish()
                    }
                }
            }
        }
    }
}
