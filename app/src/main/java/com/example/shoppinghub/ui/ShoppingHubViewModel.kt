package com.example.shoppinghub.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.shoppinghub.data.capture.AccessibilityCaptureStore
import com.example.shoppinghub.data.importer.CsvImportResult
import com.example.shoppinghub.data.integration.PlatformSessionStore
import com.example.shoppinghub.data.model.*
import com.example.shoppinghub.data.repository.LocalOrderRepository
import com.example.shoppinghub.data.tracking.*
import com.example.shoppinghub.service.BackgroundOrderSyncManager
import java.util.Locale
import kotlin.coroutines.resume
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

data class ShoppingHubUiState(
    val orders: List<Order> = emptyList(),
    val shipmentLookupOrders: List<Order> = emptyList(),
    val totalStoredOrderCount: Int = 0,
    val metrics: DashboardMetrics = OrderAnalytics.computeDashboardMetrics(emptyList()),
    val dashboardViewMetrics: DashboardMetrics = OrderAnalytics.computeDashboardMetrics(emptyList()),
    val platformOrderCounts: Map<ShoppingPlatform, Int> = emptyMap(),
    val dashboardFilteredOrders: List<Order> = emptyList(),
    val ordersFilteredList: List<Order> = emptyList(),
    val ordersFilteredAmountFen: Long = 0L,
    val dashboardPlatform: ShoppingPlatform? = null,
    val dashboardStatus: OrderStatus? = null,
    val ordersSearchQuery: String = "",
    val ordersPlatform: ShoppingPlatform? = null,
    val ordersStatus: OrderStatus? = null,
    val ordersSort: OrderSortOption = OrderSortOption.TIME_DESC,
    val connectedPlatforms: Set<ShoppingPlatform> = emptySet(),
    val platformSyncStatuses: Map<ShoppingPlatform, String> = emptyMap(),
    val platformLastSyncAt: Map<ShoppingPlatform, Long> = emptyMap(),
    val platformNeedsRelogin: Set<ShoppingPlatform> = emptySet(),
    val activeSyncPlatforms: Set<ShoppingPlatform> = emptySet(),
    val backgroundSyncEnabled: Boolean = true,
    val orderMaxAgeDays: Int = PlatformSessionStore.DEFAULT_ORDER_MAX_AGE_DAYS,
    val orderMaxCount: Int = PlatformSessionStore.DEFAULT_ORDER_MAX_COUNT,
    val notificationCaptureEnabled: Boolean = true,
    val notificationPermissionGranted: Boolean = false,
    val lastNotificationCapture: String = "",
    val accessibilityCaptureEnabled: Boolean = true,
    val accessibilityServiceEnabled: Boolean = false,
    val lastAccessibilityCapture: String = "",
    val accessibilityCaptureCount: Int = 0,
    val trackingConfig: ExpressTrackingConfig = ExpressTrackingConfig(),
    val enrichingOrderIds: Set<String> = emptySet(),
)

data class PickupCodeLookupUiResult(
    val success: Boolean, val message: String, val carrierName: String = "", val trackingNo: String = "",
    val pickupCode: String? = null, val pickupStation: String? = null, val latestEvent: String? = null, val linkedOrderTitle: String? = null,
)

private data class FilterState(
    val dashboardPlatform: ShoppingPlatform? = null, val dashboardStatus: OrderStatus? = null,
    val ordersSearchQuery: String = "", val ordersPlatform: ShoppingPlatform? = null,
    val ordersStatus: OrderStatus? = null, val ordersSort: OrderSortOption = OrderSortOption.TIME_DESC,
)

private data class LocalSettingsUiState(
    val notificationCaptureEnabled: Boolean, val notificationPermissionGranted: Boolean, val lastNotificationCapture: String,
    val accessibilityCaptureEnabled: Boolean, val accessibilityServiceEnabled: Boolean, val lastAccessibilityCapture: String,
    val accessibilityCaptureCount: Int, val trackingConfig: ExpressTrackingConfig, val orderMaxAgeDays: Int, val orderMaxCount: Int,
)

