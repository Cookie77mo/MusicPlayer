package com.example.musicplayer.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 全屏播放页：点底部播放条从下往上滑出。
 * 进度、队列和随机状态全部读 [PlayerUiState]，控制指令转回 ViewModel。
 */
@Composable
fun PlayerScreen(
    state: PlayerUiState,
    onClose: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onCyclePlayMode: () -> Unit,
    onSeek: (Long) -> Unit,
    onShowQueue: () -> Unit,
) {
    BackHandler(onBack = onClose)

    val artwork = rememberArtwork(state.currentTrack)

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.systemBars)
                .padding(horizontal = 24.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onClose) {
                    GlyphIcon(
                        glyph = Glyph.Down,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        iconSize = 24.dp,
                    )
                }
                Text(
                    text = "正在播放",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f),
                )
                Spacer(modifier = Modifier.size(48.dp))
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                VinylDisc(
                    isPlaying = state.isPlaying,
                    artwork = artwork,
                    label = vinylLabel(state),
                    modifier = Modifier
                        .fillMaxWidth(0.82f)
                        .widthIn(max = 340.dp)
                        .aspectRatio(1f),
                )
            }

            Text(
                text = state.currentTrack?.title ?: state.currentTitle.orEmpty(),
                style = MaterialTheme.typography.headlineSmall,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                text = subtitle(state),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp),
            )

            Spacer(modifier = Modifier.height(20.dp))
            PlayerProgress(
                positionMs = state.positionMs,
                durationMs = state.durationMs,
                onSeek = onSeek,
            )
            Spacer(modifier = Modifier.height(8.dp))
            PlayerControls(
                playMode = state.playMode,
                isPlaying = state.isPlaying,
                onCyclePlayMode = onCyclePlayMode,
                onPrevious = onPrevious,
                onTogglePlayPause = onTogglePlayPause,
                onNext = onNext,
                onShowQueue = onShowQueue,
            )
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

private fun vinylLabel(state: PlayerUiState): String {
    val track = state.currentTrack
    val album = track?.album?.takeIf { it.isNotBlank() }
    return (album ?: track?.title ?: state.currentTitle).orEmpty().take(1)
}

private fun subtitle(state: PlayerUiState): String {
    val track = state.currentTrack
    val artist = track?.artist ?: state.currentArtist.orEmpty()
    val album = track?.album.orEmpty()
    return if (album.isBlank() || album == "未知专辑") artist else "$artist · $album"
}

/** 黑胶唱片：播放时匀速旋转，暂停时停在当前角度，继续播放从停下的位置接着转。 */
@Composable
private fun VinylDisc(
    isPlaying: Boolean,
    artwork: ImageBitmap?,
    label: String,
    modifier: Modifier = Modifier,
) {
    val rotation = remember { Animatable(0f) }
    LaunchedEffect(isPlaying) {
        while (isPlaying) {
            rotation.animateTo(
                targetValue = rotation.value + 360f,
                animationSpec = tween(durationMillis = 12_000, easing = LinearEasing),
            )
        }
    }

    val labelColor = MaterialTheme.colorScheme.primaryContainer

    Box(
        modifier = modifier
            .shadow(18.dp, CircleShape)
            .graphicsLayer { rotationZ = rotation.value }
            .clip(CircleShape),
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val radius = size.minDimension / 2f
            // 黑胶本体从中心到边缘有一点点反光，纯黑在深色主题下会看不见
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0xFF2E2E33), Color(0xFF0C0C0E)),
                    center = center,
                    radius = radius,
                ),
                radius = radius,
            )
            // 唱片纹路
            var groove = radius * 0.42f
            while (groove < radius * 0.97f) {
                drawCircle(
                    color = Color.White.copy(alpha = 0.05f),
                    radius = groove,
                    style = Stroke(width = 1.dp.toPx()),
                )
                groove += radius * 0.05f
            }
            // 一道跟着唱片转的高光，否则纯圆盘转起来看不出来
            drawArc(
                color = Color.White.copy(alpha = 0.10f),
                startAngle = 200f,
                sweepAngle = 46f,
                useCenter = false,
                topLeft = Offset(center.x - radius * 0.80f, center.y - radius * 0.80f),
                size = Size(radius * 1.60f, radius * 1.60f),
                style = Stroke(width = radius * 0.028f, cap = StrokeCap.Round),
            )
            // 没有封面时画纯色标签；有封面时这个位置直接放封面
            if (artwork == null) {
                drawCircle(color = labelColor, radius = radius * 0.34f)
                drawCircle(
                    color = labelColor.copy(alpha = 0.55f),
                    radius = radius * 0.30f,
                    style = Stroke(width = radius * 0.01f),
                )
            }
        }
        if (artwork != null) {
            Image(
                bitmap = artwork,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize(0.68f)
                    .align(Alignment.Center)
                    .clip(CircleShape),
            )
        } else {
            Text(
                text = label,
                style = MaterialTheme.typography.displaySmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier
                    .align(Alignment.Center)
                    .offset(y = (-26).dp),
            )
        }
        // 轴孔画在最上层，有封面时也能看到中间的黑点
        Box(
            modifier = Modifier
                .fillMaxSize(0.08f)
                .align(Alignment.Center)
                .background(Color(0xFF0C0C0E), CircleShape),
        )
    }
}

