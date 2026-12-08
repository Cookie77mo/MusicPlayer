package com.example.musicplayer.source

import android.net.Uri
import android.util.Base64
import com.example.musicplayer.model.Album
import com.example.musicplayer.model.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.math.BigInteger
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * 网易云音源。
 * 用网页版的公开接口：搜索拿歌曲信息，播放时现取带签名的临时音频地址。
 * 临时地址会过期，所以只在内存里缓存 10 分钟，绝不写进歌单。
 */
class NeteaseMusicSource : MusicSource {

    override val platform: String = Track.PLATFORM_NETEASE

    private data class CachedUrl(val url: String, val expiresAt: Long)

    private val urlCache = ConcurrentHashMap<String, CachedUrl>()

    override suspend fun search(query: String): List<Track> = withContext(Dispatchers.IO) {
        if (query.isBlank()) return@withContext emptyList()

        // 用云搜索接口：它额外返回 privilege，能直接看出当前账号能不能播
        val json = postForm(
            "/api/cloudsearch/pc",
            "s=${URLEncoder.encode(query, "UTF-8")}&type=1&offset=0&total=true&limit=30",
        )
        val songs = json.optJSONObject("result")?.optJSONArray("songs")
            ?: return@withContext emptyList()

        (0 until songs.length()).mapNotNull { index ->
            val song = songs.optJSONObject(index) ?: return@mapNotNull null
            val id = song.optLong("id")
            if (id <= 0L) return@mapNotNull null

            Track(
                platform = platform,
                platformId = id.toString(),
                title = song.optString("name").ifBlank { "未知歌曲" },
                artist = joinArtists(song.optJSONArray("ar") ?: song.optJSONArray("artists")),
                album = song.optJSONObject("al")?.optString("name").orEmpty()
                    .ifBlank { song.optJSONObject("album")?.optString("name").orEmpty() }
                    .ifBlank { "未知专辑" },
                durationMs = song.optLong("dt").takeIf { it > 0L } ?: song.optLong("duration"),
                artworkUrl = artworkUrl(song),
                // fee=1 会员、fee=4 数字专辑
                isVip = song.optInt("fee") == 1 || song.optInt("fee") == 4,
                playable = isPlayable(song),
                // 接口不给播放量，用本站排名当热度：越靠前越大
                popularity = songs.length() - index,
            )
        }
    }

    /**
     * 能不能播由 privilege 里的实际权益决定，不看 fee 标记：
     * st < 0 表示平台无版权；pl 是当前账号可播的最高码率，0 表示该账号播不了
     * （没会员、没购买）。账号有会员或歌曲限免时 pl > 0，就正常显示不置灰。
     * 个别歌曲没有 privilege 字段时，当作可播处理，交给播放时的取址结果兜底。
     */
    private fun isPlayable(song: JSONObject): Boolean {
        val privilege = song.optJSONObject("privilege") ?: return true
        return privilege.optInt("st", 0) >= 0 && privilege.optInt("pl", 0) > 0
    }

    /** 封面地址：搜索和专辑接口都在 al.picUrl 里，个别老字段叫 album.picUrl。 */
    private fun artworkUrl(song: JSONObject): String? =
        song.optJSONObject("al")?.optString("picUrl")?.takeIf { it.isNotBlank() }
            ?: song.optJSONObject("album")?.optString("picUrl")?.takeIf { it.isNotBlank() }

    /** 按专辑名搜索（type=10 是网易云的专辑搜索）。 */
    override suspend fun searchAlbums(query: String): List<Album> = withContext(Dispatchers.IO) {
        if (query.isBlank()) return@withContext emptyList()

        val encoded = URLEncoder.encode(query, "UTF-8")
        val json = getJson(
            "https://music.163.com/api/search/get/web" +
                "?csrf_token=&type=10&offset=0&total=true&limit=10&s=$encoded",
        )
        val albums = json.optJSONObject("result")?.optJSONArray("albums")
            ?: return@withContext emptyList()

        (0 until albums.length()).mapNotNull { index ->
            val album = albums.optJSONObject(index) ?: return@mapNotNull null
            val id = album.optLong("id")
            if (id <= 0L) return@mapNotNull null

            Album(
                platform = platform,
                albumId = id.toString(),
                name = album.optString("name").ifBlank { "未知专辑" },
                artist = album.optJSONObject("artist")?.optString("name").orEmpty()
                    .ifBlank { "未知歌手" },
                songCount = album.optInt("size"),
            )
        }
    }

