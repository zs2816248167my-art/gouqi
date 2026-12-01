package com.example.shoppinghub.ui.components

import android.graphics.Rect
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.shoppinghub.data.model.Order
import com.example.shoppinghub.data.model.OrderItem
import com.example.shoppinghub.data.model.OrderStatus
import com.example.shoppinghub.data.model.Shipment
import com.example.shoppinghub.data.model.ShoppingPlatform
import com.example.shoppinghub.ui.theme.ShoppingHubTheme
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.Instant

@RunWith(AndroidJUnit4::class)
class PickupOrderUiInstrumentedTest {
    @Test
    fun collapsedOrderCardShowsPickupCodeAndAddress() {
        showOrder(fixtureOrder("12-3-4567")) {
            assertVisible("12-3-4567")
            assertVisible(stationAddress)
            saveScreenshot("pickup-card-with-code.png")
        }
    }

    @Test
    fun collapsedOrderCardShowsStationEvenWithoutPickupCode() {
        showOrder(fixtureOrder(null)) {
            assertVisible(stationAddress)
            assertVisible("暂未获取取件码")
            assertFalse(visibleNodes().any { it.text.contains("复制取件码") })
            saveScreenshot("pickup-card-without-code.png")
        }
    }

    @Test
    fun orderDetailsShowsPickupAddressInInitiallyVisibleAreaWithoutCode() {
        showOrder(fixtureOrder(null), showDetails = true) {
            assertVisible(stationAddress)
            assertVisible("暂未获取取件码")
            saveScreenshot("pickup-detail-without-code.png")
        }
    }

    private fun showOrder(order: Order, showDetails: Boolean = false, verify: () -> Unit) {
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    ShoppingHubTheme(darkTheme = false) {
                        if (showDetails) {
                            OrderDetailDialog(
                                order = order,
                                onDismiss = {},
                                onEdit = {},
                                onDelete = {},
                                onQuickStatusChange = {},
                                onRefreshTracking = {},
                                onCopied = {},
                            )
                        } else {
                            Box(Modifier.padding(horizontal = 16.dp, vertical = 48.dp)) {
                                OrderCard(order = order, onClick = {})
                            }
                        }
                    }
                }
            }
            verify()
        }
    }

    private fun assertVisible(text: String) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val deadline = SystemClock.uptimeMillis() + 8_000L
        var nodes = emptyList<VisibleNode>()
        while (SystemClock.uptimeMillis() < deadline) {
            instrumentation.waitForIdleSync()
            nodes = visibleNodes()
            if (nodes.any { it.text.contains(text) && !it.bounds.isEmpty }) return
            SystemClock.sleep(80L)
        }
        assertTrue("初始可见区域应显示「$text」，实际：$nodes", false)
    }

    private fun visibleNodes(): List<VisibleNode> {
        val root = InstrumentationRegistry.getInstrumentation().uiAutomation.rootInActiveWindow
            ?: return emptyList()
        return buildList {
            fun collect(node: AccessibilityNodeInfo) {
                if (node.isVisibleToUser) {
                    val text = listOfNotNull(node.text?.toString(), node.contentDescription?.toString())
                        .joinToString(" ")
                    if (text.isNotBlank()) {
                        val bounds = Rect()
                        node.getBoundsInScreen(bounds)
                        add(VisibleNode(text, bounds))
                    }
                }
                for (index in 0 until node.childCount) {
                    node.getChild(index)?.let(::collect)
                }
            }
            collect(root)
        }
    }

    private fun saveScreenshot(name: String) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val screenshot = requireNotNull(instrumentation.uiAutomation.takeScreenshot())
        try {
            val directory = File(instrumentation.targetContext.getExternalFilesDir(null), "verification")
            assertTrue(directory.isDirectory || directory.mkdirs())
            File(directory, name).outputStream().use {
                assertTrue(screenshot.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
            }
        } finally {
            screenshot.recycle()
        }
    }

    private fun fixtureOrder(code: String?) = Order(
        id = "ORDER-TAOBAO-UI202612010001",
        platform = ShoppingPlatform.TAOBAO,
        title = "无线蓝牙耳机",
        items = listOf(OrderItem("无线蓝牙耳机", variant = "白色")),
        totalAmountFen = 19900L,
        status = OrderStatus.PENDING_PICKUP,
        createdAt = Instant.parse("2026-12-01T01:00:00Z"),
        shipment = Shipment(
            company = "中通快递",
            trackingNo = "78123456789012",
            state = OrderStatus.PENDING_PICKUP.label,
            pickupCode = code,
            pickupStation = stationAddress,
        ),
    )

    private data class VisibleNode(val text: String, val bounds: Rect)

    private companion object {
        const val stationAddress = "西安市科技路100号菜鸟驿站"
    }
}
