package com.example.shoppinghub.data.integration

object PddOrderBlockMerger {
    private val orderIdPattern = Regex("(?:订单号|订单编号|交易单号|订单ID)\\s*[:：]?\\s*([A-Za-z0-9-]{6,})")

    fun orderId(block: String): String? = orderIdPattern.find(block)?.groupValues?.getOrNull(1)

    fun merge(structuredBlocks: List<String>, domBlocks: List<String>): List<String> {
        val blocksByOrderId = linkedMapOf<String, String>()
        (structuredBlocks + domBlocks).forEach { block ->
            val orderId = orderId(block) ?: return@forEach
            val primary = blocksByOrderId[orderId]
            blocksByOrderId[orderId] = if (primary == null) {
                block
            } else {
                WebOrderPageParser.mergeMissingDomFields(primary, block, orderId)
            }
        }
        return blocksByOrderId.values.toList()
    }
}
