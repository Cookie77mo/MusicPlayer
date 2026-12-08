package com.example.musicplayer.source

import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** 扫码登录的四种结果。 */
sealed interface QrStatus {
    data object Waiting : QrStatus
    data object Scanned : QrStatus
    data object Expired : QrStatus
    data class Success(val cookie: String) : QrStatus
    data class Failed(val message: String) : QrStatus
}

/**
 * 网易云扫码登录。
 * 只用到两个公开接口：申请一个 key 生成二维码，然后轮询扫码结果。
 * 登录成功后从响应头里取 MUSIC_U / __csrf 拼成 Cookie。
 */
class NeteaseQrLogin {

    private data class Response(val json: JSONObject, val setCookies: List<String>)

    fun requestKey(): String {
        val response = request(UNIKEY_URL)
        return response.json.optString("unikey").takeIf { it.isNotBlank() }
            ?: throw IOException("网易云没有返回二维码 key")
    }

    fun poll(key: String): QrStatus {
        val response = request("$LOGIN_URL?key=$key&type=1")
        return when (val code = response.json.optInt("code")) {
            801 -> QrStatus.Waiting
            802 -> QrStatus.Scanned
            800 -> QrStatus.Expired
            803 -> {
                val cookie = buildCookie(response.setCookies)
                if (cookie.isBlank()) {
                    QrStatus.Failed("登录成功但没拿到 Cookie，请改用手动粘贴")
                } else {
                    QrStatus.Success(cookie)
                }
            }
            else -> QrStatus.Failed("登录失败（code=$code）")
        }
    }

    private fun request(url: String): Response {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            requestMethod = "GET"
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Referer", "https://music.163.com")
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299) throw IOException("请求网易云失败: HTTP $code")
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            val cookies = connection.headerFields
                .filterKeys { it?.equals("Set-Cookie", ignoreCase = true) == true }
                .values
                .flatten()
            return Response(JSONObject(body), cookies)
        } finally {
            connection.disconnect()
        }
    }

    private fun buildCookie(setCookies: List<String>): String =
        COOKIE_NAMES.mapNotNull { name ->
            setCookies.firstNotNullOfOrNull { header ->
                Regex("(?:^|;\\s*)$name=([^;]+)").find(header)?.groupValues?.get(1)
                    ?.let { "$name=$it" }
            }
        }.joinToString("; ")

    companion object {
        private const val TIMEOUT_MS = 8_000
        private const val USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64)"
        private const val UNIKEY_URL = "https://music.163.com/api/login/qrcode/unikey?type=1"
        private const val LOGIN_URL = "https://music.163.com/api/login/qrcode/client/login"
        private val COOKIE_NAMES = listOf("MUSIC_U", "__csrf")

        /** 二维码里要放的内容，网易云 App 扫一扫能直接识别。 */
        fun qrContent(key: String): String = "https://music.163.com/login?codekey=$key"
    }
}
