package dev.xiaomivnfixer.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.widget.Toast

class UpdateInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()

        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirmIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_INTENT)
                }
                if (confirmIntent != null) {
                    confirmIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    // Hand off to foreground MainActivity first so Android 14/15 BAL & MIUI don't drop it.
                    AppUpdater.reportPendingConfirmIntent(confirmIntent)
                    runCatching { context.startActivity(confirmIntent) }
                }
            }
            PackageInstaller.STATUS_SUCCESS -> {
                AppUpdater.reportInstallStatus("Đã cập nhật xong Xiaomi VN Fixer.")
                Toast.makeText(context, "Đã cập nhật Xiaomi VN Fixer thành công", Toast.LENGTH_SHORT).show()
            }
            PackageInstaller.STATUS_FAILURE_ABORTED -> {
                AppUpdater.reportInstallStatus("Bạn đã hủy cài đặt bản cập nhật.")
            }
            else -> {
                val detail = message.ifEmpty { "Mã lỗi $status" }
                AppUpdater.reportInstallStatus("Cập nhật thất bại: $detail")
            }
        }
    }
}
