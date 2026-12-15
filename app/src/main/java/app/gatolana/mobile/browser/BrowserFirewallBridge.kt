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
import androidx.webkit.UserAgentMetadata
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.net.IDN
import java.net.URI
import java.net.URLDecoder
import java.util.Collections
import java.util.WeakHashMap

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
        val readUrl = Runnable {
            val currentUrl = runCatching { webView.url }.getOrNull()
            onResult(currentUrl)
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            readUrl.run()
        } else {
            mainHandler.post(readUrl)
        }
    }

    override fun dispatchResponseOnMainThread(responseJson: String) {
        val escaped = responseJson
            .replace("\u2028", "\\u2028")
            .replace("\u2029", "\\u2029")
        val script =
            "if(typeof window.${SolanaProviderJs.RESPONSE_CALLBACK_FN}==='function'){window.${SolanaProviderJs.RESPONSE_CALLBACK_FN}($escaped);}"
        val runEval = Runnable {
            runCatching { webView.evaluateJavascript(script, null) }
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
        private val WEBVIEW_VERSION_BEFORE_CHROME_REGEX =
            Regex("\\bVersion/\\d+(?:\\.\\d+)*\\s+(?=Chrome/)", RegexOption.IGNORE_CASE)
        private val MULTI_SPACE_REGEX = Regex("\\s{2,}")

        private val documentStartInstalledViews: MutableMap<WebView, Boolean> =
            Collections.synchronizedMap(WeakHashMap())

        private val SOLANA_DOCUMENT_START_HOSTS: Set<String> = linkedSetOf(
            *SolanaProviderJs.SPA_OBSERVER_HOSTS.toTypedArray(),
            "kamino.finance",
            "tensor.trade",
            "drift.trade",
            "sanctum.so",
            "magiceden.io",
            "marginfi.com",
        )

        private val SOLANA_DOCUMENT_START_ORIGIN_RULES: Set<String> = buildSet {
            for (host in SOLANA_DOCUMENT_START_HOSTS) {
                add("https://$host")
                add("https://*.$host")
            }
        }

        private val DEMO_DAPP_DOCUMENT_START_ORIGIN_RULES: Set<String> =
            setOf("https://$APP_ASSETS_DOMAIN")

        /**
         * Pure Web2 media/news/auth and Cloudflare challenge hosts that must never receive
         * `window.solana` / `window.gatolana` injection or `window` mutation.
         */
        private val NO_PROVIDER_INJECTION_HOSTS: Set<String> = setOf(
            "challenges.cloudflare.com",
            "turnstile.cloudflare.com",
            "cloudflare.com",
            "youtube.com",
            "youtu.be",
            "google.com",
            "gstatic.com",
            "googleapis.com",
            "bbc.com",
            "bbc.co.uk",
            "facebook.com",
            "fb.com",
            "instagram.com",
            "x.com",
            "twitter.com",
            "wikipedia.org",
            "github.com",
            "reddit.com",
            "nytimes.com",
            "reuters.com",
            "cnn.com",
            "apnews.com",
            "bloomberg.com",
            "theguardian.com",
            "linkedin.com",
            "apple.com",
            "android.com",
            "microsoft.com",
            "amazon.com",
            "netflix.com",
            "spotify.com",
            "t.me",
            "telegram.org",
            "discord.com",
            "medium.com",
            "substack.com",
            "news.ycombinator.com",
        )

        /**
         * Strips Android WebView's `wv` and `Version/4.0` tokens from a mobile User-Agent string
         * so sites and WAFs do not serve degraded stubs or flag UA/Client-Hints mismatches.
         */
        fun sanitizeMobileUserAgent(ua: String): String {
            if (ua.isBlank()) return ua.trim()
            return ua
                .replace(WV_SEMICOLON_CLOSE_REGEX, ")")
                .replace(WV_SPACE_CLOSE_REGEX, ")")
                .replace(WV_MIDDLE_TOKEN_REGEX, ";")
                .replace(WEBVIEW_VERSION_BEFORE_CHROME_REGEX, "")
                .replace(MULTI_SPACE_REGEX, " ")
                .trim()
        }

        internal fun isBenignInPlaceNavigation(currentUrl: String?, targetUrl: String): Boolean {
            val targetLower = targetUrl.trim().lowercase()
            if (
                targetLower == "about:blank" ||
                targetLower.startsWith("about:blank#") ||
                targetLower == "about:srcdoc" ||
                targetLower.startsWith("about:srcdoc#")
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
            val resolvedViaUri = runCatching {
                URI(baseUrl).resolve(trimmed).toString().takeIf { it.isNotBlank() }
            }.getOrNull()
            if (resolvedViaUri != null) return resolvedViaUri
            if (lower.startsWith("https://") || lower.startsWith("http://")) {
                return trimmed
            }
            val baseOrigin = extractTrustedOrigin(baseUrl)?.origin ?: return null
            return when {
                trimmed.startsWith("//") -> "https:$trimmed"
                trimmed.startsWith("/") -> "$baseOrigin$trimmed"
                else -> null
            }
        }

        private data class ParsedWebAuthority(
            val scheme: String,
            val host: String,
            val port: Int,
            val fullUrl: String,
        )

        private fun parseWebAuthority(url: String?, allowHttp: Boolean): ParsedWebAuthority? {
            val raw = url?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val scheme: String
            val authorityStart: Int
            when {
                raw.regionMatches(0, "https://", 0, 8, ignoreCase = true) -> {
                    scheme = "https"
                    authorityStart = 8
                }
                allowHttp && raw.regionMatches(0, "http://", 0, 7, ignoreCase = true) -> {
                    scheme = "http"
                    authorityStart = 7
                }
                else -> return null
            }

            var delimIdx = raw.length
            for (i in authorityStart until raw.length) {
                val ch = raw[i]
                if (ch == '/' || ch == '\\' || ch == '?' || ch == '#') {
                    delimIdx = i
                    break
                }
            }
            val authority = raw.substring(authorityStart, delimIdx)
            if (authority.isEmpty() || authority.any { it.isWhitespace() || it.isISOControl() }) {
                return null
            }

            val hostPort = authority.substringAfterLast('@')
            if (hostPort.isEmpty()) return null

            val normalizedHost: String
            var parsedPort = -1

            if (hostPort.startsWith("[")) {
                val closeBracket = hostPort.indexOf(']')
                if (closeBracket <= 1) return null
                normalizedHost = hostPort.substring(0, closeBracket + 1).lowercase()
                val remainder = hostPort.substring(closeBracket + 1)
                if (remainder.isNotEmpty()) {
                    if (!remainder.startsWith(":")) return null
                    val portStr = remainder.substring(1)
                    if (portStr.isNotEmpty()) {
                        val p = portStr.toIntOrNull() ?: return null
                        if (p !in 1..65535) return null
                        parsedPort = p
                    }
                }
            } else {
                val colonIdx = hostPort.indexOf(':')
                val rawHost: String
                if (colonIdx >= 0) {
                    if (hostPort.indexOf(':', colonIdx + 1) >= 0) return null
                    rawHost = hostPort.substring(0, colonIdx)
                    val portStr = hostPort.substring(colonIdx + 1)
                    if (portStr.isNotEmpty()) {
                        val p = portStr.toIntOrNull() ?: return null
                        if (p !in 1..65535) return null
                        parsedPort = p
                    }
                } else {
                    rawHost = hostPort
                }

                val trimmedHost = rawHost.trim()
                if (trimmedHost.isEmpty()) return null
                val asciiHost = if (trimmedHost.all { it.code < 128 }) {
                    trimmedHost
                } else {
                    runCatching { IDN.toASCII(trimmedHost) }.getOrNull() ?: return null
                }.lowercase()

                if (
                    asciiHost.isEmpty() ||
                    asciiHost.startsWith('.') ||
                    asciiHost.endsWith('.') ||
                    asciiHost.contains("..") ||
                    !asciiHost.all { it in 'a'..'z' || it in '0'..'9' || it == '.' || it == '-' }
                ) {
                    return null
                }
                normalizedHost = asciiHost
            }

            return ParsedWebAuthority(
                scheme = scheme,
                host = normalizedHost,
                port = parsedPort,
                fullUrl = raw,
            )
        }

        internal fun extractHttpOrHttpsHost(url: String?): String? =
            parseWebAuthority(url, allowHttp = true)?.host

        internal fun isHttpOrHttpsNavigationUrl(url: String?): Boolean =
            parseWebAuthority(url, allowHttp = true) != null

        internal fun extractIntentBrowserFallbackUrl(intentUrl: String): String? {
            if (!intentUrl.startsWith("intent://", ignoreCase = true)) return null
            val intentMarkerIdx = intentUrl.indexOf("#Intent;", ignoreCase = true)
            if (intentMarkerIdx < 0) return null
            val fragment = intentUrl.substring(intentMarkerIdx + "#Intent;".length)
            for (segment in fragment.split(';')) {
                if (segment.startsWith("S.browser_fallback_url=", ignoreCase = false)) {
                    val encoded = segment.substring("S.browser_fallback_url=".length).trim()
                    if (encoded.isEmpty()) return null
                    val decoded = runCatching { URLDecoder.decode(encoded, "UTF-8") }.getOrNull()
                        ?.trim()
                        ?: return null
                    if (isHttpOrHttpsNavigationUrl(decoded)) {
                        return decoded
                    }
                    return null
                }
            }
            return null
        }

        internal fun shouldInjectProviderForUrl(url: String?): Boolean {
            val origin = extractTrustedOrigin(url) ?: return false
            if (origin.host == APP_ASSETS_DOMAIN) return true
            if (NO_PROVIDER_INJECTION_HOSTS.any { origin.host == it || origin.host.endsWith(".$it") }) {
                return false
            }
            val raw = origin.fullUrl
            val schemeEnd = raw.indexOf("://").let { if (it >= 0) it + 3 else 0 }
            val pathStart = raw.indexOf('/', schemeEnd)
            if (pathStart >= 0) {
                val pathOnly = raw.substring(pathStart).substringBefore('?').substringBefore('#')
                if (pathOnly.contains("/cdn-cgi/", ignoreCase = true)) {
                    return false
                }
            }
            return true
        }

        internal fun isDocumentStartCoveredUrl(url: String?): Boolean {
            val origin = extractTrustedOrigin(url) ?: return false
            if (origin.host == APP_ASSETS_DOMAIN) return true
            return SOLANA_DOCUMENT_START_HOSTS.any { origin.host == it || origin.host.endsWith(".$it") }
        }

        internal fun isMainFrameSslError(
            errorUrl: String?,
            lastMainFrameUrl: String?,
            currentViewUrl: String?,
            hasCommittedPage: Boolean = false,
        ): Boolean {
            val lastHost = extractHttpOrHttpsHost(lastMainFrameUrl)?.removePrefix("www.")
            val viewHost = extractHttpOrHttpsHost(currentViewUrl)?.removePrefix("www.")
            if (lastHost == null && viewHost == null) {
                return true
            }
            val errHost = extractHttpOrHttpsHost(errorUrl)?.removePrefix("www.")
            if (errHost == null) {
                return !hasCommittedPage
            }
            return errHost == lastHost || errHost == viewHost
        }

        internal fun isIgnorableMainFrameError(errorCode: Int, description: String): Boolean {
            val clean = description.trim()
            if (clean.contains("ERR_ABORTED", ignoreCase = true)) {
                return true
            }
            // -1 (ERROR_UNKNOWN) with empty description often reflects cancelled provisional loads.
            return errorCode == WebViewClient.ERROR_UNKNOWN && clean.isEmpty()
        }

        internal fun shouldReportMainFrameHttpError(
            statusCode: Int,
            mimeType: String?,
            headers: Map<String, String>?,
        ): Boolean {
            if (statusCode < 400) return false
            val normalizedHeaders = headers
                ?.entries
                ?.associate { (k, v) -> k.lowercase() to v.trim() }
                .orEmpty()
            val cfMitigated = normalizedHeaders["cf-mitigated"].orEmpty()
            if (cfMitigated.contains("challenge", ignoreCase = true)) {
                return false
            }
            val serverHeader = normalizedHeaders["server"].orEmpty()
            val contentType = normalizedHeaders["content-type"] ?: mimeType.orEmpty()
            val isHtml = contentType.contains("html", ignoreCase = true)
            val contentLength = normalizedHeaders["content-length"]?.toLongOrNull()
            val isExplicitEmptyBody = contentLength == 0L

            if (
                serverHeader.contains("cloudflare", ignoreCase = true) &&
                isHtml &&
                !isExplicitEmptyBody &&
                (statusCode == 403 || statusCode == 429 || statusCode == 503)
            ) {
                return false
            }
            if (isExplicitEmptyBody) {
                return true
            }
            return statusCode >= 500
        }

        private fun isDocumentStartInstalled(view: WebView): Boolean =
            documentStartInstalledViews[view] == true

        private fun clearDocumentStartTracking(view: WebView) {
            documentStartInstalledViews.remove(view)
        }

        /**
         * Extracts the canonical `https://host[:port]` origin from [url].
         * Returns null for `file://`, `content://`, `javascript:`, `data:`, `about:`, `http://`, or blank URLs.
         */
        fun extractTrustedOrigin(url: String?): TrustedOriginInfo? {
            val parsed = parseWebAuthority(url, allowHttp = false) ?: return null
            val portSuffix = if (parsed.port != -1 && parsed.port != 443) ":${parsed.port}" else ""
            return TrustedOriginInfo(
                origin = "https://${parsed.host}$portSuffix",
                host = parsed.host,
                fullUrl = parsed.fullUrl,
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
            // Keep the renderer alive while switching to external MWA wallet apps so returning
            // to Gatolana does not land on a killed blank WebView.
            runCatching {
                webView.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
            }
            runCatching {
                CookieManager.getInstance().apply {
                    setAcceptCookie(true)
                    setAcceptThirdPartyCookies(webView, true)
                }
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
                // Gatolana enforces its own offline domain & transaction firewall; disabling GMS
                // Safe Browsing prevents 5s/hop IPC stalls on non-GMS, Seeker, or restricted links.
                safeBrowsingEnabled = false
                val currentUa = userAgentString
                if (!currentUa.isNullOrBlank()) {
                    userAgentString = sanitizeMobileUserAgent(currentUa)
                }
                // Synchronize Sec-CH-UA client hints with the sanitized Chrome Mobile User-Agent
                // so Cloudflare Turnstile / WAF checks do not detect an Android WebView mismatch.
                runCatching {
                    if (WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) {
                        val currentMeta = WebSettingsCompat.getUserAgentMetadata(this)
                        val currentBrands = currentMeta.brandVersionList
                        if (currentBrands.any { it.brand.equals("Android WebView", ignoreCase = true) }) {
                            val hasGoogleChrome = currentBrands.any {
                                it.brand.equals("Google Chrome", ignoreCase = true)
                            }
                            val sanitizedBrands = currentBrands.mapNotNull { entry ->
                                if (entry.brand.equals("Android WebView", ignoreCase = true)) {
                                    if (hasGoogleChrome) {
                                        null
                                    } else {
                                        UserAgentMetadata.BrandVersion.Builder(entry)
                                            .setBrand("Google Chrome")
                                            .build()
                                    }
                                } else {
                                    entry
                                }
                            }
                            if (sanitizedBrands.isNotEmpty()) {
                                val updatedMeta = UserAgentMetadata.Builder(currentMeta)
                                    .setBrandVersionList(sanitizedBrands)
                                    .build()
                                WebSettingsCompat.setUserAgentMetadata(this, updatedMeta)
                            }
                        }
                    }
                }
                // Suppress Android WebView's X-Requested-With package header on third-party sites.
                runCatching {
                    if (WebViewFeature.isFeatureSupported(WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST)) {
                        WebSettingsCompat.setRequestedWithHeaderOriginAllowList(this, emptySet())
                    }
                }
            }
            webView.removeJavascriptInterface(SolanaProviderJs.NATIVE_BRIDGE_NAME)
            webView.addJavascriptInterface(bridge, SolanaProviderJs.NATIVE_BRIDGE_NAME)

            // Inject Wallet Standard + Solana provider at document_start on known Solana dApps
            // and the local Devnet demo dApp so early <head> wallet-standard listeners register
            // cleanly without touching Web2 sites or Cloudflare challenge iframes.
            if (!isDocumentStartInstalled(webView)) {
                runCatching {
                    if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                        WebViewCompat.addDocumentStartJavaScript(
                            webView,
                            SolanaProviderJs.buildInjectionScript(
                                initialPublicKeyBase58 = null,
                                initialChain = "solana:mainnet",
                            ),
                            SOLANA_DOCUMENT_START_ORIGIN_RULES,
                        )
                        WebViewCompat.addDocumentStartJavaScript(
                            webView,
                            SolanaProviderJs.buildInjectionScript(
                                initialPublicKeyBase58 = null,
                                initialChain = "solana:devnet",
                            ),
                            DEMO_DAPP_DOCUMENT_START_ORIGIN_RULES,
                        )
                        documentStartInstalledViews[webView] = true
                    }
                }
            }
        }

        fun createHardenedWebViewClient(
            assetLoader: WebViewAssetLoader,
            initialPublicKeyProvider: () -> String?,
            initialChainProvider: () -> String,
            onUrlChanged: (String?) -> Unit,
            shouldAllowNavigation: (String) -> Boolean = { url -> isHttpOrHttpsNavigationUrl(url) },
            onVisitedHistoryUpdated: ((url: String?, isReload: Boolean) -> Unit)? = null,
            onPageFinishedCallback: ((String?) -> Unit)? = null,
            onPageError: ((url: String?, errorCode: Int, description: String) -> Unit)? = null,
            onRenderProcessGoneCallback: (() -> Unit)? = null,
            onPageStartedCallback: ((String?) -> Unit)? = null,
            onPageCommitVisibleCallback: ((String?) -> Unit)? = null,
            onNavigationBlocked: ((String) -> Unit)? = null,
            onHttpErrorCallback: ((url: String?, statusCode: Int, reasonPhrase: String) -> Unit)? = null,
            connectedOriginsProvider: (() -> Set<String>)? = null,
        ): WebViewClient = object : WebViewClient() {
            private var lastMainFrameUrl: String? = null
            private var committedMainFrameUrl: String? = null
            private var hadMainFrameError: Boolean = false
            private var erroredMainFrameUrl: String? = null

            override fun shouldInterceptRequest(
                view: WebView,
                request: WebResourceRequest,
            ): WebResourceResponse? {
                val requestUri = request.url ?: return null
                if (!APP_ASSETS_DOMAIN.equals(requestUri.host, ignoreCase = true)) {
                    return null
                }
                return assetLoader.shouldInterceptRequest(requestUri)
            }

            override fun shouldOverrideUrlLoading(
                view: WebView,
                request: WebResourceRequest,
            ): Boolean {
                if (!request.isForMainFrame) return false
                val targetUrl = request.url?.toString()?.trim() ?: return false
                return handleMainFrameNavigationOverride(view, targetUrl)
            }

            @Deprecated("Deprecated in Java")
            @Suppress("OVERRIDE_DEPRECATION")
            override fun shouldOverrideUrlLoading(
                view: WebView,
                url: String?,
            ): Boolean {
                val targetUrl = url?.trim() ?: return false
                return handleMainFrameNavigationOverride(view, targetUrl)
            }

            private fun handleMainFrameNavigationOverride(view: WebView, targetUrl: String): Boolean {
                if (isBenignInPlaceNavigation(runCatching { view.url }.getOrNull(), targetUrl)) {
                    return false
                }
                if (targetUrl.startsWith("intent://", ignoreCase = true)) {
                    val fallbackUrl = extractIntentBrowserFallbackUrl(targetUrl)
                    if (fallbackUrl != null && shouldAllowNavigation(fallbackUrl)) {
                        lastMainFrameUrl = fallbackUrl
                        committedMainFrameUrl = null
                        view.loadUrl(fallbackUrl)
                        return true
                    }
                    onNavigationBlocked?.invoke(targetUrl)
                    return true
                }
                val allowed = shouldAllowNavigation(targetUrl)
                if (allowed) {
                    lastMainFrameUrl = targetUrl
                    committedMainFrameUrl = null
                    return false
                }
                onNavigationBlocked?.invoke(targetUrl)
                return true
            }

            override fun doUpdateVisitedHistory(
                view: WebView,
                url: String?,
                isReload: Boolean,
            ) {
                super.doUpdateVisitedHistory(view, url, isReload)
                if (isReload) return
                onVisitedHistoryUpdated?.invoke(url, false)
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                super.onPageStarted(view, url, favicon)
                lastMainFrameUrl = url ?: lastMainFrameUrl
                committedMainFrameUrl = null
                hadMainFrameError = false
                erroredMainFrameUrl = null
                onPageStartedCallback?.invoke(url)
                onUrlChanged(url)
                if (shouldInjectProviderForUrl(url) && !(isDocumentStartInstalled(view) && isDocumentStartCoveredUrl(url))) {
                    injectProvider(view, url)
                }
            }

            override fun onPageCommitVisible(view: WebView, url: String?) {
                super.onPageCommitVisible(view, url)
                committedMainFrameUrl = url ?: lastMainFrameUrl
                onPageCommitVisibleCallback?.invoke(url)
            }

            override fun onPageFinished(view: WebView, url: String?) {
                super.onPageFinished(view, url)
                runCatching { CookieManager.getInstance().flush() }
                val sameErroredNavigation = hadMainFrameError && (
                    erroredMainFrameUrl == null ||
                        url == null ||
                        url == erroredMainFrameUrl ||
                        extractHttpOrHttpsHost(url)?.removePrefix("www.") ==
                        extractHttpOrHttpsHost(erroredMainFrameUrl)?.removePrefix("www.")
                    )
                if (sameErroredNavigation) {
                    return
                }
                hadMainFrameError = false
                erroredMainFrameUrl = null
                onUrlChanged(url)
                if (shouldInjectProviderForUrl(url) && !(isDocumentStartInstalled(view) && isDocumentStartCoveredUrl(url))) {
                    injectProvider(view, url)
                }
                onPageFinishedCallback?.invoke(url)
            }

            override fun onReceivedError(
                view: WebView,
                request: WebResourceRequest,
                error: WebResourceError,
            ) {
                super.onReceivedError(view, request, error)
                val failingUrl = request.url?.toString()
                val description = error.description?.toString().orEmpty()
                if (!request.isForMainFrame) {
                    runCatching {
                        Log.w(
                            LOG_TAG,
                            "Subresource error (${error.errorCode}: $description) for $failingUrl",
                        )
                    }
                    return
                }
                if (isIgnorableMainFrameError(error.errorCode, description)) {
                    runCatching {
                        Log.d(
                            LOG_TAG,
                            "Ignoring aborted main-frame navigation (${error.errorCode}: $description) for $failingUrl",
                        )
                    }
                    return
                }
                hadMainFrameError = true
                erroredMainFrameUrl = failingUrl
                onPageError?.invoke(failingUrl, error.errorCode, description)
            }

            override fun onReceivedHttpError(
                view: WebView,
                request: WebResourceRequest,
                errorResponse: WebResourceResponse,
            ) {
                super.onReceivedHttpError(view, request, errorResponse)
                val failingUrl = request.url?.toString()
                val statusCode = errorResponse.statusCode
                val reasonPhrase = errorResponse.reasonPhrase.orEmpty()
                if (!request.isForMainFrame) {
                    runCatching {
                        Log.d(LOG_TAG, "Subresource HTTP $statusCode ($reasonPhrase) for $failingUrl")
                    }
                    return
                }
                runCatching {
                    Log.w(LOG_TAG, "Main-frame HTTP $statusCode ($reasonPhrase) for $failingUrl")
                }
                onHttpErrorCallback?.invoke(failingUrl, statusCode, reasonPhrase)
                if (shouldReportMainFrameHttpError(statusCode, errorResponse.mimeType, errorResponse.responseHeaders)) {
                    hadMainFrameError = true
                    erroredMainFrameUrl = failingUrl
                    val detail = if (reasonPhrase.isNotBlank()) {
                        "HTTP $statusCode $reasonPhrase"
                    } else {
                        "HTTP $statusCode"
                    }
                    onPageError?.invoke(failingUrl, statusCode, detail)
                }
            }

            override fun onReceivedSslError(
                view: WebView,
                handler: SslErrorHandler,
                error: SslError,
            ) {
                handler.cancel()
                val currentViewUrl = runCatching { view.url }.getOrNull()
                val sslReason = when (error.primaryError) {
                    SslError.SSL_EXPIRED -> "SSL certificate expired"
                    SslError.SSL_IDMISMATCH -> "SSL hostname mismatch"
                    SslError.SSL_NOTYETVALID -> "SSL certificate not yet valid"
                    SslError.SSL_UNTRUSTED -> "SSL certificate untrusted"
                    SslError.SSL_DATE_INVALID -> "SSL certificate date invalid"
                    else -> "SSL handshake failed"
                }
                runCatching {
                    Log.w(
                        LOG_TAG,
                        "Cancelled SSL error (${error.primaryError}: $sslReason) for ${error.url} (mainFrame=${lastMainFrameUrl ?: currentViewUrl})",
                    )
                }
                if (
                    !isMainFrameSslError(
                        errorUrl = error.url,
                        lastMainFrameUrl = lastMainFrameUrl,
                        currentViewUrl = currentViewUrl,
                        hasCommittedPage = committedMainFrameUrl != null,
                    )
                ) {
                    return
                }
                val failingUrl = error.url ?: lastMainFrameUrl ?: currentViewUrl
                hadMainFrameError = true
                erroredMainFrameUrl = failingUrl
                onPageError?.invoke(failingUrl, ERROR_FAILED_SSL_HANDSHAKE, sslReason)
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
                if (view != null) {
                    clearDocumentStartTracking(view)
                    runCatching { view.stopLoading() }
                    runCatching { (view.parent as? ViewGroup)?.removeView(view) }
                    runCatching { view.destroy() }
                }
                onRenderProcessGoneCallback?.invoke()
                return true
            }

            private fun injectProvider(view: WebView, url: String?) {
                val trustedOrigin = extractTrustedOrigin(url)?.origin
                val authorizedOrigins = connectedOriginsProvider?.invoke()
                val initialPubkey = if (
                    trustedOrigin != null &&
                    authorizedOrigins != null &&
                    trustedOrigin in authorizedOrigins
                ) {
                    initialPublicKeyProvider()
                } else {
                    null
                }
                val script = SolanaProviderJs.buildInjectionScript(
                    initialPublicKeyBase58 = initialPubkey,
                    initialChain = initialChainProvider(),
                )
                runCatching { view.evaluateJavascript(script, null) }
            }
        }
    }
}
