package com.example.shoppinghub.data.importer

import com.example.shoppinghub.data.model.Order
import com.example.shoppinghub.data.model.OrderItem
import com.example.shoppinghub.data.model.OrderStatus
import com.example.shoppinghub.data.model.PLACEHOLDER_CARRIER
import com.example.shoppinghub.data.model.Shipment
import com.example.shoppinghub.data.model.ShipmentEvent
import com.example.shoppinghub.data.model.ShoppingPlatform
import com.example.shoppinghub.data.model.parseYuanToFenOrNull
import com.example.shoppinghub.data.tracking.ParcelMessageParser
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

data class CsvImportResult(
    val orders: List<Order>,
    val skippedRows: Int,
    val errors: List<String>,
    val updatedCount: Int = 0,
    val terminalOrders: List<Order> = emptyList(),
)

object OrderCsvImporter {
    const val TEMPLATE = "platform,orderId,title,amount,status,createdAt,carrier,trackingNo,event,location,eventAt\n"

    private val localDateTimeFormats = listOf(
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"),
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"),
        DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm:ss"),
        DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm"),
    )

    private val exportDateFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

    fun export(orders: List<Order>, zoneId: ZoneId = ZoneId.systemDefault()): String {
        val header = "platform,orderId,title,variant,quantity,imageUrl,amount,status,createdAt,carrier,trackingNo,pickupCode,pickupStation,shippingAddress,event,location,eventAt"
        val rows = mutableListOf(header)
        orders.forEach { order ->
            val createdAt = exportDateFormat.format(order.createdAt.atZone(zoneId))
            val amount = BigDecimal.valueOf(order.totalAmountFen, 2).setScale(2).toPlainString()
            val variant = order.items.firstOrNull()?.variant.orEmpty()
            val quantity = (order.items.firstOrNull()?.quantity ?: 1).toString()
            val imageUrl = order.items.firstOrNull()?.imageUrl.orEmpty()
            val carrier = order.shipment?.displayCarrier.orEmpty()
            val trackingNo = order.shipment?.trackingNo.orEmpty()
            val pickupCode = order.shipment?.pickupCode.orEmpty()
            val pickupStation = order.shipment?.pickupStation.orEmpty()
            val shippingAddress = order.shippingAddress.orEmpty()
            val events = order.shipment?.events.orEmpty().sortedBy { it.occurredAt }
            if (events.isEmpty()) {
                rows += listOf(
                    order.platform.label,
                    order.displayOrderNumber(),
                    order.title,
                    variant,
                    quantity,
                    imageUrl,
                    amount,
                    order.status.label,
                    createdAt,
                    carrier,
                    trackingNo,
                    pickupCode,
                    pickupStation,
                    shippingAddress,
                    "",
                    "",
                    "",
                ).joinToString(",") { it.toCsvCell() }
            } else {
                events.forEach { event ->
                    rows += listOf(
                        order.platform.label,
                        order.displayOrderNumber(),
                        order.title,
                        variant,
                        quantity,
                        imageUrl,
                        amount,
                        order.status.label,
                        createdAt,
                        carrier,
                        trackingNo,
                        pickupCode,
                        pickupStation,
                        shippingAddress,
                        event.description,
                        event.location.orEmpty(),
                        exportDateFormat.format(event.occurredAt.atZone(zoneId)),
                    ).joinToString(",") { it.toCsvCell() }
                }
            }
        }
        return rows.joinToString("\n") + "\n"
    }

