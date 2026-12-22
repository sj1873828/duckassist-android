package org.duckassist.app;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.DownloadManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.util.Log;
import android.view.KeyEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.URLUtil;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebStorage;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.ProgressBar;
import android.widget.Toast;
import android.widget.EditText;
import android.app.AlertDialog;
import android.content.DialogInterface;
import androidx.core.content.FileProvider;
import android.content.ContentValues;
import android.provider.MediaStore;
import android.util.Base64;
import android.webkit.JavascriptInterface;
import java.io.OutputStream;
import java.io.FileOutputStream;
import java.io.File;
import android.Manifest;
import android.graphics.pdf.PdfRenderer;
import android.graphics.Canvas;
import android.graphics.Color;
import android.os.ParcelFileDescriptor;
import java.io.InputStream;
import android.content.pm.PackageManager;
import android.webkit.PermissionRequest;

import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.media.MediaScannerConnection;
import android.os.StrictMode;
import android.os.Handler;
import android.os.Looper;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import android.speech.tts.TextToSpeech;

import androidx.webkit.URLUtilCompat;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import org.woheller69.freeDroidWarn.FreeDroidWarn;

import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;

public class MainActivity extends Activity {

    private WebView chatWebView;
    private float currentZoomLevel = 100f;
    private ProgressBar progressBar;
    private ValueCallback<Uri[]> mUploadMessage;
    private final static int FILE_CHOOSER_REQUEST_CODE = 1;
    private final static int CAMERA_REQUEST_CODE = 2;
    private final static int CAMERA_PERMISSION_REQUEST_CODE = 124;
    private Uri cameraImageUri = null;
    private final String TAG = "duckAssist";
    private final boolean restricted = false;
    private boolean pendingVoiceChat = false;
    private boolean pendingAutoFocus = false;
    private boolean isPageLoadingComplete = false;
    private boolean pendingContinueLastChat = false;
    private Uri pendingSharedFileUri = null;
    private java.util.List<Uri> pendingSharedFileUris = null;
    private static boolean isSafeMode = false;
    private boolean isImageZoomActive = false;
    private boolean hasInjectedProgressJs = false;
    private TextToSpeech tts = null;
    private boolean isTtsInitialized = false;
    private ClipboardManager.OnPrimaryClipChangedListener clipListener = null;
    private String lastReadText = "";
    private long lastReadTime = 0;

    private static final int TTS_NOTIFICATION_ID = 8882;
    public static final String ACTION_STOP_TTS = "org.duckassist.app.ACTION_STOP_TTS";

