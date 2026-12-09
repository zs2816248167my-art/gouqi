package com.example.shoppinghub.ui.components

import android.os.SystemClock
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.core.view.WindowInsetsCompat
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.shoppinghub.ui.theme.ShoppingHubTheme
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt

@RunWith(AndroidJUnit4::class)
class BrandSplashAndMotionUiInstrumentedTest {

    @Test
    fun brandSplashOverlayRendersAndCompletesAutomatically() {
        val finished = AtomicBoolean(false)
        val callbackCount = AtomicInteger(0)

        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    ShoppingHubTheme(darkTheme = true) {
                        BrandSplashOverlay(
                            onFinished = {
                                finished.set(true)
                                callbackCount.incrementAndGet()
                            },
                        )
                    }
                }
            }
            val deadline = SystemClock.uptimeMillis() + 5_000L
            while (!finished.get() && SystemClock.uptimeMillis() < deadline) {
                SystemClock.sleep(50L)
            }
            assertTrue("开机动画应在超时前自然完成并触发 onFinished", finished.get())
            assertTrue("onFinished 回调应只触发一次", callbackCount.get() == 1)
        }
    }

    @Test
    fun brandSplashOverlaySkipImmediatelyNotifiesFinished() {
        val finished = AtomicBoolean(false)
        val callbackCount = AtomicInteger(0)
        var visible by mutableStateOf(true)

        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            lateinit var tapPoint: Pair<Float, Float>
            scenario.onActivity { activity ->
                activity.setContent {
                    ShoppingHubTheme(darkTheme = true) {
                        if (visible) {
                            BrandSplashOverlay(
                                onFinished = {
                                    finished.set(true)
                                    callbackCount.incrementAndGet()
                                    visible = false
                                },
                            )
                        }
                    }
                }
                val decorView = activity.window.decorView
                val density = activity.resources.displayMetrics.density
                val location = IntArray(2)
                decorView.getLocationOnScreen(location)
                val statusBarInset = decorView.rootWindowInsets?.let {
                    WindowInsetsCompat.toWindowInsetsCompat(it)
                        .getInsets(WindowInsetsCompat.Type.statusBars()).top
                } ?: (24f * density).roundToInt()
                tapPoint = Pair(
                    location[0] + decorView.width - 40f * density,
                    location[1] + statusBarInset + 27f * density,
                )
            }
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            tapAt(tapPoint.first, tapPoint.second)

            val deadline = SystemClock.uptimeMillis() + 3_000L
            while (!finished.get() && SystemClock.uptimeMillis() < deadline) {
                SystemClock.sleep(40L)
            }
            assertTrue("点击右上角“跳过”后应在 3 秒内触发 onFinished", finished.get())
            assertTrue("跳过回调应只触发一次", callbackCount.get() == 1)
            assertFalse("完成回调应移除开机动画", visible)
        }
    }

    @Test
    fun rollingCounterAndCurrencyExposeContinuousSemanticsAfterUpdates() {
        var amountFen by mutableLongStateOf(12345L)
        var count by mutableIntStateOf(7)

        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    ShoppingHubTheme(darkTheme = true) {
                        Column(Modifier.padding(24.dp)) {
                            AnimatedSplitCurrencyText(amountFen = amountFen)
                            AnimatedCountText(count = count, suffix = " 笔")
                        }
                    }
                }
            }
            assertVisible("123.45")
            assertVisible("7 笔")

            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                amountFen = 248905L
                count = 15
            }
            assertVisible("2,489.05")
            assertVisible("15 笔")
        }
    }

    private fun tapAt(x: Float, y: Float) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val downTime = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, x, y, 0)
        val up = MotionEvent.obtain(downTime, downTime + 80L, MotionEvent.ACTION_UP, x, y, 0)
        try {
            instrumentation.sendPointerSync(down)
            instrumentation.sendPointerSync(up)
        } finally {
            down.recycle()
            up.recycle()
        }
    }

    private fun assertVisible(text: String) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val deadline = SystemClock.uptimeMillis() + 6_000L
        while (SystemClock.uptimeMillis() < deadline) {
            instrumentation.waitForIdleSync()
            if (findNode(text) != null) return
            SystemClock.sleep(60L)
        }
        assertTrue("界面应显示「$text」", false)
    }

    private fun findNode(target: String): AccessibilityNodeInfo? {
        val root = InstrumentationRegistry.getInstrumentation().uiAutomation.rootInActiveWindow
            ?: return null
        fun search(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            if (node.isVisibleToUser) {
                val text = listOfNotNull(node.text?.toString(), node.contentDescription?.toString())
                    .joinToString(" ")
                if (text.contains(target)) return node
            }
            for (index in 0 until node.childCount) {
                val child = node.getChild(index) ?: continue
                val match = search(child)
                if (match != null) return match
            }
            return null
        }
        return search(root)
    }
}
