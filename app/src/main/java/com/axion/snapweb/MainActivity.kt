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
                // Boot-time camera hook — runs before Snap's JS bundle loads.
                view.evaluateJavascript(BOOT_HOOK_JS, null)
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
    if (window.__swBootHooked) return;
    window.__swBootHooked = true;

    // Save the REAL getUserMedia before overriding anything.
    window.__swRealGUM = null;
    try {
        if (navigator.mediaDevices && navigator.mediaDevices.getUserMedia) {
            window.__swRealGUM = navigator.mediaDevices.getUserMedia.bind(navigator.mediaDevices);
        }
    } catch (e) {}

    // Override the instance method AND the prototype method so every call
    // path Snap could take is caught, even ones cached at bundle load.
    try {
        if (navigator.mediaDevices) {
            navigator.mediaDevices.getUserMedia = function (constraints) {
                if (window.__swEngine && window.__swEngine.armed && window.__swEngine.stream) {
                    return Promise.resolve(window.__swEngine.stream);
                }
                if (window.__swEngine && window.__swEngine.armed) {
                    return window.__swEngine.getOrCreateStream(constraints);
                }
                if (window.__swRealGUM) return window.__swRealGUM(constraints);
                return Promise.reject(new Error('no gUM'));
            };
        }
    } catch (e) {}
    try {
        if (window.MediaDevices && MediaDevices.prototype) {
            MediaDevices.prototype.getUserMedia = function (constraints) {
                if (window.__swEngine && window.__swEngine.armed && window.__swEngine.stream) {
                    return Promise.resolve(window.__swEngine.stream);
                }
                if (window.__swEngine && window.__swEngine.armed) {
                    return window.__swEngine.getOrCreateStream(constraints);
                }
                if (window.__swRealGUM) return window.__swRealGUM(constraints);
                return Promise.reject(new Error('no gUM'));
            };
        }
    } catch (e) {}

    // Permissions query — always granted for camera / microphone.
    try {
        if (navigator.permissions && navigator.permissions.query) {
            var origPermQuery = navigator.permissions.query.bind(navigator.permissions);
            navigator.permissions.query = function (desc) {
                if (desc && (desc.name === 'camera' || desc.name === 'microphone')) {
                    return Promise.resolve({ state: 'granted', onchange: null });
                }
                return origPermQuery(desc);
            };
        }
    } catch (e) {}

    // enumerateDevices — always report a camera + microphone.
    try {
        if (navigator.mediaDevices && navigator.mediaDevices.enumerateDevices) {
            var origEnum = navigator.mediaDevices.enumerateDevices.bind(navigator.mediaDevices);
            navigator.mediaDevices.enumerateDevices = async function () {
                var list = [];
                try { list = await origEnum(); } catch (e) { list = []; }
                var hasCam = false, hasMic = false;
                for (var i = 0; i < list.length; i++) {
                    if (list[i].kind === 'videoinput') hasCam = true;
                    if (list[i].kind === 'audioinput') hasMic = true;
                }
                if (!hasCam) list.push({ deviceId: 'default', kind: 'videoinput', label: 'FaceTime HD Camera', groupId: 'sw' });
                if (!hasMic) list.push({ deviceId: 'default', kind: 'audioinput', label: 'Microphone', groupId: 'sw' });
                return list;
            };
        }
    } catch (e) {}

    // play() never rejects.
    try {
        var origPlay = HTMLMediaElement.prototype.play;
        HTMLMediaElement.prototype.play = function () {
            try {
                var p = origPlay.apply(this, arguments);
                if (p && p.catch) return p.catch(function () { return undefined; });
                return p;
            } catch (e) { return Promise.resolve(); }
        };
    } catch (e) {}

    // srcObject setter override — swap our composite onto Snap's preview video.
    try {
        var desc = Object.getOwnPropertyDescriptor(HTMLMediaElement.prototype, 'srcObject');
        if (desc && desc.set) {
            var origSet = desc.set;
            Object.defineProperty(HTMLMediaElement.prototype, 'srcObject', {
                configurable: true,
                get: desc.get,
                set: function (v) {
                    if (window.__swEngine && window.__swEngine.armed && window.__swEngine.stream) {
                        try { origSet.call(this, window.__swEngine.stream); return; } catch (e) {}
                    }
                    return origSet.call(this, v);
                }
            });
        }
    } catch (e) {}
})();
"""
        private const val PART_1 = """
