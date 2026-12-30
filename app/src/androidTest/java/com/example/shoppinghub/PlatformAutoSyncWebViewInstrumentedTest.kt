package com.example.shoppinghub

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.shoppinghub.data.integration.PlatformSessionStore
import com.example.shoppinghub.data.integration.PlatformWebConfig
import com.example.shoppinghub.data.integration.SyncPolicy
import com.example.shoppinghub.data.integration.SyncMode
import com.example.shoppinghub.data.model.Order
import com.example.shoppinghub.data.model.OrderItem
import com.example.shoppinghub.data.model.OrderStatus
import com.example.shoppinghub.data.model.Shipment
import com.example.shoppinghub.data.model.ShipmentEvent
import com.example.shoppinghub.data.model.ShoppingPlatform
import com.example.shoppinghub.data.repository.LocalOrderRepository
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.time.Instant
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

@RunWith(AndroidJUnit4::class)
class PlatformAutoSyncWebViewInstrumentedTest {
    @Test
    fun jingDongPiLiangLunXunZhiChongJieXiBianHuaDingDan() = ceShiTongBu(pingTai = ShoppingPlatform.JD) { worker, _ ->
        val chuLi = worker.javaClass.getDeclaredMethod("handleGenericScanPayload",
            JSONObject::class.java, Int::class.javaPrimitiveType).apply { isAccessible = true }
        val bianHao = (1..20).map { (123456789000L + it).toString() }
        val xiaDanShiJian = Instant.now().toString()
        val dingDan = JSONArray()
        val wenBen = JSONArray()
        bianHao.forEach { id ->
            dingDan.put(JSONObject().put("orderId", id).put("title", "家用抽纸").put("amount", "12.90")
                .put("createdAt", xiaDanShiJian).put("status", "待发货"))
            wenBen.put("订单号：$id\n待发货")
        }
        val shuJu = JSONObject().put("authenticated", true).put("orderPage", true)
            .put("structuredOrders", dingDan).put("blocks", wenBen)
        fun lunXun(): Set<String> {
            scannedOrderNumbers(worker).clear()
            chuLi.invoke(worker, shuJu, -1)
            return scannedOrderNumbers(worker).toSet()
        }
        assertEquals(bianHao.toSet(), lunXun())
        assertTrue(lunXun().isEmpty())
        dingDan.getJSONObject(0).put("amount", "15.00")
        wenBen.put(1, "订单号：${bianHao[1]}\n待收货")
        assertEquals(bianHao.take(2).toSet(), lunXun())
        assertTrue(lunXun().isEmpty())
        worker.javaClass.getDeclaredMethod("beginScanCycle").apply { isAccessible = true }.invoke(worker)
        assertEquals(bianHao.toSet(), lunXun())
    }

    @Test
    fun shuangLuDingDanJinZaiBianHuaShiJieXi() = ceShiTongBu(pingTai = ShoppingPlatform.JD) { worker, _ ->
        val chuLi = worker.javaClass.getDeclaredMethod("handleGenericScanPayload",
            JSONObject::class.java, Int::class.javaPrimitiveType).apply { isAccessible = true }
        val bianHao = "123456789012"
        val dingDan = JSONObject().put("orderId", bianHao).put("title", "纯棉短袖上衣")
            .put("amount", "29.90").put("createdAt", "2026-12-28 10:00:00").put("status", "待发货")
        val shuJu = JSONObject().put("authenticated", true).put("orderPage", true)
            .put("structuredOrders", JSONArray().put(dingDan))
        setField(worker, "activeMode", SyncMode.FULL)
        fun lunXun(zhuangTai: String): Set<String> {
            shuJu.put("blocks", JSONArray().put("订单号：$bianHao\n$zhuangTai"))
            // 每轮单独观察进入解析分支的订单，跳过异步写库。
            scannedOrderNumbers(worker).clear()
            chuLi.invoke(worker, shuJu, -1)
            return scannedOrderNumbers(worker).toSet()
        }
        assertEquals(setOf(bianHao), lunXun("待发货"))
        assertTrue(lunXun("待发货").isEmpty())
        assertEquals(setOf(bianHao), lunXun("待收货"))
        dingDan.put("amount", "30.00")
        assertEquals(setOf(bianHao), lunXun("待收货"))
        assertTrue(lunXun("已取消").isEmpty())
        dingDan.put("amount", "31.00")
        assertTrue(lunXun("已取消").isEmpty())
        assertTrue(lunXun("已退款").isEmpty())
        shuJu.put("structuredOrders", JSONArray())
        assertEquals(setOf(bianHao), lunXun("商品名称：纯棉短袖上衣\n实付：29.90\n2026-12-28 10:00:00\n待发货"))
        assertTrue(lunXun("商品名称：纯棉短袖上衣\n实付：29.90\n2026-12-28 10:00:00\n待发货").isEmpty())
    }