    private final BroadcastReceiver ttsStopReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent != null && ACTION_STOP_TTS.equals(intent.getAction())) {
                stopTtsPlayback();
            }
        }
    };

    private void registerTtsReceiver() {
        try {
            IntentFilter filter = new IntentFilter(ACTION_STOP_TTS);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(ttsStopReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
            } else {
                registerReceiver(ttsStopReceiver, filter);
            }
        } catch (Throwable t) {
            Log.e(TAG, "Error registering ttsStopReceiver", t);
        }
    }

    private void unregisterTtsReceiver() {
        try {
            unregisterReceiver(ttsStopReceiver);
        } catch (Throwable ignored) {}
    }

    @JavascriptInterface
    public void stopTtsPlayback() {
        runOnUiThread(() -> {
            if (tts != null) {
                try {
                    tts.stop();
                } catch (Throwable ignored) {}
            }
            dismissTtsNotification();
        });
    }

    private void showTtsNotification(String textBeingRead) {
        try {
            NotificationManager notificationManager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (notificationManager == null) return;

            String channelId = "duck_tts_channel";
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                NotificationChannel channel = new NotificationChannel(
                    channelId,
                    "Reproductor de Voz (TTS)",
                    NotificationManager.IMPORTANCE_LOW
                );
                channel.setDescription("Controles de reproducción para la lectura en voz alta");
                notificationManager.createNotificationChannel(channel);
            }

            Intent stopIntent = new Intent(ACTION_STOP_TTS);
            stopIntent.setPackage(getPackageName());
            int flags = android.app.PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                flags |= android.app.PendingIntent.FLAG_IMMUTABLE;
            }
            android.app.PendingIntent stopPendingIntent = android.app.PendingIntent.getBroadcast(this, 0, stopIntent, flags);

            Intent appIntent = new Intent(this, MainActivity.class);
            appIntent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            android.app.PendingIntent appPendingIntent = android.app.PendingIntent.getActivity(this, 0, appIntent, flags);

            String title = "duckAssist - Lectura por voz";
            String snippet = (textBeingRead != null) ? textBeingRead.trim() : "";
            if (snippet.length() > 120) {
                snippet = snippet.substring(0, 120) + "...";
            }

            Notification.Builder builder;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                builder = new Notification.Builder(this, channelId);
            } else {
                builder = new Notification.Builder(this);
            }

            builder.setSmallIcon(R.mipmap.ic_launcher)
                   .setContentTitle(title)
                   .setContentText(snippet)
                   .setStyle(new Notification.BigTextStyle().bigText(textBeingRead))
                   .setContentIntent(appPendingIntent)
                   .setOngoing(true)
                   .setOnlyAlertOnce(true);

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT_WATCH) {
                Notification.Action stopAction = new Notification.Action.Builder(
                        android.R.drawable.ic_media_pause,
                        "Detener",
                        stopPendingIntent
                ).build();
                builder.addAction(stopAction);
            }

            notificationManager.notify(TTS_NOTIFICATION_ID, builder.build());
        } catch (Throwable t) {
            Log.e(TAG, "Error showing TTS notification player", t);
        }
    }

    private void dismissTtsNotification() {
        try {
            NotificationManager notificationManager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (notificationManager != null) {
                notificationManager.cancel(TTS_NOTIFICATION_ID);
            }
        } catch (Throwable ignored) {}
    }

    private void safeEvaluateJavascript(WebView view, String script) {
        if (isSafeMode || view == null || script == null) return;
        try {
            view.evaluateJavascript(script, null);
        } catch (Throwable t) {
            Log.e(TAG, "Error executing custom tweak script, enabling Safe Mode fallback", t);
            isSafeMode = true;
            
            runOnUiThread(() -> {
                Toast.makeText(MainActivity.this, "Script crash caught! Activating Safe Mode fallback...", Toast.LENGTH_LONG).show();
                if (chatWebView != null) {
                    chatWebView.loadUrl("https://duck.ai/");
                }
            });
        }
    }

    private String pendingDownloadUrl;
    private String pendingDownloadUserAgent;
    private String pendingDownloadContentDisposition;
    private String pendingDownloadMimetype;
    private long pendingDownloadContentLength;

    private boolean isPendingBlob = false;
    private String pendingBlobData;
    private String pendingBlobMimetype;
    private String pendingBlobContentDisposition;
    private String pendingBlobCurrentUrl;

    private static final int DOWNLOAD_PERMISSION_REQUEST_CODE = 456;
    private final String BLOB_JS = "(function() {" +
            "    if (!window.blobHandlerInjected) {" +
            "        window.blobHandlerInjected = true;" +
            "        window.blobMap = window.blobMap || new Map();" +
            "        const oC = URL.createObjectURL;" +
            "        URL.createObjectURL = function(b) {" +
            "            const u = oC.call(URL, b);" +
            "            if (b instanceof Blob) window.blobMap.set(u, b);" +
            "            console.log('Blob created: ' + u);" +
            "            return u;" +
            "        };" +
            "        console.log('Blob Handler Patch Active');" +
            "    }" +
            "    if (!window.idbImageFallbackInjected && typeof IDBDatabase !== 'undefined') {" +
            "        window.idbImageFallbackInjected = true;" +
            "        const origTx = IDBDatabase.prototype.transaction;" +
            "        window.__duckImgStore = window.__duckImgStore || new Map();" +
            "        function createFakeReq(res) {" +
            "            var listeners = {};" +
            "            var req = {" +
            "                result: res," +
            "                error: null," +
            "                readyState: 'done'," +
            "                onsuccess: null," +
            "                onerror: null," +
            "                addEventListener: function(type, cb) {" +
            "                    if (!listeners[type]) listeners[type] = [];" +
            "                    listeners[type].push(cb);" +
            "                }," +
            "                removeEventListener: function(type, cb) {" +
            "                    if (listeners[type]) listeners[type] = listeners[type].filter(function(fn) { return fn !== cb; });" +
            "                }" +
            "            };" +
            "            setTimeout(function() {" +
            "                var evt = { type: 'success', target: req, currentTarget: req };" +
            "                if (typeof req.onsuccess === 'function') { try { req.onsuccess.call(req, evt); } catch(e){} }" +
            "                if (listeners['success']) { listeners['success'].forEach(function(fn) { try { fn.call(req, evt); } catch(e){} }); }" +
            "            }, 0);" +
            "            return req;" +
            "        }" +
            "        IDBDatabase.prototype.transaction = function(storeNames, mode) {" +
            "            var names = Array.isArray(storeNames) ? storeNames : [storeNames];" +
            "            if (names.indexOf('chat-images') !== -1 && !this.objectStoreNames.contains('chat-images')) {" +
            "                console.warn('[DuckAssist] Providing fallback for missing chat-images store');" +
            "                var storeMap = window.__duckImgStore;" +
            "                var txListeners = {};" +
            "                var fakeTx = {" +
            "                    oncomplete: null," +
            "                    onerror: null," +
            "                    onabort: null," +
            "                    abort: function() {}," +
            "                    addEventListener: function(type, cb) {" +
            "                        if (!txListeners[type]) txListeners[type] = [];" +
            "                        txListeners[type].push(cb);" +
            "                    }," +
            "                    removeEventListener: function(type, cb) {" +
            "                        if (txListeners[type]) txListeners[type] = txListeners[type].filter(function(fn) { return fn !== cb; });" +
            "                    }," +
            "                    objectStore: function(name) {" +
            "                        return {" +
            "                            add: function(val) {" +
            "                                var key = (val && val.uuid) ? val.uuid : ('img_' + Date.now());" +
            "                                if (val) storeMap.set(key, val);" +
            "                                return createFakeReq(key);" +
            "                            }," +
            "                            put: function(val) {" +
            "                                var key = (val && val.uuid) ? val.uuid : ('img_' + Date.now());" +
            "                                if (val) storeMap.set(key, val);" +
            "                                return createFakeReq(key);" +
            "                            }," +
            "                            get: function(key) {" +
            "                                return createFakeReq(storeMap.get(key));" +
            "                            }," +
            "                            getAll: function() {" +
            "                                return createFakeReq(Array.from(storeMap.values()));" +
            "                            }," +
            "                            delete: function(key) {" +
            "                                storeMap.delete(key);" +
            "                                return createFakeReq(undefined);" +
            "                            }," +
            "                            clear: function() {" +
            "                                storeMap.clear();" +
            "                                return createFakeReq(undefined);" +
            "                            }," +
            "                            index: function(indexName) {" +
            "                                return {" +
            "                                    getAll: function(chatId) {" +
            "                                        var arr = Array.from(storeMap.values()).filter(function(v) { return v && v.chatId === chatId; });" +
            "                                        return createFakeReq(arr);" +
            "                                    }" +
            "                                };" +
            "                            }" +
            "                        };" +
            "                    }" +
            "                };" +
            "                setTimeout(function() {" +
            "                    var evt = { type: 'complete', target: fakeTx, currentTarget: fakeTx };" +
            "                    if (typeof fakeTx.oncomplete === 'function') { try { fakeTx.oncomplete.call(fakeTx, evt); } catch(e){} }" +
            "                    if (txListeners['complete']) { txListeners['complete'].forEach(function(fn) { try { fn.call(fakeTx, evt); } catch(e){} }); }" +
            "                }, 5);" +
            "                return fakeTx;" +
            "            }" +
            "            return origTx.apply(this, arguments);" +
            "        };" +
            "    }" +
            "})();";

    private final String IMAGE_ZOOM_MONITOR_JS = "(function() {" +
            "    if (window.imageZoomMonitorInjected) return;" +
            "    window.imageZoomMonitorInjected = true;" +
            "    var lastState = false;" +
            "    var check = function() {" +
            "        var el = document.querySelector('.UOuDiDFlbyCQchgZ4909');" +
            "        var isActive = false;" +
            "        if (el) {" +
            "            var style = window.getComputedStyle(el);" +
            "            isActive = style.display !== 'none' && style.visibility !== 'hidden';" +
            "        }" +
            "        if (isActive !== lastState) {" +
            "            lastState = isActive;" +
            "            if (window.Android && window.Android.setImageZoomActive) {" +
            "                window.Android.setImageZoomActive(isActive);" +
            "            }" +
            "        }" +
            "    };" +
            "    var target = document.body || document.documentElement;" +
            "    if (target) {" +
            "        var observer = new MutationObserver(check);" +
            "        observer.observe(target, { childList: true, subtree: true, attributes: true });" +
            "    }" +
            "})();";

    private final String AUTO_FOCUS_JS = "(function() {" +
            "  if (window.isVoiceChatActive || window.__duckAutoFocusDone) return;" +
            "  function isPageLoaded() {" +
            "    if (document.readyState !== 'complete') return false;" +
            "    var loader = document.getElementById('app-loader');" +
            "    if (loader) {" +
            "      var style = window.getComputedStyle(loader);" +
            "      if (style.display !== 'none' && style.visibility !== 'hidden' && parseFloat(style.opacity || '1') > 0) {" +
            "        return false;" +
            "      }" +
            "    }" +
            "    var input = document.querySelector('textarea[name=\"user-prompt\"], textarea, [contenteditable=\"true\"]');" +
            "    if (!input || input.disabled || input.offsetParent === null) return false;" +
            "    var rect = input.getBoundingClientRect();" +
            "    if (rect.width === 0 || rect.height === 0) return false;" +
            "    return true;" +
            "  }" +
            "  function doFocus() {" +
            "    if (window.isVoiceChatActive || window.__duckAutoFocusDone) return true;" +
            "    if (!isPageLoaded()) return false;" +
            "    window.__duckAutoFocusDone = true;" +
            "    setTimeout(function() {" +
            "      if (window.isVoiceChatActive) return;" +
            "      var input = document.querySelector('textarea[name=\"user-prompt\"], textarea, [contenteditable=\"true\"]');" +
            "      if (input && !input.disabled) {" +
            "        input.focus();" +
            "        input.click();" +
            "        if (window.Android && window.Android.showSoftKeyboard) {" +
            "          window.Android.showSoftKeyboard();" +
            "        }" +
            "      }" +
            "    }, 300);" +
            "    return true;" +
            "  }" +
            "  if (!doFocus()) {" +
            "    var attempts = 0;" +
            "    var interval = setInterval(function() {" +
            "      attempts++;" +
            "      if (doFocus() || attempts >= 40) {" +
            "        clearInterval(interval);" +
            "      }" +
            "    }, 150);" +
            "  }" +
            "})();";

    private final String CLIPBOARD_JS = "(function() {" +
            "    if (window.clipboardPatchInjected) return;" +
            "    window.clipboardPatchInjected = true;" +
            "    window.__duckassistCopySeq = window.__duckassistCopySeq || 0;" +
            "    if (navigator.clipboard) {" +
            "        navigator.clipboard.writeText = function(text) {" +
            "            return new Promise((resolve, reject) => {" +
            "                try {" +
            "                    window.__duckassistLastCopiedText = text;" +
            "                    window.__duckassistCopySeq = (window.__duckassistCopySeq || 0) + 1;" +
            "                    Android.copyToClipboard(text);" +
            "                    resolve();" +
            "                } catch(e) {" +
            "                    reject(e);" +
            "                }" +
            "            });" +
            "        };" +
            "    }" +
            "})();";

    private final String SWIPE_SCROLL_JS = "(function() {" +
            "    if (window.swipeScrollInjected) return;" +
            "    window.swipeScrollInjected = true;" +
            "    document.addEventListener('scroll', function(e) {" +
            "        if (e.target && e.target.scrollTop !== undefined) {" +
            "            var isAtTop = e.target.scrollTop === 0;" +
            "            Android.setSwipeEnabled(isAtTop);" +
            "        }" +
            "    }, true);" +
            "    document.addEventListener('click', function(e) {" +
            "        var btn = e.target && e.target.closest('button, [role=\"button\"], a');" +
            "        if (btn) {" +
            "            var text = (btn.innerText || btn.textContent || '').toLowerCase();" +
            "            var hasVoiceSvg = btn.querySelector('path[d*=\"M5.625 0c.345 0 .625.28\"]');" +
            "            if (hasVoiceSvg || text.includes('voice chat')) {" +
            "                window.isVoiceChatActive = true;" +
            "            }" +
            "        }" +
            "    }, true);" +
            "})();";

    private final String RTL_RESOLVER_JS = "(function() {" +
            "    if (window.__aiRtlResolverInjected) {" +
            "        if (typeof window.__aiRtlFix === 'function') window.__aiRtlFix();" +
            "        return;" +
            "    }" +
            "    window.__aiRtlResolverInjected = true;" +
            "    console.log('[ai-rtl-resolver] Initializing DuckAI RTL resolver');" +
            "    function injectStyles() {" +
            "        if (document.getElementById('ai-rtl-resolver-style')) return;" +
            "        var style = document.createElement('style');" +
            "        style.id = 'ai-rtl-resolver-style';" +
            "        style.textContent = \"@import url('https://fonts.googleapis.com/css2?family=Vazirmatn:wght@400;700&display=swap'); \" +" +
            "            \".rtl, [dir=\\\"rtl\\\"], .vazir, .user-message-bubble-color { font-family: 'Vazirmatn', 'Segoe UI', Tahoma, Arial, sans-serif !important; } \" +" +
            "            \"[dir=\\\"rtl\\\"] { direction: rtl !important; text-align: right !important; } \" +" +
            "            \"[dir=\\\"ltr\\\"] { direction: ltr !important; text-align: left !important; } \" +" +
            "            \"[dir=\\\"rtl\\\"] ul, [dir=\\\"rtl\\\"] ol { padding-right: 1.5em !important; padding-left: 0 !important; } \" +" +
            "            \"[dir=\\\"rtl\\\"] blockquote { border-right: 4px solid #ccc !important; border-left: none !important; padding-right: 12px !important; padding-left: 0 !important; }\";" +
            "        (document.head || document.documentElement).appendChild(style);" +
            "    }" +
            "    var PERSIAN_WEIGHT_PERCENTAGE = 30;" +
            "    var PERSIAN_SCRIPT_REGEX = /[\\u0600-\\u06FF\\u0750-\\u077F\\u08A0-\\u08FF\\uFB50-\\uFDFF\\uFE70-\\uFEFF]/;" +
            "    function isEmojiLike(char) {" +
            "        try { return /[\\p{Emoji}\\p{Emoji_Presentation}]/u.test(char); } catch(e) { return false; }" +
            "    }" +
            "    function isIgnorableChar(char) {" +
            "        return /[\\d\\s\\u200E\\u200F\\u200B#@$%^&*()\\-+=_{}[\\]\\\\|:;\"'<>,.?/~`!\\u00AB\\u00BB]/.test(char);" +
            "    }" +
            "    function isRtlScriptChar(char) {" +
            "        return PERSIAN_SCRIPT_REGEX.test(char);" +
            "    }" +
            "    var graphemeSegmenter;" +
            "    function segmentGraphemes(text) {" +
            "        if (typeof Intl !== 'undefined' && Intl.Segmenter) {" +
            "            graphemeSegmenter = graphemeSegmenter || new Intl.Segmenter('en', { granularity: 'grapheme' });" +
            "            return graphemeSegmenter.segment(text);" +
            "        }" +
            "        return Array.from(text).map(function(ch) { return { segment: ch }; });" +
            "    }" +
            "    function detectParagraphDirection(text) {" +
            "        var trimmed = text.trim();" +
            "        if (trimmed.length === 0) return 'ltr';" +
            "        var rtlCount = 0;" +
            "        var ltrCount = 0;" +
            "        var sawMeaningfulChar = false;" +
            "        for (var seg of segmentGraphemes(trimmed)) {" +
            "            var char = seg.segment;" +
            "            if (isEmojiLike(char) || isIgnorableChar(char)) continue;" +
            "            var isRtl = isRtlScriptChar(char);" +
            "            if (!sawMeaningfulChar) {" +
            "                if (isRtl) return 'rtl';" +
            "                sawMeaningfulChar = true;" +
            "            }" +
            "            if (isRtl) rtlCount++;" +
            "            else ltrCount++;" +
            "        }" +
            "        var totalRelevant = rtlCount + ltrCount;" +
            "        if (totalRelevant === 0) return 'ltr';" +
            "        var rtlPercentage = (rtlCount / totalRelevant) * 100;" +
            "        return rtlPercentage > PERSIAN_WEIGHT_PERCENTAGE ? 'rtl' : 'ltr';" +
            "    }" +
            "    function setElementDirection(element, direction) {" +
            "        if (!element || element.getAttribute('dir') === direction) return;" +
            "        element.setAttribute('dir', direction);" +
            "    }" +
            "    var directionCache = new WeakMap();" +
            "    function getElementText(element) {" +
            "        if (element instanceof HTMLTextAreaElement || element.tagName === 'TEXTAREA' || element.tagName === 'INPUT') {" +
            "            return element.value;" +
            "        }" +
            "        return element.textContent || '';" +
            "    }" +
            "    var LTR_ONLY_SELECTOR = 'pre, code, .code-block, [id^=\"heading-\"][id*=\"assistant-message\"], .katex, .katex-html';" +
            "    var APPLY_DIRECTION_SELECTOR = '[name=\"user-prompt\"], [data-testid=\"user-message\"] p, [id*=\"assistant-message\"]:not([id^=\"heading-\"]) p';" +
            "    var TABLES_SELECTOR = 'table';" +
            "    function applyDetectedDirection(elements, getText) {" +
            "        for (var i = 0; i < elements.length; i++) {" +
            "            var element = elements[i];" +
            "            var text = getText(element);" +
            "            var cached = directionCache.get(element);" +
            "            var direction;" +
            "            if (cached !== undefined && cached.text === text) {" +
            "                direction = cached.direction;" +
            "            } else {" +
            "                direction = detectParagraphDirection(text);" +
            "                directionCache.set(element, { text: text, direction: direction });" +
            "            }" +
            "            setElementDirection(element, direction);" +
            "        }" +
            "    }" +
            "    function applyTableDirection(tables) {" +
            "        for (var t = 0; t < tables.length; t++) {" +
            "            var table = tables[t];" +
            "            var text = '';" +
            "            var cells = table.querySelectorAll('th, td');" +
            "            for (var c = 0; c < cells.length; c++) {" +
            "                text += getElementText(cells[c]);" +
            "            }" +
            "            var tableDir = detectParagraphDirection(text);" +
            "            if (tableDir === 'rtl') {" +
            "                for (var c = 0; c < cells.length; c++) {" +
            "                    setElementDirection(cells[c], tableDir);" +
            "                    cells[c].style.textAlign = 'right';" +
            "                }" +
            "            }" +
            "        }" +
            "    }" +
            "    function forceLtrDirection(elements) {" +
            "        for (var i = 0; i < elements.length; i++) {" +
            "            setElementDirection(elements[i], 'ltr');" +
            "        }" +
            "    }" +
            "    function fixDuckaiDirection() {" +
            "        applyDetectedDirection(document.querySelectorAll(APPLY_DIRECTION_SELECTOR), getElementText);" +
            "        applyTableDirection(document.querySelectorAll(TABLES_SELECTOR));" +
            "        forceLtrDirection(document.querySelectorAll(LTR_ONLY_SELECTOR));" +
            "    }" +
            "    window.__aiRtlFix = fixDuckaiDirection;" +
            "    document.addEventListener('input', function(e) {" +
            "        if (e.target && (e.target.matches && e.target.matches('[name=\"user-prompt\"]') || e.target.tagName === 'TEXTAREA')) {" +
            "            var dir = detectParagraphDirection(e.target.value);" +
            "            setElementDirection(e.target, dir);" +
            "        }" +
            "    }, true);" +
            "    var mutationCallbacks = [fixDuckaiDirection];" +
            "    var bodyObserver;" +
            "    var pendingFrame;" +
            "    function flushMutationCallbacks() {" +
            "        pendingFrame = undefined;" +
            "        for (var i = 0; i < mutationCallbacks.length; i++) {" +
            "            try { mutationCallbacks[i](); } catch (err) { console.error('[ai-rtl-resolver] callback error', err); }" +
            "        }" +
            "        if (bodyObserver) bodyObserver.takeRecords();" +
            "    }" +
            "    function scheduleFlush() {" +
            "        if (pendingFrame !== undefined) return;" +
            "        pendingFrame = requestAnimationFrame(flushMutationCallbacks);" +
            "    }" +
            "    function observeBodyMutations() {" +
            "        var body = document.body || document.documentElement;" +
            "        if (!body) return;" +
            "        bodyObserver = new MutationObserver(scheduleFlush);" +
            "        bodyObserver.observe(body, { childList: true, subtree: true });" +
            "        window.__aiRtlObserver = bodyObserver;" +
            "    }" +
            "    injectStyles();" +
            "    fixDuckaiDirection();" +
            "    observeBodyMutations();" +
            "    if (!bodyObserver && document.readyState === 'loading') {" +
            "        document.addEventListener('DOMContentLoaded', function() {" +
            "            injectStyles();" +
            "            fixDuckaiDirection();" +
            "            observeBodyMutations();" +
            "        });" +
            "    }" +
            "})();";

    private final String RTL_CLEANUP_JS = "(function() {" +
            "    window.__aiRtlResolverInjected = false;" +
            "    if (window.__aiRtlObserver) {" +
            "        window.__aiRtlObserver.disconnect();" +
            "        window.__aiRtlObserver = null;" +
            "    }" +
            "    var style = document.getElementById('ai-rtl-resolver-style');" +
            "    if (style) style.remove();" +
            "    document.querySelectorAll('[dir=\"rtl\"]').forEach(function(el) {" +
            "        el.removeAttribute('dir');" +
            "    });" +
            "})();";

    private final String VOICE_JS = "(function() {" +
            "  window.isVoiceChatActive = true;" +
            "  console.log('Voice Chat Trigger Started');" +
            "  function tryClick() {" +
            "    var sidebarPath = document.querySelector('path[d*=\"M9.41 10.125a.625.625 0 1 1 0 1.25H1.624\"]');" +
            "    var sidebarBtn = sidebarPath ? sidebarPath.closest('button, [role=\"button\"]') : null;" +
            "    if (!sidebarBtn) {" +
            "        sidebarBtn = document.querySelector('button[aria-label*=\"sidebar\"], button[aria-label*=\"Sidebar\"]');" +
            "    }" +
            "    if (sidebarBtn && sidebarBtn.offsetParent !== null) {" +
            "      console.log('Opening sidebar first...');" +
            "      sidebarBtn.click();" +
            "    }" +
            "    var allPaths = document.querySelectorAll('path[d*=\"M5.625 0c.345 0 .625.28\"]');" +
            "    for (var i = 0; i < allPaths.length; i++) {" +
            "        var btn = allPaths[i].closest('button, [role=\"button\"]');" +
            "        if (btn) {" +
            "            console.log('Voice Chat found by SVG icon!');" +
            "            btn.click();" +
            "            return true;" +
            "        }" +
            "    }" +
            "    var elements = document.querySelectorAll('button, [role=\"button\"], div > span, a');" +
            "    for (var i = 0; i < elements.length; i++) {" +
            "      var text = (elements[i].innerText || elements[i].textContent || '').trim();" +
            "      if (text.toLowerCase().includes('voice chat')) {" +
            "        console.log('Target found by text: ' + text);" +
            "        var clickTarget = elements[i];" +
            "        while (clickTarget && clickTarget.tagName !== 'BUTTON' && clickTarget.getAttribute('role') !== 'button' && clickTarget.tagName !== 'A') {" +
            "           clickTarget = clickTarget.parentElement;" +
            "        }" +
            "        if (!clickTarget) clickTarget = elements[i];" +
            "        clickTarget.click();" +
            "        return true;" +
            "      }" +
            "    }" +
            "    return false;" +
            "  }" +
            "  if (!tryClick()) {" +
            "    console.log('Waiting for buttons...');" +
            "    var observer = new MutationObserver(function(mutations, obs) {" +
            "      if (tryClick()) {" +
            "        obs.disconnect();" +
            "        clearInterval(fallbackInterval);" +
            "      }" +
            "    });" +
            "    observer.observe(document.body, { childList: true, subtree: true });" +
            "    var fallbackInterval = setInterval(tryClick, 1000);" +
            "    setTimeout(function() { " +
            "      observer.disconnect(); " +
            "      clearInterval(fallbackInterval); " +
            "      console.log('Timeout after 15s');" +
            "    }, 15000);" +
            "  }" +
            "})();";

    private final String SETTINGS_INJECT_JS = "(function() {" +
            "    function setNativeTextareaValue(textarea, val) {" +
            "        if (!textarea) return;" +
            "        try {" +
            "            var valueSetter = Object.getOwnPropertyDescriptor(window.HTMLTextAreaElement.prototype, 'value').set;" +
            "            valueSetter.call(textarea, val);" +
            "        } catch(e) {" +
            "            textarea.value = val;" +
            "        }" +
            "        textarea.dispatchEvent(new Event('input', { bubbles: true }));" +
            "        textarea.dispatchEvent(new Event('change', { bubbles: true }));" +
            "    }" +
            "    window.duckassistInsertPromptIntoChat = function(promptText, presetId) {" +
            "        var textarea = document.querySelector('textarea[name=\"user-prompt\"], textarea');" +
            "        if (!textarea) return;" +
            "        var currentVal = textarea.value || '';" +
            "        var lastPrompt = window.__duckassistLastInsertedPrompt || '';" +
            "        var replaced = false;" +
            "        if (lastPrompt && lastPrompt.trim().length > 0 && currentVal.indexOf(lastPrompt) !== -1) {" +
            "            var newVal = currentVal.replace(lastPrompt, promptText);" +
            "            setNativeTextareaValue(textarea, newVal);" +
            "            replaced = true;" +
            "        } else {" +
            "            var allPrompts = window.__duckassistAllPrompts || [];" +
            "            for (var i = 0; i < allPrompts.length; i++) {" +
            "                var existingP = allPrompts[i];" +
            "                if (existingP && existingP.trim().length > 0 && currentVal.indexOf(existingP) !== -1) {" +
            "                    var newVal2 = currentVal.replace(existingP, promptText);" +
            "                    setNativeTextareaValue(textarea, newVal2);" +
            "                    replaced = true;" +
            "                    break;" +
            "                }" +
            "            }" +
            "        }" +
            "        if (!replaced) {" +
            "            if (!currentVal.trim()) {" +
            "                setNativeTextareaValue(textarea, promptText);" +
            "            } else {" +
            "                var sep = currentVal.endsWith('\\n\\n') ? '' : (currentVal.endsWith('\\n') ? '\\n' : '\\n\\n');" +
            "                setNativeTextareaValue(textarea, currentVal + sep + promptText);" +
            "            }" +
            "        }" +
            "        window.__duckassistLastInsertedPrompt = promptText;" +
            "        textarea.focus();" +
            "        if (typeof Android !== 'undefined' && Android.recordPromptUse) {" +
            "            Android.recordPromptUse(presetId);" +
            "        }" +
            "        if (window.duckassistCloseDropdown) window.duckassistCloseDropdown();" +
            "        if (window.duckassistCloseSlashPopup) window.duckassistCloseSlashPopup();" +
            "    };" +
            "    window.duckassistCloseDropdown = function() {" +
            "        var existing = document.getElementById('duckassist-presets-dropdown');" +
            "        if (existing) existing.remove();" +
            "    };" +
            "    window.duckassistCloseSlashPopup = function() {" +
            "        var existing = document.getElementById('duckassist-slash-popup');" +
            "        if (existing) existing.remove();" +
            "    };" +
            "    function escapeHtml(s) {" +
            "        return (s || '').replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/\"/g, '&quot;');" +
            "    }" +
            "    function getPresetsData() {" +
            "        var data = { presets: [], activeId: '' };" +
            "        if (typeof Android !== 'undefined' && Android.getPromptPresetsJson) {" +
            "            try {" +
            "                data = JSON.parse(Android.getPromptPresetsJson());" +
            "            } catch (err) {}" +
            "        }" +
            "        var presets = data.presets || [];" +
            "        presets.sort(function(a, b) {" +
            "            return (b.use_count || 0) - (a.use_count || 0);" +
            "        });" +
            "        window.__duckassistAllPrompts = presets.map(function(p) { return p.prompt; }).filter(Boolean);" +
            "        return { presets: presets, activeId: data.activeId || '' };" +
            "    }" +
            "    function injectTopButtons() {" +
            "        var webSettingsPath = document.querySelector('path[d^=\"M5.647 14.153\"]');" +
            "        var webSettingsBtn = webSettingsPath ? webSettingsPath.closest('button, [role=\"button\"]') : null;" +
            "        if (webSettingsBtn && !document.querySelector('.duckassist-native-settings-btn')) {" +
            "            var presetsBtn = webSettingsBtn.cloneNode(true);" +
            "            presetsBtn.classList.add('duckassist-native-presets-btn');" +
            "            presetsBtn.setAttribute('title', 'Prompts preestablecidos');" +
            "            presetsBtn.setAttribute('aria-label', 'Prompts preestablecidos');" +
            "            var presetsSvg = presetsBtn.querySelector('svg');" +
            "            if (presetsSvg) {" +
            "                presetsSvg.innerHTML = '<path fill=\"currentColor\" d=\"M3 18h18v-2H3v2zm0-5h18v-2H3v2zm0-7v2h18V6H3z\"/>';" +
            "            }" +
            "            presetsBtn.style.marginLeft = '4px';" +
            "            presetsBtn.style.marginRight = '4px';" +
            "            var ourBtn = webSettingsBtn.cloneNode(true);" +
            "            ourBtn.classList.add('duckassist-native-settings-btn');" +
            "            ourBtn.setAttribute('title', 'Configuración');" +
            "            ourBtn.setAttribute('aria-label', 'Configuración');" +
            "            var svg = ourBtn.querySelector('svg');" +
            "            if (svg) {" +
            "                svg.innerHTML = '<path fill=\"currentColor\" d=\"M22.7 19l-9.1-9.1c.9-2.3.4-5-1.5-6.9-2-2-5-2.4-7.4-1.3L9 6 6 9 1.6 4.3C.5 6.7.9 9.8 2.9 11.8c1.9 1.9 4.6 2.4 6.9 1.5l9.1 9.1c.4.4 1 .4 1.4 0l2.3-2.3c.5-.4.5-1.1.1-1.1z\"/>';" +
            "            }" +
            "            ourBtn.style.marginLeft = '4px';" +
            "            ourBtn.style.marginRight = '8px';" +
            "            ourBtn.addEventListener('click', function(e) {" +
            "                e.stopPropagation();" +
            "                e.preventDefault();" +
            "                window.duckassistCloseDropdown();" +
            "                window.duckassistCloseSlashPopup();" +
            "                if (typeof Android !== 'undefined' && Android.showSettingsDialog) {" +
            "                    Android.showSettingsDialog();" +
            "                }" +
            "            });" +
            "            webSettingsBtn.parentNode.insertBefore(presetsBtn, webSettingsBtn.nextSibling);" +
            "            presetsBtn.parentNode.insertBefore(ourBtn, presetsBtn.nextSibling);" +
            "            presetsBtn.addEventListener('click', function(e) {" +
            "                e.stopPropagation();" +
            "                e.preventDefault();" +
            "                var existing = document.getElementById('duckassist-presets-dropdown');" +
            "                if (existing) {" +
            "                    existing.remove();" +
            "                    return;" +
            "                }" +
            "                var pData = getPresetsData();" +
            "                var presets = pData.presets;" +
            "                var activeId = pData.activeId;" +
            "                var dropdown = document.createElement('div');" +
            "                dropdown.id = 'duckassist-presets-dropdown';" +
            "                dropdown.style.position = 'fixed';" +
            "                dropdown.style.zIndex = '999999';" +
            "                dropdown.style.background = '#1e1f23';" +
            "                dropdown.style.color = '#f5f6f7';" +
            "                dropdown.style.border = '1px solid rgba(255,255,255,0.18)';" +
            "                dropdown.style.borderRadius = '14px';" +
            "                dropdown.style.boxShadow = '0 16px 40px rgba(0,0,0,0.65)';" +
            "                dropdown.style.left = '14px';" +
            "                dropdown.style.right = '14px';" +
            "                dropdown.style.maxWidth = '480px';" +
            "                dropdown.style.margin = '0 auto';" +
            "                var rect = presetsBtn.getBoundingClientRect();" +
            "                dropdown.style.top = (rect.bottom + 8) + 'px';" +
            "                dropdown.style.fontFamily = 'system-ui, -apple-system, sans-serif';" +
            "                dropdown.style.fontSize = '13px';" +
            "                dropdown.style.overflow = 'hidden';" +
            "                dropdown.style.display = 'flex';" +
            "                dropdown.style.flexDirection = 'column';" +
            "                dropdown.style.maxHeight = '75vh';" +
            "                var html = '<div style=\"padding:10px 14px; font-weight:700; font-size:11px; text-transform:uppercase; letter-spacing:0.06em; color:#de5833; border-bottom:1px solid rgba(255,255,255,0.1); display:flex; justify-content:space-between; align-items:center;\">';" +
            "                html += '<span>Prompts</span><span style=\"font-size:14px; cursor:pointer; opacity:0.6; padding:2px 6px;\" onclick=\"window.duckassistCloseDropdown()\">✕</span></div>';" +
            "                html += '<div style=\"padding:8px 12px; border-bottom:1px solid rgba(255,255,255,0.1); background:rgba(0,0,0,0.25); display:flex; align-items:center; gap:8px;\">';" +
            "                html += '<span style=\"opacity:0.6; font-size:13px;\">🔍</span>';" +
            "                html += '<input type=\"text\" id=\"duckassist-filter-input\" placeholder=\"Filtrar prompts o /atajos...\" style=\"flex:1; background:transparent; border:none; color:#ffffff; font-size:13px; outline:none;\" autocomplete=\"off\" />';" +
            "                html += '</div>';" +
            "                html += '<div id=\"duckassist-presets-list\" style=\"overflow-y:auto; flex:1; max-height:280px;\">';" +
            "                var isNone = !activeId || activeId === '' || activeId === 'none';" +
            "                html += '<div class=\"duckassist-preset-item\" data-title=\"Sin sufijo\" data-shortcut=\"\" style=\"padding:10px 14px; cursor:pointer; display:flex; justify-content:space-between; align-items:center; background:' + (isNone ? 'rgba(222,88,51,0.15)' : 'transparent') + ';\" onclick=\"if(window.Android) window.Android.selectPromptPreset(\\'\\'); window.duckassistCloseDropdown();\">';" +
            "                html += '<span style=\"font-weight:500;' + (isNone ? 'color:#de5833;' : '') + '\">Sin sufijo (Por defecto)</span>';" +
            "                if (isNone) html += '<span style=\"color:#de5833; font-weight:bold;\">✓</span>';" +
            "                html += '</div>';" +
            "                presets.forEach(function(p) {" +
            "                    var isCurrent = (p.id === activeId);" +
            "                    var escapedTitle = escapeHtml(p.title || 'Sin título');" +
            "                    var sc = p.shortcut ? escapeHtml(p.shortcut) : '';" +
            "                    var snippet = escapeHtml((p.prompt || '').substring(0, 40));" +
            "                    var uses = p.use_count || 0;" +
            "                    html += '<div class=\"duckassist-preset-item\" data-id=\"' + p.id + '\" data-title=\"' + escapedTitle + '\" data-shortcut=\"' + sc + '\" style=\"padding:10px 14px; display:flex; justify-content:space-between; align-items:center; border-top:1px solid rgba(255,255,255,0.05); background:' + (isCurrent ? 'rgba(222,88,51,0.12)' : 'transparent') + '; gap:12px;\">';" +
            "                    html += '<div class=\"duckassist-preset-info\" style=\"flex:1; overflow:hidden; cursor:pointer;\" onclick=\"if(window.Android) window.Android.selectPromptPreset(\\'' + p.id + '\\'); window.duckassistCloseDropdown();\">';" +
            "                    html += '<div style=\"display:flex; align-items:center; gap:6px;\">';" +
            "                    html += '<span style=\"font-weight:600;' + (isCurrent ? 'color:#de5833;' : '') + '\">' + escapedTitle + '</span>';" +
            "                    if (sc) html += '<span style=\"font-size:11px; font-weight:600; background:rgba(222,88,51,0.22); color:#de5833; padding:1px 6px; border-radius:4px;\">' + sc + '</span>';" +
            "                    html += '</div>';" +
            "                    html += '<div style=\"font-size:11px; opacity:0.6; white-space:nowrap; overflow:hidden; text-overflow:ellipsis; margin-top:2px;\">' + (snippet ? snippet : ('Usado ' + uses + ' veces')) + '</div>';" +
            "                    html += '</div>';" +
            "                    html += '<div style=\"display:flex; align-items:center; gap:8px; flex-shrink:0;\">';" +
            "                    if (isCurrent) html += '<span style=\"color:#de5833; font-weight:bold; font-size:14px;\">✓</span>';" +
            "                    html += '<button type=\"button\" class=\"duckassist-enter-btn\" data-id=\"' + p.id + '\" title=\"Insertar en el chat (Enter)\" style=\"display:inline-flex; align-items:center; gap:5px; background:#de5833; color:#ffffff; border:none; border-radius:8px; padding:6px 12px; font-size:12px; font-weight:700; cursor:pointer;\">';" +
            "                    html += '<svg width=\"12\" height=\"12\" viewBox=\"0 0 24 24\" fill=\"none\" stroke=\"currentColor\" stroke-width=\"2.5\" stroke-linecap=\"round\" stroke-linejoin=\"round\"><polyline points=\"9 10 4 15 9 20\"></polyline><path d=\"M20 4v7a4 4 0 0 1-4 4H4\"></path></svg>';" +
            "                    html += '<span>Enter</span></button>';" +
            "                    html += '</div>';" +
            "                    html += '</div>';" +
            "                });" +
            "                html += '<div id=\"duckassist-filter-empty\" style=\"display:none; padding:16px; text-align:center; opacity:0.6; font-size:12px;\">No se encontraron prompts</div>';" +
            "                html += '</div>';" +
            "                html += '<div style=\"padding:10px 14px; border-top:1px solid rgba(255,255,255,0.1); background:rgba(0,0,0,0.25); font-size:12px; font-weight:600; color:#de5833; cursor:pointer; display:flex; align-items:center; gap:6px;\" onclick=\"if(window.Android && window.Android.showSettingsDialog) window.Android.showSettingsDialog(); window.duckassistCloseDropdown();\">';" +
            "                html += '<span>⚙️ Administrar prompts...</span></div>';" +
            "                dropdown.innerHTML = html;" +
            "                document.body.appendChild(dropdown);" +
            "                var filterInput = document.getElementById('duckassist-filter-input');" +
            "                if (filterInput) {" +
            "                    filterInput.addEventListener('input', function() {" +
            "                        var q = (filterInput.value || '').trim().toLowerCase();" +
            "                        var items = dropdown.querySelectorAll('.duckassist-preset-item');" +
            "                        var count = 0;" +
            "                        items.forEach(function(item) {" +
            "                            var t = item.getAttribute('data-title') || '';" +
            "                            var s = item.getAttribute('data-shortcut') || '';" +
            "                            if (!q || t.toLowerCase().indexOf(q) !== -1 || s.toLowerCase().indexOf(q) !== -1) {" +
            "                                item.style.display = 'flex';" +
            "                                count++;" +
            "                            } else {" +
            "                                item.style.display = 'none';" +
            "                            }" +
            "                        });" +
            "                        var emptyEl = document.getElementById('duckassist-filter-empty');" +
            "                        if (emptyEl) emptyEl.style.display = count === 0 ? 'block' : 'none';" +
            "                    });" +
            "                    setTimeout(function() { filterInput.focus(); }, 100);" +
            "                }" +
            "                dropdown.querySelectorAll('.duckassist-enter-btn').forEach(function(btn) {" +
            "                    btn.addEventListener('click', function(ev) {" +
            "                        ev.stopPropagation();" +
            "                        ev.preventDefault();" +
            "                        var pId = btn.getAttribute('data-id');" +
            "                        var pr = presets.find(function(item) { return item.id === pId; });" +
            "                        if (pr) {" +
            "                            window.duckassistInsertPromptIntoChat(pr.prompt, pr.id);" +
            "                        }" +
            "                    });" +
            "                });" +
            "            });" +
            "            return true;" +
            "        }" +
            "        return false;" +
            "    }" +
            "    function showSlashMenu(textarea, filterQuery, replaceRange) {" +
            "        window.duckassistCloseSlashPopup();" +
            "        var pData = getPresetsData();" +
            "        var presets = pData.presets;" +
            "        if (!presets || presets.length === 0) return;" +
            "        var q = (filterQuery || '').trim().toLowerCase();" +
            "        if (q.startsWith('/')) q = q.substring(1);" +
            "        var filtered = presets.filter(function(p) {" +
            "            if (!q) return true;" +
            "            var sc = (p.shortcut || '').toLowerCase().replace(/^\\//, '');" +
            "            var t = (p.title || '').toLowerCase();" +
            "            return sc.indexOf(q) === 0 || t.indexOf(q) !== -1;" +
            "        });" +
            "        if (filtered.length === 0) return;" +
            "        var popup = document.createElement('div');" +
            "        popup.id = 'duckassist-slash-popup';" +
            "        popup.style.position = 'fixed';" +
            "        popup.style.zIndex = '999999';" +
            "        popup.style.background = '#1e1f23';" +
            "        popup.style.color = '#f5f6f7';" +
            "        popup.style.border = '1px solid rgba(255,255,255,0.2)';" +
            "        popup.style.borderRadius = '12px';" +
            "        popup.style.boxShadow = '0 12px 36px rgba(0,0,0,0.65)';" +
            "        popup.style.left = '14px';" +
            "        popup.style.right = '14px';" +
            "        popup.style.maxWidth = '460px';" +
            "        popup.style.margin = '0 auto';" +
            "        var tRect = textarea.getBoundingClientRect();" +
            "        var bottomOffset = window.innerHeight - tRect.top + 6;" +
            "        popup.style.bottom = bottomOffset + 'px';" +
            "        popup.style.maxHeight = '240px';" +
            "        popup.style.overflowY = 'auto';" +
            "        popup.style.fontFamily = 'system-ui, -apple-system, sans-serif';" +
            "        popup.style.fontSize = '13px';" +
            "        var phtml = '<div style=\"padding:8px 12px; font-weight:700; font-size:11px; text-transform:uppercase; letter-spacing:0.06em; color:#de5833; border-bottom:1px solid rgba(255,255,255,0.1); display:flex; justify-content:space-between; align-items:center;\">';" +
            "        phtml += '<span>Atajos de Prompts (/)</span><span style=\"cursor:pointer; opacity:0.6; padding:2px 4px;\" onclick=\"window.duckassistCloseSlashPopup()\">✕</span></div>';" +
            "        filtered.forEach(function(p, idx) {" +
            "            var sc = p.shortcut ? escapeHtml(p.shortcut) : ('/' + (idx + 1));" +
            "            var t = escapeHtml(p.title || 'Sin título');" +
            "            var snip = escapeHtml((p.prompt || '').substring(0, 36));" +
            "            phtml += '<div class=\"duckassist-slash-item\" data-id=\"' + p.id + '\" style=\"padding:9px 12px; display:flex; justify-content:space-between; align-items:center; cursor:pointer; border-top:1px solid rgba(255,255,255,0.05);\">';" +
            "            phtml += '<div style=\"flex:1; overflow:hidden; margin-right:8px;\">';" +
            "            phtml += '<div style=\"display:flex; align-items:center; gap:6px;\">';" +
            "            phtml += '<span style=\"font-weight:700; color:#de5833; font-family:monospace; font-size:13px;\">' + sc + '</span>';" +
            "            phtml += '<span style=\"font-weight:600;\">' + t + '</span>';" +
            "            phtml += '</div>';" +
            "            if (snip) phtml += '<div style=\"font-size:11px; opacity:0.6; white-space:nowrap; overflow:hidden; text-overflow:ellipsis; margin-top:2px;\">' + snip + '</div>';" +
            "            phtml += '</div>';" +
            "            phtml += '<span style=\"font-size:11px; color:#de5833; font-weight:700;\">↵</span>';" +
            "            phtml += '</div>';" +
            "        });" +
            "        popup.innerHTML = phtml;" +
            "        document.body.appendChild(popup);" +
            "        popup.querySelectorAll('.duckassist-slash-item').forEach(function(item) {" +
            "            item.addEventListener('click', function(ev) {" +
            "                ev.stopPropagation();" +
            "                ev.preventDefault();" +
            "                var pId = item.getAttribute('data-id');" +
            "                var pr = presets.find(function(p) { return p.id === pId; });" +
            "                if (pr) {" +
            "                    if (replaceRange) {" +
            "                        var val = textarea.value || '';" +
            "                        var before = val.substring(0, replaceRange.start);" +
            "                        var after = val.substring(replaceRange.end);" +
            "                        var currentVal = textarea.value || '';" +
            "                        var lastPrompt = window.__duckassistLastInsertedPrompt || '';" +
            "                        var newFull;" +
            "                        if (lastPrompt && currentVal.indexOf(lastPrompt) !== -1) {" +
            "                            newFull = currentVal.replace(lastPrompt, pr.prompt);" +
            "                        } else {" +
            "                            newFull = before + pr.prompt + after;" +
            "                        }" +
            "                        setNativeTextareaValue(textarea, newFull);" +
            "                        window.__duckassistLastInsertedPrompt = pr.prompt;" +
            "                        if (typeof Android !== 'undefined' && Android.recordPromptUse) {" +
            "                            Android.recordPromptUse(pr.id);" +
            "                        }" +
            "                    } else {" +
            "                        window.duckassistInsertPromptIntoChat(pr.prompt, pr.id);" +
            "                    }" +
            "                }" +
            "                window.duckassistCloseSlashPopup();" +
            "                textarea.focus();" +
            "            });" +
            "        });" +
            "    }" +
            "    function shareLatestAiResponse() {" +
            "        var text = '';" +
            "        var usedNativeCopy = false;" +
            "        var copyBtns = document.querySelectorAll('button[aria-label*=\"copy\" i], button[aria-label*=\"copiar\" i], button[title*=\"copy\" i], button[title*=\"copiar\" i], [data-testid*=\"copy\" i]');" +
            "        if (copyBtns && copyBtns.length > 0) {" +
            "            var lastCopy = copyBtns[copyBtns.length - 1];" +
            "            var seqBefore = window.__duckassistCopySeq || 0;" +
            "            try {" +
            "                lastCopy.click();" +
            "                if ((window.__duckassistCopySeq || 0) !== seqBefore && window.__duckassistLastCopiedText) {" +
            "                    text = window.__duckassistLastCopiedText.trim();" +
            "                    usedNativeCopy = true;" +
            "                }" +
            "            } catch(e) {}" +
            "        }" +
            "        var headings = document.querySelectorAll('[id^=\"heading-\"][id*=\"assistant-message\"], [id^=\"heading-assistant-message\"], [id^=\"heading-\"]');" +
            "        var lastHeading = headings && headings.length > 0 ? headings[headings.length - 1] : null;" +
            "        var headingText = lastHeading ? (lastHeading.innerText || lastHeading.textContent || '').trim() : '';" +
            "        if (!text && lastHeading) {" +
            "            var parts = [];" +
            "            var sib = lastHeading.nextElementSibling;" +
            "            while (sib) {" +
            "                if (!sib.matches || !sib.matches('footer, [class*=\"toolbar\"], [class*=\"action\"], [role=\"toolbar\"]')) {" +
            "                    var cloneSib = sib.cloneNode(true);" +
            "                    cloneSib.querySelectorAll('button, svg, [role=\"button\"], footer, [class*=\"toolbar\"], [class*=\"action\"], [id^=\"heading-\"]').forEach(function(el) { el.remove(); });" +
            "                    var st = (cloneSib.innerText || cloneSib.textContent || '').trim();" +
            "                    if (st) parts.push(st);" +
            "                }" +
            "                sib = sib.nextElementSibling;" +
            "            }" +
            "            if (parts.length > 0) {" +
            "                text = parts.join('\\n\\n');" +
            "            }" +
            "        }" +
            "        if (!text) {" +
            "            var searchScope = null;" +
            "            if (lastHeading) {" +
            "                searchScope = lastHeading.closest('article, [data-testid*=\"message\"], [class*=\"message\"], section') || lastHeading.parentElement;" +
            "            } else if (copyBtns && copyBtns.length > 0) {" +
            "                searchScope = copyBtns[copyBtns.length - 1].closest('article, [data-testid*=\"message\"], [class*=\"message\"], section');" +
            "            }" +
            "            if (!searchScope) {" +
            "                var articles = document.querySelectorAll('main article, [role=\"main\"] article, div[data-testid=\"conversation\"] > div');" +
            "                if (articles && articles.length > 0) {" +
            "                    searchScope = articles[articles.length - 1];" +
            "                }" +
            "            }" +
            "            if (searchScope) {" +
            "                var cloneScope = searchScope.cloneNode(true);" +
            "                cloneScope.querySelectorAll('[id^=\"heading-\"], header, [role=\"heading\"], h1, h2, h3, h4, h5, h6, [class*=\"model\" i], [class*=\"header\" i], [data-testid*=\"header\" i], [data-testid*=\"model\" i], button, svg, [role=\"button\"], footer, [class*=\"toolbar\" i], [class*=\"action\" i]').forEach(function(el) { el.remove(); });" +
            "                text = (cloneScope.innerText || cloneScope.textContent || '').trim();" +
            "            }" +
            "        }" +
            "        if (!text && window.__duckassistLastCopiedText) {" +
            "            var cText = window.__duckassistLastCopiedText.trim();" +
            "            if (cText && (!headingText || cText !== headingText)) {" +
            "                text = cText;" +
            "            }" +
            "        }" +
            "        if (text && headingText) {" +
            "            if (text === headingText) {" +
            "                text = '';" +
            "            } else if (text.indexOf(headingText) === 0) {" +
            "                text = text.substring(headingText.length).trim();" +
            "            }" +
            "        }" +
            "        if (text) {" +
            "            if (!usedNativeCopy && typeof Android !== 'undefined' && Android.copyToClipboard) {" +
            "                Android.copyToClipboard(text);" +
            "            }" +
            "            if (typeof Android !== 'undefined' && Android.shareText) {" +
            "                Android.shareText(text);" +
            "            }" +
            "        } else {" +
            "            if (typeof Android !== 'undefined' && Android.showToast) {" +
            "                Android.showToast('No se encontró ninguna respuesta de la IA para compartir');" +
            "            }" +
            "        }" +
            "    }" +
            "    function setupSlashButtonAndInput() {" +
            "        var textarea = document.querySelector('textarea[name=\"user-prompt\"], textarea');" +
            "        if (!textarea) return false;" +
            "        textarea.style.setProperty('padding-left', '40px', 'important');" +
            "        textarea.style.setProperty('padding-right', '76px', 'important');" +
            "        var parent = textarea.parentElement;" +
            "        if (parent) {" +
            "            parent.style.position = 'relative';" +
            "            if (!document.getElementById('duckassist-input-slash-btn')) {" +
            "                var slashBtn = document.createElement('button');" +
            "                slashBtn.id = 'duckassist-input-slash-btn';" +
            "                slashBtn.type = 'button';" +
            "                slashBtn.title = 'Atajos de prompts (/)';" +
            "                slashBtn.innerHTML = '<span style=\"display:block; font-family:monospace; font-weight:800; font-size:15px; line-height:1; color:#de5833;\">/</span>';" +
            "                slashBtn.style.position = 'absolute';" +
            "                slashBtn.style.left = '9px';" +
            "                slashBtn.style.top = '10px';" +
            "                slashBtn.style.width = '24px';" +
            "                slashBtn.style.height = '24px';" +
            "                slashBtn.style.border = '1.8px solid #de5833';" +
            "                slashBtn.style.borderRadius = '6px';" +
            "                slashBtn.style.background = 'rgba(222,88,51,0.18)';" +
            "                slashBtn.style.display = 'flex';" +
            "                slashBtn.style.alignItems = 'center';" +
            "                slashBtn.style.justifyContent = 'center';" +
            "                slashBtn.style.cursor = 'pointer';" +
            "                slashBtn.style.zIndex = '12';" +
            "                slashBtn.style.padding = '0';" +
            "                slashBtn.style.boxSizing = 'border-box';" +
            "                slashBtn.addEventListener('click', function(ev) {" +
            "                    ev.stopPropagation();" +
            "                    ev.preventDefault();" +
            "                    var pop = document.getElementById('duckassist-slash-popup');" +
            "                    if (pop) {" +
            "                        pop.remove();" +
            "                    } else {" +
            "                        showSlashMenu(textarea, '', null);" +
            "                    }" +
            "                });" +
            "                parent.appendChild(slashBtn);" +
            "            }" +
            "            if (!document.getElementById('duckassist-input-share-btn')) {" +
            "                var shareBtn = document.createElement('button');" +
            "                shareBtn.id = 'duckassist-input-share-btn';" +
            "                shareBtn.type = 'button';" +
            "                shareBtn.title = 'Compartir última respuesta de la IA';" +
            "                shareBtn.innerHTML = '<svg width=\"13\" height=\"13\" viewBox=\"0 0 24 24\" fill=\"none\" stroke=\"#22c55e\" stroke-width=\"2.5\" stroke-linecap=\"round\" stroke-linejoin=\"round\"><circle cx=\"18\" cy=\"5\" r=\"3\"></circle><circle cx=\"6\" cy=\"12\" r=\"3\"></circle><circle cx=\"18\" cy=\"19\" r=\"3\"></circle><line x1=\"8.59\" y1=\"13.51\" x2=\"15.42\" y2=\"17.49\"></line><line x1=\"15.41\" y1=\"6.51\" x2=\"8.59\" y2=\"10.49\"></line></svg>';" +
            "                shareBtn.style.position = 'absolute';" +
            "                shareBtn.style.right = '45px';" +
            "                shareBtn.style.top = '10px';" +
            "                shareBtn.style.width = '24px';" +
            "                shareBtn.style.height = '24px';" +
            "                shareBtn.style.border = '1.8px solid #22c55e';" +
            "                shareBtn.style.borderRadius = '6px';" +
            "                shareBtn.style.background = 'rgba(34, 197, 94, 0.18)';" +
            "                shareBtn.style.display = 'flex';" +
            "                shareBtn.style.alignItems = 'center';" +
            "                shareBtn.style.justifyContent = 'center';" +
            "                shareBtn.style.cursor = 'pointer';" +
            "                shareBtn.style.zIndex = '12';" +
            "                shareBtn.style.padding = '0';" +
            "                shareBtn.style.boxSizing = 'border-box';" +
            "                shareBtn.addEventListener('click', function(ev) {" +
            "                    ev.stopPropagation();" +
            "                    ev.preventDefault();" +
            "                    shareLatestAiResponse();" +
            "                });" +
            "                parent.appendChild(shareBtn);" +
            "            }" +
            "        }" +
            "        if (!textarea.dataset.duckassistSlashBound) {" +
            "            textarea.dataset.duckassistSlashBound = 'true';" +
            "            textarea.addEventListener('input', function() {" +
            "                var pos = textarea.selectionStart;" +
            "                var textBefore = (textarea.value || '').substring(0, pos);" +
            "                var lastSlash = textBefore.lastIndexOf('/');" +
            "                if (lastSlash !== -1) {" +
            "                    var candidate = textBefore.substring(lastSlash);" +
            "                    var prevChar = lastSlash > 0 ? textBefore.charAt(lastSlash - 1) : ' ';" +
            "                    if ((prevChar === ' ' || prevChar === '\\n' || prevChar === '\\t' || lastSlash === 0) && candidate.indexOf(' ') === -1 && candidate.indexOf('\\n') === -1) {" +
            "                        showSlashMenu(textarea, candidate, { start: lastSlash, end: pos });" +
            "                        return;" +
            "                    }" +
            "                }" +
            "                window.duckassistCloseSlashPopup();" +
            "            });" +
            "            textarea.addEventListener('keydown', function(ev) {" +
            "                if (ev.key === 'Escape') {" +
            "                    window.duckassistCloseSlashPopup();" +
            "                }" +
            "            });" +
            "        }" +
            "        return true;" +
            "    }" +
            "    function initAll() {" +
            "        injectTopButtons();" +
            "        setupSlashButtonAndInput();" +
            "    }" +
            "    initAll();" +
            "    var obs = new MutationObserver(function() {" +
            "        initAll();" +
            "    });" +
            "    if (document.body) {" +
            "        obs.observe(document.body, { childList: true, subtree: true });" +
            "    }" +
            "    document.addEventListener('click', function(ev) {" +
            "        var dd = document.getElementById('duckassist-presets-dropdown');" +
            "        var pb = document.querySelector('.duckassist-native-presets-btn');" +
            "        if (dd && !dd.contains(ev.target) && (!pb || !pb.contains(ev.target))) {" +
            "            dd.remove();" +
            "        }" +
            "        var sp = document.getElementById('duckassist-slash-popup');" +
            "        var sb = document.getElementById('duckassist-input-slash-btn');" +
            "        if (sp && !sp.contains(ev.target) && (!sb || !sb.contains(ev.target))) {" +
            "            sp.remove();" +
            "        }" +
            "    });" +
            "})();";

    private final String CONTINUE_CHAT_JS = "(function() {" +
            "  console.log('Continue Last Chat Trigger Started');" +
            "  var attempts = 0;" +
            "  var sidebarClicked = false;" +
            "  function tryClickLastChat() {" +
            "    attempts++;" +
            "    if (attempts > 10) {" +
            "      console.log('Stopping after 10 attempts');" +
            "      if (typeof Android !== 'undefined' && Android.onContinueLastChatSuccess) {" +
            "        Android.onContinueLastChatSuccess();" +
            "      }" +
            "      return true;" +
            "    }" +
            "    var targetPath = document.querySelector('path[d^=\"M8.25 3.5C7.56 3.5\"], path[d*=\"M8.25 3.5\"]');" +
            "    if (targetPath) {" +
            "      console.log('Last chat SVG found!');" +
            "      var svgEl = targetPath.closest('svg');" +
            "      if (svgEl) {" +
            "        var parent1 = svgEl.parentElement;" +
            "        if (parent1) {" +
            "          var parent2 = parent1.parentElement;" +
            "          if (parent2) {" +
            "            console.log('Clicking parent of parent of SVG');" +
            "            parent2.click();" +
            "            var parent3 = parent2.parentElement;" +
            "            if (parent3) {" +
            "              parent3.click();" +
            "              var parent4 = parent3.parentElement;" +
            "              if (parent4) {" +
            "                parent4.click();" +
            "              }" +
            "            }" +
            "            if (typeof Android !== 'undefined' && Android.onContinueLastChatSuccess) {" +
            "              Android.onContinueLastChatSuccess();" +
            "            }" +
            "            return true;" +
            "          }" +
            "        }" +
            "      }" +
            "      var container = targetPath.closest('a, [role=\"link\"], li');" +
            "      if (container) {" +
            "        console.log('Clicking fallback container');" +
            "        container.click();" +
            "        if (typeof Android !== 'undefined' && Android.onContinueLastChatSuccess) {" +
            "          Android.onContinueLastChatSuccess();" +
            "        }" +
            "        return true;" +
            "      }" +
            "    }" +
            "    if (!sidebarClicked) {" +
            "      var sidebarPath = document.querySelector('path[d*=\"M9.41 10.125a.625.625 0 1 1 0 1.25H1.624\"]');" +
            "      var sidebarBtn = sidebarPath ? sidebarPath.closest('button, [role=\"button\"]') : null;" +
            "      if (!sidebarBtn) {" +
            "          sidebarBtn = document.querySelector('button[aria-label*=\"sidebar\"], button[aria-label*=\"Sidebar\"]');" +
            "      }" +
            "      if (sidebarBtn && sidebarBtn.offsetParent !== null) {" +
            "        console.log('Opening sidebar...');" +
            "        sidebarBtn.click();" +
            "        sidebarClicked = true;" +
            "      }" +
            "    }" +
            "    return false;" +
            "  }" +
            "  if (!tryClickLastChat()) {" +
            "    var observer = new MutationObserver(function(mutations, obs) {" +
            "      if (tryClickLastChat()) {" +
            "        obs.disconnect();" +
            "        clearInterval(fallbackInterval);" +
            "      }" +
            "    });" +
            "    observer.observe(document.body, { childList: true, subtree: true });" +
            "    var fallbackInterval = setInterval(tryClickLastChat, 1000);" +
            "    setTimeout(function() { " +
            "      observer.disconnect(); " +
            "      clearInterval(fallbackInterval); " +
            "      if (typeof Android !== 'undefined' && Android.onContinueLastChatSuccess) {" +
            "        Android.onContinueLastChatSuccess();" +
            "      }" +
            "    }, 12000);" +
            "  }" +
            "})();";

    private String lastFetchedChatsJson = "{}";
    private android.app.Dialog settingsDialog = null;
    private WebView settingsWebView = null;
    private android.app.Dialog chatsViewerDialog = null;
    private android.app.Dialog scriptsManagerDialog = null;
    private android.app.Dialog supportDialog = null;
    private boolean isRequestingViewer = false;
    private static final String DEFAULT_WEBDAV_URL = "http://192.168.1.116/dav/duckassit/";
    private static final String WEBDAV_CHAT_HISTORY_FILE = "webdav_chat_history.json";
    private static final java.util.concurrent.ExecutorService WEBDAV_EXECUTOR =
            java.util.concurrent.Executors.newSingleThreadExecutor();

    private final String DUMP_CHATS_JS = "(function() {" +
            "  function convertBlobs(obj, depth, seen) {" +
            "    depth = depth || 0;" +
            "    seen = seen || new Set();" +
            "    return new Promise(function(resolve) {" +
            "      if (!obj || depth > 20) return resolve(obj);" +
            "      if (typeof Date !== 'undefined' && obj instanceof Date) {" +
            "        return resolve(obj.toISOString());" +
            "      }" +
            "      if (typeof Blob !== 'undefined' && (obj instanceof Blob || obj instanceof File)) {" +
            "        try {" +
            "          let reader = new FileReader();" +
            "          reader.onloadend = function() { resolve(reader.result); };" +
            "          reader.onerror = function() { resolve(null); };" +
            "          reader.readAsDataURL(obj);" +
            "        } catch(e) { resolve(null); }" +
            "        return;" +
            "      }" +
            "      if (typeof ArrayBuffer !== 'undefined' && (obj instanceof ArrayBuffer || ArrayBuffer.isView(obj))) {" +
            "        try {" +
            "          let bytes = new Uint8Array(obj.buffer || obj);" +
            "          let blob = new Blob([bytes]);" +
            "          let reader = new FileReader();" +
            "          reader.onloadend = function() { resolve(reader.result); };" +
            "          reader.onerror = function() { resolve(null); };" +
            "          reader.readAsDataURL(blob);" +
            "        } catch(e) { resolve(null); }" +
            "        return;" +
            "      }" +
            "      if (Array.isArray(obj)) {" +
            "        if (seen.has(obj)) return resolve('[]');" +
            "        seen.add(obj);" +
            "        var promises = obj.map(function(item) { return convertBlobs(item, depth + 1, seen); });" +
            "        Promise.all(promises).then(resolve).catch(function() { resolve(obj); });" +
            "        return;" +
            "      }" +
            "      if (typeof obj === 'object') {" +
            "        if (seen.has(obj)) return resolve('{}');" +
            "        seen.add(obj);" +
            "        var keys = Object.keys(obj);" +
            "        var promises = keys.map(function(k) { return convertBlobs(obj[k], depth + 1, seen); });" +
            "        Promise.all(promises).then(function(values) {" +
            "          var newObj = {};" +
            "          keys.forEach(function(k, idx) { newObj[k] = values[idx]; });" +
            "          resolve(newObj);" +
            "        }).catch(function() { resolve(obj); });" +
            "        return;" +
            "      }" +
            "      resolve(obj);" +
            "    });" +
            "  }" +
            "  function dump() {" +
            "    let knownDbs = ['savedAIChatData', 'duck-ai-chats', 'saved-chats', 'aiChatData'];" +
            "    let getDbs = (window.indexedDB && window.indexedDB.databases) ? window.indexedDB.databases() : Promise.resolve([]);" +
            "    getDbs.then(async (dbs) => {" +
            "      let dbNamesSet = new Set((dbs || []).map(d => d.name).filter(Boolean));" +
            "      if (dbNamesSet.size === 0) {" +
            "        knownDbs.forEach(k => dbNamesSet.add(k));" +
            "      }" +
            "      let dbNames = Array.from(dbNamesSet);" +
            "      let result = {};" +
            "      for (let dbName of dbNames) {" +
            "        let res = await new Promise((resolve) => {" +
            "          try {" +
            "            let req = window.indexedDB.open(dbName);" +
            "            req.onerror = () => resolve(null);" +
            "            req.onsuccess = (e) => {" +
            "              let db = e.target.result;" +
            "              db.onversionchange = () => { try { db.close(); } catch(err){} };" +
            "              let storeNames = Array.from(db.objectStoreNames);" +
            "              if (storeNames.length === 0) {" +
            "                try { db.close(); } catch(err){}" +
            "                resolve(null);" +
            "                return;" +
            "              }" +
            "              let dbData = {};" +
            "              let completed = 0;" +
            "              let hasTimedOut = false;" +
            "              let timeoutTimer = setTimeout(() => {" +
            "                hasTimedOut = true;" +
            "                try { db.close(); } catch(err){}" +
            "                resolve(dbData);" +
            "              }, 15000);" +
            "              storeNames.forEach((storeName) => {" +
            "                try {" +
            "                  let tx = db.transaction(storeName, 'readonly');" +
            "                  let store = tx.objectStore(storeName);" +
            "                  let getAllReq = store.getAll();" +
            "                  getAllReq.onsuccess = async () => {" +
            "                    if (hasTimedOut) return;" +
            "                    try {" +
            "                      dbData[storeName] = await convertBlobs(getAllReq.result);" +
            "                    } catch(err) {" +
            "                      dbData[storeName] = getAllReq.result;" +
            "                    }" +
            "                    completed++;" +
            "                    if (completed === storeNames.length) {" +
            "                      clearTimeout(timeoutTimer);" +
            "                      try { db.close(); } catch(err){}" +
            "                      resolve(dbData);" +
            "                    }" +
            "                  };" +
            "                  getAllReq.onerror = () => {" +
            "                    if (hasTimedOut) return;" +
            "                    completed++;" +
            "                    if (completed === storeNames.length) {" +
            "                      clearTimeout(timeoutTimer);" +
            "                      try { db.close(); } catch(err){}" +
            "                      resolve(dbData);" +
            "                    }" +
            "                  };" +
            "                } catch(err) {" +
            "                  if (hasTimedOut) return;" +
            "                  completed++;" +
            "                  if (completed === storeNames.length) {" +
            "                    clearTimeout(timeoutTimer);" +
            "                    try { db.close(); } catch(e){}" +
            "                    resolve(dbData);" +
            "                  }" +
            "                }" +
            "              });" +
            "            };" +
            "          } catch(err) { resolve(null); }" +
            "        });" +
            "        if (res && Object.keys(res).length > 0) result[dbName] = res;" +
            "      }" +
            "      if (window.__duckImgStore && window.__duckImgStore.size > 0) {" +
            "        result['savedAIChatData'] = result['savedAIChatData'] || {};" +
            "        result['savedAIChatData']['chat-images'] = result['savedAIChatData']['chat-images'] || [];" +
            "        for (let [k, item] of window.__duckImgStore.entries()) {" +
            "          try {" +
            "            let converted = await convertBlobs(item);" +
            "            if (converted) result['savedAIChatData']['chat-images'].push(converted);" +
            "          } catch(e) {}" +
            "        }" +
            "      }" +
            "      let localData = {};" +
            "      try {" +
            "        for (let i = 0; i < localStorage.length; i++) {" +
            "          let key = localStorage.key(i);" +
            "          localData[key] = localStorage.getItem(key);" +
            "        }" +
            "      } catch(e){}" +
            "      let blobData = {};" +
            "      if (window.blobMap && window.blobMap instanceof Map) {" +
            "        for (let [bUrl, bObj] of window.blobMap.entries()) {" +
            "          try {" +
            "            blobData[bUrl] = await convertBlobs(bObj);" +
            "          } catch(e) {}" +
            "        }" +
            "      }" +
            "      let domImages = [];" +
            "      try {" +
            "        let imgs = document.querySelectorAll('img');" +
            "        for (let i = 0; i < imgs.length; i++) {" +
            "          let img = imgs[i];" +
            "          let src = img.src || '';" +
            "          if (src) {" +
            "            try {" +
            "              if (img.naturalWidth > 30 && img.naturalHeight > 30) {" +
            "                let canvas = document.createElement('canvas');" +
            "                canvas.width = img.naturalWidth;" +
            "                canvas.height = img.naturalHeight;" +
            "                let ctx = canvas.getContext('2d');" +
            "                ctx.drawImage(img, 0, 0);" +
            "                let b64 = canvas.toDataURL('image/jpeg', 0.9);" +
            "                domImages.push({ src: src, alt: img.alt || '', dataUrl: b64 });" +
            "              } else if (src.startsWith('data:')) {" +
            "                domImages.push({ src: src, alt: img.alt || '', dataUrl: src });" +
            "              }" +
            "            } catch(e) {}" +
            "          }" +
            "        }" +
            "      } catch(e) {}" +
            "      if (typeof Android !== 'undefined' && Android.onChatsFetched) {" +
            "        Android.onChatsFetched(JSON.stringify({" +
            "          indexedDB: result," +
            "          localStorage: localData," +
            "          blobMap: blobData," +
            "          domImages: domImages" +
            "        }));" +
            "      }" +
            "    }).catch(err => {" +
            "      if (typeof Android !== 'undefined' && Android.onChatsFetched) {" +
            "        Android.onChatsFetched(JSON.stringify({error: err.toString()}));" +
            "      }" +
            "    });" +
            "  }" +
            "  setTimeout(dump, 150);" +
            "})();";

    private void clearCacheData() {
        if (chatWebView != null) {
            chatWebView.clearCache(true);
        }
        Log.d(TAG, "Cache cleared.");
    }

    private Uri saveUriToTempFile(Uri uri, String extension) {
        try {
            InputStream is = getContentResolver().openInputStream(uri);
            if (is == null) return null;
            File tempFile = new File(getCacheDir(), "shared_file_" + System.currentTimeMillis() + extension);
            FileOutputStream fos = new FileOutputStream(tempFile);
            byte[] buffer = new byte[8192];
            int read;
            while ((read = is.read(buffer)) != -1) {
                fos.write(buffer, 0, read);
            }
            fos.flush();
            fos.close();
            is.close();
            return Uri.fromFile(tempFile);
        } catch (Exception e) {
            Log.e(TAG, "Error saving shared file to temp file", e);
            return null;
        }
    }

    protected void setActivityTheme() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            setTheme(android.R.style.Theme_DeviceDefault_DayNight);
        }
    }

    protected int getLayoutResourceId() {
        return R.layout.activity_main;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        StrictMode.VmPolicy.Builder StrictBuilder = new StrictMode.VmPolicy.Builder();
        StrictMode.setVmPolicy(StrictBuilder.build());

        setActivityTheme();
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        super.onCreate(savedInstanceState);
        
        Thread.setDefaultUncaughtExceptionHandler((thread, throwable) -> {
            Log.e(TAG, "Uncaught error/exception intercepted. Activating Safe Mode fallback to pure duck.ai webview", throwable);
            isSafeMode = true;
            runOnUiThread(() -> {
                try {
                    if (chatWebView != null) {
                        chatWebView.loadUrl("https://duck.ai/");
                    }
                } catch (Throwable ignored) {}
            });
        });

        setContentView(getLayoutResourceId());

        progressBar = findViewById(R.id.progressBar);
        chatWebView = findViewById(R.id.chatWebView);

        WebSettings webSettings = chatWebView.getSettings();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
            WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG);
        }
        webSettings.setJavaScriptEnabled(true);
        webSettings.setDomStorageEnabled(true);
        webSettings.setLoadWithOverviewMode(true);
        webSettings.setUseWideViewPort(true);
        webSettings.setSupportZoom(true);
        webSettings.setBuiltInZoomControls(true);
        webSettings.setDisplayZoomControls(false);
        webSettings.setAllowFileAccess(true);
        webSettings.setAllowContentAccess(true);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR1) {
            webSettings.setMediaPlaybackRequiresUserGesture(false);
        }
        webSettings.setCacheMode(WebSettings.LOAD_DEFAULT);
        webSettings.setDatabaseEnabled(true);
        webSettings.setDomStorageEnabled(true);
        webSettings.setSaveFormData(false);
        webSettings.setGeolocationEnabled(false);

        SharedPreferences prefs = getSharedPreferences("duck_assist_prefs", MODE_PRIVATE);
        java.util.concurrent.Executors.newSingleThreadExecutor().execute(() -> {
            try {
                String cached = ChatDatabaseHelper.getInstance(MainActivity.this).getCachedChatsJson();
                if (cached != null && !cached.equals("{}") && !cached.isEmpty()) {
                    lastFetchedChatsJson = cached;
                } else {
                    SharedPreferences p = getSharedPreferences("duck_assist_prefs", MODE_PRIVATE);
                    String oldPrefsJson = p.getString("cached_chats_json", null);
                    if (oldPrefsJson != null && !oldPrefsJson.equals("{}") && !oldPrefsJson.isEmpty()) {
                        lastFetchedChatsJson = oldPrefsJson;
                        ChatDatabaseHelper.getInstance(MainActivity.this).saveCachedChatsJson(oldPrefsJson);
                    } else {
                        lastFetchedChatsJson = "{}";
                    }
                }
            } catch (Throwable t) {
                Log.e(TAG, "Failed to load cached_chats_json in background", t);
                lastFetchedChatsJson = "{}";
            }
        });
        syncWebdavAll(false);
        int savedZoom = prefs.getInt("text_zoom", 100);
        currentZoomLevel = (float) savedZoom;
        webSettings.setTextZoom(savedZoom);

        CookieManager cookieManager = CookieManager.getInstance();
        cookieManager.setAcceptCookie(true);
        cookieManager.setAcceptThirdPartyCookies(chatWebView, false);

        chatWebView.setWebViewClient(new MyWebViewClient());
        chatWebView.setWebChromeClient(new MyWebChromeClient());

        chatWebView.setDownloadListener((url, userAgent, contentDisposition, mimetype, contentLength) -> {
            if (url.startsWith("blob:")) {
                String escapedCD = contentDisposition != null ? contentDisposition.replace("'", "\\'") : "";
                chatWebView.evaluateJavascript(
                        "(function() {" +
                                "  var url = '" + url + "';" +
                                "  var blob = window.blobMap ? window.blobMap.get(url) : null;" +
                                "  console.log('Download request for: ' + url + ' (Map found: ' + (window.blobMap !== undefined) + ')');"
                                +
                                "  if (blob) {" +
                                "    var reader = new FileReader();" +
                                "    reader.onloadend = function() {" +
                                "      Android.processBlob(reader.result, blob.type, '" + escapedCD
                                + "', window.location.href);" +
                                "    };" +
                                "    reader.readAsDataURL(blob);" +
                                "  } else {" +
                                "    console.warn('Blob not found in map, trying XHR fallback...');" +
                                "    var xhr = new XMLHttpRequest();" +
                                "    xhr.open('GET', url, true);" +
                                "    xhr.responseType = 'blob';" +
                                "    xhr.onload = function() {" +
                                "      if (this.status == 200) {" +
                                "        var reader = new FileReader();" +
                                "        reader.readAsDataURL(this.response);" +
                                "        reader.onloadend = function() {" +
                                "          Android.processBlob(reader.result, '" + mimetype + "', '" + escapedCD
                                + "', window.location.href);" +
                                "        };" +
                                "      }" +
                                "    };" +
                                "    xhr.onerror = function() { console.error('Blob fetch failed: CSP or not found'); };"
                                +
                                "    xhr.send();" +
                                "  }" +
                                "})();",
                        null);
                return;
            } else if (url.startsWith("data:")) {
                processBlob(url, mimetype, contentDisposition, url);
                return;
            }
            if (checkDownloadPermissions()) {
                promptAndStartStandardDownload(url, userAgent, contentDisposition, mimetype, contentLength);
            } else {
                pendingDownloadUrl = url;
                pendingDownloadUserAgent = userAgent;
                pendingDownloadContentDisposition = contentDisposition;
                pendingDownloadMimetype = mimetype;
                pendingDownloadContentLength = contentLength;
                isPendingBlob = false;
            }
        });

        chatWebView.addJavascriptInterface(this, "Android");

        ScaleGestureDetector scaleGestureDetector = new ScaleGestureDetector(this, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector detector) {
                float scale = detector.getScaleFactor();
                currentZoomLevel = currentZoomLevel * scale;
                // Clamp text zoom between 50% and 300%
                currentZoomLevel = Math.max(50f, Math.min(currentZoomLevel, 300f));
                int newZoom = Math.round(currentZoomLevel);
                chatWebView.getSettings().setTextZoom(newZoom);
                
                SharedPreferences prefs = getSharedPreferences("duck_assist_prefs", MODE_PRIVATE);
                prefs.edit().putInt("text_zoom", newZoom).apply();
                return true;
            }
        });
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
            scaleGestureDetector.setQuickScaleEnabled(false);
        }

        chatWebView.setOnTouchListener(new View.OnTouchListener() {
            @SuppressLint("ClickableViewAccessibility")
            @Override
            public boolean onTouch(View v, MotionEvent event) {
                if (isImageZoomActive) {
                    return false;
                }
                scaleGestureDetector.onTouchEvent(event);
                return event.getPointerCount() > 1 || scaleGestureDetector.isInProgress();
            }
        });
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[] { Manifest.permission.RECORD_AUDIO }, 123);
            }
        }

        boolean restored = false;
        if (savedInstanceState != null) {
            if (chatWebView.restoreState(savedInstanceState) != null) {
                restored = true;
            }
        }
        if (!restored) {
            handleIntent(getIntent(), false);
        }
        registerTtsReceiver();
        initTextToSpeech();
    }

    private void initTextToSpeech() {
        try {
            tts = new TextToSpeech(getApplicationContext(), status -> {
                if (status == TextToSpeech.SUCCESS && tts != null) {
                    isTtsInitialized = true;
                    try {
                        Locale loc = Locale.getDefault();
                        int res = tts.setLanguage(loc);
                        if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                            tts.setLanguage(new Locale("es", "ES"));
                        }
                        tts.setOnUtteranceProgressListener(new android.speech.tts.UtteranceProgressListener() {
                            @Override
                            public void onStart(String utteranceId) {
                                runOnUiThread(() -> showTtsNotification(lastReadText));
                            }

                            @Override
                            public void onDone(String utteranceId) {
                                runOnUiThread(() -> dismissTtsNotification());
                            }

                            @Override
                            public void onError(String utteranceId) {
                                runOnUiThread(() -> dismissTtsNotification());
                            }
                        });
                    } catch (Exception e) {
                        Log.e(TAG, "Error setting TTS language / listener", e);
                    }
                }
            });
        } catch (Exception e) {
            Log.e(TAG, "Error initializing TTS", e);
        }
    }

    @JavascriptInterface
    public void speakText(String text) {
        if (text == null || text.trim().isEmpty()) return;
        lastReadText = text;
        lastReadTime = System.currentTimeMillis();
        runOnUiThread(() -> {
            if (tts != null && isTtsInitialized) {
                String uttId = "TTS_READ_" + System.currentTimeMillis();
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                    tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, uttId);
                } else {
                    java.util.HashMap<String, String> map = new java.util.HashMap<>();
                    map.put(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, uttId);
                    tts.speak(text, TextToSpeech.QUEUE_FLUSH, map);
                }
            }
        });
    }

    private void speakClipboardIfEnabled(String text) {
        if (text == null || text.trim().isEmpty()) return;
        SharedPreferences prefs = getSharedPreferences("duck_assist_prefs", MODE_PRIVATE);
        if (!prefs.getBoolean("tts_read_clipboard", false)) return;

        long now = System.currentTimeMillis();
        if (text.equals(lastReadText) && (now - lastReadTime < 1500)) {
            return;
        }
        speakText(text);
    }

    @JavascriptInterface
    public String getPromptPresetsJson() {
        SharedPreferences prefs = getSharedPreferences("duck_assist_prefs", MODE_PRIVATE);
        String presetsJson = prefs.getString("prompt_presets", "");
        String activeId = prefs.getString("active_prompt_id", "");
        String legacySuffix = prefs.getString("ask_duck_suffix", "");

        org.json.JSONObject result = new org.json.JSONObject();
        try {
            org.json.JSONArray array;
            if (presetsJson != null && !presetsJson.trim().isEmpty() && !presetsJson.equals("[]")) {
                array = new org.json.JSONArray(presetsJson);
            } else {
                array = new org.json.JSONArray();
                if (legacySuffix != null && !legacySuffix.trim().isEmpty()) {
                    org.json.JSONObject defaultPreset = new org.json.JSONObject();
                    defaultPreset.put("id", "preset_default");
                    defaultPreset.put("title", "Principal");
                    defaultPreset.put("shortcut", "/principal");
                    defaultPreset.put("prompt", legacySuffix);
                    defaultPreset.put("use_count", 0);
                    array.put(defaultPreset);
                    activeId = "preset_default";
                    prefs.edit()
                         .putString("prompt_presets", array.toString())
                         .putString("active_prompt_id", activeId)
                         .apply();
                }
            }

            java.util.List<org.json.JSONObject> list = new java.util.ArrayList<>();
            for (int i = 0; i < array.length(); i++) {
                org.json.JSONObject obj = array.getJSONObject(i);
                if (!obj.has("shortcut") || obj.optString("shortcut", "").trim().isEmpty()) {
                    String title = obj.optString("title", "");
                    String clean = title.toLowerCase().replaceAll("[^a-z0-9]", "");
                    obj.put("shortcut", "/" + (clean.isEmpty() ? "p" + (i + 1) : clean));
                }
                if (!obj.has("use_count")) {
                    obj.put("use_count", 0);
                }
                list.add(obj);
            }

            // Sort presets by use_count descending (most used first)
            list.sort((a, b) -> Integer.compare(b.optInt("use_count", 0), a.optInt("use_count", 0)));

            org.json.JSONArray sortedArray = new org.json.JSONArray();
            for (org.json.JSONObject obj : list) {
                sortedArray.put(obj);
            }

            result.put("presets", sortedArray);
            result.put("activeId", activeId);
        } catch (Exception e) {
            Log.e(TAG, "Error generating prompt presets JSON", e);
        }
        return result.toString();
    }

    @JavascriptInterface
    public void recordPromptUse(String presetId) {
        if (presetId == null || presetId.isEmpty()) return;
        runOnUiThread(() -> {
            try {
                SharedPreferences prefs = getSharedPreferences("duck_assist_prefs", MODE_PRIVATE);
                String presetsJson = prefs.getString("prompt_presets", "[]");
                org.json.JSONArray array = new org.json.JSONArray(presetsJson);
                for (int i = 0; i < array.length(); i++) {
                    org.json.JSONObject obj = array.getJSONObject(i);
                    if (obj.optString("id").equals(presetId)) {
                        int count = obj.optInt("use_count", 0);
                        obj.put("use_count", count + 1);
                        break;
                    }
                }
                prefs.edit().putString("prompt_presets", array.toString()).apply();
            } catch (Exception e) {
                Log.e(TAG, "Error recording prompt use", e);
            }
        });
    }

    @JavascriptInterface
    public void selectPromptPreset(String presetId) {
        runOnUiThread(() -> {
            SharedPreferences prefs = getSharedPreferences("duck_assist_prefs", MODE_PRIVATE);
            String presetsJson = prefs.getString("prompt_presets", "[]");
            String selectedTitle = "";
            String selectedPrompt = "";
            try {
                org.json.JSONArray array = new org.json.JSONArray(presetsJson);
                for (int i = 0; i < array.length(); i++) {
                    org.json.JSONObject obj = array.getJSONObject(i);
                    if (obj.optString("id").equals(presetId)) {
                        selectedTitle = obj.optString("title", "");
                        selectedPrompt = obj.optString("prompt", "");
                        int count = obj.optInt("use_count", 0);
                        obj.put("use_count", count + 1);
                        break;
                    }
                }
                prefs.edit().putString("prompt_presets", array.toString()).apply();
            } catch (Exception e) {
                Log.e(TAG, "Error selecting preset", e);
            }

            SharedPreferences.Editor editor = prefs.edit();
            if (presetId == null || presetId.isEmpty() || presetId.equals("none")) {
                editor.putString("active_prompt_id", "");
                editor.putString("ask_duck_suffix", "");
                editor.putLong("webdav_config_updated_at", System.currentTimeMillis());
                editor.putBoolean("webdav_config_pending_upload", true);
                editor.apply();
                Toast.makeText(MainActivity.this, "Sufijo de prompt desactivado", Toast.LENGTH_SHORT).show();
            } else {
                editor.putString("active_prompt_id", presetId);
                editor.putString("ask_duck_suffix", selectedPrompt);
                editor.putLong("webdav_config_updated_at", System.currentTimeMillis());
                editor.putBoolean("webdav_config_pending_upload", true);
                editor.apply();
                String msg = selectedTitle.isEmpty() ? "Prompt seleccionado" : "Prompt activo: " + selectedTitle;
                Toast.makeText(MainActivity.this, msg, Toast.LENGTH_SHORT).show();
            }
            uploadWebdavConfigAsync();
        });
    }

    @JavascriptInterface
    public void showToast(final String message) {
        runOnUiThread(() -> {
            if (message != null && !message.isEmpty()) {
                Toast.makeText(MainActivity.this, message, Toast.LENGTH_SHORT).show();
            }
        });
    }

    @JavascriptInterface
    public void shareText(final String text) {
        runOnUiThread(() -> {
            if (text == null || text.trim().isEmpty()) {
                Toast.makeText(MainActivity.this, "No hay texto para compartir", Toast.LENGTH_SHORT).show();
                return;
            }
            appendWebdavChat(text);
            try {
                Intent sendIntent = new Intent();
                sendIntent.setAction(Intent.ACTION_SEND);
                sendIntent.putExtra(Intent.EXTRA_TEXT, text.trim());
                sendIntent.setType("text/plain");
                Intent shareIntent = Intent.createChooser(sendIntent, "Compartir respuesta");
                shareIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(shareIntent);
            } catch (Exception e) {
                Log.e(TAG, "Error sharing text", e);
                Toast.makeText(MainActivity.this, "Error al compartir", Toast.LENGTH_SHORT).show();
            }
        });
    }

    @JavascriptInterface
    public void showSoftKeyboard() {
        runOnUiThread(() -> {
            if (settingsDialog != null && settingsDialog.isShowing()) return;
            if (supportDialog != null && supportDialog.isShowing()) return;
            if (promptDialog != null && promptDialog.isShowing()) return;
            if (chatsViewerDialog != null && chatsViewerDialog.isShowing()) return;
            if (scriptsManagerDialog != null && scriptsManagerDialog.isShowing()) return;
            if (chatWebView != null) {
                chatWebView.requestFocus();
                android.view.inputmethod.InputMethodManager imm = 
                    (android.view.inputmethod.InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm != null) {
                    imm.showSoftInput(chatWebView, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
                }
            }
        });
    }

    @JavascriptInterface
    public void requestWebViewFocus() {
        runOnUiThread(() -> {
            chatWebView.requestFocus();
            chatWebView.requestFocusFromTouch();
        });
    }

    @JavascriptInterface
    public void triggerShortcut() {
        // Safe no-op
    }

    @JavascriptInterface
    public void triggerShortcutNative() {
        // Safe no-op
    }

    @JavascriptInterface
    public void setImageZoomActive(boolean active) {
        runOnUiThread(() -> {
            isImageZoomActive = active;
        });
    }

    @JavascriptInterface
    public String getChatsJson() {
        if (lastFetchedChatsJson == null || lastFetchedChatsJson.equals("{}") || lastFetchedChatsJson.isEmpty()) {
            lastFetchedChatsJson = ChatDatabaseHelper.getInstance(MainActivity.this).getCachedChatsJson();
            if (lastFetchedChatsJson == null || lastFetchedChatsJson.equals("{}") || lastFetchedChatsJson.isEmpty()) {
                SharedPreferences prefs = getSharedPreferences("duck_assist_prefs", MODE_PRIVATE);
                lastFetchedChatsJson = prefs.getString("cached_chats_json", "{}");
            }
        }
        return lastFetchedChatsJson;
    }

    @JavascriptInterface
    public void dismissViewer() {
        runOnUiThread(() -> {
            if (chatsViewerDialog != null && chatsViewerDialog.isShowing()) {
                chatsViewerDialog.dismiss();
            } else {
                chatWebView.loadUrl("https://duck.ai/");
            }
        });
    }

    @JavascriptInterface
    public void onContinueLastChatSuccess() {
        runOnUiThread(() -> pendingContinueLastChat = false);
    }

    @JavascriptInterface
    public void setSwipeEnabled(final boolean enabled) {
        // No-op
    }

    @JavascriptInterface
    public void copyToClipboard(final String text) {
        runOnUiThread(() -> {
            ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            ClipData clip = ClipData.newPlainText("Copied Text", text);
            if (clipboard != null) {
                clipboard.setPrimaryClip(clip);
                Toast.makeText(MainActivity.this, R.string.url_copied, Toast.LENGTH_SHORT).show();
            }
            speakClipboardIfEnabled(text);
        });
    }

    @JavascriptInterface
    public void processBlob(String base64Data, String mimetype, String contentDisposition, String currentUrl) {
        if (checkDownloadPermissions()) {
            promptAndSaveBlob(base64Data, mimetype, contentDisposition, currentUrl);
        } else {
            isPendingBlob = true;
            pendingBlobData = base64Data;
            pendingBlobMimetype = mimetype;
            pendingBlobContentDisposition = contentDisposition;
            pendingBlobCurrentUrl = currentUrl;
        }
    }

    @JavascriptInterface
    public void showSettingsDialog() {
        runOnUiThread(() -> {
            if (settingsDialog != null && settingsDialog.isShowing()) {
                settingsDialog.dismiss();
            }
            settingsDialog = new android.app.Dialog(MainActivity.this);
            settingsDialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
            
            WebView webView = new WebView(MainActivity.this);
            settingsWebView = webView;
            settingsDialog.setOnDismissListener(d -> {
                if (settingsWebView == webView) {
                    settingsWebView = null;
                }
            });
            webView.setBackgroundColor(Color.TRANSPARENT);
            WebSettings ws = webView.getSettings();
            ws.setJavaScriptEnabled(true);
            ws.setDomStorageEnabled(true);
            ws.setAllowFileAccess(false);
            ws.setAllowContentAccess(false);
            
            webView.addJavascriptInterface(new Object() {
                @JavascriptInterface
                public String getSettingsJson() {
                    SharedPreferences prefs = getSharedPreferences("duck_assist_prefs", MODE_PRIVATE);
                    org.json.JSONObject obj = new org.json.JSONObject();
                    try {
                        obj.put("use_drawer_assistant", prefs.getBoolean("use_drawer_assistant", true));
                        obj.put("use_drawer_shared", prefs.getBoolean("use_drawer_shared", true));
                        obj.put("tts_read_clipboard", prefs.getBoolean("tts_read_clipboard", false));
                        obj.put("trigger_voice_assistant", prefs.getBoolean("trigger_voice_assistant", true));
                        obj.put("continue_last_chat", prefs.getBoolean("continue_last_chat", false));
                        obj.put("auto_focus_keyboard", prefs.getBoolean("auto_focus_keyboard", false));
                        obj.put("rtl_resolver", prefs.getBoolean("rtl_resolver", false));
                        obj.put("use_new_upload", prefs.getBoolean("use_new_upload", true));
                        obj.put("prompt_on_launch", prefs.getBoolean("prompt_on_launch", false));
                        obj.put("ask_duck_suffix", prefs.getString("ask_duck_suffix", ""));
                        obj.put("shared_doc_suffix", prefs.getString("shared_doc_suffix", ""));
                        obj.put("webdav_url", prefs.getString("webdav_url", DEFAULT_WEBDAV_URL));
                        obj.put("webdav_user", prefs.getString("webdav_user", ""));
                        obj.put("webdav_pass", prefs.getString("webdav_pass", ""));
                        obj.put("prompt_presets", prefs.getString("prompt_presets", "[]"));
                        obj.put("active_prompt_id", prefs.getString("active_prompt_id", ""));
                    } catch (Exception e) {
                        Log.e(TAG, "Error generating settings JSON", e);
                    }
                    return obj.toString();
                }

                @JavascriptInterface
                public void saveSettings(String jsonStr) {
                    saveSettingsAuto(jsonStr);
                    runOnUiThread(() -> {
                        if (settingsDialog != null) {
                            settingsDialog.dismiss();
                        }
                        Toast.makeText(MainActivity.this, "Configuración guardada", Toast.LENGTH_SHORT).show();
                    });
                }

                @JavascriptInterface
                public void saveSettingsAuto(String jsonStr) {
                    try {
                        org.json.JSONObject obj = new org.json.JSONObject(jsonStr);
                        boolean autoFocus = obj.optBoolean("auto_focus_keyboard", false);
                        boolean promptLaunch = obj.optBoolean("prompt_on_launch", false);
                        if (autoFocus) {
                            promptLaunch = false;
                        } else if (promptLaunch) {
                            autoFocus = false;
                        }
                        SharedPreferences prefs = getSharedPreferences("duck_assist_prefs", MODE_PRIVATE);
                        boolean oldRtl = prefs.getBoolean("rtl_resolver", false);
                        boolean newRtl = obj.optBoolean("rtl_resolver", false);
                        String promptPresets = obj.optString("prompt_presets", "[]");
                        String activePromptId = obj.optString("active_prompt_id", "");
                        String askDuckSuffix = obj.optString("ask_duck_suffix", "");
                        String webdavUrl = obj.optString("webdav_url", DEFAULT_WEBDAV_URL);
                        String webdavUser = obj.optString("webdav_user", "");
                        String webdavPass = obj.optString("webdav_pass", "");

                        String oldPresets = prefs.getString("prompt_presets", "");
                        String oldActiveId = prefs.getString("active_prompt_id", "");
                        String oldSharedSuffix = prefs.getString("shared_doc_suffix", "");
                        String newSharedSuffix = obj.optString("shared_doc_suffix", "");
                        boolean configChanged = !promptPresets.equals(oldPresets)
                                || !activePromptId.equals(oldActiveId)
                                || !newSharedSuffix.equals(oldSharedSuffix);

                        SharedPreferences.Editor editor = prefs.edit()
                             .putBoolean("use_drawer_assistant", obj.optBoolean("use_drawer_assistant", true))
                             .putBoolean("use_drawer_shared", obj.optBoolean("use_drawer_shared", true))
                             .putBoolean("tts_read_clipboard", obj.optBoolean("tts_read_clipboard", false))
                             .putBoolean("trigger_voice_assistant", obj.optBoolean("trigger_voice_assistant", true))
                             .putBoolean("continue_last_chat", obj.optBoolean("continue_last_chat", false))
                             .putBoolean("auto_focus_keyboard", autoFocus)
                             .putBoolean("rtl_resolver", newRtl)
                             .putBoolean("use_new_upload", obj.optBoolean("use_new_upload", true))
                             .putBoolean("prompt_on_launch", promptLaunch)
                             .putString("ask_duck_suffix", askDuckSuffix)
                             .putString("shared_doc_suffix", newSharedSuffix)
                             .putString("webdav_url", webdavUrl)
                             .putString("webdav_user", webdavUser)
                             .putString("webdav_pass", webdavPass)
                             .putString("prompt_presets", promptPresets)
                             .putString("active_prompt_id", activePromptId);

                        if (configChanged) {
                            editor.putLong("webdav_config_updated_at", System.currentTimeMillis());
                            editor.putBoolean("webdav_config_pending_upload", true);
                        }
                        editor.apply();

                        uploadWebdavConfigAsync();

                        if (newRtl != oldRtl && chatWebView != null) {
                            runOnUiThread(() -> {
                                if (newRtl) {
                                    safeEvaluateJavascript(chatWebView, RTL_RESOLVER_JS);
                                } else {
                                    safeEvaluateJavascript(chatWebView, RTL_CLEANUP_JS);
                                }
                            });
                        }
                    } catch (Exception e) {
                        Log.e(TAG, "Error auto-saving settings", e);
                    }
                }

                @JavascriptInterface
                public void syncWebdavNow() {
                    runOnUiThread(() -> Toast.makeText(MainActivity.this, "Sincronizando WebDAV...", Toast.LENGTH_SHORT).show());
                    syncWebdavAll(true);
                }

                @JavascriptInterface
                public void dismissSettings() {
                    runOnUiThread(() -> {
                        if (settingsDialog != null) {
                            settingsDialog.dismiss();
                        }
                    });
                }

                @JavascriptInterface
                public void openChatsViewer() {
                    runOnUiThread(() -> {
                        if (settingsDialog != null) {
                            settingsDialog.dismiss();
                        }
                        fetchChatsAndShowViewer();
                    });
                }

                @JavascriptInterface
                public void openScriptsManager() {
                    runOnUiThread(() -> {
                        if (settingsDialog != null) {
                            settingsDialog.dismiss();
                        }
                        showScriptsManagerDialog();
                    });
                }

                @JavascriptInterface
                public void openSupportPage() {
                    runOnUiThread(() -> {
                        if (settingsDialog != null) {
                            settingsDialog.dismiss();
                        }
                        showSupportDialog();
                    });
                }

                @JavascriptInterface
                public void copyToClipboard(String text) {
                    runOnUiThread(() -> {
                        ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                        ClipData clip = ClipData.newPlainText("duckAssist Settings", text);
                        if (clipboard != null) {
                            clipboard.setPrimaryClip(clip);
                            Toast.makeText(MainActivity.this, "JSON copiado al portapapeles", Toast.LENGTH_SHORT).show();
                        }
                    });
                }

                @JavascriptInterface
                public void showToast(String message) {
                    runOnUiThread(() -> {
                        if (message != null && !message.isEmpty()) {
                            Toast.makeText(MainActivity.this, message, Toast.LENGTH_SHORT).show();
                        }
                    });
                }
            }, "AndroidSettings");

            webView.loadUrl("file:///android_asset/settings.html");
            
            settingsDialog.setContentView(webView);
            settingsDialog.show();
            
            Window window = settingsDialog.getWindow();
            if (window != null) {
                window.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT);
                window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
            }
        });
    }

    @JavascriptInterface
    public void onChatsFetched(String jsonStr) {
        java.util.concurrent.Executors.newSingleThreadExecutor().execute(() -> {
            if (jsonStr == null || jsonStr.isEmpty() || jsonStr.equals("{}")) {
                if (isRequestingViewer) {
                    isRequestingViewer = false;
                    runOnUiThread(this::showChatsViewerDialog);
                }
                return;
            }
            try {
                org.json.JSONObject obj = new org.json.JSONObject(jsonStr);
                if (obj.has("error")) {
                    Log.w(TAG, "Fetched chats root contains error, skipping overwrite: " + obj.getString("error"));
                    if (isRequestingViewer) {
                        isRequestingViewer = false;
                        runOnUiThread(this::showChatsViewerDialog);
                    }
                    return;
                }
            } catch (Throwable e) {
                Log.w(TAG, "Fetched chats could not be parsed or caused OutOfMemoryError, skipping overwrite", e);
                if (isRequestingViewer) {
                    isRequestingViewer = false;
                    runOnUiThread(this::showChatsViewerDialog);
                }
                return;
            }
            String finalJsonStr = jsonStr;
            try {
                org.json.JSONObject newObj = new org.json.JSONObject(jsonStr);
                String oldJson = ChatDatabaseHelper.getInstance(MainActivity.this).getCachedChatsJson();
                if (oldJson != null && !oldJson.isEmpty() && !oldJson.equals("{}")) {
                    try {
                        org.json.JSONObject oldObj = new org.json.JSONObject(oldJson);
                        
                        // Merge blobMap
                        org.json.JSONObject oldBlobMap = oldObj.optJSONObject("blobMap");
                        org.json.JSONObject newBlobMap = newObj.optJSONObject("blobMap");
                        if (oldBlobMap != null) {
                            if (newBlobMap == null) {
                                newObj.put("blobMap", oldBlobMap);
                            } else {
                                java.util.Iterator<String> keys = oldBlobMap.keys();
                                while (keys.hasNext()) {
                                    String k = keys.next();
                                    if (!newBlobMap.has(k)) {
                                        newBlobMap.put(k, oldBlobMap.get(k));
                                    }
                                }
                            }
                        }

                        // Merge domImages
                        org.json.JSONArray oldDomImgs = oldObj.optJSONArray("domImages");
                        org.json.JSONArray newDomImgs = newObj.optJSONArray("domImages");
                        if (oldDomImgs != null && oldDomImgs.length() > 0) {
                            if (newDomImgs == null) {
                                newObj.put("domImages", oldDomImgs);
                            } else {
                                java.util.Set<String> existingSrcs = new java.util.HashSet<>();
                                for (int i = 0; i < newDomImgs.length(); i++) {
                                    org.json.JSONObject item = newDomImgs.optJSONObject(i);
                                    if (item != null && item.has("src")) {
                                        existingSrcs.add(item.optString("src"));
                                    }
                                }
                                for (int i = 0; i < oldDomImgs.length(); i++) {
                                    org.json.JSONObject item = oldDomImgs.optJSONObject(i);
                                    if (item != null) {
                                        String src = item.optString("src");
                                        if (src == null || !existingSrcs.contains(src)) {
                                            newDomImgs.put(item);
                                            if (src != null) existingSrcs.add(src);
                                        }
                                    }
                                }
                            }
                        }

                        // Merge indexedDB (never lose previous chats or images on partial dumps)
                        org.json.JSONObject oldIdb = oldObj.optJSONObject("indexedDB");
                        org.json.JSONObject newIdb = newObj.optJSONObject("indexedDB");
                        if (oldIdb != null) {
                            if (newIdb == null) {
                                newObj.put("indexedDB", oldIdb);
                            } else {
                                java.util.Iterator<String> dbNames = oldIdb.keys();
                                while (dbNames.hasNext()) {
                                    String dbName = dbNames.next();
                                    org.json.JSONObject oldStores = oldIdb.optJSONObject(dbName);
                                    org.json.JSONObject newStores = newIdb.optJSONObject(dbName);
                                    if (oldStores != null) {
                                        if (newStores == null) {
                                            newIdb.put(dbName, oldStores);
                                        } else {
                                            java.util.Iterator<String> storeNames = oldStores.keys();
                                            while (storeNames.hasNext()) {
                                                String sName = storeNames.next();
                                                org.json.JSONArray oldItems = oldStores.optJSONArray(sName);
                                                org.json.JSONArray newItems = newStores.optJSONArray(sName);
                                                if (oldItems != null && oldItems.length() > 0) {
                                                    if (newItems == null) {
                                                        newStores.put(sName, oldItems);
                                                    } else {
                                                        java.util.Map<String, org.json.JSONObject> itemMap = new java.util.LinkedHashMap<>();
                                                        for (int i = 0; i < oldItems.length(); i++) {
                                                            org.json.JSONObject it = oldItems.optJSONObject(i);
                                                            if (it != null) {
                                                                String key = it.optString("chatId", it.optString("uuid", it.optString("id", it.optString("key", String.valueOf(i)))));
                                                                itemMap.put(key, it);
                                                            }
                                                        }
                                                        for (int i = 0; i < newItems.length(); i++) {
                                                            org.json.JSONObject it = newItems.optJSONObject(i);
                                                            if (it != null) {
                                                                String key = it.optString("chatId", it.optString("uuid", it.optString("id", it.optString("key", String.valueOf(i)))));
                                                                itemMap.put(key, it);
                                                            }
                                                        }
                                                        org.json.JSONArray mergedArr = new org.json.JSONArray();
                                                        for (org.json.JSONObject it : itemMap.values()) {
                                                            mergedArr.put(it);
                                                        }
                                                        newStores.put(sName, mergedArr);
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    } catch (Throwable ignore) {}
                }
                finalJsonStr = newObj.toString();
            } catch (Throwable e) {
                Log.w(TAG, "Fetched chats merge error", e);
            }
            lastFetchedChatsJson = finalJsonStr;
            ChatDatabaseHelper.getInstance(MainActivity.this).saveCachedChatsJson(finalJsonStr);
            if (isRequestingViewer || (chatsViewerDialog != null && chatsViewerDialog.isShowing())) {
                isRequestingViewer = false;
                runOnUiThread(this::showChatsViewerDialog);
            }
        });
    }

    private void fetchChatsAndShowViewer() {
        runOnUiThread(() -> {
            isRequestingViewer = true;
            String currentUrl = chatWebView.getUrl();
            if (currentUrl != null && (currentUrl.startsWith("https://duck.ai") || currentUrl.startsWith("https://duckduckgo.com"))) {
                chatWebView.evaluateJavascript(DUMP_CHATS_JS, null);
            } else {
                showChatsViewerDialog();
            }
        });
    }

    private void showChatsViewerDialog() {
        runOnUiThread(() -> {
            if (chatsViewerDialog != null && chatsViewerDialog.isShowing()) {
                chatsViewerDialog.dismiss();
            }
            chatsViewerDialog = new android.app.Dialog(MainActivity.this);
            chatsViewerDialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
            
            WebView webView = new WebView(MainActivity.this);
            WebSettings ws = webView.getSettings();
            ws.setJavaScriptEnabled(true);
            ws.setDomStorageEnabled(true);
            ws.setAllowFileAccess(false);
            ws.setAllowContentAccess(false);
            
            webView.addJavascriptInterface(new Object() {
                @JavascriptInterface
                public String getChatsJson() {
                    return lastFetchedChatsJson;
                }
                
                @JavascriptInterface
                public void dismissViewer() {
                    runOnUiThread(() -> {
                        if (chatsViewerDialog != null) {
                            chatsViewerDialog.dismiss();
                        }
                    });
                }

                @JavascriptInterface
                public void copyToClipboard(String text) {
                    runOnUiThread(() -> {
                        ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                        ClipData clip = ClipData.newPlainText("Copied JSON", text);
                        if (clipboard != null) {
                            clipboard.setPrimaryClip(clip);
                            Toast.makeText(MainActivity.this, "Copied debug info to clipboard!", Toast.LENGTH_SHORT).show();
                        }
                    });
                }

                @JavascriptInterface
                public void processBlob(String base64Data, String mimetype, String contentDisposition, String currentUrl) {
                    MainActivity.this.processBlob(base64Data, mimetype, contentDisposition, currentUrl);
                }
            }, "AndroidChatsViewer");
            
            webView.loadUrl("file:///android_asset/chats_viewer.html");
            chatsViewerDialog.setContentView(webView);
            chatsViewerDialog.show();
            
            Window window = chatsViewerDialog.getWindow();
            if (window != null) {
                window.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT);
                window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
            }
        });
    }

    private final String DEFAULT_SAMPLE_USER_SCRIPT = "// ==UserScript==\n" +
            "// @name         Duck.ai Ultra Clean Unified\n" +
            "// @namespace    http://tampermonkey.net/\n" +
            "// @version      8.1\n" +
            "// @description  Unified, clean split-screen with centered items and coordinated floating buttons.\n" +
            "// @author       iJahangard (https://github.com/iJahangard)\n" +
            "// @match        *://*.duck.ai/*\n" +
            "// @match        *://*.duckduckgo.com/*\n" +
            "// @run-at       document-idle\n" +
            "// @grant        GM_addStyle\n" +
            "// ==/UserScript==\n" +
            "\n" +
            "(function() {\n" +
            "    'use strict';\n" +
            "\n" +
            "    GM_addStyle(`\n" +
            "        /* Main Container */\n" +
            "        .duck-main-box {\n" +
            "            position: relative !important;\n" +
            "            width: 100% !important;\n" +
            "            max-width: 100% !important;\n" +
            "            padding: 0 46px 0 0 !important;\n" +
            "            margin-bottom: -6px !important;\n" +
            "            box-sizing: border-box !important;\n" +
            "        }\n" +
            "\n" +
            "        .duck-ta-row {\n" +
            "            width: 100% !important;\n" +
            "            margin: 0 !important;\n" +
            "            padding: 0 !important;\n" +
            "            display: block !important;\n" +
            "        }\n" +
            "\n" +
            "        textarea[name=\"user-prompt\"] {\n" +
            "            width: 100% !important;\n" +
            "            min-height: 40px !important;\n" +
            "            max-height: 160px !important;\n" +
            "            border-radius: 18px !important;\n" +
            "            padding: 10px 15px !important;\n" +
            "            margin: 0 !important;\n" +
            "            box-sizing: border-box !important;\n" +
            "            line-height: 1.4 !important;\n" +
            "        }\n" +
            "\n" +
            "        /* Floating buttons */\n" +
            "        .duck-fab-btn, .duck-fab-4 {\n" +
            "            position: absolute !important;\n" +
            "            right: 0px !important;\n" +
            "            width: 38px !important;\n" +
            "            height: 38px !important;\n" +
            "            border-radius: 50% !important;\n" +
            "            display: flex !important;\n" +
            "            justify-content: center !important;\n" +
            "            align-items: center !important;\n" +
            "            z-index: 10 !important;\n" +
            "            transition: transform 0.2s ease, filter 0.2s ease !important;\n" +
            "            box-sizing: border-box !important;\n" +
            "        }\n" +
            "\n" +
            "        .duck-fab-btn {\n" +
            "            background-color: var(--dynamic-send-bg, #3b82f6) !important;\n" +
            "            color: var(--dynamic-send-color, #ffffff) !important;\n" +
            "        }\n" +
            "        .duck-fab-btn svg { color: #ffffff !important; }\n" +
            "        .duck-fab-btn:hover, .duck-send-btn:hover, .duck-stop-btn:hover {\n" +
            "            transform: scale(0.9) !important;\n" +
            "            filter: brightness(1.2) !important;\n" +
            "        }\n" +
            "\n" +
            "        .duck-fab-4 { bottom: 160px !important; padding: 0 !important; justify-content: right !important; }\n" +
            "        .duck-fab-1 { bottom: 120px !important; }\n" +
            "        .duck-fab-2 { bottom: 80px !important; }\n" +
            "        .duck-fab-3 { bottom: 40px !important; }\n" +
            "\n" +
            "        .duck-send-btn, .duck-stop-btn {\n" +
            "            position: absolute !important;\n" +
            "            right: 0px !important;\n" +
            "            bottom: -12px !important;\n" +
            "            width: 40px !important;\n" +
            "            height: 40px !important;\n" +
            "            border-radius: 50% !important;\n" +
            "            display: flex !important;\n" +
            "            justify-content: center !important;\n" +
            "            align-items: center !important;\n" +
            "            z-index: 10 !important;\n" +
            "            transition: transform 0.2s ease, filter 0.2s ease !important;\n" +
            "            box-sizing: border-box !important;\n" +
            "            margin: 0 !important;\n" +
            "        }\n" +
            "\n" +
            "        .duck-stop-btn { background-color: #E60023 !important; }\n" +
            "        .duck-stop-btn svg { color: #ffffff !important; }\n" +
            "\n" +
            "        .duck-send-btn { background-color: #DE5833 !important; }\n" +
            "        .duck-send-btn svg { color: #ffffff !important; }\n" +
            "\n" +
            "        [data-testid=\"duckai-top-toolbar\"],\n" +
            "        [data-testid=\"duckai-top-toolbar\"] > div {\n" +
            "            height: 36px !important;\n" +
            "            min-height: 38px !important;\n" +
            "            max-height: 38px !important;\n" +
            "            box-sizing: border-box !important;\n" +
            "            align-items: right !important;\n" +
            "        }\n" +
            "\n" +
            "        .TmiyHFYeTH6BRfiFO5eV, .WylRI_oUZA16s0qnjS1p {\n" +
            "            width: 100% !important;\n" +
            "            display: flex !important;\n" +
            "            flex-direction: row !important;\n" +
            "            flex-wrap: nowrap !important;\n" +
            "            align-items: center !important;\n" +
            "            justify-content: center !important;\n" +
            "            text-align: center !important;\n" +
            "            gap: 8px !important;\n" +
            "        }\n" +
            "\n" +
            "        .TmiyHFYeTH6BRfiFO5eV > .pjSWjOTlZyJAUFYWwJd7,\n" +
            "        .WylRI_oUZA16s0qnjS1p > .pjSWjOTlZyJAUFYWwJd7,\n" +
            "        .WylRI_oUZA16s0qnjS1p .PLoPNq8ZrjT3PBQhCQ4Q,\n" +
            "        .WylRI_oUZA16s0qnjS1p .sVQf5w9mw0rZOdrXmKsG,\n" +
            "        .WylRI_oUZA16s0qnjS1p [data-testid=\"feedback-prompt\"] {\n" +
            "            background-color: transparent !important;\n" +
            "            width: auto !important;\n" +
            "            margin: 0 !important;\n" +
            "            display: flex !important;\n" +
            "            flex: 0 0 auto !important;\n" +
            "            align-items: center !important;\n" +
            "            justify-content: center !important;\n" +
            "        }\n" +
            "\n" +
            "        .TmiyHFYeTH6BRfiFO5eV button, .WylRI_oUZA16s0qnjS1p button {\n" +
            "            float: none !important;\n" +
            "            display: inline-flex !important;\n" +
            "            align-items: center !important;\n" +
            "            justify-content: center !important;\n" +
            "            margin: 0 !important;\n" +
            "        }\n" +
            "\n" +
            "        .WylRI_oUZA16s0qnjS1p button i, .WylRI_oUZA16s0qnjS1p button svg {\n" +
            "            display: block !important;\n" +
            "            margin: 0 !important;\n" +
            "            flex-shrink: 0 !important;\n" +
            "        }\n" +
            "\n" +
            "        .WylRI_oUZA16s0qnjS1p .sVQf5w9mw0rZOdrXmKsG > .pjSWjOTlZyJAUFYWwJd7 {\n" +
            "            margin: 0 4px !important;\n" +
            "        }\n" +
            "\n" +
            "        .DRAot9rDvc5ggNSzK6hY {\n" +
            "            width: 80% !important;\n" +
            "            display: flex !important;\n" +
            "            margin-top: 20px !important;\n" +
            "            align-items: center !important;\n" +
            "            justify-content: center !important;\n" +
            "            text-align: center !important;\n" +
            "        }\n" +
            "\n" +
            "        .DRAot9rDvc5ggNSzK6hY > .BB8BdTLAPMS9cAdduzJV {\n" +
            "            background-color: transparent !important;\n" +
            "            display: flex !important;\n" +
            "            flex-direction: row !important;\n" +
            "            flex-wrap: nowrap !important;\n" +
            "            align-items: center !important;\n" +
            "            justify-content: center !important;\n" +
            "            gap: 8px !important;\n" +
            "            width: auto !important;\n" +
            "            margin: 0 auto !important;\n" +
            "        }\n" +
            "\n" +
            "        .DRAot9rDvc5ggNSzK6hY button {\n" +
            "            height: 40px !important;\n" +
            "            margin-right: 46px !important;\n" +
            "            display: inline-flex !important;\n" +
            "            flex-direction: row !important;\n" +
            "            align-items: center !important;\n" +
            "            justify-content: center !important;\n" +
            "            flex: 0 0 auto !important;\n" +
            "            white-space: nowrap !important;\n" +
            "            float: none !important;\n" +
            "        }\n" +
            "\n" +
            "        .DRAot9rDvc5ggNSzK6hY button svg {\n" +
            "            display: inline-block !important;\n" +
            "            width: 16px !important;\n" +
            "            height: 16px !important;\n" +
            "            margin-right: 8px !important;\n" +
            "            vertical-align: middle !important;\n" +
            "        }\n" +
            "    `);\n" +
            "\n" +
            "    function getCommonAncestor(node1, node2) {\n" +
            "        let parents = [];\n" +
            "        let current = node1;\n" +
            "        while (current) {\n" +
            "            parents.push(current);\n" +
            "            current = current.parentElement;\n" +
            "        }\n" +
            "        current = node2;\n" +
            "        while (current) {\n" +
            "            if (parents.includes(current)) return current;\n" +
            "            current = current.parentElement;\n" +
            "        }\n" +
            "        return null;\n" +
            "    }\n" +
            "\n" +
            "    function syncSendButtonStyles() {\n" +
            "        const sendBtn = document.querySelector('button[aria-label=\"Send\"]');\n" +
            "        if (sendBtn) {\n" +
            "            const computedStyle = window.getComputedStyle(sendBtn);\n" +
            "            const bgColor = computedStyle.backgroundColor;\n" +
            "            if (bgColor !== 'rgba(0, 0, 0, 0)' && bgColor !== 'transparent') {\n" +
            "                document.documentElement.style.setProperty('--dynamic-send-bg', bgColor);\n" +
            "                const rgb = bgColor.match(/\\d+/g);\n" +
            "                if (rgb && rgb.length >= 3) {\n" +
            "                    const r = parseInt(rgb[0]);\n" +
            "                    const g = parseInt(rgb[1]);\n" +
            "                    const b = parseInt(rgb[2]);\n" +
            "                    const yiq = ((r * 299) + (g * 587) + (b * 114)) / 1000;\n" +
            "                    const textColor = yiq >= 128 ? '#000000' : '#ffffff';\n" +
            "                    document.documentElement.style.setProperty('--dynamic-send-color', textColor);\n" +
            "                }\n" +
            "            }\n" +
            "        }\n" +
            "    }\n" +
            "\n" +
            "    function optimizeLayout() {\n" +
            "        const textarea = document.querySelector('textarea[name=\"user-prompt\"]');\n" +
            "        const sendBtn = document.querySelector('button[aria-label=\"Send\"]');\n" +
            "        const stopBtn = document.querySelector('button[aria-label=\"Stop generating\"]');\n" +
            "        if (textarea && (sendBtn || stopBtn)) {\n" +
            "            const activeActionBtn = sendBtn || stopBtn;\n" +
            "            const mainBox = getCommonAncestor(textarea, activeActionBtn);\n" +
            "            if (mainBox) {\n" +
            "                mainBox.classList.add('duck-main-box');\n" +
            "                Array.from(mainBox.children).forEach(child => {\n" +
            "                    if (child.contains(textarea)) child.classList.add('duck-ta-row');\n" +
            "                    if (child.contains(activeActionBtn)) child.classList.add('duck-tb-row');\n" +
            "                });\n" +
            "            }\n" +
            "            const mapWrapper = (selector, classNames) => {\n" +
            "                const btn = document.querySelector(selector);\n" +
            "                if (btn && btn.parentElement) {\n" +
            "                    classNames.split(' ').forEach(cls => btn.parentElement.classList.add(cls));\n" +
            "                }\n" +
            "            };\n" +
            "            mapWrapper('button[data-testid=\"duckai-attach-button\"]', 'duck-fab-btn duck-fab-1');\n" +
            "            mapWrapper('button[data-testid=\"duckai-tools-button\"]', 'duck-fab-btn duck-fab-2');\n" +
            "            mapWrapper('button[data-testid=\"duckai-reasoning-button\"]', 'duck-fab-btn duck-fab-3');\n" +
            "            mapWrapper('button[data-testid=\"model-picker-button\"]', 'duck-fab-4');\n" +
            "            mapWrapper('button[aria-label=\"Send\"]', 'duck-send-btn');\n" +
            "            mapWrapper('button[aria-label=\"Stop generating\"]', 'duck-stop-btn');\n" +
            "            syncSendButtonStyles();\n" +
            "        }\n" +
            "    }\n" +
            "\n" +
            "    function setupAutoGrow() {\n" +
            "        const textarea = document.querySelector('textarea[name=\"user-prompt\"]');\n" +
            "        if (textarea && !textarea.dataset.autogrow) {\n" +
            "            textarea.dataset.autogrow = \"true\";\n" +
            "            const resize = () => {\n" +
            "                textarea.style.height = '48px';\n" +
            "                textarea.style.height = Math.min(textarea.scrollHeight, 150) + 'px';\n" +
            "            };\n" +
            "            textarea.addEventListener('input', resize);\n" +
            "            resize();\n" +
            "        }\n" +
            "    }\n" +
            "\n" +
            "    const observer = new MutationObserver(() => {\n" +
            "        optimizeLayout();\n" +
            "        setupAutoGrow();\n" +
            "    });\n" +
            "    if (document.body) {\n" +
            "        observer.observe(document.body, { childList: true, subtree: true });\n" +
            "    }\n" +
            "})();";

    private void showScriptsManagerDialog() {
        runOnUiThread(() -> {
            if (scriptsManagerDialog != null && scriptsManagerDialog.isShowing()) {
                scriptsManagerDialog.dismiss();
            }
            scriptsManagerDialog = new android.app.Dialog(MainActivity.this);
            scriptsManagerDialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

            WebView webView = new WebView(MainActivity.this);
            WebSettings ws = webView.getSettings();
            ws.setJavaScriptEnabled(true);
            ws.setDomStorageEnabled(true);
            ws.setAllowFileAccess(false);
            ws.setAllowContentAccess(false);
            webView.setWebChromeClient(new WebChromeClient());

            webView.addJavascriptInterface(new Object() {
                @JavascriptInterface
                public String getScriptsJson() {
                    SharedPreferences prefs = getSharedPreferences("duck_assist_prefs", MODE_PRIVATE);
                    String json = prefs.getString("user_scripts", null);
                    if (json == null || json.trim().isEmpty()) {
                        json = getDefaultScriptsJson();
                        prefs.edit().putString("user_scripts", json).apply();
                    }
                    return json;
                }

                @JavascriptInterface
                public void saveScriptsJson(String json) {
                    SharedPreferences prefs = getSharedPreferences("duck_assist_prefs", MODE_PRIVATE);
                    prefs.edit().putString("user_scripts", json).apply();
                    if (chatWebView != null) {
                        runOnUiThread(() -> {
                            String currentUrl = chatWebView.getUrl();
                            injectUserScripts(chatWebView, currentUrl);
                        });
                    }
                }

                @JavascriptInterface
                public void dismissScriptsManager() {
                    runOnUiThread(() -> {
                        if (scriptsManagerDialog != null) {
                            scriptsManagerDialog.dismiss();
                        }
                    });
                }
            }, "AndroidScripts");

            webView.loadUrl("file:///android_asset/scripts_manager.html");
            scriptsManagerDialog.setContentView(webView);
            scriptsManagerDialog.show();

            Window window = scriptsManagerDialog.getWindow();
            if (window != null) {
                window.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT);
                window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
            }
        });
    }

    public void showSupportDialog() {
        runOnUiThread(() -> {
            if (supportDialog != null && supportDialog.isShowing()) {
                supportDialog.dismiss();
            }
            supportDialog = new android.app.Dialog(MainActivity.this);
            supportDialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

            WebView webView = new WebView(MainActivity.this);
            webView.setBackgroundColor(Color.TRANSPARENT);
            WebSettings ws = webView.getSettings();
            ws.setJavaScriptEnabled(true);
            ws.setDomStorageEnabled(true);
            ws.setAllowFileAccess(true);
            ws.setAllowContentAccess(true);
            ws.setAllowFileAccessFromFileURLs(true);
            ws.setAllowUniversalAccessFromFileURLs(true);
            webView.setWebChromeClient(new WebChromeClient());
            webView.setWebViewClient(new WebViewClient() {
                @Override
                public boolean shouldOverrideUrlLoading(WebView view, String url) {
                    if (url == null) return false;
                    try {
                        Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
                        startActivity(intent);
                        return true;
                    } catch (Throwable t) {
                        Log.e(TAG, "Error opening external link: " + url, t);
                        return false;
                    }
                }
            });

            webView.addJavascriptInterface(new Object() {
                @JavascriptInterface
                public void dismiss() {
                    runOnUiThread(() -> {
                        if (supportDialog != null) {
                            supportDialog.dismiss();
                        }
                    });
                }

                @JavascriptInterface
                public void openUrl(String url) {
                    if (url == null || url.isEmpty()) return;
                    runOnUiThread(() -> {
                        try {
                            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
                            startActivity(intent);
                        } catch (Throwable t) {
                            Log.e(TAG, "Error opening external link: " + url, t);
                        }
                    });
                }

                @JavascriptInterface
                public String getAppVersion() {
                    return BuildConfig.VERSION_NAME;
                }

                @JavascriptInterface
                public String getRepoStatsJson() {
                    SharedPreferences prefs = getSharedPreferences("duck_assist_prefs", MODE_PRIVATE);
                    int downloads = prefs.getInt("github_downloads_count", 160);
                    int stars = prefs.getInt("github_stars_count", 87);
                    try {
                        org.json.JSONObject obj = new org.json.JSONObject();
                        obj.put("downloads", downloads);
                        obj.put("stars", stars);
                        return obj.toString();
                    } catch (Exception e) {
                        return "{\"downloads\":160,\"stars\":87}";
                    }
                }
            }, "AndroidSupport");

            fetchGitHubStatsAsync(webView);

            webView.loadUrl("file:///android_asset/support.html");
            supportDialog.setContentView(webView);
            supportDialog.show();

            Window window = supportDialog.getWindow();
            if (window != null) {
                window.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT);
                window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
            }
        });
    }

    private void fetchGitHubStatsAsync(final WebView supportWebView) {
        new Thread(() -> {
            try {
                int downloads = 0;
                int stars = -1;

                // 1. Fetch releases for download count
                java.net.URL releasesUrl = new java.net.URL("https://api.github.com/repos/diekaiju/duckAssist/releases");
                java.net.HttpURLConnection conn = (java.net.HttpURLConnection) releasesUrl.openConnection();
                conn.setRequestMethod("GET");
                conn.setRequestProperty("User-Agent", "duckAssist-Android");
                conn.setConnectTimeout(6000);
                conn.setReadTimeout(6000);

                if (conn.getResponseCode() == 200) {
                    java.io.BufferedReader in = new java.io.BufferedReader(new java.io.InputStreamReader(conn.getInputStream()));
                    StringBuilder sb = new StringBuilder();
                    String line;
                    while ((line = in.readLine()) != null) {
                        sb.append(line);
                    }
                    in.close();
                    org.json.JSONArray releases = new org.json.JSONArray(sb.toString());
                    for (int i = 0; i < releases.length(); i++) {
                        org.json.JSONObject rel = releases.getJSONObject(i);
                        org.json.JSONArray assets = rel.optJSONArray("assets");
                        if (assets != null) {
                            for (int j = 0; j < assets.length(); j++) {
                                downloads += assets.getJSONObject(j).optInt("download_count", 0);
                            }
                        }
                    }
                }
                conn.disconnect();

                // 2. Fetch repository metadata for star count
                java.net.URL repoUrl = new java.net.URL("https://api.github.com/repos/diekaiju/duckAssist");
                java.net.HttpURLConnection repoConn = (java.net.HttpURLConnection) repoUrl.openConnection();
                repoConn.setRequestMethod("GET");
                repoConn.setRequestProperty("User-Agent", "duckAssist-Android");
                repoConn.setConnectTimeout(6000);
                repoConn.setReadTimeout(6000);

                if (repoConn.getResponseCode() == 200) {
                    java.io.BufferedReader in = new java.io.BufferedReader(new java.io.InputStreamReader(repoConn.getInputStream()));
                    StringBuilder sb = new StringBuilder();
                    String line;
                    while ((line = in.readLine()) != null) {
                        sb.append(line);
                    }
                    in.close();
                    org.json.JSONObject repoJson = new org.json.JSONObject(sb.toString());
                    stars = repoJson.optInt("stargazers_count", -1);
                }
                repoConn.disconnect();

                SharedPreferences prefs = getSharedPreferences("duck_assist_prefs", MODE_PRIVATE);
                SharedPreferences.Editor editor = prefs.edit();
                if (downloads > 0) {
                    editor.putInt("github_downloads_count", downloads);
                }
                if (stars >= 0) {
                    editor.putInt("github_stars_count", stars);
                }
                editor.apply();

                final int finalDownloads = (downloads > 0) ? downloads : prefs.getInt("github_downloads_count", 160);
                final int finalStars = (stars >= 0) ? stars : prefs.getInt("github_stars_count", 87);

                if (supportWebView != null) {
                    runOnUiThread(() -> {
                        try {
                            supportWebView.evaluateJavascript("if (typeof window.updateLiveStats === 'function') { window.updateLiveStats(" + finalDownloads + ", " + finalStars + "); }", null);
                        } catch (Throwable t) {
                            Log.e(TAG, "Error updating stats in support webview", t);
                        }
                    });
                }
            } catch (Throwable t) {
                Log.e(TAG, "Failed to fetch GitHub stats", t);
            }
        }).start();
    }

    private String getDefaultScriptsJson() {
        try {
            org.json.JSONArray array = new org.json.JSONArray();
            org.json.JSONObject script = new org.json.JSONObject();
            script.put("id", "default_duck_clean");
            script.put("name", "Duck.ai Ultra Clean Unified");
            script.put("author", "iJahangard (https://github.com/iJahangard)");
            script.put("description", "Unified, clean split-screen with centered items and coordinated floating buttons. Created by iJahangard.");
            script.put("match", "*://*.duck.ai/*, *://*.duckduckgo.com/*");
            script.put("enabled", false);
            script.put("code", DEFAULT_SAMPLE_USER_SCRIPT);
            array.put(script);
            return array.toString();
        } catch (Exception e) {
            Log.e(TAG, "Error building default scripts JSON", e);
            return "[]";
        }
    }

    private void injectUserScripts(WebView view, String url) {
        if (isSafeMode || view == null) return;
        try {
            SharedPreferences prefs = getSharedPreferences("duck_assist_prefs", MODE_PRIVATE);
            String scriptsJson = prefs.getString("user_scripts", null);
            if (scriptsJson == null || scriptsJson.trim().isEmpty()) {
                scriptsJson = getDefaultScriptsJson();
                prefs.edit().putString("user_scripts", scriptsJson).apply();
            }
            org.json.JSONArray array = new org.json.JSONArray(scriptsJson);
            for (int i = 0; i < array.length(); i++) {
                org.json.JSONObject item = array.getJSONObject(i);
                if (!item.optBoolean("enabled", false)) {
                    continue;
                }
                String code = item.optString("code", "");
                if (code.trim().isEmpty()) {
                    continue;
                }

                String matchPatterns = item.optString("match", "*://*.duck.ai/*");
                if (!matchesAnyPattern(url, matchPatterns)) {
                    continue;
                }

                String wrapped = wrapUserScriptCode(code);
                safeEvaluateJavascript(view, wrapped);
            }
        } catch (Exception e) {
            Log.e(TAG, "Error injecting user scripts", e);
        }
    }

    private boolean matchesAnyPattern(String url, String matchPatterns) {
        if (url == null || matchPatterns == null || matchPatterns.trim().isEmpty()) {
            return true;
        }
        String[] patterns = matchPatterns.split(",");
        for (String pattern : patterns) {
            String p = pattern.trim();
            if (p.isEmpty() || p.equals("*")) return true;
            String regex = p.replace(".", "\\.")
                            .replace("**", ".*")
                            .replace("*", ".*")
                            .replace("?", ".");
            if (url.matches(regex) || url.contains("duck.ai") || url.contains("duckduckgo.com")) {
                return true;
            }
        }
        return false;
    }

    private String wrapUserScriptCode(String code) {
        return "(function() {\n" +
               "  try {\n" +
               "    if (typeof window.GM_addStyle === 'undefined') {\n" +
               "      window.GM_addStyle = function(css) {\n" +
               "        var head = document.getElementsByTagName('head')[0] || document.documentElement;\n" +
               "        var style = document.createElement('style');\n" +
               "        style.type = 'text/css';\n" +
               "        style.appendChild(document.createTextNode(css));\n" +
               "        head.appendChild(style);\n" +
               "        return style;\n" +
               "      };\n" +
               "    }\n" +
               "    if (typeof GM_addStyle === 'undefined') {\n" +
               "      var GM_addStyle = window.GM_addStyle;\n" +
               "    }\n" +
               "    if (typeof unsafeWindow === 'undefined') {\n" +
               "      var unsafeWindow = window;\n" +
               "    }\n" +
               code + "\n" +
               "  } catch (err) {\n" +
               "    console.error('UserScript execution error:', err);\n" +
               "  }\n" +
               "})();";
    }

    private String formatMarkdownFilename(String filename, String mimetype) {
        String timestamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(new Date());

        if (filename == null || filename.isEmpty()) {
            return "Duck_AI_Chat_" + timestamp + ".md";
        }

        // Change .txt, .text, or .bin extensions to .md
        if (filename.toLowerCase().endsWith(".txt")) {
            filename = filename.substring(0, filename.length() - 4) + ".md";
        } else if (filename.toLowerCase().endsWith(".text")) {
            filename = filename.substring(0, filename.length() - 5) + ".md";
        } else if (filename.toLowerCase().endsWith(".bin")) {
            filename = filename.substring(0, filename.length() - 4) + ".md";
        }

        // If no extension exists, append .md
        if (!filename.contains(".")) {
            filename += ".md";
        }

        int dotIndex = filename.lastIndexOf('.');
        String baseName = (dotIndex > 0) ? filename.substring(0, dotIndex).trim() : filename;
        String ext = (dotIndex > 0) ? filename.substring(dotIndex) : "";

        // Ensure timestamp is present on markdown exports and generic names
        if (baseName.equalsIgnoreCase("download") || baseName.equalsIgnoreCase("chat") || baseName.equalsIgnoreCase("export") || baseName.equalsIgnoreCase("duckduckgo_chat") || baseName.equalsIgnoreCase("duck_ai_chat")) {
            filename = "Duck_AI_Chat_" + timestamp + ext;
        } else if (ext.equalsIgnoreCase(".md") && !baseName.matches(".*_\\d{8}_\\d{6}$")) {
            filename = baseName + "_" + timestamp + ext;
        }

        return filename;
    }

    private void promptAndSaveBlob(String base64Data, String mimetype, String contentDisposition, String currentUrl) {
        runOnUiThread(() -> {
            String filename = URLUtilCompat.getFilenameFromContentDisposition(contentDisposition);
            if (filename == null || filename.isEmpty()) {
                filename = URLUtilCompat.guessFileName(currentUrl, contentDisposition, mimetype);
            }
            filename = formatMarkdownFilename(filename, mimetype);
            final String defaultFilename = filename;
            final String finalMimetype = defaultFilename.endsWith(".md") ? "text/markdown" : mimetype;

            AlertDialog.Builder builder = new AlertDialog.Builder(MainActivity.this);
            builder.setTitle("Guardar archivo");

            final EditText input = new EditText(MainActivity.this);
            input.setSingleLine(true);
            input.setText(defaultFilename);
            int dotIndex = defaultFilename.lastIndexOf('.');
            if (dotIndex > 0) {
                input.setSelection(0, dotIndex);
            } else {
                input.selectAll();
            }

            android.widget.FrameLayout container = new android.widget.FrameLayout(MainActivity.this);
            android.widget.FrameLayout.LayoutParams params = new android.widget.FrameLayout.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
            params.leftMargin = (int) (20 * getResources().getDisplayMetrics().density);
            params.rightMargin = (int) (20 * getResources().getDisplayMetrics().density);
            params.topMargin = (int) (8 * getResources().getDisplayMetrics().density);
            params.bottomMargin = (int) (8 * getResources().getDisplayMetrics().density);
            input.setLayoutParams(params);
            container.addView(input);
            builder.setView(container);

            builder.setPositiveButton("Guardar", (dialog, which) -> {
                String chosenName = input.getText().toString().trim();
                if (chosenName.isEmpty()) {
                    chosenName = defaultFilename;
                }
                if (defaultFilename.endsWith(".md") && !chosenName.toLowerCase().endsWith(".md")) {
                    chosenName += ".md";
                }
                executeSaveBlobToFile(base64Data, finalMimetype, chosenName);
            });
            builder.setNegativeButton("Cancelar", (dialog, which) -> dialog.cancel());
            builder.show();
        });
    }

    private void executeSaveBlobToFile(String base64Data, String mimetype, String filename) {
        if (base64Data.contains(",")) {
            base64Data = base64Data.split(",")[1];
        }

        if (filename.endsWith(".md")) {
            mimetype = "text/markdown";
        }

        final String finalFilename = filename;
        final String finalMimetype = mimetype;
        try {
            Uri fileUri = null;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ContentValues values = new ContentValues();
                values.put(MediaStore.MediaColumns.DISPLAY_NAME, filename);
                values.put(MediaStore.MediaColumns.MIME_TYPE, mimetype);
                values.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + File.separator + "duck.ai");

                Uri uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                if (uri != null) {
                    try (OutputStream outputStream = getContentResolver().openOutputStream(uri)) {
                        byte[] data = Base64.decode(base64Data, Base64.DEFAULT);
                        outputStream.write(data);
                        fileUri = uri;
                    }
                }
            } else {
                File path = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "duck.ai");
                if (!path.exists()) {
                    path.mkdirs();
                }
                File file = new File(path, filename);
                try (FileOutputStream os = new FileOutputStream(file)) {
                    byte[] data = Base64.decode(base64Data, Base64.DEFAULT);
                    os.write(data);
                    fileUri = Uri.fromFile(file);
                }
                MediaScannerConnection.scanFile(this, new String[]{file.getAbsolutePath()}, new String[]{mimetype}, null);
            }

            if (fileUri != null) {
                final Uri finalUri = fileUri;
                runOnUiThread(() -> {
                    Toast.makeText(MainActivity.this, getString(R.string.download) + " " + finalFilename, Toast.LENGTH_SHORT).show();
                    showDownloadNotification(finalFilename, finalMimetype, finalUri);
                });
            }
        } catch (Exception e) {
            Log.e(TAG, "Blob download failed", e);
        }
    }

    private void promptAndStartStandardDownload(String url, String userAgent, String contentDisposition, String mimetype, long contentLength) {
        runOnUiThread(() -> {
            String filename = URLUtilCompat.getFilenameFromContentDisposition(contentDisposition);
            if (filename == null || filename.isEmpty()) {
                filename = URLUtilCompat.guessFileName(url, contentDisposition, mimetype);
            }
            filename = formatMarkdownFilename(filename, mimetype);
            final String defaultFilename = filename;
            final String finalMimetype = defaultFilename.endsWith(".md") ? "text/markdown" : mimetype;

            AlertDialog.Builder builder = new AlertDialog.Builder(MainActivity.this);
            builder.setTitle("Descargar archivo");

            final EditText input = new EditText(MainActivity.this);
            input.setSingleLine(true);
            input.setText(defaultFilename);
            int dotIndex = defaultFilename.lastIndexOf('.');
            if (dotIndex > 0) {
                input.setSelection(0, dotIndex);
            } else {
                input.selectAll();
            }

            android.widget.FrameLayout container = new android.widget.FrameLayout(MainActivity.this);
            android.widget.FrameLayout.LayoutParams params = new android.widget.FrameLayout.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
            params.leftMargin = (int) (20 * getResources().getDisplayMetrics().density);
            params.rightMargin = (int) (20 * getResources().getDisplayMetrics().density);
            params.topMargin = (int) (8 * getResources().getDisplayMetrics().density);
            params.bottomMargin = (int) (8 * getResources().getDisplayMetrics().density);
            input.setLayoutParams(params);
            container.addView(input);
            builder.setView(container);

            builder.setPositiveButton("Descargar", (dialog, which) -> {
                String chosenName = input.getText().toString().trim();
                if (chosenName.isEmpty()) {
                    chosenName = defaultFilename;
                }
                if (defaultFilename.endsWith(".md") && !chosenName.toLowerCase().endsWith(".md")) {
                    chosenName += ".md";
                }
                executeStandardDownload(url, userAgent, finalMimetype, chosenName);
            });
            builder.setNegativeButton("Cancelar", (dialog, which) -> dialog.cancel());
            builder.show();
        });
    }

    private void executeStandardDownload(String url, String userAgent, String mimetype, String filename) {
        Uri source = Uri.parse(url);
        DownloadManager.Request request = new DownloadManager.Request(source);
        request.addRequestHeader("Cookie", CookieManager.getInstance().getCookie(url));
        request.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);

        if (filename.endsWith(".md")) {
            mimetype = "text/markdown";
            request.setMimeType(mimetype);
        }

        request.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, "duck.ai" + File.separator + filename);
        Toast.makeText(this, getString(R.string.download) + " " + filename, Toast.LENGTH_SHORT).show();
        DownloadManager dm = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
        if (dm != null)
            dm.enqueue(request);
    }

    private boolean checkDownloadPermissions() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            if (checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, DOWNLOAD_PERMISSION_REQUEST_CODE);
                return false;
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, DOWNLOAD_PERMISSION_REQUEST_CODE);
                return false;
            }
        }
        return true;
    }

    private void showDownloadNotification(String filename, String mimeType, Uri uri) {
        NotificationManager notificationManager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        String channelId = "duck_downloads";
        
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(channelId, "Downloads", NotificationManager.IMPORTANCE_DEFAULT);
            notificationManager.createNotificationChannel(channel);
        }

        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.setDataAndType(uri, mimeType != null ? mimeType : "*/*");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);

        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        PendingIntent pendingIntent = PendingIntent.getActivity(this, 0, intent, flags);

        Notification.Builder builder;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            builder = new Notification.Builder(this, channelId);
        } else {
            builder = new Notification.Builder(this);
        }

        builder.setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(filename)
                .setContentText("Download completed")
                .setContentIntent(pendingIntent)
                .setAutoCancel(true);

        if (notificationManager != null) {
            notificationManager.notify((int) System.currentTimeMillis(), builder.build());
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == DOWNLOAD_PERMISSION_REQUEST_CODE) {
            boolean writeGranted = true;
            for (int i = 0; i < permissions.length; i++) {
                if (Manifest.permission.WRITE_EXTERNAL_STORAGE.equals(permissions[i])) {
                    writeGranted = grantResults[i] == PackageManager.PERMISSION_GRANTED;
                }
            }
            if (writeGranted) {
                if (isPendingBlob) {
                    if (pendingBlobData != null) {
                        promptAndSaveBlob(pendingBlobData, pendingBlobMimetype, pendingBlobContentDisposition, pendingBlobCurrentUrl);
                    }
                } else {
                    if (pendingDownloadUrl != null) {
                        promptAndStartStandardDownload(pendingDownloadUrl, pendingDownloadUserAgent, pendingDownloadContentDisposition, pendingDownloadMimetype, pendingDownloadContentLength);
                    }
                }
            } else {
                Toast.makeText(this, "Permission denied. Cannot download file.", Toast.LENGTH_SHORT).show();
            }
            clearPendingDownload();
        } else if (requestCode == CAMERA_PERMISSION_REQUEST_CODE) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                openCamera();
            } else {
                Toast.makeText(this, "Camera permission denied.", Toast.LENGTH_SHORT).show();
                if (mUploadMessage != null) {
                    mUploadMessage.onReceiveValue(null);
                    mUploadMessage = null;
                }
            }
        }
    }

    private void clearPendingDownload() {
        pendingDownloadUrl = null;
        pendingDownloadUserAgent = null;
        pendingDownloadContentDisposition = null;
        pendingDownloadMimetype = null;
        pendingDownloadContentLength = 0;
        isPendingBlob = false;
        pendingBlobData = null;
        pendingBlobMimetype = null;
        pendingBlobContentDisposition = null;
        pendingBlobCurrentUrl = null;
    }

    private void showCustomBanner(String message) {
        runOnUiThread(() -> {
            View root = findViewById(android.R.id.content);
            if (root instanceof android.view.ViewGroup) {
                android.view.ViewGroup viewGroup = (android.view.ViewGroup) root;
                
                View oldBanner = viewGroup.findViewWithTag("attention_banner");
                if (oldBanner != null) {
                    viewGroup.removeView(oldBanner);
                }
                
                android.widget.LinearLayout bannerCard = new android.widget.LinearLayout(this);
                bannerCard.setTag("attention_banner");
                bannerCard.setOrientation(android.widget.LinearLayout.VERTICAL);
                
                android.graphics.drawable.GradientDrawable shape = new android.graphics.drawable.GradientDrawable();
                shape.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
                shape.setColor(Color.parseColor("#d32f2f"));
                shape.setCornerRadius(12 * getResources().getDisplayMetrics().density);
                bannerCard.setBackground(shape);
                
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                    bannerCard.setElevation(16 * getResources().getDisplayMetrics().density);
                }
                
                android.widget.TextView textView = new android.widget.TextView(this);
                textView.setText(message);
                textView.setTextColor(Color.WHITE);
                textView.setTextSize(16);
                textView.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
                int padding = (int) (16 * getResources().getDisplayMetrics().density);
                textView.setPadding(padding, padding, padding, padding);
                textView.setGravity(android.view.Gravity.CENTER);
                
                bannerCard.addView(textView);
                
                android.widget.FrameLayout.LayoutParams lp = new android.widget.FrameLayout.LayoutParams(
                        android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                        android.widget.FrameLayout.LayoutParams.WRAP_CONTENT
                );
                int margin = (int) (16 * getResources().getDisplayMetrics().density);
                lp.setMargins(margin, margin + (int)(24 * getResources().getDisplayMetrics().density), margin, margin);
                lp.gravity = android.view.Gravity.TOP;
                
                bannerCard.setTranslationY(-300);
                viewGroup.addView(bannerCard, lp);
                
                bannerCard.animate()
                        .translationY(0)
                        .setDuration(400)
                        .setInterpolator(new android.view.animation.OvershootInterpolator())
                        .start();
                
                bannerCard.postDelayed(() -> {
                    bannerCard.animate()
                            .translationY(-400)
                            .setDuration(300)
                            .withEndAction(() -> viewGroup.removeView(bannerCard))
                            .start();
                }, 6000);
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        try {
            ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (clipboard != null && clipListener == null) {
                clipListener = () -> {
                    try {
                        if (hasWindowFocus()) {
                            ClipData clip = clipboard.getPrimaryClip();
                            if (clip != null && clip.getItemCount() > 0) {
                                CharSequence cs = clip.getItemAt(0).getText();
                                if (cs != null) {
                                    speakClipboardIfEnabled(cs.toString());
                                }
                            }
                        }
                    } catch (Throwable t) {
                        Log.e(TAG, "Error in clipListener", t);
                    }
                };
                clipboard.addPrimaryClipChangedListener(clipListener);
            }
        } catch (Throwable t) {
            Log.e(TAG, "Error registering clipListener in onResume", t);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        try {
            ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (clipboard != null && clipListener != null) {
                clipboard.removePrimaryClipChangedListener(clipListener);
                clipListener = null;
            }
        } catch (Throwable t) {
            Log.e(TAG, "Error unregistering clipListener in onPause", t);
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        runOnUiThread(() -> {
            if (chatWebView != null && chatWebView.getUrl() != null && chatWebView.getUrl().startsWith("https://duck")) {
                chatWebView.evaluateJavascript(DUMP_CHATS_JS, null);
            }
        });
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (chatWebView != null) {
            chatWebView.saveState(outState);
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent, true);
    }

    private void handleIntent(Intent intent, boolean isResuming) {
        if (intent == null)
            return;
        String action = intent.getAction();
        String type = intent.getType();
        Uri data = intent.getData();
        Log.d(TAG, "handleIntent: action = " + action + ", type = " + type + ", data = " + (data != null ? data.toString() : "null"));
        if (intent.getExtras() != null) {
            for (String key : intent.getExtras().keySet()) {
                Log.d(TAG, "  extra: " + key + " = " + intent.getExtras().get(key));
            }
        }

        if (Intent.ACTION_VIEW.equals(action)) {
            data = intent.getData();
            if (data != null) {
                String query = data.getQueryParameter("q");
                if (query != null && !query.isEmpty()) {
                    SharedPreferences prefs = getSharedPreferences("duck_assist_prefs", MODE_PRIVATE);
                    boolean continueLastChat = prefs.getBoolean("continue_last_chat", false);
                    if (continueLastChat) {
                        pendingContinueLastChat = true;
                    }
                    try {
                        org.json.JSONObject handoffObj = new org.json.JSONObject();
                        handoffObj.put("aiChatPrompt", query);
                        handoffObj.put("aiChatAutoPrompt", false);
                        String handoffJson = handoffObj.toString();
                        
                        Uri.Builder builder = Uri.parse("https://duck.ai/chat").buildUpon()
                                .appendQueryParameter("q", query)
                                .appendQueryParameter("handoff", handoffJson);
                        chatWebView.loadUrl(builder.build().toString());
                    } catch (org.json.JSONException e) {
                        Log.e(TAG, "Error building handoff JSON", e);
                        chatWebView.loadUrl("https://duck.ai/chat?q=" + Uri.encode(query));
                    }
                } else {
                    chatWebView.loadUrl(data.toString());
                }
            } else {
                chatWebView.loadUrl("https://duck.ai/");
            }
        } else if (Intent.ACTION_SEND.equals(action) || Intent.ACTION_SEND_MULTIPLE.equals(action) || Intent.ACTION_PROCESS_TEXT.equals(action)) {
            String sharedText = null;
            java.util.ArrayList<Uri> streamUris = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            Uri streamUri = intent.getParcelableExtra(Intent.EXTRA_STREAM);
            if (streamUris != null && !streamUris.isEmpty()) {
                pendingSharedFileUris = streamUris;
                pendingSharedFileUri = streamUris.get(0);
            } else if (streamUri != null) {
                SharedPreferences prefs = getSharedPreferences("duck_assist_prefs", MODE_PRIVATE);
                boolean useNewUpload = prefs.getBoolean("use_new_upload", true);
                String ext = DocConverter.getFileExtension(this, streamUri, type);
                if (useNewUpload && ("pdf".equalsIgnoreCase(ext) || "application/pdf".equals(type) || (type != null && type.contains("pdf")))) {
                    String filename = DocConverter.getFileName(this, streamUri);
                    DocConverter.ProgressDialogController progress = DocConverter.showProgressDialog(this, "Checking " + filename + "...", null);
                    DocConverter.getInstance(this).processNativePdf(streamUri, new DocConverter.DocumentProcessingCallback() {
                        @Override
                        public void onStatusUpdate(String status) {
                            progress.setMessage(status);
                        }

                        @Override
                        public void onTextReady(String text) {}

                        @Override
                        public void onPdfReady(java.util.List<Uri> pdfUris, String originalName) {
                            progress.dismiss();
                            pendingSharedFileUris = pdfUris;
                            pendingSharedFileUri = (pdfUris != null && !pdfUris.isEmpty()) ? pdfUris.get(0) : null;
                            if (pdfUris != null && pdfUris.size() > 1) {
                                showCustomBanner("PDF split into " + pdfUris.size() + " parts (15 pages max each)! Tap 📎 to attach");
                            } else {
                                showCustomBanner("Tap 📎 to attach the shared file");
                            }
                            SharedPreferences prefs = getSharedPreferences("duck_assist_prefs", MODE_PRIVATE);
                            boolean continueLastChat = prefs.getBoolean("continue_last_chat", false);
                            if (continueLastChat) {
                                pendingContinueLastChat = true;
                            }
                            String docSuffix = prefs.getString("shared_doc_suffix", "");
                            if (docSuffix != null && !docSuffix.trim().isEmpty()) {
                                loadDuckChatPrompt(docSuffix);
                            } else {
                                chatWebView.loadUrl("https://duck.ai/chat");
                            }
                        }

                        @Override
                        public void onError(String errorMessage) {
                            progress.dismiss();
                            pendingSharedFileUri = saveUriToTempFile(streamUri, ".pdf");
                        }
                    });
                    return;
                } else if (useNewUpload && (DocConverter.isSupportedDoc(this, streamUri, type) || DocConverter.isPlainTextDoc(this, streamUri, type))) {
                    String filename = DocConverter.getFileName(this, streamUri);
                    DocConverter.ProgressDialogController progress = DocConverter.showProgressDialog(this, "Processing " + filename + "...", null);
                    DocConverter.getInstance(this).processDocument(streamUri, type, new DocConverter.DocumentProcessingCallback() {
                        @Override
                        public void onStatusUpdate(String status) {
                            progress.setMessage(status);
                        }

                        @Override
                        public void onTextReady(String text) {
                            progress.dismiss();
                            loadDuckChatPrompt(text);
                        }

                        @Override
                        public void onPdfReady(java.util.List<Uri> pdfUris, String originalName) {
                            progress.dismiss();
                            pendingSharedFileUris = pdfUris;
                            pendingSharedFileUri = (pdfUris != null && !pdfUris.isEmpty()) ? pdfUris.get(0) : null;
                            if (pdfUris != null && pdfUris.size() > 1) {
                                showCustomBanner("Document split into " + pdfUris.size() + " parts (15 pages max each)! Tap 📎 to attach");
                            } else {
                                showCustomBanner("Tap 📎 to attach the converted document");
                            }
                            SharedPreferences prefs = getSharedPreferences("duck_assist_prefs", MODE_PRIVATE);
                            String docSuffix = prefs.getString("shared_doc_suffix", "");
                            if (docSuffix != null && !docSuffix.trim().isEmpty()) {
                                loadDuckChatPrompt(docSuffix);
                            } else {
                                chatWebView.loadUrl("https://duck.ai/chat");
                            }
                        }

                        @Override
                        public void onError(String errorMessage) {
                            progress.dismiss();
                            Toast.makeText(MainActivity.this, "Failed: " + errorMessage, Toast.LENGTH_LONG).show();
                        }
                    });
                    return;
                } else {
                    if (type != null && type.startsWith("image/")) {
                        String imgExt = ".jpg";
                        if (type.contains("png")) imgExt = ".png";
                        else if (type.contains("webp")) imgExt = ".webp";
                        pendingSharedFileUri = saveUriToTempFile(streamUri, imgExt);
                    } else {
                        pendingSharedFileUri = saveUriToTempFile(streamUri, (ext != null && !ext.isEmpty()) ? ("." + ext) : "");
                    }
                }
            } else if (Intent.ACTION_SEND.equals(action) && "text/plain".equals(type)) {
                sharedText = intent.getStringExtra(Intent.EXTRA_TEXT);
            } else if (Intent.ACTION_PROCESS_TEXT.equals(action)) {
                CharSequence text = intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT);
                if (text != null)
                    sharedText = text.toString();
            }

            if (pendingSharedFileUris != null || pendingSharedFileUri != null) {
                if (pendingSharedFileUris != null && pendingSharedFileUris.size() > 1) {
                    showCustomBanner("Shared " + pendingSharedFileUris.size() + " files! Tap 📎 to attach");
                } else {
                    showCustomBanner("Tap 📎 to attach the shared file");
                }
                SharedPreferences prefs = getSharedPreferences("duck_assist_prefs", MODE_PRIVATE);
                boolean continueLastChat = prefs.getBoolean("continue_last_chat", false);
                if (continueLastChat) {
                    pendingContinueLastChat = true;
                }
                String docSuffix = prefs.getString("shared_doc_suffix", "");
                if (docSuffix != null && !docSuffix.trim().isEmpty()) {
                    loadDuckChatPrompt(docSuffix);
                } else {
                    chatWebView.loadUrl("https://duck.ai/chat");
                }
            } else if (sharedText != null) {
                loadDuckChatPrompt(sharedText);
            } else {
                chatWebView.loadUrl("https://duck.ai/");
            }
        } else if (Intent.ACTION_ASSIST.equals(action)) {
            Log.d(TAG, "Assistance shortcut triggered");
            pendingAutoFocus = false;
            SharedPreferences prefs = getSharedPreferences("duck_assist_prefs", MODE_PRIVATE);
            boolean triggerVoice = prefs.getBoolean("trigger_voice_assistant", true);
            if (triggerVoice) {
                pendingVoiceChat = true;
                String currentUrl = chatWebView.getUrl();
                if (currentUrl != null && currentUrl.startsWith("https://duck.ai")) {
                    safeEvaluateJavascript(chatWebView, "window.isVoiceChatActive = true;");
                    chatWebView.evaluateJavascript(VOICE_JS, null);
                } else {
                    chatWebView.loadUrl("https://duck.ai/");
                }
            } else {
                pendingVoiceChat = false;
                if (chatWebView.getUrl() == null || chatWebView.getUrl().isEmpty()
                        || chatWebView.getUrl().equals("about:blank")) {
                    chatWebView.loadUrl("https://duck.ai/");
                }
            }
        } else if (Intent.ACTION_MAIN.equals(action) || action == null) {
            pendingVoiceChat = false;
            safeEvaluateJavascript(chatWebView, "window.isVoiceChatActive = false;");
            SharedPreferences prefs = getSharedPreferences("duck_assist_prefs", MODE_PRIVATE);
            boolean autoFocus = prefs.getBoolean("auto_focus_keyboard", false);
            if (autoFocus && !prefs.getBoolean("prompt_on_launch", false)) {
                String currentUrl = chatWebView.getUrl();
                if (currentUrl != null && currentUrl.startsWith("https://duck.ai") && isPageLoadingComplete) {
                    safeEvaluateJavascript(chatWebView, "window.__duckAutoFocusDone = false;");
                    safeEvaluateJavascript(chatWebView, AUTO_FOCUS_JS);
                    pendingAutoFocus = false;
                } else {
                    pendingAutoFocus = true;
                    if (currentUrl == null || currentUrl.isEmpty() || currentUrl.equals("about:blank")) {
                        chatWebView.loadUrl("https://duck.ai/");
                    }
                }
            } else {
                pendingAutoFocus = false;
                if (chatWebView.getUrl() == null || chatWebView.getUrl().isEmpty()
                        || chatWebView.getUrl().equals("about:blank")) {
                    chatWebView.loadUrl("https://duck.ai/");
                }
            }
            if (prefs.getBoolean("prompt_on_launch", false)) {
                showPromptOnLaunchDialog();
            }
        } else {
            if (chatWebView.getUrl() == null || chatWebView.getUrl().isEmpty()
                    || chatWebView.getUrl().equals("about:blank")) {
                chatWebView.loadUrl("https://duck.ai/");
            }
        }
    }

    private void loadDuckChatPrompt(String promptText) {
        if (promptText == null || promptText.trim().isEmpty()) return;
        SharedPreferences prefs = getSharedPreferences("duck_assist_prefs", MODE_PRIVATE);
        boolean continueLastChat = prefs.getBoolean("continue_last_chat", false);
        if (continueLastChat) {
            pendingContinueLastChat = true;
        }
        String suffix = prefs.getString("shared_doc_suffix", "");
        if (suffix == null || suffix.trim().isEmpty()) {
            suffix = prefs.getString("ask_duck_suffix", "");
        }
        String fullPrompt = promptText;
        if (suffix != null && !suffix.trim().isEmpty()) {
            fullPrompt = promptText + "\n\n" + suffix;
        }

        try {
            org.json.JSONObject handoffObj = new org.json.JSONObject();
            handoffObj.put("aiChatPrompt", fullPrompt);
            handoffObj.put("aiChatAutoPrompt", false);
            String handoffJson = handoffObj.toString();

            Uri.Builder builder = Uri.parse("https://duck.ai/chat").buildUpon()
                    .appendQueryParameter("q", fullPrompt)
                    .appendQueryParameter("handoff", handoffJson);
            chatWebView.loadUrl(builder.build().toString());
        } catch (org.json.JSONException e) {
            Log.e(TAG, "Error building handoff JSON", e);
            chatWebView.loadUrl("https://duck.ai/chat?q=" + Uri.encode(fullPrompt));
        }
    }

    private android.app.Dialog promptDialog = null;

    public void showPromptOnLaunchDialog() {
        runOnUiThread(() -> {
            if (promptDialog != null && promptDialog.isShowing()) {
                promptDialog.dismiss();
            }
            promptDialog = new android.app.Dialog(MainActivity.this);
            promptDialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
            
            WebView webView = new WebView(MainActivity.this);
            webView.setBackgroundColor(Color.TRANSPARENT);
            WebSettings ws = webView.getSettings();
            ws.setJavaScriptEnabled(true);
            ws.setDomStorageEnabled(true);
            ws.setAllowFileAccess(false);
            ws.setAllowContentAccess(false);
            
            webView.addJavascriptInterface(new Object() {
                @JavascriptInterface
                public void sendPrompt(String text) {
                    runOnUiThread(() -> {
                        if (promptDialog != null && promptDialog.isShowing()) {
                            promptDialog.dismiss();
                        }
                        if (text == null || text.trim().isEmpty()) return;
                        
                        SharedPreferences prefs = getSharedPreferences("duck_assist_prefs", MODE_PRIVATE);
                        String suffix = prefs.getString("ask_duck_suffix", "");
                        String promptText = text.trim();
                        if (suffix != null && !suffix.trim().isEmpty()) {
                            promptText = promptText + "\n\n" + suffix;
                        }
                        
                        try {
                            org.json.JSONObject handoffObj = new org.json.JSONObject();
                            handoffObj.put("aiChatPrompt", promptText);
                            handoffObj.put("aiChatAutoPrompt", true);
                            String handoffJson = handoffObj.toString();
                            
                            Uri.Builder builder = Uri.parse("https://duck.ai/chat").buildUpon()
                                    .appendQueryParameter("q", promptText)
                                    .appendQueryParameter("handoff", handoffJson);
                            chatWebView.loadUrl(builder.build().toString());
                        } catch (org.json.JSONException e) {
                            Log.e(TAG, "Error building handoff JSON", e);
                            chatWebView.loadUrl("https://duck.ai/chat?q=" + Uri.encode(promptText));
                        }
                    });
                }

                @JavascriptInterface
                public void dismissPrompt() {
                    runOnUiThread(() -> {
                        if (promptDialog != null && promptDialog.isShowing()) {
                            promptDialog.dismiss();
                        }
                    });
                }

                @JavascriptInterface
                public void showSoftKeyboard() {
                    runOnUiThread(() -> {
                        webView.requestFocus();
                        android.view.inputmethod.InputMethodManager imm = 
                            (android.view.inputmethod.InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
                        if (imm != null) {
                            imm.showSoftInput(webView, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
                        }
                    });
                }
            }, "AndroidPrompt");

            webView.loadUrl("file:///android_asset/prompt_dialog.html");
            promptDialog.setContentView(webView);
            promptDialog.show();
            
            Window window = promptDialog.getWindow();
            if (window != null) {
                window.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT);
                window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
                window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
            }
        });
    }

    private void checkAndTriggerAutoFocus(WebView view) {
        if (!pendingVoiceChat && pendingAutoFocus && isPageLoadingComplete) {
            pendingAutoFocus = false;
            safeEvaluateJavascript(view, "window.__duckAutoFocusDone = false;");
            safeEvaluateJavascript(view, AUTO_FOCUS_JS);
        }
    }

    private class MyWebViewClient extends WebViewClient {
        @Override
        public boolean shouldOverrideUrlLoading(WebView view, String url) {
            if (url == null) return false;
            if (url.startsWith("blob:") || url.startsWith("data:") || url.startsWith("javascript:") || url.startsWith("file:")) {
                return false;
            }
            Uri uri = Uri.parse(url);
            String host = uri.getHost();
            
            // Allow duck.ai and duckduckgo.com links to load inside the app
            if (host != null && (host.endsWith("duck.ai") || host.endsWith("duckduckgo.com"))) {
                return false;
            }

            // Redirect all other external links to the default browser
            try {
                Intent intent = new Intent(Intent.ACTION_VIEW, uri);
                startActivity(intent);
            } catch (Throwable t) {
                Log.e(TAG, "Error opening external link: " + url, t);
            }
            return true;
        }

        @Override
        public void onPageStarted(WebView view, String url, Bitmap favicon) {
            super.onPageStarted(view, url, favicon);
            isPageLoadingComplete = false;
            hasInjectedProgressJs = false;
            progressBar.setVisibility(View.VISIBLE);
        }

        @Override
        public void onPageFinished(WebView view, String url) {
            super.onPageFinished(view, url);
            progressBar.setVisibility(View.GONE);
            if (isSafeMode) return;
            isPageLoadingComplete = true;
            safeEvaluateJavascript(view, BLOB_JS);
            safeEvaluateJavascript(view, CLIPBOARD_JS);
            safeEvaluateJavascript(view, IMAGE_ZOOM_MONITOR_JS);
            SharedPreferences prefs = view.getContext().getSharedPreferences("duck_assist_prefs", MODE_PRIVATE);
            if (prefs.getBoolean("rtl_resolver", false)) {
                safeEvaluateJavascript(view, RTL_RESOLVER_JS);
            }
            checkAndTriggerAutoFocus(view);
            safeEvaluateJavascript(view, SETTINGS_INJECT_JS);
            safeEvaluateJavascript(view, SWIPE_SCROLL_JS);
            injectUserScripts(view, url);
            if (pendingContinueLastChat) {
                safeEvaluateJavascript(view, CONTINUE_CHAT_JS);
            }
            if (pendingVoiceChat) {
                safeEvaluateJavascript(view, "window.isVoiceChatActive = true;");
                safeEvaluateJavascript(view,
                        "setTimeout(function() {" +
                                VOICE_JS +
                                "}, 1500);");
                pendingVoiceChat = false;
            }
        }

        @Override
        public void onReceivedError(WebView view, WebResourceRequest request, android.webkit.WebResourceError error) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                if (request.isForMainFrame()) {
                    String url = request.getUrl().toString();
                    if (url.contains("duck.ai") || url.contains("duckduckgo.com")) {
                        Log.d(TAG, "Connection failed for main frame, replacing with local chats: " + error.getDescription());
                        runOnUiThread(() -> {
                            view.loadUrl("file:///android_asset/chats_viewer.html");
                        });
                        return; // Prevent calling super, which displays the default "Webpage not available" error page
                    }
                }
            }
            super.onReceivedError(view, request, error);
        }

        @Override
        public void onReceivedError(WebView view, int errorCode, String description, String failingUrl) {
            if (failingUrl.contains("duck.ai") || failingUrl.contains("duckduckgo.com")) {
                Log.d(TAG, "Connection failed (legacy), replacing with local chats: " + description);
                runOnUiThread(() -> {
                    view.loadUrl("file:///android_asset/chats_viewer.html");
                });
                return; // Prevent calling super
            }
            super.onReceivedError(view, errorCode, description, failingUrl);
        }
    }

    private class MyWebChromeClient extends WebChromeClient {
        @Override
        public void onProgressChanged(WebView view, int newProgress) {
            super.onProgressChanged(view, newProgress);
            if (isSafeMode) return;
            if (newProgress > 5 && !hasInjectedProgressJs) {
                hasInjectedProgressJs = true;
                safeEvaluateJavascript(view, BLOB_JS);
                safeEvaluateJavascript(view, CLIPBOARD_JS);
                safeEvaluateJavascript(view, SETTINGS_INJECT_JS);
                safeEvaluateJavascript(view, SWIPE_SCROLL_JS);
                SharedPreferences prefs = view.getContext().getSharedPreferences("duck_assist_prefs", MODE_PRIVATE);
                if (prefs.getBoolean("rtl_resolver", false)) {
                    safeEvaluateJavascript(view, RTL_RESOLVER_JS);
                }
            }
            if (newProgress == 100) {
                checkAndTriggerAutoFocus(view);
            }
        }

        @Override
        public boolean onConsoleMessage(android.webkit.ConsoleMessage consoleMessage) {
            Log.d(TAG, "JS Console: " + consoleMessage.message() + " (Line " + consoleMessage.lineNumber() + ")");
            return true;
        }

        @Override
        public void onPermissionRequest(final PermissionRequest request) {
            MainActivity.this.runOnUiThread(() -> {
                for (String resource : request.getResources()) {
                    if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(resource)) {
                        request.grant(new String[] { resource });
                        return;
                    }
                }
                request.deny();
            });
        }

        public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> filePathCallback,
                WebChromeClient.FileChooserParams fileChooserParams) {
            if (pendingSharedFileUris != null && !pendingSharedFileUris.isEmpty()) {
                filePathCallback.onReceiveValue(pendingSharedFileUris.toArray(new Uri[0]));
                pendingSharedFileUris = null;
                pendingSharedFileUri = null;
                return true;
            }
            if (pendingSharedFileUri != null) {
                filePathCallback.onReceiveValue(new Uri[] { pendingSharedFileUri });
                pendingSharedFileUri = null;
                return true;
            }
            if (mUploadMessage != null) {
                mUploadMessage.onReceiveValue(null);
            }
            mUploadMessage = filePathCallback;

            AlertDialog.Builder builder = new AlertDialog.Builder(MainActivity.this);
            builder.setTitle("Seleccionar opción");
            builder.setItems(new CharSequence[]{"Cámara", "Administrador de archivos"}, new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface dialog, int which) {
                    if (which == 0) {
                        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                            requestPermissions(new String[]{Manifest.permission.CAMERA}, CAMERA_PERMISSION_REQUEST_CODE);
                        } else {
                            openCamera();
                        }
                    } else {
                        openFileManager();
                    }
                }
            });
            builder.setOnCancelListener(new DialogInterface.OnCancelListener() {
                @Override
                public void onCancel(DialogInterface dialog) {
                    if (mUploadMessage != null) {
                        mUploadMessage.onReceiveValue(null);
                        mUploadMessage = null;
                    }
                }
            });
            builder.show();
            return true;
        }
    }

    private void openCamera() {
        try {
            File photoFile = new File(getExternalCacheDir(), "camera_photo_" + System.currentTimeMillis() + ".jpg");
            cameraImageUri = FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", photoFile);
            Intent intent = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
            intent.putExtra(MediaStore.EXTRA_OUTPUT, cameraImageUri);
            startActivityForResult(intent, CAMERA_REQUEST_CODE);
        } catch (Exception e) {
            Log.e(TAG, "Error opening camera", e);
            Toast.makeText(this, "No se pudo abrir la cámara", Toast.LENGTH_SHORT).show();
            if (mUploadMessage != null) {
                mUploadMessage.onReceiveValue(null);
                mUploadMessage = null;
            }
        }
    }

    private void openFileManager() {
        Intent i = new Intent(Intent.ACTION_GET_CONTENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivityForResult(Intent.createChooser(i, "File Chooser"), FILE_CHOOSER_REQUEST_CODE);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent intent) {
        super.onActivityResult(requestCode, resultCode, intent);
        if (requestCode == FILE_CHOOSER_REQUEST_CODE) {
            if (null == mUploadMessage)
                return;
            Uri[] result = null;
            if (resultCode == RESULT_OK && intent != null) {
                try {
                    result = WebChromeClient.FileChooserParams.parseResult(resultCode, intent);
                } catch (Exception ignored) {}
                if (result == null) {
                    if (intent.getClipData() != null) {
                        int count = intent.getClipData().getItemCount();
                        result = new Uri[count];
                        for (int idx = 0; idx < count; idx++) {
                            result[idx] = intent.getClipData().getItemAt(idx).getUri();
                        }
                    } else if (intent.getData() != null) {
                        result = new Uri[] { intent.getData() };
                    } else if (intent.getDataString() != null) {
                        result = new Uri[] { Uri.parse(intent.getDataString()) };
                    }
                }
            }

            if (result != null && result.length > 0 && result[0] != null) {
                SharedPreferences prefs = getSharedPreferences("duck_assist_prefs", MODE_PRIVATE);
                boolean useNewUpload = prefs.getBoolean("use_new_upload", true);
                if (useNewUpload) {
                    Uri fileUri = result[0];
                    String ext = DocConverter.getFileExtension(this, fileUri, null);
                    if ("pdf".equalsIgnoreCase(ext)) {
                        DocConverter.ProgressDialogController progress = DocConverter.showProgressDialog(this, "Checking PDF pages...", null);
                        DocConverter.getInstance(this).processNativePdf(fileUri, new DocConverter.DocumentProcessingCallback() {
                            @Override
                            public void onStatusUpdate(String status) {
                                progress.setMessage(status);
                            }

                            @Override
                            public void onTextReady(String text) {}

                            @Override
                            public void onPdfReady(java.util.List<Uri> pdfUris, String originalName) {
                                progress.dismiss();
                                if (pdfUris != null && pdfUris.size() > 1) {
                                    if (mUploadMessage != null) {
                                        mUploadMessage.onReceiveValue(null);
                                        mUploadMessage = null;
                                    }
                                    pendingSharedFileUris = pdfUris;
                                    pendingSharedFileUri = pdfUris.get(0);
                                    showCustomBanner("PDF split into " + pdfUris.size() + " parts (15 pages max each)! Tap 📎 to attach");
                                } else {
                                    if (mUploadMessage != null) {
                                        mUploadMessage.onReceiveValue(new Uri[]{ fileUri });
                                        mUploadMessage = null;
                                    }
                                }
                            }

                            @Override
                            public void onError(String errorMessage) {
                                progress.dismiss();
                                if (mUploadMessage != null) {
                                    mUploadMessage.onReceiveValue(new Uri[]{ fileUri });
                                    mUploadMessage = null;
                                }
                            }
                        });
                        return;
                    }
                    if (DocConverter.isSupportedDoc(this, fileUri, null) || DocConverter.isPlainTextDoc(this, fileUri, null)) {
                        mUploadMessage.onReceiveValue(null);
                        mUploadMessage = null;
                        String filename = DocConverter.getFileName(this, fileUri);
                        DocConverter.ProgressDialogController progress = DocConverter.showProgressDialog(this, "Processing " + filename + "...", null);
                        DocConverter.getInstance(this).processDocument(fileUri, null, new DocConverter.DocumentProcessingCallback() {
                            @Override
                            public void onStatusUpdate(String status) {
                                progress.setMessage(status);
                            }

                            @Override
                            public void onTextReady(String text) {
                                progress.dismiss();
                                loadDuckChatPrompt(text);
                            }

                            @Override
                            public void onPdfReady(java.util.List<Uri> pdfUris, String originalName) {
                                progress.dismiss();
                                pendingSharedFileUris = pdfUris;
                                pendingSharedFileUri = (pdfUris != null && !pdfUris.isEmpty()) ? pdfUris.get(0) : null;
                                if (pdfUris != null && pdfUris.size() > 1) {
                                    showCustomBanner("Document split into " + pdfUris.size() + " parts (15 pages max each)! Tap 📎 to attach");
                                } else {
                                    showCustomBanner("Document converted to PDF! Tap 📎 to attach it");
                                }
                                SharedPreferences prefs = getSharedPreferences("duck_assist_prefs", MODE_PRIVATE);
                                String docSuffix = prefs.getString("shared_doc_suffix", "");
                                if (docSuffix != null && !docSuffix.trim().isEmpty()) {
                                    loadDuckChatPrompt(docSuffix);
                                }
                            }

                            @Override
                            public void onError(String errorMessage) {
                                progress.dismiss();
                                Toast.makeText(MainActivity.this, "Conversion failed: " + errorMessage, Toast.LENGTH_LONG).show();
                            }
                        });
                        return;
                    }
                }
            }

            mUploadMessage.onReceiveValue(result);
            mUploadMessage = null;
        } else if (requestCode == CAMERA_REQUEST_CODE) {
            if (null == mUploadMessage)
                return;
            Uri[] result = null;
            if (resultCode == RESULT_OK && cameraImageUri != null) {
                result = new Uri[] { cameraImageUri };
            }
            mUploadMessage.onReceiveValue(result);
            mUploadMessage = null;
        }
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            if (keyCode == KeyEvent.KEYCODE_BACK) {
                if (chatWebView.canGoBack()) {
                    chatWebView.goBack();
                } else {
                    finish();
                }
                return true;
            }
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    protected void onDestroy() {
        if (settingsDialog != null) {
            try { if (settingsDialog.isShowing()) settingsDialog.dismiss(); } catch (Throwable ignored) {}
            settingsDialog = null;
        }
        if (chatsViewerDialog != null) {
            try { if (chatsViewerDialog.isShowing()) chatsViewerDialog.dismiss(); } catch (Throwable ignored) {}
            chatsViewerDialog = null;
        }
        if (scriptsManagerDialog != null) {
            try { if (scriptsManagerDialog.isShowing()) scriptsManagerDialog.dismiss(); } catch (Throwable ignored) {}
            scriptsManagerDialog = null;
        }
        if (supportDialog != null) {
            try { if (supportDialog.isShowing()) supportDialog.dismiss(); } catch (Throwable ignored) {}
            supportDialog = null;
        }
        if (promptDialog != null) {
            try { if (promptDialog.isShowing()) promptDialog.dismiss(); } catch (Throwable ignored) {}
            promptDialog = null;
        }
        if (mUploadMessage != null) {
            try { mUploadMessage.onReceiveValue(null); } catch (Throwable ignored) {}
            mUploadMessage = null;
        }
        unregisterTtsReceiver();
        dismissTtsNotification();
        if (tts != null) {
            try {
                tts.stop();
                tts.shutdown();
            } catch (Throwable ignored) {}
            tts = null;
            isTtsInitialized = false;
        }
        if (chatWebView != null) {
            try {
                if (chatWebView.getParent() instanceof android.view.ViewGroup) {
                    ((android.view.ViewGroup) chatWebView.getParent()).removeView(chatWebView);
                }
                chatWebView.stopLoading();
                chatWebView.clearHistory();
                chatWebView.destroy();
            } catch (Throwable ignored) {}
            chatWebView = null;
        }
        super.onDestroy();
    }

    private String normalizeWebdavDirUrl(String rawUrl) {
        if (rawUrl == null) return "";
        String trimmed = rawUrl.trim();
        if (trimmed.isEmpty()) return "";
        if (!trimmed.startsWith("http://") && !trimmed.startsWith("https://")) {
            trimmed = "http://" + trimmed;
        }
        if (!trimmed.endsWith("/")) {
            trimmed += "/";
        }
        return trimmed;
    }

    private void applyBasicAuth(java.net.HttpURLConnection conn, String user, String pass) {
        if (user != null && !user.isEmpty()) {
            String auth = user + ":" + (pass != null ? pass : "");
            String encoded = Base64.encodeToString(auth.getBytes(java.nio.charset.StandardCharsets.UTF_8), Base64.NO_WRAP);
            conn.setRequestProperty("Authorization", "Basic " + encoded);
        }
    }

    private void tryCreateWebdavCollectionHttp(String dirUrl, String user, String pass) {
        try {
            java.net.URL url = new java.net.URL(dirUrl);
            if (!"http".equalsIgnoreCase(url.getProtocol())) return;
            String host = url.getHost();
            int port = url.getPort() != -1 ? url.getPort() : 80;
            String path = url.getPath();
            if (path == null || path.isEmpty()) path = "/";

            // Build incremental directory paths (skipping root)
            String[] segments = path.split("/");
            StringBuilder currentPath = new StringBuilder();
            for (String seg : segments) {
                if (seg == null || seg.isEmpty()) continue;
                currentPath.append("/").append(seg);
                String targetPath = currentPath.toString() + "/";
                try (java.net.Socket socket = new java.net.Socket()) {
                    socket.connect(new java.net.InetSocketAddress(host, port), 4000);
                    socket.setSoTimeout(4000);
                    OutputStream out = socket.getOutputStream();
                    StringBuilder req = new StringBuilder();
                    req.append("MKCOL ").append(targetPath).append(" HTTP/1.1\r\n");
                    req.append("Host: ").append(host).append(port != 80 ? (":" + port) : "").append("\r\n");
                    if (user != null && !user.isEmpty()) {
                        String auth = user + ":" + (pass != null ? pass : "");
                        String encoded = Base64.encodeToString(auth.getBytes(java.nio.charset.StandardCharsets.UTF_8), Base64.NO_WRAP);
                        req.append("Authorization: Basic ").append(encoded).append("\r\n");
                    }
                    req.append("Connection: close\r\n\r\n");
                    out.write(req.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    out.flush();
                    InputStream in = socket.getInputStream();
                    byte[] buf = new byte[256];
                    in.read(buf);
                } catch (Throwable ignored) {}
            }
        } catch (Throwable t) {
            Log.w(TAG, "WebDAV MKCOL attempt failed: " + t.getMessage());
        }
    }

    private int putWebdavFile(String fileUrl, String dirUrl, String user, String pass, byte[] data) throws Exception {
        int code = executePut(fileUrl, user, pass, data);
        if (code == 404 || code == 409) {
            tryCreateWebdavCollectionHttp(dirUrl, user, pass);
            code = executePut(fileUrl, user, pass, data);
        }
        return code;
    }

    private int executePut(String fileUrl, String user, String pass, byte[] data) throws Exception {
        java.net.URL url = new java.net.URL(fileUrl);
        java.net.HttpURLConnection conn = (java.net.HttpURLConnection) url.openConnection();
        conn.setRequestMethod("PUT");
        conn.setDoOutput(true);
        conn.setConnectTimeout(6000);
        conn.setReadTimeout(8000);
        applyBasicAuth(conn, user, pass);
        conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
        try (OutputStream os = conn.getOutputStream()) {
            os.write(data);
            os.flush();
        }
        int code = conn.getResponseCode();
        conn.disconnect();
        return code;
    }

    private String readStreamUtf8(InputStream is) {
        if (is == null) return "";
        try (java.util.Scanner s = new java.util.Scanner(is, "UTF-8").useDelimiter("\\A")) {
            return s.hasNext() ? s.next() : "";
        } catch (Throwable t) {
            return "";
        }
    }

    private org.json.JSONArray getNormalizedPresetsArray(SharedPreferences prefs) {
        String presetsJson = prefs.getString("prompt_presets", "");
        String activeId = prefs.getString("active_prompt_id", "");
        String legacySuffix = prefs.getString("ask_duck_suffix", "");
        org.json.JSONArray array = new org.json.JSONArray();
        try {
            if (presetsJson != null && !presetsJson.trim().isEmpty() && !presetsJson.equals("[]")) {
                array = new org.json.JSONArray(presetsJson);
            }
        } catch (Throwable ignored) {}
        if (array.length() == 0) {
            try {
                org.json.JSONObject defaultPreset = new org.json.JSONObject();
                defaultPreset.put("id", "preset_1");
                defaultPreset.put("title", "Principal");
                defaultPreset.put("shortcut", "/principal");
                defaultPreset.put("prompt", legacySuffix != null ? legacySuffix : "");
                defaultPreset.put("use_count", 0);
                array.put(defaultPreset);
                if (activeId == null || activeId.isEmpty()) {
                    prefs.edit()
                         .putString("prompt_presets", array.toString())
                         .putString("active_prompt_id", "preset_1")
                         .apply();
                }
            } catch (Throwable ignored) {}
        }
        return array;
    }

    private void syncWebdavAll(final boolean showFeedback) {
        SharedPreferences prefs = getSharedPreferences("duck_assist_prefs", MODE_PRIVATE);
        final String dirUrl = normalizeWebdavDirUrl(prefs.getString("webdav_url", DEFAULT_WEBDAV_URL));
        if (dirUrl.isEmpty()) return;
        final String user = prefs.getString("webdav_user", "");
        final String pass = prefs.getString("webdav_pass", "");

        WEBDAV_EXECUTOR.execute(() -> {
            boolean configOk = syncWebdavConfigBlocking(prefs, dirUrl, user, pass);
            boolean chatOk = syncWebdavChatBlocking(dirUrl, user, pass);

            if (settingsWebView != null) {
                runOnUiThread(() -> {
                    try {
                        if (settingsWebView != null) {
                            settingsWebView.evaluateJavascript("if (typeof refreshFromAndroidSettings === 'function') refreshFromAndroidSettings();", null);
                        }
                    } catch (Throwable ignored) {}
                });
            }

            if (showFeedback) {
                runOnUiThread(() -> {
                    if (configOk && chatOk) {
                        Toast.makeText(MainActivity.this, "WebDAV sincronizado correctamente", Toast.LENGTH_SHORT).show();
                    } else if (configOk || chatOk) {
                        Toast.makeText(MainActivity.this, "Sincronización WebDAV parcial", Toast.LENGTH_SHORT).show();
                    } else {
                        Toast.makeText(MainActivity.this, "No se pudo conectar al servidor WebDAV", Toast.LENGTH_SHORT).show();
                    }
                });
            }
        });
    }

    private void uploadWebdavConfigAsync() {
        SharedPreferences prefs = getSharedPreferences("duck_assist_prefs", MODE_PRIVATE);
        final String dirUrl = normalizeWebdavDirUrl(prefs.getString("webdav_url", DEFAULT_WEBDAV_URL));
        if (dirUrl.isEmpty()) return;
        final String user = prefs.getString("webdav_user", "");
        final String pass = prefs.getString("webdav_pass", "");
        WEBDAV_EXECUTOR.execute(() -> uploadWebdavConfigBlocking(prefs, dirUrl, user, pass));
    }

    private boolean syncWebdavConfigBlocking(SharedPreferences prefs, String dirUrl, String user, String pass) {
        String configUrl = dirUrl + "config.json";
        try {
            java.net.URL url = new java.net.URL(configUrl);
            java.net.HttpURLConnection conn = (java.net.HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(6000);
            conn.setReadTimeout(8000);
            applyBasicAuth(conn, user, pass);

            int code = conn.getResponseCode();
            if (code == 200) {
                String remoteJsonStr = readStreamUtf8(conn.getInputStream());
                conn.disconnect();

                if (remoteJsonStr == null || remoteJsonStr.trim().isEmpty()) {
                    return uploadWebdavConfigBlocking(prefs, dirUrl, user, pass);
                }

                org.json.JSONObject remoteObj;
                try {
                    remoteObj = new org.json.JSONObject(remoteJsonStr);
                } catch (Throwable parseErr) {
                    return uploadWebdavConfigBlocking(prefs, dirUrl, user, pass);
                }

                org.json.JSONArray remotePresetsArr = remoteObj.optJSONArray("prompt_presets");
                if (remotePresetsArr == null) {
                    String remoteStr = remoteObj.optString("prompt_presets", "");
                    if (!remoteStr.trim().isEmpty()) {
                        try {
                            remotePresetsArr = new org.json.JSONArray(remoteStr);
                        } catch (Throwable ignored) {}
                    }
                }

                if (remotePresetsArr == null || remotePresetsArr.length() == 0) {
                    return uploadWebdavConfigBlocking(prefs, dirUrl, user, pass);
                }

                long remoteUpdatedAt = remoteObj.optLong("updated_at", 0L);
                long localUpdatedAt = prefs.getLong("webdav_config_updated_at", 0L);
                boolean pendingUpload = prefs.getBoolean("webdav_config_pending_upload", false);

                if (pendingUpload && localUpdatedAt > remoteUpdatedAt) {
                    return uploadWebdavConfigBlocking(prefs, dirUrl, user, pass);
                }

                String remotePresetsStr = remotePresetsArr.toString();
                String localPresetsStr = getNormalizedPresetsArray(prefs).toString();
                String remoteActiveId = remoteObj.optString("active_prompt_id", "");
                String localActiveId = prefs.getString("active_prompt_id", "");
                String remoteSharedSuffix = remoteObj.optString("shared_doc_suffix", prefs.getString("shared_doc_suffix", ""));
                String localSharedSuffix = prefs.getString("shared_doc_suffix", "");

                if (!remotePresetsStr.equals(localPresetsStr)
                        || !remoteActiveId.equals(localActiveId)
                        || !remoteSharedSuffix.equals(localSharedSuffix)) {
                    String resolvedActiveSuffix = remoteObj.optString("ask_duck_suffix", "");
                    if (!remoteActiveId.isEmpty()) {
                        for (int i = 0; i < remotePresetsArr.length(); i++) {
                            org.json.JSONObject item = remotePresetsArr.optJSONObject(i);
                            if (item != null && remoteActiveId.equals(item.optString("id"))) {
                                resolvedActiveSuffix = item.optString("prompt", resolvedActiveSuffix);
                                break;
                            }
                        }
                    } else if (remotePresetsArr.length() > 0) {
                        org.json.JSONObject first = remotePresetsArr.optJSONObject(0);
                        if (first != null) {
                            remoteActiveId = first.optString("id", "");
                            resolvedActiveSuffix = first.optString("prompt", "");
                        }
                    }

                    prefs.edit()
                         .putString("prompt_presets", remotePresetsStr)
                         .putString("active_prompt_id", remoteActiveId)
                         .putString("ask_duck_suffix", resolvedActiveSuffix)
                         .putString("shared_doc_suffix", remoteSharedSuffix)
                         .putLong("webdav_config_updated_at", remoteUpdatedAt > 0 ? remoteUpdatedAt : System.currentTimeMillis())
                         .putBoolean("webdav_config_pending_upload", false)
                         .apply();
                    Log.i(TAG, "WebDAV config synced: updated local prompt presets from server.");
                }
                return true;
            } else {
                conn.disconnect();
                if (code == 404 || code == 410) {
                    return uploadWebdavConfigBlocking(prefs, dirUrl, user, pass);
                }
                Log.w(TAG, "WebDAV config GET unexpected response: " + code);
                return false;
            }
        } catch (Throwable t) {
            Log.w(TAG, "WebDAV config sync failed: " + t.getMessage());
            return false;
        }
    }

    private boolean uploadWebdavConfigBlocking(SharedPreferences prefs, String dirUrl, String user, String pass) {
        try {
            if (dirUrl == null || dirUrl.isEmpty()) return false;
            String configUrl = dirUrl + "config.json";
            org.json.JSONArray presetsArray = getNormalizedPresetsArray(prefs);

            org.json.JSONObject obj = new org.json.JSONObject();
            obj.put("prompt_presets", presetsArray);
            obj.put("active_prompt_id", prefs.getString("active_prompt_id", ""));
            obj.put("ask_duck_suffix", prefs.getString("ask_duck_suffix", ""));
            obj.put("shared_doc_suffix", prefs.getString("shared_doc_suffix", ""));
            long updatedAt = prefs.getLong("webdav_config_updated_at", System.currentTimeMillis());
            obj.put("updated_at", updatedAt);

            byte[] data = obj.toString(2).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            int code = putWebdavFile(configUrl, dirUrl, user, pass, data);
            Log.i(TAG, "WebDAV config upload PUT response code: " + code);
            if (code >= 200 && code < 300) {
                prefs.edit()
                     .putLong("webdav_config_updated_at", updatedAt)
                     .putBoolean("webdav_config_pending_upload", false)
                     .apply();
                return true;
            }
            return false;
        } catch (Throwable t) {
            Log.w(TAG, "WebDAV config upload failed: " + t.getMessage());
            return false;
        }
    }

    private org.json.JSONObject readLocalWebdavChatObject() {
        File file = new File(getFilesDir(), WEBDAV_CHAT_HISTORY_FILE);
        if (file.exists() && file.length() > 0) {
            try (InputStream is = new java.io.FileInputStream(file)) {
                String content = readStreamUtf8(is);
                if (!content.trim().isEmpty()) {
                    org.json.JSONObject obj = new org.json.JSONObject(content);
                    if (obj.optJSONArray("history") == null) {
                        obj.put("history", new org.json.JSONArray());
                    }
                    return obj;
                }
            } catch (Throwable ignored) {}
        }
        org.json.JSONObject emptyObj = new org.json.JSONObject();
        try {
            emptyObj.put("history", new org.json.JSONArray());
        } catch (Throwable ignored) {}
        return emptyObj;
    }

    private void writeLocalWebdavChatObject(org.json.JSONObject chatObj) {
        if (chatObj == null) return;
        try {
            File file = new File(getFilesDir(), WEBDAV_CHAT_HISTORY_FILE);
            File tmp = new File(getFilesDir(), WEBDAV_CHAT_HISTORY_FILE + ".tmp");
            try (FileOutputStream fos = new FileOutputStream(tmp)) {
                fos.write(chatObj.toString(2).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                fos.flush();
            }
            if (tmp.exists()) {
                if (file.exists()) file.delete();
                tmp.renameTo(file);
            }
        } catch (Throwable t) {
            Log.w(TAG, "Error writing local WebDAV chat history: " + t.getMessage());
        }
    }

    private org.json.JSONArray extractLightweightAppChats() {
        org.json.JSONArray appChats = new org.json.JSONArray();
        try {
            String cachedJson = ChatDatabaseHelper.getInstance(MainActivity.this).getCachedChatsJson();
            if (cachedJson == null || cachedJson.length() <= 2 || cachedJson.length() > 5_000_000) {
                return appChats;
            }
            org.json.JSONObject dump = new org.json.JSONObject(cachedJson);
            org.json.JSONObject idb = dump.optJSONObject("indexedDB");
            if (idb != null) {
                java.util.Iterator<String> dbNames = idb.keys();
                while (dbNames.hasNext()) {
                    String dbName = dbNames.next();
                    org.json.JSONObject db = idb.optJSONObject(dbName);
                    if (db == null) continue;
                    java.util.Iterator<String> storeNames = db.keys();
                    while (storeNames.hasNext()) {
                        String storeName = storeNames.next();
                        if (storeName.toLowerCase().contains("image")) continue;
                        org.json.JSONArray items = db.optJSONArray(storeName);
                        if (items == null) continue;
                        for (int i = 0; i < items.length(); i++) {
                            org.json.JSONObject item = items.optJSONObject(i);
                            if (item == null) continue;
                            String id = item.optString("id", item.optString("uuid", item.optString("chatId", "")));
                            if ("__metadata__".equals(id)) continue;
                            org.json.JSONArray msgs = item.optJSONArray("messages");
                            if (msgs == null) msgs = item.optJSONArray("turns");
                            if (msgs == null || msgs.length() == 0) continue;

                            org.json.JSONArray cleanMsgs = new org.json.JSONArray();
                            for (int m = 0; m < msgs.length(); m++) {
                                org.json.JSONObject msgObj = msgs.optJSONObject(m);
                                if (msgObj == null) continue;
                                String role = msgObj.optString("role", msgObj.has("input") ? "user/assistant" : "");
                                String text = "";
                                Object contentField = msgObj.opt("content");
                                if (contentField instanceof String) {
                                    text = (String) contentField;
                                } else if (contentField instanceof org.json.JSONObject) {
                                    text = ((org.json.JSONObject) contentField).optString("text", "");
                                } else if (msgObj.has("text")) {
                                    text = msgObj.optString("text", "");
                                } else if (msgObj.has("input") || msgObj.has("output")) {
                                    String in = msgObj.optString("input", "");
                                    String out = msgObj.optString("output", "");
                                    text = (!in.isEmpty() ? ("User: " + in + "\n") : "") + out;
                                }
                                if (text != null && !text.trim().isEmpty() && text.length() <= 20000 && !text.startsWith("data:image/")) {
                                    org.json.JSONObject cleanMsg = new org.json.JSONObject();
                                    if (!role.isEmpty()) cleanMsg.put("role", role);
                                    cleanMsg.put("content", text.trim());
                                    cleanMsgs.put(cleanMsg);
                                }
                            }
                            if (cleanMsgs.length() > 0) {
                                org.json.JSONObject chatEntry = new org.json.JSONObject();
                                if (!id.isEmpty()) chatEntry.put("id", id);
                                chatEntry.put("title", item.optString("title", item.optString("name", "Chat")));
                                if (item.has("model")) chatEntry.put("model", item.optString("model", ""));
                                chatEntry.put("messages", cleanMsgs);
                                appChats.put(chatEntry);
                            }
                        }
                    }
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "Error extracting lightweight app chats for chat.json: " + t.getMessage());
        }
        return appChats;
    }

    private boolean mergeChatHistories(org.json.JSONArray baseArray, org.json.JSONArray incomingArray) {
        boolean changed = false;
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (int i = 0; i < baseArray.length(); i++) {
            org.json.JSONObject item = baseArray.optJSONObject(i);
            if (item != null) {
                seen.add(item.optLong("timestamp", 0L) + "::" + item.optString("content", ""));
            }
        }
        for (int i = 0; i < incomingArray.length(); i++) {
            org.json.JSONObject item = incomingArray.optJSONObject(i);
            if (item != null) {
                String key = item.optLong("timestamp", 0L) + "::" + item.optString("content", "");
                if (!seen.contains(key)) {
                    seen.add(key);
                    baseArray.put(item);
                    changed = true;
                }
            }
        }
        return changed;
    }

    private boolean syncWebdavChatBlocking(String dirUrl, String user, String pass) {
        String chatUrl = dirUrl + "chat.json";
        try {
            org.json.JSONObject localObj = readLocalWebdavChatObject();
            org.json.JSONArray localHistory = localObj.optJSONArray("history");
            if (localHistory == null) localHistory = new org.json.JSONArray();

            java.net.URL url = new java.net.URL(chatUrl);
            java.net.HttpURLConnection conn = (java.net.HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(6000);
            conn.setReadTimeout(8000);
            applyBasicAuth(conn, user, pass);

            int code = conn.getResponseCode();
            if (code == 200) {
                String remoteStr = readStreamUtf8(conn.getInputStream());
                conn.disconnect();

                if (remoteStr == null || remoteStr.trim().isEmpty()) {
                    return uploadNewWebdavChatBlocking(dirUrl, chatUrl, user, pass, localHistory);
                }

                org.json.JSONObject remoteObj;
                try {
                    remoteObj = new org.json.JSONObject(remoteStr);
                } catch (Throwable parseErr) {
                    return uploadNewWebdavChatBlocking(dirUrl, chatUrl, user, pass, localHistory);
                }

                org.json.JSONArray remoteHistory = remoteObj.optJSONArray("history");
                if (remoteHistory == null) remoteHistory = new org.json.JSONArray();

                boolean remoteNeedsUpload = mergeChatHistories(remoteHistory, localHistory);
                remoteObj.put("history", remoteHistory);
                remoteObj.put("last_updated", System.currentTimeMillis());

                writeLocalWebdavChatObject(remoteObj);

                if (remoteNeedsUpload) {
                    byte[] data = remoteObj.toString(2).getBytes(java.nio.charset.StandardCharsets.UTF_8);
                    int putCode = putWebdavFile(chatUrl, dirUrl, user, pass, data);
                    Log.i(TAG, "WebDAV chat.json merged & uploaded, code: " + putCode);
                    return putCode >= 200 && putCode < 300;
                }
                return true;
            } else {
                conn.disconnect();
                if (code == 404 || code == 410) {
                    return uploadNewWebdavChatBlocking(dirUrl, chatUrl, user, pass, localHistory);
                }
                Log.w(TAG, "WebDAV chat.json GET unexpected response: " + code);
                return false;
            }
        } catch (Throwable t) {
            Log.w(TAG, "WebDAV chat sync failed: " + t.getMessage());
            return false;
        }
    }

    private boolean uploadNewWebdavChatBlocking(String dirUrl, String chatUrl, String user, String pass, org.json.JSONArray localHistory) throws Exception {
        org.json.JSONObject chatObj = new org.json.JSONObject();
        chatObj.put("history", localHistory != null ? localHistory : new org.json.JSONArray());
        org.json.JSONArray appChats = extractLightweightAppChats();
        if (appChats.length() > 0) {
            chatObj.put("app_chats", appChats);
        }
        chatObj.put("last_updated", System.currentTimeMillis());
        writeLocalWebdavChatObject(chatObj);

        byte[] data = chatObj.toString(2).getBytes(java.nio.charset.StandardCharsets.UTF_8);
        int putCode = putWebdavFile(chatUrl, dirUrl, user, pass, data);
        Log.i(TAG, "WebDAV chat.json created on server, response code: " + putCode);
        return putCode >= 200 && putCode < 300;
    }

    private void appendWebdavChat(String markdownContent) {
        if (markdownContent == null || markdownContent.trim().isEmpty()) return;
        SharedPreferences prefs = getSharedPreferences("duck_assist_prefs", MODE_PRIVATE);
        final String dirUrl = normalizeWebdavDirUrl(prefs.getString("webdav_url", DEFAULT_WEBDAV_URL));
        final String user = prefs.getString("webdav_user", "");
        final String pass = prefs.getString("webdav_pass", "");
        final String content = markdownContent.trim();
        final long now = System.currentTimeMillis();
        final String dateStr = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(new Date(now));

        WEBDAV_EXECUTOR.execute(() -> {
            try {
                org.json.JSONObject entry = new org.json.JSONObject();
                entry.put("timestamp", now);
                entry.put("date", dateStr);
                entry.put("content", content);

                // Always save locally first so history is never lost if offline
                org.json.JSONObject localObj = readLocalWebdavChatObject();
                org.json.JSONArray localHistory = localObj.optJSONArray("history");
                if (localHistory == null) localHistory = new org.json.JSONArray();
                localHistory.put(entry);
                localObj.put("history", localHistory);
                localObj.put("last_updated", now);
                writeLocalWebdavChatObject(localObj);

                if (dirUrl.isEmpty()) return;
                String chatUrl = dirUrl + "chat.json";

                org.json.JSONObject chatObj = null;
                try {
                    java.net.URL url = new java.net.URL(chatUrl);
                    java.net.HttpURLConnection conn = (java.net.HttpURLConnection) url.openConnection();
                    conn.setRequestMethod("GET");
                    conn.setConnectTimeout(6000);
                    conn.setReadTimeout(8000);
                    applyBasicAuth(conn, user, pass);
                    int code = conn.getResponseCode();
                    if (code == 200) {
                        String existingContent = readStreamUtf8(conn.getInputStream());
                        if (!existingContent.trim().isEmpty()) {
                            chatObj = new org.json.JSONObject(existingContent);
                        }
                    }
                    conn.disconnect();
                } catch (Throwable ignored) {}

                if (chatObj == null) {
                    chatObj = new org.json.JSONObject();
                    org.json.JSONArray appChats = extractLightweightAppChats();
                    if (appChats.length() > 0) {
                        chatObj.put("app_chats", appChats);
                    }
                    chatObj.put("history", new org.json.JSONArray());
                }

                org.json.JSONArray historyArray = chatObj.optJSONArray("history");
                if (historyArray == null) {
                    historyArray = new org.json.JSONArray();
                    chatObj.put("history", historyArray);
                }
                mergeChatHistories(historyArray, localHistory);
                chatObj.put("last_updated", now);
                writeLocalWebdavChatObject(chatObj);

                byte[] data = chatObj.toString(2).getBytes(java.nio.charset.StandardCharsets.UTF_8);
                int putCode = putWebdavFile(chatUrl, dirUrl, user, pass, data);
                Log.i(TAG, "WebDAV chat.json upload response code: " + putCode);
            } catch (Throwable t) {
                Log.w(TAG, "WebDAV chat sync failed: " + t.getMessage());
            }
        });
    }
}
