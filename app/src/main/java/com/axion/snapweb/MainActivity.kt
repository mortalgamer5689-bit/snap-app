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
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            }
        }

        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val host = request.url.host ?: return false
                if (host.endsWith("snapchat.com")) return false
                try { startActivity(Intent(Intent.ACTION_VIEW, request.url)) } catch (_: Exception) {}
                return true
            }
            override fun onPageFinished(view: WebView, url: String) {
                super.onPageFinished(view, url)
                view.evaluateJavascript("Math.max(document.documentElement.scrollWidth, document.body.scrollWidth)") { result ->
                    val contentWidth = result?.replace("\"", "")?.toFloatOrNull() ?: 1280f
                    val vw = view.width.takeIf { it > 0 }?.toFloat() ?: resources.displayMetrics.widthPixels.toFloat()
                    val scale = if (contentWidth > vw) ((vw / contentWidth) * 100f).toInt() else 100
                    try { view.setInitialScale(scale.coerceIn(35, 100)) } catch (_: Exception) {}
                }
                view.evaluateJavascript(BRIDGE_JS, null)
            }
        }

        web.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest) {
                request.grant(request.resources)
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
            fun requestBack() { runOnUiThread { handleBack() } }
            @JavascriptInterface
            fun exitApp() { runOnUiThread { finish() } }
        }, "SnapNative")

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { handleBack() }
        })

        web.loadUrl("https://web.snapchat.com/")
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
        private const val BRIDGE_JS = """
(function () {
    if (window.__snapWebInstalled) return;
    window.__snapWebInstalled = true;

    // ── Clean CSS ───────────────────────────────────────────────────────────
    var css = document.createElement('style');
    css.id = 'snapweb-css';
    css.textContent = [
        'html,body{touch-action:manipulation!important;overscroll-behavior:none!important;-webkit-text-size-adjust:100%!important;}',
        'img,video,canvas{touch-action:pan-x pan-y!important;}',
        'input,textarea,[contenteditable="true"]{touch-action:manipulation!important;font-size:16px!important;}'
    ].join('\n');
    document.head.appendChild(css);

    ['gesturestart','gesturechange','gestureend'].forEach(function (ev) {
        document.addEventListener(ev, function (e) { e.preventDefault(); }, { passive: false });
    });
    document.addEventListener('dblclick', function (e) { e.preventDefault(); }, { passive: false });

    function toast(msg) {
        var t = document.getElementById('sw-toast');
        if (t) t.remove();
        t = document.createElement('div');
        t.id = 'sw-toast';
        t.textContent = msg;
        t.style.cssText = 'position:fixed;bottom:120px;left:50%;transform:translateX(-50%);background:rgba(0,0,0,.88);color:#fff;padding:9px 15px;border-radius:9px;font-size:13px;z-index:2147483647;font-family:-apple-system,Roboto,sans-serif;pointer-events:none;';
        document.documentElement.appendChild(t);
        setTimeout(function () { t.remove(); }, 2000);
    }

    // ═══════════════════════════════════════════════════════════════════
    // LICENSE SYSTEM — SAME public key, SAME payload format, SAME signature
    //   payload = {"d":"<device_id>","e":<expiry_ms>}
    //   payloadB64 = base64url(payload)        (no padding)
    //   sig        = Ed25519.sign(payloadB64, privkey)
    //   sigB64     = base64url(sig)            (no padding)
    //   key        = payloadB64 + "." + sigB64
    // Your Python / TG-bot generator stays identical — nothing changes.
    // ═══════════════════════════════════════════════════════════════════
    var PUBLIC_KEY_B64 = 'prDgx4xTgXQc1FSr5rzD/hCz5reof6yofAYTlOfkVl0=';
    function gmGet(k, d) { try { var v = localStorage.getItem('vip_' + k); return v === null ? d : JSON.parse(v); } catch (e) { return d; } }
    function gmSet(k, v) { try { localStorage.setItem('vip_' + k, JSON.stringify(v)); } catch (e) {} }
    function getDeviceId() {
        var id = gmGet('device_id', null);
        if (!id) { id = crypto.randomUUID(); gmSet('device_id', id); }
        return id;
    }
    var DEVICE_ID = getDeviceId();
    function b64uDecode(str) {
        str = str.replace(/-/g, '+').replace(/_/g, '/');
        while (str.length % 4) str += '=';
        var bin = atob(str), out = new Uint8Array(bin.length);
        for (var i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
        return out;
    }
    function b64Decode(str) {
        var bin = atob(str), out = new Uint8Array(bin.length);
        for (var i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
        return out;
    }
    async function verifyKey(keyStr) {
        var parts = keyStr.split('.');
        if (parts.length !== 2) return { ok: false, reason: 'malformed' };
        try {
            var pubKeyRaw = b64Decode(PUBLIC_KEY_B64);
            var rawPub = pubKeyRaw.slice(-32);
            var sig = b64uDecode(parts[1]);
            if (sig.length !== 64) return { ok: false, reason: 'bad_sig_length' };
            var cryptoKey = await crypto.subtle.importKey('raw', rawPub, { name: 'Ed25519' }, false, ['verify']);
            var valid = await crypto.subtle.verify('Ed25519', cryptoKey, sig, new TextEncoder().encode(parts[0]));
            if (!valid) return { ok: false, reason: 'bad_signature' };
            var payload = JSON.parse(new TextDecoder().decode(b64uDecode(parts[0])));
            if (payload.d !== DEVICE_ID) return { ok: false, reason: 'wrong_device' };
            if (Date.now() >= payload.e) return { ok: false, reason: 'expired' };
            return { ok: true, payload: payload };
        } catch (e) { return { ok: false, reason: 'bad_payload' }; }
    }
    function getLicense() { try { return JSON.parse(gmGet('license', 'null')); } catch (e) { return null; } }
    function isLicenseValid() { var lic = getLicense(); return !!lic && Date.now() < lic.e; }
    function remainingMs() { var lic = getLicense(); return lic ? Math.max(0, lic.e - Date.now()) : 0; }
    function formatRemaining(ms) {
        if (ms <= 0) return 'EXPIRED';
        var d = Math.floor(ms / 86400000), h = Math.floor((ms % 86400000) / 3600000), m = Math.floor((ms % 3600000) / 60000);
        if (d > 0) return d + 'd ' + h + 'h';
        if (h > 0) return h + 'h ' + m + 'm';
        return m + 'm';
    }

    // ═══════════════════════════════════════════════════════════════════
    // FULL-SCREEN KEY GATE — covers entire viewport until key entered
    // ═══════════════════════════════════════════════════════════════════
    function showKeyGate() {
        if (document.getElementById('sw-keygate')) return;
        document.documentElement.style.overflow = 'hidden';

        var gate = document.createElement('div');
        gate.id = 'sw-keygate';
        gate.style.cssText = [
            'position:fixed','inset:0','z-index:2147483647',
            'background:linear-gradient(160deg,#0a0614 0%,#1a0f2e 50%,#0a0614 100%)',
            'display:flex','flex-direction:column','align-items:center','justify-content:center',
            'padding:24px','font-family:-apple-system,Roboto,sans-serif','color:#f5f3ff','overflow-y:auto'
        ].join(';');

        gate.innerHTML = [
            '<div style="display:flex;flex-direction:column;align-items:center;max-width:400px;width:100%;">',
            '  <div style="width:72px;height:72px;border-radius:50%;background:radial-gradient(circle at 30% 30%,#f472b6,#c084fc);display:flex;align-items:center;justify-content:center;font-size:36px;box-shadow:0 0 40px -6px #c084fc;margin-bottom:18px;">⚡</div>',
            '  <div style="font-weight:800;font-size:20px;letter-spacing:2px;text-shadow:0 0 18px rgba(192,132,252,.7);">VIP POWER PRO</div>',
            '  <div style="font-size:11px;letter-spacing:1.6px;text-transform:uppercase;color:#9d94b8;margin:8px 0 26px;font-weight:600;">License Activation</div>',
            '  <div style="width:100%;padding:16px;background:rgba(0,0,0,.35);border-radius:14px;border:1px solid rgba(192,132,252,.35);margin-bottom:16px;box-sizing:border-box;">',
            '    <div style="font-size:9px;letter-spacing:1.4px;text-transform:uppercase;color:#9d94b8;font-weight:700;margin-bottom:8px;text-align:center;">Your Device ID</div>',
            '    <div id="sw-device-id" style="font-family:monospace;font-size:12px;color:#b3ffe0;word-break:break-all;text-align:center;padding:8px 0;user-select:all;">' + DEVICE_ID + '</div>',
            '    <button id="sw-copy-id" style="width:100%;margin-top:8px;padding:10px;border:1px solid rgba(192,132,252,.5);background:rgba(192,132,252,.15);border-radius:10px;color:#f5f3ff;font-size:12px;font-weight:700;cursor:pointer;">📋 Copy Device ID</button>',
            '  </div>',
            '  <input id="sw-key-input" type="text" placeholder="Paste signed key here" autocomplete="off" spellcheck="false" style="width:100%;box-sizing:border-box;padding:14px;background:rgba(255,255,255,.05);border:1px solid rgba(192,132,252,.45);border-radius:12px;color:#f5f3ff;font-size:12px;text-align:center;outline:none;font-family:monospace;margin-bottom:10px;" />',
            '  <div id="sw-key-msg" style="min-height:18px;margin-bottom:10px;font-size:12px;font-weight:600;text-align:center;"></div>',
            '  <button id="sw-key-btn" style="width:100%;padding:14px;border:none;border-radius:999px;background:linear-gradient(135deg,#c084fc,#f472b6);color:#fff;font-weight:800;font-size:13px;letter-spacing:1px;text-transform:uppercase;cursor:pointer;box-shadow:0 8px 24px -6px #c084fc;">Activate</button>',
            '  <div style="font-size:10px;color:#7a7294;margin-top:14px;text-align:center;line-height:1.5;">Key is bound to this device.<br>Generate a key with your Device ID.</div>',
            '</div>'
        ].join('');

        document.documentElement.appendChild(gate);

        var input = gate.querySelector('#sw-key-input');
        var msg = gate.querySelector('#sw-key-msg');
        var btn = gate.querySelector('#sw-key-btn');

        gate.querySelector('#sw-copy-id').addEventListener('click', function () {
            navigator.clipboard.writeText(DEVICE_ID).then(function () {
                gate.querySelector('#sw-copy-id').textContent = '✓ Copied';
                setTimeout(function () { gate.querySelector('#sw-copy-id').textContent = '📋 Copy Device ID'; }, 1500);
            });
        });

        btn.addEventListener('click', async function () {
            btn.disabled = true;
            msg.textContent = 'Verifying…';
            msg.style.color = '#9d94b8';
            var res = await verifyKey(input.value.trim());
            if (res.ok) {
                gmSet('license', JSON.stringify(res.payload));
                msg.textContent = '✅ Activated!';
                msg.style.color = '#34d399';
                setTimeout(function () {
                    gate.remove();
                    document.documentElement.style.overflow = '';
                    buildFab();
                    buildPanel();
                }, 600);
            } else {
                var map = {
                    malformed: 'Key format invalid — must be payload.signature',
                    bad_signature: 'Signature invalid',
                    wrong_device: 'Key is bound to a different device',
                    expired: 'Key expired'
                };
                msg.textContent = '❌ ' + (map[res.reason] || 'Verification failed');
                msg.style.color = '#ff5c7a';
                btn.disabled = false;
            }
        });

        input.addEventListener('keydown', function (e) { if (e.key === 'Enter') btn.click(); });
    }

    // ── Snap download + SnapEngine ──────────────────────────────────────────
    function findSnapMedia() {
        var all = Array.prototype.slice.call(document.querySelectorAll('video,img'));
        var vh = window.innerHeight;
        var best = null, bestArea = 0;
        for (var i = 0; i < all.length; i++) {
            var el = all[i];
            if (el.closest('#sw-fab') || el.closest('#sw-panel') || el.closest('#sw-keygate')) continue;
            var r = el.getBoundingClientRect();
            var cs = getComputedStyle(el);
            if (cs.visibility === 'hidden' || cs.display === 'none') continue;
            if (r.width < 180 || r.height < 180) continue;
            if (r.height < vh * 0.22) continue;
            var src = el.currentSrc || el.src || '';
            if (/bitmoji\.com|\/3d\/background\//i.test(src)) continue;
            var area = r.width * r.height;
            if (area > bestArea) { bestArea = area; best = el; }
        }
        return best;
    }

    async function saveCurrentSnap() {
        var media = findSnapMedia();
        if (!media) { toast('Open a snap first'); return; }
        var src = media.currentSrc || media.src || '';
        if (!src) { toast('No media source'); return; }
        var ts = Date.now();
        var ext = media.tagName === 'VIDEO' ? 'mp4' : 'jpg';
        var filename = 'snap_' + ts + '.' + ext;
        try {
            var resp = await fetch(src, { credentials: 'include' });
            var blob = await resp.blob();
            if (blob.size < 256) { toast('Snap not ready'); return; }
            var reader = new FileReader();
            reader.onloadend = function () {
                var b64 = String(reader.result).split(',')[1] || '';
                try { SnapNative.downloadBlobBase64(b64, blob.type || 'application/octet-stream', filename); toast('Saved to Downloads/' + filename); }
                catch (e) { toast('Save failed'); }
            };
            reader.readAsDataURL(blob);
        } catch (e) { toast('Download failed'); }
    }

    // ── ⚡ FAB + slide-in panel ──────────────────────────────────────────────
    function buildFab() {
        if (document.getElementById('sw-fab')) return;
        var fab = document.createElement('div');
        fab.id = 'sw-fab';
        fab.textContent = '⚡';
        fab.style.cssText = [
            'position:fixed','top:50%','right:14px','width:44px','height:44px','border-radius:50%',
            'background:linear-gradient(135deg,#c084fc,#f472b6)','color:#fff','font-size:20px',
            'line-height:44px','text-align:center','cursor:pointer',
            'box-shadow:0 4px 16px rgba(192,132,252,.6),0 0 0 1px rgba(255,255,255,.15) inset',
            'z-index:2147483646','user-select:none','touch-action:none','transition:transform .15s'
        ].join(';');
        document.documentElement.appendChild(fab);

        var startX = 0, startY = 0, startLeft = 0, startTop = 0;
        var dragging = false, moved = false;

        function onStart(e) {
            var pt = e.touches ? e.touches[0] : e;
            startX = pt.clientX; startY = pt.clientY;
            var r = fab.getBoundingClientRect();
            startLeft = r.left; startTop = r.top;
            dragging = true; moved = false;
            fab.style.transition = 'none';
            e.preventDefault();
        }
        function onMove(e) {
            if (!dragging) return;
            var pt = e.touches ? e.touches[0] : e;
            var dx = pt.clientX - startX, dy = pt.clientY - startY;
            if (Math.abs(dx) > 5 || Math.abs(dy) > 5) moved = true;
            fab.style.left = Math.max(6, Math.min(window.innerWidth - 50, startLeft + dx)) + 'px';
            fab.style.top = Math.max(6, Math.min(window.innerHeight - 50, startTop + dy)) + 'px';
            fab.style.right = 'auto';
            e.preventDefault();
        }
        function onEnd() {
            if (!dragging) return;
            dragging = false;
            fab.style.transition = 'transform .15s';
            if (!moved) togglePanel();
        }

        fab.addEventListener('touchstart', onStart, { passive: false });
        fab.addEventListener('touchmove', onMove, { passive: false });
        fab.addEventListener('touchend', onEnd, { passive: true });
        fab.addEventListener('mousedown', onStart);
        document.addEventListener('mousemove', onMove);
        document.addEventListener('mouseup', onEnd);
    }

    var panel = null, panelOpen = false;

    function buildPanel() {
        if (document.getElementById('sw-panel')) return;
        panel = document.createElement('div');
        panel.id = 'sw-panel';
        panel.style.cssText = [
            'position:fixed','top:50%','right:70px',
            'transform:translateY(-50%) translateX(300px)',
            'width:260px',
            'background:linear-gradient(145deg,rgba(24,20,34,.96),rgba(10,8,14,.98))',
            'border:1px solid rgba(192,132,252,.5)','border-radius:20px',
            'box-shadow:0 24px 70px -18px rgba(0,0,0,.85),0 0 36px -10px rgba(192,132,252,.5)',
            'color:#f5f3ff','font-family:-apple-system,Roboto,sans-serif','font-size:13px',
            'z-index:2147483647','overflow:hidden','user-select:none',
            'transition:transform .3s cubic-bezier(.22,1,.36,1),opacity .2s',
            'opacity:0','pointer-events:none'
        ].join(';');
        panel.innerHTML = [
            '<div style="display:flex;align-items:center;gap:8px;padding:12px 14px;border-bottom:1px solid rgba(192,132,252,.4);">',
            '  <div style="width:28px;height:28px;border-radius:50%;background:radial-gradient(circle at 30% 30%,#f472b6,#c084fc);display:flex;align-items:center;justify-content:center;font-size:14px;">⚡</div>',
            '  <div style="flex:1;font-weight:800;font-size:12px;letter-spacing:1.4px;">VIP POWER PRO</div>',
            '</div>',
            '<div style="padding:12px;">',
            '  <div style="font-size:9px;letter-spacing:1.6px;text-transform:uppercase;color:#9d94b8;font-weight:700;margin-bottom:6px;">SNAP DOWNLOAD</div>',
            '  <button id="sw-dl-btn" style="width:100%;padding:11px;border-radius:12px;border:1px solid rgba(192,132,252,.45);background:rgba(192,132,252,.14);color:#f5f3ff;font-weight:700;font-size:12px;cursor:pointer;">⬇ Download current snap</button>',
            '  <div style="display:flex;flex-direction:column;gap:8px;margin:12px 0;">',
            '    <button id="sw-img-btn" style="width:100%;padding:11px;border-radius:999px;border:none;background:linear-gradient(135deg,#c084fc,#f472b6);color:#fff;font-weight:800;font-size:12.5px;cursor:pointer;">🚀 Send image as Snap</button>',
            '    <button id="sw-vid-btn" style="width:100%;padding:11px;border-radius:999px;border:none;background:linear-gradient(135deg,#f472b6,#c084fc);color:#fff;font-weight:800;font-size:12.5px;cursor:pointer;">🎬 Send video as Snap</button>',
            '  </div>',
            '  <div style="font-size:10px;color:#9d94b8;text-align:center;padding-top:8px;border-top:1px solid rgba(192,132,252,.3);">Tap ⚡ again to close</div>',
            '</div>'
        ].join('');
        document.documentElement.appendChild(panel);

        panel.querySelector('#sw-dl-btn').addEventListener('click', function (e) { e.stopPropagation(); saveCurrentSnap(); });
        panel.querySelector('#sw-img-btn').addEventListener('click', function (e) { e.stopPropagation(); pickFile('image/*'); });
        panel.querySelector('#sw-vid-btn').addEventListener('click', function (e) { e.stopPropagation(); pickFile('video/*'); });
    }

    function togglePanel() {
        if (!panel) return;
        panelOpen = !panelOpen;
        if (panelOpen) {
            panel.style.transform = 'translateY(-50%) translateX(0)';
            panel.style.opacity = '1';
            panel.style.pointerEvents = 'auto';
        } else {
            panel.style.transform = 'translateY(-50%) translateX(300px)';
            panel.style.opacity = '0';
            panel.style.pointerEvents = 'none';
        }
    }

    function pickFile(accept) {
        var input = document.createElement('input');
        input.type = 'file'; input.accept = accept;
        input.style.cssText = 'position:fixed;left:-9999px;top:-9999px;opacity:0;';
        input.onchange = function () {
            var file = input.files && input.files[0];
            input.remove();
            if (!file) return;
            armSnapEngine(file);
        };
        document.body.appendChild(input);
        input.click();
    }

    var snapEngine = {
        armed: false, mode: 'image', canvas: null, ctx: null, stream: null, track: null, pump: null,
        currentImg: null, videoEl: null, hooked: false,
        installHook: function () {
            if (this.hooked) return; this.hooked = true;
            var orig = MediaDevices.prototype.getUserMedia; var self = this;
            MediaDevices.prototype.getUserMedia = async function (constraints) {
                if (self.armed && constraints && constraints.video) return self.freshStream();
                return orig.apply(this, arguments);
            };
        },
        freshStream: function () {
            this.stopPump();
            if (this.stream) { try { this.stream.getTracks().forEach(function (t) { try { t.stop(); } catch (e) {} }); } catch (e) {} }
            var c = document.createElement('canvas'); c.width = 1080; c.height = 1920;
            this.canvas = c; this.ctx = c.getContext('2d'); this.paint();
            if (this.mode === 'video' && this.videoEl) {
                try { this.videoEl.currentTime = 0; this.videoEl.loop = true; this.videoEl.play().catch(function () {}); } catch (e) {}
            }
            var stream = c.captureStream(30); var track = stream.getVideoTracks()[0];
            if (track) {
                var origGS = track.getSettings.bind(track);
                track.getSettings = function () { return Object.assign({}, origGS(), { width: c.width, height: c.height, frameRate: 30, facingMode: 'user', deviceId: 'default' }); };
                try { Object.defineProperty(track, 'label', { get: function () { return 'FaceTime HD Camera'; } }); } catch (e) {}
            }
            this.stream = stream; this.track = track; this.startPump(); return stream;
        },
        paint: function () {
            if (!this.ctx || !this.canvas) return;
            var w = this.canvas.width, h = this.canvas.height;
            this.ctx.fillStyle = '#000'; this.ctx.fillRect(0, 0, w, h);
            if (this.mode === 'video' && this.videoEl && this.videoEl.readyState >= 2) {
                var vw = this.videoEl.videoWidth || w, vh = this.videoEl.videoHeight || h;
                var scale = Math.max(w / vw, h / vh);
                var dw = vw * scale, dh = vh * scale, dx = (w - dw) / 2, dy = (h - dh) / 2;
                try { this.ctx.drawImage(this.videoEl, dx, dy, dw, dh); } catch (e) {}
                return;
            }
            if (!this.currentImg) return;
            var img = this.currentImg; var sc = Math.max(w / img.width, h / img.height);
            var dw2 = img.width * sc, dh2 = img.height * sc, dx2 = (w - dw2) / 2, dy2 = (h - dh2) / 2;
            this.ctx.drawImage(img, dx2, dy2, dw2, dh2);
        },
        startPump: function () {
            if (this.pump) return;
            var self = this;
            this.pump = setInterval(function () {
                if (!self.canvas) return; self.paint();
                if (self.track && typeof self.track.requestFrame === 'function') { try { self.track.requestFrame(); } catch (e) {} }
            }, 33);
        },
        stopPump: function () { if (this.pump) { clearInterval(this.pump); this.pump = null; } },
        reset: function () {
            this.armed = false; this.mode = 'image'; this.stopPump();
            if (this.stream) { try { this.stream.getTracks().forEach(function (t) { try { t.stop(); } catch (e) {} }); } catch (e) {} }
            if (this.videoEl) { try { this.videoEl.pause(); } catch (e) {} }
            this.stream = null; this.track = null; this.canvas = null; this.ctx = null; this.currentImg = null; this.videoEl = null;
        }
    };

    async function armSnapEngine(file) {
        snapEngine.reset();
        if (file.type.startsWith('image/')) {
            var url = URL.createObjectURL(file);
            var img = new Image(); img.src = url;
            await img.decode().catch(function () {});
            snapEngine.currentImg = img; snapEngine.mode = 'image';
        } else if (file.type.startsWith('video/')) {
            var url2 = URL.createObjectURL(file);
            var v = document.createElement('video');
            v.src = url2; v.muted = true; v.playsInline = true; v.loop = true; v.crossOrigin = 'anonymous';
            await new Promise(function (resolve) { v.onloadeddata = resolve; v.onerror = resolve; setTimeout(resolve, 4000); });
            snapEngine.videoEl = v; snapEngine.mode = 'video';
        }
        snapEngine.armed = true;
        snapEngine.installHook();
        var all = document.querySelectorAll('button, [role="button"]');
        for (var i = 0; i < all.length; i++) {
            var b = all[i];
            if (b.closest('#sw-panel') || b.closest('#sw-fab')) continue;
            var attrs = ((b.getAttribute('aria-label') || '') + ' ' + (b.getAttribute('data-testid') || '') + ' ' + (b.getAttribute('title') || '') + ' ' + (b.className || '')).toLowerCase();
            if (/camera|capture/.test(attrs) && !/gallery|photo|image|upload/.test(attrs)) { b.click(); return; }
        }
        toast('Camera button not found — open a chat first');
    }

    // ── Boot ────────────────────────────────────────────────────────────────
    function boot() {
        if (isLicenseValid()) {
            setTimeout(function () { buildFab(); buildPanel(); }, 1500);
        } else {
            showKeyGate();
        }
    }
    if (document.readyState === 'complete' || document.readyState === 'interactive') {
        setTimeout(boot, 1500);
    } else {
        window.addEventListener('load', function () { setTimeout(boot, 1500); });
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
    }
}