(function () {
    window.__snapWebInstalled = window.__snapWebInstalled || false;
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
    var swDebug = [];
    window.__swLog = function (m) {
        swDebug.push((new Date().toLocaleTimeString().slice(0, 8)) + ' ' + m);
        if (swDebug.length > 8) swDebug.shift();
        var d = document.getElementById('sw-dbg');
        if (!d) {
            d = document.createElement('div'); d.id = 'sw-dbg';
            d.style.cssText = 'position:fixed;top:10px;left:10px;max-width:70vw;background:rgba(0,0,0,.82);color:#8ff;font:10px/1.35 monospace;padding:6px 8px;border-radius:8px;z-index:2147483647;pointer-events:none;white-space:pre-wrap;';
            document.documentElement.appendChild(d);
        }
        d.textContent = swDebug.join('\n');
    };
    window.__swLog('bridge loaded');
    var PUBLIC_KEY_B64 = 'prDgx4xTgXQc1FSr5rzD/hCz5reof6yofAYTlOfkVl0=';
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
                msg.textContent = '✅ Activated!'; msg.style.color = '#34d399';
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
            input.onchange = function () { var f = input.files && input.files[0] || null; input.remove(); resolve(f); };
            input.addEventListener('cancel', function () { input.remove(); resolve(null); }, { once: true });
            document.body.appendChild(input); input.click();
        });
    }
    async function decodeImage(file) { var img = new Image(); var url = URL.createObjectURL(file); img.src = url; try { await img.decode(); } catch (e) { URL.revokeObjectURL(url); throw e; } URL.revokeObjectURL(url); return img; }

    window.__swOrigGUM = window.__swRealGUM || null;
