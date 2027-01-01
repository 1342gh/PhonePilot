package com.phonepilot.android.ui

import android.annotation.SuppressLint
import android.app.DownloadManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Environment
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import java.net.URLEncoder
import java.util.Locale

internal const val BROWSER_HOME = "https://www.baidu.com/"

private fun isLoopbackHttp(text: String): Boolean {
    val lower = text.lowercase(Locale.ROOT)
    return lower.startsWith("http://localhost") ||
        lower.startsWith("http://127.0.0.1") ||
        lower.startsWith("http://[::1]")
}

private fun browserSearchUrl(query: String): String =
    "https://www.baidu.com/s?wd=" + URLEncoder.encode(query, "UTF-8")

/**
 * Turns an address-bar entry into a WebView URL. Plain text searches Baidu; bare hosts default to
 * HTTPS. The app's network security config only allows cleartext to loopback, so non-loopback HTTP
 * is upgraded to HTTPS rather than failing with ERR_CLEARTEXT_NOT_PERMITTED.
 */
internal fun normalizeBrowserAddress(raw: String): String? {
    val text = raw.trim()
    if (text.isEmpty()) return null
    val lower = text.lowercase(Locale.ROOT)
    if (lower.startsWith("https://")) return text
    if (lower.startsWith("http://")) {
        return if (isLoopbackHttp(text)) text else "https://" + text.substring(7)
    }
    if (text == "about:blank") return text
    if (text.any { it.isWhitespace() }) return browserSearchUrl(text)
    if (!text.contains('.') && !text.contains(':')) return browserSearchUrl(text)
    if (text.startsWith("localhost") || text.startsWith("127.0.0.1") || text.startsWith("[::1]")) {
        return "http://$text"
    }
    return "https://$text"
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun BrowserScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current

    var address by rememberSaveable { mutableStateOf(BROWSER_HOME) }
    var currentUrl by rememberSaveable { mutableStateOf(BROWSER_HOME) }
    var pageTitle by rememberSaveable { mutableStateOf("") }
    var progress by remember { mutableStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var canGoBack by remember { mutableStateOf(false) }
    var canGoForward by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    fun syncHistoryState(view: WebView?) {
        canGoBack = view?.canGoBack() == true
        canGoForward = view?.canGoForward() == true
    }

    val webView = remember {
        WebView(context).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            settings.setSupportZoom(true)
            settings.builtInZoomControls = true
            settings.displayZoomControls = false
            // Do not expose local files/content providers or add any JavaScript bridge.
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)

            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    if (request?.isForMainFrame != true) return false
                    val uri = request.url ?: return false
                    val scheme = uri.scheme?.lowercase(Locale.ROOT)
                    if (scheme == "http" || scheme == "https") return false
                    Toast.makeText(context, "浏览器目前只打开 HTTP/HTTPS 页面", Toast.LENGTH_SHORT).show()
                    return true
                }

                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                    super.onPageStarted(view, url, favicon)
                    val shown = url ?: return
                    currentUrl = shown
                    address = shown
                    loading = true
                    progress = 0
                    errorMessage = null
                    pageTitle = ""
                    syncHistoryState(view)
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    loading = false
                    progress = 100
                    pageTitle = view?.title.orEmpty()
                    if (!url.isNullOrBlank()) {
                        currentUrl = url
                        address = url
                    }
                    syncHistoryState(view)
                }

                override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                    super.doUpdateVisitedHistory(view, url, isReload)
                    syncHistoryState(view)
                }

                override fun onReceivedError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    error: WebResourceError?
                ) {
                    super.onReceivedError(view, request, error)
                    if (request?.isForMainFrame == true) {
                        loading = false
                        val detail = error?.description?.toString().orEmpty().ifBlank { "网络错误" }
                        errorMessage = "无法打开页面：$detail"
                    }
                }

                override fun onReceivedHttpError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    errorResponse: WebResourceResponse?
                ) {
                    super.onReceivedHttpError(view, request, errorResponse)
                    if (request?.isForMainFrame == true && errorResponse != null) {
                        loading = false
                        errorMessage = "页面返回 HTTP ${errorResponse.statusCode} ${errorResponse.reasonPhrase.orEmpty()}"
                    }
                }
            }

            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    super.onProgressChanged(view, newProgress)
                    progress = newProgress
                    if (newProgress >= 100) loading = false else if (newProgress > 0) loading = true
                }

                override fun onReceivedTitle(view: WebView?, title: String?) {
                    super.onReceivedTitle(view, title)
                    pageTitle = title.orEmpty()
                }
            }

            setDownloadListener { url, userAgent, contentDisposition, mimetype, _ ->
                val scheme = runCatching { Uri.parse(url).scheme?.lowercase(Locale.ROOT) }.getOrNull()
                if (scheme != "http" && scheme != "https") {
                    Toast.makeText(context, "暂不支持下载这种链接：$url", Toast.LENGTH_SHORT).show()
                    return@setDownloadListener
                }
                val filename = URLUtil.guessFileName(url, contentDisposition, mimetype)
                    .ifBlank { "download.bin" }
                val request = DownloadManager.Request(Uri.parse(url))
                    .setTitle(filename)
                    .setDescription("浏览器下载")
                    .setMimeType(mimetype)
                    .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, filename)
                    .addRequestHeader(
                        "User-Agent",
                        userAgent.ifBlank { settings.userAgentString }
                    )
                CookieManager.getInstance().getCookie(url)?.let { cookie ->
                    request.addRequestHeader("Cookie", cookie)
                }
                val manager = context.getSystemService(DownloadManager::class.java)
                if (manager == null) {
                    Toast.makeText(context, "系统下载管理器不可用", Toast.LENGTH_SHORT).show()
                } else {
                    runCatching { manager.enqueue(request) }
                        .onSuccess {
                            Toast.makeText(context, "开始下载：$filename，保存到 Download", Toast.LENGTH_LONG).show()
                        }
                        .onFailure {
                            Toast.makeText(context, "下载启动失败：${it.message}", Toast.LENGTH_LONG).show()
                        }
                }
            }

            loadUrl(currentUrl)
        }
    }

    DisposableEffect(webView) {
        onDispose {
            webView.stopLoading()
            webView.destroy()
        }
    }

    fun navigate(raw: String) {
        val target = normalizeBrowserAddress(raw) ?: return
        address = target
        errorMessage = null
        loading = true
        progress = 0
        focusManager.clearFocus()
        webView.loadUrl(target)
    }

    fun handleBack() {
        if (webView.canGoBack()) webView.goBack() else onBack()
    }

    BackHandler { handleBack() }

    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().systemBarsPadding().imePadding()) {
            PilotTopBar("浏览器", ::handleBack)
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OutlinedTextField(
                        value = address,
                        onValueChange = { address = it },
                        label = { Text("地址或搜索") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(onGo = { navigate(address) }),
                        modifier = Modifier.weight(1f)
                    )
                    Button(onClick = { navigate(address) }) { Text("前往") }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = { webView.goBack() }, enabled = canGoBack) { Text("后退") }
                    TextButton(onClick = { webView.goForward() }, enabled = canGoForward) { Text("前进") }
                    TextButton(onClick = {
                        errorMessage = null
                        webView.reload()
                    }) { Text("刷新") }
                    TextButton(onClick = { navigate(BROWSER_HOME) }) { Text("主页") }
                }
                if (loading) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                } else {
                    Spacer(Modifier.height(4.dp))
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        pageTitle.ifBlank { "内置浏览器" },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (loading) {
                        Text(
                            "$progress%",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                errorMessage?.let { message ->
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                    ) {
                        Text(
                            message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                        )
                    }
                }
            }
            AndroidView(
                factory = { webView },
                modifier = Modifier.fillMaxWidth().weight(1f)
            )
        }
    }
}
