package com.example.musicplayer.source

import android.content.Context
import android.content.SharedPreferences

/**
 * 网易云账号 Cookie 存储。
 * 只存在本机 SharedPreferences 里，用来让接口以登录态请求，
 * 这样自己账号的会员曲目才能拿到播放地址。
 */
object NeteaseCookieStore {

    private const val PREFS_NAME = "netease_account"
    private const val KEY_COOKIE = "cookie"

    @Volatile
    private var prefs: SharedPreferences? = null

    fun init(context: Context) {
        if (prefs == null) {
            synchronized(this) {
                if (prefs == null) {
                    prefs = context.applicationContext
                        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                }
            }
        }
    }

    val cookie: String
        get() = prefs?.getString(KEY_COOKIE, null).orEmpty()

    val hasCookie: Boolean
        get() = cookie.isNotEmpty()

    /** 支持粘贴整段 Cookie、带 "Cookie:" 前缀的文本，或只贴 MUSIC_U 的值。 */
    fun save(raw: String) {
        val body = raw.substringAfter("Cookie:", raw)
        val cleaned = body.replace("\r", "").replace("\n", "").trim()
        if (cleaned.isEmpty()) return
        val normalized = if ('=' in cleaned) cleaned else "MUSIC_U=$cleaned"
        prefs?.edit()?.putString(KEY_COOKIE, normalized)?.apply()
    }

    fun clear() {
        prefs?.edit()?.remove(KEY_COOKIE)?.apply()
    }
}
