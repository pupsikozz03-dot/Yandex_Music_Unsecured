package com.ymins.app

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.view.Menu
import android.view.MenuItem
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ProgressBar
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONObject

class MainActivity : Activity() {

    private lateinit var webView: WebView
    private lateinit var progress: ProgressBar
    private var enabled = true
    private var docStartSupported = false
    private var wakeLock: PowerManager.WakeLock? = null
    private var currentTrack: String = ""
    private var currentArtist: String = ""

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = false
            max = 100
        }
        webView = WebView(this)
        // WebView на весь экран + маленькая плавающая кнопка меню.
        val content = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            addView(progress, android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                dp(4)))
            addView(webView, android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        }
        val menuButton = android.widget.ImageButton(this).apply {
            setImageResource(R.drawable.ic_more_vert)
            setBackgroundResource(android.R.color.transparent)
            contentDescription = "Меню"
            setOnClickListener { showMenu(it) }
        }
        val size = dp(44)
        val menuParams = android.widget.FrameLayout.LayoutParams(size, size,
            android.view.Gravity.TOP or android.view.Gravity.END)
        menuParams.topMargin = dp(36) // ниже статус-бара
        menuParams.rightMargin = dp(8)
        val root = android.widget.FrameLayout(this).apply {
            addView(content, android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT))
            addView(menuButton, menuParams)
        }
        setContentView(root)

        seedDefaults()
        requestNotificationPermission()
        if (hasInternet()) {
            loadMainSite()
        } else {
            loadOffline()
        }

        // Сессия Яндекса: куки ставятся через passport.yandex.ru,
        // без third-party cookies логин слетает при каждом запуске.
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(webView, true)
        }
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            mediaPlaybackRequiresUserGesture = false
            loadWithOverviewMode = true
            useWideViewPort = true
            cacheMode = WebSettings.LOAD_DEFAULT
            setGeolocationEnabled(false)
            setSupportZoom(false)
            builtInZoomControls = false
            displayZoomControls = false
            // Оптимизация: меньше рендеринга, кэш картинок.
            loadsImagesAutomatically = true
            blockNetworkImage = false
            blockNetworkLoads = false
            setRenderPriority(WebSettings.RenderPriority.HIGH)
            // Десктопный UA: мобильная версия сайта имеет другую разметку.
            userAgentString = DESKTOP_UA
        }
        webView.addJavascriptInterface(
            YMBridge(this,
                onDispatch = { id, msg -> relayToEngine(id, msg) },
                onReport = { json -> showReport(json) },
                onAudioState = { s -> onAudioState(s) },
                onTrackInfo = { t, a -> onTrackInfo(t, a) }
            ), "YMBridge")
        docStartSupported = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
        if (docStartSupported) injectDocumentStartScripts()
        webView.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                progress.progress = 0
                if (!docStartSupported) injectAll(view)
            }
            override fun onPageFinished(view: WebView, url: String) {
                progress.progress = 100
                // Автодиагностика через ~15 сек.
                view.postDelayed({
                    evalJs("YMEngine.summary().then(function(r){try{YMBridge.report(JSON.stringify(r))}catch(e){}})")
                }, 15_000)
            }
            override fun onReceivedError(
                view: WebView, request: WebResourceRequest, error: WebResourceError
            ) {
                // Если ошибка на главной странице (не отдельный ресурс) — уходим в оффлайн.
                if (request.isForMainFrame && request.url.toString() == START_URL) {
                    runOnUiThread { loadOffline() }
                }
            }
            // Ошибка для старых WebView (API < 23).
            override fun onReceivedError(
                view: WebView, errorCode: Int, description: String, failingUrl: String
            ) {
                if (failingUrl == START_URL) {
                    runOnUiThread { loadOffline() }
                }
            }
            override fun shouldOverrideUrlLoading(
                view: WebView, request: WebResourceRequest
            ): Boolean {
                val u = request.url?.toString() ?: return false
                // Внешние ссылки открываем в системном браузере, Яндекс — внутри.
                if (u.startsWith("http") && !u.contains("yandex.")) {
                    try { startActivity(Intent(Intent.ACTION_VIEW, request.url)) } catch (_: Exception) {}
                    return true
                }
                return false
            }
        }
        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                progress.progress = newProgress
            }
        }
        webView.loadUrl(START_URL)
    }

    private fun seedDefaults() {
        val prefs = getSharedPreferences(YMBridge.PREFS, MODE_PRIVATE)
        if (!prefs.contains(YMBridge.KEY_ENABLED)) {
            prefs.edit().putString(YMBridge.KEY_ENABLED, "true").apply()
        }
    }

    private val stopServiceHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val stopServiceRunnable = Runnable {
        stopService(Intent(this, PlaybackService::class.java))
    }

    /** play/pause из страницы -> foreground-сервис (музыка в фоне). */
    private fun onAudioState(state: String) {
        runOnUiThread {
            if (state == "playing") {
                stopServiceHandler.removeCallbacks(stopServiceRunnable)
                startForegroundService(Intent(this, PlaybackService::class.java).apply {
                    putExtra("track", currentTrack)
                    putExtra("artist", currentArtist)
                })
                acquireWakeLock()
            } else {
                stopServiceHandler.removeCallbacks(stopServiceRunnable)
                stopServiceHandler.postDelayed(stopServiceRunnable, 10_000)
                releaseWakeLock()
            }
        }
    }

    private fun acquireWakeLock() {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (wakeLock == null) {
            wakeLock = pm.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK or PowerManager.ON_AFTER_RELEASE,
                "ym:playback"
            ).apply { setReferenceCounted(false) }
        }
        if (wakeLock?.isHeld == false) wakeLock?.acquire(10 * 60 * 1000L)
    }

    private fun releaseWakeLock() {
        try { if (wakeLock?.isHeld == true) wakeLock?.release() } catch (_: Exception) {}
    }

    /** Обновление названия трека из JS (парсинг плеера Яндекса). */
    private fun onTrackInfo(track: String, artist: String) {
        currentTrack = track
        currentArtist = artist
        runOnUiThread {
            if (PlaybackService.isPlaying) {
                startForegroundService(Intent(this, PlaybackService::class.java).apply {
                    putExtra("track", track)
                    putExtra("artist", artist)
                })
            }
        }
    }

    private fun loadMainSite() {
        webView.loadUrl(START_URL)
    }

    private fun loadOffline() {
        webView.loadUrl("file:///android_asset/www/offline.html")
    }

    private fun hasInternet(): Boolean {
        return try {
            val url = java.net.URL("https://www.google.com")
            val conn = url.openConnection() as java.net.HttpURLConnection
            conn.connectTimeout = 3000
            conn.readTimeout = 3000
            conn.requestMethod = "HEAD"
            conn.responseCode == 200
        } catch (_: Exception) {
            false
        }
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
            != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    /** Читает JS-ассет и ставит его на document_start. */
    private fun addDocStart(source: String) {
        val rules = setOf(
            "https://music.yandex.ru", "https://music.yandex.com",
            "https://music.yandex.kz", "https://music.yandex.by",
            "https://music.yandex.uz"
        )
        try {
            WebViewCompat.addDocumentStartJavaScript(webView, source, rules)
        } catch (_: Exception) {
        }
    }

    private fun asset(name: String): String =
        assets.open("www/$name").bufferedReader().use { it.readText() }

    private fun injectDocumentStartScripts() {
        val order = listOf(
            "shim.js", "core.js", "supplemental.js", "ym-engine.js",
            "bridge.js", "search.js", "theme.js", "wave-decoration.js",
            "stage-visual.js", "native-visual.js", "audio-router.js",
            "player.js"
        )
        for (f in order) addDocStart(asset(f))
        // CSS контент-скриптов расширения — инжектим как <style>.
        val css = listOf("theme.css", "wave-decoration.css", "native-visual.css")
            .joinToString("\n") { asset(it) }
        addDocStart(
            "(function(){var s=document.createElement('style');" +
                "s.textContent=" + JSONObject.quote(css) + ";" +
                "(document.documentElement||document).appendChild(s)})()"
        )
    }

    private fun injectAll(view: WebView) {
        val js = buildString {
            append("(function(){")
            for (f in listOf(
                "shim.js", "core.js", "supplemental.js", "ym-engine.js",
                "bridge.js", "search.js", "theme.js", "wave-decoration.js",
                "stage-visual.js", "native-visual.js", "audio-router.js",
                "player.js"
            )) {
                append(asset(f))
                append('\n')
            }
            append("})();")
        }
        // Фолбэк без document-start: выполняем всё одним eval (shim сам
        // защищён от повторной инициализации, но лучше не допускать дабл).
        view.evaluateJavascript(js, null)
    }

    /** Сообщение из JS-моста -> YMEngine в странице. */
    fun relayToEngine(id: String, msgJson: String) {
        runOnUiThread {
            if (!::webView.isInitialized) return@runOnUiThread
            val js = "window.__ymEngineReply(" + JSONObject.quote(id) +
                "," + JSONObject.quote(msgJson) + ")"
            webView.evaluateJavascript(js, null)
        }
    }

    private fun evalJs(code: String) {
        webView.evaluateJavascript(code, null)
    }

    private fun showReport(json: String) {
        runOnUiThread {
            try {
                val o = JSONObject(json)
                val msg = buildString {
                    append("База: ").append(o.optInt("count")).append(" записей, ")
                    append(o.optInt("restored")).append(" восст., ")
                    append(if (o.optBoolean("enabled")) "вкл" else "выкл")
                    o.optString("error").takeIf { it.isNotEmpty() }?.let { append(" | ").append(it) }
                }
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
            } catch (_: Exception) {
                Toast.makeText(this, json.take(200), Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun checkUpdates() {
        val version = try {
            packageManager.getPackageInfo(packageName, 0).versionName
        } catch (_: Exception) {
            "unknown"
        }
        val releaseUrl = "https://github.com/pupsikozz03-dot/Yandex_Music_Unsecured/releases"
        AlertDialog.Builder(this)
            .setTitle("Обновления")
            .setMessage("Текущая версия: $version\n\nНовые версии публикуются на GitHub:\n$releaseUrl")
            .setPositiveButton("Открыть") { _, _ ->
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(releaseUrl)))
                } catch (_: Exception) {
                    Toast.makeText(this, "Не удалось открыть ссылку", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun showMenu(anchor: android.view.View) {
        val popup = android.widget.PopupMenu(this, anchor)
        popup.menu.add(0, MENU_TOGGLE, 0, "Антицензура: вкл/выкл")
        popup.menu.add(0, MENU_REFRESH, 1, "Обновить базу треков")
        popup.menu.add(0, MENU_RESTORE, 2, "Открыть панель восстановления")
        popup.menu.add(0, MENU_STATUS, 3, "Статус базы")
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                MENU_TOGGLE -> {
                    enabled = !enabled
                    evalJs("chrome.storage.local.set({enabled:$enabled})")
                    Toast.makeText(this, "Антицензура ${if (enabled) "включена" else "выключена"}", Toast.LENGTH_SHORT).show()
                    true
                }
                MENU_REFRESH -> {
                    if (hasInternet()) {
                        evalJs("YMEngine.refresh()")
                        Toast.makeText(this, "Обновляю базу…", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(this, "Нет интернета", Toast.LENGTH_SHORT).show()
                    }
                    true
                }
                MENU_RESTORE -> {
                    if (hasInternet()) {
                        evalJs("window.__ymRuntimeMsg({kind:'open-restored'})")
                    } else {
                        loadOffline()
                    }
                    true
                }
                MENU_STATUS -> {
                    evalJs("YMEngine.summary().then(function(r){try{YMBridge.report(JSON.stringify(r))}catch(e){}})")
                    true
                }
                MENU_UPDATE -> {
                    checkUpdates()
                    true
                }
                else -> false
            }
        }
        popup.show()
    }

    override fun onBackPressed() {
        if (webView.canGoBack()) webView.goBack() else super.onBackPressed()
    }

    override fun onPause() {
        super.onPause()
        CookieManager.getInstance().flush()
        webView.onPause()
        webView.pauseTimers()
    }

    override fun onResume() {
        super.onResume()
        webView.onResume()
        webView.resumeTimers()
    }

    override fun onDestroy() {
        try { if (wakeLock?.isHeld == true) wakeLock?.release() } catch (_: Exception) {}
        wakeLock = null
        webView.destroy()
        super.onDestroy()
    }

    companion object {
        private const val START_URL = "https://music.yandex.ru/"
        private const val DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        private const val MENU_TOGGLE = 1
        private const val MENU_REFRESH = 2
        private const val MENU_RESTORE = 3
        private const val MENU_STATUS = 4
        private const val MENU_UPDATE = 5
    }
}
