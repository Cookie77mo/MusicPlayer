package com.example.musicplayer.ui

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/**
 * App 内的网页登录页。
 *
 * 登录时产生的 Cookie 属于 App 自己的 WebView，和电脑浏览器完全独立，
 * 所以电脑退出登录不会再让它失效。点「完成」时把 Cookie 取出来交给 App 保存。
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun WebLoginDialog(
    title: String,
    url: String,
    cookieUrls: List<String>,
    /** 用桌面 UA 还是手机 UA。网易云的移动版页面会被桌面 UA 重定向回桌面版，所以它要用手机 UA。 */
    desktopUserAgent: Boolean = true,
    /** 必须出现的 Cookie 名：没登录成功时点「完成」不能把已有的有效 Cookie 覆盖成游客态。 */
    requiredCookieKey: String? = null,
    onDone: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        var webView by remember { mutableStateOf<WebView?>(null) }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.surface),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                TextButton({
                    // 不同域名下的 Cookie 合并成一段，重复的键只保留第一个
                    val pairs = cookieUrls
                        .mapNotNull { CookieManager.getInstance().getCookie(it) }
                        .flatMap { it.split(';') }
                        .map { it.trim() }
                        .filter { it.contains('=') }
                        .distinctBy { it.substringBefore('=') }
                    CookieManager.getInstance().flush()
                    val loggedIn = requiredCookieKey == null ||
                        pairs.any { it.substringBefore('=') == requiredCookieKey }
                    if (pairs.isNotEmpty() && loggedIn) {
                        onDone(pairs.joinToString("; "))
                        onDismiss()
                    } else {
                        Toast.makeText(context, "还没检测到登录，请先在这个页面完成登录", Toast.LENGTH_SHORT).show()
                    }
                }) { Text("完成") }
                TextButton(onClick = onDismiss) { Text("取消") }
            }

            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { context ->
                    WebView(context).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.databaseEnabled = true
                        settings.loadWithOverviewMode = true
                        settings.useWideViewPort = true
                        // 桌面版页面内容更全、也不会引导下载 App；网易云移动版必须用手机 UA
                        settings.userAgentString = if (desktopUserAgent) DESKTOP_UA else MOBILE_UA
                        CookieManager.getInstance().setAcceptCookie(true)
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                        webViewClient = WebViewClient()
                        webView = this
                        loadUrl(url)
                    }
                },
            )
        }

        DisposableEffect(Unit) {
            onDispose {
                webView?.apply {
                    stopLoading()
                    destroy()
                }
                webView = null
            }
        }

        // 网页里点进来的二级页面（登录跳转、验证页）用返回键退回上一页
        BackHandler(enabled = webView?.canGoBack() == true) {
            webView?.goBack()
        }
    }
}

private const val DESKTOP_UA =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
        "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"

private const val MOBILE_UA =
    "Mozilla/5.0 (Linux; Android 14; Pixel 7) AppleWebKit/537.36 " +
        "(KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"
