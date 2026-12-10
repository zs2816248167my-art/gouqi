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
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.*

data class ScreenshotOcrPayload(
    val lines: List<OcrTextLine>,
    val imageWidth: Int,
    val imageHeight: Int,
    val croppedThumbUri: String?,
)

/** 端侧离线中文 OCR 截图导入器：采样解码 + ML Kit 中文识别 + 标题坐标缩略图裁剪。 */
object ScreenshotOcrImporter {
    private const val MAX_OCR_SIDE_PX = 2048

    suspend fun recognizeAndParse(
        context: Context,
        imageUri: Uri,
        selectedPlatform: ShoppingPlatform? = null,
    ): Pair<ScreenshotOcrPayload, ParsedScreenshotOrder> = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        val bitmap = decodeSampledBitmap(appContext, imageUri) ?: error("无法读取所选截图，请更换图片重试")
        try {
            val ocrLines = runChineseOcr(bitmap).textBlocks.flatMap { block ->
                block.lines.map { line ->
                    val bounds = line.boundingBox?.let {
                        ScreenBounds(it.left.coerceAtLeast(0), it.top.coerceAtLeast(0), it.right.coerceAtMost(bitmap.width), it.bottom.coerceAtMost(bitmap.height))
                    }
                    OcrTextLine(text = line.text, bounds = bounds)
                }
            }
            val parsed = ScreenshotOrderParser.parse(ocrLines, selectedPlatform, bitmap.width, bitmap.height)
            val thumbUri = parsed.productImageCropRect?.let { cropAndSaveThumbnail(appContext, bitmap, it) }
            ScreenshotOcrPayload(ocrLines, bitmap.width, bitmap.height, thumbUri) to parsed
        } finally {
            bitmap.recycle()
        }
    }

    private suspend fun runChineseOcr(bitmap: Bitmap): Text = suspendCancellableCoroutine { cont ->
        val recognizer = TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
        recognizer.process(InputImage.fromBitmap(bitmap, 0))
            .addOnSuccessListener { result -> runCatching { recognizer.close() }; if (cont.isActive) cont.resume(result) }
            .addOnFailureListener { error -> runCatching { recognizer.close() }; if (cont.isActive) cont.resumeWithException(error) }
    }

    private fun decodeSampledBitmap(context: Context, uri: Uri): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
        if (maxDim <= 0) return@runCatching null
        var sample = 1
        while (maxDim / sample > MAX_OCR_SIDE_PX) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
    }.getOrNull()

    private fun cropAndSaveThumbnail(context: Context, bitmap: Bitmap, rect: ScreenBounds): String? = runCatching {
        val left = rect.left.coerceIn(0, (bitmap.width - 1).coerceAtLeast(0))
        val top = rect.top.coerceIn(0, (bitmap.height - 1).coerceAtLeast(0))
        val width = rect.width.coerceAtMost(bitmap.width - left)
        val height = rect.height.coerceAtMost(bitmap.height - top)
        if (width < 48 || height < 48) return@runCatching null
        val target = File(File(context.filesDir, "captured_thumbs").apply { mkdirs() }, "shot_${UUID.randomUUID()}.jpg")
        val cropped = Bitmap.createBitmap(bitmap, left, top, width, height)
        try {
            FileOutputStream(target).use { cropped.compress(Bitmap.CompressFormat.JPEG, 88, it) }
        } finally {
            cropped.recycle()
        }
        Uri.fromFile(target).toString()
    }.getOrNull()
}
