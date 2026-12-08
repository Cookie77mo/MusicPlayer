package com.example.musicplayer.data

import android.content.Context
import com.example.musicplayer.model.Track
import org.json.JSONObject

/**
 * 本地歌曲的元信息覆盖。
 *
 * 系统媒体库里的歌曲没法直接改标签，所以用户改过的歌名/歌手/封面单独存一份，
 * 展示和播放时用覆盖值替换。导入的歌曲不走这里（它们有自己可写的记录）。
 */
class TrackOverrideStore(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** 整份配置读一次缓存在内存里，避免每首歌都解析一次 JSON。 */
    private var cached: JSONObject? = null

    /** 把用户改过的歌名/歌手/封面套到歌曲上；没改过就原样返回。 */
    fun apply(track: Track): Track {
        val obj = all().optJSONObject(track.mediaId) ?: return track
        return track.copy(
            title = obj.optString("title").ifBlank { track.title },
            artist = obj.optString("artist").ifBlank { track.artist },
            artworkUrl = obj.optString("coverUri").takeIf { it.isNotEmpty() } ?: track.artworkUrl,
        )
    }

    fun save(mediaId: String, title: String, artist: String, coverUri: String?) {
        val root = all()
        val obj = root.optJSONObject(mediaId) ?: JSONObject()
        obj.put("title", title)
            .put("artist", artist)
            .put("coverUri", coverUri.orEmpty())
        root.put(mediaId, obj)
        prefs.edit().putString(KEY_OVERRIDES, root.toString()).apply()
    }

    /** 从 App 列表移除（不删除手机里的文件）。 */
    fun hide(mediaId: String) {
        val root = all()
        val obj = root.optJSONObject(mediaId) ?: JSONObject()
        obj.put("hidden", true)
        root.put(mediaId, obj)
        prefs.edit().putString(KEY_OVERRIDES, root.toString()).apply()
    }

    fun isHidden(mediaId: String): Boolean =
        all().optJSONObject(mediaId)?.optBoolean("hidden") == true

    private fun all(): JSONObject = cached ?: (
        runCatching { prefs.getString(KEY_OVERRIDES, null)?.let(::JSONObject) }.getOrNull()
            ?: JSONObject()
        ).also { cached = it }

    private companion object {
        const val PREFS_NAME = "track_overrides"
        const val KEY_OVERRIDES = "overrides"
    }
}
