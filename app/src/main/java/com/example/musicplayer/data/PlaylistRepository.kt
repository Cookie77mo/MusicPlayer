package com.example.musicplayer.data

import android.content.Context
import com.example.musicplayer.model.Track
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** 一个歌单。只存歌曲身份信息，不存播放地址。 */
data class Playlist(
    val id: String,
    val name: String,
    val tracks: List<Track> = emptyList(),
    /** 用户自选的封面图片地址（content://），为空时列表显示名字首字。 */
    val coverUri: String? = null,
    /** 从平台歌单导入时记下来源，用来判断该歌单是否已经导入过。 */
    val sourcePlatform: String? = null,
    val sourceId: String? = null,
) {
    val mediaIds: Set<String> get() = tracks.map { it.mediaId }.toSet()
}

/**
 * 多歌单存储。
 * SharedPreferences 里存一段 JSON：{"playlists":[{id,name,tracks:[...]}]}。
 * 旧版本只有一个歌单（key=tracks），首次读取时自动迁移成「我的歌单」。
 */
class PlaylistRepository(context: Context) {

    private val prefs = context.getSharedPreferences("playlist", Context.MODE_PRIVATE)

    fun load(): List<Playlist> {
        val raw = prefs.getString(KEY_PLAYLISTS, null) ?: return migrateOldPlaylist()
        return runCatching {
            val array = JSONObject(raw).optJSONArray("playlists") ?: JSONArray()
            (0 until array.length()).map { array.getJSONObject(it).toPlaylist() }
        }.getOrElse { emptyList() }
    }

    fun create(
        name: String,
        sourcePlatform: String? = null,
        sourceId: String? = null,
    ): Playlist {
        val playlist = Playlist(
            id = UUID.randomUUID().toString(),
            name = name.trim().ifBlank { DEFAULT_NAME },
            sourcePlatform = sourcePlatform,
            sourceId = sourceId,
        )
        save(load() + playlist)
        return playlist
    }

    fun delete(playlistId: String) {
        save(load().filterNot { it.id == playlistId })
    }

    /** 重命名歌单。 */
    fun rename(playlistId: String, name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        val playlists = load()
        val index = playlists.indexOfFirst { it.id == playlistId }
        if (index < 0) return
        val updated = playlists.toMutableList()
        updated[index] = playlists[index].copy(name = trimmed)
        save(updated)
    }

    /** 更换歌单封面；传 null 表示清除。 */
    fun updateCover(playlistId: String, coverUri: String?) {
        val playlists = load()
        val index = playlists.indexOfFirst { it.id == playlistId }
        if (index < 0) return
        val updated = playlists.toMutableList()
        updated[index] = playlists[index].copy(coverUri = coverUri)
        save(updated)
    }

    /** 加歌；同一歌单里已有这首歌就不重复加，返回 false。 */
    fun addTrack(playlistId: String, track: Track): Boolean {
        val playlists = load()
        val index = playlists.indexOfFirst { it.id == playlistId }
        if (index < 0) return false
        if (playlists[index].mediaIds.contains(track.mediaId)) return false

        val updated = playlists.toMutableList()
        updated[index] = playlists[index].copy(tracks = playlists[index].tracks + track)
        save(updated)
        return true
    }

    /** 批量加歌；一次读盘一次写盘，导入整份歌单时比循环 addTrack 快得多。返回实际新增数量。 */
    fun addTracks(playlistId: String, tracks: List<Track>): Int {
        val playlists = load()
        val index = playlists.indexOfFirst { it.id == playlistId }
        if (index < 0) return 0

        val existing = playlists[index].mediaIds
        val toAdd = tracks.filterNot { existing.contains(it.mediaId) }
        if (toAdd.isEmpty()) return 0

        val updated = playlists.toMutableList()
        updated[index] = playlists[index].copy(tracks = playlists[index].tracks + toAdd)
        save(updated)
        return toAdd.size
    }

    /**
     * 旧版本歌单里没存封面地址，播放时现查到地址后回写，
     * 下次启动直接从歌单读，不必再请求一次接口。
     */
    @Synchronized
    fun updateArtworkUrl(mediaId: String, artworkUrl: String) {
        val playlists = load()
        var changed = false
        val updated = playlists.map { playlist ->
            if (playlist.tracks.none { it.mediaId == mediaId && it.artworkUrl.isNullOrBlank() }) {
                playlist
            } else {
                changed = true
                playlist.copy(
                    tracks = playlist.tracks.map { track ->
                        if (track.mediaId == mediaId && track.artworkUrl.isNullOrBlank()) {
                            track.copy(artworkUrl = artworkUrl)
                        } else {
                            track
                        }
                    },
                )
            }
        }
        if (changed) save(updated)
    }

