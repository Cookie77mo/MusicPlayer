package com.example.musicplayer.playback

import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.example.musicplayer.model.Track
import com.example.musicplayer.source.ImportedMusicSource
import com.example.musicplayer.source.LocalMusicSource
import com.example.musicplayer.source.MusicSourceRegistry
import com.example.musicplayer.source.NeteaseCookieStore
import com.example.musicplayer.source.NeteaseMusicSource
import com.example.musicplayer.source.QqCookieStore
import com.example.musicplayer.source.QqMusicSource
import java.io.IOException

/**
 * 后台播放服务。
 * 播放器实例由系统级 MediaSession 托管，所以锁屏、通知栏、蓝牙耳机都能控制播放。
 *
 * 队列里的歌曲用的是虚拟地址 aggregator://<平台>/<平台内ID>，
 * ExoPlayer 真正开始加载前，通过 ResolvingDataSource 换成对应平台现取的临时地址。
 */
class PlaybackService : MediaSessionService() {

    private var mediaSession: MediaSession? = null

    override fun onCreate() {
        super.onCreate()

        // 注册音源，让播放服务能把 aggregator 地址解析成真实地址
        NeteaseCookieStore.init(this)
        QqCookieStore.init(this)
        MusicSourceRegistry.register(LocalMusicSource(this))
        MusicSourceRegistry.register(ImportedMusicSource(this))
        MusicSourceRegistry.register(NeteaseMusicSource())
        MusicSourceRegistry.register(QqMusicSource())

        val dataSourceFactory = ResolvingDataSource.Factory(
            DefaultDataSource.Factory(this),
        ) { dataSpec -> resolveDataSpec(dataSpec) }

        val player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .setUsage(C.USAGE_MEDIA)
                    .build(),
                true,
            )
            .setHandleAudioBecomingNoisy(true)
            .build()

        mediaSession = MediaSession.Builder(this, player).build()
    }

    /**
     * aggregator://<平台>/<平台内ID> -> 平台解析出的真实地址。
     * 非 aggregator 地址（比如以后直接给 http 链接）原样返回。
     */
    private fun resolveDataSpec(dataSpec: DataSpec): DataSpec {
        val uri = dataSpec.uri
        if (!Track.isAggregatorUri(uri)) return dataSpec

        val platform = uri.host ?: throw IOException("非法的音源地址: $uri")
        val platformId = uri.pathSegments.firstOrNull() ?: throw IOException("音源地址缺少歌曲 ID: $uri")

        val resolved = MusicSourceRegistry.resolve(platform, platformId)
        return dataSpec
            .withUri(resolved.uri)
            .withAdditionalHeaders(resolved.headers)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? {
        return mediaSession
    }

    override fun onDestroy() {
        mediaSession?.run {
            player.release()
            release()
        }
        mediaSession = null
        super.onDestroy()
    }
}
