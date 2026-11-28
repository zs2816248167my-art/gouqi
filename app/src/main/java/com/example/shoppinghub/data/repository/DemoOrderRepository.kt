package com.example.shoppinghub.data.repository

import com.example.shoppinghub.data.model.Order
import com.example.shoppinghub.data.model.OrderStatus
import com.example.shoppinghub.data.model.OrderItem
import com.example.shoppinghub.data.model.Shipment
import com.example.shoppinghub.data.model.ShipmentEvent
import com.example.shoppinghub.data.model.ShoppingPlatform
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import java.time.Instant
import java.time.temporal.ChronoUnit

/** 本地演示数据；真实平台接入后替换为 RemoteOrderRepository。 */
class DemoOrderRepository : OrderRepository {
    private val now = Instant.now()
    private val orders = MutableStateFlow(
        listOf(
            Order(
                id = "JD-20261124-001",
                platform = ShoppingPlatform.JD,
                title = "机械键盘、办公桌面套装",
                items = listOf(OrderItem("无线机械键盘", "青轴 / 深灰", 1)),
                totalAmountFen = 26900,
                status = OrderStatus.SHIPPING,
                createdAt = now.minus(1, ChronoUnit.DAYS),
                isDemo = true,
                shippingAddress = "浙江省杭州市余杭区文一西路 969 号（张先生 138****0001）",
                shipment = Shipment(
                    company = "京东物流",
                    trackingNo = "JD1234567890",
                    state = "运输中",
                    events = listOf(
                        ShipmentEvent("包裹已从杭州分拣中心发出", "杭州", now.minus(2, ChronoUnit.HOURS)),
                        ShipmentEvent("商家已发货", "杭州", now.minus(12, ChronoUnit.HOURS)),
                    ),
                ),
            ),
            Order(
                id = "TM-20261122-008",
                platform = ShoppingPlatform.TMALL,
                title = "春季轻薄防晒外套",
                items = listOf(OrderItem("轻薄防晒外套", "米白 / M", 1)),
                totalAmountFen = 15900,
                status = OrderStatus.TO_SHIP,
                createdAt = now.minus(3, ChronoUnit.DAYS),
                isDemo = true,
                shippingAddress = "广东省深圳市南山区科技园南区 8 栋（李女士 139****2233）",
            ),
            Order(
                id = "PDD-20261118-021",
                platform = ShoppingPlatform.PDD,
                title = "云南高原蓝莓 2 盒",
                items = listOf(OrderItem("新鲜蓝莓", "125g × 2", 2)),
                totalAmountFen = 7900,
                status = OrderStatus.DELIVERED,
                createdAt = now.minus(7, ChronoUnit.DAYS),
                isDemo = true,
                shippingAddress = "广东省深圳市南山区深南大道 10000 号（李女士 139****2233）",
                shipment = Shipment(
                    company = "中通快递",
                    trackingNo = "ZT0987654321",
                    state = "已签收",
                    events = listOf(
                        ShipmentEvent("已签收，感谢使用智能快递柜", "深圳", now.minus(5, ChronoUnit.DAYS)),
                    ),
                ),
            ),
            Order(
                id = "DY-20261116-004",
                platform = ShoppingPlatform.DOUYIN,
                title = "手冲咖啡豆组合",
                items = listOf(OrderItem("精品咖啡豆", "日晒耶加 / 2 袋", 1)),
                totalAmountFen = 12800,
                status = OrderStatus.TO_PAY,
                createdAt = now.minus(9, ChronoUnit.DAYS),
                isDemo = true,
                shippingAddress = "上海市浦东新区张江高科园区亮秀路 112 号",
            ),
        ),
    )

    override fun observeOrders(): Flow<List<Order>> = orders

    fun snapshot(): List<Order> = orders.value

    override suspend fun refresh() {
        // Demo 数据无需联网；真实实现调用各平台 connector 后更新 StateFlow。
    }
}