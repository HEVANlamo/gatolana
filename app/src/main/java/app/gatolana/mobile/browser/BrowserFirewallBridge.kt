package app.gatolana.mobile.browser

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.http.SslError
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewAssetLoader
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.net.URI

/**
 * Strict whitelist of Solana provider methods permitted across the WebView <-> Native bridge.
 */
enum class BrowserRpcMethod(val wireName: String) {
    CONNECT("connect"),
    DISCONNECT("disconnect"),
    SIGN_MESSAGE("signMessage"),
    SIGN_IN("signIn"),
    SIGN_TRANSACTION("signTransaction"),
    SIGN_ALL_TRANSACTIONS("signAllTransactions"),
    SIGN_AND_SEND_TRANSACTION("signAndSendTransaction"),
    ;

    companion object {
        private val byName = entries.associateBy { it.wireName }

        fun fromWireName(name: String?): BrowserRpcMethod? =
            if (name == null) null else byName[name]
    }
}

data class TrustedOriginInfo(
    val origin: String,
    val host: String,
    val fullUrl: String,
)

data class BrowserBridgeRequest(
    val requestId: String,
    val method: BrowserRpcMethod,
    val params: JsonObject,
    val trustedOrigin: String,
    val trustedHost: String,
    val trustedUrl: String,
    val jsReportedOrigin: String? = null,
)

/**
 * Abstracts WebView main-thread URL reads and JS response evaluation so origin verification
 * and bridge dispatch remain deterministically testable on the JVM.
 */
interface BrowserWebViewHost {
    fun readCurrentUrlOnMainThread(onResult: (String?) -> Unit)
    fun dispatchResponseOnMainThread(responseJson: String)
}

class AndroidWebViewBridgeHost(
    private val webView: WebView,
    private val mainHandler: Handler = Handler(Looper.getMainLooper()),
) : BrowserWebViewHost {

    override fun readCurrentUrlOnMainThread(onResult: (String?) -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            onResult(webView.url)
        } else {
            mainHandler.post { onResult(webView.url) }
        }
    }

    override fun dispatchResponseOnMainThread(responseJson: String) {
        val escaped = responseJson
            .replace("\u2028", "\\u2028")
            .replace("\u2029", "\\u2029")
        val script = "window.${SolanaProviderJs.RESPONSE_CALLBACK_FN}($escaped);"
        val runEval = Runnable {
            webView.evaluateJavascript(script, null)
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            runEval.run()
        } else {
            mainHandler.post(runEval)
        }
    }
}

/**
 * Least-privilege `@JavascriptInterface` bridge between WebView pages and native Gatolana.
 *
 * Security invariants:
 * - Exposes ONLY ONE `@JavascriptInterface` method: [postMessage].
 * - Rejects any wallet method outside [BrowserRpcMethod].
 * - Whitelists [ROUTE_CHECK_METHOD] strictly as a read-only navigation inspection hook
 *   that NEVER invokes wallet signing or [onValidatedRequest].
 * - NEVER trusts any origin string reported by JS; reads the active URL strictly from
 *   [BrowserWebViewHost.readCurrentUrlOnMainThread] (`webView.url` on the Android main thread).
 */
