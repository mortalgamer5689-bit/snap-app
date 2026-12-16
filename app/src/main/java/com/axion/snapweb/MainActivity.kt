// language: Kotlin, file: app/src/main/java/com/axion/snapweb/MainActivity.kt
// Single-purpose Snap Web app — engine-level zoom disabled (no pinch, no double-tap,
// no browser auto-zoom-on-tap), custom zoom via WebSettings.textZoom, download bridge.
// No search, no tabs, no history. One URL: web.snapchat.com.
package com.axion.snapweb

import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {

    private lateinit var web: WebView
    private lateinit var prefs: android.content.SharedPreferences

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences("snapweb", MODE_PRIVATE)

        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        window.decorView.systemUiVisibility =
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
            View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION

        web = WebView(this).apply {
            setBackgroundColor(Color.BLACK)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        setContentView(web)

        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            mediaPlaybackRequiresUserGesture = false
            allowFileAccess = true
            allowContentAccess = true

            // ── The auto-zoom fix: disable at the engine level ──
            setSupportZoom(false)
            builtInZoomControls = false
            displayZoomControls = false
            useWideViewPort = true
            loadWithOverviewMode = true
            textZoom = prefs.getInt("zoom", 100)
            // ────────────────────────────────────────────────────

            cacheMode = WebSettings.LOAD_DEFAULT
            userAgentString = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) " +
                "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/135.0.0.0 Safari/537.36"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            }
        }
        web.setInitialScale(100)
        web.setLayerType(View.LAYER_TYPE_HARDWARE, null)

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
                        val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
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
            fun downloadUrl(url: String, filename: String) {
                runOnUiThread {
                    try {
                        val req = DownloadManager.Request(Uri.parse(url))
                        req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                        req.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, filename)
                        (getSystemService(DOWNLOAD_SERVICE) as DownloadManager).enqueue(req)
                    } catch (e: Exception) {
                        Toast.makeText(this@MainActivity, "Download failed: ${e.message}", Toast.LENGTH_SHORT).show()
                    }
                }
            }

            @JavascriptInterface
            fun getSavedZoom(): Int = prefs.getInt("zoom", 100)

            @JavascriptInterface
            fun saveZoom(pct: Int) {
                prefs.edit().putInt("zoom", pct).apply()
                runOnUiThread {
                    try { web.settings.textZoom = pct } catch (_: Exception) {}
                }
            }

            @JavascriptInterface
            fun requestBack() { runOnUiThread { handleBack() } }

            @JavascriptInterface
            fun exitApp() { runOnUiThread { finish() } }
        }, "SnapNative")

        web.setDownloadListener { url, _, _, _, _ ->
            try {
                val req = DownloadManager.Request(Uri.parse(url))
                req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                req.setDestinationInExternalPublicDir(
                    Environment.DIRECTORY_DOWNLOADS,
                    "snap_" + System.currentTimeMillis() + ".bin"
                )
                (getSystemService(DOWNLOAD_SERVICE) as DownloadManager).enqueue(req)
            } catch (_: Exception) {}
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
                view.evaluateJavascript(BRIDGE_JS, null)
            }
        }

        web.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest) {
                request.grant(request.resources)
            }
        }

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

    // ── CSS: kill pinch / touch zoom, keep scroll ─────────────────────────
    var css = document.createElement('style');
    css.id = 'snapweb-css';
    css.textContent = [
        'html,body{touch-action:manipulation!important;overscroll-behavior:none!important;-webkit-text-size-adjust:100%!important;}',
        'img,video,canvas{touch-action:pan-x pan-y!important;}',
        'input,textarea,[contenteditable="true"]{touch-action:manipulation!important;font-size:16px!important;}'
    ].join('\n');
    document.head.appendChild(css);

    // ── Gesture + wheel + key suppression ─────────────────────────────────
    ['gesturestart','gesturechange','gestureend'].forEach(function (ev) {
        document.addEventListener(ev, function (e) { e.preventDefault(); }, { passive: false });
    });
    document.addEventListener('dblclick', function (e) { e.preventDefault(); }, { passive: false });
    window.addEventListener('wheel', function (e) { if (e.ctrlKey) e.preventDefault(); }, { passive: false });
    window.addEventListener('keydown', function (e) {
        if ((e.ctrlKey || e.metaKey) && (e.key === '+' || e.key === '=' || e.key === '-' || e.key === '_' || e.key === '0')) e.preventDefault();
    }, { capture: true, passive: false });

    // ── Toast ─────────────────────────────────────────────────────────────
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

    // ── Floating mini panel: zoom +/- and fit ─────────────────────────────
    function buildPanel() {
        if (document.getElementById('sw-panel')) return;
        var p = document.createElement('div');
        p.id = 'sw-panel';
        p.style.cssText = 'position:fixed;top:16px;right:16px;z-index:2147483646;display:flex;flex-direction:column;gap:6px;font-family:-apple-system,Roboto,sans-serif;';
        var zoom = 100;
        try { zoom = SnapNative.getSavedZoom(); } catch (e) { zoom = 100; }

        function mkBtn(label, cb) {
            var b = document.createElement('button');
            b.textContent = label;
            b.style.cssText = 'width:44px;height:44px;border-radius:50%;border:1px solid rgba(192,132,252,.5);background:rgba(20,16,30,.85);color:#fff;font-size:16px;font-weight:700;cursor:pointer;box-shadow:0 4px 14px rgba(0,0,0,.5);';
            b.addEventListener('click', cb);
            return b;
        }
        var val = document.createElement('div');
        val.textContent = zoom + '%';
        val.style.cssText = 'width:44px;text-align:center;color:#f5f3ff;font-size:11px;font-weight:700;background:rgba(20,16,30,.85);border-radius:8px;padding:4px 0;border:1px solid rgba(192,132,252,.3);';

        function setZoom(n) {
            n = Math.max(50, Math.min(250, n));
            zoom = n;
            val.textContent = n + '%';
            try { SnapNative.saveZoom(n); } catch (e) {}
        }

        p.appendChild(mkBtn('+', function () { setZoom(zoom + 10); }));
        p.appendChild(val);
        p.appendChild(mkBtn('−', function () { setZoom(zoom - 10); }));
        p.appendChild(mkBtn('⤢', function () { setZoom(100); toast('Zoom reset'); }));
        document.documentElement.appendChild(p);
    }
    setTimeout(buildPanel, 1200);

    // ── Download current snap ─────────────────────────────────────────────
    function findSnapMedia() {
        var all = Array.prototype.slice.call(document.querySelectorAll('video,img'));
        var vh = window.innerHeight;
        var best = null, bestArea = 0;
        for (var i = 0; i < all.length; i++) {
            var el = all[i];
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

    var dlBtn = null;
    function refreshDlBtn() {
        var open = !!findSnapMedia();
        if (open && !dlBtn) {
            dlBtn = document.createElement('button');
            dlBtn.id = 'sw-dl-btn';
            dlBtn.textContent = '⬇';
            dlBtn.style.cssText = 'position:fixed;top:16px;right:70px;z-index:2147483646;width:44px;height:44px;border-radius:50%;border:none;background:linear-gradient(135deg,#c084fc,#f472b6);color:#fff;font-size:18px;cursor:pointer;box-shadow:0 4px 14px rgba(0,0,0,.5);';
            dlBtn.addEventListener('click', saveCurrentSnap);
            document.documentElement.appendChild(dlBtn);
        } else if (!open && dlBtn) {
            dlBtn.remove(); dlBtn = null;
        }
    }
    setInterval(refreshDlBtn, 500);

    // ── Back handling ─────────────────────────────────────────────────────
    window.__snapNav = {
        back: function () {
            var backBtn = document.querySelector('button[aria-label*="back" i], [data-testid*="back"], [aria-label*="Back"]');
            if (backBtn) { backBtn.click(); return true; }
            return false;
        }
    };
})();
"""
    }
}