    @Test
    fun daoRuQiJianJuJueChongFuTiJiaoQieGuanBiHouBuShuaXin() {
        val yiQi = InstrumentationRegistry.getInstrumentation()
        val yiTu = PlatformWebActivity.createIntent(yiQi.targetContext, ShoppingPlatform.PDD)
            .putExtra("com.example.shoppinghub.extra.OVERRIDE_URL", "about:blank")
        val ming = "gouqi_" + UUID.randomUUID().toString().replace("-", "")
        val diZhi = "https://yangkeduo.com/"
        val guanLi = android.webkit.CookieManager.getInstance()
        val fangXing = CountDownLatch(1)
        lateinit var duiLie: ExecutorService
        lateinit var zhuangTai: android.widget.TextView
        try {
            ActivityScenario.launch<PlatformWebActivity>(yiTu).use { changJing ->
                changJing.onActivity { yeMian ->
                    fun ziDuan(mingCheng: String) = yeMian.javaClass.getDeclaredField(mingCheng)
                        .apply { isAccessible = true }.get(yeMian)
                    duiLie = ziDuan("cookieFlushExecutor") as ExecutorService
                    zhuangTai = ziDuan("pageStatus") as android.widget.TextView
                    duiLie.execute { fangXing.await(15, TimeUnit.SECONDS) }
                    val daoRu = yeMian.javaClass.getDeclaredMethod("daoRuCookie", String::class.java)
                        .apply { isAccessible = true }
                    daoRu.invoke(yeMian, "$ming=first")
                    daoRu.invoke(yeMian, "$ming=second")
                    assertTrue(ziDuan("zhengZaiDaoRu") as Boolean)
                }
                assertFalse(guanLi.getCookie(diZhi).orEmpty().contains("$ming="))
            }
            val yuanWen = zhuangTai.text.toString()
            fangXing.countDown()
            assertTrue(duiLie.awaitTermination(10, TimeUnit.SECONDS))
            yiQi.waitForIdleSync()
            assertEquals(yuanWen, zhuangTai.text.toString())
            assertTrue(guanLi.getCookie(diZhi).orEmpty().split(';').any { it.trim() == "$ming=first" })
        } finally {
            fangXing.countDown()
            guanLi.setCookie(diZhi, "$ming=; Domain=.yangkeduo.com; Path=/; Secure; Max-Age=0")
        }
    }

    @Test
    fun daoRuZhiTongJiKeDuHuiDeCookie() {
        val ming = "gouqi_" + UUID.randomUUID().toString().replace("-", "")
        val pingTai = ShoppingPlatform.PDD
        val guanLi = android.webkit.CookieManager.getInstance()
        val diZhi = "https://yangkeduo.com/"
        try {
            assertEquals(PlatformWebConfig.DaoRuJieGuo(1, 1, true), PlatformWebConfig.importRawCookieString(pingTai,
                "Cookie: $ming=first; $ming=last==; Path=/; SameSite=Lax; Secure"))
            assertTrue(guanLi.getCookie(diZhi).orEmpty().split(';').any { it.trim() == "$ming=last==" })
            assertEquals(0, PlatformWebConfig.importRawCookieString(pingTai, "$ming=" + "x".repeat(5000)).keDu)
            assertEquals(0, PlatformWebConfig.importRawCookieString(ShoppingPlatform.OTHER, "$ming=test").keDu)
            assertEquals(0, PlatformWebConfig.importRawCookieString(pingTai, "Cookie: ; Path=/; Domain=.yangkeduo.com").zongShu)
        } finally {
            guanLi.setCookie(diZhi, "$ming=; Domain=.yangkeduo.com; Path=/; Secure; Max-Age=0")
        }
    }

