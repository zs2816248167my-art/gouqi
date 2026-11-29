package com.example.shoppinghub.data.tracking

data class CarrierInfo(
    val displayName: String,
    val kuaidi100Code: String,
    val kdniaoCode: String,
)

object ExpressCarrierDetector {
    private val knownCarriers = listOf(
        CarrierInfo("顺丰速运", "shunfeng", "SF") to listOf("顺丰速运", "顺丰"),
        CarrierInfo("京东物流", "jd", "JD") to listOf("京东物流", "京东快递", "京东"),
        CarrierInfo("中通快递", "zhongtong", "ZTO") to listOf("中通快递", "中通"),
        CarrierInfo("圆通速递", "yuantong", "YTO") to listOf("圆通速递", "圆通"),
        CarrierInfo("申通快递", "shentong", "STO") to listOf("申通快递", "申通"),
        CarrierInfo("韵达快递", "yunda", "YD") to listOf("韵达快递", "韵达"),
        CarrierInfo("极兔速递", "jtexpress", "JTSD") to listOf("极兔速递", "极兔"),
        CarrierInfo("中国邮政", "youzhengguonei", "YZPY") to listOf("中国邮政", "邮政快递", "邮政", "EMS", "ems"),
        CarrierInfo("德邦快递", "debangkuaidi", "DBL") to listOf("德邦快递", "德邦物流", "德邦"),
        CarrierInfo("百世快递", "huitongkuaidi", "HTKY") to listOf("百世快递", "百世汇通", "百世"),
        CarrierInfo("菜鸟裹裹", "cainiao", "CN") to listOf("菜鸟速递", "菜鸟裹裹", "菜鸟"),
    )

    fun detect(carrierName: String = "", trackingNo: String = ""): CarrierInfo? {
        val cleanName = carrierName.trim()
        if (cleanName.isNotEmpty()) {
            knownCarriers.firstOrNull { (_, aliases) ->
                aliases.any { alias -> cleanName.contains(alias, ignoreCase = true) }
            }?.let { return it.first }
        }

        val code = trackingNo.trim().uppercase()
        if (code.length < 8) return null
        return when {
            code.startsWith("SF") -> findByName("顺丰速运")
            code.startsWith("JD") -> findByName("京东物流")
            code.startsWith("JT") -> findByName("极兔速递")
            code.startsWith("YT") -> findByName("圆通速递")
            code.startsWith("ZT") || code.startsWith("73") || code.startsWith("75") || code.startsWith("78") -> findByName("中通快递")
            code.startsWith("77") || code.startsWith("ST") -> findByName("申通快递")
            code.startsWith("43") || code.startsWith("46") || code.startsWith("31") || code.startsWith("YD") -> findByName("韵达快递")
            code.startsWith("DPK") || code.startsWith("DBL") -> findByName("德邦快递")
            code.startsWith("97") || code.startsWith("98") || code.startsWith("EA") || code.startsWith("EB") -> findByName("中国邮政")
            else -> null
        }
    }

    private fun findByName(name: String): CarrierInfo? =
        knownCarriers.firstOrNull { it.first.displayName == name }?.first
}
