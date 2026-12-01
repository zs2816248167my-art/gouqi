package com.example.shoppinghub

import android.content.Context
import android.content.ContextWrapper
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.shoppinghub.data.importer.OrderCsvImporter
import com.example.shoppinghub.data.integration.SyncMode
import com.example.shoppinghub.data.integration.PlatformSessionStore
import com.example.shoppinghub.data.model.Order
import com.example.shoppinghub.data.model.OrderItem
import com.example.shoppinghub.data.model.OrderStatus
import com.example.shoppinghub.data.model.Shipment
import com.example.shoppinghub.data.model.ShipmentEvent
import com.example.shoppinghub.data.model.ShoppingPlatform
import com.example.shoppinghub.data.repository.LocalOrderRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.File
import java.time.Instant
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class PlatformSnapshotWebViewInstrumentedTest {
    @Test
    fun fullPageNavigationKeepsEarlierPresenceAndRemovesOnlyMissingPlatformOrder() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val suffix = UUID.randomUUID().toString()
        val context = object : ContextWrapper(instrumentation.targetContext) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String, mode: Int) =
                super.getSharedPreferences("snapshot-$suffix-$name", mode)
        }
        val storage = File(context.cacheDir, "snapshot-$suffix.json")
        PlatformSessionStore.setOrderMaxAgeDays(context, 0)
        val repository = LocalOrderRepository(storageFile = storage, asyncPreload = false)
        val timestamp = Instant.parse("2026-11-30T08:00:00Z")
        fun order(number: String) = Order(
            id = "ORDER-TAOBAO-$number", platform = ShoppingPlatform.TAOBAO,
            title = "无线机械键盘${number.takeLast(1)}", items = listOf(OrderItem("无线机械键盘${number.takeLast(1)}", imageUrl = "https://img.alicdn.com/$number.jpg")),
            totalAmountFen = 3990, status = OrderStatus.DELIVERED, createdAt = timestamp,
            shippingAddress = "浙江省杭州市测试路1号",
            shipment = Shipment("中通快递", "7890123456${number.takeLast(2)}", "已签收", events = listOf(ShipmentEvent("本人签收", occurredAt = timestamp))),
        )
        repository.importCsv(OrderCsvImporter.export(listOf(order("SNAP0001"), order("SNAP0002"), order("SNAP0003"))), fromWebSync = true, syncAccountKey = "fixture-account")
        val finished = CountDownLatch(1)
        val statuses = java.util.concurrent.CopyOnWriteArrayList<String>()
        val requestedPages = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        lateinit var worker: PlatformAutoSyncWebView
        var workerCreated = false
        try {
            instrumentation.runOnMainSync {
                worker = PlatformAutoSyncWebView(
                    context, ShoppingPlatform.TAOBAO, repository,
                    onStatusChanged = { _, status -> statuses += status },
                    onSyncFinished = { _, _ -> finished.countDown() },
                    accountKeyProvider = { "fixture-account" },
                )
                workerCreated = true
                val original = worker.webViewClient
                worker.webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
                        val second = request.url.getQueryParameter("page") == "2"
                        if (request.isForMainFrame) requestedPages += if (second) "2" else "1"
                        val number = if (second) "SNAP0002" else "SNAP0001"
                        val next = if (second) "<button disabled>下一页</button>" else "<a href='?page=2'>下一页</a>"
                        val html = """
                            <html><body><div role="tab" aria-selected="true">全部订单</div>
                            <main class="js-order-container" data-order-id="$number">
                            <div>订单号：$number</div><div class="item-title">无线机械键盘${number.takeLast(1)}</div>
                            <div class="actual-fee">39.90</div><div class="status">已完成</div>
                            <div>下单时间：2026-11-30 16:00:00</div><div>收货地址：浙江省杭州市测试路1号</div>
                            <img src="https://img.alicdn.com/$number.jpg" width="80" height="80">
                            </main>$next</body></html>
                        """.trimIndent()
                        return WebResourceResponse("text/html", "UTF-8", ByteArrayInputStream(html.toByteArray()))
                    }
                    override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) = original.onPageStarted(view, url, favicon)
                    override fun onPageFinished(view: WebView, url: String) = original.onPageFinished(view, url)
                }
                worker.triggerSync(SyncMode.FULL)
            }
            assertTrue("全量扫描未结束：$statuses", finished.await(35, TimeUnit.SECONDS))
            assertEquals(setOf("1", "2"), requestedPages)
            val evidence = java.util.concurrent.atomic.AtomicReference<String>()
            instrumentation.runOnMainSync {
                evidence.set(listOf("scanAllOrdersScope", "scanReachedEnd", "scanTruncated", "scanAccountChanged", "scanParseFailed", "scanProcessingFailed").joinToString { name ->
                    val field = PlatformAutoSyncWebView::class.java.getDeclaredField(name).apply { isAccessible = true }
                    "$name=${field.get(worker)}"
                })
            }
            assertEquals("对账未删除：${evidence.get()}；$statuses", setOf("SNAP0001", "SNAP0002"), repository.snapshotOrders().map { it.displayOrderNumber() }.toSet())
            assertTrue("未取得可信末页证据：$statuses", statuses.any { it.contains("平台删除对账完成，移除 1 笔") })
        } finally {
            instrumentation.runOnMainSync { if (workerCreated) worker.dispose() }
            storage.delete()
            context.getSharedPreferences("shopping_hub", Context.MODE_PRIVATE).edit().clear().commit()
        }
    }
}
