package com.example.musicplayer.source

import android.net.Uri
import com.example.musicplayer.model.Album
import com.example.musicplayer.model.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random

/**
 * QQ 音乐音源。
 * 用网页版 u.y.qq.com 的公开接口：搜索拿歌曲信息，播放时现取带 vkey 的临时地址。
 * 匿名就能取到免费曲目的地址；VIP/付费曲目必须登录（Cookie），会员或单独购买过才有地址。
 * 临时地址同样只缓存 10 分钟，绝不写进歌单。
 */
class QqMusicSource : MusicSource {

    override val platform: String = Track.PLATFORM_QQ

    private data class CachedUrl(val url: String, val expiresAt: Long)

    private val urlCache = ConcurrentHashMap<String, CachedUrl>()

    private data class TrackInfo(val title: String, val artist: String)

    /** 播放前记录的曲目信息，取址被拒时用来按歌名找可播版本。 */
    private val trackInfo = ConcurrentHashMap<String, TrackInfo>()

    /** 找不到替代版本时记一下，避免每次加载都重复搜索。 */
    private val fallbackBlockedUntil = ConcurrentHashMap<String, Long>()

    /** vkey 接口要求带设备号，同一个号保持固定即可。 */
    private val guid = (1_000_000_000L + Random.nextLong(9_000_000_000L)).toString()

    override suspend fun search(query: String): List<Track> = withContext(Dispatchers.IO) {
        if (query.isBlank()) return@withContext emptyList()

        val json = postJson(
            JSONObject().put(
                "req",
                JSONObject()
                    .put("module", "music.search.SearchCgiService")
                    .put("method", "DoSearchForQQMusicDesktop")
                    .put(
                        "param",
                        JSONObject()
                            .put("grp", 1)
                            .put("num_per_page", 30)
                            .put("page_num", 1)
                            .put("query", query)
                            .put("search_type", 0),
                    ),
            ),
        )
        val songs = json.optJSONObject("req")
            ?.optJSONObject("data")
            ?.optJSONObject("body")
            ?.optJSONObject("song")
            ?.optJSONArray("list") ?: return@withContext emptyList()

        val parsed = (0 until songs.length()).mapNotNull { index ->
            val song = songs.optJSONObject(index) ?: return@mapNotNull null
            val mid = song.optString("mid")
            if (mid.isBlank()) return@mapNotNull null

            Track(
                platform = platform,
                platformId = mid,
                title = song.optString("name").ifBlank { "未知歌曲" },
                artist = joinArtists(song.optJSONArray("singer")),
                album = song.optJSONObject("album")?.optString("name").orEmpty()
                    .ifBlank { "未知专辑" },
                durationMs = song.optLong("interval") * 1000L,
                artworkUrl = artworkUrl(song),
                // pay_play=1 表示需要会员或付费购买，匿名取址会返回 104003（无权限）
                isVip = (song.optJSONObject("pay")?.optInt("pay_play") ?: 0) == 1,
                playable = isFreePlayable(song),
                // hotness 字段只有图标没有数值，改用本站排名当热度：越靠前越大
                popularity = songs.length() - index,
            )
        }
        // 付费曲目能不能播取决于账号权益（会员/已购/限免），搜索接口看不出来，实际试取一次
        return@withContext applyRealPlayability(parsed)
    }

    /**
     * 封面地址：搜索结果的 album 对象里一般有 picUrl；
     * 没有时用 albumMID 拼 QQ 的封面 CDN 地址，格式是固定的。
     */
    private fun artworkUrl(song: JSONObject): String? {
        val album = song.optJSONObject("album")
        val picUrl = album?.optString("picUrl").orEmpty()
        if (picUrl.isNotBlank()) return picUrl
        val albumMid = album?.optString("mid").orEmpty()
            .ifBlank { song.optString("albummid") }
        return albumMid.takeIf { it.isNotBlank() }
            ?.let { "https://y.qq.com/music/photo_new/T002R500x500M000$it.jpg" }
    }

