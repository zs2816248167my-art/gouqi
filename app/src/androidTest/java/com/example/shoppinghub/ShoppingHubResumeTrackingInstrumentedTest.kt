package com.example.shoppinghub

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.SharedPreferences
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.shoppinghub.data.model.Order
import com.example.shoppinghub.data.model.OrderItem
import com.example.shoppinghub.data.model.OrderStatus
import com.example.shoppinghub.data.model.Shipment
import com.example.shoppinghub.data.model.ShipmentEvent
import com.example.shoppinghub.data.model.ShoppingPlatform
import com.example.shoppinghub.data.repository.LocalOrderRepository
import com.example.shoppinghub.data.tracking.ExpressCarrierDetector
import com.example.shoppinghub.data.tracking.ExpressQueryResult
import com.example.shoppinghub.data.tracking.ExpressTrackingConfig
import com.example.shoppinghub.data.tracking.ExpressTrackingConfigStore
import com.example.shoppinghub.data.tracking.ExpressTrackingProvider
import com.example.shoppinghub.data.tracking.TrackingRequestCoordinator
import com.example.shoppinghub.service.BackgroundOrderSyncManager
import com.example.shoppinghub.ui.ShoppingHubViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.Instant
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class ShoppingHubResumeTrackingInstrumentedTest {
    @Test
    fun resumeRefreshesHistoricalOrdersWithoutOpeningDetailsOrCollectingUiState() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = FixtureContext(instrumentation.targetContext)
        val application = FixtureApplication(context)
        val storage = File(context.cacheDir, "resume-tracking-${UUID.randomUUID()}.json")
        val createdAt = Instant.parse("2026-11-01T00:00:00Z")
        val originalEvent = ShipmentEvent("快件已发出", occurredAt = createdAt)
        val orders = (1..2).map { number ->
            Order(
                id = "ORDER-TAOBAO-RESUME$number",
                platform = ShoppingPlatform.TAOBAO,
                title = "测试商品$number",
                items = listOf(OrderItem("测试商品$number", imageUrl = "https://img.alicdn.com/resume-$number.jpg")),
                totalAmountFen = 100,
                status = OrderStatus.SHIPPING,
                createdAt = createdAt,
                shippingAddress = "测试省测试市测试路1号",
                shipment = Shipment("顺丰速运", "SF1234567890123", "运输中", events = listOf(originalEvent)),
            )
        }
        val repository = LocalOrderRepository(storageFile = storage, seedDemoOrders = { orders }, asyncPreload = true)
        val config = ExpressTrackingConfig(
            provider = ExpressTrackingProvider.KUAIDI100,
            customerId = UUID.randomUUID().toString(),
            apiKey = UUID.randomUUID().toString(),
            // 不提供顺丰校验尾号：若共享键失配，客户端会在发起网络请求前失败。
        )
        ExpressTrackingConfigStore.save(application, config)
        val repositoryInstance = LocalOrderRepository::class.java.getDeclaredField("instance").apply { isAccessible = true }
        val managerInstance = BackgroundOrderSyncManager::class.java.getDeclaredField("instance").apply { isAccessible = true }
        val previousRepository = repositoryInstance.get(null)
        val previousManager = managerInstance.get(null)
        val viewModels = ViewModelStore()
        val fixtureScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val resultGate = CompletableDeferred<ExpressQueryResult>()
        val queryStarted = CountDownLatch(1)
        val queryCount = AtomicInteger()
        lateinit var viewModel: ShoppingHubViewModel

        try {
            instrumentation.runOnMainSync {
                repositoryInstance.set(null, repository)
                val constructor = BackgroundOrderSyncManager::class.java.getDeclaredConstructor(Context::class.java)
                    .apply { isAccessible = true }
                managerInstance.set(null, constructor.newInstance(application))
                viewModel = ShoppingHubViewModel(application)
                viewModels.put("resume-fixture", viewModel)
                assertTrue("回前台刷新不能依赖界面先订阅并填充订单", viewModel.uiState.value.orders.isEmpty())
            }
            @Suppress("UNCHECKED_CAST")
            val coordinator = field(viewModel, "trackingRequests") as TrackingRequestCoordinator<ExpressQueryResult>
            val resumeQueriesJoined = CountDownLatch(2)
            coordinator.javaClass.getDeclaredField("inFlight").apply { isAccessible = true }
                .set(coordinator, ObservedRequests(resumeQueriesJoined))
            val carrier = requireNotNull(ExpressCarrierDetector.detect("顺丰速运", "SF1234567890123"))
            val key = "${config.hashCode()}:${carrier.kuaidi100Code}:${"SF1234567890123".uppercase(Locale.ROOT)}"
            // 使用实际协调器预先发起可控查询，模拟回前台时已有同运单请求在途。
            val sharedQuery = fixtureScope.async {
                coordinator.query(key) {
                    queryCount.incrementAndGet()
                    queryStarted.countDown()
                    resultGate.await()
                }
            }
            assertTrue("可控物流查询未启动", queryStarted.await(5, TimeUnit.SECONDS))

            instrumentation.runOnMainSync {
                // 不打开订单详情、不点击刷新，也不订阅 uiState。
                viewModel.onAppResumed()
            }
            assertTrue("回前台的两笔订单没有加入已有运单查询", resumeQueriesJoined.await(5, TimeUnit.SECONDS))
            val freshEvent = ShipmentEvent("快件已到达测试转运中心", occurredAt = createdAt.plusSeconds(3600))
            resultGate.complete(
                ExpressQueryResult(
                    success = true,
                    shipment = orders.first().shipment!!.copy(events = listOf(freshEvent)),
                    suggestedStatus = OrderStatus.SHIPPING,
                ),
            )
            val updated = runBlocking {
                withTimeout(10_000L) {
                    repository.observeOrders().first { current ->
                        current.size == 2 && current.all { order -> freshEvent in order.shipment?.events.orEmpty() }
                    }.also {
                        (field(viewModel, "trackingRefreshJob") as Job).join()
                        sharedQuery.await()
                    }
                }
            }
            assertEquals("两笔历史订单应自动更新", orders.map(Order::id).toSet(), updated.map(Order::id).toSet())
            assertEquals("相同运单应共享已有查询", 1, queryCount.get())
            instrumentation.runOnMainSync {
                assertTrue("无需界面订单流启动就能完成刷新", viewModel.uiState.value.orders.isEmpty())
            }
            val reloaded = LocalOrderRepository(storageFile = storage, asyncPreload = false)
            assertTrue("自动刷新结果必须落盘", reloaded.snapshotOrders().all { freshEvent in it.shipment?.events.orEmpty() })
        } finally {
            fixtureScope.cancel()
            instrumentation.runOnMainSync {
                viewModels.clear()
                repositoryInstance.set(null, previousRepository)
                managerInstance.set(null, previousManager)
            }
            storage.delete()
            File(storage.parentFile, "${storage.name}.tmp").delete()
            context.clearPreferences()
        }
    }

    private fun field(target: Any, name: String): Any? =
        target.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(target)

    private class FixtureApplication(context: Context) : Application() {
        init { attachBaseContext(context) }
        override fun getApplicationContext(): Context = this
    }

    /** 等两个消费者实际取得同一请求再放行，避免依赖固定延时或协程调度先后。 */
    private class ObservedRequests(private val joined: CountDownLatch) : LinkedHashMap<String, Deferred<ExpressQueryResult>>() {
        override fun get(key: String): Deferred<ExpressQueryResult>? = super.get(key).also {
            if (it != null) joined.countDown()
        }
    }

    private class FixtureContext(base: Context) : ContextWrapper(base) {
        private val suffix = "_resume_fixture_${UUID.randomUUID()}"
        private val names = ConcurrentHashMap.newKeySet<String>()
        override fun getApplicationContext(): Context = this
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
            baseContext.getSharedPreferences(name + suffix, mode).also { names += name + suffix }
        override fun getSystemService(name: String): Any? =
            if (name == CONNECTIVITY_SERVICE || name == JOB_SCHEDULER_SERVICE) null else super.getSystemService(name)
        override fun stopService(service: Intent): Boolean = false
        fun clearPreferences() { names.forEach { baseContext.deleteSharedPreferences(it) } }
    }
}
