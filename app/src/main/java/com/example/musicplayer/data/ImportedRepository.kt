package com.example.musicplayer.data

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import com.example.musicplayer.model.Track
import com.example.musicplayer.util.AudioExtractor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** 一条已导入的记录：统一成 [Track] 给界面/播放器用，外加真实音频文件位置供解析地址。 */
data class ImportedEntry(
    val track: Track,
    val audioFile: File,
)

/**
 * 导入文件的本地存储。
 *
 * 音频和封面都拷进 App 私有目录（filesDir），这样不依赖原文件的位置和读取权限，
 * 卸载 App 时也会一起清掉。元数据（歌名、歌手、封面、时长）存在 SharedPreferences 里。
 */
class ImportedRepository(private val context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val audioDir = File(context.filesDir, DIR_AUDIO).apply { mkdirs() }
    private val coverDir = File(context.filesDir, DIR_COVER).apply { mkdirs() }

    fun loadAll(): List<ImportedEntry> {
        val raw = prefs.getString(KEY_ENTRIES, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.toEntry() }
        }.getOrElse { emptyList() }
    }

    /**
     * 导入一个已选好的文件：视频走音轨提取，音频直接拷贝。
     * 封面（可选）一并拷进私有目录。返回生成的记录。
     */
    suspend fun import(
        sourceUri: Uri,
        title: String,
        artist: String,
        coverUri: Uri?,
        isVideo: Boolean,
    ): ImportedEntry = withContext(Dispatchers.IO) {
        val id = UUID.randomUUID().toString()
        val audioFile = File(audioDir, "$id.m4a")

        if (isVideo) {
            val ok = AudioExtractor.extractAudioTrack(context, sourceUri, audioFile)
            if (!ok) {
                audioFile.delete()
                throw IllegalStateException("无法从该视频提取音频（可能没有音轨或音轨编码不支持）")
            }
        } else {
            copyToFile(sourceUri, audioFile)
        }

        val artworkUrl = coverUri?.let { saveCover(it) }
            ?.let { Uri.fromFile(File(it)).toString() }

        val durationMs = readDuration(sourceUri).takeIf { it > 0L }
            ?: readDuration(Uri.fromFile(audioFile)).takeIf { it > 0L }
            ?: 0L

        val track = Track(
            platform = Track.PLATFORM_IMPORTED,
            platformId = id,
            title = title.ifBlank { "未命名" },
            artist = artist.ifBlank { "未知歌手" },
            album = DEFAULT_ALBUM,
            durationMs = durationMs,
            artworkUrl = artworkUrl,
        )

        val entry = ImportedEntry(track, audioFile)
        saveAll(loadAll() + entry)
        entry
    }

    /**
     * 修改已导入歌曲的歌名/歌手/封面。新选的封面会拷进私有目录，
     * 传 null 表示沿用原来的封面。找不到这条记录时返回 null。
     */
    fun updateMetadata(id: String, title: String, artist: String, coverUri: Uri?): ImportedEntry? {
        val entries = loadAll()
        val index = entries.indexOfFirst { it.track.platformId == id }
        if (index < 0) return null

        val old = entries[index]
        val artworkUrl = when {
            coverUri == null -> old.track.artworkUrl
            coverUri.scheme == "content" -> Uri.fromFile(File(saveCover(coverUri))).toString()
            else -> coverUri.toString()
        }
        val updatedEntry = old.copy(
            track = old.track.copy(
                title = title.ifBlank { "未命名" },
                artist = artist.ifBlank { "未知歌手" },
                artworkUrl = artworkUrl,
            ),
        )
        val updated = entries.toMutableList()
        updated[index] = updatedEntry
        saveAll(updated)
        return updatedEntry
    }

    /**
     * 删除一条导入记录：音频文件和私有目录里的封面一起删掉。
     * 找不到记录时返回 false。
     */
    fun delete(id: String): Boolean {
        val entries = loadAll()
        val entry = entries.firstOrNull { it.track.platformId == id } ?: return false
        entry.audioFile.delete()
        entry.track.artworkUrl?.let { url ->
            runCatching {
                if (url.startsWith("file://")) Uri.parse(url).path
                else url.takeIf { it.startsWith(coverDir.absolutePath) }
            }.getOrNull()?.let { path ->
                if (path.startsWith(coverDir.absolutePath)) File(path).delete()
            }
        }
        saveAll(entries.filterNot { it.track.platformId == id })
        return true
    }

    /** 选中文件的展示名，用来预填歌名；取不到就用路径最后一段。 */
    fun displayName(uri: Uri): String = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) {
                    cursor.getString(cursor.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME))
                } else null
            }
    }.getOrNull()?.substringBeforeLast('.')?.takeIf { it.isNotBlank() }
        ?: uri.lastPathSegment?.substringAfterLast('/')?.substringBeforeLast('.')
        ?: "未命名"

    private fun copyToFile(sourceUri: Uri, dest: File) {
        val input = context.contentResolver.openInputStream(sourceUri)
            ?: throw IllegalStateException("无法读取选中的文件")
        input.use { dest.outputStream().use { output -> it.copyTo(output) } }
    }

    private fun saveCover(coverUri: Uri): String {
        val file = File(coverDir, "${UUID.randomUUID()}.cover")
        copyToFile(coverUri, file)
        return file.absolutePath
    }

    private fun readDuration(uri: Uri): Long = runCatching {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } finally {
            retriever.release()
        }
    }.getOrDefault(0L)

    private fun saveAll(entries: List<ImportedEntry>) {
        val arr = JSONArray()
        entries.forEach { arr.put(it.toJson()) }
        prefs.edit().putString(KEY_ENTRIES, arr.toString()).apply()
    }

    private fun ImportedEntry.toJson() = JSONObject().apply {
        put("id", track.platformId)
        put("title", track.title)
        put("artist", track.artist)
        put("album", track.album)
        put("durationMs", track.durationMs)
        put("artworkUrl", track.artworkUrl.orEmpty())
        put("audioFile", audioFile.name)
    }

    private fun JSONObject.toEntry(): ImportedEntry? {
        val id = optString("id").takeIf { it.isNotBlank() } ?: return null
        val audioFile = File(audioDir, optString("audioFile"))
        if (!audioFile.exists()) return null
        val track = Track(
            platform = Track.PLATFORM_IMPORTED,
            platformId = id,
            title = optString("title").ifBlank { "未命名" },
            artist = optString("artist").ifBlank { "未知歌手" },
            album = optString("album").ifBlank { DEFAULT_ALBUM },
            durationMs = optLong("durationMs"),
            artworkUrl = optString("artworkUrl").takeIf { it.isNotBlank() },
        )
        return ImportedEntry(track, audioFile)
    }

    private companion object {
        const val PREFS_NAME = "imported_tracks"
        const val KEY_ENTRIES = "entries"
        const val DIR_AUDIO = "imported"
        const val DIR_COVER = "imported_covers"
        const val DEFAULT_ALBUM = "导入音乐"
    }
}
