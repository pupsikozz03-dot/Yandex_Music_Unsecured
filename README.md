# YM UnCensored — Android

Нативное Android-приложение (WebView-обёртка) с логикой
[Yandex-Music-UnCensored](https://github.com/Iakovyt/Yandex-Music-UnCensored).

## Что внутри

- `app/src/main/assets/www/` — JS/CSS расширения (загружены из репозитория,
  `worker.js` портирован в `ym-engine.js` для работы внутри страницы).
- `MainActivity.kt` — WebView с десктопным UA, инъекция скриптов на
  document_start через `androidx.webkit`, меню (вкл/выкл, обновить базу,
  открыть панель восстановления).
- `YMBridge.kt` — `@JavascriptInterface` мост: SharedPreferences для
  `chrome.storage.local` и ретрансляция `chrome.runtime.sendMessage`
  в `YMEngine.handle()`.
- `shim.js` — polyfill `chrome.*` API внутри страницы.

## Сборка

Нужны JDK 17 и Android SDK (compileSdk 35). Проще всего — Android Studio:
открыть папку `C:\YM_UNS_ANDR`, дать Gradle синхронизироваться, собрать APK.

Или из командной строки (при настроенном `ANDROID_HOME`):

```
gradlew.bat assembleDebug
```

Результат: `app/build/outputs/apk/debug/app-debug.apk`.

## Ограничения

- Аудио-реактивные эффекты (spectrum через tabCapture/offscreen) не работают —
  в WebView нет `tabCapture`. Визуал по обложке работает.
- Подмена аудио работает через те же blob/patch-механизмы, что и в расширении,
  но только если мобильный/десктопный сайт отдаёт треки совместимым образом.
- Каталоги треков грузятся с GitHub (raw.githubusercontent.com) — нужен интернет.