    /** 专辑详情用 v1 接口，返回的曲目字段是 ar/al/dt，和搜索接口不同。 */
    override suspend fun albumTracks(albumId: String): List<Track> = withContext(Dispatchers.IO) {
        val json = getJson("https://music.163.com/api/v1/album/$albumId")
        val songs = json.optJSONArray("songs") ?: return@withContext emptyList()

        (0 until songs.length()).mapNotNull { index ->
            val song = songs.optJSONObject(index) ?: return@mapNotNull null
            val id = song.optLong("id")
            if (id <= 0L) return@mapNotNull null

            Track(
                platform = platform,
                platformId = id.toString(),
                title = song.optString("name").ifBlank { "未知歌曲" },
                artist = joinArtists(song.optJSONArray("ar") ?: song.optJSONArray("artists")),
                album = song.optJSONObject("al")?.optString("name").orEmpty()
                    .ifBlank { song.optJSONObject("album")?.optString("name").orEmpty() }
                    .ifBlank { "未知专辑" },
                durationMs = song.optLong("dt").takeIf { it > 0L } ?: song.optLong("duration"),
                artworkUrl = artworkUrl(song)
                    ?: json.optJSONObject("album")?.optString("picUrl")?.takeIf { it.isNotBlank() },
                isVip = song.optInt("fee") == 1 || song.optInt("fee") == 4,
                playable = isPlayable(song),
            )
        }
    }

    /**
     * 当前账号的歌单（创建 + 收藏在同一个列表里）。
     * 先拿自己的 uid，再拉歌单列表；没登录 Cookie 时拿不到 uid，直接返回空。
     */
    override suspend fun fetchUserPlaylists(): List<RemotePlaylist> = withContext(Dispatchers.IO) {
        if (!NeteaseCookieStore.hasCookie) return@withContext emptyList()

        val account = getJson("https://music.163.com/api/nuser/account/get")
        val uid = account.optJSONObject("account")?.optLong("id")?.takeIf { it > 0L }
            ?: account.optJSONObject("profile")?.optLong("userId")?.takeIf { it > 0L }
            ?: return@withContext emptyList()

        val json = getJson("https://music.163.com/api/user/playlist?uid=$uid&limit=1000&offset=0")
        val list = json.optJSONArray("playlist") ?: return@withContext emptyList()
        (0 until list.length()).mapNotNull { index ->
            val item = list.optJSONObject(index) ?: return@mapNotNull null
            val id = item.optLong("id").takeIf { it > 0L }?.toString() ?: return@mapNotNull null
            RemotePlaylist(
                platform = platform,
                id = id,
                name = item.optString("name").ifBlank { "未知歌单" },
                coverUrl = item.optString("coverImgUrl").takeIf { it.isNotBlank() },
                trackCount = item.optInt("trackCount"),
                isCollected = item.optBoolean("subscribed"),
            )
        }
    }

