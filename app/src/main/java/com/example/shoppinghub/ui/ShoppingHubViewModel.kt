package com.example.shoppinghub.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.shoppinghub.data.capture.AccessibilityCaptureStore
import com.example.shoppinghub.data.importer.CsvImportResult
import com.example.shoppinghub.data.integration.PlatformSessionStore
import com.example.shoppinghub.data.model.DashboardMetrics
import com.example.shoppinghub.data.model.Order
import com.example.shoppinghub.data.model.OrderAnalytics
import com.example.shoppinghub.data.model.OrderSortOption
import com.example.shoppinghub.data.model.OrderStatus
import com.example.shoppinghub.data.model.ShoppingPlatform
import com.example.shoppinghub.data.repository.LocalOrderRepository
import com.example.shoppinghub.data.tracking.ExpressTrackingClient
import com.example.shoppinghub.data.tracking.ExpressCarrierDetector
import com.example.shoppinghub.data.tracking.ExpressTrackingConfig
import com.example.shoppinghub.data.tracking.ExpressTrackingConfigStore
import com.example.shoppinghub.data.tracking.ExpressQueryResult
import com.example.shoppinghub.data.tracking.NotificationCaptureStore
import com.example.shoppinghub.data.tracking.ParcelMessageParser
import com.example.shoppinghub.data.tracking.TrackingRefreshPolicy
import com.example.shoppinghub.data.tracking.TrackingRequestCoordinator
import com.example.shoppinghub.service.BackgroundOrderSyncManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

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
    val syncIntervalMs: Long = PlatformSessionStore.DEFAULT_BACKGROUND_INTERVAL_MS,
    val backgroundServiceRunning: Boolean = false,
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
    val success: Boolean,
    val message: String,
    val carrierName: String = "",
    val trackingNo: String = "",
    val pickupCode: String? = null,
    val pickupStation: String? = null,
    val latestEvent: String? = null,
    val linkedOrderTitle: String? = null,
)

private data class FilterState(
    val dashboardPlatform: ShoppingPlatform? = null,
    val dashboardStatus: OrderStatus? = null,
    val ordersSearchQuery: String = "",
    val ordersPlatform: ShoppingPlatform? = null,
    val ordersStatus: OrderStatus? = null,
    val ordersSort: OrderSortOption = OrderSortOption.TIME_DESC,
)

private data class LocalSettingsUiState(
    val notificationCaptureEnabled: Boolean,
    val notificationPermissionGranted: Boolean,
    val lastNotificationCapture: String,
    val accessibilityCaptureEnabled: Boolean,
    val accessibilityServiceEnabled: Boolean,
    val lastAccessibilityCapture: String,
    val accessibilityCaptureCount: Int,
    val trackingConfig: ExpressTrackingConfig,
    val orderMaxAgeDays: Int,
    val orderMaxCount: Int,
)

class ShoppingHubViewModel(application: Application) : AndroidViewModel(application) {
    val repository = LocalOrderRepository.getInstance(application)
    private val syncManager = BackgroundOrderSyncManager.getInstance(application)

    private val filterState = MutableStateFlow(FilterState())
    private val localSettingsState = MutableStateFlow(loadInitialSettings(application))
    private val enrichingOrderIdsFlow = MutableStateFlow<Set<String>>(emptySet())
    private val lastAutoEnrichAtMs = mutableMapOf<String, Long>()
    private val trackingRequests = TrackingRequestCoordinator<ExpressQueryResult>(viewModelScope)
    private var trackingRefreshJob: Job? = null
    private val _isTrackingRefreshing = MutableStateFlow(false)
    val isTrackingRefreshing: StateFlow<Boolean> = _isTrackingRefreshing.asStateFlow()
    private var lastResumeTrackingAtMs = 0L

