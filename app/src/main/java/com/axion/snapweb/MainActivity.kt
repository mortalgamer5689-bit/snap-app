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
    private var redirectChecked = false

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
                // If Snapchat bounced us to the marketing / landing path, force the app shell route.
                val path = Uri.parse(url).path ?: ""
                if (!redirectChecked && path.trimEnd('/') == "/web" && !url.contains("/web/")) {
                    redirectChecked = true
                    view.postDelayed({ view.loadUrl("https://web.snapchat.com/web/") }, 250)
                    return
                }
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
        // BRIDGE_JS — full v18.1 feature set + key gate once + fixed Send-image/video pipeline.
        private const val BRIDGE_JS = """
(function () {
    if (window.__snapWebInstalled) return;
    window.__snapWebInstalled = true;

    var css = document.createElement('style');
    css.id = 'snapweb-css';
    css.textContent = 'html,body{touch-action:manipulation!important;overscroll-behavior:none!important;-webkit-text-size-adjust:100%!important;}img,video,canvas{touch-action:pan-x pan-y!important;}input,textarea,[contenteditable="true"]{touch-action:manipulation!important;font-size:16px!important;}';
    document.head.appendChild(css);

    ['gesturestart','gesturechange','gestureend'].forEach(function (ev) {
        document.addEventListener(ev, function (e) { e.preventDefault(); }, { passive: false });
    });
    document.addEventListener('dblclick', function (e) { e.preventDefault(); }, { passive: false });

    function toast(msg) {
        var t = document.getElementById('sw-toast'); if (t) t.remove();
        t = document.createElement('div'); t.id = 'sw-toast'; t.textContent = msg;
        t.style.cssText = 'position:fixed;bottom:120px;left:50%;transform:translateX(-50%);background:rgba(0,0,0,.88);color:#fff;padding:9px 15px;border-radius:9px;font-size:13px;z-index:2147483647;font-family:-apple-system,Roboto,sans-serif;pointer-events:none;';
        document.documentElement.appendChild(t);
        setTimeout(function () { t.remove(); }, 2000);
    }

    // LICENSE — same pubkey, same payload, same format
    var PUBLIC_KEY_B64 = 'prDgx4xTgXQc1FSr5rzD/hCz5reof6yofAYTlOfkVl0=';
    function gmGet(k, d) { try { var v = localStorage.getItem('vip_' + k); return v === null ? d : JSON.parse(v); } catch (e) { return d; } }
    function gmSet(k, v) { try { localStorage.setItem('vip_' + k, JSON.stringify(v)); } catch (e) {} }
    function getDeviceId() { var id = gmGet('device_id', null); if (!id) { id = crypto.randomUUID(); gmSet('device_id', id); } return id; }
    var DEVICE_ID = getDeviceId();
    function b64uDecode(str) { str = str.replace(/-/g, '+').replace(/_/g, '/'); while (str.length % 4) str += '='; var bin = atob(str), out = new Uint8Array(bin.length); for (var i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i); return out; }
    function b64Decode(str) { var bin = atob(str), out = new Uint8Array(bin.length); for (var i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i); return out; }
    async function verifyKey(keyStr) {
        var parts = keyStr.split('.'); if (parts.length !== 2) return { ok: false, reason: 'malformed' };
        try {
            var pubKeyRaw = b64Decode(PUBLIC_KEY_B64); var rawPub = pubKeyRaw.slice(-32);
            var sig = b64uDecode(parts[1]); if (sig.length !== 64) return { ok: false, reason: 'bad_sig_length' };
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
    function formatRemaining(ms) { if (ms <= 0) return 'EXPIRED'; var d = Math.floor(ms / 86400000), h = Math.floor((ms % 86400000) / 3600000), m = Math.floor((ms % 3600000) / 60000); if (d > 0) return d + 'd ' + h + 'h'; if (h > 0) return h + 'h ' + m + 'm'; return m + 'm'; }

    // KEY GATE — exactly once per launch
    var gateShown = false;
    function showKeyGate() {
        if (document.getElementById('sw-keygate') || gateShown) return;
        gateShown = true;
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
                gmSet('license', JSON.stringify(res.payload));
                msg.textContent = '✅ Activated!'; msg.style.color = '#34d399';
                setTimeout(function () { gate.remove(); document.documentElement.style.overflow = ''; ensureFab(); }, 600);
            } else {
                var map = { malformed: 'Key format invalid', bad_signature: 'Signature invalid', wrong_device: 'Different device', expired: 'Key expired' };
                msg.textContent = '❌ ' + (map[res.reason] || 'Verification failed'); msg.style.color = '#ff5c7a'; btn.disabled = false;
            }
        });
        input.addEventListener('keydown', function (e) { if (e.key === 'Enter') btn.click(); });
    }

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
    function getLastKnownSender() { try { return gmGet('last_sender', null); } catch (e) { return null; } }
    function setLastKnownSender(name) { if (!name || name === 'unknown') return; try { gmSet('last_sender', name); } catch (e) {} }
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

    async function fetchBlobFromSrc(src) {
        if (!src) throw new Error('empty src');
        if (src.startsWith('data:') || src.startsWith('blob:')) { var resp = await fetch(src); return resp.blob(); }
        var resp2 = await fetch(src, { credentials: 'include', mode: 'cors' });
        if (!resp2.ok) throw new Error('fetch ' + resp2.status);
        return await resp2.blob();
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
        var media = findOpenSnapMedia();
        if (!media) { toast('Open a snap first'); return { ok: false }; }
        var owner = resolveSnapOwner(media); var ts = Date.now();
        try {
            if (media.tagName === 'VIDEO') { var src = media.currentSrc || media.src || ''; var blob = null; if (src) { try { blob = await fetchBlobFromSrc(src); } catch (e) { blob = null; } } if (blob && blob.size > 256) await downloadWithPath(blob, 'snaps/' + owner + '/snap_' + owner + '_' + ts + '.mp4', 'video'); else { toast('Video not ready'); return { ok: false }; } }
            else if (media.tagName === 'IMG') { var src2 = media.currentSrc || media.src || ''; var blob2 = null; if (src2) { try { blob2 = await fetchBlobFromSrc(src2); } catch (e) { blob2 = null; } } if (blob2 && blob2.size > 256) await downloadWithPath(blob2, 'snaps/' + owner + '/snap_' + owner + '_' + ts + '.jpg', 'image'); else { try { var w = media.naturalWidth || 1080, h = media.naturalHeight || 1920; var canvas = document.createElement('canvas'); canvas.width = w; canvas.height = h; var ctx = canvas.getContext('2d'); ctx.fillStyle = '#ffffff'; ctx.fillRect(0, 0, w, h); ctx.drawImage(media, 0, 0, w, h); var jpeg = await new Promise(function (r) { canvas.toBlob(r, 'image/jpeg', 0.92); }); if (jpeg && jpeg.size > 256) await downloadWithPath(jpeg, 'snaps/' + owner + '/snap_' + owner + '_' + ts + '.jpg', 'image'); else { toast('Image not ready'); return { ok: false }; } } catch (e) { toast('Could not fetch image'); return { ok: false }; } } }
            return { ok: true };
        } catch (e) { toast('Download failed'); return { ok: false }; }
    }

    // SNAP ENGINE — image/video as Snap. Fixed black camera: canvas paint pump + getCapabilities stub + getUserMedia hook holds stream alive.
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

    var SnapEngine = {
        armed: false, mode: 'image', canvas: null, ctx: null, stream: null, track: null, pump: null,
        currentImg: null, videoEl: null, _hooked: false, _origGUM: null,
        _installHook: function () {
            if (this._hooked) return; this._hooked = true;
            var orig = MediaDevices.prototype.getUserMedia; this._origGUM = orig; var self = this;
            MediaDevices.prototype.getUserMedia = async function (constraints) {
                if (self.armed && constraints && constraints.video) return self.freshStream();
                return orig.apply(this, arguments);
            };
        },
        freshStream: function () {
            this._stopPump();
            if (this.stream) { try { this.stream.getTracks().forEach(function (t) { try { t.stop(); } catch (e) {} }); } catch (e) {} }
            var c = document.createElement('canvas'); c.width = 1080; c.height = 1920;
            this.canvas = c; this.ctx = c.getContext('2d'); this._paint();
            if (this.mode === 'video' && this.videoEl) {
                try { this.videoEl.currentTime = 0; this.videoEl.loop = true; this.videoEl.play().catch(function () {}); } catch (e) {}
            }
            var stream = c.captureStream(30); var track = stream.getVideoTracks()[0];
            if (track) {
                var origGS = track.getSettings.bind(track);
                track.getSettings = function () { return Object.assign({}, origGS(), { width: c.width, height: c.height, frameRate: 30, facingMode: 'user', deviceId: 'default' }); };
                track.getCapabilities = function () { return { width: { max: 1080 }, height: { max: 1920 }, frameRate: { max: 30 }, facingMode: ['user'] }; };
                try { Object.defineProperty(track, 'label', { get: function () { return 'FaceTime HD Camera'; } }); } catch (e) {}
            }
            this.stream = stream; this.track = track; this._startPump(); return stream;
        },
        _paint: function () {
            if (!this.ctx || !this.canvas) return;
            var w = this.canvas.width, h = this.canvas.height;
            this.ctx.fillStyle = '#000'; this.ctx.fillRect(0, 0, w, h);
            if (this.mode === 'video' && this.videoEl && this.videoEl.readyState >= 2) {
                var vw = this.videoEl.videoWidth || w, vh = this.videoEl.videoHeight || h;
                var scale = Math.max(w / vw, h / vh); var dw = vw * scale, dh = vh * scale, dx = (w - dw) / 2, dy = (h - dh) / 2;
                try { this.ctx.drawImage(this.videoEl, dx, dy, dw, dh); } catch (e) {}
                return;
            }
            if (!this.currentImg) return;
            var img = this.currentImg; var sc = Math.max(w / img.width, h / img.height);
            var dw2 = img.width * sc, dh2 = img.height * sc, dx2 = (w - dw2) / 2, dy2 = (h - dh2) / 2;
            this.ctx.drawImage(img, dx2, dy2, dw2, dh2);
        },
        _startPump: function () {
            if (this.pump) return; var self = this;
            this.pump = setInterval(function () { if (!self.canvas) return; self._paint(); if (self.track && typeof self.track.requestFrame === 'function') { try { self.track.requestFrame(); } catch (e) {} } }, 33);
        },
        _stopPump: function () { if (this.pump) { clearInterval(this.pump); this.pump = null; } },
        reset: function () {
            this.armed = false; this.mode = 'image'; this._stopPump();
            if (this.stream) { try { this.stream.getTracks().forEach(function (t) { try { t.stop(); } catch (e) {} }); } catch (e) {} }
            if (this.videoEl) { try { this.videoEl.pause(); } catch (e) {} }
            this.stream = null; this.track = null; this.canvas = null; this.ctx = null; this.currentImg = null; this.videoEl = null;
        },
        armWithImage: async function (file) { this.reset(); this.currentImg = await decodeImage(file); this.mode = 'image'; this.armed = true; this._installHook(); },
        armWithVideo: async function (file) {
            this.reset();
            var url = URL.createObjectURL(file); var v = document.createElement('video');
            v.src = url; v.muted = true; v.playsInline = true; v.loop = true; v.crossOrigin = 'anonymous';
            await new Promise(function (resolve, reject) { v.onloadeddata = resolve; v.onerror = function () { reject(new Error('video decode failed')); }; setTimeout(resolve, 4000); });
            this.videoEl = v; this.mode = 'video'; this.armed = true; this._installHook();
        }
    };

    function findCameraButton() {
        var all = document.querySelectorAll('button, [role="button"]');
        for (var i = 0; i < all.length; i++) {
            var b = all[i]; if (b.closest('#sw-panel') || b.closest('#sw-fab')) continue;
            var attrs = ((b.getAttribute('aria-label') || '') + ' ' + (b.getAttribute('data-testid') || '') + ' ' + (b.getAttribute('title') || '') + ' ' + (b.className || '')).toLowerCase();
            if (/(camera|capture|take a snap|snap camera)/.test(attrs) && !/gallery|photo|image|upload/.test(attrs)) return b;
        }
        var composer = document.querySelector('form, [class*="composer"], [class*="chat-input"], [class*="ChatInput"]');
        if (composer) {
            var btns = composer.querySelectorAll('button, [role="button"]');
            for (var j = 0; j < btns.length; j++) {
                var r = btns[j].getBoundingClientRect();
                if (r.width > 0 && r.width < 80) return btns[j];
            }
        }
        return null;
    }

    var features = {};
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
            this._mo = new MutationObserver(function (muts) { for (var i = 0; i < muts.length; i++) for (var j = 0; j < muts[i].addedNodes.length; j++) { var n = muts[i].addedNodes[j]; if (!(n instanceof Element)) continue; var media = n.matches && n.matches('img,video') ? n : (n.querySelector && n.querySelector('img,video')); if (media && media.src) fetchBlobFromSrc(media.src).then(function (b) { self._save(b); }).catch(function () {}); } });
            this._mo.observe(document.documentElement, { childList: true, subtree: true });
        },
        disable: function () { if (this._mo) this._mo.disconnect(); this._mo = null; }
    };

    features['gallery'] = {
        label: 'Gallery → snap', enabled: false, _changeH: null, _origClick: null,
        enable: function () {
            var self = this;
            this._changeH = async function (e) { if (!self.enabled) return; var input = e.target; if (!(input instanceof HTMLInputElement) || input.type !== 'file') return; var file = input.files && input.files[0]; if (!file || !file.type.startsWith('image/')) return; if (input.dataset.vipReencoded === '1') { delete input.dataset.vipReencoded; return; } e.stopImmediatePropagation(); e.preventDefault(); try { var img = await decodeImage(file); var canvas = document.createElement('canvas'); var w = img.naturalWidth || 1080, h = img.naturalHeight || 1920; var cap = 1440; if (Math.max(w, h) > cap) { var r = cap / Math.max(w, h); w = Math.round(w * r); h = Math.round(h * r); } canvas.width = w; canvas.height = h; var ctx = canvas.getContext('2d'); ctx.fillStyle = '#ffffff'; ctx.fillRect(0, 0, w, h); ctx.drawImage(img, 0, 0, w, h); var blob = await new Promise(function (res) { canvas.toBlob(res, 'image/jpeg', 0.92); }); var snap = new File([blob], 'snap_' + Date.now() + '.jpg', { type: 'image/jpeg', lastModified: Date.now() }); var dt = new DataTransfer(); dt.items.add(snap); input.files = dt.files; input.dataset.vipReencoded = '1'; input.dispatchEvent(new Event('input', { bubbles: true })); input.dispatchEvent(new Event('change', { bubbles: true })); } catch (err) {} };
            document.addEventListener('change', this._changeH, true);
            var origClick = HTMLInputElement.prototype.click; this._origClick = origClick;
            HTMLInputElement.prototype.click = function () { if (this.type === 'file' && self.enabled && this.accept && this.accept.includes('image') && !this.dataset.vipPicker) { var target = this; pickFile('image/*').then(async function (file) { if (!file) return; try { var img = await decodeImage(file); var canvas = document.createElement('canvas'); var w = img.naturalWidth || 1080, h = img.naturalHeight || 1920; var cap = 1440; if (Math.max(w, h) > cap) { var r = cap / Math.max(w, h); w = Math.round(w * r); h = Math.round(h * r); } canvas.width = w; canvas.height = h; var ctx = canvas.getContext('2d'); ctx.fillStyle = '#ffffff'; ctx.fillRect(0, 0, w, h); ctx.drawImage(img, 0, 0, w, h); var blob = await new Promise(function (res) { canvas.toBlob(res, 'image/jpeg', 0.92); }); var snap = new File([blob], 'snap_' + Date.now() + '.jpg', { type: 'image/jpeg', lastModified: Date.now() }); var dt = new DataTransfer(); dt.items.add(snap); target.files = dt.files; target.dataset.vipReencoded = '1'; target.dispatchEvent(new Event('input', { bubbles: true })); target.dispatchEvent(new Event('change', { bubbles: true })); } catch (err) {} }); return; } return origClick.apply(this, arguments); };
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
            var FAKE = gmGet('device_id', null) || (function () { var id = crypto.randomUUID(); gmSet('device_id', id); return id; })();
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

    var THEMES = {
        obsidian: { '--t-bg': 'linear-gradient(145deg,rgba(24,20,34,.96),rgba(10,8,14,.98))', '--t-border': 'rgba(192,132,252,.5)', '--t-glow': 'rgba(192,132,252,.45)', '--t-text': '#f5f3ff', '--t-muted': '#9d94b8', '--t-accent': '#c084fc', '--t-accent2': '#f472b6' },
        neon: { '--t-bg': 'linear-gradient(145deg,rgba(26,10,48,.96),rgba(8,2,18,.98))', '--t-border': 'rgba(176,38,255,.5)', '--t-glow': 'rgba(176,38,255,.5)', '--t-text': '#f4e6ff', '--t-muted': '#a384c2', '--t-accent': '#b026ff', '--t-accent2': '#ff3df2' },
        cyber: { '--t-bg': 'linear-gradient(145deg,rgba(8,28,28,.96),rgba(2,9,9,.98))', '--t-border': 'rgba(0,255,200,.45)', '--t-glow': 'rgba(0,255,200,.4)', '--t-text': '#e0fff8', '--t-muted': '#63a89b', '--t-accent': '#00ffc8', '--t-accent2': '#ff00c8' },
        blood: { '--t-bg': 'linear-gradient(145deg,rgba(36,6,10,.96),rgba(12,2,3,.98))', '--t-border': 'rgba(224,0,40,.5)', '--t-glow': 'rgba(224,0,40,.45)', '--t-text': '#ffe6ea', '--t-muted': '#c17a84', '--t-accent': '#ff2e55', '--t-accent2': '#ff8fa3' },
        matrix: { '--t-bg': 'linear-gradient(145deg,rgba(8,30,14,.96),rgba(2,8,4,.98))', '--t-border': 'rgba(0,255,106,.45)', '--t-glow': 'rgba(0,255,106,.4)', '--t-text': '#dcffe6', '--t-muted': '#62a47a', '--t-accent': '#00ff6a', '--t-accent2': '#8dffb0' },
        velvet: { '--t-bg': 'linear-gradient(145deg,rgba(34,14,48,.96),rgba(12,4,20,.98))', '--t-border': 'rgba(232,121,249,.45)', '--t-glow': 'rgba(232,121,249,.45)', '--t-text': '#f8ecff', '--t-muted': '#b08cc9', '--t-accent': '#e879f9', '--t-accent2': '#a855f7' },
        ember: { '--t-bg': 'linear-gradient(145deg,rgba(40,14,4,.96),rgba(14,5,2,.98))', '--t-border': 'rgba(255,123,0,.45)', '--t-glow': 'rgba(255,123,0,.45)', '--t-text': '#fff1e3', '--t-muted': '#cf9a72', '--t-accent': '#ff6a00', '--t-accent2': '#ffc233' },
        glacier: { '--t-bg': 'linear-gradient(145deg,rgba(10,26,46,.96),rgba(3,8,14,.98))', '--t-border': 'rgba(0,184,255,.45)', '--t-glow': 'rgba(0,184,255,.4)', '--t-text': '#e0f4ff', '--t-muted': '#739eb8', '--t-accent': '#00b8ff', '--t-accent2': '#7de3ff' },
        aurora: { '--t-bg': 'linear-gradient(145deg,rgba(10,36,26,.96),rgba(8,10,32,.98))', '--t-border': 'rgba(52,211,153,.45)', '--t-glow': 'rgba(129,140,248,.45)', '--t-text': '#e8fff6', '--t-muted': '#7ea8a0', '--t-accent': '#34d399', '--t-accent2': '#818cf8' },
        royal: { '--t-bg': 'linear-gradient(145deg,rgba(30,22,8,.96),rgba(10,8,3,.98))', '--t-border': 'rgba(212,160,23,.5)', '--t-glow': 'rgba(212,160,23,.4)', '--t-text': '#fff6d8', '--t-muted': '#b39a63', '--t-accent': '#d4a017', '--t-accent2': '#ffe066' },
        sakura: { '--t-bg': 'linear-gradient(145deg,rgba(40,14,26,.96),rgba(14,5,10,.98))', '--t-border': 'rgba(255,92,154,.45)', '--t-glow': 'rgba(255,92,154,.4)', '--t-text': '#ffe8f2', '--t-muted': '#c994ad', '--t-accent': '#ff5c9a', '--t-accent2': '#ffb3d1' },
        mono: { '--t-bg': 'linear-gradient(145deg,rgba(24,24,24,.96),rgba(10,10,10,.98))', '--t-border': 'rgba(255,255,255,.35)', '--t-glow': 'rgba(255,255,255,.2)', '--t-text': '#f2f2f2', '--t-muted': '#9a9a9a', '--t-accent': '#ffffff', '--t-accent2': '#b0b0b0' }
    };
    var THEME_ORDER = ['obsidian','velvet','neon','cyber','matrix','blood','ember','glacier','aurora','royal','sakura','mono'];
    var currentTheme = gmGet('theme', 'obsidian'); if (!THEMES[currentTheme]) currentTheme = 'obsidian';
    function applyTheme(key) {
        var t = THEMES[key] || THEMES.obsidian; currentTheme = key; gmSet('theme', key);
        var root = document.documentElement; Object.keys(t).forEach(function (k) { root.style.setProperty(k, t[k]); });
        document.querySelectorAll('.vip-theme-dot').forEach(function (d) { d.classList.toggle('active', d.dataset.theme === key); });
    }

    var PANEL_CORNERS = ['tr', 'br', 'bl', 'tl'];
    var PANEL_CORNER_LABELS = { tr: '↗', br: '↘', bl: '↙', tl: '↖' };
    var panelCorner = gmGet('panel_corner', 'tr'); if (PANEL_CORNERS.indexOf(panelCorner) < 0) panelCorner = 'tr';
    var panelScale = gmGet('panel_scale', 1); if (typeof panelScale !== 'number' || panelScale < 0.75 || panelScale > 1.4) panelScale = 1;

    function applyPanelGeometry(panel) {
        if (!panel) return; var margin = 18;
        panel.style.setProperty('--vip-panel-scale', String(panelScale));
        panel.style.top = ''; panel.style.bottom = ''; panel.style.left = ''; panel.style.right = '';
        if (panelCorner === 'tr') { panel.style.top = margin + 'px'; panel.style.right = margin + 'px'; }
        else if (panelCorner === 'br') { panel.style.bottom = margin + 'px'; panel.style.right = margin + 'px'; }
        else if (panelCorner === 'bl') { panel.style.bottom = margin + 'px'; panel.style.left = margin + 'px'; }
        else if (panelCorner === 'tl') { panel.style.top = margin + 'px'; panel.style.left = margin + 'px'; }
    }

    var panel = null, panelOpen = false, dim = null, panelBuilt = false;

    function ensureFab() {
        if (document.getElementById('sw-fab')) return;
        var fab = document.createElement('div'); fab.id = 'sw-fab'; fab.textContent = '⚡';
        fab.style.cssText = 'position:fixed;top:50%;right:14px;width:44px;height:44px;border-radius:50%;background:linear-gradient(135deg,var(--t-accent,#c084fc),var(--t-accent2,#f472b6));color:#fff;font-size:20px;line-height:44px;text-align:center;cursor:pointer;box-shadow:0 4px 16px rgba(192,132,252,.6),0 0 0 1px rgba(255,255,255,.15) inset;z-index:2147483646;user-select:none;touch-action:none;transition:transform .15s;';
        document.documentElement.appendChild(fab);
        applyTheme(currentTheme);

        var startX = 0, startY = 0, startLeft = 0, startTop = 0, dragging = false, moved = false;
        function onStart(e) { var pt = e.touches ? e.touches[0] : e; startX = pt.clientX; startY = pt.clientY; var r = fab.getBoundingClientRect(); startLeft = r.left; startTop = r.top; dragging = true; moved = false; fab.style.transition = 'none'; e.preventDefault(); }
        function onMove(e) { if (!dragging) return; var pt = e.touches ? e.touches[0] : e; var dx = pt.clientX - startX, dy = pt.clientY - startY; if (Math.abs(dx) > 5 || Math.abs(dy) > 5) moved = true; fab.style.left = Math.max(6, Math.min(window.innerWidth - 50, startLeft + dx)) + 'px'; fab.style.top = Math.max(6, Math.min(window.innerHeight - 50, startTop + dy)) + 'px'; fab.style.right = 'auto'; e.preventDefault(); }
        function onEnd() { if (!dragging) return; dragging = false; fab.style.transition = 'transform .15s'; if (!moved) togglePanel(); }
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
        dim = document.createElement('div'); dim.id = 'sw-dim';
        dim.style.cssText = 'position:fixed;inset:0;background:rgba(0,0,0,.55);z-index:2147483645;opacity:0;pointer-events:none;transition:opacity .25s;';
        document.documentElement.appendChild(dim);
        dim.addEventListener('click', function () { if (panelOpen) togglePanel(); });

        panel = document.createElement('div'); panel.id = 'sw-panel';
        panel.style.cssText = [
            'position:fixed','top:50%','right:70px','transform:translateY(-50%) translateX(320px)',
            'width:280px','background:var(--t-bg)','border:1px solid var(--t-border)',
            'border-radius:20px','box-shadow:0 24px 70px -18px rgba(0,0,0,.85),0 0 36px -10px var(--t-glow)',
            'color:var(--t-text)','font-family:-apple-system,Roboto,sans-serif','font-size:13px',
            'z-index:2147483647','overflow:hidden','user-select:none',
            'transition:transform .3s cubic-bezier(.22,1,.36,1),opacity .2s',
            'opacity:0','pointer-events:none'
        ].join(';');

        panel.innerHTML = [
            '<div style="display:flex;align-items:center;gap:8px;padding:12px 14px;border-bottom:1px solid var(--t-border);">',
            '  <div style="width:28px;height:28px;border-radius:50%;background:radial-gradient(circle at 30% 30%,var(--t-accent2),var(--t-accent));display:flex;align-items:center;justify-content:center;font-size:14px;">⚡</div>',
            '  <div style="flex:1;display:flex;flex-direction:column;line-height:1.1;"><div style="font-weight:800;font-size:12px;letter-spacing:1.4px;">VIP POWER PRO</div><div id="sw-timer" style="font-size:8.5px;letter-spacing:1.2px;color:var(--t-muted);font-weight:600;"></div></div>',
            '  <button id="sw-dock" style="background:rgba(255,255,255,.08);border:1px solid rgba(255,255,255,.14);color:var(--t-muted);width:26px;height:26px;border-radius:50%;cursor:pointer;font-size:13px;padding:0;">⤢</button>',
            '  <button id="sw-close" style="background:rgba(255,255,255,.08);border:1px solid rgba(255,255,255,.14);color:var(--t-muted);width:26px;height:26px;border-radius:50%;cursor:pointer;font-size:13px;padding:0;">−</button>',
            '</div>',
            '<div id="sw-body" style="padding:12px;max-height:520px;overflow-y:auto;">',
            '  <div style="display:flex;align-items:center;gap:8px;padding:4px 4px 10px;margin-bottom:6px;border-bottom:1px solid var(--t-border);">',
            '    <span style="font-size:9px;letter-spacing:1.6px;text-transform:uppercase;color:var(--t-muted);font-weight:700;">SIZE</span>',
            '    <input id="sw-size" type="range" min="75" max="140" step="5" value="' + Math.round(panelScale * 100) + '" style="flex:1;accent-color:var(--t-accent);" />',
            '    <span id="sw-size-val" style="font-size:10px;color:var(--t-muted);font-weight:700;min-width:32px;text-align:right;">' + Math.round(panelScale * 100) + '%</span>',
            '  </div>',
            '  <div style="margin-bottom:8px;padding-bottom:8px;border-bottom:1px solid var(--t-border);">',
            '    <div style="font-size:9px;letter-spacing:1.6px;text-transform:uppercase;color:var(--t-muted);font-weight:700;margin:8px 0 6px 4px;">SNAP DOWNLOAD</div>',
            '    <button id="sw-dl" style="width:100%;padding:11px 12px;border-radius:12px;border:1px solid var(--t-border);background:rgba(192,132,252,.14);color:var(--t-text);font-weight:700;font-size:12px;cursor:pointer;">⬇ Download current snap</button>',
            '  </div>',
            '  <div id="sw-rows"></div>',
            '  <div style="display:flex;flex-direction:column;gap:8px;margin:10px 0 14px;">',
            '    <button id="sw-img" style="width:100%;padding:12px 16px;border-radius:999px;border:none;background:linear-gradient(135deg,var(--t-accent),var(--t-accent2));color:#fff;font-weight:800;font-size:13px;cursor:pointer;">🚀 Send image as Snap</button>',
            '    <button id="sw-vid" style="width:100%;padding:12px 16px;border-radius:999px;border:none;background:linear-gradient(135deg,var(--t-accent2),var(--t-accent));color:#fff;font-weight:800;font-size:13px;cursor:pointer;">🎬 Send video as Snap</button>',
            '  </div>',
            '  <div style="border-top:1px solid var(--t-border);padding-top:12px;">',
            '    <div style="font-size:9px;letter-spacing:1.6px;text-transform:uppercase;color:var(--t-muted);font-weight:700;margin-bottom:8px;padding-left:4px;">THEME</div>',
            '    <div id="sw-themes" style="display:flex;flex-wrap:wrap;gap:8px;padding:2px 4px;"></div>',
            '  </div>',
            '</div>'
        ].join(';');
        document.documentElement.appendChild(panel);

        var style = document.createElement('style'); style.id = 'sw-panel-css';
        style.textContent = '#sw-panel .vip-row{display:flex;justify-content:space-between;align-items:center;padding:9px 14px;margin:5px 0;border-radius:999px;cursor:pointer;background:rgba(255,255,255,.035);border:1px solid transparent;transition:all .18s;}#sw-panel .vip-row:hover{background:rgba(255,255,255,.08);border-color:var(--t-border);}#sw-panel .vip-row.on{background:linear-gradient(90deg,rgba(192,132,252,.22),rgba(244,114,182,.1));border-color:var(--t-border);}#sw-panel .vip-label{font-weight:600;font-size:12px;letter-spacing:.2px;}#sw-panel .vip-toggle{width:38px;height:20px;border-radius:999px;background:rgba(255,255,255,.1);position:relative;transition:background .22s;flex-shrink:0;box-shadow:inset 0 1px 3px rgba(0,0,0,.4);}#sw-panel .vip-toggle::after{content:"";position:absolute;top:2px;left:2px;width:16px;height:16px;border-radius:50%;background:var(--t-muted);transition:transform .26s cubic-bezier(.22,1,.36,1),background .22s;box-shadow:0 1px 3px rgba(0,0,0,.35);}#sw-panel .vip-row.on .vip-toggle{background:linear-gradient(135deg,var(--t-accent),var(--t-accent2));box-shadow:0 0 12px -2px var(--t-accent);}#sw-panel .vip-row.on .vip-toggle::after{transform:translateX(18px);background:#fff;}#sw-panel .vip-theme-dot{width:26px;height:26px;border-radius:50%;cursor:pointer;border:2px solid transparent;transition:transform .14s,border-color .14s,box-shadow .14s;box-shadow:inset 0 1px 0 rgba(255,255,255,.35);}#sw-panel .vip-theme-dot:hover{transform:scale(1.12);}#sw-panel .vip-theme-dot.active{border-color:#fff;box-shadow:0 0 12px -2px currentColor,inset 0 1px 0 rgba(255,255,255,.5);transform:scale(1.08);}';
        document.head.appendChild(style);
        applyTheme(currentTheme);
        applyPanelGeometry(panel);

        var sizeSlider = panel.querySelector('#sw-size'), sizeVal = panel.querySelector('#sw-size-val');
        sizeSlider.addEventListener('input', function () { var pct = parseInt(sizeSlider.value, 10) || 100; panelScale = pct / 100; sizeVal.textContent = pct + '%'; gmSet('panel_scale', panelScale); applyPanelGeometry(panel); });

        var dockBtn = panel.querySelector('#sw-dock');
        dockBtn.textContent = PANEL_CORNER_LABELS[panelCorner];
        dockBtn.addEventListener('click', function () { var i = PANEL_CORNERS.indexOf(panelCorner); panelCorner = PANEL_CORNERS[(i + 1) % PANEL_CORNERS.length]; gmSet('panel_corner', panelCorner); applyPanelGeometry(panel); dockBtn.textContent = PANEL_CORNER_LABELS[panelCorner]; });

        panel.querySelector('#sw-close').addEventListener('click', function () { if (panelOpen) togglePanel(); });

        panel.querySelector('#sw-dl').addEventListener('click', function () { downloadOpenSnap(); });
        panel.querySelector('#sw-img').addEventListener('click', async function () {
            var file = await pickFile('image/*'); if (!file) return;
            try { await SnapEngine.armWithImage(file); var cam = findCameraButton(); if (cam) cam.click(); else toast('Camera button not found — open a chat first'); } catch (err) { toast('Image send error: ' + err.message); }
        });
        panel.querySelector('#sw-vid').addEventListener('click', async function () {
            var file = await pickFile('video/*'); if (!file) return;
            try { await SnapEngine.armWithVideo(file); var cam = findCameraButton(); if (cam) cam.click(); else toast('Camera button not found — open a chat first'); } catch (err) { toast('Video send error: ' + err.message); }
        });

        var rows = panel.querySelector('#sw-rows');
        var persisted = {};
        try { persisted = JSON.parse(gmGet('features_state', '{}')); } catch (e) {}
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

        var themeRow = panel.querySelector('#sw-themes');
        THEME_ORDER.forEach(function (key) {
            var t = THEMES[key]; if (!t) return;
            var dot = document.createElement('div'); dot.className = 'vip-theme-dot' + (currentTheme === key ? ' active' : ''); dot.dataset.theme = key;
            dot.style.background = 'radial-gradient(circle at 35% 30%, ' + t['--t-accent2'] + ', ' + t['--t-accent'] + ')';
            dot.style.color = t['--t-accent']; dot.title = key;
            dot.addEventListener('click', function () { applyTheme(key); });
            themeRow.appendChild(dot);
        });

        var timerEl = panel.querySelector('#sw-timer');
        function updateTimer() { if (!isLicenseValid()) { if (panel) panel.remove(); panelBuilt = false; showKeyGate(); return; } timerEl.textContent = 'TIME LEFT · ' + formatRemaining(remainingMs()); }
        updateTimer(); setInterval(updateTimer, 30000);

        var dlBtn = panel.querySelector('#sw-dl');
        function refreshDl() { dlBtn.disabled = !isSnapViewerOpen(); dlBtn.style.opacity = dlBtn.disabled ? '.45' : '1'; }
        refreshDl(); setInterval(refreshDl, 700);

        panelBuilt = true;
    }

    function togglePanel() {
        if (!panel) return;
        panelOpen = !panelOpen;
        if (panelOpen) {
            if (dim) { dim.style.opacity = '1'; dim.style.pointerEvents = 'auto'; }
            panel.style.transform = 'translateY(-50%) translateX(0)';
            panel.style.opacity = '1'; panel.style.pointerEvents = 'auto';
        } else {
            if (dim) { dim.style.opacity = '0'; dim.style.pointerEvents = 'none'; }
            panel.style.transform = 'translateY(-50%) translateX(320px)';
            panel.style.opacity = '0'; panel.style.pointerEvents = 'none';
        }
    }

    function boot() {
        if (isLicenseValid()) {
            setTimeout(function () { ensureFab(); }, 1500);
        } else {
            showKeyGate();
        }
    }
    if (document.readyState === 'complete' || document.readyState === 'interactive') { setTimeout(boot, 1500); }
    else { window.addEventListener('load', function () { setTimeout(boot, 1500); }); }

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
