/* HexDreams IRC — GPL-3.0-or-later. */
package com.boxlabs.hexdroid

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color
import android.net.http.SslError
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.*
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.addCallback

/** Private OAuth window; no JavaScript bridge, file access, password interception or IRC engine. */
class PhotoLoginActivity: ComponentActivity() {
    companion object { private var profileInitialized=false }
    private var web: WebView?=null
    private var finished=false
    private val handler=Handler(Looper.getMainLooper())
    private val timeout=Runnable { complete(error="El inicio de sesión web expiró. Volvé a intentarlo.") }
    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val state=intent.getStringExtra("state").orEmpty()
        val address=runCatching { photoAuthorizationUrl(state) }.getOrNull()
        if (address==null) { complete(error="Solicitud de cuenta no válida.");return }
        if (Build.VERSION.SDK_INT>=28 && !profileInitialized) {
            WebView.setDataDirectorySuffix("photo_login");profileInitialized=true
        }
        WebView.setWebContentsDebuggingEnabled(false)
        val layout=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL;setBackgroundColor(Color.WHITE) }
        val toolbar=LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL }
        toolbar.addView(TextView(this).apply { text="Cuenta web · ChateaGratis";setTextColor(Color.BLACK);textSize=17f;setPadding(16,12,8,12) },
            LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1f))
        toolbar.addView(Button(this).apply { text="Cerrar";setOnClickListener { complete() } })
        layout.addView(toolbar)
        val browser=WebView(this);web=browser
        with(browser.settings) {
            javaScriptEnabled=true;domStorageEnabled=true
            allowFileAccess=false;allowContentAccess=false;setGeolocationEnabled(false)
            javaScriptCanOpenWindowsAutomatically=false;setSupportMultipleWindows(false)
            mixedContentMode=WebSettings.MIXED_CONTENT_NEVER_ALLOW
            mediaPlaybackRequiresUserGesture=true
        }
        browser.setDownloadListener { _,_,_,_,_ -> }
        browser.webChromeClient=object: WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest) { request.deny() }
            override fun onConsoleMessage(message: ConsoleMessage?): Boolean = true
            override fun onGeolocationPermissionsShowPrompt(origin: String?,callback: GeolocationPermissions.Callback?) {
                callback?.invoke(origin,false,false)
            }
        }
        fun navigate(url: String): Boolean {
            if (photoCallbackMatches(url)) {
                val token=photoCallbackToken(url,state)
                if (token==null) complete(error="El servicio no pudo confirmar el inicio de sesión.")
                else complete(token=token)
                return true
            }
            return !photoLoginNavigation(url)
        }
        browser.webViewClient=object: WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView,request: WebResourceRequest): Boolean =
                if (request.isForMainFrame) navigate(request.url.toString())
                else !photoLoginSubframe(request.url.toString())
            override fun onPageStarted(view: WebView,url: String,favicon: android.graphics.Bitmap?) {
                if (navigate(url)) view.stopLoading()
            }
            // OAuth can update only the fragment: onPageStarted is not called then.
            override fun doUpdateVisitedHistory(view: WebView,url: String,isReload: Boolean) {
                if (navigate(url)) view.stopLoading()
            }
            override fun onReceivedSslError(view: WebView,handler: SslErrorHandler,error: SslError) {
                handler.cancel();complete(error="No se pudo verificar el certificado del servicio de cuentas.")
            }
            override fun onReceivedError(view: WebView,request: WebResourceRequest,error: WebResourceError) {
                if (request.isForMainFrame) complete(error="No se pudo abrir el servicio de cuentas. Revisá la conexión.")
            }
        }
        CookieManager.getInstance().setAcceptThirdPartyCookies(browser,false)
        layout.addView(browser,LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,0,1f))
        if (Build.VERSION.SDK_INT>=30) layout.setOnApplyWindowInsetsListener { view,insets ->
            val bars=insets.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout() or android.view.WindowInsets.Type.ime())
            view.setPadding(bars.left,bars.top,bars.right,bars.bottom);insets
        }
        setContentView(layout)
        onBackPressedDispatcher.addCallback(this) { complete() }
        handler.postDelayed(timeout,300_000)
        // Android 9+ uses this login-only process/data directory. Do not clear another
        // WebView's cookies on Android 8, where profile isolation is unavailable.
        if (Build.VERSION.SDK_INT>=28) CookieManager.getInstance().removeAllCookies { if (!finished) browser.loadUrl(address) }
        else browser.loadUrl(address)
    }
    private fun complete(token: String?=null,error: String?=null) {
        if (finished) return
        finished=true;handler.removeCallbacks(timeout)
        if (token!=null || error!=null) {
            setResult(if (token!=null) RESULT_OK else RESULT_CANCELED,Intent().apply {
                putExtra("state",intent.getStringExtra("state"))
                token?.let { putExtra("token",it) };error?.let { putExtra("error",it) }
            })
        } else setResult(RESULT_CANCELED)
        finish()
    }
    override fun onDestroy() {
        handler.removeCallbacks(timeout)
        web?.apply {
            stopLoading();(parent as? ViewGroup)?.removeView(this)
            if (Build.VERSION.SDK_INT>=28) {
                clearHistory();clearCache(true)
                WebStorage.getInstance().deleteAllData()
                CookieManager.getInstance().removeAllCookies(null)
            }
            webChromeClient=null;destroy()
        };web=null
        super.onDestroy()
    }
}
