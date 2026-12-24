// language: Kotlin, file: app/src/main/java/com/axion/snapweb/MainActivity.kt
package com.axion.snapweb

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var root: FrameLayout
    private lateinit var web: WebView
    private lateinit var prefs: android.content.SharedPreferences
    private var filePathCallback: ValueCallback<Array<Uri>>? = null
    private var redirectOnce = false
    private var armedImageUri: Uri? = null
    private var armedAt: Long = 0
    private var armedClearHandler: android.os.Handler? = null
    private var armedClearRunnable: Runnable? = null

    private val permLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { }

    private val fileChooser = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        val uris: Array<Uri>? = if (data == null) null else {
            val clip = data.clipData
            if (clip != null) Array(clip.itemCount) { clip.getItemAt(it).uri }
            else data.data?.let { arrayOf(it) }
        }
        filePathCallback?.onReceiveValue(uris)
        filePathCallback = null
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences("snapweb", MODE_PRIVATE)
        armedClearHandler = android.os.Handler(android.os.Looper.getMainLooper())

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
            WebView.setWebContentsDebuggingEnabled(true)
        }

        val perms = mutableListOf<String>()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED)
            perms += Manifest.permission.CAMERA
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
            perms += Manifest.permission.RECORD_AUDIO
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            perms += Manifest.permission.POST_NOTIFICATIONS
        if (perms.isNotEmpty()) permLauncher.launch(perms.toTypedArray())

        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }

        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        web = WebView(this).apply { setBackgroundColor(Color.BLACK) }
        root.addView(web, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
        setContentView(root)

        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            mediaPlaybackRequiresUserGesture = false
            allowFileAccess = true
            allowContentAccess = true
            setSupportZoom(false)
            builtInZoomControls = false
            displayZoomControls = false
            useWideViewPort = true
            loadWithOverviewMode = true
            cacheMode = WebSettings.LOAD_DEFAULT
            userAgentString = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) " +
                "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/135.0.0.0 Safari/537.36"
            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
        }
        web.setInitialScale(77)

        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val host = request.url.host ?: return false
                if (host.endsWith("snapchat.com")) return false
                try { startActivity(Intent(Intent.ACTION_VIEW, request.url)) } catch (_: Exception) {}
                return true
            }
            override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                super.onPageStarted(view, url, favicon)
                view.evaluateJavascript(BOOT_HOOK_JS, null)
                view.evaluateJavascript(SNAPFLAG_JS, null)
            }
            override fun onPageFinished(view: WebView, url: String) {
                super.onPageFinished(view, url)
                val path = Uri.parse(url).path ?: ""
                if (!redirectOnce && path.trimEnd('/') == "/web" && !url.contains("/web/")) {
                    redirectOnce = true
                    view.postDelayed({ view.loadUrl("https://web.snapchat.com/web/") }, 250)
                    return
                }
                view.evaluateJavascript(BOOT_HOOK_JS, null)
                view.evaluateJavascript(SNAPFLAG_JS, null)
                view.evaluateJavascript(BRIDGE_JS, null)
            }
        }

        web.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest) {
                runOnUiThread {
                    try { request.grant(request.resources) } catch (_: Exception) {}
                }
            }
            override fun onShowFileChooser(
                webView: WebView,
                filePathCallbackLocal: ValueCallback<Array<Uri>>,
                fileChooserParams: FileChooserParams
            ): Boolean {
                val armed = armedImageUri
                val fresh = armed != null && (System.currentTimeMillis() - armedAt) < 30000L
                if (armed != null && fresh) {
                    try {
                        filePathCallback?.onReceiveValue(null)
                        filePathCallback = null
                        filePathCallbackLocal.onReceiveValue(arrayOf(armed))
                        return true
                    } catch (_: Exception) {}
                }
                filePathCallback?.onReceiveValue(null)
                filePathCallback = filePathCallbackLocal
                return try {
                    fileChooser.launch(fileChooserParams.createIntent())
                    true
                } catch (e: Exception) {
                    filePathCallback = null
                    false
                }
            }
        }

        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(web, true)
        }

        web.addJavascriptInterface(object : Any() {
            @JavascriptInterface
            fun downloadBlobBase64(base64: String, mime: String, filename: String) {
                runOnUiThread {
                    try {
                        val data = android.util.Base64.decode(base64, android.util.Base64.DEFAULT)
                        val dir = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS)
                        dir.mkdirs()
                        val file = java.io.File(dir, filename)
                        file.outputStream().use { it.write(data) }
                        Toast.makeText(this@MainActivity, "Saved to Downloads/$filename", Toast.LENGTH_SHORT).show()
                    } catch (e: Exception) {
                        Toast.makeText(this@MainActivity, "Save failed: ${e.message}", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            @JavascriptInterface
            fun setArmedImage(base64: String, mime: String) {
                runOnUiThread {
                    try {
                        val data = android.util.Base64.decode(base64, android.util.Base64.DEFAULT)
                        val ext = when {
                            mime.contains("png") -> "png"
                            mime.contains("gif") -> "gif"
                            mime.contains("webp") -> "webp"
                            else -> "jpg"
                        }
                        val file = java.io.File(cacheDir, "armed_${System.currentTimeMillis()}.$ext")
                        file.outputStream().use { it.write(data) }
                        armedImageUri?.let { old -> try { java.io.File(old.path ?: "").delete() } catch (_: Exception) {} }
                        armedImageUri = Uri.fromFile(file)
                        armedAt = System.currentTimeMillis()
                        scheduleArmedClear()
                    } catch (_: Exception) {}
                }
            }
            @JavascriptInterface
            fun clearArmedImage() {
                runOnUiThread {
                    cancelArmedClear()
                    armedImageUri?.let { old -> try { java.io.File(old.path ?: "").delete() } catch (_: Exception) {} }
                    armedImageUri = null
                    armedAt = 0
                }
            }
            @JavascriptInterface
            fun saveLicense(json: String) { prefs.edit().putString("license", json).apply() }
            @JavascriptInterface
            fun loadLicense(): String = prefs.getString("license", "") ?: ""
            @JavascriptInterface
            fun clearLicense() { prefs.edit().remove("license").apply() }
            @JavascriptInterface
            fun requestBack() { runOnUiThread { handleBack() } }
            @JavascriptInterface
            fun exitApp() { runOnUiThread { finish() } }
        }, "SnapNative")

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { handleBack() }
        })

        web.loadUrl("https://web.snapchat.com/web/")
    }

    private fun scheduleArmedClear() {
        cancelArmedClear()
        val r = Runnable {
            armedImageUri?.let { old -> try { java.io.File(old.path ?: "").delete() } catch (_: Exception) {} }
            armedImageUri = null
            armedAt = 0
        }
        armedClearRunnable = r
        armedClearHandler?.postDelayed(r, 30000L)
    }

    private fun cancelArmedClear() {
        armedClearRunnable?.let { armedClearHandler?.removeCallbacks(it) }
        armedClearRunnable = null
    }

    private fun handleBack() {
        web.evaluateJavascript(
            "(function(){ if (window.__snapNav && window.__snapNav.back()) return 'handled'; return 'fallthrough'; })();"
        ) { result ->
            if (result?.contains("handled") == true) return@evaluateJavascript
            if (web.canGoBack()) web.goBack() else finish()
        }
    }

    companion object {
        private const val BOOT_HOOK_JS = """
(function () {
    try {
        if (!Function.prototype.toString.__swWrap) {
            var origToStr = Function.prototype.toString;
            var wrapped = function () {
                try {
                    if (this && (this === MediaDevices.prototype.getUserMedia || this === (navigator.mediaDevices && navigator.mediaDevices.getUserMedia) || this === (window && window.getUserMedia))) {
                        return 'function getUserMedia() { [native code] }';
                    }
                } catch (e) {}
                return origToStr.apply(this, arguments);
            };
            wrapped.__swWrap = true;
            Function.prototype.toString = wrapped;
        }
    } catch (e) {}
    function installGumHookInWin(win) {
        try {
            if (win.MediaDevices && win.MediaDevices.prototype && !win.MediaDevices.prototype.getUserMedia.__swWrap) {
                var origProto = win.MediaDevices.prototype.getUserMedia;
                var protoWrap = function (constraints) {
                    try {
                        var eng = window.__swEngine;
                        var armed = eng && eng.armed;
                        if (typeof window.__swLog === 'function') window.__swLog('gUM(proto) armed=' + armed);
                        if (armed && constraints && constraints.video) {
                            return Promise.resolve(eng.freshStream());
                        }
                    } catch (e) {}
                    return origProto.apply(this, arguments);
                };
                protoWrap.__swWrap = true;
                win.MediaDevices.prototype.getUserMedia = protoWrap;
            }
            if (win.navigator && win.navigator.mediaDevices && win.navigator.mediaDevices.getUserMedia && !win.navigator.mediaDevices.getUserMedia.__swWrap) {
                var origInst = win.navigator.mediaDevices.getUserMedia;
                var instWrap = function (constraints) {
                    try {
                        var eng = window.__swEngine;
                        var armed = eng && eng.armed;
                        if (typeof window.__swLog === 'function') window.__swLog('gUM(inst) armed=' + armed);
                        if (armed && constraints && constraints.video) {
                            return Promise.resolve(eng.freshStream());
                        }
                    } catch (e) {}
                    return origInst.apply(this, arguments);
                };
                instWrap.__swWrap = true;
                win.navigator.mediaDevices.getUserMedia = instWrap;
            }
        } catch (e) {}
        try {
            if (win.HTMLMediaElement && !win.HTMLMediaElement.prototype.play.__swWrap) {
                var origPlay = win.HTMLMediaElement.prototype.play;
                var playWrap = function () {
                    try {
                        var p = origPlay.apply(this, arguments);
                        if (p && p.catch) return p.catch(function () { return undefined; });
                        return p;
                    } catch (e) { return Promise.resolve(); }
                };
                playWrap.__swWrap = true;
                win.HTMLMediaElement.prototype.play = playWrap;
            }
        } catch (e) {}
    }
    installGumHookInWin(window);
    var checks = 0;
    var iv = setInterval(function () {
        installGumHookInWin(window);
        checks++;
        if (checks > 30) clearInterval(iv);
    }, 100);
    try {
        var mo = new MutationObserver(function (muts) {
            for (var i = 0; i < muts.length; i++) {
                for (var j = 0; j < muts[i].addedNodes.length; j++) {
                    var n = muts[i].addedNodes[j];
                    if (n && n.tagName === 'IFRAME') {
                        try {
                            var w = n.contentWindow;
                            if (w) installGumHookInWin(w);
                        } catch (e) {}
                    }
                }
            }
        });
        mo.observe(document.documentElement, { childList: true, subtree: true });
    } catch (e) {}
})();
"""
        private const val PART_1 = """
(function () {
    window.__snapWebInstalled = window.__snapWebInstalled || false;
    window.__swLogBuffer = window.__swLogBuffer || [];
    window.__swLog = function (m, lvl) {
        var line = (new Date().toLocaleTimeString().slice(0, 8)) + '  ' + (lvl || '') + ' ' + m;
        window.__swLogBuffer.push(line);
        if (window.__swLogBuffer.length > 500) window.__swLogBuffer.shift();
        var ov = document.getElementById('sw-console-text');
        if (ov) {
            ov.textContent = window.__swLogBuffer.slice(-200).join('\\n');
            ov.scrollTop = ov.scrollHeight;
        }
        var d = document.getElementById('sw-dbg');
        if (d) {
            d.textContent = window.__swLogBuffer.slice(-5).join('\\n');
        }
    };
    try {
        if (!console.log.__swCap) {
            ['log','warn','error','info'].forEach(function (lvl) {
                var orig = console[lvl].bind(console);
                var fn = function () {
                    var args = Array.prototype.slice.call(arguments).map(function (a) {
                        try { return typeof a === 'string' ? a : JSON.stringify(a); } catch (e) { return String(a); }
                    }).join(' ');
                    try { window.__swLog('[' + lvl.toUpperCase() + '] ' + args, lvl === 'error' ? '!!' : ''); } catch (e) {}
                    try { orig.apply(console, arguments); } catch (e) {}
                };
                fn.__swCap = true;
                console[lvl] = fn;
            });
        }
    } catch (e) {}
    try {
        window.addEventListener('error', function (e) {
            try { window.__swLog('[UNCAUGHT] ' + (e.message || 'err') + ' @ ' + (e.filename || '').slice(-60) + ':' + e.lineno, '!!'); } catch (ex) {}
        });
        window.addEventListener('unhandledrejection', function (e) {
            try { var r = e.reason; window.__swLog('[REJECT] ' + (r && r.message ? r.message : String(r)).slice(0, 200), '!!'); } catch (ex) {}
        });
    } catch (e) {}
    try {
        if (!document.getElementById('sw-dbg')) {
            var d = document.createElement('div'); d.id = 'sw-dbg';
            d.style.cssText = 'position:fixed;top:10px;left:10px;max-width:70vw;background:rgba(0,0,0,.82);color:#8ff;font:10px/1.35 monospace;padding:6px 8px;border-radius:8px;z-index:2147483647;pointer-events:none;white-space:pre-wrap;';
            document.documentElement.appendChild(d);
        }
    } catch (e) {}
    function forceDesktopViewport() {
        if (window.__snapViewportSet) return;
        var m = document.querySelector('meta[name="viewport"]');
        if (!m) { m = document.createElement('meta'); m.name = 'viewport'; document.head.appendChild(m); }
        m.setAttribute('content', 'width=1400, initial-scale=0.77, minimum-scale=0.77, maximum-scale=0.77, user-scalable=no');
        window.__snapViewportSet = true;
        var css = document.getElementById('snapweb-css');
        if (!css) {
            css = document.createElement('style'); css.id = 'snapweb-css';
            css.textContent = 'html,body{touch-action:manipulation!important;overscroll-behavior:none!important;-webkit-text-size-adjust:100%!important;}img,video,canvas{touch-action:pan-x pan-y!important;}input,textarea,[contenteditable="true"]{touch-action:manipulation!important;font-size:16px!important;}';
            document.head.appendChild(css);
        }
    }
    if (document.head) forceDesktopViewport();
    else document.addEventListener('DOMContentLoaded', forceDesktopViewport, { once: true });
    if (!window.__snapGesturesBound) {
        window.__snapGesturesBound = true;
        ['gesturestart','gesturechange','gestureend'].forEach(function (ev) { document.addEventListener(ev, function (e) { e.preventDefault(); }, { passive: false }); });
        document.addEventListener('dblclick', function (e) { e.preventDefault(); }, { passive: false });
        window.addEventListener('wheel', function (e) { if (e.ctrlKey) e.preventDefault(); }, { passive: false });
        window.addEventListener('keydown', function (e) { if ((e.ctrlKey || e.metaKey) && (e.key === '+' || e.key === '=' || e.key === '-' || e.key === '_' || e.key === '0')) e.preventDefault(); }, { capture: true, passive: false });
    }
    window.__swToast = window.__swToast || function (msg) {
        var t = document.getElementById('sw-toast'); if (t) t.remove();
        t = document.createElement('div'); t.id = 'sw-toast'; t.textContent = msg;
        t.style.cssText = 'position:fixed;bottom:120px;left:50%;transform:translateX(-50%);background:rgba(0,0,0,.88);color:#fff;padding:9px 15px;border-radius:9px;font-size:13px;z-index:2147483647;font-family:-apple-system,Roboto,sans-serif;pointer-events:none;';
        document.documentElement.appendChild(t); setTimeout(function () { t.remove(); }, 2500);
    };
    var toast = window.__swToast;
    window.__swLog('bridge loaded');
    var PUBLIC_KEY_B64 = 'prDgx4xTgXQc1FSr5rzD/hCz5reof6yofAYTlOfkVl0=';
    var ADMIN_PASS = 'lunaradmin99';
    function getDeviceId() {
        var id = null;
        try { id = localStorage.getItem('vip_device_id'); } catch (e) {}
        if (!id) { id = crypto.randomUUID(); try { localStorage.setItem('vip_device_id', id); } catch (e) {} }
        return id;
    }
    var DEVICE_ID = getDeviceId();
    function b64uDecode(str) { str = str.replace(/-/g, '+').replace(/_/g, '/'); while (str.length % 4) str += '='; var bin = atob(str), out = new Uint8Array(bin.length); for (var i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i); return out; }
    function b64Decode(str) { var bin = atob(str), out = new Uint8Array(bin.length); for (var i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i); return out; }

    function verifyEd25519Pure(pk, sig, msg) {
        var P = (1n << 255n) - 19n;
        var D = 37095705934669439343138083508754565189542113879843219016388785533085940283555n;
        var L = (1n << 252n) + 27742317777372353535851937790883648493n;
        var Gx = 15112221349535400772501151409588531511454012693041857206046113283949847762202n;
        var Gy = 46316835694926478169428394003475163141307993866256225615783033603165251855960n;
        var I = 19681161376707505956807079304988542015446066515923890162744021073123829784752n;
        var mod = function (a, m) { var r = a % m; return r < 0n ? r + m : r; };
        var modpow = function (b, e, m) { var r = 1n; b = mod(b, m); while (e > 0n) { if (e & 1n) r = (r * b) % m; e >>= 1n; b = (b * b) % m; } return r; };
        var modinv = function (a, m) { return modpow(a, m - 2n, m); };
        function fromBytes(b) {
            var y = 0n;
            for (var i = 31; i >= 0; i--) y = (y << 8n) | BigInt(b[i]);
            var sign = (y >> 255n) & 1n;
            y &= (1n << 255n) - 1n;
            if (y >= P) return null;
            var y2 = (y * y) % P;
            var x2 = mod((y2 - 1n) * modinv(mod(D * y2 + 1n, P), P), P);
            var x = modpow(x2, (P + 3n) / 8n, P);
            if ((x * x) % P !== x2) x = (x * I) % P;
            if ((x * x) % P !== x2) return null;
            if ((x & 1n) !== sign) x = mod(P - x, P);
            return { x: x, y: y, z: 1n, t: (x * y) % P };
        }
        function toBytes(pt) {
            var zinv = modinv(pt.z, P);
            var x = (pt.x * zinv) % P;
            var y = (pt.y * zinv) % P;
            var b = new Uint8Array(32);
            for (var i = 0; i < 32; i++) { b[i] = Number(y & 0xffn); y >>= 8n; }
            b[31] |= Number((x & 1n) << 7n);
            return b;
        }
        function add(P1, P2) {
            var A = mod((P1.y - P1.x) * (P2.y - P2.x), P);
            var B = mod((P1.y + P1.x) * (P2.y + P2.x), P);
            var C = mod(2n * D * P1.t * P2.t, P);
            var Dd = mod(2n * P1.z * P2.z, P);
            var E = mod(B - A, P);
            var F = mod(Dd - C, P);
            var G = mod(Dd + C, P);
            var H = mod(B + A, P);
            return { x: (E * F) % P, y: (G * H) % P, z: (F * G) % P, t: (E * H) % P };
        }
        function mul(pt, scalar) {
            var R = { x: 0n, y: 1n, z: 1n, t: 0n };
            var Q = pt;
            while (scalar > 0n) {
                if (scalar & 1n) R = add(R, Q);
                Q = add(Q, Q);
                scalar >>= 1n;
            }
            return R;
        }
        try {
            var sigR = sig.slice(0, 32), sigS = sig.slice(32);
            var R = fromBytes(sigR); if (!R) return false;
            var A = fromBytes(pk); if (!A) return false;
            var S = 0n;
            for (var i = 31; i >= 0; i--) S = (S << 8n) | BigInt(sigS[i]);
            if (S >= L) return false;
            var hBytes = new Uint8Array(64 + 32 + msg.length);
            hBytes.set(sigR, 0); hBytes.set(pk, 32); hBytes.set(msg, 64);
            return crypto.subtle.digest('SHA-512', hBytes).then(function (digest) {
                var hMod = 0n;
                var dv = new Uint8Array(digest);
                for (var i = 63; i >= 0; i--) hMod = (hMod << 8n) | BigInt(dv[i]);
                hMod = hMod % L;
                var baseP = { x: Gx, y: Gy, z: 1n, t: (Gx * Gy) % P };
                var SB = mul(baseP, S);
                var hA = mul(A, hMod);
                var negA = { x: mod(P - hA.x, P), y: hA.y, z: hA.z, t: mod(P - hA.t, P) };
                var Rp = add(SB, negA);
                var RpBytes = toBytes(Rp);
                var diff = 0;
                for (var i = 0; i < 32; i++) diff |= RpBytes[i] ^ sigR[i];
                return diff === 0;
            });
        } catch (e) { return false; }
    }

    async function verifyKey(keyStr) {
        if (keyStr === ADMIN_PASS) {
            var adminPayload = { d: DEVICE_ID, e: Date.now() + 10 * 365 * 86400000 };
            return { ok: true, payload: adminPayload, admin: true };
        }
        var parts = keyStr.split('.'); if (parts.length !== 2) return { ok: false, reason: 'malformed' };
        var pubKeyRaw = b64Decode(PUBLIC_KEY_B64); var rawPub = pubKeyRaw.slice(-32);
        var sig = b64uDecode(parts[1]); if (sig.length !== 64) return { ok: false, reason: 'bad_sig_length' };
        var msg = new TextEncoder().encode(parts[0]);
        var valid = false;
        if (crypto.subtle && crypto.subtle.importKey) {
            try {
                var cryptoKey = await crypto.subtle.importKey('raw', rawPub, { name: 'Ed25519' }, false, ['verify']);
                var wc = await crypto.subtle.verify('Ed25519', cryptoKey, sig, msg);
                if (wc === true) valid = true;
            } catch (e) { }
        }
        if (!valid) { try { valid = await verifyEd25519Pure(rawPub, sig, msg); } catch (e) { valid = false; } }
        if (!valid) return { ok: false, reason: 'bad_signature' };
        var payload;
        try { payload = JSON.parse(new TextDecoder().decode(b64uDecode(parts[0]))); }
        catch (e) { return { ok: false, reason: 'bad_payload' }; }
        if (payload.d !== DEVICE_ID) return { ok: false, reason: 'wrong_device' };
        if (Date.now() >= payload.e) return { ok: false, reason: 'expired' };
        return { ok: true, payload: payload };
    }

    function getLicense() { try { var s = SnapNative.loadLicense(); return s ? JSON.parse(s) : null; } catch (e) { return null; } }
    function saveLicense(payload) { try { SnapNative.saveLicense(JSON.stringify(payload)); } catch (e) {} }
    function isLicenseValid() { var lic = getLicense(); return !!lic && Date.now() < lic.e; }
    function remainingMs() { var lic = getLicense(); return lic ? Math.max(0, lic.e - Date.now()) : 0; }
    function formatRemaining(ms) { if (ms <= 0) return 'EXPIRED'; var d = Math.floor(ms / 86400000), h = Math.floor((ms % 86400000) / 3600000), m = Math.floor((ms % 3600000) / 60000); if (d > 0) return d + 'd ' + h + 'h'; if (h > 0) return h + 'h ' + m + 'm'; return m + 'm'; }

    function showKeyGate() {
        if (document.getElementById('sw-keygate')) return;
        document.documentElement.style.overflow = 'hidden';
        var gate = document.createElement('div'); gate.id = 'sw-keygate';
        gate.style.cssText = 'position:fixed;inset:0;z-index:2147483647;background:linear-gradient(160deg,#0a0614 0%,#1a0f2e 50%,#0a0614 100%);display:flex;flex-direction:column;align-items:center;justify-content:center;padding:24px;font-family:-apple-system,Roboto,sans-serif;color:#f5f3ff;overflow-y:auto;';
        gate.innerHTML = '<div style="display:flex;flex-direction:column;align-items:center;max-width:400px;width:100%;"><div style="width:72px;height:72px;border-radius:50%;background:radial-gradient(circle at 30% 30%,#f472b6,#c084fc);display:flex;align-items:center;justify-content:center;font-size:36px;box-shadow:0 0 40px -6px #c084fc;margin-bottom:18px;">⚡</div><div style="font-weight:800;font-size:20px;letter-spacing:2px;text-shadow:0 0 18px rgba(192,132,252,.7);">VIP POWER PRO</div><div style="font-size:11px;letter-spacing:1.6px;text-transform:uppercase;color:#9d94b8;margin:8px 0 26px;font-weight:600;">License Activation</div><div style="width:100%;padding:16px;background:rgba(0,0,0,.35);border-radius:14px;border:1px solid rgba(192,132,252,.35);margin-bottom:16px;box-sizing:border-box;"><div style="font-size:9px;letter-spacing:1.4px;text-transform:uppercase;color:#9d94b8;font-weight:700;margin-bottom:8px;text-align:center;">Your Device ID</div><div id="sw-device-id" style="font-family:monospace;font-size:12px;color:#b3ffe0;word-break:break-all;text-align:center;padding:8px 0;user-select:all;">' + DEVICE_ID + '</div><button id="sw-copy-id" style="width:100%;margin-top:8px;padding:10px;border:1px solid rgba(192,132,252,.5);background:rgba(192,132,252,.15);border-radius:10px;color:#f5f3ff;font-size:12px;font-weight:700;cursor:pointer;">📋 Copy Device ID</button></div><input id="sw-key-input" type="text" placeholder="Paste signed key here" autocomplete="off" spellcheck="false" style="width:100%;box-sizing:border-box;padding:14px;background:rgba(255,255,255,.05);border:1px solid rgba(192,132,252,.45);border-radius:12px;color:#f5f3ff;font-size:12px;text-align:center;outline:none;font-family:monospace;margin-bottom:10px;" /><div id="sw-key-msg" style="min-height:18px;margin-bottom:10px;font-size:12px;font-weight:600;text-align:center;"></div><button id="sw-key-btn" style="width:100%;padding:14px;border:none;border-radius:999px;background:linear-gradient(135deg,#c084fc,#f472b6);color:#fff;font-weight:800;font-size:13px;letter-spacing:1px;text-transform:uppercase;cursor:pointer;box-shadow:0 8px 24px -6px #c084fc;">Activate</button><div style="font-size:10px;color:#7a7294;margin-top:14px;text-align:center;line-height:1.5;">Key is bound to this device.<br>Generate a key with your Device ID.</div></div>';
        document.documentElement.appendChild(gate);
        var input = gate.querySelector('#sw-key-input'), msg = gate.querySelector('#sw-key-msg'), btn = gate.querySelector('#sw-key-btn');
        gate.querySelector('#sw-copy-id').addEventListener('click', function () { navigator.clipboard.writeText(DEVICE_ID).then(function () { gate.querySelector('#sw-copy-id').textContent = '✓ Copied'; setTimeout(function () { gate.querySelector('#sw-copy-id').textContent = '📋 Copy Device ID'; }, 1500); }); });
        btn.addEventListener('click', async function () {
            btn.disabled = true; msg.textContent = 'Verifying…'; msg.style.color = '#9d94b8';
            var res = await verifyKey(input.value.trim());
            if (res.ok) {
                saveLicense(res.payload);
                msg.textContent = res.admin ? '✅ Admin login — 10 years!' : '✅ Activated!'; msg.style.color = '#34d399';
                setTimeout(function () { gate.remove(); document.documentElement.style.overflow = ''; ensureFab(); }, 600);
            } else {
                var map = { malformed: 'Key format invalid', bad_signature: 'Signature invalid', wrong_device: 'Different device', expired: 'Key expired', bad_payload: 'Payload invalid' };
                msg.textContent = '❌ ' + (map[res.reason] || 'Verification failed'); msg.style.color = '#ff5c7a'; btn.disabled = false;
            }
        });
        input.addEventListener('keydown', function (e) { if (e.key === 'Enter') btn.click(); });
    }
"""
        private const val PART_2 = """
    function sanitizeFilename(name) { return String(name || 'unknown').replace(/[<>:"/\\|?*\x00-\x1f]/g, '_').replace(/\s+/g, '_').replace(/^\.+|\.+$/g, '').slice(0, 40) || 'unknown'; }
    var NAME_BLOCKLIST = /^(you|me|snapchat|snap|new chat|chat|search|web|saved in chat|team snapchat|story|view|reply|send a chat|type a message|add a caption|tap to view|open|delivered|sent|received|opened|see who viewed|see who viewed.*|screenshotted|saved|deleted|send|share|close|back|next|previous|reply to|add to|report|download|copy link|more options|options|menu|settings|profile|friends|stories|spotlight|discover|notification|notifications|conversation|messages|new message|new snap|tap to view|tap to start|follow|added|pending|accept|decline|block|mute|unmute|pin|unpin|mark as read|mark as unread|delete|forward|forwarded|photo|video|from camera roll|camera roll|emoji|sticker|gif|text|draw|edit|send|post|save|upload|tap to load|loading|loading\.\.\.|scroll for more|see more|see all|view all|today|yesterday|tomorrow|now|just now|sunday|monday|tuesday|wednesday|thursday|friday|saturday|january|february|march|april|may|june|july|august|september|october|november|december)$/i;
    var DATE_SHAPE_PATTERNS = [/^\d{4}[-/.]\d{1,2}[-/.]\d{1,2}/, /^\d{1,2}[-/.]\d{1,2}[-/.]\d{2,4}/, /^\d{1,2}\s+(jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)/i, /^(jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)\w*\s+\d{1,2}/i, /^\d{1,2}:\d{2}/, /^\d+\s*(s|m|h|d|w|mo|y)\s*(ago)?$/i];
    function looksLikeDate(t) { for (var i = 0; i < DATE_SHAPE_PATTERNS.length; i++) if (DATE_SHAPE_PATTERNS[i].test(t)) return true; return false; }
    function countLetters(t) { var m = String(t).match(/[A-Za-z]/g); return m ? m.length : 0; }
    function cleanNameCandidate(raw) {
        if (!raw) return null;
        var t = String(raw).replace(/\s*[·•|]\s*\d+\s*[smhd]\b.*$/i, '').replace(/\s+\d{1,2}:\d{2}\s*(AM|PM)?$/i, '').replace(/\s+\d+\s*(s|m|h|d|w|mo|y)\s*ago$/i, '').replace(/\s+·\s*$/i, '').replace(/^\s*from\s+/i, '').replace(/^\s*sent\s+by\s+/i, '').replace(/\s+/g, ' ').trim();
        if (!t) return null; if (t.length < 2 || t.length > 50) return null;
        if (NAME_BLOCKLIST.test(t)) return null; if (looksLikeDate(t)) return null;
        if (/^\d+$/.test(t)) return null; if (/^[\d\s:APM.,\/-]+$/.test(t)) return null;
        if (countLetters(t) < 2) return null; return t;
    }
    function getLastKnownSender() { try { return localStorage.getItem('vip_last_sender') || null; } catch (e) { return null; } }
    function setLastKnownSender(name) { if (!name || name === 'unknown') return; try { localStorage.setItem('vip_last_sender', name); } catch (e) {} }
    function scanOverlayForSender(media) {
        if (!media) return null; var overlay = media, node = media.parentElement;
        while (node && node !== document.body) { var cs = getComputedStyle(node); if (cs.position === 'fixed' || parseInt(cs.zIndex || '0', 10) > 100) { overlay = node; break; } var r = node.getBoundingClientRect(); if (r.width >= window.innerWidth * 0.7 && r.height >= window.innerHeight * 0.7) { overlay = node; break; } node = node.parentElement; }
        var imgs = overlay.querySelectorAll('img[alt]'); for (var i = 0; i < imgs.length; i++) { if (imgs[i] === media || media.contains(imgs[i]) || imgs[i].contains(media)) continue; var c = cleanNameCandidate(imgs[i].alt); if (c) return c; }
        var labels = overlay.querySelectorAll('[aria-label]'); for (var j = 0; j < labels.length; j++) { var el = labels[j]; if (el === media || media.contains(el) || el.contains(media)) continue; if (el.closest('#sw-fab') || el.closest('#sw-panel') || el.closest('#sw-keygate')) continue; var c2 = cleanNameCandidate(el.getAttribute('aria-label')); if (c2) return c2; }
        return null;
    }
    function scanBubbleForSender(media) {
        if (!media) return null; var node = media.parentElement, depth = 0;
        while (node && node !== document.body && depth < 8) { var imgs = node.querySelectorAll('img[alt]'); for (var i = 0; i < imgs.length; i++) { if (imgs[i] === media || media.contains(imgs[i]) || imgs[i].contains(media)) continue; var c = cleanNameCandidate(imgs[i].alt); if (c) return c; } node = node.parentElement; depth++; }
        return null;
    }
    function scanActiveChatRow() {
        var rows = document.querySelectorAll('[aria-current="true"], [class*="active" i], [class*="selected" i]');
        for (var i = 0; i < rows.length; i++) { if (rows[i].closest('#sw-panel') || rows[i].closest('#sw-fab')) continue; var img = rows[i].querySelector('img[alt]'); if (img) { var c = cleanNameCandidate(img.alt); if (c) return c; } var lines = (rows[i].textContent || '').trim().split('\n'); for (var j = 0; j < lines.length; j++) { var c2 = cleanNameCandidate(lines[j].trim()); if (c2) return c2; } }
        return null;
    }
    function getCurrentContactName() {
        var title = document.title || ''; var pats = [/^(.+?)\s*[\|·\-–—]\s*Snapchat/i, /Snapchat\s*[\|·\-–—]\s*(.+?)(?:\s*$|\s*[|·])/i];
        for (var i = 0; i < pats.length; i++) { var m = title.match(pats[i]); if (m && m[1]) { var c = cleanNameCandidate(m[1]); if (c) return sanitizeFilename(c); } }
        var pathMatch = location.pathname.match(/\/(?:chat|conversation)\/([^/?#]+)/); if (pathMatch && pathMatch[1]) return sanitizeFilename(decodeURIComponent(pathMatch[1]));
        return 'unknown';
    }
    function resolveSnapOwner(media) {
        var name = scanOverlayForSender(media); if (name) { setLastKnownSender(sanitizeFilename(name)); return sanitizeFilename(name); }
        name = scanBubbleForSender(media); if (name) { setLastKnownSender(sanitizeFilename(name)); return sanitizeFilename(name); }
        name = scanActiveChatRow(); if (name) { setLastKnownSender(sanitizeFilename(name)); return sanitizeFilename(name); }
        name = getCurrentContactName(); if (name && name !== 'unknown') { setLastKnownSender(name); return name; }
        var cached = getLastKnownSender(); if (cached) return cached; return 'unknown';
    }

    async function fetchBlob(src) {
        if (!src) throw new Error('no src');
        if (src.startsWith('data:') || src.startsWith('blob:')) { var r = await fetch(src); return r.blob(); }
        var r2 = await fetch(src, { credentials: 'include', mode: 'cors' });
        if (!r2.ok) throw new Error('fetch ' + r2.status);
        return r2.blob();
    }
    async function imageBlobToJpeg(blob) {
        var t = String(blob.type || '').split(';')[0].trim().toLowerCase(); if (t === 'image/jpeg') return blob;
        var url = URL.createObjectURL(blob);
        try { var img = new Image(); img.src = url; await img.decode(); var w = img.naturalWidth || 0, h = img.naturalHeight || 0; if (!w || !h) return blob; var canvas = document.createElement('canvas'); canvas.width = w; canvas.height = h; var ctx = canvas.getContext('2d'); ctx.fillStyle = '#ffffff'; ctx.fillRect(0, 0, w, h); ctx.drawImage(img, 0, 0, w, h); var jpeg = await new Promise(function (r) { canvas.toBlob(r, 'image/jpeg', 0.92); }); return jpeg && jpeg.size > 256 ? jpeg : blob; }
        catch (e) { return blob; } finally { URL.revokeObjectURL(url); }
    }
    var VIDEO_MIME_EXT = { 'video/mp4': 'mp4', 'video/webm': 'webm', 'video/quicktime': 'mov', 'video/x-matroska': 'mkv', 'video/ogg': 'ogv', 'video/3gpp': '3gp' };
    function videoExt(blob) { var t = String(blob.type || '').split(';')[0].trim().toLowerCase(); return VIDEO_MIME_EXT[t] || 'mp4'; }
    async function canonicalizeMedia(blob, hintKind) {
        if (!blob || blob.size < 256) return { blob: blob, ext: 'bin', mime: 'application/octet-stream', invalid: true };
        var t = String(blob.type || '').split(';')[0].trim().toLowerCase(); var isVideo = hintKind === 'video' || t.startsWith('video/');
        if (isVideo) return { blob: blob, ext: videoExt(blob), mime: blob.type || 'video/mp4' };
        var jpeg = await imageBlobToJpeg(blob); return { blob: jpeg, ext: 'jpg', mime: 'image/jpeg' };
    }
    function ensureCanonicalName(name, ext) { if (!name) name = 'snap'; return name.replace(/\.[A-Za-z0-9]{1,5}$/, '') + '.' + ext; }
    async function downloadWithPath(blob, subPath, hintKind) {
        var c = await canonicalizeMedia(blob, hintKind); if (c.invalid) { toast('Invalid blob'); return c; }
        var parts = subPath.split('/'); var last = parts.pop(); var fixedLast = ensureCanonicalName(last, c.ext);
        var flatName = sanitizeFilename(fixedLast);
        var reader = new FileReader();
        reader.onloadend = function () {
            var b64 = String(reader.result).split(',')[1] || '';
            try { SnapNative.downloadBlobBase64(b64, c.mime || c.blob.type || 'application/octet-stream', flatName); toast('Saved → Downloads/' + flatName); }
            catch (e) { toast('Save failed'); }
        };
        reader.readAsDataURL(c.blob);
        return c;
    }

    var SNAP_MIN_SIZE = 180;
    var BACKGROUND_URL_RE = /bitmoji\.com|\/3d\/background\/|avatar|wallpaper|background/i;
    function isBackgroundMedia(el) { var src = el.currentSrc || el.src || ''; if (!src) return false; if (BACKGROUND_URL_RE.test(src)) return true; var style = getComputedStyle(el); if (style.backgroundImage && BACKGROUND_URL_RE.test(style.backgroundImage)) return true; return false; }
    function isInViewerOverlay(el) { var node = el; while (node && node !== document.body) { var cs = getComputedStyle(node); var z = parseInt(cs.zIndex || '0', 10) || 0; if (cs.position === 'fixed' || cs.position === 'sticky') return true; if (z > 50) return true; node = node.parentElement; } return false; }
    function visibilityRatio(el) { try { var r = el.getBoundingClientRect(); if (r.width <= 0 || r.height <= 0) return 0; var pts = [[r.left + r.width*0.5, r.top + r.height*0.25],[r.left + r.width*0.5, r.top + r.height*0.5],[r.left + r.width*0.5, r.top + r.height*0.75],[r.left + r.width*0.25, r.top + r.height*0.5],[r.left + r.width*0.75, r.top + r.height*0.5]]; var hits = 0; for (var i = 0; i < pts.length; i++) { var cx = pts[i][0], cy = pts[i][1]; if (cx < 0 || cy < 0 || cx > window.innerWidth || cy > window.innerHeight) continue; var top = document.elementFromPoint(cx, cy); if (top && (top === el || el.contains(top) || top.contains(el))) hits++; } return hits / pts.length; } catch (e) { return 0; } }
    function findOpenSnapMedia() {
        try { if (!document.body) return null; var vw = window.innerWidth, vh = window.innerHeight; var all = Array.prototype.slice.call(document.querySelectorAll('video, img')); var scored = [];
            for (var i = 0; i < all.length; i++) { var el = all[i]; try { if (el.closest('#sw-fab') || el.closest('#sw-panel') || el.closest('#sw-keygate')) continue; var r = el.getBoundingClientRect(); var cs = getComputedStyle(el); if (r.width < SNAP_MIN_SIZE || r.height < SNAP_MIN_SIZE) continue; if (cs.visibility === 'hidden' || cs.display === 'none') continue; if (r.height < vh * 0.22) continue; if (isBackgroundMedia(el)) continue; var cx = r.left + r.width/2, cy = r.top + r.height/2; if (cx < 0 || cy < 0 || cx > vw || cy > vh) continue; var inOverlay = isInViewerOverlay(el); var vis = visibilityRatio(el); var score = r.width * r.height; if (el.tagName === 'VIDEO') score *= 1.4; if (inOverlay) score *= 2.2; score *= (0.3 + 0.7 * vis); var marker = ((el.getAttribute('data-testid') || '') + ' ' + (el.getAttribute('role') || '') + ' ' + (el.getAttribute('aria-label') || '') + ' ' + (typeof el.className === 'string' ? el.className : '')).toLowerCase(); if (/snap|media|viewer|fullscreen|story/.test(marker)) score *= 2.5; if (/avatar|thumbnail|profile|bitmoji|chatlist|friend/.test(marker)) score *= 0.15; var inChatScroll = (function() { var n = el.parentElement; while (n && n !== document.body) { var c = getComputedStyle(n); if ((/auto|scroll/.test(c.overflowY || c.overflow || '')) && n.querySelectorAll('[class*="message"], [class*="bubble"]').length > 2) return true; n = n.parentElement; } return false; })(); if (inChatScroll) score *= 0.1; scored.push({ el: el, score: score }); } catch (inner) {} }
            if (!scored.length) return null; scored.sort(function (a, b) { return b.score - a.score; }); return scored[0].el;
        } catch (e) { return null; }
    }
    function isSnapViewerOpen() { try { return findOpenSnapMedia() !== null; } catch (e) { return false; } }

    async function downloadOpenSnap() {
        var media = findOpenSnapMedia(); if (!media) { toast('Open a snap first'); return; }
        var owner = resolveSnapOwner(media); var ts = Date.now();
        try {
            if (media.tagName === 'VIDEO') { var src = media.currentSrc || media.src || ''; var blob = null; if (src) { try { blob = await fetchBlob(src); } catch (e) { blob = null; } } if (blob && blob.size > 256) await downloadWithPath(blob, 'snaps/' + owner + '/snap_' + owner + '_' + ts + '.mp4', 'video'); else toast('Video not ready'); }
            else { var src2 = media.currentSrc || media.src || ''; var blob2 = null; if (src2) { try { blob2 = await fetchBlob(src2); } catch (e) { blob2 = null; } } if (blob2 && blob2.size > 256) await downloadWithPath(blob2, 'snaps/' + owner + '/snap_' + owner + '_' + ts + '.jpg', 'image'); else toast('Image not ready'); }
        } catch (e) { toast('Download failed'); }
    }

    function pickFile(accept) {
        return new Promise(function (resolve) {
            var input = document.createElement('input'); input.type = 'file'; input.accept = accept;
            input.style.cssText = 'position:fixed;left:-9999px;top:-9999px;opacity:0;';
            input.dataset.vipPicker = '1';
            input.onchange = function () { var f = input.files && input.files[0] || null; input.remove(); resolve(f); };
            input.addEventListener('cancel', function () { input.remove(); resolve(null); }, { once: true });
            document.body.appendChild(input); input.click();
        });
    }
    async function decodeImage(file) { var img = new Image(); var url = URL.createObjectURL(file); img.src = url; try { await img.decode(); } catch (e) { URL.revokeObjectURL(url); throw e; } URL.revokeObjectURL(url); return img; }
    function fileToBase64(file) {
        return new Promise(function (resolve) {
            var r = new FileReader();
            r.onloadend = function () { var s = String(r.result); resolve(s.split(',')[1] || ''); };
            r.onerror = function () { resolve(''); };
            r.readAsDataURL(file);
        });
    }
"""
        private const val PART_3 = """
    var SnapEngine = {
        armed: false, mode: 'image',
        canvas: null, ctx: null, stream: null, track: null, pump: null,
        currentImg: null, videoEl: null, _sourceFile: null,

        freshStream: function () {
            if (this.stream) return this.stream;
            var c = document.createElement('canvas'); c.width = 1080; c.height = 1920;
            this.canvas = c; this.ctx = c.getContext('2d');
            this._paint();
            var stream = c.captureStream(30);
            var track = stream.getVideoTracks()[0];
            if (track) {
                var origGS = track.getSettings.bind(track);
                track.getSettings = function () { return Object.assign({}, origGS(), { width: c.width, height: c.height, frameRate: 30, facingMode: 'user', deviceId: 'default' }); };
                try { Object.defineProperty(track, 'label', { get: function () { return 'FaceTime HD Camera'; } }); } catch (e) {}
            }
            this.stream = stream; this.track = track;
            this._startPump();
            window.__swLog('freshStream created');
            return stream;
        },

        _paint: function () {
            if (!this.ctx || !this.canvas) return;
            var w = this.canvas.width, h = this.canvas.height;
            this.ctx.fillStyle = '#000'; this.ctx.fillRect(0, 0, w, h);
            if (!this.currentImg) return;
            var img = this.currentImg; var sc = Math.max(w / img.width, h / img.height);
            var dw2 = img.width * sc, dh2 = img.height * sc, dx2 = (w - dw2) / 2, dy2 = (h - dh2) / 2;
            try { this.ctx.drawImage(img, dx2, dy2, dw2, dh2); } catch (e) {}
        },

        _startPump: function () {
            if (this.pump) return;
            var self = this;
            this.pump = setInterval(function () {
                if (!self.canvas) return;
                self._paint();
                if (self.track && typeof self.track.requestFrame === 'function') { try { self.track.requestFrame(); } catch (e) {} }
            }, 33);
        },
        _stopPump: function () { if (this.pump) { clearInterval(this.pump); this.pump = null; } },

        reset: function () {
            this.armed = false; this.mode = 'image'; this._sourceFile = null;
            this._stopPump();
            if (this.stream) { try { this.stream.getTracks().forEach(function (t) { try { t.stop(); } catch (e) {} }); } catch (e) {} }
            this.stream = null; this.track = null; this.canvas = null; this.ctx = null;
            this.currentImg = null; this.videoEl = null;
        },

        armWithImage: async function (file) {
            this.reset();
            this.currentImg = await decodeImage(file);
            this._sourceFile = file;
            this.mode = 'image';
            this.armed = true;
            this.freshStream();
            window.__swLog('armed + canvas ready');
        },

        forceReplaceAllVideos: function () {
            if (!this.armed || !this.stream) return 0;
            var n = 0;
            var self = this;
            function walk(root) {
                if (!root) return;
                var vids = root.querySelectorAll ? root.querySelectorAll('video') : [];
                for (var i = 0; i < vids.length; i++) {
                    var v = vids[i];
                    try { if (v.closest && (v.closest('#sw-panel') || v.closest('#sw-fab'))) continue; } catch (e) {}
                    if (v.srcObject === self.stream) continue;
                    try {
                        v.srcObject = self.stream;
                        v.muted = true; v.playsInline = true; v.autoplay = true;
                        v.play().catch(function () {});
                        n++;
                    } catch (e) {}
                }
                var all = root.querySelectorAll ? root.querySelectorAll('*') : [];
                for (var j = 0; j < all.length; j++) {
                    var el = all[j];
                    if (el.shadowRoot) walk(el.shadowRoot);
                    if (el.tagName === 'IFRAME') {
                        try { if (el.contentDocument) walk(el.contentDocument); } catch (e) {}
                    }
                }
            }
            try { walk(document); } catch (e) {}
            return n;
        }
    };
    window.__swEngine = SnapEngine;

    function dumpAllButtons() {
        try {
            var all = Array.prototype.slice.call(document.querySelectorAll('button, [role="button"], [aria-label]'));
            var lines = [];
            for (var i = 0; i < all.length; i++) {
                var b = all[i];
                if (b.closest('#sw-panel') || b.closest('#sw-fab') || b.closest('#sw-keygate') || b.closest('#sw-console') || b.closest('#sw-diag-modal')) continue;
                var r = b.getBoundingClientRect();
                if (r.width < 5 || r.height < 5) continue;
                var rec = {
                    tag: b.tagName,
                    aria: (b.getAttribute('aria-label') || '').slice(0, 30),
                    tid: (b.getAttribute('data-testid') || '').slice(0, 30),
                    cls: (typeof b.className === 'string' ? b.className : '').slice(0, 30),
                    w: Math.round(r.width),
                    h: Math.round(r.height),
                    x: Math.round(r.left),
                    y: Math.round(r.top)
                };
                lines.push(JSON.stringify(rec));
            }
            window.__swLog('BTN-DUMP count=' + lines.length + ' lines: ' + lines.slice(0, 30).join(' | '));
        } catch (e) {}
    }

    function findCameraButton() {
        var all = Array.prototype.slice.call(document.querySelectorAll('button, [role="button"], [aria-label]'));
        for (var i = 0; i < all.length; i++) {
            var b = all[i];
            if (b.closest('#sw-panel') || b.closest('#sw-fab') || b.closest('#sw-keygate') || b.closest('#sw-console') || b.closest('#sw-diag-modal')) continue;
            var attrs = ((b.getAttribute('aria-label') || '') + ' ' + (b.getAttribute('data-testid') || '') + ' ' + (b.getAttribute('title') || '') + ' ' + (typeof b.className === 'string' ? b.className : '')).toLowerCase();
            if (/camera|capture/.test(attrs) && !/gallery|photo|image|upload|album|library/.test(attrs)) {
                var r = b.getBoundingClientRect();
                if (r.width > 0 && r.height > 0) return b;
            }
        }
        var capInp = document.querySelector('input[type="file"][capture]');
        if (capInp) {
            var r2 = capInp.getBoundingClientRect();
            if (r2.width > 0 || r2.height > 0 || true) return capInp;
        }
        var composer = document.querySelector('form, [class*="composer" i], [class*="chat-input" i], [class*="ChatInput"], [class*="chatInput" i], [class*="message-input" i], [class*="MessageInput"], textarea');
        var composerRoot = composer;
        if (composer && composer.tagName === 'TEXTAREA') {
            for (var up = 0; up < 5; up++) {
                if (composerRoot.parentElement) composerRoot = composerRoot.parentElement;
            }
        }
        if (composerRoot) {
            var cand = Array.prototype.slice.call(composerRoot.querySelectorAll('button, [role="button"], [aria-label]'));
            for (var k = 0; k < cand.length; k++) {
                var c = cand[k];
                if (c.closest('#sw-panel') || c.closest('#sw-fab')) continue;
                var rr = c.getBoundingClientRect();
                if (rr.width < 15 || rr.height < 15 || rr.width > 80 || rr.height > 80) continue;
                var sig = ((c.getAttribute('aria-label') || '') + ' ' + (c.getAttribute('data-testid') || '') + ' ' + (typeof c.className === 'string' ? c.className : '')).toLowerCase();
                if (/gallery|photo|album|upload|image|pic|search|menu|settings|close|back|cancel|send|more|emoji|sticker|gif/i.test(sig)) continue;
                return c;
            }
            var btns = Array.prototype.slice.call(composerRoot.querySelectorAll('button, [role="button"]')).filter(function (b) {
                if (b.closest('#sw-panel') || b.closest('#sw-fab')) return false;
                var r = b.getBoundingClientRect();
                return r.width > 0 && r.width < 80 && r.height > 0 && r.height < 80;
            });
            btns.sort(function (a, b) { return a.getBoundingClientRect().left - b.getBoundingClientRect().left; });
            if (btns[0]) return btns[0];
        }
        var allButtons = Array.prototype.slice.call(document.querySelectorAll('button, [role="button"]')).filter(function (b) {
            if (b.closest('#sw-panel') || b.closest('#sw-fab') || b.closest('#sw-keygate') || b.closest('#sw-console') || b.closest('#sw-diag-modal')) return false;
            var r = b.getBoundingClientRect();
            if (r.width < 15 || r.height < 15 || r.width > 80 || r.height > 80) return false;
            var sig = ((b.getAttribute('aria-label') || '') + ' ' + (b.getAttribute('data-testid') || '') + ' ' + (typeof b.className === 'string' ? b.className : '')).toLowerCase();
            if (/gallery|photo|album|upload|image|pic|search|menu|settings|close|back|cancel|send|more|emoji|sticker|gif/i.test(sig)) return false;
            return true;
        });
        allButtons.sort(function (a, b) { return a.getBoundingClientRect().left - b.getBoundingClientRect().left; });
        if (allButtons[0]) return allButtons[0];
        return null;
    }

    function activateSnapCamera() {
        var cam = findCameraButton();
        if (cam) {
            dispatchClick(cam);
            window.__swLog('camera button clicked tag=' + cam.tagName + ' aria=' + (cam.getAttribute('aria-label') || '').slice(0, 30));
            return true;
        }
        window.__swLog('no camera button found');
        return false;
    }

    function dispatchClick(el) {
        try { el.scrollIntoView({ block: 'center', behavior: 'instant' }); } catch (e) {}
        try { el.focus && el.focus(); } catch (e) {}
        var r = el.getBoundingClientRect();
        var cx = r.left + r.width / 2, cy = r.top + r.height / 2;
        var base = { bubbles: true, cancelable: true, view: window, clientX: cx, clientY: cy, button: 0 };
        try { el.dispatchEvent(new PointerEvent('pointerdown', base)); } catch (e) {}
        try { el.dispatchEvent(new MouseEvent('mousedown', base)); } catch (e) {}
        try { el.dispatchEvent(new PointerEvent('pointerup', base)); } catch (e) {}
        try { el.dispatchEvent(new MouseEvent('mouseup', base)); } catch (e) {}
        try { el.dispatchEvent(new MouseEvent('click', base)); } catch (e) {}
        try { el.click && el.click(); } catch (e) {}
    }

    function findGotItButton() {
        var found = null;
        function walk(root) {
            if (found || !root) return;
            var nodes = root.querySelectorAll ? root.querySelectorAll('button, [role="button"], div, span, a') : [];
            for (var i = 0; i < nodes.length; i++) {
                var el = nodes[i];
                try { if (el.closest && (el.closest('#sw-panel') || el.closest('#sw-fab') || el.closest('#sw-keygate'))) continue; } catch (e) {}
                var own = (el.textContent || '').trim().toLowerCase();
                if (own === 'got it' || own === 'allow' || own === 'enable' || own === 'continue') {
                    var r = el.getBoundingClientRect();
                    if (r.width > 0 && r.height > 0) { found = el; return; }
                }
            }
            var all = root.querySelectorAll ? root.querySelectorAll('*') : [];
            for (var j = 0; j < all.length; j++) {
                var e2 = all[j];
                if (e2.shadowRoot) walk(e2.shadowRoot);
            }
        }
        walk(document);
        return found;
    }

    function sweepModalButtons() {
        if (!SnapEngine.armed) return false;
        var btns = Array.prototype.slice.call(document.querySelectorAll('button, [role="button"], [aria-label]'));
        for (var i = 0; i < btns.length; i++) {
            var b = btns[i];
            if (b.closest('#sw-panel') || b.closest('#sw-fab') || b.closest('#sw-keygate') || b.closest('#sw-console') || b.closest('#sw-diag-modal')) continue;
            var own = (b.textContent || '').trim().toLowerCase();
            if (own === 'got it' || own === 'allow' || own === 'enable' || own === 'continue') continue;
            var r = b.getBoundingClientRect();
            if (r.width < 20 || r.height < 20) continue;
            if (r.width > 100 && r.height > 100) continue;
            var sig = ((b.getAttribute('aria-label') || '') + ' ' + (b.getAttribute('data-testid') || '') + ' ' + (b.getAttribute('title') || '') + ' ' + (typeof b.className === 'string' ? b.className : '')).toLowerCase();
            if (/close|back|cancel|decline|block|delete/.test(sig)) continue;
            if (/gallery|album|library|photo.?roll|camera.?roll|image|pic/i.test(sig)) {
                dispatchClick(b);
                window.__swLog('sweep gallery click: ' + sig.slice(0, 40));
                return true;
            }
        }
        return false;
    }

    var gotItIv = null;
    function startGotItWatch() {
        if (gotItIv) clearInterval(gotItIv);
        var outerTries = 0;
        gotItIv = setInterval(function () {
            outerTries++;
            if (outerTries > 25) { clearInterval(gotItIv); gotItIv = null; return; }
            var btn = findGotItButton();
            if (!btn) return;
            dispatchClick(btn);
            window.__swLog('got-it clicked t=' + outerTries);
            setTimeout(function () {
                var still = findGotItButton();
                if (still) {
                    window.__swLog('still there, retry');
                    try { still.click(); } catch (e) {}
                    setTimeout(function () {
                        var still2 = findGotItButton();
                        if (still2) {
                            try { if (still2.parentElement) still2.parentElement.click(); } catch (e) {}
                            window.__swLog('parent click');
                        } else {
                            window.__swLog('modal gone (parent click)');
                            clearInterval(gotItIv); gotItIv = null;
                        }
                    }, 400);
                } else {
                    window.__swLog('modal gone');
                    clearInterval(gotItIv); gotItIv = null;
                }
            }, 500);
        }, 400);
    }

    var sweepIv = null;
    function startModalSweep() {
        if (sweepIv) clearInterval(sweepIv);
        var tries = 0;
        sweepIv = setInterval(function () {
            tries++;
            if (tries > 40) { clearInterval(sweepIv); sweepIv = null; return; }
            if (!SnapEngine.armed) return;
            sweepModalButtons();
        }, 800);
    }

    var replaceIv = null;
    function startReplacePoll() {
        if (replaceIv) clearInterval(replaceIv);
        var tries = 0;
        replaceIv = setInterval(function () {
            tries++;
            if (tries > 300) { clearInterval(replaceIv); replaceIv = null; return; }
            if (!SnapEngine.armed || !SnapEngine.stream) return;
            var n = SnapEngine.forceReplaceAllVideos();
            if (n > 0) window.__swLog('replaced ' + n + ' video(s)');
        }, 100);
    }
"""
        private const val PART_4 = """
    var features = {};
    function gmGet(k, d) { try { var v = localStorage.getItem('vip_' + k); return v === null ? d : JSON.parse(v); } catch (e) { return d; } }
    function gmSet(k, v) { try { localStorage.setItem('vip_' + k, JSON.stringify(v)); } catch (e) {} }
    function persistFeatureState() { var state = {}; Object.keys(features).forEach(function (k) { state[k] = !!features[k].enabled; }); gmSet('features_state', JSON.stringify(state)); }

    features['autosave'] = {
        label: 'Auto-save snaps', enabled: false, _mo: null,
        async _hash(blob) { var buf = await blob.arrayBuffer(); var digest = await crypto.subtle.digest('SHA-256', buf); return Array.from(new Uint8Array(digest)).map(function (b) { return b.toString(16).padStart(2, '0'); }).join(''); },
        _seen: function () { try { return new Set(JSON.parse(gmGet('saved_hashes', '[]'))); } catch (e) { return new Set(); } },
        _persist: function (set) { gmSet('saved_hashes', JSON.stringify(Array.from(set).slice(-5000))); },
        async _save(blob) {
            if (!blob || blob.size < 1024) return; if (!blob.type.startsWith('image/') && !blob.type.startsWith('video/')) return;
            var h = await this._hash(blob); var seen = this._seen(); if (seen.has(h)) return; seen.add(h); this._persist(seen);
            var kind = blob.type.startsWith('video/') ? 'video' : 'image';
            var media = findOpenSnapMedia(); var owner = media ? resolveSnapOwner(media) : getCurrentContactName();
            var ext = kind === 'video' ? videoExt(blob) : 'jpg';
            await downloadWithPath(blob, 'snaps/' + owner + '/snap_' + owner + '_' + Date.now() + '.' + ext, kind);
        },
        enable: function () {
            var self = this;
            this._mo = new MutationObserver(function (muts) { for (var i = 0; i < muts.length; i++) for (var j = 0; j < muts[i].addedNodes.length; j++) { var n = muts[i].addedNodes[j]; if (!(n instanceof Element)) continue; var media = n.matches && n.matches('img,video') ? n : (n.querySelector && n.querySelector('img,video')); if (media && media.src) fetchBlob(media.src).then(function (b) { self._save(b); }).catch(function () {}); } });
            this._mo.observe(document.documentElement, { childList: true, subtree: true });
        },
        disable: function () { if (this._mo) this._mo.disconnect(); this._mo = null; }
    };

    features['gallery'] = {
        label: 'Gallery → snap', enabled: false, _changeH: null, _origClick: null,
        enable: function () {
            var self = this;
            this._changeH = async function (e) { if (!self.enabled) return; var input = e.target; if (!(input instanceof HTMLInputElement) || input.type !== 'file') return; var file = input.files && input.files[0]; if (!file || !file.type.startsWith('image/')) return; if (input.dataset.vipReencoded === '1') { delete input.dataset.vipReencoded; return; } e.stopImmediatePropagation(); e.preventDefault(); try { var img = await decodeImage(file); var canvas = document.createElement('canvas'); var w = img.naturalWidth || 1080, h = img.naturalHeight || 1920; canvas.width = w; canvas.height = h; var ctx = canvas.getContext('2d'); ctx.fillStyle = '#ffffff'; ctx.fillRect(0, 0, w, h); ctx.drawImage(img, 0, 0, w, h); var blob = await new Promise(function (res) { canvas.toBlob(res, 'image/jpeg', 0.92); }); var snap = new File([blob], 'snap_' + Date.now() + '.jpg', { type: 'image/jpeg', lastModified: Date.now() }); var dt = new DataTransfer(); dt.items.add(snap); input.files = dt.files; input.dataset.vipReencoded = '1'; input.dispatchEvent(new Event('input', { bubbles: true })); input.dispatchEvent(new Event('change', { bubbles: true })); } catch (err) {} };
            document.addEventListener('change', this._changeH, true);
            var origClick = HTMLInputElement.prototype.click; this._origClick = origClick;
            HTMLInputElement.prototype.click = function () { if (this.type === 'file' && self.enabled && this.accept && this.accept.includes('image') && !this.dataset.vipPicker) { var target = this; pickFile('image/*').then(async function (file) { if (!file) return; try { var img = await decodeImage(file); var canvas = document.createElement('canvas'); var w = img.naturalWidth || 1080, h = img.naturalHeight || 1920; canvas.width = w; canvas.height = h; var ctx = canvas.getContext('2d'); ctx.fillStyle = '#ffffff'; ctx.fillRect(0, 0, w, h); ctx.drawImage(img, 0, 0, w, h); var blob = await new Promise(function (res) { canvas.toBlob(res, 'image/jpeg', 0.92); }); var snap = new File([blob], 'snap_' + Date.now() + '.jpg', { type: 'image/jpeg', lastModified: Date.now() }); var dt = new DataTransfer(); dt.items.add(snap); target.files = dt.files; target.dataset.vipReencoded = '1'; target.dispatchEvent(new Event('input', { bubbles: true })); target.dispatchEvent(new Event('change', { bubbles: true })); } catch (err) {} }); return; } return origClick.apply(this, arguments); };
        },
        disable: function () { if (this._changeH) document.removeEventListener('change', this._changeH, true); if (this._origClick) HTMLInputElement.prototype.click = this._origClick; }
    };

    features['shot'] = {
        label: 'Silent screenshot', enabled: false, _orig: null,
        enable: function () {
            var BLOCK = ['blur', 'visibilitychange']; var SHOT_KEYS = function (k) { return k === 'PrintScreen' || (k && k.toLowerCase() === 's'); };
            this._orig = EventTarget.prototype.addEventListener; var orig = this._orig;
            EventTarget.prototype.addEventListener = function (type, fn, opts) { if (BLOCK.includes(type)) return; if ((type === 'keydown' || type === 'keyup') && fn) { var wrapped = function (e) { var combo = e.key === 'PrintScreen' || (e.ctrlKey && e.shiftKey && SHOT_KEYS(e.key)) || (e.metaKey && e.shiftKey && SHOT_KEYS(e.key)); if (combo) { e.stopImmediatePropagation(); return; } return fn.call(this, e); }; return orig.call(this, type, wrapped, opts); } return orig.call(this, type, fn, opts); };
        },
        disable: function () { if (this._orig) EventTarget.prototype.addEventListener = this._orig; this._orig = null; }
    };

    features['device'] = {
        label: 'Stable device ID', enabled: false, _origSet: null, _origGet: null,
        enable: function () {
            var FAKE = getDeviceId();
            var origSet = Storage.prototype.setItem, origGet = Storage.prototype.getItem;
            this._origSet = origSet; this._origGet = origGet;
            Storage.prototype.setItem = function (k, v) { if (/device|client|session|uuid|install|machine/i.test(k)) v = FAKE; return origSet.call(this, k, v); };
            Storage.prototype.getItem = function (k) { if (/device|client|session|uuid|install|machine/i.test(k)) return FAKE; return origGet.call(this, k); };
        },
        disable: function () { if (this._origSet) Storage.prototype.setItem = this._origSet; if (this._origGet) Storage.prototype.getItem = this._origGet; this._origSet = this._origGet = null; }
    };

    features['mobile'] = {
        label: 'Mobile shell', enabled: false, _css: null,
        enable: function () { this._css = document.createElement('style'); this._css.id = 'vip-mobile-css'; this._css.textContent = 'a[href*="microsoft.com"], a[href*="apps.apple.com"], a[href*="play.google.com"], [aria-label="Download Snapchat"], [aria-label="Get the app"] { display: none !important; }'; document.head.appendChild(this._css); },
        disable: function () { if (this._css) this._css.remove(); this._css = null; }
    };

    function applyTextScale(v) {
        document.documentElement.style.fontSize = (16 * v / 100) + 'px';
        try { localStorage.setItem('vip_text_scale', String(v)); } catch (e) {}
    }
    function restoreTextScale() {
        var v = 100;
        try { var saved = localStorage.getItem('vip_text_scale'); if (saved) v = parseFloat(saved) || 100; } catch (e) {}
        if (v < 70) v = 70; if (v > 300) v = 300;
        applyTextScale(v);
        return v;
    }
    var currentTextScale = restoreTextScale();

    var consoleOpen = false;
    function toggleConsoleOverlay(force) {
        var ex = document.getElementById('sw-console');
        if (consoleOpen && force !== true) { if (ex) ex.remove(); consoleOpen = false; return; }
        if (!ex) {
            var overlay = document.createElement('div'); overlay.id = 'sw-console';
            overlay.style.cssText = 'position:fixed;top:30%;left:8px;right:8px;height:40%;background:rgba(0,0,0,.9);border:1px solid rgba(0,255,255,.35);border-radius:10px;z-index:2147483647;display:flex;flex-direction:column;font-family:monospace;';
            overlay.innerHTML = '<div style="display:flex;justify-content:space-between;align-items:center;padding:6px 10px;border-bottom:1px solid rgba(0,255,255,.25);"><span style="color:#0ff;font-size:11px;font-weight:700;">CONSOLE</span><button id="sw-console-close" style="background:rgba(255,255,255,.1);border:1px solid rgba(255,255,255,.2);color:#fff;width:22px;height:22px;border-radius:50%;cursor:pointer;font-size:13px;">×</button></div><pre id="sw-console-text" style="flex:1;margin:0;padding:8px;overflow-y:auto;color:#8ff;font-size:10px;line-height:1.3;white-space:pre-wrap;word-break:break-all;"></pre>';
            document.documentElement.appendChild(overlay);
            overlay.querySelector('#sw-console-close').addEventListener('click', function () { toggleConsoleOverlay(false); });
            var txt = overlay.querySelector('#sw-console-text');
            txt.textContent = window.__swLogBuffer.slice(-200).join('\\n');
            txt.scrollTop = txt.scrollHeight;
        }
        consoleOpen = true;
    }

    function copyConsoleToClipboard() {
        var text = window.__swLogBuffer.join('\\n');
        try {
            navigator.clipboard.writeText(text).then(function () { toast('Copied ' + window.__swLogBuffer.length + ' lines'); }).catch(function () {
                try { var ta = document.createElement('textarea'); ta.value = text; document.body.appendChild(ta); ta.select(); document.execCommand('copy'); ta.remove(); toast('Copied'); } catch (e) { toast('Copy failed'); }
            });
        } catch (e) { toast('Copy failed'); }
    }

    function showDiag() {
        var diag = {
            videos: document.querySelectorAll('video').length,
            canvases: document.querySelectorAll('canvas').length,
            fileInputs: document.querySelectorAll('input[type="file"]').length,
            iframes: document.querySelectorAll('iframe').length,
            armed: !!(window.__swEngine && window.__swEngine.armed),
            streamReady: !!(window.__swEngine && window.__swEngine.stream),
            gUMWrapped: !!(navigator.mediaDevices && navigator.mediaDevices.getUserMedia && navigator.mediaDevices.getUserMedia.__swWrap),
            modalText: (document.body.innerText || '').match(/Click the camera|Take a Snap|Got it|Heads up|Camera not available/g),
            logLines: window.__swLogBuffer.length
        };
        var json = JSON.stringify(diag, null, 2);
        var old = document.getElementById('sw-diag-modal'); if (old) old.remove();
        var m = document.createElement('div'); m.id = 'sw-diag-modal';
        m.style.cssText = 'position:fixed;inset:40px 20px;background:rgba(0,0,0,.95);border:1px solid rgba(0,255,255,.5);border-radius:12px;z-index:2147483647;display:flex;flex-direction:column;font-family:monospace;color:#8ff;';
        m.innerHTML = '<div style="display:flex;justify-content:space-between;align-items:center;padding:8px 12px;border-bottom:1px solid rgba(0,255,255,.25);"><span style="font-size:12px;font-weight:700;">DIAG</span><div><button id="sw-diag-copy" style="background:rgba(0,255,255,.15);border:1px solid rgba(0,255,255,.4);color:#0ff;padding:4px 10px;border-radius:6px;cursor:pointer;font-size:11px;margin-right:6px;">COPY</button><button id="sw-diag-close" style="background:rgba(255,255,255,.1);border:1px solid rgba(255,255,255,.2);color:#fff;width:22px;height:22px;border-radius:50%;cursor:pointer;font-size:13px;">×</button></div></div><pre style="flex:1;margin:0;padding:10px;overflow-y:auto;font-size:11px;line-height:1.4;">' + json + '</pre>';
        document.documentElement.appendChild(m);
        m.querySelector('#sw-diag-close').addEventListener('click', function () { m.remove(); });
        m.querySelector('#sw-diag-copy').addEventListener('click', function () {
            try { navigator.clipboard.writeText(json).then(function () { toast('DIAG copied'); }); } catch (e) {}
        });
    }

    var panel = null, panelOpen = false;

    function ensureFab() {
        if (document.getElementById('sw-fab')) return;
        var fab = document.createElement('div'); fab.id = 'sw-fab'; fab.textContent = '⚡';
        fab.style.cssText = 'position:fixed;top:50%;right:14px;width:44px;height:44px;border-radius:50%;background:linear-gradient(135deg,#c084fc,#f472b6);color:#fff;font-size:20px;line-height:44px;text-align:center;cursor:pointer;box-shadow:0 4px 16px rgba(192,132,252,.6),0 0 0 1px rgba(255,255,255,.15) inset;z-index:2147483646;user-select:none;touch-action:none;';
        document.documentElement.appendChild(fab);
        var startX = 0, startY = 0, startLeft = 0, startTop = 0, dragging = false, moved = false;
        function onStart(e) { var pt = e.touches ? e.touches[0] : e; startX = pt.clientX; startY = pt.clientY; var r = fab.getBoundingClientRect(); startLeft = r.left; startTop = r.top; dragging = true; moved = false; e.preventDefault(); }
        function onMove(e) { if (!dragging) return; var pt = e.touches ? e.touches[0] : e; var dx = pt.clientX - startX, dy = pt.clientY - startY; if (Math.abs(dx) > 5 || Math.abs(dy) > 5) moved = true; fab.style.left = Math.max(6, Math.min(window.innerWidth - 50, startLeft + dx)) + 'px'; fab.style.top = Math.max(6, Math.min(window.innerHeight - 50, startTop + dy)) + 'px'; fab.style.right = 'auto'; e.preventDefault(); }
        function onEnd() { if (!dragging) return; dragging = false; if (!moved) togglePanel(); }
        fab.addEventListener('touchstart', onStart, { passive: false });
        fab.addEventListener('touchmove', onMove, { passive: false });
        fab.addEventListener('touchend', onEnd, { passive: true });
        fab.addEventListener('mousedown', onStart);
        document.addEventListener('mousemove', onMove);
        document.addEventListener('mouseup', onEnd);
        buildPanel();
    }

    function buildPanel() {
        if (document.getElementById('sw-panel')) return;
        panel = document.createElement('div'); panel.id = 'sw-panel';
        panel.style.cssText = 'position:fixed;top:50%;right:70px;transform:translateY(-50%) translateX(320px);width:260px;background:linear-gradient(145deg,rgba(24,20,34,.96),rgba(10,8,14,.98));border:1px solid rgba(192,132,252,.5);border-radius:20px;box-shadow:0 24px 70px -18px rgba(0,0,0,.85),0 0 36px -10px rgba(192,132,252,.5);color:#f5f3ff;font-family:-apple-system,Roboto,sans-serif;font-size:13px;z-index:2147483647;overflow:hidden;transition:transform .25s cubic-bezier(.22,1,.36,1),opacity .2s;opacity:0;pointer-events:none;';
        panel.innerHTML = [
            '<div style="display:flex;align-items:center;gap:8px;padding:12px 14px;border-bottom:1px solid rgba(192,132,252,.4);">',
            '  <div style="width:28px;height:28px;border-radius:50%;background:radial-gradient(circle at 30% 30%,#f472b6,#c084fc);display:flex;align-items:center;justify-content:center;font-size:14px;">⚡</div>',
            '  <div style="flex:1;display:flex;flex-direction:column;line-height:1.1;"><div style="font-weight:800;font-size:12px;letter-spacing:1.4px;">VIP POWER PRO</div><div id="sw-timer" style="font-size:8.5px;letter-spacing:1.2px;color:#9d94b8;font-weight:600;"></div></div>',
            '  <button id="sw-close" style="background:rgba(255,255,255,.08);border:1px solid rgba(255,255,255,.14);color:#9d94b8;width:26px;height:26px;border-radius:50%;cursor:pointer;font-size:13px;padding:0;">−</button>',
            '</div>',
            '<div style="padding:12px;max-height:520px;overflow-y:auto;">',
            '  <div style="margin-bottom:10px;padding-bottom:10px;border-bottom:1px solid rgba(192,132,252,.4);">',
            '    <div style="font-size:9px;letter-spacing:1.6px;text-transform:uppercase;color:#9d94b8;font-weight:700;margin:4px 0 6px 4px;">SNAP DOWNLOAD</div>',
            '    <button id="sw-dl" style="width:100%;padding:11px 12px;border-radius:12px;border:1px solid rgba(192,132,252,.45);background:rgba(192,132,252,.14);color:#f5f3ff;font-weight:700;font-size:12px;cursor:pointer;">⬇ Download current snap</button>',
            '  </div>',
            '  <div id="sw-rows"></div>',
            '  <div style="margin:10px 0;padding:10px 4px;border-top:1px solid rgba(192,132,252,.4);border-bottom:1px solid rgba(192,132,252,.4);">',
            '    <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:6px;">',
            '      <span style="font-size:10px;letter-spacing:1.2px;text-transform:uppercase;color:#9d94b8;font-weight:700;">TEXT SIZE</span>',
            '      <span id="sw-text-val" style="font-size:11px;color:#c084fc;font-weight:700;">100%</span>',
            '    </div>',
            '    <input id="sw-text-slider" type="range" min="70" max="300" step="5" value="100" style="width:100%;-webkit-appearance:none;appearance:none;height:6px;border-radius:999px;background:linear-gradient(90deg,#c084fc,#f472b6);outline:none;cursor:pointer;" />',
            '    <div style="display:flex;justify-content:space-between;font-size:8px;color:#7a7294;margin-top:3px;"><span>70%</span><span>300%</span></div>',
            '  </div>',
            '  <div style="display:flex;flex-direction:column;gap:8px;margin:10px 0;">',
            '    <button id="sw-img" style="width:100%;padding:12px 16px;border-radius:999px;border:none;background:linear-gradient(135deg,#c084fc,#f472b6);color:#fff;font-weight:800;font-size:13px;cursor:pointer;">🚀 Send image as Snap</button>',
            '  </div>',
            '  <div style="display:flex;gap:6px;margin:8px 0;">',
            '    <button id="sw-console-btn" style="flex:1;padding:9px;border-radius:10px;border:1px solid rgba(0,255,255,.4);background:rgba(0,255,255,.1);color:#0ff;font-weight:700;font-size:11px;cursor:pointer;">👁 CONSOLE</button>',
            '    <button id="sw-copy-btn" style="flex:1;padding:9px;border-radius:10px;border:1px solid rgba(0,255,0,.4);background:rgba(0,255,0,.1);color:#0f0;font-weight:700;font-size:11px;cursor:pointer;">📋 COPY</button>',
            '    <button id="sw-diag-btn" style="flex:1;padding:9px;border-radius:10px;border:1px solid rgba(255,200,0,.4);background:rgba(255,200,0,.1);color:#fc0;font-weight:700;font-size:11px;cursor:pointer;">🩺 DIAG</button>',
            '  </div>',
            '  <button id="sw-cancel" style="width:100%;padding:8px;border-radius:999px;border:1px solid rgba(255,255,255,.15);background:transparent;color:#9d94b8;font-weight:600;font-size:11px;cursor:pointer;">Cancel send</button>',
            '</div>'
        ].join('');
        document.documentElement.appendChild(panel);
        var style = document.createElement('style'); style.id = 'sw-panel-css';
        style.textContent = '#sw-panel .vip-row{display:flex;justify-content:space-between;align-items:center;padding:9px 14px;margin:5px 0;border-radius:999px;cursor:pointer;background:rgba(255,255,255,.035);border:1px solid transparent;transition:all .18s;}#sw-panel .vip-row:hover{background:rgba(255,255,255,.08);border-color:rgba(192,132,252,.5);}#sw-panel .vip-row.on{background:linear-gradient(90deg,rgba(192,132,252,.22),rgba(244,114,182,.1));border-color:rgba(192,132,252,.5);}#sw-panel .vip-label{font-weight:600;font-size:12px;}#sw-panel .vip-toggle{width:38px;height:20px;border-radius:999px;background:rgba(255,255,255,.1);position:relative;transition:background .22s;flex-shrink:0;}#sw-panel .vip-toggle::after{content:"";position:absolute;top:2px;left:2px;width:16px;height:16px;border-radius:50%;background:#9d94b8;transition:transform .26s cubic-bezier(.22,1,.36,1),background .22s;}#sw-panel .vip-row.on .vip-toggle{background:linear-gradient(135deg,#c084fc,#f472b6);}#sw-panel .vip-row.on .vip-toggle::after{transform:translateX(18px);background:#fff;}#sw-text-slider::-webkit-slider-thumb{-webkit-appearance:none;appearance:none;width:18px;height:18px;border-radius:50%;background:#fff;box-shadow:0 2px 6px rgba(0,0,0,.5);cursor:pointer;}#sw-text-slider::-moz-range-thumb{width:18px;height:18px;border-radius:50%;background:#fff;border:none;box-shadow:0 2px 6px rgba(0,0,0,.5);cursor:pointer;}';
        document.head.appendChild(style);

        var slider = panel.querySelector('#sw-text-slider');
        var sliderVal = panel.querySelector('#sw-text-val');
        slider.value = String(currentTextScale);
        sliderVal.textContent = currentTextScale + '%';
        slider.addEventListener('input', function () {
            var v = parseFloat(slider.value);
            currentTextScale = v;
            sliderVal.textContent = v + '%';
            applyTextScale(v);
        });

        var rows = panel.querySelector('#sw-rows');
        var persisted = {}; try { persisted = JSON.parse(gmGet('features_state', '{}')); } catch (e) {}
        Object.keys(features).forEach(function (key) {
            var feat = features[key];
            if (persisted[key] === true) { try { feat.enable(); } catch (e) {} feat.enabled = true; }
            var row = document.createElement('div'); row.className = 'vip-row' + (feat.enabled ? ' on' : '');
            row.innerHTML = '<span class="vip-label">' + feat.label + '</span><div class="vip-toggle"></div>';
            row.addEventListener('click', function () {
                if (feat.enabled) { try { feat.disable && feat.disable(); } catch (e) {} feat.enabled = false; row.classList.remove('on'); }
                else { try { feat.enable && feat.enable(); } catch (e) {} feat.enabled = true; row.classList.add('on'); }
                persistFeatureState();
            });
            rows.appendChild(row);
        });
        var timerEl = panel.querySelector('#sw-timer');
        function updateTimer() { if (!isLicenseValid()) { if (panel) panel.remove(); showKeyGate(); return; } timerEl.textContent = 'TIME LEFT · ' + formatRemaining(remainingMs()); }
        updateTimer(); setInterval(updateTimer, 30000);
        var dlBtn = panel.querySelector('#sw-dl');
        function refreshDl() { dlBtn.disabled = !isSnapViewerOpen(); dlBtn.style.opacity = dlBtn.disabled ? '.45' : '1'; }
        refreshDl(); setInterval(refreshDl, 700);
        dlBtn.addEventListener('click', downloadOpenSnap);
        panel.querySelector('#sw-close').addEventListener('click', function () { if (panelOpen) togglePanel(); });

        panel.querySelector('#sw-img').addEventListener('click', async function () {
            var file = await pickFile('image/*'); if (!file) return;
            try {
                try {
                    var b64 = await fileToBase64(file);
                    if (b64) SnapNative.setArmedImage(b64, file.type || 'image/jpeg');
                    window.__swLog('armed image in Kotlin');
                } catch (e) {}
                await SnapEngine.armWithImage(file);
                window.__swLog('armed — will click cam');
                dumpAllButtons();
                var ok = activateSnapCamera();
                if (!ok) {
                    var tries = 0;
                    var iv = setInterval(function () {
                        tries++;
                        if (activateSnapCamera() || tries >= 20) { clearInterval(iv); }
                    }, 400);
                }
                startGotItWatch();
                startModalSweep();
                startReplacePoll();
            } catch (err) { toast('Image error: ' + err.message); window.__swLog('img err: ' + err.message); }
        });

        panel.querySelector('#sw-console-btn').addEventListener('click', function () { toggleConsoleOverlay(); });
        panel.querySelector('#sw-copy-btn').addEventListener('click', copyConsoleToClipboard);
        panel.querySelector('#sw-diag-btn').addEventListener('click', showDiag);

        panel.querySelector('#sw-cancel').addEventListener('click', function () { SnapEngine.reset(); try { SnapNative.clearArmedImage(); } catch (e) {} window.__swLog('cancelled'); toast('Cancelled'); });
    }

    function togglePanel() {
        if (!panel) return;
        panelOpen = !panelOpen;
        if (panelOpen) { panel.style.transform = 'translateY(-50%) translateX(0)'; panel.style.opacity = '1'; panel.style.pointerEvents = 'auto'; }
        else { panel.style.transform = 'translateY(-50%) translateX(320px)'; panel.style.opacity = '0'; panel.style.pointerEvents = 'none'; }
    }

    if (!window.__snapWebInstalled) {
        window.__snapWebInstalled = true;
        setTimeout(function () { if (isLicenseValid()) ensureFab(); else showKeyGate(); }, 1500);
    } else {
        setTimeout(function () {
            if (isLicenseValid() && !document.getElementById('sw-fab')) ensureFab();
            else if (!isLicenseValid() && !document.getElementById('sw-keygate')) showKeyGate();
        }, 800);
    }

    window.__snapNav = {
        back: function () {
            if (document.getElementById('sw-keygate')) return true;
            if (panelOpen) { togglePanel(); return true; }
            var backBtn = document.querySelector('button[aria-label*="back" i], [data-testid*="back"], [aria-label*="Back"]');
            if (backBtn) { backBtn.click(); return true; }
            return false;
        }
    };
})();
"""
        private val SNAPFLAG_JS: String = """
(function () {
  'use strict';
  if (window.__snapFlagPatchInstalled) return;
  window.__snapFlagPatchInstalled = true;

  var CREATE_URL = 'messagingcoreservice.MessagingCoreService/CreateContentMessage';
  var UPLOAD_URL = 'snapchat.content.v2.MediaDeliveryService/getUploadLocations';
  var CANDIDATES = [2, 3, 1, 4];
  var currentIdx = 0;
  var lastCreateBody = null;
  var lastCreateUrl = null;
  var lastCreateInit = null;
  var acceptedValue = null;

  function readVarint(buf, pos) {
    var result = 0, shift = 0, b;
    while (pos < buf.length) {
      b = buf[pos++];
      result |= (b & 0x7f) << shift;
      if ((b & 0x80) === 0) return { value: result, pos: pos };
      shift += 7;
      if (shift > 35) throw new Error('varint too long');
    }
    throw new Error('varint truncated');
  }
  function writeVarint(value) {
    var out = [];
    while (value > 0x7f) { out.push((value & 0x7f) | 0x80); value >>>= 7; }
    out.push(value);
    return out;
  }
  function walkFields(buf, start, end, visit) {
    var pos = start;
    while (pos < end) {
      var tagStart = pos;
      var tv = readVarint(buf, pos); pos = tv.pos;
      var fieldNum = tv.value >>> 3, wireType = tv.value & 7;
      var valueStart = pos, valueEnd, value;
      if (wireType === 0) { var vv = readVarint(buf, pos); value = vv.value; pos = vv.pos; valueEnd = vv.pos; }
      else if (wireType === 2) { var lv = readVarint(buf, pos); valueStart = lv.pos; valueEnd = lv.pos + lv.value; pos = valueEnd; }
      else if (wireType === 1) { valueStart = pos; valueEnd = pos + 8; pos = valueEnd; }
      else if (wireType === 5) { valueStart = pos; valueEnd = pos + 4; pos = valueEnd; }
      else throw new Error('wire ' + wireType);
      if (visit({ fieldNum: fieldNum, wireType: wireType, tagStart: tagStart, valueStart: valueStart, valueEnd: valueEnd, value: value }) === false) return pos;
    }
    return pos;
  }
  function splitGrpcFrame(bytes) {
    if (bytes.length < 5) throw new Error('short');
    var len = (bytes[1] << 24) | (bytes[2] << 16) | (bytes[3] << 8) | bytes[4];
    return { flag: bytes[0], body: bytes.subarray(5, 5 + len) };
  }
  function buildGrpcFrame(flag, body) {
    var out = new Uint8Array(5 + body.length);
    out[0] = flag;
    out[1] = (body.length >>> 24) & 0xff;
    out[2] = (body.length >>> 16) & 0xff;
    out[3] = (body.length >>> 8) & 0xff;
    out[4] = body.length & 0xff;
    out.set(body, 5);
    return out;
  }
  function rewriteCreateBody(body, value) {
    var bytes = new Uint8Array(body);
    var patched = 0;
    walkFields(bytes, 0, bytes.length, function (f) {
      if (f.fieldNum === 1 && f.wireType === 2) {
        walkFields(bytes, f.valueStart, f.valueEnd, function (nf) {
          if (nf.fieldNum === 1 && nf.wireType === 0) {
            var enc = writeVarint(value);
            for (var i = 0; i < enc.length; i++) bytes[nf.valueStart + i] = enc[i];
            patched++;
          }
        });
      }
    });
    return { bytes: bytes, patched: patched };
  }
  function rewriteUploadBody(body, value) {
    var bytes = new Uint8Array(body);
    var patched = 0;
    walkFields(bytes, 0, bytes.length, function (f) {
      if ((f.fieldNum === 2 || f.fieldNum === 4 || f.fieldNum === 16) && f.wireType === 0) {
        var enc = writeVarint(value);
        for (var i = 0; i < enc.length; i++) bytes[f.valueStart + i] = enc[i];
        patched++;
      }
    });
    return { bytes: bytes, patched: patched };
  }
  function getGrpcStatus(resp, bodyText) {
    try {
      var h = resp.headers && resp.headers.get && resp.headers.get('grpc-status');
      if (h !== null && h !== undefined) return parseInt(h, 10);
    } catch (e) {}
    if (bodyText) {
      var m = bodyText.match(/grpc-status[^\d]*(\d+)/i);
      if (m) return parseInt(m[1], 10);
    }
    return null;
  }
  function readBodyText(resp) {
    try {
      return resp.clone().text();
    } catch (e) { return Promise.resolve(''); }
  }

  var origFetch = window.fetch ? window.fetch.bind(window) : null;
  if (!origFetch) return;
  window.fetch = function (input, init) {
    var url = typeof input === 'string' ? input : ((input && input.url) || '');
    var isCreate = url.indexOf(CREATE_URL) !== -1;
    var isUpload = url.indexOf(UPLOAD_URL) !== -1;
    if (!isCreate && !isUpload) return origFetch(input, init);
    if (!init || !init.body) return origFetch(input, init);

    try {
      var bodyBytes;
      if (init.body instanceof Uint8Array) bodyBytes = new Uint8Array(init.body);
      else if (init.body instanceof ArrayBuffer) bodyBytes = new Uint8Array(init.body);
      else if (typeof init.body === 'string') bodyBytes = new TextEncoder().encode(init.body);
      else return origFetch(input, init);

      if (isUpload) {
        var frameU = splitGrpcFrame(bodyBytes);
        var resU = rewriteUploadBody(frameU.body, CANDIDATES[currentIdx]);
        if (resU.patched > 0) {
          init.body = buildGrpcFrame(frameU.flag, resU.bytes).buffer;
          if (typeof window.__swLog === 'function') window.__swLog('[snapflag] upload patched ' + resU.patched + ' -> ' + CANDIDATES[currentIdx]);
        }
        return origFetch(input, init);
      }

      var frame = splitGrpcFrame(bodyBytes);
      var res = rewriteCreateBody(frame.body, CANDIDATES[currentIdx]);
      if (res.patched === 0) {
        if (typeof window.__swLog === 'function') window.__swLog('[snapflag] no field found, passthrough');
        return origFetch(input, init);
      }
      lastCreateBody = frame;
      lastCreateUrl = url;
      lastCreateInit = init;
      init.body = buildGrpcFrame(frame.flag, res.bytes).buffer;
      if (typeof window.__swLog === 'function') window.__swLog('[snapflag] create patched ' + res.patched + ' -> ' + CANDIDATES[currentIdx]);

      return origFetch(input, init).then(function (resp) {
        var status = resp.status;
        readBodyText(resp).then(function (txt) {
          var grpc = getGrpcStatus(resp, txt);
          var ok = (status >= 200 && status < 300) && (grpc === 0 || grpc === null);
          if (typeof window.__swLog === 'function') window.__swLog('[snapflag] create resp status=' + status + ' grpc=' + grpc + ' ok=' + ok);
          if (ok) {
            acceptedValue = CANDIDATES[currentIdx];
            try { localStorage.setItem('vip_snapflag_value', String(acceptedValue)); } catch (e) {}
            if (typeof window.__swLog === 'function') window.__swLog('[snapflag] ACCEPTED value=' + acceptedValue);
          } else if (currentIdx < CANDIDATES.length - 1) {
            currentIdx++;
            if (typeof window.__swLog === 'function') window.__swLog('[snapflag] rejected, trying ' + CANDIDATES[currentIdx]);
            setTimeout(function () {
              var retry = new Uint8Array(lastCreateBody.body);
              var r2 = rewriteCreateBody(retry, CANDIDATES[currentIdx]);
              var newInit = Object.assign({}, lastCreateInit, { body: buildGrpcFrame(lastCreateBody.flag, r2.bytes).buffer });
              window.fetch(lastCreateUrl, newInit);
            }, 500);
          } else {
            if (typeof window.__swLog === 'function') window.__swLog('[snapflag] all candidates failed');
          }
        });
        return resp;
      });
    } catch (e) {
      if (typeof window.__swLog === 'function') window.__swLog('[snapflag] err ' + e.message);
      return origFetch(input, init);
    }
  };
})();
"""
        private val BRIDGE_JS: String by lazy {
            buildString { append(PART_1); append(PART_2); append(PART_3); append(PART_4) }
        }
    }
}
