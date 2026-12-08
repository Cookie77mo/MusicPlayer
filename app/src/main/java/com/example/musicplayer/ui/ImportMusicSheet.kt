package com.example.musicplayer.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.InputStream

/**
 * 导入编辑弹窗：自定义歌名（必填）、歌手（可不填）、封面（可不填）。
 * 选了视频会提示「将提取视频里的音频」。
 */
@Composable
internal fun ImportEditDialog(
    draft: ImportDraft,
    onConfirm: (title: String, artist: String, coverUri: Uri?) -> Unit,
    onDismiss: () -> Unit,
) {
    var title by remember { mutableStateOf(draft.suggestedTitle) }
    var artist by remember { mutableStateOf("") }
    var coverUri by remember { mutableStateOf<Uri?>(null) }

    val coverPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        if (it != null) coverUri = it
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (draft.isVideo) "从视频导入音频" else "导入音频") },
        text = {
            Column {
                if (draft.isVideo) {
                    Text(
                        text = "会从这个视频里提取音轨，保存成音频文件。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                }
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("名字") },
                    singleLine = true,
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = artist,
                    onValueChange = { artist = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("歌手（可不填）") },
                    singleLine = true,
                )
                Spacer(modifier = Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CoverPreview(uri = coverUri)
                    Spacer(modifier = Modifier.size(12.dp))
                    TextButton(onClick = { coverPicker.launch(arrayOf("image/*")) }) {
                        Text(if (coverUri == null) "选择封面（可不填）" else "更换封面")
                    }
                    if (coverUri != null) {
                        TextButton(onClick = { coverUri = null }) { Text("清除") }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(title.trim(), artist.trim(), coverUri) },
                enabled = title.isNotBlank(),
            ) { Text("导入") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

/** 导入处理中 / 完成后的结果弹窗。处理中不让关闭，避免打断拷贝。 */
@Composable
internal fun ImportResultDialog(
    processing: Boolean,
    result: String?,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = { if (!processing) onDismiss() },
        title = { Text(if (processing) "正在导入" else "导入结果") },
        text = {
            if (processing) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp))
                    Spacer(modifier = Modifier.size(12.dp))
                    Text("正在处理文件…")
                }
            } else {
                Text(result.orEmpty())
            }
        },
        confirmButton = {
            if (!processing) TextButton(onClick = onDismiss) { Text("完成") }
        },
    )
}

/** 编辑弹窗里的封面缩略预览，没选时显示占位方块。 */
@Composable
private fun CoverPreview(uri: Uri?) {
    val context = LocalContext.current
    val bitmap by produceState<Bitmap?>(null, uri) {
        value = uri?.let { u ->
            withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(u)?.use { decodeCover(it) }
                }.getOrNull()
            }
        }
    }
    Box(
        modifier = Modifier
            .size(72.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap!!.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(72.dp),
            )
        } else {
            Text(
                text = "封面",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun decodeCover(stream: InputStream): Bitmap? {
    val bytes = stream.readBytes()
    if (bytes.isEmpty()) return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= 300 || bounds.outHeight / (sample * 2) >= 300) {
        sample *= 2
    }
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
}
