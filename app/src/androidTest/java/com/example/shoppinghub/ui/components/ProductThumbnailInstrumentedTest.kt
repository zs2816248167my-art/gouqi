package com.example.shoppinghub.ui.components

import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.SystemClock
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.shoppinghub.data.model.ShoppingPlatform
import com.example.shoppinghub.ui.theme.ShoppingHubTheme
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import kotlin.math.roundToInt

@RunWith(AndroidJUnit4::class)
class ProductThumbnailInstrumentedTest {
    @Test
    fun taobaoDisplaysCachedProductImageInsteadOfCategoryIcon() {
        assertCachedThumbnailIsRendered(ShoppingPlatform.TAOBAO, 0xFF00CC66.toInt())
    }

    @Test
    fun tmallDisplaysCachedProductImageInsteadOfCategoryIcon() {
        assertCachedThumbnailIsRendered(ShoppingPlatform.TMALL, 0xFF3366EE.toInt())
    }

    private fun assertCachedThumbnailIsRendered(platform: ShoppingPlatform, bitmapColor: Int) {
        val targetContext = InstrumentationRegistry.getInstrumentation().targetContext
        val fixtureId = UUID.randomUUID().toString()
        val fixtureRoot = File(targetContext.cacheDir, "thumbnail-compose-$fixtureId")
        val context = CacheContext(targetContext, fixtureRoot)
        val thumbnailDirectory = File(context.cacheDir, "product_thumbs")
        // 唯一回环地址避免命中旧内存缓存；缓存读取意外失败时也不会访问外网。
        val imageUrl = "https://127.0.0.1:1/product-thumbnail-$fixtureId.png"
        val cacheKey = MessageDigest.getInstance("SHA-256")
            .digest(imageUrl.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        val cacheFile = File(thumbnailDirectory, cacheKey)
        val expectedColor = Color(bitmapColor)

        try {
            assertTrue("无法创建隔离的缩略图缓存目录", thumbnailDirectory.mkdirs())
            val bitmap = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
            try {
                bitmap.eraseColor(bitmapColor)
                cacheFile.outputStream().use { output ->
                    assertTrue("测试 PNG 生成失败", bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
                }
            } finally {
                bitmap.recycle()
            }
            assertTrue("测试缓存大小必须满足生产加载器要求", cacheFile.length() in 32..2_000_000)

            val target = AtomicReference<ScreenshotTarget?>()
            ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    activity.setContent {
                        val composeView = LocalView.current
                        CompositionLocalProvider(LocalContext provides context) {
                            ShoppingHubTheme(darkTheme = false) {
                                // 将取样区域移离系统栏，避免状态栏时钟覆盖商品图像素。
                                Box(modifier = Modifier.padding(64.dp)) {
                                    ProductThumbnail(
                                        imageUrl = imageUrl,
                                        title = "测试商品键盘",
                                        platform = platform,
                                        modifier = Modifier.onGloballyPositioned { coordinates ->
                                            val position = coordinates.positionInRoot()
                                            val left = position.x.roundToInt()
                                            val top = position.y.roundToInt()
                                            target.set(
                                                ScreenshotTarget(
                                                    view = composeView,
                                                    localBounds = Rect(
                                                        left,
                                                        top,
                                                        left + coordinates.size.width,
                                                        top + coordinates.size.height,
                                                    ),
                                                ),
                                            )
                                        },
                                        size = 96.dp,
                                    )
                                }
                            }
                        }
                    }
                }
                val instrumentation = InstrumentationRegistry.getInstrumentation()
                val deadline = SystemClock.uptimeMillis() + 7_000
                var colors = emptyList<Color>()
                // 使用系统空闲等待与真实屏幕截图，避开 Espresso 在 API 37 上的输入服务反射。
                while (SystemClock.uptimeMillis() < deadline) {
                    instrumentation.waitForIdleSync()
                    var screenBounds: Rect? = null
                    instrumentation.runOnMainSync {
                        target.get()?.takeIf { it.view.isAttachedToWindow && it.view.isShown }?.let { current ->
                            val location = IntArray(2)
                            current.view.getLocationOnScreen(location)
                            screenBounds = Rect(current.localBounds).apply { offset(location[0], location[1]) }
                        }
                    }
                    val screenshot = instrumentation.uiAutomation.takeScreenshot()
                    try {
                        val bounds = screenBounds
                        if (screenshot != null && bounds != null && bounds.width() > 0 && bounds.height() > 0 &&
                            bounds.left >= 0 && bounds.top >= 0 && bounds.right <= screenshot.width && bounds.bottom <= screenshot.height
                        ) {
                            colors = sampleInteriorColors(screenshot, bounds)
                            if (colors.all { matches(it, expectedColor) }) break
                        }
                    } finally {
                        screenshot?.recycle()
                    }
                    // 在仪器线程分段等待，给异步解码、Compose 重绘及 260 毫秒淡入留出时间。
                    SystemClock.sleep(60)
                }
                assertTrue("${platform.label}缩略图没有完成布局或无法读取屏幕截图", colors.size == 9)
                colors.forEachIndexed { index, actual ->
                    assertTrue(
                        "${platform.label}缩略图第 $index 个像素应显示商品图片，期望 $expectedColor，实际 $actual",
                        matches(actual, expectedColor),
                    )
                }
            }
        } finally {
            cacheFile.delete()
            thumbnailDirectory.delete()
            fixtureRoot.delete()
        }
    }

    private fun sampleInteriorColors(image: Bitmap, bounds: Rect): List<Color> {
        return buildList {
            for (yQuarter in 1..3) {
                for (xQuarter in 1..3) {
                    add(
                        Color(
                            image.getPixel(
                                bounds.left + bounds.width() * xQuarter / 4,
                                bounds.top + bounds.height() * yQuarter / 4,
                            ),
                        ),
                    )
                }
            }
        }
    }

    private fun matches(actual: Color, expected: Color): Boolean =
        abs(actual.red - expected.red) < 0.02f &&
            abs(actual.green - expected.green) < 0.02f &&
            abs(actual.blue - expected.blue) < 0.02f &&
            abs(actual.alpha - expected.alpha) < 0.02f

    private class CacheContext(base: Context, private val cacheRoot: File) : ContextWrapper(base) {
        override fun getApplicationContext(): Context = this
        override fun getCacheDir(): File = cacheRoot
    }

    private data class ScreenshotTarget(val view: View, val localBounds: Rect)
}