    val uiState: StateFlow<ShoppingHubUiState> = combine(
        repository.observeOrders(),
        filterState,
        syncManager.state,
        localSettingsState,
        enrichingOrderIdsFlow,
    ) { orders, filters, sync, settings, enrichingIds ->
        // 按设置的时间与数量范围裁剪可见订单，并将指标聚合、过滤与排序下沉到 Default 调度器
        val visibleOrders = OrderAnalytics.applyDisplayWindow(
            orders = orders,
            maxAgeDays = settings.orderMaxAgeDays,
            maxCount = settings.orderMaxCount,
        )
        val effectiveDashboardStatus = filters.dashboardStatus.takeUnless { it == OrderStatus.CANCELED }
        val effectiveOrdersStatus = filters.ordersStatus.takeUnless { it == OrderStatus.CANCELED }
        val metrics = OrderAnalytics.computeDashboardMetrics(visibleOrders)
        val dashboardPlatformOrders = filters.dashboardPlatform?.let { selected ->
            visibleOrders.filter { it.platform == selected }
        } ?: visibleOrders
        val dashboardViewMetrics = if (filters.dashboardPlatform == null) {
            metrics
        } else {
            OrderAnalytics.computeDashboardMetrics(dashboardPlatformOrders)
        }
        val platformOrderCounts = ShoppingPlatform.entries.associateWith { platform ->
            visibleOrders.count { it.platform == platform }
        }
        val dashboardFiltered = OrderAnalytics.filterAndSort(
            orders = visibleOrders,
            platform = filters.dashboardPlatform,
            status = effectiveDashboardStatus,
        )
        val ordersFiltered = OrderAnalytics.filterAndSort(
            orders = visibleOrders,
            query = filters.ordersSearchQuery,
            platform = filters.ordersPlatform,
            status = effectiveOrdersStatus,
            sortOption = filters.ordersSort,
        )
        val ordersFilteredAmountFen = ordersFiltered.sumOf { it.totalAmountFen }
        ShoppingHubUiState(
            orders = visibleOrders,
            shipmentLookupOrders = orders.filter { !it.isDemo && !it.shipment?.trackingNo.isNullOrBlank() },
            totalStoredOrderCount = orders.count { it.status != OrderStatus.CANCELED },
            metrics = metrics,
            dashboardViewMetrics = dashboardViewMetrics,
            platformOrderCounts = platformOrderCounts,
            dashboardFilteredOrders = dashboardFiltered,
            ordersFilteredList = ordersFiltered,
            ordersFilteredAmountFen = ordersFilteredAmountFen,
            dashboardPlatform = filters.dashboardPlatform,
            dashboardStatus = effectiveDashboardStatus,
            ordersSearchQuery = filters.ordersSearchQuery,
            ordersPlatform = filters.ordersPlatform,
            ordersStatus = effectiveOrdersStatus,
            ordersSort = filters.ordersSort,
            connectedPlatforms = sync.connectedPlatforms,
            platformSyncStatuses = sync.syncStatuses,
            platformLastSyncAt = sync.lastSyncAt,
            platformNeedsRelogin = sync.needsRelogin,
            activeSyncPlatforms = sync.activePlatforms,
            backgroundSyncEnabled = sync.backgroundSyncEnabled,
            syncIntervalMs = sync.syncIntervalMs,
            backgroundServiceRunning = sync.serviceRunning,
            orderMaxAgeDays = settings.orderMaxAgeDays,
            orderMaxCount = settings.orderMaxCount,
            notificationCaptureEnabled = settings.notificationCaptureEnabled,
            notificationPermissionGranted = settings.notificationPermissionGranted,
            lastNotificationCapture = settings.lastNotificationCapture,
            accessibilityCaptureEnabled = settings.accessibilityCaptureEnabled,
            accessibilityServiceEnabled = settings.accessibilityServiceEnabled,
            lastAccessibilityCapture = settings.lastAccessibilityCapture,
            accessibilityCaptureCount = settings.accessibilityCaptureCount,
            trackingConfig = settings.trackingConfig,
            enrichingOrderIds = enrichingIds,
        )
    }.flowOn(Dispatchers.Default).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = localSettingsState.value.let { settings ->
            val sync = syncManager.state.value
            ShoppingHubUiState(
                connectedPlatforms = sync.connectedPlatforms,
                platformSyncStatuses = sync.syncStatuses,
                platformLastSyncAt = sync.lastSyncAt,
                platformNeedsRelogin = sync.needsRelogin,
                activeSyncPlatforms = sync.activePlatforms,
                backgroundSyncEnabled = sync.backgroundSyncEnabled,
                syncIntervalMs = sync.syncIntervalMs,
                backgroundServiceRunning = sync.serviceRunning,
                orderMaxAgeDays = settings.orderMaxAgeDays,
                orderMaxCount = settings.orderMaxCount,
                notificationCaptureEnabled = settings.notificationCaptureEnabled,
                notificationPermissionGranted = settings.notificationPermissionGranted,
                lastNotificationCapture = settings.lastNotificationCapture,
                accessibilityCaptureEnabled = settings.accessibilityCaptureEnabled,
                accessibilityServiceEnabled = settings.accessibilityServiceEnabled,
                lastAccessibilityCapture = settings.lastAccessibilityCapture,
                accessibilityCaptureCount = settings.accessibilityCaptureCount,
                trackingConfig = settings.trackingConfig,
            )
        },
    )

    fun setDashboardPlatform(platform: ShoppingPlatform?) {
        filterState.update { it.copy(dashboardPlatform = platform) }
    }

    fun setDashboardStatus(status: OrderStatus?) {
        filterState.update { it.copy(dashboardStatus = status) }
    }

    fun setOrdersSearchQuery(query: String) {
        filterState.update { it.copy(ordersSearchQuery = query) }
    }

    fun setOrdersPlatform(platform: ShoppingPlatform?) {
        filterState.update { it.copy(ordersPlatform = platform) }
    }

    fun setOrdersStatus(status: OrderStatus?) {
        filterState.update { it.copy(ordersStatus = status) }
    }

    fun setOrdersSort(sortOption: OrderSortOption) {
        filterState.update { it.copy(ordersSort = sortOption) }
    }

    fun navigateFilterToOrders(platform: ShoppingPlatform?, status: OrderStatus?) {
        filterState.update {
            it.copy(
                ordersPlatform = platform,
                ordersStatus = status,
            )
        }
    }

    fun clearOrdersFilters() {
        filterState.update {
            it.copy(
                ordersSearchQuery = "",
                ordersPlatform = null,
                ordersStatus = null,
                ordersSort = OrderSortOption.TIME_DESC,
            )
        }
    }

    fun onAppResumed() {
        refreshNotificationStatus()
        syncManager.onAppResumed()
        val now = System.currentTimeMillis()
        if (syncManager.state.value.backgroundSyncEnabled && now - lastResumeTrackingAtMs >= RESUME_TRACKING_DEBOUNCE_MS) {
            lastResumeTrackingAtMs = now
            refreshShippingTracking(force = true)
        }
    }

    fun markPlatformConnected(platform: ShoppingPlatform) {
        syncManager.onPlatformConnected(platform, immediateFullSync = true)
    }

    fun disconnectPlatform(platform: ShoppingPlatform) {
        syncManager.disconnectPlatform(platform)
    }

    fun syncPlatformNow(platform: ShoppingPlatform) {
        syncManager.syncPlatformNow(platform, forceFull = true)
    }

    fun syncAllPlatformsNow() {
        syncManager.syncAllConnectedNow(forceFull = false)
    }

    fun setBackgroundSyncEnabled(enabled: Boolean) {
        syncManager.setBackgroundSyncEnabled(enabled)
    }

    fun setSyncIntervalMs(intervalMs: Long) {
        syncManager.setSyncIntervalMs(intervalMs)
    }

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
        val app = getApplication<Application>()
        NotificationCaptureStore.setEnabled(app, enabled)
        localSettingsState.update { it.copy(notificationCaptureEnabled = enabled) }
    }

    fun setAccessibilityCaptureEnabled(enabled: Boolean) {
        val app = getApplication<Application>()
        AccessibilityCaptureStore.setEnabled(app, enabled)
        localSettingsState.update { it.copy(accessibilityCaptureEnabled = enabled) }
    }

    fun saveTrackingConfig(config: ExpressTrackingConfig) {
        val app = getApplication<Application>()
        val sanitized = config.sanitized()
        ExpressTrackingConfigStore.save(app, sanitized)
        localSettingsState.update { it.copy(trackingConfig = sanitized) }
    }

    fun saveUserPhone(phone: String) {
        val app = getApplication<Application>()
        val updated = ExpressTrackingConfigStore.saveUserPhone(app, phone)
        localSettingsState.update { it.copy(trackingConfig = updated) }
    }

    fun testTrackingConfig(
        config: ExpressTrackingConfig,
        trackingNo: String,
        carrierName: String = "",
        onResult: (Boolean, String) -> Unit,
    ) {
        val cleanNo = trackingNo.trim()
        if (cleanNo.length < 6) {
            onResult(false, "请输入至少 6 位测试运单号")
            return
        }
        val cleanConfig = config.sanitized()
        if (!cleanConfig.isConfigured()) {
            onResult(false, "请先填写完整的授权 ID / EBusinessID 与 Key")
            return
        }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                ExpressTrackingClient.query(
                    config = cleanConfig,
                    carrierName = carrierName.trim(),
                    trackingNo = cleanNo,
                )
            }
            if (result.success && result.shipment != null) {
                val latest = result.shipment.events.firstOrNull()?.description
                    ?: "接口返回正常（状态：${result.shipment.state}）"
                onResult(true, "${result.shipment.company}：$latest")
            } else {
                onResult(false, result.errorMessage ?: "查询失败，请核对配置")
            }
        }
    }

    fun captureFromText(
        text: String,
        packageName: String? = null,
        onResult: (Order?, String) -> Unit,
    ) {
        val parsed = ParcelMessageParser.parse(text = text, packageName = packageName)
        if (parsed == null) {
            onResult(null, "未识别到快递单号、取件码或发货信息")
            return
        }
        viewModelScope.launch {
            val saved = withContext(Dispatchers.IO) {
                repository.upsertCapturedParcel(parsed)
            }
            val summary = buildString {
                append(parsed.platform.label)
                if (!parsed.pickupCode.isNullOrBlank()) append(" · 取件码 ${parsed.pickupCode}")
                else if (parsed.trackingNo.isNotBlank()) append(" · ${parsed.trackingNo}")
            }
            NotificationCaptureStore.recordCapture(getApplication(), summary)
            refreshNotificationStatus()
            val detail = buildString {
                append("已录入 ${parsed.platform.label}")
                if (!parsed.pickupCode.isNullOrBlank()) append(" · 取件码 ${parsed.pickupCode}")
                else if (parsed.trackingNo.isNotBlank()) append(" · 单号 ${parsed.trackingNo}")
            }
            onResult(saved, detail)
        }
    }

    fun autoEnrichOrder(
        order: Order,
        force: Boolean = false,
        onResult: (Boolean, String) -> Unit = { _, _ -> },
    ) {
        viewModelScope.launch {
            val result = enrichOrder(order, force) ?: return@launch
            onResult(result.first, result.second)
        }
    }

    /** 按单号查询取件码；若指定订单或能按单号匹配订单，则把查询结果合并回商品物流信息。 */
    fun queryPickupCode(
        trackingNo: String,
        carrierName: String = "",
        targetOrderId: String? = null,
        onResult: (PickupCodeLookupUiResult) -> Unit,
    ) {
        val cleanTracking = trackingNo.trim()
        if (cleanTracking.length < 6) {
            onResult(PickupCodeLookupUiResult(false, "请输入有效的运单号", trackingNo = cleanTracking))
            return
        }
        val config = localSettingsState.value.trackingConfig
        if (!config.isConfigured()) {
            onResult(PickupCodeLookupUiResult(false, "请先在设置中配置快递100或快递鸟 API", trackingNo = cleanTracking))
            return
        }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    ExpressTrackingClient.query(config, carrierName.trim(), cleanTracking)
                }.getOrElse { error ->
                    ExpressQueryResult(false, errorMessage = error.message ?: "取件码查询失败")
                }
            }
            val shipment = result.shipment
            if (!result.success || shipment == null) {
                onResult(
                    PickupCodeLookupUiResult(
                        success = false,
                        message = result.errorMessage ?: "取件码查询失败",
                        carrierName = carrierName.trim(),
                        trackingNo = cleanTracking,
                    ),
                )
                return@launch
            }

            val linked = withContext(Dispatchers.IO) {
                val candidate = targetOrderId?.let(repository::findOrderById)
                    ?: repository.snapshotOrders().firstOrNull {
                        it.shipment?.trackingNo.equals(cleanTracking, ignoreCase = true)
                    }
                val matchingCandidate = candidate?.takeIf {
                    it.shipment?.trackingNo.equals(cleanTracking, ignoreCase = true)
                }
                val saved = matchingCandidate?.let {
                    repository.updateOrderShipment(it.id, shipment, result.suggestedStatus)
                } == true
                matchingCandidate to saved
            }
            val pickupCode = shipment.pickupCode
            val message = when {
                pickupCode.isNullOrBlank() && linked.second -> "查询成功，但轨迹中暂未包含取件码；已更新商品物流"
                pickupCode.isNullOrBlank() -> "查询成功，但轨迹中暂未包含取件码"
                linked.second -> "已获取取件码并写回商品信息"
                else -> "已获取取件码"
            }
            onResult(
                PickupCodeLookupUiResult(
                    success = true,
                    message = message,
                    carrierName = shipment.displayCarrier ?: carrierName.trim(),
                    trackingNo = shipment.trackingNo.ifBlank { cleanTracking },
                    pickupCode = pickupCode,
                    pickupStation = shipment.pickupStation,
                    latestEvent = shipment.events.firstOrNull()?.description,
                    linkedOrderTitle = linked.first?.title?.takeIf { linked.second },
                ),
            )
        }
    }

    private suspend fun enrichOrder(order: Order, force: Boolean): Pair<Boolean, String>? {
        if (order.isDemo || order.status == OrderStatus.CANCELED) return null
        if (order.id in enrichingOrderIdsFlow.value) return null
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
            var updated = false
            var message = "暂未获取到新的详情或物流"
            var queriedTrackingNo: String? = null
            var apiUpdated = false
            var currentOrder = withContext(Dispatchers.IO) { repository.findOrderById(order.id) } ?: return null
            if (!canQueryPlatform && (!config.isConfigured() || currentOrder.shipment?.trackingNo.isNullOrBlank())) {
                return false to "OPEN_WEB_FALLBACK"
            }

            suspend fun refreshApi(candidate: Order): Boolean {
                val trackingNo = candidate.shipment?.trackingNo.orEmpty().trim()
                if (!config.isConfigured() || trackingNo.isBlank() || trackingNo == queriedTrackingNo) return false
                queriedTrackingNo = trackingNo
                val carrierName = candidate.shipment?.company.orEmpty()
                val carrierKey = ExpressCarrierDetector.detect(carrierName, trackingNo)?.kuaidi100Code
                    ?: carrierName.trim().lowercase(java.util.Locale.ROOT)
                val result = trackingRequests.query("${config.hashCode()}:$carrierKey:${trackingNo.uppercase(java.util.Locale.ROOT)}") {
                    try {
                        ExpressTrackingClient.query(config, candidate.shipment?.company.orEmpty(), trackingNo)
                    } catch (error: Exception) {
                        if (error is CancellationException) throw error
                        ExpressQueryResult(false, errorMessage = error.message ?: "物流查询失败")
                    }
                }
                val shipment = result.shipment
                if (result.success && shipment != null) {
                    val saved = withContext(Dispatchers.IO) {
                        val latest = repository.findOrderById(order.id)
                        if (latest?.shipment?.trackingNo?.trim().equals(trackingNo, ignoreCase = true)) {
                            repository.updateOrderShipment(order.id, shipment, result.suggestedStatus)
                        } else false
                    }
                    if (saved) {
                        updated = true
                        message = shipment.events.firstOrNull()?.description ?: "已更新最新物流轨迹"
                    }
                    return saved
                }
                message = result.errorMessage ?: "物流查询失败"
                return false
            }

            // 缺少取件码时先让已连接平台补查，仍缺少时再用轨迹 API 兜底。
            val missingPickupCode = TrackingRefreshPolicy.needsPickupCodeLookup(currentOrder)
            if (force || (TrackingRefreshPolicy.needsTrackingRefresh(currentOrder) && !missingPickupCode)) {
                apiUpdated = refreshApi(currentOrder)
            }
            currentOrder = withContext(Dispatchers.IO) { repository.findOrderById(order.id) } ?: return null
            val remaining = repository.getOrderMissingInfo(currentOrder)
            val needsPickupCode = TrackingRefreshPolicy.needsPickupCodeLookup(currentOrder)
            val needsPickup = needsPickupCode ||
                (currentOrder.status == OrderStatus.PENDING_PICKUP && currentOrder.shipment?.pickupStation.isNullOrBlank())
            val needsLogistics = force || TrackingRefreshPolicy.needsTrackingRefresh(currentOrder) || remaining.needLogistics
            if (canQueryPlatform && (remaining.needAddress || remaining.needImage || needsPickup || (!apiUpdated && needsLogistics))) {
                val webResult = suspendCancellableCoroutine<Pair<Boolean, String>> { continuation ->
                    val cancel = syncManager.enrichOrderDetailsInBackground(
                        order = currentOrder,
                        refreshLogistics = needsPickup || (!apiUpdated && needsLogistics),
                    ) { webUpdated, _, webMessage, _ ->
                        if (continuation.isActive) continuation.resume(webUpdated to webMessage)
                    }
                    continuation.invokeOnCancellation { cancel() }
                }
                if (webResult.first) updated = true
                if (!apiUpdated) message = webResult.second
                currentOrder = withContext(Dispatchers.IO) { repository.findOrderById(order.id) } ?: return null
                // 网页超时不再禁止接口兜底；网页新补出的单号也能立即查询。
                if (!apiUpdated && (needsLogistics || TrackingRefreshPolicy.needsPickupCodeLookup(currentOrder))) {
                    if (refreshApi(currentOrder)) updated = true
                }
            }
            if (!apiUpdated && TrackingRefreshPolicy.needsPickupCodeLookup(currentOrder)) {
                if (refreshApi(currentOrder)) updated = true
            }
            return updated to message
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            return false to (error.message ?: "物流刷新失败，请稍后重试")
        } finally {
            enrichingOrderIdsFlow.update { it - order.id }
        }
    }

    fun refreshOrderTracking(
        order: Order,
        onResult: (Boolean, String) -> Unit,
    ) {
        autoEnrichOrder(order = order, force = true, onResult = onResult)
    }

    fun refreshAllShippingTracking(onResult: (String) -> Unit) {
        syncManager.syncAllConnectedNow(forceFull = false, prioritize = false)
        refreshShippingTracking(force = true, onResult = onResult)
    }

    private fun refreshShippingTracking(force: Boolean, onResult: ((String) -> Unit)? = null) {
        if (trackingRefreshJob?.isActive == true) {
            onResult?.invoke("正在刷新物流，请稍候")
            return
        }
        _isTrackingRefreshing.value = true
        trackingRefreshJob = viewModelScope.launch {
            try {
                // 直接读取已加载仓储，冷启动时界面中的 orders 可能仍是空列表。
                val targets = withContext(Dispatchers.IO) { TrackingRefreshPolicy.selectTargets(repository.snapshotOrders()) }
                if (targets.isEmpty()) {
                    onResult?.invoke("当前没有需要刷新物流的包裹")
                    return@launch
                }
                val results = targets.map { order -> async { enrichOrder(order, force) } }.awaitAll().filterNotNull()
                val succeeded = results.count { it.first }
                val failed = results.size - succeeded
                val failure = results.firstOrNull { !it.first }?.second?.takeUnless { it == "OPEN_WEB_FALLBACK" }
                val suffix = if (failed > 0) "，未更新 $failed 笔${failure?.let { "（$it）" }.orEmpty()}" else ""
                onResult?.invoke("物流刷新完成：成功 $succeeded 笔$suffix")
            } finally {
                _isTrackingRefreshing.value = false
            }
        }
    }

    suspend fun importCsv(csv: String, fromWebSync: Boolean = false): CsvImportResult = withContext(Dispatchers.IO) {
        repository.importCsv(csv, fromWebSync = fromWebSync)
    }

    suspend fun exportCsv(includeDemo: Boolean = false): String = withContext(Dispatchers.IO) {
        repository.exportCsv(includeDemo = includeDemo)
    }

    fun saveOrder(order: Order, onComplete: (Boolean) -> Unit) {
        viewModelScope.launch {
            val saved = withContext(Dispatchers.IO) { repository.saveOrder(order) }
            onComplete(saved)
        }
    }

    /** 导入截图识别出的订单：若本机已有同订单号或同运单号订单则自动合并补全，并按需刷新快递轨迹 */
    fun importScreenshotOrder(order: Order, onComplete: (Order?, Boolean) -> Unit) {
        viewModelScope.launch {
            val (savedOrder, mergedExisting) = withContext(Dispatchers.IO) {
                repository.ensureLoaded()
                val currentOrders = repository.snapshotOrders()
                val orderNo = order.displayOrderNumber()
                val trackNo = order.shipment?.trackingNo.orEmpty().trim()
                val existing = currentOrders.firstOrNull { candidate ->
                    candidate.id == order.id ||
                        (orderNo.isNotBlank() && !orderNo.startsWith("SHOT-") && !orderNo.startsWith("TRACK-") &&
                            candidate.platform == order.platform && candidate.displayOrderNumber() == orderNo) ||
                        (trackNo.isNotBlank() && candidate.shipment?.trackingNo.equals(trackNo, ignoreCase = true))
                }
                if (existing != null) {
                    val mergedItems = existing.items.mapIndexed { idx, item ->
                        if (idx == 0) {
                            val incomingItem = order.items.firstOrNull()
                            item.copy(
                                variant = item.variant?.takeIf(String::isNotBlank) ?: incomingItem?.variant,
                                imageUrl = item.imageUrl?.takeIf(String::isNotBlank) ?: incomingItem?.imageUrl,
                            )
                        } else {
                            item
                        }
                    }.ifEmpty { order.items }
                    val mergedEvents = (order.shipment?.events.orEmpty() + existing.shipment?.events.orEmpty())
                        .distinctBy { it.description.trim() }
                        .sortedByDescending { it.occurredAt }
                    val mergedShipment = if (existing.shipment != null || order.shipment != null) {
                        val base = existing.shipment
                        val inc = order.shipment
                        com.example.shoppinghub.data.model.Shipment(
                            company = base?.displayCarrier ?: inc?.displayCarrier ?: com.example.shoppinghub.data.model.PLACEHOLDER_CARRIER,
                            trackingNo = base?.trackingNo?.ifBlank { null } ?: inc?.trackingNo.orEmpty(),
                            state = order.status.label,
                            eta = base?.eta ?: inc?.eta,
                            events = mergedEvents,
                            pickupCode = base?.pickupCode ?: inc?.pickupCode,
                            pickupStation = base?.pickupStation ?: inc?.pickupStation,
                        )
                    } else {
                        null
                    }
                    val merged = existing.copy(
                        platform = if (existing.platform == ShoppingPlatform.OTHER && order.platform != ShoppingPlatform.OTHER) {
                            order.platform
                        } else {
                            existing.platform
                        },
                        title = if (existing.title.contains("包裹")) order.title else existing.title,
                        items = mergedItems,
                        totalAmountFen = if (existing.totalAmountFen > 0L) existing.totalAmountFen else order.totalAmountFen,
                        status = when {
                            order.status.isRefundedOrCanceled -> order.status
                            existing.status.isRefundedOrCanceled -> existing.status
                            existing.status == OrderStatus.DELIVERED -> OrderStatus.DELIVERED
                            else -> order.status
                        },
                        shipment = mergedShipment,
                        shippingAddress = existing.shippingAddress ?: order.shippingAddress,
                        isDemo = false,
                    )
                    if (repository.saveOrder(merged)) merged to true else null to false
                } else {
                    if (repository.saveOrder(order)) order to false else null to false
                }
            }
            onComplete(savedOrder, mergedExisting)
            val trackingNo = savedOrder?.shipment?.trackingNo.orEmpty().trim()
            if (savedOrder != null && trackingNo.isNotBlank() && localSettingsState.value.trackingConfig.isConfigured()) {
                autoEnrichOrder(savedOrder, force = false)
            }
        }
    }

    fun updateOrderStatus(
        orderId: String,
        newStatus: OrderStatus,
        eventDescription: String? = null,
        location: String? = null,
        onComplete: (Boolean) -> Unit,
    ) {
        viewModelScope.launch {
            val updated = withContext(Dispatchers.IO) {
                repository.updateOrderStatus(orderId, newStatus, eventDescription, location)
            }
            onComplete(updated)
        }
    }

    fun deleteOrder(orderId: String, onComplete: (Boolean) -> Unit) {
        viewModelScope.launch {
            val removed = withContext(Dispatchers.IO) { repository.deleteOrder(orderId) }
            onComplete(removed)
        }
    }

    private fun loadInitialSettings(app: Application): LocalSettingsUiState = LocalSettingsUiState(
        notificationCaptureEnabled = NotificationCaptureStore.isEnabled(app),
        notificationPermissionGranted = NotificationCaptureStore.isSystemPermissionGranted(app),
        lastNotificationCapture = NotificationCaptureStore.lastCaptureSummary(app),
        accessibilityCaptureEnabled = AccessibilityCaptureStore.isEnabled(app),
        accessibilityServiceEnabled = AccessibilityCaptureStore.isSystemServiceEnabled(app),
        lastAccessibilityCapture = AccessibilityCaptureStore.lastCaptureSummary(app),
        accessibilityCaptureCount = AccessibilityCaptureStore.captureCount(app),
        trackingConfig = ExpressTrackingConfigStore.load(app),
        orderMaxAgeDays = PlatformSessionStore.orderMaxAgeDays(app),
        orderMaxCount = PlatformSessionStore.orderMaxCount(app),
    )

    private companion object {
        const val AUTO_ENRICH_COOLDOWN_MS = 60_000L
        const val RESUME_TRACKING_DEBOUNCE_MS = 10_000L
    }
}
