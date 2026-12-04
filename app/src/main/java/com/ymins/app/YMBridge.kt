package com.ymins.app

import android.content.Context
import android.util.Base64
import android.webkit.JavascriptInterface
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

/** Мост JS -> Kotlin. Вызывается из shim.js внутри страницы Яндекс Музыки. */
class YMBridge(
    private val context: Context,
    private val onDispatch: (String, String) -> Unit,
    private val onReport: (String) -> Unit = {},
    private val onAudioState: (String) -> Unit = {},
    private val onTrackInfo: (String, String) -> Unit = { _, _ -> }
) {

    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Все сохранённые значения: {key: "<json-строка>"}. */
    @JavascriptInterface
    fun prefsAll(): String {
        val all = prefs.all
        val out = JSONObject()
        for ((k, v) in all) {
            if (v is String) out.put(k, v) else out.put(k, v.toString())
        }
        return out.toString()
    }

    @JavascriptInterface
    fun prefsSet(key: String, jsonValue: String) {
        prefs.edit().putString(key, jsonValue).apply()
    }

    @JavascriptInterface
    fun prefsRemove(key: String) {
        prefs.edit().remove(key).apply()
    }

    /**
     * Нативная загрузка ресурса (обходит CSP страницы).
     * Возвращает JSON: {"ok":true,"b64":"..."} или {"ok":false,"error":"..."}.
     * Разрешены только хосты из белого списка расширения.
     */
    @JavascriptInterface
    fun netFetch(url: String, limit: Int, timeoutMs: Int): String {
        val out = JSONObject()
        try {
            val u = URL(url)
            val host = u.host.lowercase()
            if (u.protocol != "https" || !(host == "raw.githubusercontent.com" || host.endsWith(".githubusercontent.com"))) {
                out.put("ok", false).put("error", "host not allowed")
                return out.toString()
            }
            // Оффлайн-кэш для аудиотреков (URL вида .../tracks/<id>[.mp3]).
            val path = u.path ?: ""
            val cacheFile = if (path.contains("/tracks/")) {
                java.io.File(cacheDir(), sha1(url) + ".mp3")
            } else null
            if (cacheFile != null && cacheFile.exists() && cacheFile.length() in 128..limit.toLong()) {
                out.put("ok", true).put("b64",
                    Base64.encodeToString(cacheFile.readBytes(), Base64.NO_WRAP))
                return out.toString()
            }
            val conn = (u.openConnection() as HttpURLConnection).apply {
                connectTimeout = timeoutMs.coerceIn(1000, 30000)
                readTimeout = timeoutMs.coerceIn(1000, 30000)
                instanceFollowRedirects = false
                useCaches = false
                setRequestProperty("User-Agent", "YM-UnCensored/0.1")
            }
            try {
                val code = conn.responseCode
                if (code !in 200..299) {
                    out.put("ok", false).put("error", "http $code")
                    return out.toString()
                }
                val input = conn.inputStream
                val buf = ByteArrayOutputStream()
                val chunk = ByteArray(64 * 1024)
                var total = 0
                while (true) {
                    val n = input.read(chunk)
                    if (n < 0) break
                    total += n
                    if (total > limit) {
                        out.put("ok", false).put("error", "too large")
                        return out.toString()
                    }
                    buf.write(chunk, 0, n)
                }
                val bytes = buf.toByteArray()
                out.put("ok", true).put("b64", Base64.encodeToString(bytes, Base64.NO_WRAP))
                if (cacheFile != null && bytes.size in 128..limit) {
                    try {
                        evictCacheIfNeeded(bytes.size.toLong())
                        cacheFile.outputStream().use { it.write(bytes) }
                    } catch (_: Exception) {}
                }
            } finally {
                conn.disconnect()
            }
        } catch (e: Exception) {
            out.put("ok", false).put("error", e.message ?: e.javaClass.simpleName)
        }
        return out.toString()
    }

    /** Название трека (для уведомления). */
    @JavascriptInterface
    fun trackInfo(track: String, artist: String) {
        onTrackInfo(track, artist)
    }

    /** Состояние аудио на странице: playing/paused. */
    @JavascriptInterface
    fun audioState(state: String) {
        onAudioState(state)
    }

    /** Диагностика из JS: показать Toast. */
    @JavascriptInterface
    fun report(json: String) {
        onReport(json)
    }

    /** Пересылка сообщения движку YMEngine в JS. */
    @JavascriptInterface
    fun dispatch(id: String, msgJson: String) {
        onDispatch(id, msgJson)
    }

    /** Список ID кэшированных треков (LRU, до ~400 МБ). */
    @JavascriptInterface
    fun cachedIds(): String {
        val dir = cacheDir()
        val files = dir.listFiles()?.map { it.name.removeSuffix(".mp3") } ?: emptyList()
        return buildString {
            append("[")
            for (id in files) append("\"$id\",")
            if (files.isNotEmpty()) deleteCharAt(length - 1)
            append("]")
        }
    }

    private fun cacheDir() = java.io.File(context.filesDir, "audio_cache").apply { mkdirs() }

    private fun sha1(s: String): String {
        val d = java.security.MessageDigest.getInstance("SHA-1").digest(s.toByteArray())
        return d.joinToString("") { "%02x".format(it) }
    }

    /** LRU-эвикшн: держим кэш до ~400 МБ. */
    private fun evictCacheIfNeeded(incoming: Long) {
        val dir = cacheDir()
        val files = dir.listFiles()?.sortedBy { it.lastModified() } ?: return
        var total = files.sumOf { it.length() } + incoming
        for (f in files) {
            if (total <= MAX_CACHE_BYTES) break
            total -= f.length()
            f.delete()
        }
    }

    companion object {
        const val PREFS = "ym_bridge"
        const val KEY_ENABLED = "enabled"
        private const val MAX_CACHE_BYTES = 400L * 1024 * 1024
    }
}
