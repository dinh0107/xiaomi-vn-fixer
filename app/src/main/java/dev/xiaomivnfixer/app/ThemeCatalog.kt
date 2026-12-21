package dev.xiaomivnfixer.app

import android.content.ComponentName
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File
import java.util.Locale

data class LocalMtzTheme(
    val file: File,
    val displayName: String,
    val sizeBytes: Long
)

enum class MtzApplyMode { Standard, Legacy }

sealed interface MtzApplyResult {
    data class Opened(val savedPath: String) : MtzApplyResult
    data class Blocked(val savedPath: String, val themesUpdated: Boolean) : MtzApplyResult
    data class FallbackChooser(val savedPath: String) : MtzApplyResult
}

object ThemeCatalog {
    const val MI_THEMES_PACKAGE = "com.android.thememanager"
    const val MI_THEMES_APPLY_ACTIVITY = "com.android.thememanager.ApplyThemeForScreenshot"
    const val DOWNLOAD_SUBDIR = "XiaomiVNThemes"

    private val SAFE_NAME_RE = Regex("[^A-Za-z0-9._ -]")

    private fun themesDir(context: Context): File =
        File(context.filesDir, "themes").apply { mkdirs() }

    fun sanitizeMtzFileName(rawName: String?): String {
        val base = rawName.orEmpty()
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .replace(SAFE_NAME_RE, "_")
            .trim()
            .ifEmpty { "Theme_${System.currentTimeMillis()}" }
        return if (base.endsWith(".mtz", ignoreCase = true)) base else "$base.mtz"
    }

    fun formatSize(bytes: Long): String = when {
        bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
        bytes >= 1024L -> "${(bytes / 1024L).coerceAtLeast(1L)} KB"
        else -> "$bytes B"
    }

    /** Lists all `.mtz` theme files saved locally in the app's theme library (newest first). */
    fun listLocalThemes(context: Context): List<LocalMtzTheme> {
        val dir = themesDir(context)
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".mtz", ignoreCase = true) && f.length() > 4L }
            .orEmpty()
            .sortedByDescending { it.lastModified() }
        return files.map { f ->
            LocalMtzTheme(
                file = f,
                displayName = f.name.removeSuffix(".mtz").removeSuffix(".MTZ"),
                sizeBytes = f.length()
            )
        }
    }

    /** Imports a user-selected `.mtz` URI into the local theme list while keeping its original name. */
    fun importMtzUri(context: Context, uri: Uri): LocalMtzTheme? = runCatching {
        val rawName = queryDisplayName(context, uri)
        val safeFileName = sanitizeMtzFileName(rawName)
        val out = File(themesDir(context), safeFileName)
        val copied = context.contentResolver.openInputStream(uri)?.use { input ->
            out.outputStream().use { output -> input.copyTo(output) }
        } ?: 0L
        if (copied < 4L) {
            out.delete()
            return@runCatching null
        }
        LocalMtzTheme(
            file = out,
            displayName = out.name.removeSuffix(".mtz").removeSuffix(".MTZ"),
            sizeBytes = copied
        )
    }.getOrNull()

    fun deleteLocalTheme(file: File): Boolean = runCatching { file.delete() }.getOrDefault(false)

    private fun queryDisplayName(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment

    fun exportToPublicDownloads(context: Context, source: File, displayName: String): String {
        val publicDir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            DOWNLOAD_SUBDIR
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val relPath = "${Environment.DIRECTORY_DOWNLOADS}/$DOWNLOAD_SUBDIR/"
            runCatching {
                resolver.delete(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    "${MediaStore.Downloads.DISPLAY_NAME}=? AND ${MediaStore.Downloads.RELATIVE_PATH}=?",
                    arrayOf(displayName, relPath)
                )
            }
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, displayName)
                put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream")
                put(MediaStore.Downloads.RELATIVE_PATH, relPath)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            if (uri != null) {
                resolver.openOutputStream(uri)?.use { out ->
                    source.inputStream().use { input -> input.copyTo(out) }
                }
                return File(publicDir, displayName).absolutePath
            }
        }
        val fallbackDir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir
        val outFile = File(File(fallbackDir, DOWNLOAD_SUBDIR).apply { mkdirs() }, displayName)
        source.copyTo(outFile, overwrite = true)
        return outFile.absolutePath
    }

    /** Hands a local `.mtz` directly to Xiaomi Themes (`ApplyThemeForScreenshot`). */
    fun applyMtzViaMiThemes(context: Context, localMtz: File, mode: MtzApplyMode): MtzApplyResult {
        val publicPath = runCatching { exportToPublicDownloads(context, localMtz, localMtz.name) }
            .getOrDefault(localMtz.absolutePath)

        val pm = context.packageManager
        val themesAppInfo = runCatching { pm.getApplicationInfo(MI_THEMES_PACKAGE, 0) }.getOrNull()
        val themesUpdated = themesAppInfo != null &&
            (themesAppInfo.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0

        val intent = Intent().apply {
            component = ComponentName(MI_THEMES_PACKAGE, MI_THEMES_APPLY_ACTIVITY)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (mode == MtzApplyMode.Legacy) action = Intent.ACTION_VIEW
            putExtra("api_called_from", MI_THEMES_PACKAGE)
            putExtra("theme_file_path", publicPath)
            if (mode == MtzApplyMode.Standard) {
                putExtra("ver2_step", "ver2_step_apply")
            } else {
                putExtra("RestorFromConfigurationChange", false)
            }
        }

        val entry = pm.resolveActivity(intent, 0)?.activityInfo
        if (entry != null && entry.exported && entry.enabled) {
            if (runCatching { context.startActivity(intent) }.isSuccess) {
                return MtzApplyResult.Opened(publicPath)
            }
        }

        if (themesAppInfo != null) {
            return MtzApplyResult.Blocked(publicPath, themesUpdated)
        }
        openMtzChooser(context, localMtz)
        return MtzApplyResult.FallbackChooser(publicPath)
    }

    fun openMtzChooser(context: Context, file: File): Boolean {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        return openMtzUri(context, uri)
    }

    fun openMtzUri(context: Context, uri: Uri): Boolean {
        val viewIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/octet-stream")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val chooser = Intent.createChooser(viewIntent, "Chọn ứng dụng Chủ đề để mở .mtz")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { context.startActivity(chooser) }.isSuccess
    }

    fun openMiThemes(context: Context): Boolean {
        val intents = listOfNotNull(
            context.packageManager.getLaunchIntentForPackage(MI_THEMES_PACKAGE),
            Intent("com.miui.theme.action.VIEW_HOME").setPackage(MI_THEMES_PACKAGE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        for (intent in intents) {
            if (runCatching { context.startActivity(intent) }.isSuccess) return true
        }
        return false
    }

    fun openMiThemesAppInfo(context: Context) {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:$MI_THEMES_PACKAGE")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    }
}