    private fun String.toCsvCell(): String = "\"${replace("\"", "\"\"")}\""

    fun parse(csv: String, zoneId: ZoneId = ZoneId.systemDefault()): CsvImportResult {
        val rows = parseRows(csv.removePrefix("\uFEFF"))
        if (rows.isEmpty()) return CsvImportResult(emptyList(), 0, listOf("CSV 文件为空"))

        val headers = rows.first().map { normalizeHeader(it) }
        val required = listOf("platform", "orderid", "title")
        val missing = required.filterNot(headers::contains)
        if (missing.isNotEmpty()) {
            return CsvImportResult(emptyList(), 0, listOf("缺少必需列：${missing.joinToString() }"))
        }

        val parsed = mutableListOf<Order>()
        val errors = mutableListOf<String>()
        rows.drop(1).forEachIndexed { index, row ->
            if (row.all(String::isBlank)) return@forEachIndexed
            try {
                val fields = headers.mapIndexedNotNull { column, header ->
                    if (header.isBlank()) null else header to row.getOrElse(column) { "" }.trim()
                }.toMap()
                parsed += parseOrder(fields, zoneId)
            } catch (error: IllegalArgumentException) {
                errors += "第 ${index + 2} 行：${error.message ?: "格式无效"}"
            }
        }
        val merged = linkedMapOf<String, Order>()
        parsed.forEach { order ->
            val current = merged[order.id]
            if (current == null) {
                merged[order.id] = order
            } else if (
                current.title != order.title ||
                current.totalAmountFen != order.totalAmountFen ||
                current.status != order.status ||
                current.createdAt != order.createdAt
            ) {
                errors += "订单 ${order.id} 的重复行商品或订单信息不一致，已跳过该行"
            } else {
                merged[order.id] = mergeRows(current, order)
            }
        }
        // 先合并同一订单的全部轨迹，再按最新节点归类，避免旧入柜记录覆盖后来已领取的结果。
        val normalized = merged.values.map { order ->
            val shipment = order.shipment ?: return@map order
            val pickup = ParcelMessageParser.extractPickupInfo(shipment.events, isDelivered = order.status == OrderStatus.DELIVERED)
            val pickupCode = shipment.pickupCode ?: pickup.pickupCode
            val status = ParcelMessageParser.resolveShipmentStatus(order.status, shipment.events, pickupCode)
            order.copy(
                status = status,
                shipment = shipment.copy(
                    state = status.label,
                    pickupCode = if (status == OrderStatus.DELIVERED) null else pickupCode,
                    pickupStation = shipment.pickupStation ?: pickup.pickupStation,
                ),
            )
        }
        val terminalOrders = normalized.filter { it.status.isRefundedOrCanceled }
        val importable = normalized.filterNot { it.status.isRefundedOrCanceled }
        terminalOrders.forEach { order ->
            errors += "订单 ${order.id} 状态为${order.status.label}，已从新增订单中排除"
        }
        return CsvImportResult(importable, errors.size, errors, terminalOrders = terminalOrders)
    }

    private fun mergeRows(first: Order, next: Order): Order {
        val events = (first.shipment?.events.orEmpty() + next.shipment?.events.orEmpty())
            .distinctBy { it.occurredAt to it.description }
            .sortedByDescending(ShipmentEvent::occurredAt)
        val shipment = if (first.shipment == null && next.shipment == null) {
            null
        } else {
            Shipment(
                company = next.shipment?.displayCarrier
                    ?: first.shipment?.company
                    ?: PLACEHOLDER_CARRIER,
                trackingNo = next.shipment?.trackingNo?.ifBlank { null }
                    ?: first.shipment?.trackingNo.orEmpty(),
                state = next.shipment?.state?.ifBlank { null } ?: first.shipment?.state.orEmpty(),
                events = events,
                pickupCode = next.shipment?.pickupCode ?: first.shipment?.pickupCode,
                pickupStation = next.shipment?.pickupStation ?: first.shipment?.pickupStation,
            )
        }
        return first.copy(
            items = (first.items + next.items).distinct(),
            shipment = shipment,
        )
    }

    private fun parseOrder(fields: Map<String, String>, zoneId: ZoneId): Order {
        val platform = parsePlatform(fields["platform"].orEmpty())
        val sourceId = fields["orderid"].orEmpty().trim()
        require(sourceId.isNotEmpty()) { "订单号不能为空" }
        val title = fields["title"].orEmpty().trim()
        require(title.isNotEmpty()) { "商品名称不能为空" }

        val amountFen = when {
            !fields["amountfen"].isNullOrBlank() -> fields["amountfen"]!!.toLongOrNull()
                ?: throw IllegalArgumentException("金额分格式无效")
            !fields["amount"].isNullOrBlank() -> yuanToFen(fields["amount"].orEmpty())
            else -> throw IllegalArgumentException("订单金额不能为空")
        }
        require(amountFen >= 0) { "金额不能为负数" }
        val status = parseStatus(fields["status"].orEmpty())
        val createdAt = fields["createdat"]?.takeIf(String::isNotBlank)?.let { parseInstant(it, zoneId) }
            ?: throw IllegalArgumentException("下单时间不能为空")

        val carrier = fields["carrier"].orEmpty().trim()
        val trackingNo = fields["trackingno"].orEmpty().trim()
        val pickupCode = fields["pickupcode"].orEmpty().trim().takeIf(String::isNotBlank)
        val pickupStation = fields["pickupstation"].orEmpty().trim().takeIf(String::isNotBlank)
        val shippingAddress = fields["shippingaddress"].orEmpty().trim().takeIf(String::isNotBlank)
        val variant = fields["variant"].orEmpty().trim().takeIf(String::isNotBlank)
        val quantity = fields["quantity"]?.trim()?.toIntOrNull()?.takeIf { it > 0 } ?: 1
        val imageUrl = fields["imageurl"].orEmpty().trim().takeIf {
            it.startsWith("https://", ignoreCase = true) || it.startsWith("http://", ignoreCase = true)
        }
        val eventText = fields["event"].orEmpty().trim()
        val location = fields["location"].orEmpty().trim().takeIf(String::isNotBlank)
        val events = if (eventText.isNotEmpty()) {
            listOf(
                ShipmentEvent(
                    description = eventText,
                    location = location,
                    occurredAt = fields["eventat"]?.takeIf(String::isNotBlank)?.let { parseInstant(it, zoneId) }
                        ?: createdAt,
                ),
            )
        } else {
            emptyList()
        }
        val shipment = if (
            carrier.isNotEmpty() || trackingNo.isNotEmpty() || events.isNotEmpty() ||
            pickupCode != null || pickupStation != null
        ) {
            Shipment(
                company = carrier.ifBlank { PLACEHOLDER_CARRIER },
                trackingNo = trackingNo,
                state = status.label,
                events = events,
                pickupCode = pickupCode,
                pickupStation = pickupStation,
            )
        } else {
            null
        }

        return Order(
            id = "ORDER-${platform.name}-$sourceId",
            platform = platform,
            title = title,
            items = listOf(OrderItem(title = title, variant = variant, quantity = quantity, imageUrl = imageUrl)),
            totalAmountFen = amountFen,
            status = status,
            createdAt = createdAt,
            shipment = shipment,
            shippingAddress = shippingAddress,
        )
    }

    private fun parsePlatform(value: String): ShoppingPlatform = when (value.trim().lowercase()) {
        "jd", "京东" -> ShoppingPlatform.JD
        "pdd", "pinduoduo", "拼多多" -> ShoppingPlatform.PDD
        "taobao", "淘宝" -> ShoppingPlatform.TAOBAO
        "tmall", "天猫" -> ShoppingPlatform.TMALL
        "douyin", "抖音", "抖音商城", "dy" -> ShoppingPlatform.DOUYIN
        "other", "其他", "快递", "快递/其他", "其他快递" -> ShoppingPlatform.OTHER
        else -> throw IllegalArgumentException("不支持的平台：$value")
    }

    private fun parseStatus(value: String): OrderStatus = when (value.trim().lowercase()) {
        "to_pay", "待付款", "待支付", "等待付款" -> OrderStatus.TO_PAY
        "to_ship", "待发货", "待配送", "待成团", "待分享" -> OrderStatus.TO_SHIP
        "shipping", "运输中", "配送中", "待收货", "已发货" -> OrderStatus.SHIPPING
        "pending_pickup", "待签收", "待取件", "已到达驿站" -> OrderStatus.PENDING_PICKUP
        "delivered", "已签收", "已完成", "交易成功" -> OrderStatus.DELIVERED
        "after_sale", "售后中", "退款中", "退货中", "换货中" -> OrderStatus.AFTER_SALE
        "refunded", "已退款", "退款成功", "退款完成", "退货完成", "售后完成" -> OrderStatus.REFUNDED
        "canceled", "cancelled", "已取消", "交易关闭", "交易取消", "订单取消" -> OrderStatus.CANCELED
        "" -> OrderStatus.TO_SHIP
        else -> throw IllegalArgumentException("不支持的订单状态：$value")
    }

    private fun yuanToFen(value: String): Long =
        parseYuanToFenOrNull(value) ?: throw IllegalArgumentException("金额格式无效：$value")

    private fun parseInstant(value: String, zoneId: ZoneId): Instant {
        try {
            return Instant.parse(value)
        } catch (_: DateTimeParseException) {
            // Fall through to common spreadsheet date formats.
        }
        try {
            return OffsetDateTime.parse(value).toInstant()
        } catch (_: DateTimeParseException) {
            // Continue with dates that have no timezone.
        }
        try {
            return LocalDate.parse(value, DateTimeFormatter.ISO_LOCAL_DATE).atStartOfDay(zoneId).toInstant()
        } catch (_: DateTimeParseException) {
            // Continue with local date-time formats.
        }
        for (formatter in localDateTimeFormats) {
            try {
                return LocalDateTime.parse(value, formatter).atZone(zoneId).toInstant()
            } catch (_: DateTimeParseException) {
                // Try the next format.
            }
        }
        throw IllegalArgumentException("时间格式无效：$value")
    }

    private fun normalizeHeader(header: String): String {
        val normalized = header.trim().removePrefix("\uFEFF")
            .lowercase()
            .replace("_", "")
            .replace(" ", "")
        return when (normalized) {
            "平台" -> "platform"
            "订单号", "订单编号" -> "orderid"
            "商品", "商品名称" -> "title"
            "金额", "订单金额", "实付金额", "支付金额" -> "amount"
            "金额分", "金额(分)" -> "amountfen"
            "订单状态" -> "status"
            "下单时间", "订单时间" -> "createdat"
            "物流公司", "快递公司" -> "carrier"
            "运单号", "快递单号" -> "trackingno"
            "物流信息", "最新物流" -> "event"
            "物流地点", "地点" -> "location"
            "物流时间", "更新时间" -> "eventat"
            "规格", "商品规格", "颜色分类" -> "variant"
            "数量", "商品数量" -> "quantity"
            "取件码", "提货码" -> "pickupcode"
            "驿站", "取件地点", "自提点" -> "pickupstation"
            "商品图片", "图片", "商品图", "image", "img", "imageurl" -> "imageurl"
            "收货地址", "地址", "配送地址", "shippingaddress", "address" -> "shippingaddress"
            else -> normalized
        }
    }

    private fun parseRows(csv: String): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        val row = mutableListOf<String>()
        val cell = StringBuilder()
        var inQuotes = false
        var index = 0

        while (index < csv.length) {
            val char = csv[index]
            when {
                char == '"' && inQuotes && index + 1 < csv.length && csv[index + 1] == '"' -> {
                    cell.append('"')
                    index++
                }
                char == '"' -> inQuotes = !inQuotes
                char == ',' && !inQuotes -> {
                    row += cell.toString()
                    cell.setLength(0)
                }
                (char == '\n' || char == '\r') && !inQuotes -> {
                    row += cell.toString()
                    cell.setLength(0)
                    rows += row.toList()
                    row.clear()
                    if (char == '\r' && index + 1 < csv.length && csv[index + 1] == '\n') index++
                }
                else -> cell.append(char)
            }
            index++
        }
        if (cell.isNotEmpty() || row.isNotEmpty()) {
            row += cell.toString()
            rows += row
        }
        return rows
    }
}