/** 进度条：拖动时只跟手，松手才真正 seek，避免播放位置和手指打架。 */
@Composable
private fun PlayerProgress(
    positionMs: Long,
    durationMs: Long,
    onSeek: (Long) -> Unit,
) {
    var dragging by remember { mutableStateOf(false) }
    var dragValue by remember { mutableFloatStateOf(0f) }
    val max = durationMs.coerceAtLeast(1L).toFloat()
    val shown = if (dragging) dragValue else positionMs.coerceIn(0L, max.toLong()).toFloat()

    Column(modifier = Modifier.fillMaxWidth()) {
        Slider(
            value = shown,
            onValueChange = {
                dragging = true
                dragValue = it
            },
            onValueChangeFinished = {
                onSeek(dragValue.toLong())
                dragging = false
            },
            valueRange = 0f..max,
            enabled = durationMs > 0L,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = formatDuration(if (dragging) dragValue.toLong() else positionMs),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = formatDuration(durationMs),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** 从左到右：播放模式（顺序/随机/单曲循环）、上一首、播放/暂停、下一首、播放列表。 */
@Composable
private fun PlayerControls(
    playMode: Int,
    isPlaying: Boolean,
    onCyclePlayMode: () -> Unit,
    onPrevious: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onNext: () -> Unit,
    onShowQueue: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onCyclePlayMode) {
            GlyphIcon(
                glyph = playModeGlyph(playMode),
                tint = if (playMode == PLAY_MODE_SEQUENTIAL) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.primary
                },
                iconSize = 24.dp,
            )
        }
        IconButton(onClick = onPrevious) {
            GlyphIcon(Glyph.Previous, MaterialTheme.colorScheme.onSurface, 34.dp)
        }
        FilledIconButton(
            onClick = onTogglePlayPause,
            modifier = Modifier.size(68.dp),
        ) {
            GlyphIcon(
                glyph = if (isPlaying) Glyph.Pause else Glyph.Play,
                tint = MaterialTheme.colorScheme.onPrimary,
                iconSize = 30.dp,
            )
        }
        IconButton(onClick = onNext) {
            GlyphIcon(Glyph.Next, MaterialTheme.colorScheme.onSurface, 34.dp)
        }
        IconButton(onClick = onShowQueue) {
            GlyphIcon(Glyph.Queue, MaterialTheme.colorScheme.onSurfaceVariant, 24.dp)
        }
    }
}

/**
 * 播放页用的小图标。
 * 没有引入 material-icons-extended，这里直接用 Canvas 画，
 * 免得为一个图标库多拉一份依赖。
 */
internal enum class Glyph { Play, Pause, Previous, Next, Shuffle, Queue, Down, Repeat, RepeatOne }

/** 播放模式对应的图标。 */
internal fun playModeGlyph(playMode: Int): Glyph = when (playMode) {
    PLAY_MODE_SHUFFLE -> Glyph.Shuffle
    PLAY_MODE_REPEAT_ONE -> Glyph.RepeatOne
    else -> Glyph.Repeat
}