    /**
     * 歌单详情接口返回的曲目字段（ar/al/dt/fee）和搜索接口一致；
     * 可播性要看并行返回的 privileges，按歌曲 id 挂回每首歌上，复用 isPlayable。
     */
    override suspend fun fetchPlaylistTracks(playlistId: String): List<Track> = withContext(Dispatchers.IO) {
        val json = getJson("https://music.163.com/api/v6/playlist/detail?id=$playlistId&n=10000&s=8")
        val playlist = json.optJSONObject("playlist") ?: return@withContext emptyList()
        val tracks = playlist.optJSONArray("tracks") ?: return@withContext emptyList()
        val privileges = playlist.optJSONArray("privileges")

        val privilegeById = HashMap<Long, JSONObject>()
        if (privileges != null) {
            for (i in 0 until privileges.length()) {
                val p = privileges.optJSONObject(i) ?: continue
                privilegeById[p.optLong("id")] = p
            }
        }

        (0 until tracks.length()).mapNotNull { index ->
            val song = tracks.optJSONObject(index) ?: return@mapNotNull null
            val id = song.optLong("id")
            if (id <= 0L) return@mapNotNull null
            privilegeById[id]?.let { song.put("privilege", it) }

            Track(
                platform = platform,
                platformId = id.toString(),
                title = song.optString("name").ifBlank { "未知歌曲" },
                artist = joinArtists(song.optJSONArray("ar") ?: song.optJSONArray("artists")),
                album = song.optJSONObject("al")?.optString("name").orEmpty()
                    .ifBlank { song.optJSONObject("album")?.optString("name").orEmpty() }
                    .ifBlank { "未知专辑" },
                durationMs = song.optLong("dt").takeIf { it > 0L } ?: song.optLong("duration"),
                artworkUrl = artworkUrl(song),
                isVip = song.optInt("fee") == 1 || song.optInt("fee") == 4,
                playable = isPlayable(song),
            )
        }
    }

    /**
     * 会阻塞当前线程做一次 HTTP 请求，被播放器的加载线程调用，是可接受的。
     * 登录后（带 Cookie）会员曲目能拿到地址；没登录或确实无版权时 url 为空，抛异常让播放器跳下一首。
     */
    override fun resolve(platformId: String): ResolvedAudio {
        val cached = urlCache[platformId]
        if (cached != null && cached.expiresAt > System.currentTimeMillis()) {
            return ResolvedAudio(Uri.parse(cached.url), MUSIC_HEADERS)
        }

        // 先要高品质，拿不到再退回标准音质
        val url = fetchPlayUrl(platformId, "exhigh") ?: fetchPlayUrl(platformId, "standard")
            ?: throw IOException("这首歌没有可用音源（会员未登录或版权限制）")

        urlCache[platformId] = CachedUrl(url, System.currentTimeMillis() + CACHE_TTL_MS)
        return ResolvedAudio(Uri.parse(url), MUSIC_HEADERS)
    }

    /** 清掉某首歌的缓存地址，断流重试时强制重新取址。 */
    override fun evictCache(platformId: String) {
        urlCache.remove(platformId)
    }

    /**
     * 网页版的取址接口必须走 weapi 加密（AES + RSA），普通的 /api/ 接口对会员曲目一律返回 -110。
     * 带上登录 Cookie 后，会员曲目能拿到完整地址；免费曲目不需要登录也能取。
     */
    private fun fetchPlayUrl(platformId: String, level: String): String? {
        val payload = JSONObject()
            .put("ids", "[$platformId]")
            .put("level", level)
            .put("encodeType", "mp3")
            .put("csrf_token", csrfToken())
        val json = postWeapi("/weapi/song/enhance/player/url/v1", payload)
        val item = json.optJSONArray("data")?.optJSONObject(0) ?: return null
        val url = item.optString("url").takeIf { it.isNotBlank() } ?: return null
        // 接口会附带 ?vuutv=&authSecret=&cdntag= 这串鉴权参数，但 CDN 校验它必然失败并返回 403
        // （X-AUTH-MSG: auth failed - origin failed）；只保留 域名+路径 就能正常下载整首歌。
        return url.substringBefore('?')
    }

    private fun csrfToken(): String =
        Regex("__csrf=([^;]+)").find(NeteaseCookieStore.cookie)
            ?.groupValues?.get(1).orEmpty()

    /** 普通表单 POST（云搜索等接口不需要 weapi 加密）。 */
    private fun postForm(path: String, body: String): JSONObject {
        val connection = (URL("https://music.163.com$path").openConnection() as HttpURLConnection).apply {
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            requestMethod = "POST"
            doOutput = true
            MUSIC_HEADERS.forEach { (key, value) -> setRequestProperty(key, value) }
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            if (NeteaseCookieStore.hasCookie) {
                setRequestProperty("Cookie", NeteaseCookieStore.cookie)
            }
        }
        try {
            connection.outputStream.use { it.write(body.toByteArray()) }
            val code = connection.responseCode
            if (code !in 200..299) throw IOException("请求网易云失败: HTTP $code")
            return JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
        } finally {
            connection.disconnect()
        }
    }

