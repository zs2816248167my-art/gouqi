package com.example.shoppinghub.data.integration

import com.example.shoppinghub.data.model.Order
import com.example.shoppinghub.data.model.ShoppingPlatform

enum class BuyerOrderAccess { DOCUMENTED, NOT_CONFIRMED }

data class PlatformIntegrationSpec(
    val platform: ShoppingPlatform,
    val buyerOrderAccess: BuyerOrderAccess,
    val capabilitySummary: String,
    val nextStep: String,
    val officialReference: String,
)

object PlatformIntegrationCatalog {
    val all = listOf(
        PlatformIntegrationSpec(ShoppingPlatform.JD, BuyerOrderAccess.NOT_CONFIRMED, "已查到的开放接口主要面向商家订单，个人买家订单权限待确认。", "向京东开放平台确认个人买家订单接口、应用类别和数据权限。", "https://open.jd.com/"),
        PlatformIntegrationSpec(ShoppingPlatform.PDD, BuyerOrderAccess.NOT_CONFIRMED, "公开接入资料主要描述店铺订单，个人买家订单权限待控制台确认。", "在拼多多开放平台确认应用资质、授权类型及买家订单接口权限。", "https://open.pinduoduo.com/application/document/browse"),
        PlatformIntegrationSpec(ShoppingPlatform.TAOBAO, BuyerOrderAccess.DOCUMENTED, "官方文档提供买家订单查询，范围为近 3 个月，且需用户授权。", "申请买家订单 API 权限，并部署服务端 OAuth 回调和令牌存储。", "https://developer.alibaba.com/doc2/apiDetail.htm?apiId=45"),
        PlatformIntegrationSpec(ShoppingPlatform.TMALL, BuyerOrderAccess.NOT_CONFIRMED, "需确认淘宝买家订单接口的授权范围是否包含目标天猫订单。", "与淘宝开放平台确认天猫订单覆盖范围和可申请的授权权限。", "https://developer.alibaba.com/doc2/apiDetail.htm?apiId=45"),
        PlatformIntegrationSpec(ShoppingPlatform.DOUYIN, BuyerOrderAccess.NOT_CONFIRMED, "抖店订单接口基于店铺授权，不能视为消费者个人订单接口。", "向抖店开放平台确认买家订单能力；店铺订单需单独按商家授权接入。", "https://op.jinritemai.com/docs/guide-docs/205"),
    )
    fun forPlatform(platform: ShoppingPlatform): PlatformIntegrationSpec = all.first { it.platform == platform }
}

data class PlatformConnection(val platform: ShoppingPlatform, val accountLabel: String, val connectedAtEpochMillis: Long, val lastSyncAtEpochMillis: Long? = null)
data class PlatformSyncResult(val orders: List<Order>, val nextCursor: String? = null)

interface PlatformConnector {
    val platform: ShoppingPlatform
    suspend fun beginAuthorization(): String
    suspend fun syncOrders(cursor: String? = null): PlatformSyncResult
    suspend fun disconnect()
}

class PlatformConnectorRegistry(connectors: List<PlatformConnector>) {
    private val byPlatform = connectors.associateBy(PlatformConnector::platform)
    fun connectorFor(platform: ShoppingPlatform): PlatformConnector? = byPlatform[platform]
    fun registeredPlatforms(): Set<ShoppingPlatform> = byPlatform.keys
}
