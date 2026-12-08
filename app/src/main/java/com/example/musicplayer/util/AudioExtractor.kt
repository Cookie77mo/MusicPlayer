package com.example.musicplayer.util

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import java.io.File
import java.nio.ByteBuffer

/**
 * 从视频里把音轨抽出来，封装成一个独立的 m4a 音频文件。
 *
 * 用系统自带的 MediaExtractor + MediaMuxer：直接拷贝音轨的压缩数据（AAC），
 * 不重新编码，所以速度快、音质无损。手机拍的视频基本都是 AAC 音轨，都能处理。
 * 没有音轨、或音轨编码封装不进 MP4 容器时返回 false，由调用方提示用户。
 */
object AudioExtractor {

    /** @return 提取成功返回 true；没有音轨或封装失败返回 false。 */
    fun extractAudioTrack(context: Context, sourceUri: Uri, outFile: File): Boolean {
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        return try {
            extractor.setDataSource(context, sourceUri, null)

            val audioTrack = findAudioTrack(extractor) ?: return false
            extractor.selectTrack(audioTrack)
            val format = extractor.getTrackFormat(audioTrack)

            muxer = MediaMuxer(outFile.absolutePath, MPEG4)
            val muxerTrack = muxer.addTrack(format)
            muxer.start()

            val maxInputSize = format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 1024 * 1024)
            val buffer = ByteBuffer.allocate(maxInputSize)
            val info = MediaCodec.BufferInfo()

            while (true) {
                info.offset = 0
                info.size = extractor.readSampleData(buffer, 0)
                if (info.size < 0) break
                info.presentationTimeUs = extractor.sampleTime
                info.flags = extractor.sampleFlags
                muxer.writeSampleData(muxerTrack, buffer, info)
                extractor.advance()
            }
            true
        } catch (t: Throwable) {
            false
        } finally {
            runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
            extractor.release()
        }
    }

    private fun findAudioTrack(extractor: MediaExtractor): Int? {
        for (i in 0 until extractor.trackCount) {
            val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME)
            if (mime?.startsWith("audio/") == true) return i
        }
        return null
    }

    /**
     * MediaMuxer.OUTPUT_FORMAT_MPEG_4 的取值，历史上一直是 0 且不会变。
     * 直接写常量可以兼容老系统上只有 int 构造函数的情况。
     */
    private const val MPEG4 = 0
}
