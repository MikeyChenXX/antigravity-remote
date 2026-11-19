package com.jiannuoc.antigravityremote

import android.annotation.SuppressLint
import android.net.http.SslError
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import androidx.appcompat.app.AppCompatActivity
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Ephemeral on-demand WebView bottom sheet used STRICTLY for:
 * 1) Desktop Google OAuth sign-in (`/__agy/signin` or external OAuth URL)
 * 2) Local Web Sidecar preview (`/__agy/sidecar/<port>/`)
 *
 * Destroyed immediately on dismiss; NEVER runs persistently in background.
 */
object DedicatedWebSheet {

    @SuppressLint("SetJavaScriptEnabled")
    fun show(
        activity: AppCompatActivity,
        scope: CoroutineScope,
        tunnelState: TunnelState,
        title: String,
        subtitle: String,
        targetUrlOrPath: String,
        useTunnelProxy: Boolean = true,
        interceptOAuthCallback: Boolean = false,
        onToast: (String) -> Unit = {},
        onDismissed: () -> Unit = {}
    ) {
        val dialog = BottomSheetDialog(activity)
        val fullUrl = if (
            targetUrlOrPath.startsWith("http://", ignoreCase = true) ||
            targetUrlOrPath.startsWith("https://", ignoreCase = true)
        ) {
            targetUrlOrPath
        } else {
            val base = tunnelState.targetUrl.trimEnd('/')
            val path = if (targetUrlOrPath.startsWith("/")) targetUrlOrPath else "/$targetUrlOrPath"
            base + path
        }

        val (root, body) = AgyStyle.createSheetShell(
            context = activity,
            title = title,
            subtitle = subtitle,
            rightActionLabel = "关闭",
            onRightAction = { dialog.dismiss() }
        )
        body.setPadding(0, 0, 0, 0)

        val progress = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = false
            max = 100
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                AgyStyle.dp(activity, 3)
            )
        }
        body.addView(progress)

        val webContainer = FrameLayout(activity).apply {
            val heightPx = (activity.resources.displayMetrics.heightPixels * 0.78f).toInt()
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, heightPx)
        }
        val webView = WebView(activity).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.databaseEnabled = true
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
        }
        webContainer.addView(webView)
        body.addView(webContainer)

        val base = tunnelState.targetUrl.trimEnd('/')
        val sessionCookie = AgyApiClient.currentSessionCookie()
        if (sessionCookie.isNotBlank()) {
            runCatching {
                val cm = CookieManager.getInstance()
                cm.setAcceptCookie(true)
                cm.setAcceptThirdPartyCookies(webView, true)
                cm.setCookie(base, "$sessionCookie; Path=/; Secure")
                cm.flush()
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                progress.progress = newProgress
                progress.visibility = if (newProgress >= 100) View.GONE else View.VISIBLE
            }
        }

        val expectedHost = runCatching { android.net.Uri.parse(base).host.orEmpty() }.getOrDefault("")
        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val urlStr = request?.url?.toString().orEmpty()
                if (interceptOAuthCallback && isLocalhostOAuthCallback(urlStr)) {
                    scope.launch {
                        AgyApiClient.submitOAuthCallback(tunnelState, urlStr)
                            .onSuccess {
                                onToast("已将 OAuth 回调提交至桌面端")
                                dialog.dismiss()
                            }
                            .onFailure { err ->
                                onToast("回调投递失败：${err.message}")
                            }
                    }
                    return true
                }
                return false
            }

            override fun onReceivedSslError(view: WebView?, handler: SslErrorHandler?, error: SslError?) {
                val urlHost = runCatching { android.net.Uri.parse(error?.url.orEmpty()).host }.getOrNull()
                val ok = TunnelRepository.verifySslCertAgainstRootPem(
                    sslCert = error?.certificate,
                    expectedHost = urlHost ?: expectedHost,
                    rootCaPem = tunnelState.rootCaPem
                )
                if (ok) handler?.proceed() else handler?.cancel()
            }
        }

        dialog.setContentView(root)
        dialog.setOnShowListener {
            val sheet = dialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
            if (sheet != null) {
                BottomSheetBehavior.from(sheet).apply {
                    state = BottomSheetBehavior.STATE_EXPANDED
                    skipCollapsed = true
                }
            }
        }

        dialog.setOnDismissListener {
            runCatching {
                webView.stopLoading()
                webView.loadUrl("about:blank")
                webContainer.removeAllViews()
                webView.destroy()
            }
            if (useTunnelProxy && WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
                runCatching {
                    ProxyController.getInstance().clearProxyOverride({ it.run() }, {})
                }
            }
            onDismissed()
        }

        val loadAction = { webView.loadUrl(fullUrl) }
        if (useTunnelProxy && tunnelState.socksPort > 0 && WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
            val proxyConfig = ProxyConfig.Builder()
                .addProxyRule("socks5://127.0.0.1:${tunnelState.socksPort}")
                .build()
            ProxyController.getInstance().setProxyOverride(proxyConfig, { it.run() }, loadAction)
        } else {
            loadAction()
        }

        dialog.show()
    }

    private fun isLocalhostOAuthCallback(url: String): Boolean {
        val low = url.lowercase()
        return (low.startsWith("http://localhost:") || low.startsWith("http://127.0.0.1:")) &&
            (low.contains("code=") || low.contains("oauth") || low.contains("callback"))
    }
}