    /** 按专辑名搜索（search_type=2）。专辑用 albumMID 作为平台内 ID。 */
    override suspend fun searchAlbums(query: String): List<Album> = withContext(Dispatchers.IO) {
        if (query.isBlank()) return@withContext emptyList()

        val json = postJson(
            JSONObject().put(
                "req",
                JSONObject()
                    .put("module", "music.search.SearchCgiService")
                    .put("method", "DoSearchForQQMusicDesktop")
                    .put(
                        "param",
                        JSONObject()
                            .put("grp", 1)
                            .put("num_per_page", 10)
                            .put("page_num", 1)
                            .put("query", query)
                            .put("search_type", 2),
                    ),
            ),
        )
        val albums = json.optJSONObject("req")
            ?.optJSONObject("data")
            ?.optJSONObject("body")
            ?.optJSONObject("album")
            ?.optJSONArray("list") ?: return@withContext emptyList()

        (0 until albums.length()).mapNotNull { index ->
            val album = albums.optJSONObject(index) ?: return@mapNotNull null
            val mid = album.optString("albumMID")
            if (mid.isBlank()) return@mapNotNull null

            Album(
                platform = platform,
                albumId = mid,
                name = album.optString("albumName").ifBlank { "未知专辑" },
                artist = album.optString("singerName").ifBlank {
                    joinArtists(album.optJSONArray("singer_list"))
                },
                songCount = album.optInt("song_count"),
            )
        }
    }

    /**
     * 专辑曲目：AlbumSongList 必须带 albumID（不知道时给 0），否则直接报 500001；
     * 返回结构是 req.data.songList（没有 body 层），每项套一层 songInfo，
     * 且默认按 index_album 倒序返回，这里按序号排正。
     */
    override suspend fun albumTracks(albumId: String): List<Track> = withContext(Dispatchers.IO) {
        val json = postJson(
            JSONObject().put(
                "req",
                JSONObject()
                    .put("module", "music.musichallAlbum.AlbumSongList")
                    .put("method", "GetAlbumSongList")
                    .put(
                        "param",
                        JSONObject()
                            .put("albumMid", albumId)
                            .put("albumID", 0)
                            .put("begin", 0)
                            .put("num", 100)
                            .put("order", 0),
                    ),
            ),
        )
        val songs = json.optJSONObject("req")
            ?.optJSONObject("data")
            ?.optJSONArray("songList") ?: return@withContext emptyList()

        val parsed = (0 until songs.length()).mapNotNull { index ->
            val song = songs.optJSONObject(index)?.optJSONObject("songInfo")
                ?: return@mapNotNull null
            val mid = song.optString("mid")
            if (mid.isBlank()) return@mapNotNull null

            song.optInt("index_album", index + 1) to Track(
                platform = platform,
                platformId = mid,
                title = song.optString("name").ifBlank { "未知歌曲" },
                artist = joinArtists(song.optJSONArray("singer")),
                album = song.optJSONObject("album")?.optString("name").orEmpty()
                    .ifBlank { "未知专辑" },
                durationMs = song.optLong("interval") * 1000L,
                artworkUrl = artworkUrl(song),
                isVip = (song.optJSONObject("pay")?.optInt("pay_play") ?: 0) == 1,
                playable = isFreePlayable(song),
            )
        }.sortedBy { it.first }.map { it.second }
        // 专辑里的付费曲目同样试取一次，已购/会员曲目不会被误置灰
        return@withContext applyRealPlayability(parsed)
    }

    /**
     * 当前账号的歌单：创建的走 fcg_user_created_diss，收藏的走 fcg_get_profile_order_asset。
     * 收藏接口必须带 loginUin 证明是本人，否则返回 code=4000(privacy) 看不到内容。
     * 两个接口各自兜底，一个挂了不影响另一个。
     */
    override suspend fun fetchUserPlaylists(): List<RemotePlaylist> = withContext(Dispatchers.IO) {
        val uin = QqCookieStore.uin.ifBlank { return@withContext emptyList() }
        val created = runCatching { fetchCreatedPlaylists(uin) }.getOrDefault(emptyList())
        val collected = runCatching { fetchCollectedPlaylists(uin) }.getOrDefault(emptyList())
        created + collected
    }