class BrowserFirewallBridge(
    private val webViewHost: BrowserWebViewHost,
    private val onValidatedRequest: (BrowserBridgeRequest) -> Unit,
    private val onSpaRouteCandidate: ((String) -> Unit)?,
) {
    constructor(
        webViewHost: BrowserWebViewHost,
        onValidatedRequest: (BrowserBridgeRequest) -> Unit,
    ) : this(
        webViewHost = webViewHost,
        onValidatedRequest = onValidatedRequest,
        onSpaRouteCandidate = null,
    )

    constructor(
        webView: WebView,
        onValidatedRequest: (BrowserBridgeRequest) -> Unit,
    ) : this(
        webViewHost = AndroidWebViewBridgeHost(webView),
        onValidatedRequest = onValidatedRequest,
        onSpaRouteCandidate = null,
    )

    constructor(
        webView: WebView,
        onValidatedRequest: (BrowserBridgeRequest) -> Unit,
        onSpaRouteCandidate: ((String) -> Unit)?,
    ) : this(
        webViewHost = AndroidWebViewBridgeHost(webView),
        onValidatedRequest = onValidatedRequest,
        onSpaRouteCandidate = onSpaRouteCandidate,
    )

    @JavascriptInterface
    fun postMessage(requestJson: String) {
        if (requestJson.length > MAX_REQUEST_CHARS) {
            sendError(requestId = UNKNOWN_REQUEST_ID, code = ERROR_INVALID_REQUEST, message = "Request payload exceeds size limit.")
            return
        }

        val root = runCatching { json.parseToJsonElement(requestJson).jsonObject }.getOrNull()
        if (root == null) {
            sendError(requestId = UNKNOWN_REQUEST_ID, code = ERROR_PARSE, message = "Malformed JSON bridge payload.")
            return
        }

        val methodName = root["method"]?.jsonPrimitive?.contentOrNull
        if (methodName == ROUTE_CHECK_METHOD) {
            handleSpaRouteCheck(root)
            return
        }

        val requestId = root["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        if (requestId == null) {
            sendError(requestId = UNKNOWN_REQUEST_ID, code = ERROR_INVALID_REQUEST, message = "Missing request id.")
            return
        }

        val method = BrowserRpcMethod.fromWireName(methodName)
        if (method == null) {
            sendError(
                requestId = requestId,
                code = ERROR_METHOD_NOT_FOUND,
                message = "Method not allowed: ${methodName ?: "null"}",
            )
            return
        }

        val params = runCatching { root["params"]?.jsonObject }.getOrNull() ?: buildJsonObject {}
        val jsReportedOrigin = root["origin"]?.jsonPrimitive?.contentOrNull
            ?: params["origin"]?.jsonPrimitive?.contentOrNull

        webViewHost.readCurrentUrlOnMainThread { activeUrl ->
            val trustedOrigin = extractTrustedOrigin(activeUrl)
            if (trustedOrigin == null) {
                sendError(
                    requestId = requestId,
                    code = ERROR_UNTRUSTED_ORIGIN,
                    message = "Untrusted or non-HTTPS active page origin.",
                )
                return@readCurrentUrlOnMainThread
            }

            onValidatedRequest(
                BrowserBridgeRequest(
                    requestId = requestId,
                    method = method,
                    params = params,
                    trustedOrigin = trustedOrigin.origin,
                    trustedHost = trustedOrigin.host,
                    trustedUrl = trustedOrigin.fullUrl,
                    jsReportedOrigin = jsReportedOrigin,
                ),
            )
        }
    }

    private fun handleSpaRouteCheck(root: JsonObject) {
        val callback = onSpaRouteCandidate ?: return
        val params = runCatching { root["params"]?.jsonObject }.getOrNull() ?: return
        val rawCandidate = params["url"]?.jsonPrimitive?.contentOrNull?.trim()
            ?.takeIf { it.isNotEmpty() && it.length <= MAX_ROUTE_URL_CHARS }
            ?: return

        webViewHost.readCurrentUrlOnMainThread { activeUrl ->
            val trustedOrigin = extractTrustedOrigin(activeUrl) ?: return@readCurrentUrlOnMainThread
            val resolvedUrl = resolveSpaCandidateUrl(trustedOrigin.fullUrl, rawCandidate)
                ?: return@readCurrentUrlOnMainThread
            if (extractTrustedOrigin(resolvedUrl) != null) {
                callback(resolvedUrl)
            }
        }
    }

    fun sendSuccess(requestId: String, result: JsonElement) {
        val payload = buildJsonObject {
            put("id", JsonPrimitive(requestId))
            put("result", result)
        }
        webViewHost.dispatchResponseOnMainThread(payload.toString())
    }

    fun sendError(requestId: String, code: Int, message: String) {
        val payload = buildJsonObject {
            put("id", JsonPrimitive(requestId))
            put(
                "error",
                buildJsonObject {
                    put("code", code)
                    put("message", message)
                },
            )
        }
        webViewHost.dispatchResponseOnMainThread(payload.toString())
    }

    companion object {
        const val APP_ASSETS_DOMAIN = "appassets.androidplatform.net"
        const val DEMO_DAPP_URL = "https://$APP_ASSETS_DOMAIN/assets/demo_dapp.html"
        const val ROUTE_CHECK_METHOD = SolanaProviderJs.ROUTE_CHECK_METHOD

        const val MAX_REQUEST_CHARS = 256 * 1024
        const val MAX_ROUTE_URL_CHARS = 4 * 1024
        const val UNKNOWN_REQUEST_ID = "unknown"

        const val ERROR_USER_REJECTED = 4001
        const val ERROR_RESOURCE_BUSY = -32002
        const val ERROR_PARSE = -32700
        const val ERROR_INVALID_REQUEST = -32600
        const val ERROR_METHOD_NOT_FOUND = -32601
        const val ERROR_INVALID_PARAMS = -32602
        const val ERROR_UNTRUSTED_ORIGIN = -32603

        private const val LOG_TAG = "BrowserFirewallBridge"

        private val json = Json { ignoreUnknownKeys = true }
        private val WV_SEMICOLON_CLOSE_REGEX = Regex(";\\s*wv\\s*\\)", RegexOption.IGNORE_CASE)
        private val WV_SPACE_CLOSE_REGEX = Regex("\\s+wv\\s*\\)", RegexOption.IGNORE_CASE)
        private val WV_MIDDLE_TOKEN_REGEX = Regex(";\\s*wv\\s*;", RegexOption.IGNORE_CASE)
        private val MULTI_SPACE_REGEX = Regex("\\s{2,}")

        /**
         * Strips Android WebView's `wv` token from a mobile User-Agent string so sites do not
         * serve degraded or blocked WebView stubs.
         */
        fun sanitizeMobileUserAgent(ua: String): String {
            if (ua.isBlank()) return ua.trim()
            return ua
                .replace(WV_SEMICOLON_CLOSE_REGEX, ")")
                .replace(WV_SPACE_CLOSE_REGEX, ")")
                .replace(WV_MIDDLE_TOKEN_REGEX, ";")
                .replace(MULTI_SPACE_REGEX, " ")
                .trim()
        }

        internal fun isBenignInPlaceNavigation(currentUrl: String?, targetUrl: String): Boolean {
            if (
                targetUrl.equals("about:blank", ignoreCase = true) ||
                targetUrl.equals("about:srcdoc", ignoreCase = true)
            ) {
                return true
            }
            val current = currentUrl?.trim()?.takeIf { it.isNotEmpty() } ?: return false
            if (!targetUrl.contains('#')) return false
            val currentBase = current.substringBefore('#')
            val targetBase = targetUrl.substringBefore('#')
            return currentBase.isNotEmpty() && currentBase == targetBase
        }

        internal fun resolveSpaCandidateUrl(baseUrl: String, candidate: String): String? {
            val trimmed = candidate.trim()
            if (trimmed.isEmpty()) return null
            val lower = trimmed.lowercase()
            if (
                lower.startsWith("javascript:") ||
                lower.startsWith("file:") ||
                lower.startsWith("content:") ||
                lower.startsWith("data:") ||
                lower.startsWith("about:") ||
                lower.startsWith("intent:")
            ) {
                return null
            }
            return runCatching {
                URI(baseUrl).resolve(trimmed).toString().takeIf { it.isNotBlank() }
            }.getOrNull()
        }

        /**
         * Extracts the canonical `https://host[:port]` origin from [url].
         * Returns null for `file://`, `content://`, `javascript:`, `data:`, `about:`, `http://`, or blank URLs.
         */
        fun extractTrustedOrigin(url: String?): TrustedOriginInfo? {
            val raw = url?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val parsed = runCatching { URI(raw) }.getOrNull() ?: return null
            val scheme = parsed.scheme ?: return null
            if (!scheme.equals("https", ignoreCase = true)) {
                return null
            }
            val host = parsed.host?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
            val portSuffix = if (parsed.port != -1 && parsed.port != 443) ":${parsed.port}" else ""
            return TrustedOriginInfo(
                origin = "https://$host$portSuffix",
                host = host,
                fullUrl = raw,
            )
        }

        fun createAssetLoader(context: Context): WebViewAssetLoader =
            WebViewAssetLoader.Builder()
                .setDomain(APP_ASSETS_DOMAIN)
                .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(context))
                .build()

        @SuppressLint("SetJavaScriptEnabled")
        @Suppress("DEPRECATION")
        fun configureHardenedWebView(
            webView: WebView,
            bridge: BrowserFirewallBridge,
        ) {
            webView.layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            webView.setBackgroundColor(Color.WHITE)
            CookieManager.getInstance().apply {
                setAcceptCookie(true)
                setAcceptThirdPartyCookies(webView, true)
            }
            webView.settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                databaseEnabled = true
                loadWithOverviewMode = true
                useWideViewPort = true
                cacheMode = WebSettings.LOAD_DEFAULT
                mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                mediaPlaybackRequiresUserGesture = false
                allowFileAccess = false
                allowContentAccess = false
                allowFileAccessFromFileURLs = false
                allowUniversalAccessFromFileURLs = false
                javaScriptCanOpenWindowsAutomatically = false
                setSupportMultipleWindows(false)
                safeBrowsingEnabled = true
                val currentUa = userAgentString
                if (!currentUa.isNullOrBlank()) {
                    userAgentString = sanitizeMobileUserAgent(currentUa)
                }
            }
            webView.removeJavascriptInterface(SolanaProviderJs.NATIVE_BRIDGE_NAME)
            webView.addJavascriptInterface(bridge, SolanaProviderJs.NATIVE_BRIDGE_NAME)
        }

        fun createHardenedWebViewClient(
            assetLoader: WebViewAssetLoader,
            initialPublicKeyProvider: () -> String?,
            initialChainProvider: () -> String,
            onUrlChanged: (String?) -> Unit,
            shouldAllowNavigation: (String) -> Boolean = { url -> extractTrustedOrigin(url) != null },
            onVisitedHistoryUpdated: ((url: String?, isReload: Boolean) -> Unit)? = null,
            onPageFinishedCallback: ((String?) -> Unit)? = null,
            onPageError: ((url: String?, errorCode: Int, description: String) -> Unit)? = null,
            onRenderProcessGoneCallback: (() -> Unit)? = null,
        ): WebViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(
                view: WebView,
                request: WebResourceRequest,
            ): WebResourceResponse? = assetLoader.shouldInterceptRequest(request.url)

            override fun shouldOverrideUrlLoading(
                view: WebView,
                request: WebResourceRequest,
            ): Boolean {
                if (!request.isForMainFrame) return false
                val targetUrl = request.url?.toString()?.trim() ?: return false
                if (isBenignInPlaceNavigation(runCatching { view.url }.getOrNull(), targetUrl)) {
                    return false
                }
                return !shouldAllowNavigation(targetUrl)
            }

            @Deprecated("Deprecated in Java")
            @Suppress("OVERRIDE_DEPRECATION")
            override fun shouldOverrideUrlLoading(
                view: WebView,
                url: String?,
            ): Boolean {
                val targetUrl = url?.trim() ?: return false
                if (isBenignInPlaceNavigation(runCatching { view.url }.getOrNull(), targetUrl)) {
                    return false
                }
                return !shouldAllowNavigation(targetUrl)
            }

            override fun doUpdateVisitedHistory(
                view: WebView,
                url: String?,
                isReload: Boolean,
            ) {
                super.doUpdateVisitedHistory(view, url, isReload)
                onVisitedHistoryUpdated?.invoke(url, isReload)
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                super.onPageStarted(view, url, favicon)
                onUrlChanged(url)
                if (extractTrustedOrigin(url) != null) {
                    injectProvider(view)
                }
            }

            override fun onPageFinished(view: WebView, url: String?) {
                super.onPageFinished(view, url)
                onUrlChanged(url)
                if (extractTrustedOrigin(url) != null) {
                    injectProvider(view)
                }
                onPageFinishedCallback?.invoke(url)
            }

            override fun onReceivedError(
                view: WebView,
                request: WebResourceRequest,
                error: WebResourceError,
            ) {
                super.onReceivedError(view, request, error)
                if (request.isForMainFrame) {
                    onPageError?.invoke(
                        request.url?.toString(),
                        error.errorCode,
                        error.description?.toString().orEmpty(),
                    )
                }
            }

            override fun onReceivedSslError(
                view: WebView,
                handler: SslErrorHandler,
                error: SslError,
            ) {
                handler.cancel()
                val sslReason = when (error.primaryError) {
                    SslError.SSL_EXPIRED -> "SSL certificate expired"
                    SslError.SSL_IDMISMATCH -> "SSL hostname mismatch"
                    SslError.SSL_NOTYETVALID -> "SSL certificate not yet valid"
                    SslError.SSL_UNTRUSTED -> "SSL certificate untrusted"
                    SslError.SSL_DATE_INVALID -> "SSL certificate date invalid"
                    else -> "SSL handshake failed"
                }
                onPageError?.invoke(
                    error.url ?: runCatching { view.url }.getOrNull(),
                    ERROR_FAILED_SSL_HANDSHAKE,
                    sslReason,
                )
            }

            override fun onRenderProcessGone(
                view: WebView?,
                detail: RenderProcessGoneDetail?,
            ): Boolean {
                runCatching {
                    Log.w(
                        LOG_TAG,
                        "WebView render process gone (didCrash=${detail?.didCrash()}, priority=${detail?.rendererPriorityAtExit()})",
                    )
                }
                runCatching { view?.stopLoading() }
                onRenderProcessGoneCallback?.invoke()
                return true
            }

            private fun injectProvider(view: WebView) {
                val script = SolanaProviderJs.buildInjectionScript(
                    initialPublicKeyBase58 = initialPublicKeyProvider(),
                    initialChain = initialChainProvider(),
                )
                view.evaluateJavascript(script, null)
            }
        }
    }
}