class ShoppingHubViewModel(application: Application) : AndroidViewModel(application) {
    val repository = LocalOrderRepository.getInstance(application)
    private val syncManager = BackgroundOrderSyncManager.getInstance(application)
    private val filterState = MutableStateFlow(FilterState())
    private val localSettingsState = MutableStateFlow(loadInitialSettings(application))
    private val enrichingOrderIdsFlow = MutableStateFlow<Set<String>>(emptySet())
    private val lastAutoEnrichAtMs = mutableMapOf<String, Long>()
    // 仪器测试通过反射访问以下两个字段，保持字段名不变。
    private val trackingRequests = TrackingRequestCoordinator<ExpressQueryResult>(viewModelScope)
    private var trackingRefreshJob: Job? = null
    private val _isTrackingRefreshing = MutableStateFlow(false)
    val isTrackingRefreshing: StateFlow<Boolean> = _isTrackingRefreshing.asStateFlow()
    private var lastResumeTrackingAtMs = 0L

    private fun baseUiState(sync: com.example.shoppinghub.service.BackgroundSyncState, s: LocalSettingsUiState) = ShoppingHubUiState(
        connectedPlatforms = sync.connectedPlatforms, platformSyncStatuses = sync.syncStatuses, platformLastSyncAt = sync.lastSyncAt,
        platformNeedsRelogin = sync.needsRelogin, activeSyncPlatforms = sync.activePlatforms, backgroundSyncEnabled = sync.backgroundSyncEnabled,
        orderMaxAgeDays = s.orderMaxAgeDays, orderMaxCount = s.orderMaxCount, notificationCaptureEnabled = s.notificationCaptureEnabled,
        notificationPermissionGranted = s.notificationPermissionGranted, lastNotificationCapture = s.lastNotificationCapture,
        accessibilityCaptureEnabled = s.accessibilityCaptureEnabled, accessibilityServiceEnabled = s.accessibilityServiceEnabled,
        lastAccessibilityCapture = s.lastAccessibilityCapture, accessibilityCaptureCount = s.accessibilityCaptureCount, trackingConfig = s.trackingConfig,
    )