"""
        private const val PART_3 = """
    var SnapEngine = {
        armed: false, canvas: null, ctx: null, stream: null, track: null,
        raf: null, currentImg: null, _hooked: false, _ready: null, _holder: null,
        _srcHooked: false, _sourceFile: null, _realStream: null, _realVideo: null,
        _mo: null, _swapCount: 0, _streamPromise: null,

        getOrCreateStream: async function (constraints) {
            if (this.stream) return this.stream;
            if (this._streamPromise) return await this._streamPromise;
            this._streamPromise = this.realCameraComposite(constraints || { video: true });
            try { return await this._streamPromise; } catch (e) { this._streamPromise = null; throw e; }
        },

        _installHook: function () { window.__swLog('engine ready'); },

        _trySwap: function (v) {
            if (!v || !this.stream || !this.armed) return false;
            try {
                var r = v.getBoundingClientRect();
                if (r.width < 40 || r.height < 40) return false;
                if (v.srcObject === this.stream) return true;
                v.srcObject = this.stream;
                v.muted = true; v.playsInline = true; v.autoplay = true;
                try { v.play(); } catch (e) {}
                this._swapCount++;
                window.__swLog('swapped <video> #' + this._swapCount);
                return true;
            } catch (e) { return false; }
        },

        forceSwapPreview: function () {
            if (!this.armed || !this.stream) return false;
            var vids = document.querySelectorAll('video');
            var any = false;
            for (var i = 0; i < vids.length; i++) {
                var v = vids[i];
                if (v.closest('#sw-panel') || v.closest('#sw-fab')) continue;
                if (this._trySwap(v)) any = true;
            }
            return any;
        },

        _ensureCanvas: function () {
            var holder = document.getElementById('sw-engine-holder');
            if (!holder) {
                holder = document.createElement('div'); holder.id = 'sw-engine-holder';
                holder.style.cssText = 'position:fixed;left:-2000px;top:-2000px;width:1080px;height:1920px;pointer-events:none;';
                document.documentElement.appendChild(holder);
            }
            this._holder = holder;
            var c = document.getElementById('sw-engine-canvas');
            if (!c) {
                c = document.createElement('canvas'); c.id = 'sw-engine-canvas';
                c.width = 1080; c.height = 1920;
                c.style.cssText = 'display:block;width:1080px;height:1920px;';
                holder.appendChild(c);
            }
            this.canvas = c;
            this.ctx = c.getContext('2d', { alpha: false });
            return c;
        },

        realCameraComposite: async function (constraints) {
            this._stopFrames();
            if (this._ready) { try { await this._ready; } catch (e) {} }
            var c = this._ensureCanvas();
            var realStream = null;
            try {
                if (window.__swRealGUM) {
                    var cc = { video: { facingMode: (constraints && constraints.video && constraints.video.facingMode) || 'user' }, audio: false };
                    realStream = await window.__swRealGUM(cc);
                    window.__swLog('real camera on');
                }
            } catch (e) {
                window.__swLog('real camera fail: ' + (e && e.name || 'err'));
            }
            this._realStream = realStream;
            if (realStream) {
                var rv = document.createElement('video');
                rv.srcObject = realStream; rv.muted = true; rv.playsInline = true; rv.autoplay = true;
                try { await rv.play(); } catch (e) {}
                this._realVideo = rv;
            }
            var stream = c.captureStream(0);
            var track = stream.getVideoTracks()[0];
            if (track) {
                try { track.contentHint = 'motion'; } catch (e) {}
                var origGS = track.getSettings.bind(track);
                track.getSettings = function () { return Object.assign({}, origGS(), { width: c.width, height: c.height, frameRate: 30, facingMode: 'user', deviceId: 'default' }); };
                track.getCapabilities = function () { return { width: { max: 1080 }, height: { max: 1920 }, frameRate: { max: 30 }, facingMode: ['user'] }; };
                try { Object.defineProperty(track, 'label', { get: function () { return 'FaceTime HD Camera'; } }); } catch (e) {}
            }
            this.stream = stream; this.track = track;
            this._paintComposite();
            if (track && typeof track.requestFrame === 'function') { try { track.requestFrame(); } catch (e) {} }
            var self = this;
            function tick() {
                if (!self.canvas) { self.raf = null; return; }
                self._paintComposite();
                if (self.track && typeof self.track.requestFrame === 'function') { try { self.track.requestFrame(); } catch (e) {} }
                self.raf = requestAnimationFrame(tick);
            }
            this.raf = requestAnimationFrame(tick);
            window.__swLog('stream ready');
            this.forceSwapPreview();
            return stream;
        },

        _paintComposite: function () {
            if (!this.ctx || !this.canvas) return;
            var w = this.canvas.width, h = this.canvas.height;
            this.ctx.fillStyle = '#000'; this.ctx.fillRect(0, 0, w, h);
            if (this.currentImg) {
                var img = this.currentImg; var sc = Math.max(w / img.width, h / img.height);
                var dw = img.width * sc, dh = img.height * sc, dx = (w - dw) / 2, dy = (h - dh) / 2;
                try { this.ctx.drawImage(img, dx, dy, dw, dh); } catch (e) {}
            }
            if (this._realVideo && this._realVideo.readyState >= 2) {
                try { this.ctx.globalAlpha = 0.002; this.ctx.drawImage(this._realVideo, 0, 0, 4, 4); this.ctx.globalAlpha = 1.0; } catch (e) {}
            }
        },

        _paint: function () { this._paintComposite(); },
        _stopFrames: function () { if (this.raf) { cancelAnimationFrame(this.raf); this.raf = null; } },
        reset: function () {
            this.armed = false; this._ready = null; this._stopFrames(); this._sourceFile = null; this._swapCount = 0; this._streamPromise = null;
            if (this.stream) { try { this.stream.getTracks().forEach(function (t) { try { t.stop(); } catch (e) {} }); } catch (e) {} }
            if (this._realStream) { try { this._realStream.getTracks().forEach(function (t) { try { t.stop(); } catch (e) {} }); } catch (e) {} this._realStream = null; }
            if (this._realVideo) { try { this._realVideo.pause(); } catch (e) {} this._realVideo = null; }
            var c = document.getElementById('sw-engine-canvas'); if (c && c.parentNode) c.parentNode.removeChild(c);
            this.stream = null; this.track = null; this.canvas = null; this.ctx = null; this.currentImg = null;
        },
        armWithImage: async function (file) {
            this.reset(); this.armed = true; this._installHook(); this._sourceFile = file;
            var self = this;
            this._ready = (async function () { self.currentImg = await decodeImage(file); })();
            await this._ready;
            this._ensureCanvas(); this._paintComposite();
            window.__swLog('armed with image');
        }
    };
    window.__swEngine = SnapEngine;
