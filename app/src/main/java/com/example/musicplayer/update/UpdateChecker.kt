package com.example.musicplayer.update

import com.example.musicplayer.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** 一个新版本的信息。 */
data class UpdateInfo(
    val versionName: String,
    val notes: String,
    val apkUrl: String,
)

/**
 * 通过 GitHub Releases 检查更新。
 *
 * 发布更新：在仓库里创建一个 Release，tag 写版本号（如 v1.2），
 * 上传签名好的 apk，Release 描述里写更新说明即可。
 */
object UpdateChecker {

    /** GitHub 仓库，格式 owner/repo。 */
    private const val GITHUB_REPO = "Cookie77mo/MusicPlayer"

    private const val API = "https://api.github.com/repos/$GITHUB_REPO/releases/latest"

    /** 没填仓库时跳过检查。 */
    private val enabled: Boolean get() = GITHUB_REPO != "OWNER/MusicPlayer"

    /** 有新版本返回新版信息；没更新、未配置、网络失败都返回 null。 */
    suspend fun check(): UpdateInfo? = withContext(Dispatchers.IO) {
        if (!enabled) return@withContext null
        runCatching {
            val json = JSONObject(httpGet(API))
            val latest = json.optString("tag_name").removePrefix("v").removePrefix("V")
            if (!isNewer(latest, BuildConfig.VERSION_NAME)) return@withContext null

            val assets = json.optJSONArray("assets") ?: return@withContext null
            val apkUrl = (0 until assets.length())
                .mapNotNull { assets.optJSONObject(it) }
                .map { it.optString("browser_download_url") }
                .firstOrNull { it.endsWith(".apk", ignoreCase = true) }
                ?: return@withContext null

            UpdateInfo(
                versionName = latest,
                notes = json.optString("body").ifBlank { "修复问题、优化体验" },
                apkUrl = apkUrl,
            )
        }.getOrNull()
    }

    /** 下载 APK 到本地文件。 */
    suspend fun download(apkUrl: String, destFile: File): File = withContext(Dispatchers.IO) {
        destFile.parentFile?.mkdirs()
        val connection = URL(apkUrl).openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = true
            connection.connectTimeout = 15_000
            connection.readTimeout = 60_000
            connection.setRequestProperty("User-Agent", "MusicPlayer-Updater")
            connection.inputStream.use { input ->
                destFile.outputStream().use { output -> input.copyTo(output) }
            }
        } finally {
            connection.disconnect()
        }
        destFile
    }

    private fun httpGet(url: String): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        return try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 15_000
            connection.setRequestProperty("User-Agent", "MusicPlayer-Updater")
            connection.setRequestProperty("Accept", "application/vnd.github+json")
            connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    /** 逐段比较数字版本号：1.10 > 1.9 > 1.0。 */
    fun isNewer(latest: String, current: String): Boolean {
        val a = latest.split('.', '-', '+').map { it.trim().toIntOrNull() ?: 0 }
        val b = current.split('.', '-', '+').map { it.trim().toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }
}
