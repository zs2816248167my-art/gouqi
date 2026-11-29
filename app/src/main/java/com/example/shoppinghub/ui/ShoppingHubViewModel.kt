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
import com.example.shoppinghub.data.tracking.ExpressTrackingConfig
import com.example.shoppinghub.data.tracking.ExpressTrackingConfigStore
import com.example.shoppinghub.data.tracking.NotificationCaptureStore
import com.example.shoppinghub.data.tracking.ParcelMessageParser
import com.example.shoppinghub.service.BackgroundOrderSyncManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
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
        if (order.status == OrderStatus.CANCELED || order.isDemo) return
        if (order.id in enrichingOrderIdsFlow.value) return

        val now = System.currentTimeMillis()
        if (!force) {
            val lastAt = lastAutoEnrichAtMs[order.id] ?: 0L
            if (now - lastAt < AUTO_ENRICH_COOLDOWN_MS) return
        }

        val initialMissing = repository.getOrderMissingInfo(order)
        val hasTrackingNo = !order.shipment?.trackingNo.isNullOrBlank()
        val config = localSettingsState.value.trackingConfig
        val canQueryApi = hasTrackingNo && config.isConfigured()
        val canQueryPlatform = order.platform in ShoppingPlatform.syncablePlatforms &&
            order.platform != ShoppingPlatform.DOUYIN &&
            order.platform in syncManager.state.value.connectedPlatforms &&
            !order.displayOrderNumber().startsWith("AUTO-") &&
            !order.displayOrderNumber().startsWith("TRACK-") &&
            !order.displayOrderNumber().startsWith("PICKUP-")

        val shouldAutoRun = initialMissing.hasAnyMissing || (!order.status.isTerminal && canQueryApi)
        if (!force && !shouldAutoRun) return
        if (!force && !canQueryApi && !canQueryPlatform) return

        if (force && !canQueryApi && !canQueryPlatform) {
            onResult(false, "OPEN_WEB_FALLBACK")
            return
        }

        lastAutoEnrichAtMs[order.id] = now
        enrichingOrderIdsFlow.update { it + order.id }

        viewModelScope.launch {
            try {
                var anyUpdated = false
                var latestDetailMsg: String? = null
                var apiErrorMsg: String? = null

                if (canQueryApi) {
                    val trackingNo = order.shipment?.trackingNo.orEmpty().trim()
                    val apiRes = withContext(Dispatchers.IO) {
                        ExpressTrackingClient.query(
                            config = config,
                            carrierName = order.shipment?.company.orEmpty(),
                            trackingNo = trackingNo,
                        )
                    }
                    if (apiRes.success && apiRes.shipment != null) {
                        withContext(Dispatchers.IO) {
                            repository.updateOrderShipment(order.id, apiRes.shipment, apiRes.suggestedStatus)
                        }
                        anyUpdated = true
                        latestDetailMsg = apiRes.shipment.events.firstOrNull()?.description ?: "已更新最新物流轨迹"
                    } else {
                        apiErrorMsg = apiRes.errorMessage
                    }
                }

                val currentOrder = withContext(Dispatchers.IO) {
                    repository.findOrderById(order.id) ?: order
                }
                val remainingMissing = repository.getOrderMissingInfo(currentOrder)
                if (canQueryPlatform && (remainingMissing.hasAnyMissing || (force && !anyUpdated))) {
                    val (webUpdated, webMsg) = suspendCancellableCoroutine<Pair<Boolean, String>> { cont ->
                        syncManager.enrichOrderDetailsInBackground(currentOrder) { updated, msg ->
                            if (cont.isActive) cont.resume(updated to msg)
                        }
                    }
                    if (webUpdated) {
                        anyUpdated = true
                        latestDetailMsg = webMsg
                        // 若从平台刚补全出运单号且已配置快递 API，立即补查一次实时物流节点
                        val afterWebOrder = withContext(Dispatchers.IO) { repository.findOrderById(order.id) }
                        val newTrackNo = afterWebOrder?.shipment?.trackingNo.orEmpty().trim()
                        if (config.isConfigured() &&
                            newTrackNo.isNotBlank() &&
                            afterWebOrder?.shipment?.events.isNullOrEmpty()
                        ) {
                            val secondApi = withContext(Dispatchers.IO) {
                                ExpressTrackingClient.query(
                                    config = config,
                                    carrierName = afterWebOrder?.shipment?.company.orEmpty(),
                                    trackingNo = newTrackNo,
                                )
                            }
                            if (secondApi.success && secondApi.shipment != null) {
                                withContext(Dispatchers.IO) {
                                    repository.updateOrderShipment(order.id, secondApi.shipment, secondApi.suggestedStatus)
                                }
                                latestDetailMsg = secondApi.shipment.events.firstOrNull()?.description ?: latestDetailMsg
                            }
                        }
                    } else if (latestDetailMsg == null) {
                        latestDetailMsg = webMsg
                    }
                }

                if (anyUpdated) {
                    onResult(true, latestDetailMsg ?: "已自动更新订单详情与物流轨迹")
                } else {
                    val fallbackMsg = apiErrorMsg ?: latestDetailMsg ?: if (force) "OPEN_WEB_FALLBACK" else "暂无更多可补全信息"
                    onResult(false, fallbackMsg)
                }
            } finally {
                enrichingOrderIdsFlow.update { it - order.id }
            }
        }
    }

    fun refreshOrderTracking(
        order: Order,
        onResult: (Boolean, String) -> Unit,
    ) {
        autoEnrichOrder(order = order, force = true, onResult = onResult)
    }

    fun refreshAllShippingTracking(onResult: (String) -> Unit) {
        val config = localSettingsState.value.trackingConfig
        val connectedPlatforms = syncManager.state.value.connectedPlatforms
        val targets = uiState.value.orders.filter {
            it.status != OrderStatus.DELIVERED && !it.shipment?.trackingNo.isNullOrBlank()
        }

        if (connectedPlatforms.isNotEmpty()) {
            syncManager.syncAllConnectedNow(forceFull = false, prioritize = true)
        }

        if (!config.isConfigured()) {
            val msg = if (connectedPlatforms.isNotEmpty()) {
                "正在从已连接的购物平台同步最新物流与地址…"
            } else {
                "请先连接购物平台网页同步，或点击具体订单使用实时查件"
            }
            onResult(msg)
            return
        }
        if (targets.isEmpty()) {
            val msg = if (connectedPlatforms.isNotEmpty()) {
                "已触发平台同步；当前暂无含运单号的 API 待刷新包裹"
            } else {
                "当前没有待签收且含运单号的在途包裹"
            }
            onResult(msg)
            return
        }
        viewModelScope.launch {
            var successCount = 0
            var failCount = 0
            var firstError: String? = null
            withContext(Dispatchers.IO) {
                targets.forEach { order ->
                    val trackingNo = order.shipment?.trackingNo.orEmpty()
                    val result = ExpressTrackingClient.query(
                        config = config,
                        carrierName = order.shipment?.company.orEmpty(),
                        trackingNo = trackingNo,
                    )
                    if (result.success && result.shipment != null) {
                        repository.updateOrderShipment(order.id, result.shipment, result.suggestedStatus)
                        successCount++
                    } else {
                        failCount++
                        if (firstError == null && !result.errorMessage.isNullOrBlank()) {
                            firstError = result.errorMessage
                        }
                    }
                }
            }
            val failNote = if (failCount > 0) {
                val reason = firstError?.let { "（$it）" }.orEmpty()
                "，失败 $failCount 笔$reason"
            } else {
                ""
            }
            onResult("物流刷新完成：成功 $successCount 笔$failNote")
        }
    }

    suspend fun importCsv(csv: String, fromWebSync: Boolean = false): CsvImportResult = withContext(Dispatchers.IO) {
        repository.importCsv(csv, fromWebSync = fromWebSync)
    }

    suspend fun exportCsv(includeDemo: Boolean = false): String = withContext(Dispatchers.IO) {
        repository.exportCsv(includeDemo = includeDemo)
    }

    fun saveOrder(order: Order, onComplete: () -> Unit) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { repository.saveOrder(order) }
            onComplete()
        }
    }

    /** 导入截图识别出的订单：若本机已有同订单号或同运单号订单则自动合并补全，并按需刷新快递轨迹 */
    fun importScreenshotOrder(order: Order, onComplete: (Order, Boolean) -> Unit) {
        viewModelScope.launch {
            val (savedOrder, mergedExisting) = withContext(Dispatchers.IO) {
                repository.ensureLoaded()
                val currentOrders = uiState.value.orders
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
                        status = if (existing.status == OrderStatus.DELIVERED) OrderStatus.DELIVERED else order.status,
                        shipment = mergedShipment,
                        shippingAddress = existing.shippingAddress ?: order.shippingAddress,
                        isDemo = false,
                    )
                    repository.saveOrder(merged)
                    merged to true
                } else {
                    repository.saveOrder(order)
                    order to false
                }
            }
            onComplete(savedOrder, mergedExisting)
            val trackingNo = savedOrder.shipment?.trackingNo.orEmpty().trim()
            if (trackingNo.isNotBlank() && localSettingsState.value.trackingConfig.isConfigured()) {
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
    }
}