    private fun postWeapi(path: String, payload: JSONObject): JSONObject {
        val secret = (1..16).map { SECRET_CHARS.random() }.joinToString("")
        val firstPass = aesEncrypt(payload.toString().toByteArray(), KEY1).toByteArray()
        val encText = aesEncrypt(firstPass, secret.toByteArray())
        val body = "params=${URLEncoder.encode(encText, "UTF-8")}&encSecKey=${rsaEncrypt(secret)}"

        val connection = (URL("https://music.163.com$path").openConnection() as HttpURLConnection).apply {
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            requestMethod = "POST"
            doOutput = true
            MUSIC_HEADERS.forEach { (key, value) -> setRequestProperty(key, value) }
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            if (NeteaseCookieStore.hasCookie) {
                setRequestProperty("Cookie", NeteaseCookieStore.cookie)
            }
        }
        try {
            connection.outputStream.use { it.write(body.toByteArray()) }
            val code = connection.responseCode
            if (code !in 200..299) throw IOException("请求网易云失败: HTTP $code")
            return JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
        } finally {
            connection.disconnect()
        }
    }

    /** 网易云网页版的固定 AES 参数：先用自己的 key 加密一次，再用随机 secret 加密一次。 */
    private fun aesEncrypt(text: ByteArray, key: ByteArray): String {
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(AES_IV))
        return Base64.encodeToString(cipher.doFinal(text), Base64.NO_WRAP)
    }

    /** 把随机 secret 倒序后用 RSA 公钥加密，凑成 256 位十六进制字符串。 */
    private fun rsaEncrypt(secret: String): String {
        val reversed = secret.reversed().toByteArray()
        val encrypted = BigInteger(1, reversed).modPow(RSA_EXPONENT, RSA_MODULUS)
        return encrypted.toString(16).padStart(256, '0')
    }

    /** 用当前 Cookie 查账号昵称；返回 null 说明 Cookie 无效或已过期。 */
    fun fetchNickname(): String? {
        if (!NeteaseCookieStore.hasCookie) return null
        val json = getJson("https://music.163.com/api/nuser/account/get")
        return json.optJSONObject("profile")?.optString("nickname")?.takeIf { it.isNotBlank() }
    }

    private fun getJson(url: String): JSONObject {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            requestMethod = "GET"
            MUSIC_HEADERS.forEach { (key, value) -> setRequestProperty(key, value) }
            // 登录态：让网易云按自己账号的会员权益返回地址
            if (NeteaseCookieStore.hasCookie) {
                setRequestProperty("Cookie", NeteaseCookieStore.cookie)
            }
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299) {
                throw IOException("请求网易云失败: HTTP $code")
            }
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            return JSONObject(body)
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
        const val TIMEOUT_MS = 8_000
        const val CACHE_TTL_MS = 10 * 60 * 1000L

        val MUSIC_HEADERS = mapOf(
            "User-Agent" to "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36",
            "Referer" to "https://music.163.com",
        )

        val AES_IV = "0102030405060708".toByteArray()
        val KEY1 = "0CoJUm6Qyw8W8jud".toByteArray()
        val RSA_EXPONENT: BigInteger = BigInteger.valueOf(65537)
        val RSA_MODULUS: BigInteger = BigInteger(
            "00e0b509f6259df8642dbc35662901477df22677ec152b5ff68ace615bb7b725" +
                "152b3ab17a876aea8a5aa76d2e417629ec4ee341f56135fccf695280104e0312" +
                "ecbda92557c93870114af6c9d05c4f7f0c3685b7a46bee255932575cce10b424" +
                "d813cfe4875d3e82047b97ddef52741d546b8e289dc6935b3ece0462db0a22b8e7",
            16,
        )
        const val SECRET_CHARS =
            "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"
    }
}
