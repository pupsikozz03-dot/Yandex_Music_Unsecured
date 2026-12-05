package com.ymins.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Проверка GitHub Releases -> скачивание APK -> установка. */
class Updater(private val activity: Activity) {

    private val repoApi = "https://api.github.com/repos/pupsikozz03-dot/Yandex_Music_Unsecured/releases/latest"

    fun check(silent: Boolean = false) {
        Thread {
            try {
                val latest = fetchLatest() ?: run {
                    if (!silent) activity.runOnUiThread {
                        android.widget.Toast.makeText(activity, "Не удалось проверить обновления", android.widget.Toast.LENGTH_SHORT).show()
                    }
                    return@Thread
                }
                val tag = latest.optString("tag_name").removePrefix("v")
                val apkUrl = latest.optJSONArray("assets")?.let { arr ->
                    (0 until arr.length()).map { arr.getJSONObject(it) }
                        .firstOrNull { it.optString("name").endsWith(".apk") }
                        ?.optString("browser_download_url")
                }
                if (tag.isEmpty() || apkUrl.isNullOrEmpty()) return@Thread

                val current = activity.packageManager
                    .getPackageInfo(activity.packageName, 0).versionName ?: "0"
                if (!isNewer(tag, current)) {
                    if (!silent) activity.runOnUiThread {
                        android.widget.Toast.makeText(activity, "У вас последняя версия ($current)", android.widget.Toast.LENGTH_SHORT).show()
                    }
                    return@Thread
                }

                activity.runOnUiThread {
                    AlertDialog.Builder(activity)
                        .setTitle("Доступно обновление $tag")
                        .setMessage("Установлена версия $current. Скачать и установить обновление?")
                        .setPositiveButton("Обновить") { _, _ -> downloadAndInstall(apkUrl, tag) }
                        .setNegativeButton("Позже", null)
                        .show()
                }
            } catch (_: Exception) {
                if (!silent) activity.runOnUiThread {
                    android.widget.Toast.makeText(activity, "Ошибка проверки обновлений", android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        }.start()
    }

    private fun isNewer(remote: String, current: String): Boolean {
        fun parts(v: String) = v.split('.').map { it.toIntOrNull() ?: 0 }
        val r = parts(remote); val c = parts(current)
        for (i in 0 until maxOf(r.size, c.size)) {
            val rv = r.getOrElse(i) { 0 }; val cv = c.getOrElse(i) { 0 }
            if (rv != cv) return rv > cv
        }
        return false
    }

    private fun fetchLatest(): JSONObject? {
        val conn = (URL(repoApi).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000; readTimeout = 10_000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "YM-Unsecured-Updater")
        }
        return try {
            if (conn.responseCode != 200) null
            else JSONObject(conn.inputStream.bufferedReader().readText())
        } finally { conn.disconnect() }
    }

    private fun downloadAndInstall(apkUrl: String, tag: String) {
        val dir = File(activity.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "updates").apply { mkdirs() }
        val apk = File(dir, "YM-Unsecured-$tag.apk")

        val progress = android.widget.ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
        }
        val dialog = AlertDialog.Builder(activity)
            .setTitle("Загрузка обновления…")
            .setView(progress)
            .setCancelable(false)
            .create()
        dialog.show()

        Thread {
            try {
                val conn = (URL(apkUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15_000; readTimeout = 60_000
                }
                conn.inputStream.use { input ->
                    apk.outputStream().use { out -> input.copyTo(out) }
                }
                conn.disconnect()
                activity.runOnUiThread {
                    dialog.dismiss()
                    install(apk)
                }
            } catch (_: Exception) {
                activity.runOnUiThread {
                    dialog.dismiss()
                    android.widget.Toast.makeText(activity, "Не удалось скачать обновление", android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun install(apk: File) {
        if (Build.VERSION.SDK_INT >= 26 && !activity.packageManager.canRequestPackageInstalls()) {
            activity.startActivity(Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${activity.packageName}")
            ))
            android.widget.Toast.makeText(activity, "Разрешите установку из этого источника и повторите", android.widget.Toast.LENGTH_LONG).show()
            return
        }
        val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", apk)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            activity.startActivity(intent)
        } catch (_: Exception) {
            android.widget.Toast.makeText(activity, "Не удалось запустить установку", android.widget.Toast.LENGTH_SHORT).show()
        }
    }
}
