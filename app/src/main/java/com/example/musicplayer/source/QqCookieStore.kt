package com.example.musicplayer.source

import android.content.Context
import android.content.SharedPreferences

/**
 * QQ 音乐登录态（Cookie）的本地存储。
 * 和网易云一样只存在本机、不上传；取址时带上它，会员或单独购买过的曲目才能拿到播放地址。
 */
object QqCookieStore {

    private const val PREFS_NAME = "qq_account"
    private const val KEY_COOKIE = "cookie"

    @Volatile
    private var prefs: SharedPreferences? = null

    /** 重复调用安全，界面层和播放服务都会调用。 */
    fun init(context: Context) {
        if (prefs != null) return
        synchronized(this) {
            if (prefs == null) {
                prefs = context.applicationContext
                    .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            }
        }
    }

    val cookie: String get() = prefs?.getString(KEY_COOKIE, "").orEmpty()

    val hasCookie: Boolean get() = cookie.isNotBlank()

    /**
     * 登录后的账号标识。
     * QQ 登录的 Cookie 里是 uin（形如 uin=o0123456789），微信登录没有 uin，只有 wxuin，
     * 取址接口对这两种都认，所以这里按 uin -> wxuin 的顺序取。
     */
    val uin: String
        get() = UIN_REGEX.find(cookie)?.groupValues?.get(1)
            ?: WXUIN_REGEX.find(cookie)?.groupValues?.get(1)
            ?: ""

    /** 有 uin 且有登录票据才算真的登录了；只贴了 uin 没有票据，播放会员曲目仍会被拒。 */
    val isLoggedIn: Boolean
        get() = uin.isNotBlank() && (cookie.contains("qm_keyst") || cookie.contains("qqmusic_key"))

    fun save(raw: String) {
        val cleaned = raw.trim()
            .removePrefix("Cookie:")
            .replace("\r", "")
            .replace("\n", "")
            .trim()
        prefs?.edit()?.putString(KEY_COOKIE, cleaned)?.apply()
    }

    fun clear() {
        prefs?.edit()?.remove(KEY_COOKIE)?.apply()
    }

    private val UIN_REGEX = Regex("(?:^|;\\s*)uin=(?:o)?(\\d+)", RegexOption.IGNORE_CASE)
    private val WXUIN_REGEX = Regex("(?:^|;\\s*)wxuin=(\\d+)", RegexOption.IGNORE_CASE)
}