    private fun fetchCreatedPlaylists(uin: String): List<RemotePlaylist> {
        val url = "https://c.y.qq.com/rsc/fcgi-bin/fcg_user_created_diss" +
            "?hostUin=0&hostuin=$uin&sin=0&size=500&g_tk=5381&loginUin=0" +
            "&format=json&inCharset=utf8&outCharset=utf-8&notice=0&platform=yqq.json&needNewCode=0"
        val json = JSONObject(getRaw(url, "https://y.qq.com/portal/profile.html"))
        val list = json.optJSONObject("data")?.optJSONArray("disslist") ?: return emptyList()
        return (0 until list.length()).mapNotNull { i ->
            val item = list.optJSONObject(i) ?: return@mapNotNull null
            // tid=0 是 QZone 背景音乐这种占位项，没有真实曲目，跳过
            val tid = item.optString("tid").takeIf { it.isNotBlank() && it != "0" }
                ?: return@mapNotNull null
            RemotePlaylist(
                platform = platform,
                id = tid,
                name = item.optString("diss_name").ifBlank { "未知歌单" },
                coverUrl = item.optString("diss_cover").takeIf { it.isNotBlank() },
                trackCount = item.optInt("song_cnt"),
                isCollected = false,
            )
        }
    }

    private fun fetchCollectedPlaylists(uin: String): List<RemotePlaylist> {
        val url = "https://c.y.qq.com/fav/fcgi-bin/fcg_get_profile_order_asset.fcg" +
            "?ct=20&cid=205360956&userid=$uin&reqtype=3&sin=0&ein=500" +
            "&format=json&g_tk=5381&loginUin=$uin"
        val json = JSONObject(getRaw(url, "https://y.qq.com/portal/profile.html?uin=$uin"))
        val list = json.optJSONObject("data")?.optJSONArray("cdlist") ?: return emptyList()
        return (0 until list.length()).mapNotNull { i ->
            val item = list.optJSONObject(i) ?: return@mapNotNull null
            val id = item.optString("dissid").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            RemotePlaylist(
                platform = platform,
                id = id,
                name = item.optString("dissname").ifBlank { "未知歌单" },
                coverUrl = item.optString("logo").takeIf { it.isNotBlank() },
                trackCount = item.optInt("songnum"),
                isCollected = true,
            )
        }
    }

    /**
     * 歌单详情走 fcg_ucc_getcdinfo_byids_cp，返回的 songlist 字段和搜索接口一致，
     * 直接复用同一套解析；付费曲目同样用 applyRealPlayability 修正一次。
     */
    override suspend fun fetchPlaylistTracks(playlistId: String): List<Track> = withContext(Dispatchers.IO) {
        val url = "https://c.y.qq.com/qzone/fcg-bin/fcg_ucc_getcdinfo_byids_cp.fcg" +
            "?type=1&utf8=1&disstid=$playlistId&loginUin=0"
        val json = getJsonp(url, "https://y.qq.com/n/yqq/playlist")
        val songs = json.optJSONArray("cdlist")?.optJSONObject(0)?.optJSONArray("songlist")
            ?: return@withContext emptyList()

        val parsed = (0 until songs.length()).mapNotNull { index ->
            val song = songs.optJSONObject(index) ?: return@mapNotNull null
            val mid = song.optString("songmid")
            if (mid.isBlank()) return@mapNotNull null
            Track(
                platform = platform,
                platformId = mid,
                title = song.optString("songname").ifBlank { "未知歌曲" },
                artist = joinArtists(song.optJSONArray("singer")),
                album = song.optString("albumname").ifBlank { "未知专辑" },
                durationMs = song.optLong("interval") * 1000L,
                artworkUrl = artworkUrl(song),
                isVip = (song.optJSONObject("pay")?.optInt("pay_play") ?: 0) == 1,
                playable = isFreePlayable(song),
            )
        }
        return@withContext applyVerifiedPlayability(parsed)
    }

    /**
     * 逐首确认能不能播：能直接取到地址、或者能找到同名替代版本的都算可播。
     * 歌单接口里 pay_play=0 不代表真的能播（有的版本接口返回 104003），
     * 所以导入时统一实测一次，不能播的在列表里置灰。
     */
    override suspend fun checkPlayability(tracks: List<Track>): Map<String, Boolean> =
        withContext(Dispatchers.IO) {
            val targets = tracks.filter { it.platform == platform }
            if (targets.isEmpty()) return@withContext emptyMap()
            targets.forEach { rememberTrack(it) }
            val direct = runCatching { fetchPlayUrls(targets.map { it.platformId }) }
                .getOrNull().orEmpty()
            val result = HashMap<String, Boolean>(targets.size)
            targets.forEach { track ->
                if (direct.containsKey(track.platformId)) {
                    result[track.platformId] = true
                    return@forEach
                }
                // 受限版本再确认有没有同名可播版本；有就顺手把地址缓存下来
                val fallback = fallbackPlayUrl(track.platformId)
                if (fallback != null) {
                    urlCache[track.platformId] = CachedUrl(
                        fallback,
                        System.currentTimeMillis() + CACHE_TTL_MS,
                    )
                }
                result[track.platformId] = fallback != null
            }
            result
        }