    /** 歌名/歌手/封面被编辑后，同步更新各个歌单里这首歌的副本。 */
    fun updateTrackInfo(mediaId: String, title: String, artist: String, artworkUrl: String?) {
        val playlists = load()
        var changed = false
        val updated = playlists.map { playlist ->
            if (playlist.tracks.none { it.mediaId == mediaId }) {
                playlist
            } else {
                changed = true
                playlist.copy(
                    tracks = playlist.tracks.map { track ->
                        if (track.mediaId == mediaId) {
                            track.copy(
                                title = title.ifBlank { track.title },
                                artist = artist.ifBlank { track.artist },
                                artworkUrl = artworkUrl ?: track.artworkUrl,
                            )
                        } else {
                            track
                        }
                    },
                )
            }
        }
        if (changed) save(updated)
    }

    /** 歌曲被删除后，从所有歌单里去掉它。 */
    /** 批量更新曲目可播放标记（按 mediaId），用于打开歌单时重新检测。 */
    fun updatePlayable(playlistId: String, playableByMediaId: Map<String, Boolean>) {
        if (playableByMediaId.isEmpty()) return
        val playlists = load()
        val index = playlists.indexOfFirst { it.id == playlistId }
        if (index < 0) return

        val updated = playlists.toMutableList()
        updated[index] = playlists[index].copy(
            tracks = playlists[index].tracks.map { track ->
                val playable = playableByMediaId[track.mediaId] ?: return@map track
                if (playable == track.playable) track else track.copy(playable = playable)
            },
        )
        save(updated)
    }

    fun removeTrackEverywhere(mediaId: String) {
        val playlists = load()
        var changed = false
        val updated = playlists.map { playlist ->
            if (playlist.tracks.none { it.mediaId == mediaId }) {
                playlist
            } else {
                changed = true
                playlist.copy(tracks = playlist.tracks.filterNot { it.mediaId == mediaId })
            }
        }
        if (changed) save(updated)
    }

    fun removeTrack(playlistId: String, mediaId: String) {        val playlists = load()
        val index = playlists.indexOfFirst { it.id == playlistId }
        if (index < 0) return

        val updated = playlists.toMutableList()
        updated[index] = playlists[index].copy(
            tracks = playlists[index].tracks.filterNot { it.mediaId == mediaId },
        )
        save(updated)
    }

    /** 旧版本的单个歌单迁移：迁移后删掉旧 key，不会重复迁移。 */
    private fun migrateOldPlaylist(): List<Playlist> {
        val raw = prefs.getString(KEY_OLD_TRACKS, null) ?: return emptyList()
        val tracks = runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).map { array.getJSONObject(it).toTrack() }
        }.getOrElse { emptyList() }
        if (tracks.isEmpty()) return emptyList()

        val migrated = listOf(Playlist(UUID.randomUUID().toString(), DEFAULT_NAME, tracks))
        save(migrated)
        prefs.edit().remove(KEY_OLD_TRACKS).apply()
        return migrated
    }

    private fun save(playlists: List<Playlist>) {
        val array = JSONArray()
        playlists.forEach { playlist ->
            val tracks = JSONArray()
            playlist.tracks.forEach { tracks.put(it.toJson()) }
            array.put(
                JSONObject()
                    .put("id", playlist.id)
                    .put("name", playlist.name)
                    .put("coverUri", playlist.coverUri.orEmpty())
                    .put("sourcePlatform", playlist.sourcePlatform.orEmpty())
                    .put("sourceId", playlist.sourceId.orEmpty())
                    .put("tracks", tracks),
            )
        }
        prefs.edit()
            .putString(KEY_PLAYLISTS, JSONObject().put("playlists", array).toString())
            .apply()
    }

    private fun JSONObject.toPlaylist(): Playlist {
        val tracks = optJSONArray("tracks") ?: JSONArray()
        return Playlist(
            id = getString("id"),
            name = getString("name"),
            tracks = (0 until tracks.length()).map { tracks.getJSONObject(it).toTrack() },
            coverUri = optString("coverUri").takeIf { it.isNotEmpty() },
            sourcePlatform = optString("sourcePlatform").takeIf { it.isNotEmpty() },
            sourceId = optString("sourceId").takeIf { it.isNotEmpty() },
        )
    }

    private fun Track.toJson(): JSONObject = JSONObject().apply {
        put("platform", platform)
        put("platformId", platformId)
        put("title", title)
        put("artist", artist)
        put("album", album)
        put("durationMs", durationMs)
        put("artworkUrl", artworkUrl.orEmpty())
        put("isVip", isVip)
    }

    private fun JSONObject.toTrack(): Track = Track(
        platform = getString("platform"),
        platformId = getString("platformId"),
        title = getString("title"),
        artist = getString("artist"),
        album = getString("album"),
        durationMs = getLong("durationMs"),
        artworkUrl = optString("artworkUrl").takeIf { it.isNotEmpty() },
        isVip = optBoolean("isVip"),
    )

    private companion object {
        const val KEY_PLAYLISTS = "playlists"
        const val KEY_OLD_TRACKS = "tracks"
        const val DEFAULT_NAME = "我的歌单"
    }
}