    @Test
    fun kongBaiYeBuYingDaoZhiDengLuGuoQi() = ceShiTongBu { worker, context ->
        val jianCha = worker.javaClass.getDeclaredMethod("acceptScanAuthentication",
            JSONObject::class.java, Boolean::class.javaPrimitiveType, String::class.java).apply { isAccessible = true }
        fun lunXun(payload: JSONObject) {
            jianCha.invoke(worker, payload, true, "https://buyertrade.taobao.com/")
        }
        val dengLuYe = JSONObject().put("isLoginPage", true)
        val kongYe = JSONObject().put("orderPage", true)
        repeat(SyncPolicy.AUTH_FAILURE_CONFIRM_TICKS) { lunXun(kongYe) }
        assertFalse(PlatformSessionStore.needsRelogin(context, worker.platform))
        repeat(SyncPolicy.AUTH_FAILURE_CONFIRM_TICKS - 1) { lunXun(dengLuYe) }
        lunXun(kongYe)
        lunXun(dengLuYe)
        assertFalse(PlatformSessionStore.needsRelogin(context, worker.platform))
        repeat(SyncPolicy.AUTH_FAILURE_CONFIRM_TICKS - 1) { lunXun(dengLuYe) }
        assertTrue(PlatformSessionStore.needsRelogin(context, worker.platform))
        assertFalse(worker.isBusy())
    }

    @Test
    fun chaoShiBaoLiuShangCiTongBuHeDengLuZhuangTai() = ceShiTongBu { worker, context ->
        PlatformSessionStore.recordSync(context, worker.platform, 123L)
        PlatformSessionStore.setNeedsRelogin(context, worker.platform, true)
        worker.javaClass.getDeclaredMethod("handleSyncTimeout").apply { isAccessible = true }.invoke(worker)
        assertEquals(123L, PlatformSessionStore.lastSyncAt(context, worker.platform))
        assertTrue(PlatformSessionStore.needsRelogin(context, worker.platform))
        assertFalse(worker.isBusy())
    }