    private suspend fun applyVerifiedPlayability(tracks: List<Track>): List<Track> {
        val result = runCatching { checkPlayability(tracks) }.getOrNull() ?: return tracks
        if (result.isEmpty()) return tracks
        return tracks.map { track ->
            val playable = result[track.platformId] ?: track.playable
            if (playable == track.playable) track else track.copy(playable = playable)
        }
    }

    /**
     * 不需要任何权益就能播的：pay_play=0（免费）且平台有音频文件（size_128mp3 > 0）。
     * 付费曲目这里先判不可播，再由 applyRealPlayability 用真实取址结果修正。
     */
    private fun isFreePlayable(song: JSONObject): Boolean {
        val needsPay = (song.optJSONObject("pay")?.optInt("pay_play") ?: 0) == 1
        val file = song.optJSONObject("file")
        val hasAudio = file == null || file.optLong("size_128mp3", 0L) > 0L
        return !needsPay && hasAudio
    }

    /**
     * 对付费曲目（pay_play=1）批量试取播放地址：vkey 接口是按当前账号权益返回的，
     * 会员、单曲购买、限免都会拿到地址。拿到地址的改判可播。
     * 试取的地址不缓存：它是搜索那一刻签发的，等用户点到播放时可能即将过期，
     * 用旧地址播放会中途断流。播放时 resolve 会新鲜取址并缓存。
     */
    private fun applyRealPlayability(tracks: List<Track>): List<Track> {
        val pending = tracks.filter { !it.playable && it.isVip }
        if (pending.isEmpty()) return tracks

        val fetched = runCatching { fetchPlayUrls(pending.map { it.platformId }) }
            .getOrElse { return tracks }
        if (fetched.isEmpty()) return tracks

        return tracks.map { track ->
            if (!track.playable && fetched.containsKey(track.platformId)) {
                track.copy(playable = true)
            } else {
                track
            }
        }
    }

    /** 清掉某首歌的缓存地址，断流重试时强制重新取址。 */
    override fun evictCache(platformId: String) {
        urlCache.remove(platformId)
    }

    /** 批量取 vkey，一次请求检测多首。返回能拿到地址的 mid → 完整 URL。 */
    private fun fetchPlayUrls(mids: List<String>): Map<String, String> {
        val uin = QqCookieStore.uin.ifBlank { "0" }
        val midArray = JSONArray()
        val typeArray = JSONArray()
        mids.forEach { midArray.put(it); typeArray.put(0) }
        val payload = JSONObject()
            .put(
                "req",
                JSONObject()
                    .put("module", "vkey.GetVkeyServer")
                    .put("method", "CgiGetVkey")
                    .put(
                        "param",
                        JSONObject()
                            .put("guid", guid)
                            .put("songmid", midArray)
                            .put("songtype", typeArray)
                            .put("uin", uin)
                            .put("loginflag", 1)
                            .put("platform", "20"),
                    ),
            )
            .put(
                "comm",
                JSONObject()
                    .put("uin", uin.toLongOrNull() ?: 0L)
                    .put("format", "json")
                    .put("ct", 24)
                    .put("cv", 0)
                    .put("tmeAppID", "qqmusic"),
            )

        val data = postJson(payload).optJSONObject("req")?.optJSONObject("data")
            ?: return emptyMap()
        val infos = data.optJSONArray("midurlinfo") ?: return emptyMap()
        val sip = data.optJSONArray("sip")?.optString(0).orEmpty()
            .ifBlank { "https://ws.stream.qqmusic.qq.com/" }
            .replaceFirst("http://", "https://").trimEnd('/')

        return (0 until infos.length()).mapNotNull { i ->
            val info = infos.optJSONObject(i) ?: return@mapNotNull null
            val mid = info.optString("songmid")
            val purl = info.optString("purl")
            if (mid.isBlank() || purl.isBlank()) return@mapNotNull null
            val url = if (purl.startsWith("http")) purl else sip + "/" + purl.trimStart('/')
            mid to url
        }.toMap()
    }