"""
        private const val PART_4 = """
    function findCameraCTA() {
        var nodes = document.querySelectorAll('button, [role="button"], div, span, p, a');
        var best = null;
        for (var i = 0; i < nodes.length; i++) {
            var el = nodes[i];
            if (el.closest('#sw-panel') || el.closest('#sw-fab') || el.closest('#sw-keygate')) continue;
            var own = (el.textContent || '').trim().toLowerCase();
            if (!own || own.length > 120) continue;
            if (/click the camera|take a snap|open camera|camera to send|start camera|send a snap|use camera|allow camera|got it|heads up/.test(own)) {
                var r = el.getBoundingClientRect();
                if (r.width === 0 || r.height === 0) continue;
                best = el;
            }
        }
        if (best) {
            var cur = best;
            while (cur && cur !== document.body) {
                if (cur.tagName === 'BUTTON' || cur.getAttribute('role') === 'button' || cur.onclick) return cur;
                cur = cur.parentElement;
            }
            return best;
        }
        var labels = document.querySelectorAll('[aria-label]');
        for (var j = 0; j < labels.length; j++) {
            var l = labels[j];
            if (l.closest('#sw-panel') || l.closest('#sw-fab') || l.closest('#sw-keygate')) continue;
            var a = (l.getAttribute('aria-label') || '').toLowerCase();
            if (/(camera|take a snap|send a snap|capture|got it|allow)/.test(a) && !/gallery|photo|image|upload|album|library/.test(a)) {
                var rr = l.getBoundingClientRect(); if (rr.width > 0 && rr.height > 0) return l;
            }
        }
        return null;
    }

    function findGotItButton() {
        var nodes = document.querySelectorAll('button, [role="button"], div, span, a');
        for (var i = 0; i < nodes.length; i++) {
            var el = nodes[i];
            if (el.closest('#sw-panel') || el.closest('#sw-fab') || el.closest('#sw-keygate')) continue;
            var own = (el.textContent || '').trim().toLowerCase();
            if (own === 'got it' || own === 'allow' || own === 'enable' || own === 'continue') {
                var r = el.getBoundingClientRect();
                if (r.width > 0 && r.height > 0) return el;
            }
        }
        return null;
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

    function activateSnapCamera() {
        var cam = findCameraCTA();
        if (cam) {
            dispatchClick(cam);
            window.__swLog('CTA clicked');
            setTimeout(function () { SnapEngine.forceSwapPreview(); }, 300);
            setTimeout(function () { SnapEngine.forceSwapPreview(); }, 800);
            setTimeout(function () { SnapEngine.forceSwapPreview(); }, 1500);
            var tries2 = 0;
            var iv2 = setInterval(function () {
                tries2++;
                var pb = findGotItButton();
                if (pb) { dispatchClick(pb); window.__swLog('Got it clicked'); clearInterval(iv2); }
                if (tries2 >= 15) clearInterval(iv2);
            }, 300);
            return true;
        }
        return false;
    }

    async function makeJpegFile() {
        if (!SnapEngine._sourceFile) return null;
        var img = await decodeImage(SnapEngine._sourceFile);
        var canvas = document.createElement('canvas');
        var w = img.naturalWidth || 1080, h = img.naturalHeight || 1920;
        canvas.width = w; canvas.height = h;
        var ctx = canvas.getContext('2d'); ctx.fillStyle = '#ffffff'; ctx.fillRect(0, 0, w, h); ctx.drawImage(img, 0, 0, w, h);
        var blob = await new Promise(function (res) { canvas.toBlob(res, 'image/jpeg', 0.92); });
        return new File([blob], 'snap_' + Date.now() + '.jpg', { type: 'image/jpeg', lastModified: Date.now() });
    }

    function findCameraModalGalleryInput() {
        var inputs = document.querySelectorAll('input[type="file"]');
        for (var i = 0; i < inputs.length; i++) {
            var inp = inputs[i];
            if (inp.closest('#sw-panel') || inp.closest('#sw-fab')) continue;
            var acc = (inp.accept || '').toLowerCase();
            if (acc && !acc.includes('image') && !acc.includes('*')) continue;
            var node = inp.parentElement, inModal = false;
            while (node && node !== document.body) {
                var cs = getComputedStyle(node);
                if (cs.position === 'fixed' || (parseInt(cs.zIndex || '0', 10) > 100)) { inModal = true; break; }
                node = node.parentElement;
            }
            if (inModal) return inp;
        }
        return null;
    }

    async function injectToCameraModalGallery() {
        var target = findCameraModalGalleryInput();
        if (!target) { window.__swLog('no modal gallery input'); return false; }
        var file = await makeJpegFile();
        if (!file) return false;
        try {
            var dt = new DataTransfer(); dt.items.add(file);
            target.files = dt.files;
            target.dataset.vipReencoded = '1';
            target.dispatchEvent(new Event('input', { bubbles: true }));
            target.dispatchEvent(new Event('change', { bubbles: true }));
            window.__swLog('injected into modal gallery');
            toast('Snap sent via camera modal');
            return true;
        } catch (e) { window.__swLog('modal inject fail'); return false; }
    }

    async function injectToFileInput() {
        if (!SnapEngine._sourceFile) { toast('Pick an image first'); return false; }
        if (await injectToCameraModalGallery()) return true;
        var inputs = document.querySelectorAll('input[type="file"]');
        var target = null;
        for (var i = 0; i < inputs.length; i++) {
            var inp = inputs[i];
            if (inp.closest('#sw-panel') || inp.closest('#sw-fab')) continue;
            var acc = (inp.accept || '').toLowerCase();
            if (!acc || acc.includes('image') || acc.includes('*')) { target = inp; break; }
        }
        if (!target) { toast('No Snap upload input found'); return false; }
        try {
            var file = await makeJpegFile();
            if (!file) return false;
            var dt = new DataTransfer(); dt.items.add(file);
            target.files = dt.files;
            target.dataset.vipReencoded = '1';
            target.dispatchEvent(new Event('input', { bubbles: true }));
            target.dispatchEvent(new Event('change', { bubbles: true }));
            window.__swLog('injected into chat input');
            toast('Sent via gallery path');
            return true;
        } catch (e) { toast('Inject failed'); return false; }
    }

    var swapTimer = null;
    function startSwapPoll() {
        if (swapTimer) clearInterval(swapTimer);
        var count = 0;
        swapTimer = setInterval(function () {
            if (!SnapEngine.armed) { clearInterval(swapTimer); swapTimer = null; return; }
            SnapEngine.forceSwapPreview();
            count++;
            if (count > 80) { clearInterval(swapTimer); swapTimer = null; }
        }, 200);
    }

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

    var panel = null, panelOpen = false;

    function applyTextScale(v) {
        document.documentElement.style.fontSize = (16 * v / 100) + 'px';
        try { localStorage.setItem('vip_text_scale', String(v)); } catch (e) {}
    }
    function restoreTextScale() {
        var v = 100;
        try { var saved = localStorage.getItem('vip_text_scale'); if (saved) v = parseFloat(saved) || 100; } catch (e) {}
        applyTextScale(v);
        return v;
    }
    var currentTextScale = restoreTextScale();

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
            '    <input id="sw-text-slider" type="range" min="70" max="150" step="5" value="100" style="width:100%;-webkit-appearance:none;appearance:none;height:6px;border-radius:999px;background:linear-gradient(90deg,#c084fc,#f472b6);outline:none;cursor:pointer;" />',
            '  </div>',
            '  <div style="display:flex;flex-direction:column;gap:8px;margin:10px 0;">',
            '    <button id="sw-img" style="width:100%;padding:12px 16px;border-radius:999px;border:none;background:linear-gradient(135deg,#c084fc,#f472b6);color:#fff;font-weight:800;font-size:13px;cursor:pointer;">🚀 Send image as Snap</button>',
            '    <button id="sw-fallback" style="width:100%;padding:10px 14px;border-radius:999px;border:1px solid rgba(192,132,252,.45);background:transparent;color:#c084fc;font-weight:700;font-size:12px;cursor:pointer;">📁 Send via camera modal gallery</button>',
            '  </div>',
            '  <button id="sw-cancel" style="width:100%;padding:8px;border-radius:999px;border:1px solid rgba(255,255,255,.15);background:transparent;color:#9d94b8;font-weight:600;font-size:11px;cursor:pointer;">Cancel send</button>',
            '</div>'
        ].join('');
        document.documentElement.appendChild(panel);
        var style = document.createElement('style'); style.id = 'sw-panel-css';
        style.textContent = '#sw-panel .vip-row{display:flex;justify-content:space-between;align-items:center;padding:9px 14px;margin:5px 0;border-radius:999px;cursor:pointer;background:rgba(255,255,255,.035);border:1px solid transparent;transition:all .18s;}#sw-panel .vip-row:hover{background:rgba(255,255,255,.08);border-color:rgba(192,132,252,.5);}#sw-panel .vip-row.on{background:linear-gradient(90deg,rgba(192,132,252,.22),rgba(244,114,182,.1));border-color:rgba(192,132,252,.5);}#sw-panel .vip-label{font-weight:600;font-size:12px;}#sw-panel .vip-toggle{width:38px;height:20px;border-radius:999px;background:rgba(255,255,255,.1);position:relative;transition:background .22s;flex-shrink:0;}#sw-panel .vip-toggle::after{content:"";position:absolute;top:2px;left:2px;width:16px;height:16px;border-radius:50%;background:#9d94b8;transition:transform .26s cubic-bezier(.22,1,.36,1),background .22s;}#sw-panel .vip-row.on .vip-toggle{background:linear-gradient(135deg,#c084fc,#f472b6);}#sw-panel .vip-row.on .vip-toggle::after{transform:translateX(18px);background:#fff;}#sw-text-slider::-webkit-slider-thumb{-webkit-appearance:none;appearance:none;width:18px;height:18px;border-radius:50%;background:#fff;box-shadow:0 2px 6px rgba(0,0,0,.5);cursor:pointer;}#sw-text-slider::-moz-range-thumb{width:18px;height:18px;border-radius:50%;background:#fff;border:none;box-shadow:0 2px 6px rgba(0,0,0,.5);cursor:pointer;}';
        document.head.appendChild(style);

        // Wire text slider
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
                await SnapEngine.armWithImage(file);
                startSwapPoll();
                window.__swLog('send-image tapped');
                var ok = activateSnapCamera();
                if (!ok) {
                    window.__swLog('no CTA — retrying');
                    var tries = 0;
                    var iv = setInterval(function () {
                        tries++;
                        if (activateSnapCamera() || tries >= 8) {
                            clearInterval(iv);
                            if (!findCameraCTA()) {
                                window.__swLog('no CTA after retries → inject');
                                injectToFileInput();
                            }
                        }
                    }, 400);
                }
            } catch (err) { toast('Image error: ' + err.message); window.__swLog('img err: ' + err.message); }
        });

        panel.querySelector('#sw-fallback').addEventListener('click', async function () {
            var file = await pickFile('image/*'); if (!file) return;
            SnapEngine._sourceFile = file;
            window.__swLog('fallback tapped');
            var ok = await injectToFileInput();
            if (ok) SnapEngine.reset();
        });

        panel.querySelector('#sw-cancel').addEventListener('click', function () { SnapEngine.reset(); window.__swLog('cancelled'); toast('Cancelled'); });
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
        private val BRIDGE_JS: String by lazy {
            buildString { append(PART_1); append(PART_2); append(PART_3); append(PART_4) }
        }
    }
}
