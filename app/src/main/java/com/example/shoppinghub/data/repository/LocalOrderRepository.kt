package com.example.shoppinghub.data.repository

import android.content.Context
import com.example.shoppinghub.data.capture.CapturedCheckoutOrder
import com.example.shoppinghub.data.importer.CsvImportResult
import com.example.shoppinghub.data.importer.OrderCsvImporter
import com.example.shoppinghub.data.integration.WebOrderPageParser
import com.example.shoppinghub.data.integration.WebSyncPayloadDecoder
import com.example.shoppinghub.data.integration.PlatformSnapshotEvidence
import com.example.shoppinghub.data.model.Order
import com.example.shoppinghub.data.model.OrderItem
import com.example.shoppinghub.data.model.OrderStatus
import com.example.shoppinghub.data.model.PLACEHOLDER_CARRIER
import com.example.shoppinghub.data.model.Shipment
import com.example.shoppinghub.data.model.ShipmentEvent
import com.example.shoppinghub.data.model.ShoppingPlatform
import com.example.shoppinghub.data.tracking.CapturedParcel
import com.example.shoppinghub.data.tracking.ExpressCarrierDetector
import com.example.shoppinghub.data.tracking.ParcelMessageParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Duration
import java.time.Instant
import java.time.LocalDate

data class OrderDetailPatch(
    val orderNumber: String,
    val title: String? = null,
    val shippingAddress: String? = null,
    val carrier: String? = null,
    val trackingNo: String? = null,
    val variant: String? = null,
    val imageUrl: String? = null,
    val pickupCode: String? = null,
    val pickupStation: String? = null,
    val events: List<ShipmentEvent> = emptyList(),
    val etaHint: String? = null,
)

data class OrderMissingInfo(
    val needAddress: Boolean,
    val needTrackingNo: Boolean,
    val needEvents: Boolean,
    val needImage: Boolean,
) {
    val needLogistics: Boolean get() = needTrackingNo || needEvents
    val hasAnyMissing: Boolean get() = needAddress || needLogistics || needImage
}