    override fun resolve(platformId: String): ResolvedAudio {
        val cached = urlCache[platformId]
        if (cached != null && cached.expiresAt > System.currentTimeMillis()) {
            return ResolvedAudio(Uri.parse(cached.url), MUSIC_HEADERS)
        }

        // 有些歌单存的是受限版本（vkey 返回 104003），
        // 这时退回按歌名/歌手搜同名可播版本
        val url = fetchPlayUrl(platformId) ?: fallbackPlayUrl(platformId) ?: throw IOException(
            if (QqCookieStore.isLoggedIn) {
                "这首歌没有可用音源（可能需要会员或单独购买）"
            } else {
                "这首歌需要 QQ 音乐会员/购买，匿名只能播放免费曲目"
            },
        )

        urlCache[platformId] = CachedUrl(url, System.currentTimeMillis() + CACHE_TTL_MS)
        return ResolvedAudio(Uri.parse(url), MUSIC_HEADERS)
    }

    override fun rememberTrack(track: Track) {
        if (track.platform != platform) return
        val title = track.title.trim()
        if (title.isBlank()) return
        trackInfo[track.platformId] = TrackInfo(title, track.artist)
    }

    private data class SearchCandidate(val mid: String, val title: String, val artist: String)

    /**
     * 取不到地址时的兜底：按「歌名 + 歌手」搜一次，挑同名且能取到 vkey 的版本。
     * 只对已知歌名的曲目生效，搜不到就短暂记住失败，避免反复请求。
     */
    private fun fallbackPlayUrl(platformId: String): String? {
        val blockedUntil = fallbackBlockedUntil[platformId] ?: 0L
        if (blockedUntil > System.currentTimeMillis()) return null
        val info = trackInfo[platformId] ?: return null

        val candidates = runCatching {
            fetchSearchCandidates("${info.title} ${info.artist}".trim())
        }.getOrNull().orEmpty()
        val wantedTitle = normalizeTitle(info.title)
        val matched = candidates
            .filter { it.mid != platformId }
            .map { candidate ->
                val title = normalizeTitle(candidate.title)
                val score = when {
                    title == wantedTitle -> 2
                    title.contains(wantedTitle) || wantedTitle.contains(title) -> 1
                    else -> 0
                }
                candidate to score
            }
            .filter { it.second > 0 }
            .sortedByDescending { pair ->
                pair.second + if (info.artist.isNotBlank() && pair.first.artist.contains(info.artist)) 1 else 0
            }
            .take(5)
            .map { it.first }

        val urls = if (matched.isEmpty()) {
            emptyMap()
        } else {
            runCatching { fetchPlayUrls(matched.map { it.mid }) }.getOrNull().orEmpty()
        }
        val url = matched.firstNotNullOfOrNull { urls[it.mid] }
        if (url == null) {
            fallbackBlockedUntil[platformId] = System.currentTimeMillis() + FALLBACK_BLOCK_MS
        }
        return url
    }

    /** 同步搜索，供解析线程上的兜底逻辑使用。 */
    private fun fetchSearchCandidates(query: String): List<SearchCandidate> {
        val json = postJson(
            JSONObject().put(
                "req",
                JSONObject()
                    .put("module", "music.search.SearchCgiService")
                    .put("method", "DoSearchForQQMusicDesktop")
                    .put(
                        "param",
                        JSONObject()
                            .put("grp", 1)
                            .put("num_per_page", 30)
                            .put("page_num", 1)
                            .put("query", query)
                            .put("search_type", 0),
                    ),
            ),
        )
        val songs = json.optJSONObject("req")
            ?.optJSONObject("data")
            ?.optJSONObject("body")
            ?.optJSONObject("song")
            ?.optJSONArray("list") ?: return emptyList()
        return (0 until songs.length()).mapNotNull { index ->
            val song = songs.optJSONObject(index) ?: return@mapNotNull null
            val mid = song.optString("mid")
            if (mid.isBlank()) return@mapNotNull null
            SearchCandidate(
                mid = mid,
                title = song.optString("name"),
                artist = joinArtists(song.optJSONArray("singer")),
            )
        }
    }

    private fun normalizeTitle(value: String): String =
        value.replace(Regex("[\\s\\u3000]+"), "").lowercase()

