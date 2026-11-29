package com.example.shoppinghub.data.importer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.example.shoppinghub.data.capture.ScreenBounds
import com.example.shoppinghub.data.model.ShoppingPlatform
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class ScreenshotOcrPayload(
    val lines: List<OcrTextLine>,
    val imageWidth: Int,
    val imageHeight: Int,
    val croppedThumbUri: String?,
)

/**
 * 端侧离线中文 OCR 截图导入器：
 * 1. 对相册截图做采样解码并调用 ML Kit 中文离线识别；
 * 2. 解析订单字段，并根据标题坐标自动裁剪保存商品缩略图到本地私有目录。
 */
object ScreenshotOcrImporter {
    private const val MAX_OCR_SIDE_PX = 2048

    suspend fun recognizeAndParse(
        context: Context,
        imageUri: Uri,
        selectedPlatform: ShoppingPlatform? = null,
    ): Pair<ScreenshotOcrPayload, ParsedScreenshotOrder> = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        val bitmap = decodeSampledBitmap(appContext, imageUri)
            ?: error("无法读取所选截图，请更换图片重试")

        try {
            val visionResult = runChineseOcr(bitmap)
            val ocrLines = visionResult.textBlocks.flatMap { block ->
                block.lines.map { line ->
                    val rect = line.boundingBox
                    val bounds = rect?.let {
                        ScreenBounds(
                            left = it.left.coerceAtLeast(0),
                            top = it.top.coerceAtLeast(0),
                            right = it.right.coerceAtMost(bitmap.width),
                            bottom = it.bottom.coerceAtMost(bitmap.height),
                        )
                    }
                    OcrTextLine(text = line.text, bounds = bounds)
                }
            }
            val parsed = ScreenshotOrderParser.parse(
                lines = ocrLines,
                selectedPlatform = selectedPlatform,
                imageWidth = bitmap.width,
                imageHeight = bitmap.height,
            )
            val thumbUri = parsed.productImageCropRect?.let { cropRect ->
                cropAndSaveThumbnail(appContext, bitmap, cropRect)
            }
            val payload = ScreenshotOcrPayload(
                lines = ocrLines,
                imageWidth = bitmap.width,
                imageHeight = bitmap.height,
                croppedThumbUri = thumbUri,
            )
            payload to parsed
        } finally {
            bitmap.recycle()
        }
    }

    private suspend fun runChineseOcr(bitmap: Bitmap): Text = suspendCancellableCoroutine { cont ->
        val recognizer = TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
        val image = InputImage.fromBitmap(bitmap, 0)
        recognizer.process(image)
            .addOnSuccessListener { result ->
                runCatching { recognizer.close() }
                if (cont.isActive) cont.resume(result)
            }
            .addOnFailureListener { error ->
                runCatching { recognizer.close() }
                if (cont.isActive) cont.resumeWithException(error)
            }
    }

    private fun decodeSampledBitmap(context: Context, uri: Uri): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, bounds)
        }
        val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
        if (maxDim <= 0) return@runCatching null
        var sampleSize = 1
        while (maxDim / sampleSize > MAX_OCR_SIDE_PX) {
            sampleSize *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, opts)
        }
    }.getOrNull()

    private fun cropAndSaveThumbnail(
        context: Context,
        bitmap: Bitmap,
        rect: ScreenBounds,
    ): String? = runCatching {
        val left = rect.left.coerceIn(0, (bitmap.width - 1).coerceAtLeast(0))
        val top = rect.top.coerceIn(0, (bitmap.height - 1).coerceAtLeast(0))
        val width = rect.width.coerceAtMost(bitmap.width - left)
        val height = rect.height.coerceAtMost(bitmap.height - top)
        if (width < 48 || height < 48) return@runCatching null

        val dir = File(context.filesDir, "captured_thumbs").apply { mkdirs() }
        val target = File(dir, "shot_${UUID.randomUUID()}.jpg")
        val cropped = Bitmap.createBitmap(bitmap, left, top, width, height)
        try {
            FileOutputStream(target).use { out ->
                cropped.compress(Bitmap.CompressFormat.JPEG, 88, out)
            }
        } finally {
            cropped.recycle()
        }
        Uri.fromFile(target).toString()
    }.getOrNull()
}