    @Test
    fun wangLuoShiBaiZhiBuSaoYiCi() {
        var ciShu = 0
        ceShiTongBu({ ciShu++ }) { worker, _ ->
            val shiBai = worker.javaClass.getDeclaredMethod("reportMainFrameLoadFailure",
                Boolean::class.javaPrimitiveType).apply { isAccessible = true }
            shiBai.invoke(worker, true)
            assertEquals(1, ciShu)
            worker.webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest) =
                    WebResourceResponse("text/html", "UTF-8", ByteArrayInputStream(ByteArray(0)))
            }
            worker.triggerSync(SyncMode.INCREMENTAL, chongShi = true)
            shiBai.invoke(worker, true)
            assertEquals(1, ciShu)
            worker.triggerSync(SyncMode.FULL)
            shiBai.invoke(worker, false)
            assertEquals(1, ciShu)
            assertFalse(worker.isBusy())
        }
    }

    @Test
    fun anQuanYanZhengZanTingTongBu() = ceShiTongBu({ error("安全验证期间不应重试") }) { worker, context ->
        worker.javaClass.getDeclaredMethod("acceptScanAuthentication",
            JSONObject::class.java, Boolean::class.javaPrimitiveType, String::class.java).apply { isAccessible = true }
            .invoke(worker, JSONObject().put("riskChallenge", true), true, "https://buyertrade.taobao.com/")
        assertTrue(PlatformSessionStore.needsRelogin(context, worker.platform))
        assertTrue(PlatformSessionStore.chongDengYuanYin(context, worker.platform).contains("安全验证"))
        PlatformSessionStore.markConnected(context, worker.platform)
        assertFalse(PlatformSessionStore.needsRelogin(context, worker.platform))
        assertTrue(PlatformSessionStore.chongDengYuanYin(context, worker.platform).isEmpty())
        assertFalse(worker.isBusy())
    }

    private fun ceShiTongBu(chongShi: () -> Unit = {}, pingTai: ShoppingPlatform = ShoppingPlatform.TAOBAO,
        jianCha: (PlatformAutoSyncWebView, Context) -> Unit) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = FixtureContext(instrumentation.targetContext)
        val file = File(context.cacheDir, "auth-${UUID.randomUUID()}.json")
        val repo = LocalOrderRepository(storageFile = file, seedDemoOrders = { emptyList() }, asyncPreload = false)
        try {
            val jieGuo = AtomicReference<Result<Unit>>()
            instrumentation.runOnMainSync {
                jieGuo.set(runCatching {
                    val worker = PlatformAutoSyncWebView(context, pingTai, repo, { _, _ -> },
                        anPaiChongShi = { _, _ -> chongShi() })
                    try {
                        setField(worker, "syncEnabled", true)
                        setField(worker, "isSyncing", true)
                        jianCha(worker, context)
                    } finally { worker.dispose() }
                })
            }
            jieGuo.get().getOrThrow()
        } finally {
            context.clearPreferences()
            file.delete()
        }
    }

    @Test
    fun unattachedWorkerFillsScannedAndMissingHistoricalOrdersWithoutOpeningOrderDetails() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = FixtureContext(instrumentation.targetContext)
        val storageFile = File(context.cacheDir, "auto-sync-fixture-${UUID.randomUUID()}.json")
        val fixtures = (1..14).map(::fixtureOrder)
        val ordersByNumber = fixtures.associateBy(Order::displayOrderNumber)
        val scannedOrderNumbers = fixtures.take(13).mapTo(linkedSetOf(), Order::displayOrderNumber)
        val repository = LocalOrderRepository(
            storageFile = storageFile,
            seedDemoOrders = { fixtures },
            asyncPreload = false,
        )
        val completed = CountDownLatch(1)
        val succeeded = AtomicReference<Boolean?>()
        val requestedLogistics = ConcurrentHashMap.newKeySet<String>()
        val requestedDetails = ConcurrentHashMap.newKeySet<String>()
        val statuses = CopyOnWriteArrayList<String>()
        lateinit var worker: PlatformAutoSyncWebView
        var workerCreated = false

        try {
            instrumentation.runOnMainSync {
                worker = PlatformAutoSyncWebView(
                    context = context,
                    platform = ShoppingPlatform.TAOBAO,
                    repository = repository,
                    onStatusChanged = { _, status -> statuses += status },
                    onSyncFinished = { _, success ->
                        succeeded.set(success)
                        completed.countDown()
                    },
                )
                workerCreated = true
                interceptFixturePages(worker, ordersByNumber) { number, isLogistics ->
                    if (isLogistics) requestedLogistics += number else requestedDetails += number
                }
                // 保持 WebView 未挂载，回归验证后台队列无需用户点击或界面 attach 即可推进。
                assertFalse(worker.isAttachedToWindow)
                startDetailSync(worker, scannedOrderNumbers)
            }

            assertTrue("后台详情查询没有结束：$statuses", completed.await(90, TimeUnit.SECONDS))
            assertEquals("后台详情查询应完整成功：$statuses", true, succeeded.get())
            val expectedLogisticsNumbers = fixtures.filterNot { it.status.isTerminal }.map(Order::displayOrderNumber).toSet()
            assertEquals("非终态订单应全部补全，已签收订单不再重复扫描", expectedLogisticsNumbers, requestedLogistics)
            assertFalse("已签收订单不应再触发详情扫描", "TB20261130013" in requestedDetails)
            assertTrue("缺少地址的订单应自动打开详情页", fixtures.first().displayOrderNumber() in requestedDetails)
            assertTrue("本轮没有重新扫描的缺地址历史订单应自动补查", fixtures.last().displayOrderNumber() in requestedDetails)

            // 同步结束回调触发时，全部非终态详情应已写入磁盘，重建仓库也能立即读取。
            val reloaded = LocalOrderRepository(storageFile = storageFile, asyncPreload = false)
            fixtures.forEach { original ->
                val updated = requireNotNull(reloaded.findOrderById(original.id))
                val number = original.displayOrderNumber()
                if (original.status.isTerminal) {
                    assertEquals("已签收订单应保持原轨迹不被重复刷新", original.shipment?.events, updated.shipment?.events)
                    return@forEach
                }
                assertEquals(address, updated.shippingAddress)
                assertEquals(trackingNumber(number), updated.shipment?.trackingNo)
                assertEquals("淘宝详情主图应自动补全并立即持久化", imageUrl(number), updated.items.first().imageUrl)
                assertTrue(
                    "订单 $number 的已有摘要没有被完整物流补全：${updated.shipment?.events}",
                    updated.shipment?.events.orEmpty().any {
                        it.description == traceDescription(number) && it.occurredAt == traceTime
                    },
                )
            }
        } finally {
            instrumentation.runOnMainSync {
                if (workerCreated) worker.dispose()
            }
            storageFile.delete()
            File(storageFile.parentFile, "${storageFile.name}.tmp").delete()
            context.clearPreferences()
        }
    }

    @Test
    fun failedDetailWriteReportsFailureAndReleasesBusyWorker() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = FixtureContext(instrumentation.targetContext)
        val order = fixtureOrder(2)
        val writeAttempted = CountDownLatch(1)
        val completed = CountDownLatch(1)
        val succeeded = AtomicReference<Boolean?>()
        val statuses = CopyOnWriteArrayList<String>()
        val repository = LocalOrderRepository(
            storageFile = File(context.cacheDir, "auto-sync-write-failure-${UUID.randomUUID()}.json"),
            asyncPreload = false,
            readOrdersOverride = { listOf(order) },
            writeOrdersOverride = {
                writeAttempted.countDown()
                throw IOException("测试注入：磁盘写入失败")
            },
        )
        lateinit var worker: PlatformAutoSyncWebView
        var workerCreated = false

        try {
            instrumentation.runOnMainSync {
                worker = PlatformAutoSyncWebView(
                    context = context,
                    platform = ShoppingPlatform.TAOBAO,
                    repository = repository,
                    onStatusChanged = { _, status -> statuses += status },
                    onSyncFinished = { _, success ->
                        succeeded.set(success)
                        completed.countDown()
                    },
                )
                workerCreated = true
                interceptFixturePages(worker, mapOf(order.displayOrderNumber() to order))
                assertFalse(worker.isAttachedToWindow)
                startDetailSync(worker, setOf(order.displayOrderNumber()))
            }

            assertTrue("测试必须实际执行详情落盘", writeAttempted.await(15, TimeUnit.SECONDS))
            assertTrue("磁盘写入失败后后台查询没有结束：$statuses", completed.await(15, TimeUnit.SECONDS))
            assertEquals("写入失败不能回报同步成功：$statuses", false, succeeded.get())
            instrumentation.runOnMainSync {
                assertFalse("写入失败不能让后台 worker 永远保持忙碌", worker.isBusy())
            }
        } finally {
            instrumentation.runOnMainSync {
                if (workerCreated) worker.dispose()
            }
            context.clearPreferences()
        }
    }

    private fun interceptFixturePages(
        worker: PlatformAutoSyncWebView,
        ordersByNumber: Map<String, Order>,
        onPageRequested: (String, Boolean) -> Unit = { _, _ -> },
    ) {
        val originalClient = worker.webViewClient
        worker.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
                val uri = request.url
                val number = uri.getQueryParameter("trade_id") ?: uri.getQueryParameter("bizOrderId")
                val order = ordersByNumber[number]
                val html = if (request.isForMainFrame && order != null && number != null &&
                    uri.host in setOf("wuliu.taobao.com", "buyertrade.taobao.com")
                ) {
                    onPageRequested(number, uri.host == "wuliu.taobao.com")
                    fixturePage(order)
                } else {
                    "<html><body></body></html>"
                }
                // 拦截所有请求，测试不会连接真实购物平台或图片服务。
                return WebResourceResponse("text/html", "UTF-8", ByteArrayInputStream(html.toByteArray(Charsets.UTF_8)))
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                originalClient.shouldOverrideUrlLoading(view, request)

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                originalClient.onPageStarted(view, url, favicon)
            }

            override fun onPageFinished(view: WebView, url: String) {
                originalClient.onPageFinished(view, url)
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                originalClient.onReceivedError(view, request, error)
            }

            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                originalClient.onReceivedHttpError(view, request, response)
            }
        }
    }

    private fun startDetailSync(worker: PlatformAutoSyncWebView, orderNumbers: Set<String>) {
        worker.onResume()
        setField(worker, "syncEnabled", true)
        setField(worker, "isSyncing", true)
        setField(worker, "generation", 1)
        scannedOrderNumbers(worker).addAll(orderNumbers)
        worker.javaClass.getDeclaredMethod(
            "completeScanWithEnrich",
            Int::class.javaPrimitiveType!!,
            Boolean::class.javaPrimitiveType!!,
            Boolean::class.javaPrimitiveType!!,
        ).apply { isAccessible = true }.invoke(worker, 1, false, false)
    }

    private fun fixtureOrder(index: Int): Order {
        val number = "TB202611300${index.toString().padStart(2, '0')}"
        val status = if (index == 13) OrderStatus.DELIVERED else OrderStatus.SHIPPING
        return Order(
            id = "ORDER-TAOBAO-$number",
            platform = ShoppingPlatform.TAOBAO,
            title = "测试商品$index",
            items = listOf(OrderItem("测试商品$index", imageUrl = imageUrl(number).takeUnless { index == 1 })),
            totalAmountFen = 3990,
            status = status,
            createdAt = Instant.parse("2026-11-30T01:00:00Z"),
            shippingAddress = address.takeUnless { index == 1 || index == 14 },
            shipment = Shipment(
                company = "顺丰速运",
                trackingNo = if (index % 2 == 0) trackingNumber(number) else "",
                state = status.label,
                events = listOf(
                    ShipmentEvent(
                        if (status == OrderStatus.DELIVERED) "包裹已签收" else "包裹运输中",
                        occurredAt = traceTime.minusSeconds(3600),
                    ),
                ),
            ),
        )
    }

    private fun fixturePage(order: Order): String {
        val number = order.displayOrderNumber()
        val detail = JSONObject()
            .put("orderNumber", number)
            .put("shippingAddress", address)
            .put("carrier", "顺丰速运")
            .put("trackingNo", trackingNumber(number))
            .put(
                "events",
                JSONArray().put(
                    JSONObject().put("context", traceDescription(number)).put("time", traceTime.toString()),
                ),
            )
        val entry = JSONArray().put(number).put(detail)
        return """
            <html><head><meta charset="UTF-8"><script>
              window.__shoppingHubCapturedDetails = new Map([$entry]);
            </script></head><body><main data-order-id="$number">
              <div>订单号：$number</div>
              <section class="order-product">
                <img data-srcset="${imageUrl(number)} 1x" width="80" height="80" alt="当前订单商品">
              </section>
            </main></body></html>
        """.trimIndent()
    }

    private fun setField(worker: PlatformAutoSyncWebView, name: String, value: Any) {
        worker.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(worker, value)
    }

    @Suppress("UNCHECKED_CAST")
    private fun scannedOrderNumbers(worker: PlatformAutoSyncWebView): MutableSet<String> =
        worker.javaClass.getDeclaredField("discoveredOrderIds").apply { isAccessible = true }.get(worker) as MutableSet<String>

    private class FixtureContext(base: Context) : ContextWrapper(base) {
        private val suffix = "_auto_sync_fixture_${UUID.randomUUID()}"
        private val preferenceNames = ConcurrentHashMap.newKeySet<String>()

        override fun getApplicationContext(): Context = this

        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
            val isolatedName = name + suffix
            preferenceNames += isolatedName
            return baseContext.getSharedPreferences(isolatedName, mode)
        }

        fun clearPreferences() {
            preferenceNames.forEach { baseContext.deleteSharedPreferences(it) }
        }
    }

    private companion object {
        const val address = "陕西省西安市雁塔区科技路100号"
        val traceTime: Instant = Instant.parse("2026-11-30T04:00:00Z")
        fun trackingNumber(number: String): String = "SF${number.removePrefix("TB")}"
        fun imageUrl(number: String): String = "https://img.alicdn.com/fixture-$number.jpg"
        fun traceDescription(number: String): String = "【西安市】快件已到达西安转运中心，订单$number"
    }
}
