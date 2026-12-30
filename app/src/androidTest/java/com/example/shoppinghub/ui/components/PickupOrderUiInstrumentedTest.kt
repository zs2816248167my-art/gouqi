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
    fun duoShangPinShuLiangYuDiZhiYinSi() {
        val dingDan = fixtureOrder(null).copy(
            status = OrderStatus.TO_SHIP, shipment = null,
            shippingAddress = "浙江省 杭州市 西湖区 文三路100号（张* 138****0000）",
            items = listOf(OrderItem("无线蓝牙耳机", "珍珠白", 2), OrderItem("充电线", "一米", 3)),
        )
        showOrder(dingDan) {
            assertVisible("2 种 · 共 5 件")
            assertVisible("浙江省杭州市西湖区")
            assertFalse(visibleNodes().any { "文三路" in it.text || "138" in it.text || "张*" in it.text })
            saveScreenshot("order-summary.png")
        }
        showOrder(dingDan, showDetails = true) {
            assertVisible("文三路100号")
            assertVisible("充电线")
            assertVisible("×3")
            SystemClock.sleep(400)
            saveScreenshot("order-details.png")
        }
    }

    @Test
    fun tuPianShiBaiChongShiYuFangDa() {
        val yiQi = InstrumentationRegistry.getInstrumentation()
        val wenJian = File(yiQi.targetContext.cacheDir, "shangpin-" + System.nanoTime() + ".png")
        val dingDan = fixtureOrder(null).copy(
            status = OrderStatus.TO_SHIP, shipment = null,
            items = listOf(OrderItem("无线蓝牙耳机", "白色", 2, android.net.Uri.fromFile(wenJian).toString())),
        )
        fun dianJi(mingCheng: String) {
            assertVisible(mingCheng)
            fun chaZhao(jieDian: AccessibilityNodeInfo): Boolean {
                if (jieDian.isVisibleToUser && jieDian.contentDescription?.toString() == mingCheng) {
                    var fu: AccessibilityNodeInfo? = jieDian
                    while (fu != null) {
                        if (fu.isClickable) return fu.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                        fu = fu.parent
                    }
                }
                return (0 until jieDian.childCount).any { jieDian.getChild(it)?.let(::chaZhao) == true }
            }
            repeat(80) {
                if (yiQi.uiAutomation.rootInActiveWindow?.let(::chaZhao) == true) return
                SystemClock.sleep(80)
            }
            error("找不到可点击的 $mingCheng")
        }
        try {
            showOrder(dingDan, showDetails = true) {
                assertVisible("重新加载商品图")
                val tu = android.graphics.Bitmap.createBitmap(800, 600, android.graphics.Bitmap.Config.ARGB_8888)
                tu.eraseColor(0xFF2976DA.toInt())
                wenJian.outputStream().use { assertTrue(tu.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)) }
                tu.recycle()
                dianJi("重新加载商品图")
                dianJi("无线蓝牙耳机")
                assertVisible("商品大图")
                SystemClock.sleep(500)
                saveScreenshot("order-preview.png")
                dianJi("关闭预览")
                assertVisible("商品明细")
                assertFalse(visibleNodes().any { "重新加载商品图" in it.text })
            }
        } finally {
            wenJian.delete()
        }
    }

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
