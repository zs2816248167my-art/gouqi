package com.example.shoppinghub.data.tracking

import com.example.shoppinghub.data.model.Order
import com.example.shoppinghub.data.model.OrderStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** 物流刷新不依赖列表本轮是否扫描到订单，也不受界面首次加载的空状态影响。 */
object TrackingRefreshPolicy {
    fun needsTrackingRefresh(order: Order): Boolean = !order.isDemo &&
        !order.status.isTerminal && order.status != OrderStatus.TO_PAY && order.status != OrderStatus.TO_SHIP

    fun needsPickupCodeLookup(order: Order): Boolean = needsTrackingRefresh(order) &&
        !order.shipment?.trackingNo.isNullOrBlank() && order.shipment?.pickupCode.isNullOrBlank()

    fun selectTargets(orders: List<Order>): List<Order> = orders
        .filter(::needsTrackingRefresh)
        .sortedWith(compareBy<Order> { it.status != OrderStatus.PENDING_PICKUP }.thenByDescending { it.createdAt })
}

/** 同一运单共享正在执行的请求，自动和手动物流刷新合计最多三笔网络查询。 */
internal class TrackingRequestCoordinator<T>(
    private val scope: CoroutineScope,
    maxConcurrentRequests: Int = 3,
) {
    private val permits = Semaphore(maxConcurrentRequests)
    private val lock = Any()
    private val inFlight = mutableMapOf<String, Deferred<T>>()

    suspend fun query(key: String, request: suspend () -> T): T {
        val pending = synchronized(lock) {
            inFlight[key] ?: scope.async(Dispatchers.IO, start = CoroutineStart.LAZY) {
                permits.withPermit { request() }
            }.also { deferred ->
                inFlight[key] = deferred
                deferred.invokeOnCompletion {
                    synchronized(lock) {
                        if (inFlight[key] === deferred) inFlight.remove(key)
                    }
                }
            }
        }
        return pending.await()
    }
}