    val uiState: StateFlow<ShoppingHubUiState> = combine(
        repository.observeOrders(), filterState, syncManager.state, localSettingsState, enrichingOrderIdsFlow,
    ) { orders, f, sync, settings, enrichingIds ->
        val visible = OrderAnalytics.applyDisplayWindow(orders, settings.orderMaxAgeDays, settings.orderMaxCount)
        val dashStatus = f.dashboardStatus.takeUnless { it == OrderStatus.CANCELED }
        val ordStatus = f.ordersStatus.takeUnless { it == OrderStatus.CANCELED }
        val metrics = OrderAnalytics.computeDashboardMetrics(visible)
        val viewMetrics = f.dashboardPlatform?.let { p -> OrderAnalytics.computeDashboardMetrics(visible.filter { it.platform == p }) } ?: metrics
        val ordersFiltered = OrderAnalytics.filterAndSort(visible, f.ordersSearchQuery, f.ordersPlatform, ordStatus, f.ordersSort)
        baseUiState(sync, settings).copy(
            orders = visible,
            shipmentLookupOrders = orders.filter { !it.isDemo && !it.shipment?.trackingNo.isNullOrBlank() },
            totalStoredOrderCount = orders.count { it.status != OrderStatus.CANCELED },
            metrics = metrics, dashboardViewMetrics = viewMetrics,
            platformOrderCounts = ShoppingPlatform.entries.associateWith { p -> visible.count { it.platform == p } },
            dashboardFilteredOrders = OrderAnalytics.filterAndSort(visible, platform = f.dashboardPlatform, status = dashStatus),
            ordersFilteredList = ordersFiltered, ordersFilteredAmountFen = ordersFiltered.sumOf { it.totalAmountFen },
            dashboardPlatform = f.dashboardPlatform, dashboardStatus = dashStatus,
            ordersSearchQuery = f.ordersSearchQuery, ordersPlatform = f.ordersPlatform, ordersStatus = ordStatus, ordersSort = f.ordersSort,
            enrichingOrderIds = enrichingIds,
        )
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), baseUiState(syncManager.state.value, localSettingsState.value))

    fun setDashboardPlatform(platform: ShoppingPlatform?) { filterState.update { it.copy(dashboardPlatform = platform) } }
    fun setDashboardStatus(status: OrderStatus?) { filterState.update { it.copy(dashboardStatus = status) } }
    fun setOrdersSearchQuery(query: String) { filterState.update { it.copy(ordersSearchQuery = query) } }
    fun setOrdersPlatform(platform: ShoppingPlatform?) { filterState.update { it.copy(ordersPlatform = platform) } }
    fun setOrdersStatus(status: OrderStatus?) { filterState.update { it.copy(ordersStatus = status) } }
    fun setOrdersSort(sortOption: OrderSortOption) { filterState.update { it.copy(ordersSort = sortOption) } }
    fun navigateFilterToOrders(platform: ShoppingPlatform?, status: OrderStatus?) { filterState.update { it.copy(ordersPlatform = platform, ordersStatus = status) } }
    fun clearOrdersFilters() { filterState.update { it.copy(ordersSearchQuery = "", ordersPlatform = null, ordersStatus = null, ordersSort = OrderSortOption.TIME_DESC) } }

    fun onAppResumed() {
        refreshNotificationStatus()
        syncManager.onAppResumed()
        val now = System.currentTimeMillis()
        if (syncManager.state.value.backgroundSyncEnabled && now - lastResumeTrackingAtMs >= RESUME_TRACKING_DEBOUNCE_MS) {
            lastResumeTrackingAtMs = now
            refreshShippingTracking(force = true)
        }
    }

    fun markPlatformConnected(platform: ShoppingPlatform) = syncManager.onPlatformConnected(platform, immediateFullSync = true)
    fun disconnectPlatform(platform: ShoppingPlatform) = syncManager.disconnectPlatform(platform)
    fun syncPlatformNow(platform: ShoppingPlatform) = syncManager.syncPlatformNow(platform, forceFull = true)
    fun syncAllPlatformsNow() = syncManager.syncAllConnectedNow(forceFull = false)
    fun setBackgroundSyncEnabled(enabled: Boolean) = syncManager.setBackgroundSyncEnabled(enabled)

    fun setOrderMaxAgeDays(days: Int) {
        val app = getApplication<Application>()
        PlatformSessionStore.setOrderMaxAgeDays(app, days)
        localSettingsState.update { it.copy(orderMaxAgeDays = PlatformSessionStore.orderMaxAgeDays(app)) }
    }

    fun setOrderMaxCount(count: Int) {
        val app = getApplication<Application>()
        PlatformSessionStore.setOrderMaxCount(app, count)
        localSettingsState.update { it.copy(orderMaxCount = PlatformSessionStore.orderMaxCount(app)) }
    }

    fun refreshNotificationStatus() {
        val app = getApplication<Application>()
        localSettingsState.update {
            it.copy(
                notificationCaptureEnabled = NotificationCaptureStore.isEnabled(app),
                notificationPermissionGranted = NotificationCaptureStore.isSystemPermissionGranted(app),
                lastNotificationCapture = NotificationCaptureStore.lastCaptureSummary(app),
                accessibilityCaptureEnabled = AccessibilityCaptureStore.isEnabled(app),
                accessibilityServiceEnabled = AccessibilityCaptureStore.isSystemServiceEnabled(app),
                lastAccessibilityCapture = AccessibilityCaptureStore.lastCaptureSummary(app),
                accessibilityCaptureCount = AccessibilityCaptureStore.captureCount(app),
            )
        }
    }

    fun setNotificationCaptureEnabled(enabled: Boolean) {
        NotificationCaptureStore.setEnabled(getApplication(), enabled)
        localSettingsState.update { it.copy(notificationCaptureEnabled = enabled) }
    }

    fun setAccessibilityCaptureEnabled(enabled: Boolean) {
        AccessibilityCaptureStore.setEnabled(getApplication(), enabled)
        localSettingsState.update { it.copy(accessibilityCaptureEnabled = enabled) }
    }

    fun saveTrackingConfig(config: ExpressTrackingConfig) {
        val sanitized = config.sanitized()
        ExpressTrackingConfigStore.save(getApplication(), sanitized)
        localSettingsState.update { it.copy(trackingConfig = sanitized) }
    }

    fun saveUserPhone(phone: String) {
        val updated = ExpressTrackingConfigStore.saveUserPhone(getApplication(), phone)
        localSettingsState.update { it.copy(trackingConfig = updated) }
    }

    fun testTrackingConfig(config: ExpressTrackingConfig, trackingNo: String, carrierName: String = "", onResult: (Boolean, String) -> Unit) {
        val cleanNo = trackingNo.trim()
        if (cleanNo.length < 6) { onResult(false, "请输入至少 6 位测试运单号"); return }
        val cleanCfg = config.sanitized()
        if (!cleanCfg.isConfigured()) { onResult(false, "请先填写完整的授权 ID / EBusinessID 与 Key"); return }
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) { ExpressTrackingClient.query(cleanCfg, carrierName.trim(), cleanNo) }
            if (res.success && res.shipment != null) {
                onResult(true, "${res.shipment.company}：${res.shipment.events.firstOrNull()?.description ?: "接口返回正常（状态：${res.shipment.state}）"}")
            } else onResult(false, res.errorMessage ?: "查询失败，请核对配置")
        }
    }

    fun captureFromText(text: String, packageName: String? = null, onResult: (Order?, String) -> Unit) {
        val parsed = ParcelMessageParser.parse(text, packageName) ?: return onResult(null, "未识别到快递单号、取件码或发货信息")
        viewModelScope.launch {
            val saved = withContext(Dispatchers.IO) { repository.upsertCapturedParcel(parsed) }
            val tail = if (!parsed.pickupCode.isNullOrBlank()) " · 取件码 ${parsed.pickupCode}" else if (parsed.trackingNo.isNotBlank()) " · ${parsed.trackingNo}" else ""
            NotificationCaptureStore.recordCapture(getApplication(), "${parsed.platform.label}$tail")
            refreshNotificationStatus()
            val detailTail = if (!parsed.pickupCode.isNullOrBlank()) " · 取件码 ${parsed.pickupCode}" else if (parsed.trackingNo.isNotBlank()) " · 单号 ${parsed.trackingNo}" else ""
            onResult(saved, "已录入 ${parsed.platform.label}$detailTail")
        }
    }

    fun autoEnrichOrder(order: Order, force: Boolean = false, onResult: (Boolean, String) -> Unit = { _, _ -> }) {
        viewModelScope.launch { enrichOrder(order, force)?.let { onResult(it.first, it.second) } }
    }

    /** 按单号查询取件码并写回匹配订单。 */
    fun queryPickupCode(trackingNo: String, carrierName: String = "", targetOrderId: String? = null, onResult: (PickupCodeLookupUiResult) -> Unit) {
        val cleanNo = trackingNo.trim()
        if (cleanNo.length < 6) { onResult(PickupCodeLookupUiResult(false, "请输入有效的运单号", trackingNo = cleanNo)); return }
        val config = localSettingsState.value.trackingConfig
        if (!config.isConfigured()) { onResult(PickupCodeLookupUiResult(false, "请先在设置中配置快递100或快递鸟 API", trackingNo = cleanNo)); return }
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching { ExpressTrackingClient.query(config, carrierName.trim(), cleanNo) }.getOrElse { ExpressQueryResult(false, errorMessage = it.message ?: "取件码查询失败") }
            }
            val shipment = res.shipment
            if (!res.success || shipment == null) {
                onResult(PickupCodeLookupUiResult(false, res.errorMessage ?: "取件码查询失败", carrierName.trim(), cleanNo))
                return@launch
            }
            val (matched, saved) = withContext(Dispatchers.IO) {
                val cand = targetOrderId?.let(repository::findOrderById) ?: repository.snapshotOrders().firstOrNull { it.shipment?.trackingNo.equals(cleanNo, true) }
                val match = cand?.takeIf { it.shipment?.trackingNo.equals(cleanNo, true) }
                match to (match?.let { repository.updateOrderShipment(it.id, shipment, res.suggestedStatus) } == true)
            }
            val code = shipment.pickupCode
            val msg = when {
                code.isNullOrBlank() && saved -> "查询成功，但轨迹中暂未包含取件码；已更新商品物流"
                code.isNullOrBlank() -> "查询成功，但轨迹中暂未包含取件码"
                saved -> "已获取取件码并写回商品信息"
                else -> "已获取取件码"
            }
            onResult(PickupCodeLookupUiResult(true, msg, shipment.displayCarrier ?: carrierName.trim(), shipment.trackingNo.ifBlank { cleanNo }, code, shipment.pickupStation, shipment.events.firstOrNull()?.description, matched?.title?.takeIf { saved }))
        }
    }

    private suspend fun enrichOrder(order: Order, force: Boolean): Pair<Boolean, String>? {
        if (order.isDemo || order.status == OrderStatus.CANCELED || (!force && order.status.isTerminal) || order.id in enrichingOrderIdsFlow.value) return null
        val now = System.currentTimeMillis()
        if (!force && now - (lastAutoEnrichAtMs[order.id] ?: 0L) < AUTO_ENRICH_COOLDOWN_MS) return null
        val config = localSettingsState.value.trackingConfig
        val canQueryPlatform = order.platform in syncManager.state.value.connectedPlatforms &&
            order.platform != ShoppingPlatform.DOUYIN && order.platform in ShoppingPlatform.syncablePlatforms &&
            !order.id.startsWith("ORDER-${order.platform.name}-AUTO-") &&
            listOf("AUTO-", "TRACK-", "PICKUP-").none(order.displayOrderNumber()::startsWith)
        if (!config.isConfigured() && !canQueryPlatform) return false to "OPEN_WEB_FALLBACK"
        lastAutoEnrichAtMs[order.id] = now
        enrichingOrderIdsFlow.update { it + order.id }
        try {
            var updated = false; var message = "暂未获取到新的详情或物流"; var queriedTrackingNo: String? = null; var apiUpdated = false
            var current = withContext(Dispatchers.IO) { repository.findOrderById(order.id) } ?: return null
            if (!canQueryPlatform && (!config.isConfigured() || current.shipment?.trackingNo.isNullOrBlank())) return false to "OPEN_WEB_FALLBACK"

            suspend fun refreshApi(cand: Order): Boolean {
                val trackNo = cand.shipment?.trackingNo.orEmpty().trim()
                if (!config.isConfigured() || trackNo.isBlank() || trackNo == queriedTrackingNo) return false
                queriedTrackingNo = trackNo
                val cName = cand.shipment?.company.orEmpty()
                val cKey = ExpressCarrierDetector.detect(cName, trackNo)?.kuaidi100Code ?: cName.trim().lowercase(Locale.ROOT)
                val res = trackingRequests.query("${config.hashCode()}:$cKey:${trackNo.uppercase(Locale.ROOT)}") {
                    try { ExpressTrackingClient.query(config, cName, trackNo) } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        ExpressQueryResult(false, errorMessage = e.message ?: "物流查询失败")
                    }
                }
                val shipment = res.shipment
                if (res.success && shipment != null) {
                    val saved = withContext(Dispatchers.IO) {
                        if (repository.findOrderById(order.id)?.shipment?.trackingNo?.trim().equals(trackNo, true)) repository.updateOrderShipment(order.id, shipment, res.suggestedStatus) else false
                    }
                    if (saved) { updated = true; message = shipment.events.firstOrNull()?.description ?: "已更新最新物流轨迹" }
                    return saved
                }
                message = res.errorMessage ?: "物流查询失败"
                return false
            }

            if (force || (TrackingRefreshPolicy.needsTrackingRefresh(current) && !TrackingRefreshPolicy.needsPickupCodeLookup(current))) apiUpdated = refreshApi(current)
            current = withContext(Dispatchers.IO) { repository.findOrderById(order.id) } ?: return null
            val remaining = repository.getOrderMissingInfo(current)
            val needsPickup = TrackingRefreshPolicy.needsPickupCodeLookup(current) || (current.status == OrderStatus.PENDING_PICKUP && current.shipment?.pickupStation.isNullOrBlank())
            val needsLogistics = force || TrackingRefreshPolicy.needsTrackingRefresh(current) || remaining.needLogistics
            if (canQueryPlatform && (remaining.needAddress || remaining.needImage || needsPickup || (!apiUpdated && needsLogistics))) {
                val webRes = suspendCancellableCoroutine<Pair<Boolean, String>> { cont ->
                    val cancel = syncManager.enrichOrderDetailsInBackground(current, needsPickup || (!apiUpdated && needsLogistics)) { webOk, _, webMsg, _ ->
                        if (cont.isActive) cont.resume(webOk to webMsg)
                    }
                    cont.invokeOnCancellation { cancel() }
                }
                if (webRes.first) updated = true
                if (!apiUpdated) message = webRes.second
                current = withContext(Dispatchers.IO) { repository.findOrderById(order.id) } ?: return null
                if (!apiUpdated && (needsLogistics || TrackingRefreshPolicy.needsPickupCodeLookup(current)) && refreshApi(current)) updated = true
            }
            if (!apiUpdated && TrackingRefreshPolicy.needsPickupCodeLookup(current) && refreshApi(current)) updated = true
            return updated to message
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            return false to (e.message ?: "物流刷新失败，请稍后重试")
        } finally {
            enrichingOrderIdsFlow.update { it - order.id }
        }
    }

    fun refreshOrderTracking(order: Order, onResult: (Boolean, String) -> Unit) = autoEnrichOrder(order, true, onResult)

    fun refreshAllShippingTracking(onResult: (String) -> Unit) {
        syncManager.syncAllConnectedNow(forceFull = false, prioritize = false)
        refreshShippingTracking(force = true, onResult = onResult)
    }

    private fun refreshShippingTracking(force: Boolean, onResult: ((String) -> Unit)? = null) {
        if (trackingRefreshJob?.isActive == true) { onResult?.invoke("正在刷新物流，请稍候"); return }
        _isTrackingRefreshing.value = true
        trackingRefreshJob = viewModelScope.launch {
            try {
                val targets = withContext(Dispatchers.IO) { TrackingRefreshPolicy.selectTargets(repository.snapshotOrders()) }
                if (targets.isEmpty()) { onResult?.invoke("当前没有需要刷新物流的包裹"); return@launch }
                val results = targets.map { async { enrichOrder(it, force) } }.awaitAll().filterNotNull()
                val ok = results.count { it.first }
                val failed = results.size - ok
                val failMsg = results.firstOrNull { !it.first }?.second?.takeUnless { it == "OPEN_WEB_FALLBACK" }
                val suffix = if (failed > 0) "，未更新 $failed 笔${failMsg?.let { "（$it）" }.orEmpty()}" else ""
                onResult?.invoke("物流刷新完成：成功 $ok 笔$suffix")
            } finally { _isTrackingRefreshing.value = false }
        }
    }

    suspend fun importCsv(csv: String, fromWebSync: Boolean = false): CsvImportResult = withContext(Dispatchers.IO) { repository.importCsv(csv, fromWebSync) }
    suspend fun exportCsv(includeDemo: Boolean = false): String = withContext(Dispatchers.IO) { repository.exportCsv(includeDemo) }
    fun saveOrder(order: Order, onComplete: (Boolean) -> Unit) { viewModelScope.launch { onComplete(withContext(Dispatchers.IO) { repository.saveOrder(order) }) } }

    /** 导入截图识别订单：若本机已有同订单号或同运单号订单则合并补全。 */
    fun importScreenshotOrder(order: Order, onComplete: (Order?, Boolean) -> Unit) {
        viewModelScope.launch {
            val (savedOrder, mergedExisting) = withContext(Dispatchers.IO) {
                repository.ensureLoaded()
                val orderNo = order.displayOrderNumber()
                val trackNo = order.shipment?.trackingNo.orEmpty().trim()
                val existing = repository.snapshotOrders().firstOrNull { c ->
                    c.id == order.id ||
                        (orderNo.isNotBlank() && !orderNo.startsWith("SHOT-") && !orderNo.startsWith("TRACK-") && c.platform == order.platform && c.displayOrderNumber() == orderNo) ||
                        (trackNo.isNotBlank() && c.shipment?.trackingNo.equals(trackNo, true))
                }
                if (existing != null) {
                    val incItem = order.items.firstOrNull()
                    val mergedItems = existing.items.mapIndexed { idx, item ->
                        if (idx == 0) item.copy(variant = item.variant?.takeIf(String::isNotBlank) ?: incItem?.variant, imageUrl = item.imageUrl?.takeIf(String::isNotBlank) ?: incItem?.imageUrl) else item
                    }.ifEmpty { order.items }
                    val mergedEvents = (order.shipment?.events.orEmpty() + existing.shipment?.events.orEmpty()).distinctBy { it.description.trim() }.sortedByDescending { it.occurredAt }
                    val base = existing.shipment; val inc = order.shipment
                    val mergedShipment = if (base != null || inc != null) {
                        Shipment(base?.displayCarrier ?: inc?.displayCarrier ?: PLACEHOLDER_CARRIER, base?.trackingNo?.ifBlank { null } ?: inc?.trackingNo.orEmpty(), order.status.label, base?.eta ?: inc?.eta, mergedEvents, base?.pickupCode ?: inc?.pickupCode, base?.pickupStation ?: inc?.pickupStation)
                    } else null
                    val merged = existing.copy(
                        platform = if (existing.platform == ShoppingPlatform.OTHER && order.platform != ShoppingPlatform.OTHER) order.platform else existing.platform,
                        title = if (existing.title.contains("包裹")) order.title else existing.title,
                        items = mergedItems, totalAmountFen = if (existing.totalAmountFen > 0L) existing.totalAmountFen else order.totalAmountFen,
                        status = when { order.status.isRefundedOrCanceled -> order.status; existing.status.isRefundedOrCanceled -> existing.status; existing.status == OrderStatus.DELIVERED -> OrderStatus.DELIVERED; else -> order.status },
                        shipment = mergedShipment, shippingAddress = existing.shippingAddress ?: order.shippingAddress, isDemo = false,
                    )
                    if (repository.saveOrder(merged)) merged to true else null to false
                } else {
                    if (repository.saveOrder(order)) order to false else null to false
                }
            }
            onComplete(savedOrder, mergedExisting)
            if (savedOrder != null && !savedOrder.shipment?.trackingNo.isNullOrBlank() && localSettingsState.value.trackingConfig.isConfigured()) autoEnrichOrder(savedOrder, false)
        }
    }

    fun updateOrderStatus(orderId: String, newStatus: OrderStatus, eventDescription: String? = null, location: String? = null, onComplete: (Boolean) -> Unit) {
        viewModelScope.launch { onComplete(withContext(Dispatchers.IO) { repository.updateOrderStatus(orderId, newStatus, eventDescription, location) }) }
    }

    fun deleteOrder(orderId: String, onComplete: (Boolean) -> Unit) {
        viewModelScope.launch { onComplete(withContext(Dispatchers.IO) { repository.deleteOrder(orderId) }) }
    }

    private fun loadInitialSettings(app: Application) = LocalSettingsUiState(
        NotificationCaptureStore.isEnabled(app), NotificationCaptureStore.isSystemPermissionGranted(app), NotificationCaptureStore.lastCaptureSummary(app),
        AccessibilityCaptureStore.isEnabled(app), AccessibilityCaptureStore.isSystemServiceEnabled(app), AccessibilityCaptureStore.lastCaptureSummary(app),
        AccessibilityCaptureStore.captureCount(app), ExpressTrackingConfigStore.load(app), PlatformSessionStore.orderMaxAgeDays(app), PlatformSessionStore.orderMaxCount(app),
    )

    private companion object {
        const val AUTO_ENRICH_COOLDOWN_MS = 60_000L
        const val RESUME_TRACKING_DEBOUNCE_MS = 10_000L
    }
}