    /** 取 vkey。登录后把 Cookie 和 uin 一起带上，会员/已购曲目才有 purl。 */
    private fun fetchPlayUrl(mid: String): String? {
        val uin = QqCookieStore.uin.ifBlank { "0" }
        val payload = JSONObject()
            .put(
                "req",
                JSONObject()
                    .put("module", "vkey.GetVkeyServer")
                    .put("method", "CgiGetVkey")
                    .put(
                        "param",
                        JSONObject()
                            .put("guid", guid)
                            .put("songmid", JSONArray().put(mid))
                            .put("songtype", JSONArray().put(0))
                            .put("uin", uin)
                            .put("loginflag", 1)
                            .put("platform", "20"),
                    ),
            )
            .put(
                "comm",
                JSONObject()
                    .put("uin", uin.toLongOrNull() ?: 0L)
                    .put("format", "json")
                    .put("ct", 24)
                    .put("cv", 0)
                    .put("tmeAppID", "qqmusic"),
            )

        val data = postJson(payload).optJSONObject("req")?.optJSONObject("data") ?: return null
        val purl = data.optJSONArray("midurlinfo")?.optJSONObject(0)?.optString("purl").orEmpty()
        if (purl.isBlank()) return null
        if (purl.startsWith("http")) return purl

        val sip = data.optJSONArray("sip")?.optString(0).orEmpty()
            .ifBlank { "https://ws.stream.qqmusic.qq.com/" }
        return sip.replaceFirst("http://", "https://").trimEnd('/') + "/" + purl.trimStart('/')
    }

    /** GET c.y.qq.com 接口，带登录 Cookie 和指定 Referer，返回原始响应文本。 */
    private fun getRaw(url: String, referer: String): String {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            requestMethod = "GET"
            MUSIC_HEADERS.forEach { (key, value) -> setRequestProperty(key, value) }
            setRequestProperty("Referer", referer)
            if (QqCookieStore.hasCookie) {
                setRequestProperty("Cookie", QqCookieStore.cookie)
            }
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299) throw IOException("请求 QQ 音乐失败: HTTP $code")
            return connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    /**
     * c.y.qq.com 的部分接口返回 JSONP（jsonCallback({...}) / MusicJsonCallback(...)），
     * 先剥掉外壳再解析。用第一个 '(' 和最后一个 ')' 定位，兼容 JSON 内容里嵌套括号。
     */
    private fun getJsonp(url: String, referer: String): JSONObject {
        val raw = getRaw(url, referer).trim()
        val start = raw.indexOf('(')
        val end = raw.lastIndexOf(')')
        val body = if (start >= 0 && end > start) raw.substring(start + 1, end) else raw
        return JSONObject(body)
    }

    private fun postJson(payload: JSONObject): JSONObject {
        val connection = (URL(API_URL).openConnection() as HttpURLConnection).apply {
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            requestMethod = "POST"
            doOutput = true
            MUSIC_HEADERS.forEach { (key, value) -> setRequestProperty(key, value) }
            setRequestProperty("Content-Type", "application/json")
            if (QqCookieStore.hasCookie) {
                setRequestProperty("Cookie", QqCookieStore.cookie)
            }
        }
        try {
            connection.outputStream.use { it.write(payload.toString().toByteArray()) }
            val code = connection.responseCode
            if (code !in 200..299) throw IOException("请求 QQ 音乐失败: HTTP $code")
            return JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
        } finally {
            connection.disconnect()
        }
    }

    private fun joinArtists(artists: JSONArray?): String {
        if (artists == null || artists.length() == 0) return "未知歌手"
        return (0 until artists.length())
            .mapNotNull { artists.optJSONObject(it)?.optString("name")?.takeIf(String::isNotBlank) }
            .joinToString("/")
            .ifBlank { "未知歌手" }
    }

    private companion object {
        const val API_URL = "https://u.y.qq.com/cgi-bin/musicu.fcg"
        const val TIMEOUT_MS = 8_000
        const val CACHE_TTL_MS = 10 * 60 * 1000L
        const val FALLBACK_BLOCK_MS = 5 * 60 * 1000L

        val MUSIC_HEADERS = mapOf(
            "User-Agent" to "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36",
            "Referer" to "https://y.qq.com/",
            "Origin" to "https://y.qq.com",
        )
    }
}