class LocalOrderRepository internal constructor(
    private val storageFile: File,
    private val legacyJsonProvider: () -> String? = { null },
    private val legacyJsonCleaner: () -> Unit = {},
    private val seedDemoOrders: () -> List<Order> = { emptyList() },
    asyncPreload: Boolean = true,
    private val readOrdersOverride: (() -> List<Order>?)? = null,
    private val writeOrdersOverride: ((List<Order>) -> Unit)? = null,
) : OrderRepository {

    constructor(context: Context) : this(
        storageFile = File(context.applicationContext.filesDir, STORAGE_FILE_NAME),
        legacyJsonProvider = {
            context.applicationContext
                .getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
                .getString(KEY_ORDERS, null)
        },
        legacyJsonCleaner = {
            context.applicationContext
                .getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
                .edit()
                .remove(KEY_ORDERS)
                .apply()
        },
        asyncPreload = true,
    )

    private val lock = Any()
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile
    private var loaded = false
    private val orders = MutableStateFlow<List<Order>>(emptyList())
    // 与订单写入同一份存储，避免进程中断后归属与订单内容不一致。空账号表示待重新认领的旧同步记录。
    private val platformOrderAccounts = mutableMapOf<String, String>()
    private val localOnlyOrderIds = mutableSetOf<String>()
    private val deletedPlatformOrderIds = mutableSetOf<String>()
    private val deletedTrackingNumbers = mutableSetOf<String>()

    init {
        if (asyncPreload) {
            ioScope.launch { ensureLoaded() }
        } else {
            ensureLoaded()
        }
    }

    override fun observeOrders(): Flow<List<Order>> = orders

    override suspend fun refresh() {
        ensureLoaded()
    }

    fun ensureLoaded() = synchronized(lock) {
        ensureLoadedLocked()
    }

    /** 无锁只读检查仓储是否已完成首次磁盘加载，供冷启动屏决定是否结束等待。 */
    fun isInitialLoaded(): Boolean = loaded

    fun importCsv(
        csv: String,
        fromWebSync: Boolean = false,
        syncAccountKey: String? = null,
    ): CsvImportResult = synchronized(lock) {
        ensureLoadedLocked()
        val result = OrderCsvImporter.parse(csv)
        val current = orders.value.associateByTo(linkedMapOf()) { it.id }
        var updatedCount = 0
        var terminalUpdated = false
        result.terminalOrders.forEach { incoming ->
            val existing = current[incoming.id] ?: return@forEach
            if (existing.platform != incoming.platform) return@forEach
            if (fromWebSync) {
                if (incoming.id in localOnlyOrderIds) return@forEach
                val incomingAccount = syncAccountKey?.takeIf(String::isNotBlank)
                val existingAccount = platformOrderAccounts[incoming.id].orEmpty()
                if (incomingAccount != null && existingAccount.isNotBlank() && existingAccount != incomingAccount) {
                    return@forEach
                }
            }
            val updatedExisting = existing.copy(
                status = incoming.status,
                shipment = existing.shipment?.copy(state = incoming.status.label),
            )
            if (updatedExisting != existing) {
                current[incoming.id] = updatedExisting
                updatedCount++
                terminalUpdated = true
            }
        }
        result.orders.forEach { incoming ->
            // 用户主动导入或平台再次明确返回订单，允许恢复此前删除的记录。
            deletedPlatformOrderIds.remove(incoming.id)
            incoming.shipment?.trackingNo?.takeIf(String::isNotBlank)?.let {
                deletedTrackingNumbers.remove(trackingIdentity(incoming.platform, it))
            }
            if (fromWebSync) {
                if (incoming.id !in localOnlyOrderIds) {
                    val account = syncAccountKey?.takeIf(String::isNotBlank)
                    if (account != null || incoming.id !in platformOrderAccounts) {
                        platformOrderAccounts[incoming.id] = account.orEmpty()
                    }
                }
            } else {
                localOnlyOrderIds += incoming.id
                platformOrderAccounts.remove(incoming.id)
            }
            val incomingTrackNo = incoming.shipment?.trackingNo?.trim().orEmpty()
            val tempTrackOrder = if (
                !incoming.id.contains("-TRACK-") &&
                !incoming.id.contains("-PICKUP-") &&
                incomingTrackNo.isNotEmpty()
            ) {
                current.values.firstOrNull { candidate ->
                    candidate.id != incoming.id &&
                        candidate.id.startsWith("ORDER-") &&
                        candidate.id.contains("-TRACK-") &&
                        candidate.shipment?.trackingNo.equals(incomingTrackNo, ignoreCase = true)
                }?.also { current.remove(it.id) }
            } else {
                null
            }

            val tempAutoOrder = if (
                !incoming.id.contains("-AUTO-") &&
                !incoming.id.contains("-TRACK-") &&
                !incoming.id.contains("-PICKUP-")
            ) {
                current.values.firstOrNull { candidate ->
                    candidate.id != incoming.id &&
                        candidate.platform == incoming.platform &&
                        candidate.id.startsWith("ORDER-${incoming.platform.name}-AUTO-") &&
                        Duration.between(candidate.createdAt, incoming.createdAt).abs().toHours() <= 24 &&
                        (
                            (incoming.totalAmountFen > 0L && candidate.totalAmountFen == incoming.totalAmountFen) ||
                                isTitleRelated(candidate.title, incoming.title)
                            )
                }?.also { current.remove(it.id) }
            } else {
                null
            }

            val existing = current[incoming.id]
            val mergedPrev = existing ?: tempAutoOrder
            current[incoming.id] = if (mergedPrev == null && tempTrackOrder == null) {
                incoming
            } else {
                if (existing != null) updatedCount++
                val mergedItems = if (mergedPrev != null) {
                    incoming.items.mapIndexed { idx, item ->
                        val prevItem = mergedPrev.items.getOrNull(idx)
                        val existingImg = prevItem?.imageUrl
                        val existingVariant = prevItem?.variant
                        val preferredImg = when {
                            item.imageUrl?.startsWith("https://", ignoreCase = true) == true &&
                                !item.imageUrl.contains(".avif", ignoreCase = true) &&
                                !item.imageUrl.contains(".dpg", ignoreCase = true) -> item.imageUrl
                            item.imageUrl?.startsWith("https://", ignoreCase = true) == true &&
                                (existingImg.isNullOrBlank() || existingImg.startsWith("file://", ignoreCase = true) ||
                                    existingImg.contains(".avif", ignoreCase = true) || existingImg.contains(".dpg", ignoreCase = true)) -> item.imageUrl
                            item.imageUrl.isNullOrBlank() && !existingImg.isNullOrBlank() -> existingImg
                            else -> item.imageUrl ?: existingImg
                        }
                        item.copy(
                            imageUrl = preferredImg,
                            variant = if (item.variant.isNullOrBlank() && !existingVariant.isNullOrBlank()) existingVariant else item.variant,
                        )
                    }
                } else {
                    incoming.items
                }
                val baseExistingShipment = mergeShipment(
                    mergeShipment(tempTrackOrder?.shipment, tempAutoOrder?.shipment),
                    existing?.shipment,
                )
                val mergedShipment = mergeShipment(baseExistingShipment, incoming.shipment)
                val baseStatus = existing?.status ?: tempTrackOrder?.status ?: tempAutoOrder?.status
                val preserveDelivered = fromWebSync &&
                    baseStatus == OrderStatus.DELIVERED &&
                    incoming.status == OrderStatus.SHIPPING
                val resolvedStatus = if (preserveDelivered) OrderStatus.DELIVERED else incoming.status
                val resolvedShipment = if (preserveDelivered && mergedShipment != null) {
                    mergedShipment.copy(
                        state = OrderStatus.DELIVERED.label,
                        pickupCode = baseExistingShipment?.pickupCode,
                    )
                } else {
                    mergedShipment
                }
                val resolvedCreatedAt = if (
                    fromWebSync &&
                    mergedPrev != null &&
                    !mergedPrev.isDemo &&
                    incoming.createdAt.isAfter(mergedPrev.createdAt)
                ) {
                    mergedPrev.createdAt
                } else {
                    incoming.createdAt
                }
                incoming.copy(
                    items = mergedItems,
                    status = resolvedStatus,
                    createdAt = resolvedCreatedAt,
                    shipment = resolvedShipment,
                    shippingAddress = incoming.shippingAddress ?: mergedPrev?.shippingAddress,
                    isDemo = (mergedPrev?.isDemo ?: false) && incoming.isDemo,
                )
            }
        }
        if (fromWebSync) {
            val sharedJdImages = current.values.asSequence()
                .filter { it.platform == ShoppingPlatform.JD }
                .flatMap { order ->
                    order.items.asSequence().mapNotNull { item ->
                        item.imageUrl?.trim()?.takeIf(String::isNotEmpty)?.let { it to item.title }
                    }
                }
                .groupBy({ it.first }, { it.second })
                .filterValues { titles -> titles.distinct().size > 1 }
                .keys
            if (sharedJdImages.isNotEmpty()) {
                current.entries.toList().forEach { (orderId, order) ->
                    if (order.platform == ShoppingPlatform.JD) {
                        val cleanedItems = order.items.map { item ->
                            if (item.imageUrl?.let(sharedJdImages::contains) == true) item.copy(imageUrl = null) else item
                        }
                        if (cleanedItems != order.items) current[orderId] = order.copy(items = cleanedItems)
                    }
                }
            }
        }
        val updated = current.values.map(::resolveOrderShipment).sortedByDescending(Order::createdAt)
        if (result.orders.isNotEmpty() || terminalUpdated) {
            orders.value = updated
            saveOrders(updated)
        }
        result.copy(orders = result.orders, updatedCount = updatedCount)
    }

    fun exportCsv(includeDemo: Boolean = false): String = synchronized(lock) {
        ensureLoadedLocked()
        val target = if (includeDemo) orders.value else orders.value.filterNot(Order::isDemo)
        OrderCsvImporter.export(target)
    }

    fun saveOrder(order: Order): Boolean = synchronized(lock) {
        ensureLoadedLocked()
        val existing = orders.value.firstOrNull { it.id == order.id }
        if (existing == null && order.status.isRefundedOrCanceled) return@synchronized false

        // 编辑已归属账号的平台订单时保留来源，确保后续仍能跟随平台删除。
        if (existing?.platform != order.platform || platformOrderAccounts[order.id].isNullOrBlank()) {
            localOnlyOrderIds += order.id
            platformOrderAccounts.remove(order.id)
        }
        deletedPlatformOrderIds.remove(order.id)
        order.shipment?.trackingNo?.takeIf(String::isNotBlank)?.let {
            deletedTrackingNumbers.remove(trackingIdentity(order.platform, it))
        }
        val updated = (orders.value.filterNot { it.id == order.id } + order)
            .sortedByDescending(Order::createdAt)
        orders.value = updated
        saveOrders(updated)
        true
    }

    fun updateOrderStatus(
        orderId: String,
        newStatus: OrderStatus,
        eventDescription: String? = null,
        location: String? = null,
    ): Boolean = synchronized(lock) {
        ensureLoadedLocked()
        val existing = orders.value.firstOrNull { it.id == orderId } ?: return@synchronized false
        val returningToShipping = existing.status == OrderStatus.PENDING_PICKUP && newStatus == OrderStatus.SHIPPING
        val note = eventDescription?.trim()?.takeIf(String::isNotEmpty)
            ?: when {
                newStatus == OrderStatus.DELIVERED -> "用户确认已取件，本人签收"
                returningToShipping -> MANUAL_SHIPPING_STATUS_EVENT
                else -> null
            }
        val updatedEvents = if (note != null) {
            (existing.shipment?.events.orEmpty() + ShipmentEvent(
                description = note,
                location = location?.trim()?.takeIf(String::isNotEmpty),
                occurredAt = Instant.now(),
            )).distinctBy { it.occurredAt to it.description }
                .sortedByDescending(ShipmentEvent::occurredAt)
        } else {
            existing.shipment?.events.orEmpty()
        }
        val updatedShipment = if (existing.shipment != null || note != null) {
            Shipment(
                company = existing.shipment?.displayCarrier ?: PLACEHOLDER_CARRIER,
                trackingNo = existing.shipment?.trackingNo.orEmpty(),
                state = newStatus.label,
                eta = existing.shipment?.eta,
                events = updatedEvents,
                pickupCode = if (newStatus == OrderStatus.DELIVERED || returningToShipping) null else existing.shipment?.pickupCode,
                pickupStation = existing.shipment?.pickupStation,
            )
        } else {
            null
        }
        val updatedOrder = existing.copy(
            status = newStatus,
            shipment = updatedShipment,
            isDemo = false,
        )
        val updated = (orders.value.filterNot { it.id == orderId } + updatedOrder)
            .sortedByDescending(Order::createdAt)
        orders.value = updated
        saveOrders(updated)
        true
    }

    fun updateOrderShipment(
        orderId: String,
        shipment: Shipment,
        newStatus: OrderStatus? = null,
    ): Boolean = synchronized(lock) {
        ensureLoadedLocked()
        val existing = orders.value.firstOrNull { it.id == orderId } ?: return@synchronized false
        val mergedShipment = mergeShipment(existing.shipment, shipment) ?: shipment
        val resolvedStatus = ParcelMessageParser.resolveShipmentStatus(
            newStatus ?: existing.status, mergedShipment.events, mergedShipment.pickupCode,
        )
        val updatedOrder = existing.copy(
            status = resolvedStatus,
            shipment = mergedShipment.copy(
                state = resolvedStatus.label,
                pickupCode = if (resolvedStatus == OrderStatus.DELIVERED) null else mergedShipment.pickupCode,
            ),
            isDemo = false,
        )
        val updated = (orders.value.filterNot { it.id == orderId } + updatedOrder)
            .sortedByDescending(Order::createdAt)
        orders.value = updated
        saveOrders(updated)
        true
    }

    fun upsertCapturedOrder(captured: CapturedCheckoutOrder): Order =
        upsertCapturedOrderWithMeta(captured).first

    fun upsertCapturedOrderWithMeta(captured: CapturedCheckoutOrder): Pair<Order, Boolean> = synchronized(lock) {
        ensureLoadedLocked()
        val current = orders.value.associateByTo(linkedMapOf()) { it.id }
        val normalizedOrderNo = captured.orderNumber?.trim()?.takeIf(String::isNotEmpty)
        val targetId = if (normalizedOrderNo != null) {
            "ORDER-${captured.platform.name}-$normalizedOrderNo"
        } else {
            "ORDER-${captured.platform.name}-AUTO-${captured.dedupeKey}"
        }

        var baseOrder = current[targetId]
        if (baseOrder == null && normalizedOrderNo != null) {
            val autoCandidate = current.values.firstOrNull { candidate ->
                candidate.platform == captured.platform &&
                    candidate.id.startsWith("ORDER-${captured.platform.name}-AUTO-") &&
                    Duration.between(candidate.createdAt, captured.createdAt).abs().toMinutes() <= 60 &&
                    (
                        (captured.totalAmountFen > 0L && candidate.totalAmountFen == captured.totalAmountFen) ||
                            isTitleRelated(candidate.title, captured.title) ||
                            candidate.title.endsWith("新购商品")
                        )
            }
            if (autoCandidate != null) {
                current.remove(autoCandidate.id)
                baseOrder = autoCandidate
            }
        } else if (baseOrder == null) {
            val recentTemp = current.values.firstOrNull { candidate ->
                candidate.platform == captured.platform &&
                    Duration.between(candidate.createdAt, captured.createdAt).abs().toMinutes() <= 3 &&
                    (
                        (captured.totalAmountFen > 0L && candidate.totalAmountFen == captured.totalAmountFen) ||
                            candidate.title.endsWith("新购商品") ||
                            isTitleRelated(candidate.title, captured.title)
                        )
            }
            if (recentTemp != null) {
                baseOrder = recentTemp
            }
        }

        if (baseOrder == null && captured.status.isRefundedOrCanceled) {
            return@synchronized Order(
                id = targetId,
                platform = captured.platform,
                title = captured.title,
                items = captured.items,
                totalAmountFen = captured.totalAmountFen,
                status = captured.status,
                createdAt = captured.createdAt,
                shippingAddress = captured.shippingAddress,
            ) to false
        }

        val isNewlyCreated = baseOrder == null
        val resolvedId = if (normalizedOrderNo != null) {
            targetId
        } else {
            baseOrder?.id ?: targetId
        }

        val incomingEvents = captured.events
        val incomingShipment = if (
            !captured.trackingNo.isNullOrBlank() ||
            !captured.pickupCode.isNullOrBlank() ||
            !captured.pickupStation.isNullOrBlank() ||
            incomingEvents.isNotEmpty() ||
            !captured.carrier.isNullOrBlank()
        ) {
            Shipment(
                company = captured.carrier?.takeIf { it.isNotBlank() } ?: PLACEHOLDER_CARRIER,
                trackingNo = captured.trackingNo.orEmpty(),
                state = captured.status.label,
                events = incomingEvents,
                pickupCode = captured.pickupCode,
                pickupStation = captured.pickupStation,
            )
        } else {
            null
        }
        val mergedShipment = mergeShipment(baseOrder?.shipment, incomingShipment)

        val isBaseAuthoritative = baseOrder != null &&
            !baseOrder.id.contains("-AUTO-") &&
            !baseOrder.id.contains("-TRACK-") &&
            !baseOrder.id.contains("-PICKUP-") &&
            !baseOrder.title.endsWith("新购商品") &&
            !baseOrder.title.startsWith("${captured.platform.label}订单 ") &&
            !baseOrder.title.endsWith("包裹") &&
            !baseOrder.title.contains("包裹（") &&
            (baseOrder.items.any { !it.imageUrl.isNullOrBlank() || !it.variant.isNullOrBlank() } || baseOrder.totalAmountFen > 0L)

        val mergedItems = if (baseOrder != null) {
            val incomingHasFallbackTitle = captured.title.endsWith("新购商品") || captured.title.startsWith("${captured.platform.label}订单 ")
            val sourceItems = if (isBaseAuthoritative || (incomingHasFallbackTitle && baseOrder.items.isNotEmpty() && !baseOrder.title.endsWith("新购商品"))) {
                baseOrder.items
            } else {
                captured.items
            }
            sourceItems.mapIndexed { idx, item ->
                val prev = baseOrder.items.getOrNull(idx)
                val incomingItem = captured.items.getOrNull(idx)
                val bestVariant = if (isBaseAuthoritative) {
                    item.variant?.takeIf { it.isNotBlank() } ?: incomingItem?.variant?.takeIf { it.isNotBlank() }
                } else {
                    item.variant?.takeIf { it.isNotBlank() } ?: prev?.variant
                }
                val bestImage = if (isBaseAuthoritative) {
                    item.imageUrl?.takeIf { it.isNotBlank() } ?: incomingItem?.imageUrl?.takeIf { it.isNotBlank() }
                } else {
                    when {
                        item.imageUrl?.startsWith("https://", ignoreCase = true) == true -> item.imageUrl
                        prev?.imageUrl?.startsWith("https://", ignoreCase = true) == true -> prev.imageUrl
                        else -> item.imageUrl?.takeIf { it.isNotBlank() } ?: prev?.imageUrl
                    }
                }
                item.copy(
                    variant = bestVariant,
                    imageUrl = bestImage,
                )
            }
        } else {
            captured.items
        }

        val resolvedTitle = when {
            isBaseAuthoritative -> baseOrder!!.title
            baseOrder != null &&
                !baseOrder.title.endsWith("新购商品") &&
                (captured.title.endsWith("新购商品") || captured.title.startsWith("${captured.platform.label}订单 ")) -> baseOrder.title
            else -> captured.title
        }
        val resolvedStatus = when {
            baseOrder?.status == OrderStatus.DELIVERED && captured.status != OrderStatus.AFTER_SALE -> OrderStatus.DELIVERED
            baseOrder?.status == OrderStatus.SHIPPING && captured.status == OrderStatus.TO_SHIP -> OrderStatus.SHIPPING
            else -> captured.status
        }
        val resolvedAmountFen = if (captured.totalAmountFen > 0L) captured.totalAmountFen else (baseOrder?.totalAmountFen ?: 0L)
        val resolvedCreatedAt = if (baseOrder != null && !baseOrder.isDemo && baseOrder.createdAt.isBefore(captured.createdAt)) {
            baseOrder.createdAt
        } else {
            captured.createdAt
        }

        val shipmentStatus = ParcelMessageParser.resolveShipmentStatus(
            resolvedStatus, mergedShipment?.events.orEmpty(), mergedShipment?.pickupCode,
        )
        val resultOrder = Order(
            id = resolvedId,
            platform = captured.platform,
            title = resolvedTitle,
            items = mergedItems,
            totalAmountFen = resolvedAmountFen,
            status = shipmentStatus,
            createdAt = resolvedCreatedAt,
            shipment = mergedShipment?.copy(
                state = shipmentStatus.label,
                pickupCode = if (shipmentStatus == OrderStatus.DELIVERED) null else mergedShipment.pickupCode,
            ),
            isDemo = false,
            shippingAddress = captured.shippingAddress ?: baseOrder?.shippingAddress,
        )

        if (resultOrder.id in deletedPlatformOrderIds) return@synchronized resultOrder to false
        current[resultOrder.id] = resultOrder
        val updated = current.values.sortedByDescending(Order::createdAt)
        orders.value = updated
        saveOrders(updated)
        resultOrder to isNewlyCreated
    }

    fun upsertCapturedParcel(parcel: CapturedParcel): Order = synchronized(lock) {
        ensureLoadedLocked()
        val now = Instant.now()
        val existing = when {
            parcel.trackingNo.isNotBlank() -> orders.value.firstOrNull {
                it.shipment?.trackingNo.equals(parcel.trackingNo, ignoreCase = true)
            } ?: findMatchingToShipOrderForParcel(parcel)
            else -> orders.value.firstOrNull {
                it.id == "ORDER-${parcel.platform.name}-PICKUP-${parcel.dedupeKey}" ||
                    (parcel.pickupCode != null && it.shipment?.pickupCode == parcel.pickupCode && it.platform == parcel.platform)
            } ?: findMatchingToShipOrderForParcel(parcel)
        }

        // 通知只有接收时间；人工确认已取件后，晚到的到站/运输通知不能成为新物流。
        if (existing?.status == OrderStatus.DELIVERED &&
            parcel.status in setOf(OrderStatus.SHIPPING, OrderStatus.PENDING_PICKUP) &&
            existing.shipment?.events.orEmpty().any { it.description.trim() in MANUAL_PICKUP_CONFIRMATIONS }
        ) return@synchronized existing

        val incomingEvent = ShipmentEvent(
            description = parcel.eventDescription,
            location = parcel.pickupStation,
            occurredAt = now,
        )
        val resultOrder = if (existing != null) {
            val mergedEvents = (existing.shipment?.events.orEmpty() + incomingEvent)
                .distinctBy { it.description }
                .sortedByDescending(ShipmentEvent::occurredAt)
            val baseStatus = if (existing.status == OrderStatus.DELIVERED && parcel.status != OrderStatus.AFTER_SALE) {
                OrderStatus.DELIVERED
            } else {
                parcel.status
            }
            val resolvedStatus = ParcelMessageParser.resolveShipmentStatus(
                baseStatus, mergedEvents, parcel.pickupCode ?: existing.shipment?.pickupCode,
            )
            existing.copy(
                status = resolvedStatus,
                shipment = Shipment(
                    company = parcel.carrier.takeUnless { it.isBlank() || it == PLACEHOLDER_CARRIER }
                        ?: existing.shipment?.displayCarrier
                        ?: PLACEHOLDER_CARRIER,
                    trackingNo = parcel.trackingNo.ifBlank { existing.shipment?.trackingNo.orEmpty() },
                    state = resolvedStatus.label,
                    eta = existing.shipment?.eta,
                    events = mergedEvents,
                    pickupCode = if (resolvedStatus == OrderStatus.DELIVERED) null else parcel.pickupCode ?: existing.shipment?.pickupCode,
                    pickupStation = parcel.pickupStation ?: existing.shipment?.pickupStation,
                ),
                isDemo = false,
            )
        } else {
            val targetId = if (parcel.trackingNo.isNotBlank()) {
                "ORDER-${parcel.platform.name}-TRACK-${parcel.trackingNo}"
            } else {
                "ORDER-${parcel.platform.name}-PICKUP-${parcel.dedupeKey}"
            }
            val resolvedStatus = ParcelMessageParser.resolveShipmentStatus(parcel.status, listOf(incomingEvent), parcel.pickupCode)
            Order(
                id = targetId,
                platform = parcel.platform,
                title = parcel.title,
                items = listOf(OrderItem(parcel.title)),
                totalAmountFen = 0L,
                status = resolvedStatus,
                createdAt = now,
                shipment = Shipment(
                    company = parcel.carrier,
                    trackingNo = parcel.trackingNo,
                    state = resolvedStatus.label,
                    events = listOf(incomingEvent),
                    pickupCode = if (resolvedStatus == OrderStatus.DELIVERED) null else parcel.pickupCode,
                    pickupStation = parcel.pickupStation,
                ),
                isDemo = false,
            )
        }

        if (resultOrder.id in deletedPlatformOrderIds ||
            (parcel.trackingNo.isNotBlank() && trackingIdentity(parcel.platform, parcel.trackingNo) in deletedTrackingNumbers)
        ) return@synchronized resultOrder
        val updated = (orders.value.filterNot { it.id == resultOrder.id } + resultOrder)
            .sortedByDescending(Order::createdAt)
        orders.value = updated
        saveOrders(updated)
        resultOrder
    }

    fun deleteOrder(orderId: String): Boolean = synchronized(lock) {
        ensureLoadedLocked()
        val updated = orders.value.filterNot { it.id == orderId }
        val removed = updated.size != orders.value.size
        if (removed) {
            platformOrderAccounts.remove(orderId)
            localOnlyOrderIds.remove(orderId)
            orders.value = updated
            saveOrders(updated)
        }
        removed
    }

    fun clearDemoOrders(): Int = synchronized(lock) {
        ensureLoadedLocked()
        val updated = orders.value.filterNot(Order::isDemo)
        val removed = orders.value.size - updated.size
        if (removed > 0) {
            orders.value = updated
            saveOrders(updated)
        }
        removed
    }

    /** 返回指定平台下处于终结态的纯订单号集合，供增量同步遇旧单早停 */
    fun getTerminalOrderNumbers(platform: ShoppingPlatform): Set<String> = synchronized(lock) {
        ensureLoadedLocked()
        orders.value
            .asSequence()
            .filter { it.platform == platform && !it.isDemo && it.status.isTerminal }
            .map { it.displayOrderNumber() }
            .toSet()
    }

    fun findOrderById(orderId: String): Order? = synchronized(lock) {
        ensureLoadedLocked()
        orders.value.firstOrNull { it.id == orderId }
    }

    fun snapshotOrders(): List<Order> = synchronized(lock) {
        ensureLoadedLocked()
        orders.value.toList()
    }

    /** 部分扫描只重新认领确实看见的历史记录，不依据缺失项删除。 */
    fun reconcilePlatformSnapshot(
        platform: ShoppingPlatform,
        presentOrderNumbers: Set<String>,
        evidence: PlatformSnapshotEvidence,
    ): Int = synchronized(lock) {
        ensureLoadedLocked()
        if (!evidence.authenticated || evidence.accountKey.isBlank() || !evidence.allOrdersScope) {
            return@synchronized 0
        }
        var metadataChanged = false
        orders.value.forEach { order ->
            if (order.platform == platform && order.id !in localOnlyOrderIds &&
                order.displayOrderNumber() in presentOrderNumbers &&
                order.id.startsWith("ORDER-${platform.name}-") &&
                !order.displayOrderNumber().startsWith("AUTO-") &&
                !order.displayOrderNumber().startsWith("TRACK-") &&
                !order.displayOrderNumber().startsWith("PICKUP-")
            ) {
                if (platformOrderAccounts[order.id] != evidence.accountKey) {
                    platformOrderAccounts[order.id] = evidence.accountKey
                    metadataChanged = true
                }
            }
        }
        val updated = if (evidence.permitsReconciliation) {
            orders.value.filterNot { order ->
                order.platform == platform && order.id !in localOnlyOrderIds &&
                    platformOrderAccounts[order.id] == evidence.accountKey &&
                    order.displayOrderNumber() !in presentOrderNumbers
            }
        } else {
            orders.value
        }
        val removed = orders.value.size - updated.size
        if (removed > 0) {
            val remainingIds = updated.mapTo(hashSetOf(), Order::id)
            orders.value.filter { it.id !in remainingIds }.forEach { order ->
                deletedPlatformOrderIds += order.id
                order.shipment?.trackingNo?.takeIf(String::isNotBlank)?.let {
                    deletedTrackingNumbers += trackingIdentity(order.platform, it)
                }
            }
            platformOrderAccounts.keys.retainAll(remainingIds)
            orders.value = updated
        }
        if (metadataChanged || removed > 0) saveOrders(updated)
        removed
    }

    fun getOrderMissingInfo(order: Order): OrderMissingInfo {
        val missingAddress = !WebOrderPageParser.isValidShippingAddress(order.shippingAddress.orEmpty())
        val canHaveLogistics = order.status != OrderStatus.TO_PAY &&
            order.status != OrderStatus.CANCELED &&
            order.status != OrderStatus.TO_SHIP
        val missingTrackingNo = canHaveLogistics && order.shipment?.trackingNo.isNullOrBlank()
        val missingEvents = canHaveLogistics && order.shipment?.events.orEmpty().none { event ->
            event.description.isNotBlank() && !WebSyncPayloadDecoder.isRecommendationText(event.description)
        }
        val firstImg = order.items.firstOrNull()?.imageUrl
        val canEnrichImage = order.platform == ShoppingPlatform.JD ||
            order.platform == ShoppingPlatform.TAOBAO ||
            order.platform == ShoppingPlatform.TMALL
        val missingImage = canEnrichImage &&
            (firstImg.isNullOrBlank() ||
                firstImg.contains(".avif", ignoreCase = true) ||
                firstImg.contains(".dpg", ignoreCase = true))
        return OrderMissingInfo(
            needAddress = missingAddress,
            needTrackingNo = missingTrackingNo,
            needEvents = missingEvents,
            needImage = missingImage,
        )
    }

    /** 返回近期缺少收货地址、运单号/轨迹或主商品图的订单纯订单号列表 */
    fun findOrdersMissingDetails(
        platform: ShoppingPlatform,
        limit: Int = 12,
        cutoff: Instant? = null,
    ): List<String> = synchronized(lock) {
        ensureLoadedLocked()
        if (limit <= 0) return@synchronized emptyList()
        orders.value
            .asSequence()
            .filter { it.platform == platform && !it.isDemo && it.status != OrderStatus.CANCELED }
            .filter { cutoff == null || !it.createdAt.isBefore(cutoff) }
            .map { order -> order to getOrderMissingInfo(order) }
            .filter { (order, missing) -> missing.hasAnyMissing || needsAutomaticLogisticsRefresh(order) }
            .sortedWith(
                compareBy<Pair<Order, OrderMissingInfo>>(
                    { (order, missing) ->
                        when {
                            !order.status.isTerminal && (missing.needAddress || missing.needLogistics) -> 0
                            missing.needAddress || missing.needLogistics -> 1
                            else -> 2
                        }
                    },
                ).thenByDescending { (order, _) -> order.createdAt },
            )
            .map { (order, _) -> order.displayOrderNumber() }
            .filter { it.isNotBlank() && !it.startsWith("AUTO-") && !it.startsWith("TRACK-") && !it.startsWith("PICKUP-") }
            .distinct()
            .take(limit)
            .toList()
    }

    /** 本轮已扫描订单全部进入补全判断；可有物流的订单即使已有摘要，也需要刷新完整物流。 */
    fun findOrdersForDetailSync(platform: ShoppingPlatform, orderNumbers: Set<String>): List<Order> = synchronized(lock) {
        ensureLoadedLocked()
        if (orderNumbers.isEmpty()) return@synchronized emptyList()
        orders.value
            .asSequence()
            .filter { order ->
                order.platform == platform && !order.isDemo && order.status != OrderStatus.CANCELED &&
                    !order.id.startsWith("ORDER-${platform.name}-AUTO-") &&
                    order.displayOrderNumber().let { number ->
                        number in orderNumbers && number.isNotBlank() &&
                            !number.startsWith("AUTO-") && !number.startsWith("TRACK-") && !number.startsWith("PICKUP-")
                    }
            }
            .map { order -> order to getOrderMissingInfo(order) }
            .filter { (order, missing) ->
                missing.hasAnyMissing || needsAutomaticLogisticsRefresh(order)
            }
            .sortedWith(
                compareBy<Pair<Order, OrderMissingInfo>>(
                    { (order, missing) ->
                        when {
                            !order.status.isTerminal && (missing.needAddress || missing.needLogistics) -> 0
                            !order.status.isTerminal -> 1
                            else -> 2
                        }
                    },
                ).thenByDescending { (order, _) -> order.createdAt },
            )
            .map { (order, _) -> order }
            .toList()
    }

    private fun needsAutomaticLogisticsRefresh(order: Order): Boolean =
        !order.status.isTerminal && order.status != OrderStatus.TO_PAY && order.status != OrderStatus.TO_SHIP

    private fun trackingIdentity(platform: ShoppingPlatform, trackingNo: String): String =
        "${platform.name}:${trackingNo.trim().uppercase(java.util.Locale.ROOT)}"

    /** 合并详情页补抓到的缺失字段（仅补齐空缺，不覆盖已有有效数据；支持本地截屏图升级为网页图） */
    fun applyDetailPatches(platform: ShoppingPlatform, patches: List<OrderDetailPatch>): Int = synchronized(lock) {
        ensureLoadedLocked()
        if (patches.isEmpty()) return@synchronized 0
        val sharedJdImages = if (platform == ShoppingPlatform.JD) {
            orders.value.asSequence()
                .filter { it.platform == ShoppingPlatform.JD }
                .flatMap { order ->
                    order.items.asSequence().mapNotNull { item ->
                        item.imageUrl?.trim()?.takeIf(String::isNotEmpty)?.let { it to item.title }
                    }
                }
                .groupBy({ it.first }, { it.second })
                .filterValues { titles -> titles.distinct().size > 1 }
                .keys
        } else {
            emptySet()
        }
        val patchMap = patches.associateBy { it.orderNumber.trim() }
        var changedCount = 0
        val updated = orders.value.map { existing ->
            if (existing.platform != platform) return@map existing
            val number = existing.displayOrderNumber()
            val patch = patchMap[number] ?: return@map existing

            val isPlaceholderTitle = existing.title.endsWith("新购商品") ||
                existing.title.startsWith("${platform.label}订单 ") ||
                existing.title.endsWith("包裹") ||
                existing.title.contains("包裹（")
            val patchTitle = patch.title?.trim()?.takeIf { it.length >= 2 }?.take(100)
            val newTitle = if (isPlaceholderTitle && patchTitle != null) patchTitle else existing.title

            val patchAddress = patch.shippingAddress?.trim()?.takeIf(WebOrderPageParser::isValidShippingAddress)?.take(120)
            val newAddress = when {
                patchAddress == null -> existing.shippingAddress
                existing.shippingAddress.isNullOrBlank() ||
                    !WebOrderPageParser.isValidShippingAddress(existing.shippingAddress) -> patchAddress
                else -> existing.shippingAddress
            }

            val patchTracking = patch.trackingNo?.trim()?.takeIf { it.isNotBlank() }
            val patchCarrier = patch.carrier?.trim()?.takeIf { it.isNotBlank() && it != PLACEHOLDER_CARRIER }
                ?: patchTracking?.let { ExpressCarrierDetector.detect("", it)?.displayName }
            val patchEtaHint = patch.etaHint?.trim()?.takeIf {
                it.isNotBlank() && !WebSyncPayloadDecoder.isRecommendationText(it)
            }
            val rawPatchEvents = patch.events.filter {
                it.description.isNotBlank() && !WebSyncPayloadDecoder.isRecommendationText(it.description)
            }
            val effectivePatchEvents = when {
                rawPatchEvents.isNotEmpty() && patchEtaHint != null &&
                    !rawPatchEvents.first().description.contains(patchEtaHint) -> {
                    val first = rawPatchEvents.first()
                    listOf(first.copy(description = "${first.description}（$patchEtaHint）")) + rawPatchEvents.drop(1)
                }
                rawPatchEvents.isNotEmpty() -> rawPatchEvents
                patchEtaHint != null -> listOf(
                    ShipmentEvent(description = patchEtaHint, occurredAt = Instant.now()),
                )
                else -> emptyList()
            }
            val extractedPickup = if (effectivePatchEvents.isNotEmpty()) {
                ParcelMessageParser.extractPickupInfo(
                    effectivePatchEvents,
                    isDelivered = ParcelMessageParser.resolveShipmentStatus(existing.status, effectivePatchEvents) == OrderStatus.DELIVERED,
                )
            } else {
                null
            }
            val patchPickupCode = patch.pickupCode?.trim()?.takeIf { it.isNotBlank() }
                ?: extractedPickup?.pickupCode
            val patchPickupStation = patch.pickupStation?.trim()?.takeIf { it.isNotBlank() }?.take(80)
                ?: extractedPickup?.pickupStation
            val currentShipment = cleanRecommendationEvents(existing.shipment)
            val newShipment = when {
                currentShipment == null && (
                    patchCarrier != null || patchTracking != null ||
                        patchPickupCode != null || patchPickupStation != null || effectivePatchEvents.isNotEmpty()
                    ) -> Shipment(
                    company = patchCarrier ?: PLACEHOLDER_CARRIER,
                    trackingNo = patchTracking.orEmpty(),
                    state = existing.status.label,
                    events = effectivePatchEvents.sortedByDescending(ShipmentEvent::occurredAt),
                    pickupCode = patchPickupCode,
                    pickupStation = patchPickupStation,
                )
                currentShipment != null -> {
                    val resolvedCarrier = currentShipment.displayCarrier ?: patchCarrier ?: currentShipment.company
                    val resolvedTracking = currentShipment.trackingNo.ifBlank { patchTracking.orEmpty() }
                    val resolvedPickupCode = when {
                        ParcelMessageParser.resolveShipmentStatus(existing.status, effectivePatchEvents, patchPickupCode) == OrderStatus.DELIVERED -> null
                        !currentShipment.pickupCode.isNullOrBlank() -> currentShipment.pickupCode
                        else -> patchPickupCode
                    }
                    val resolvedStation = selectMoreSpecificStation(currentShipment.pickupStation, patchPickupStation)
                    val mergedEvents = if (effectivePatchEvents.isNotEmpty()) {
                        (effectivePatchEvents + currentShipment.events)
                            .distinctBy { it.description.trim() to it.occurredAt }
                            .sortedByDescending(ShipmentEvent::occurredAt)
                    } else {
                        currentShipment.events
                    }
                    if (
                        resolvedCarrier != currentShipment.company ||
                        resolvedTracking != currentShipment.trackingNo ||
                        resolvedPickupCode != currentShipment.pickupCode ||
                        resolvedStation != currentShipment.pickupStation ||
                        mergedEvents != currentShipment.events
                    ) {
                        currentShipment.copy(
                            company = resolvedCarrier,
                            trackingNo = resolvedTracking,
                            pickupCode = resolvedPickupCode,
                            pickupStation = resolvedStation,
                            events = mergedEvents,
                        )
                    } else {
                        currentShipment
                    }
                }
                else -> null
            }

            val patchVariant = patch.variant?.trim()?.takeIf { it.isNotBlank() }?.take(60)
            val patchImage = patch.imageUrl?.trim()?.let { raw ->
                val withScheme = when {
                    raw.startsWith("https://", ignoreCase = true) -> raw
                    raw.startsWith("http://", ignoreCase = true) -> "https://${raw.substring(7)}"
                    raw.startsWith("//") -> "https:$raw"
                    Regex("^(?:/)?(?:s\\d+x\\d+_)?jfs/", RegexOption.IGNORE_CASE).containsMatchIn(raw) ->
                        "https://img10.360buyimg.com/n1/${raw.removePrefix("/")}"
                    else -> null
                }
                withScheme
                    ?.replace(Regex("\\.(jpe?g|png|webp)(?:![^/?#]*)?\\.avif(?=$|[?#])", RegexOption.IGNORE_CASE), ".$1")
                    ?.replace(Regex("\\.avif(?=$|[?#])", RegexOption.IGNORE_CASE), "")
                    ?.replace(Regex("\\.(jpe?g|png|webp)(?:![^/?#]*)?\\.dpg(?:\\.webp)?(?=$|[?#])", RegexOption.IGNORE_CASE), ".$1")
                    ?.replace(Regex("\\.dpg(?:\\.webp)?(?=$|[?#])", RegexOption.IGNORE_CASE), "")
                    ?.replace(Regex("!q\\d+(?:\\.dpg)?(?:\\.webp)?(?=$|[?#])", RegexOption.IGNORE_CASE), "")
            }
            val newItems = if (existing.items.isNotEmpty() && (patchVariant != null || patchImage != null || newTitle != existing.title)) {
                val first = existing.items.first()
                val canReplaceImage = patchImage != null && (
                    first.imageUrl.isNullOrBlank() ||
                        first.imageUrl?.let(sharedJdImages::contains) == true ||
                        first.imageUrl.startsWith("file://", ignoreCase = true) ||
                        first.imageUrl.contains(".avif", ignoreCase = true) ||
                        first.imageUrl.contains(".dpg", ignoreCase = true)
                    )
                val updatedFirst = first.copy(
                    title = if (isPlaceholderTitle && patchTitle != null) patchTitle else first.title,
                    variant = if (first.variant.isNullOrBlank() && patchVariant != null) patchVariant else first.variant,
                    imageUrl = if (canReplaceImage) patchImage else first.imageUrl,
                )
                if (updatedFirst != first) listOf(updatedFirst) + existing.items.drop(1) else existing.items
            } else {
                existing.items
            }

            val resolvedStatus = ParcelMessageParser.resolveShipmentStatus(
                existing.status, newShipment?.events.orEmpty(), newShipment?.pickupCode,
            )
            val resolvedShipment = newShipment?.copy(
                state = resolvedStatus.label,
                pickupCode = if (resolvedStatus == OrderStatus.DELIVERED) null else newShipment.pickupCode,
            )
            if (newTitle != existing.title || newAddress != existing.shippingAddress ||
                resolvedShipment != existing.shipment || newItems != existing.items || resolvedStatus != existing.status
            ) {
                changedCount++
                existing.copy(
                    title = newTitle,
                    shippingAddress = newAddress,
                    shipment = resolvedShipment,
                    status = resolvedStatus,
                    items = newItems,
                )
            } else {
                existing
            }
        }
        if (changedCount > 0) {
            orders.value = updated
            saveOrders(updated)
        }
        changedCount
    }

    /** 仅当订单首项尚无缩略图时，写入无障碍截屏裁剪的本地缩略图 URI */
    fun updateCapturedThumbnail(orderId: String, fileUri: String): Boolean = synchronized(lock) {
        ensureLoadedLocked()
        if (!fileUri.startsWith("file://", ignoreCase = true)) return@synchronized false
        val index = orders.value.indexOfFirst { it.id == orderId }
        if (index < 0) return@synchronized false
        val existing = orders.value[index]
        val first = existing.items.firstOrNull() ?: return@synchronized false
        if (!first.imageUrl.isNullOrBlank()) return@synchronized false

        val updatedItems = listOf(first.copy(imageUrl = fileUri)) + existing.items.drop(1)
        val updated = orders.value.toMutableList().apply {
            this[index] = existing.copy(items = updatedItems)
        }
        orders.value = updated
        saveOrders(updated)
        true
    }

    private fun ensureLoadedLocked() {
        if (loaded) return
        val initial = loadOrders()
        orders.value = initial
        loaded = true
    }

    private fun loadOrders(): List<Order> {
        readOrdersOverride?.invoke()?.let { overrideOrders ->
            val cleaned = overrideOrders.filterNot(Order::isDemo).map(::cleanRecommendationEvents)
            if (cleaned != overrideOrders) {
                saveOrders(cleaned)
            }
            return cleaned
        }
        if (storageFile.exists()) {
            val content = runCatching { storageFile.readText() }.getOrNull()
            if (!content.isNullOrBlank()) {
                val decoded = decodeOrders(content)
                val cleaned = decoded.filterNot(Order::isDemo).map(::cleanRecommendationEvents)
                if (cleaned != decoded) {
                    saveOrders(cleaned)
                }
                return cleaned
            }
        }

        val legacy = legacyJsonProvider()
        if (!legacy.isNullOrBlank()) {
            val decoded = decodeOrders(legacy)
            val migrated = decoded.filterNot(Order::isDemo).map(::cleanRecommendationEvents)
            saveOrders(migrated)
            legacyJsonCleaner()
            return migrated
        }

        val sampleOrders = seedDemoOrders().filterNot(Order::isDemo).map(::cleanRecommendationEvents)
        if (sampleOrders.isNotEmpty()) {
            saveOrders(sampleOrders)
        }
        return sampleOrders
    }

    private fun saveOrders(value: List<Order>) {
        writeOrdersOverride?.let { writer ->
            writer(value)
            return
        }
        val encoded = encodeOrders(value)
        storageFile.parentFile?.mkdirs()
        val tempFile = File(storageFile.parentFile, "${storageFile.name}.tmp")
        tempFile.writeText(encoded)
        if (!tempFile.renameTo(storageFile)) {
            storageFile.writeText(encoded)
            tempFile.delete()
        }
    }

    /** 仅清理有明确商品推荐特征的事件，保留城市轨迹、客服说明和人工摘要。 */
    private fun cleanRecommendationEvents(order: Order): Order {
        val shipment = cleanRecommendationEvents(order.shipment)
        return resolveOrderShipment(if (shipment == order.shipment) order else order.copy(shipment = shipment))
    }

    private fun resolveOrderShipment(order: Order): Order {
        val shipment = order.shipment ?: return order
        val manualShippingOverride = order.status == OrderStatus.SHIPPING &&
            shipment.events.maxByOrNull(ShipmentEvent::occurredAt)?.description?.trim() == MANUAL_SHIPPING_STATUS_EVENT
        val status = ParcelMessageParser.resolveShipmentStatus(
            order.status, shipment.events, shipment.pickupCode.takeUnless { manualShippingOverride },
        )
        val pickup = ParcelMessageParser.extractPickupInfo(shipment.events, isDelivered = status == OrderStatus.DELIVERED)
        val updatedShipment = shipment.copy(
            state = status.label,
            // 人工改回运输中后，旧到站轨迹中的取件码不能在重载时重新补回。
            pickupCode = if (status == OrderStatus.DELIVERED || manualShippingOverride) null else shipment.pickupCode ?: pickup.pickupCode,
            pickupStation = selectMoreSpecificStation(shipment.pickupStation, pickup.pickupStation),
        )
        return if (status == order.status && updatedShipment == shipment) order else order.copy(status = status, shipment = updatedShipment)
    }

    private fun cleanRecommendationEvents(shipment: Shipment?): Shipment? {
        if (shipment == null) return null
        val events = shipment.events.filterNot { WebSyncPayloadDecoder.isRecommendationText(it.description) }
        return if (events == shipment.events) shipment else shipment.copy(events = events)
    }

    private fun mergeShipment(existing: Shipment?, incoming: Shipment?): Shipment? {
        val cleanExisting = cleanRecommendationEvents(existing)
        val cleanIncoming = cleanRecommendationEvents(incoming)
        if (cleanExisting == null) return cleanIncoming
        if (cleanIncoming == null) return cleanExisting
        val events = (cleanExisting.events + cleanIncoming.events)
            .distinctBy { it.occurredAt to it.description }
            .sortedByDescending(ShipmentEvent::occurredAt)
        return cleanIncoming.copy(
            company = cleanIncoming.displayCarrier ?: cleanExisting.company,
            trackingNo = cleanIncoming.trackingNo.ifBlank { cleanExisting.trackingNo },
            pickupCode = cleanIncoming.pickupCode ?: cleanExisting.pickupCode,
            pickupStation = selectMoreSpecificStation(cleanExisting.pickupStation, cleanIncoming.pickupStation),
            events = events,
        )
    }

    private fun selectMoreSpecificStation(current: String?, incoming: String?): String? {
        val left = current?.trim()?.takeIf(String::isNotEmpty)
        val right = incoming?.trim()?.takeIf(String::isNotEmpty)
        if (left == null) return right
        if (right == null) return left
        return when {
            right.length > left.length && right.contains(left, ignoreCase = true) -> right
            right.length > left.length + 4 && left in GENERIC_STATION_BRANDS -> right
            else -> left
        }
    }

    private fun findMatchingToShipOrderForParcel(parcel: CapturedParcel): Order? {
        if (parcel.title.contains("包裹（") || parcel.title.endsWith("包裹")) return null
        val candidates = orders.value.filter { order ->
            !order.isDemo &&
                (parcel.platform == ShoppingPlatform.OTHER || order.platform == parcel.platform) &&
                order.status == OrderStatus.TO_SHIP &&
                order.shipment?.trackingNo.isNullOrBlank() &&
                isTitleRelated(order.title, parcel.title)
        }
        return if (candidates.size == 1) candidates.single() else null
    }

    private fun isTitleRelated(a: String, b: String): Boolean {
        val left = a.trim()
        val right = b.trim()
        if (left.length < 3 || right.length < 3) return false
        return left.contains(right, ignoreCase = true) || right.contains(left, ignoreCase = true)
    }

    private fun encodeOrders(value: List<Order>): String = JSONArray().apply {
        value.forEach { order ->
            put(JSONObject().apply {
                put("id", order.id)
                put("platform", order.platform.name)
                put("title", order.title)
                put("amountFen", order.totalAmountFen)
                put("status", order.status.name)
                put("createdAt", order.createdAt.toString())
                put("isDemo", order.isDemo)
                put("shippingAddress", order.shippingAddress ?: JSONObject.NULL)
                if (order.id in platformOrderAccounts) put("platformSyncAccount", platformOrderAccounts[order.id])
                if (order.id in localOnlyOrderIds) put("localOnly", true)
                put("items", JSONArray().apply {
                    order.items.forEach { item ->
                        put(JSONObject().apply {
                            put("title", item.title)
                            put("variant", item.variant ?: JSONObject.NULL)
                            put("quantity", item.quantity)
                            put("imageUrl", item.imageUrl ?: JSONObject.NULL)
                        })
                    }
                })
                order.shipment?.let { shipment ->
                    put("shipment", JSONObject().apply {
                        put("company", shipment.company)
                        put("trackingNo", shipment.trackingNo)
                        put("state", shipment.state)
                        put("eta", shipment.eta?.toString() ?: JSONObject.NULL)
                        put("pickupCode", shipment.pickupCode ?: JSONObject.NULL)
                        put("pickupStation", shipment.pickupStation ?: JSONObject.NULL)
                        put("events", JSONArray().apply {
                            shipment.events.forEach { event ->
                                put(JSONObject().apply {
                                    put("description", event.description)
                                    put("location", event.location ?: JSONObject.NULL)
                                    put("occurredAt", event.occurredAt.toString())
                                })
                            }
                        })
                    })
                }
            })
        }
        if (deletedPlatformOrderIds.isNotEmpty() || deletedTrackingNumbers.isNotEmpty()) {
            put(JSONObject().put("_syncMetadata", JSONObject().apply {
                put("deletedOrderIds", JSONArray(deletedPlatformOrderIds.toList()))
                put("deletedTrackingNumbers", JSONArray(deletedTrackingNumbers.toList()))
            }))
        }
    }.toString()

    private fun decodeOrders(raw: String): List<Order> = runCatching {
        val array = JSONArray(raw)
        (0 until array.length()).mapNotNull { index ->
            // 单笔容错解析，避免个别损坏记录导致整库订单加载失败
            runCatching {
                val json = array.getJSONObject(index)
                json.optJSONObject("_syncMetadata")?.let { metadata ->
                    val ids = metadata.optJSONArray("deletedOrderIds") ?: JSONArray()
                    (0 until ids.length()).mapTo(deletedPlatformOrderIds) { ids.getString(it) }
                    val tracking = metadata.optJSONArray("deletedTrackingNumbers") ?: JSONArray()
                    (0 until tracking.length()).mapTo(deletedTrackingNumbers) { tracking.getString(it) }
                    return@runCatching null
                }
                val storedId = json.getString("id")
                if (json.has("platformSyncAccount")) {
                    platformOrderAccounts[storedId] = json.optString("platformSyncAccount")
                }
                if (json.optBoolean("localOnly")) localOnlyOrderIds += storedId
                val itemsJson = json.optJSONArray("items") ?: JSONArray()
                val items = (0 until itemsJson.length()).mapNotNull { itemIndex ->
                    runCatching {
                        val item = itemsJson.getJSONObject(itemIndex)
                        OrderItem(
                            title = item.optString("title"),
                            variant = item.optString("variant").takeUnless { it == "null" || it.isBlank() },
                            quantity = item.optInt("quantity", 1),
                            imageUrl = item.optString("imageUrl").takeUnless { it == "null" || it.isBlank() },
                        )
                    }.getOrNull()
                }
                val shipmentJson = json.optJSONObject("shipment")
                val shipment = shipmentJson?.let { data ->
                    val eventJson = data.optJSONArray("events") ?: JSONArray()
                    val events = (0 until eventJson.length()).mapNotNull { eventIndex ->
                        runCatching {
                            val event = eventJson.getJSONObject(eventIndex)
                            ShipmentEvent(
                                description = event.optString("description"),
                                location = event.optString("location").takeUnless { it == "null" || it.isBlank() },
                                occurredAt = Instant.parse(event.getString("occurredAt")),
                            )
                        }.getOrNull()
                    }
                    Shipment(
                        company = data.optString("company"),
                        trackingNo = data.optString("trackingNo"),
                        state = data.optString("state"),
                        eta = data.optString("eta").takeUnless { it == "null" || it.isBlank() }?.let(LocalDate::parse),
                        events = events,
                        pickupCode = data.optString("pickupCode").takeUnless { it == "null" || it.isBlank() },
                        pickupStation = data.optString("pickupStation").takeUnless { it == "null" || it.isBlank() },
                    )
                }
                Order(
                    id = json.getString("id"),
                    platform = ShoppingPlatform.valueOf(json.getString("platform")),
                    title = json.getString("title"),
                    items = items,
                    totalAmountFen = json.getLong("amountFen"),
                    status = OrderStatus.valueOf(json.getString("status")),
                    createdAt = Instant.parse(json.getString("createdAt")),
                    shipment = shipment,
                    isDemo = json.optBoolean("isDemo"),
                    shippingAddress = json.optString("shippingAddress").takeUnless { it == "null" || it.isBlank() },
                )
            }.getOrNull()
        }
    }.getOrDefault(emptyList())

    companion object {
        private const val PREFERENCES_NAME = "shopping_hub"
        private const val KEY_ORDERS = "orders_v1"
        private const val STORAGE_FILE_NAME = "orders_v1.json"
        private const val MANUAL_SHIPPING_STATUS_EVENT = "状态更新为运输中"
        private val MANUAL_PICKUP_CONFIRMATIONS = setOf(
            "已取件签收", "用户确认已取件，本人签收", "状态更新为${OrderStatus.DELIVERED.label}",
        )
        private val GENERIC_STATION_BRANDS = setOf(
            "菜鸟驿站", "丰巢快递柜", "丰巢柜", "丰巢", "兔喜生活", "兔喜超市", "兔喜",
            "妈妈驿站", "熊猫快收", "快宝驿站", "京东自提柜", "京东帮", "快递驿站", "快递柜", "自提点",
        )

        @Volatile
        private var instance: LocalOrderRepository? = null

        fun getInstance(context: Context): LocalOrderRepository =
            instance ?: synchronized(this) {
                instance ?: LocalOrderRepository(context.applicationContext).also { instance = it }
            }
    }
}