@Composable
internal fun GlyphIcon(glyph: Glyph, tint: Color, iconSize: Dp) {
    Canvas(modifier = Modifier.size(iconSize)) {
        val w = size.width
        val h = size.height
        val bar = w * 0.11f
        val line = w * 0.09f
        val round = CornerRadius(bar * 0.45f)

        when (glyph) {
            Glyph.Play -> {
                val path = Path().apply {
                    moveTo(w * 0.28f, h * 0.16f)
                    lineTo(w * 0.84f, h * 0.5f)
                    lineTo(w * 0.28f, h * 0.84f)
                    close()
                }
                drawPath(path, tint)
            }

            Glyph.Pause -> {
                drawRoundRect(tint, Offset(w * 0.30f, h * 0.18f), Size(bar, h * 0.64f), round)
                drawRoundRect(tint, Offset(w * 0.58f, h * 0.18f), Size(bar, h * 0.64f), round)
            }

            Glyph.Previous -> {
                drawRoundRect(tint, Offset(w * 0.22f, h * 0.20f), Size(bar, h * 0.60f), round)
                val path = Path().apply {
                    moveTo(w * 0.82f, h * 0.18f)
                    lineTo(w * 0.36f, h * 0.50f)
                    lineTo(w * 0.82f, h * 0.82f)
                    close()
                }
                drawPath(path, tint)
            }

            Glyph.Next -> {
                drawRoundRect(tint, Offset(w * 0.78f - bar, h * 0.20f), Size(bar, h * 0.60f), round)
                val path = Path().apply {
                    moveTo(w * 0.18f, h * 0.18f)
                    lineTo(w * 0.64f, h * 0.50f)
                    lineTo(w * 0.18f, h * 0.82f)
                    close()
                }
                drawPath(path, tint)
            }

            Glyph.Shuffle -> {
                // 两条从左侧出发、交叉后指向右侧的箭头
                drawLine(tint, Offset(w * 0.16f, h * 0.28f), Offset(w * 0.46f, h * 0.28f), line, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.46f, h * 0.28f), Offset(w * 0.78f, h * 0.70f), line, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.78f, h * 0.70f), Offset(w * 0.64f, h * 0.68f), line, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.78f, h * 0.70f), Offset(w * 0.75f, h * 0.55f), line, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.16f, h * 0.72f), Offset(w * 0.46f, h * 0.72f), line, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.46f, h * 0.72f), Offset(w * 0.78f, h * 0.30f), line, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.78f, h * 0.30f), Offset(w * 0.75f, h * 0.45f), line, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.78f, h * 0.30f), Offset(w * 0.64f, h * 0.32f), line, StrokeCap.Round)
            }

            Glyph.Repeat, Glyph.RepeatOne -> {
                // 圆角回环 + 右上角箭头，表示列表循环；单曲循环再在中间画一个「1」
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.18f, h * 0.26f),
                    size = Size(w * 0.64f, h * 0.48f),
                    cornerRadius = CornerRadius(w * 0.20f),
                    style = Stroke(width = line, cap = StrokeCap.Round),
                )
                drawLine(tint, Offset(w * 0.58f, h * 0.17f), Offset(w * 0.78f, h * 0.26f), line, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.78f, h * 0.26f), Offset(w * 0.69f, h * 0.41f), line, StrokeCap.Round)
                if (glyph == Glyph.RepeatOne) {
                    drawLine(tint, Offset(w * 0.50f, h * 0.40f), Offset(w * 0.50f, h * 0.60f), line, StrokeCap.Round)
                    drawLine(tint, Offset(w * 0.43f, h * 0.46f), Offset(w * 0.50f, h * 0.40f), line, StrokeCap.Round)
                }
            }

            Glyph.Queue -> {
                drawLine(tint, Offset(w * 0.16f, h * 0.28f), Offset(w * 0.70f, h * 0.28f), line, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.16f, h * 0.50f), Offset(w * 0.58f, h * 0.50f), line, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.16f, h * 0.72f), Offset(w * 0.46f, h * 0.72f), line, StrokeCap.Round)
                val path = Path().apply {
                    moveTo(w * 0.62f, h * 0.58f)
                    lineTo(w * 0.86f, h * 0.70f)
                    lineTo(w * 0.62f, h * 0.82f)
                    close()
                }
                drawPath(path, tint)
            }

            Glyph.Down -> {
                drawLine(tint, Offset(w * 0.26f, h * 0.36f), Offset(w * 0.50f, h * 0.64f), line, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.50f, h * 0.64f), Offset(w * 0.74f, h * 0.36f), line, StrokeCap.Round)
            }
        }
    }
}
