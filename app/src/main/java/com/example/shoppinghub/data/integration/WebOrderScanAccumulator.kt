package com.example.shoppinghub.data.integration

data class WebOrderScanProgress(
    val orderCount: Int,
    val addedCount: Int,
    val isComplete: Boolean,
    val reachedLimit: Boolean,
)

class WebOrderScanAccumulator(
    private val maxOrders: Int = DEFAULT_MAX_ORDERS,
    private val idleBottomRoundsToFinish: Int = DEFAULT_IDLE_BOTTOM_ROUNDS,
) {
    private val blocksByOrderId = linkedMapOf<String, String>()
    private var idleBottomRounds = 0
    private var previousContentExtent: Int? = null

    init {
        require(maxOrders > 0)
        require(idleBottomRoundsToFinish > 0)
    }

    fun addBatch(
        blocks: List<String>,
        atBottom: Boolean,
        isLoading: Boolean,
        contentExtent: Int? = null,
        preferredOrderIds: Set<String> = emptySet(),
    ): WebOrderScanProgress {
        var added = 0
        blocks.forEach { block ->
            val orderId = orderIdPattern.find(block)?.groupValues?.getOrNull(1) ?: return@forEach
            val previous = blocksByOrderId[orderId]
            if (previous == null && blocksByOrderId.size < maxOrders) {
                blocksByOrderId[orderId] = block
                added++
            } else if (previous != null && (orderId in preferredOrderIds || block.length > previous.length)) {
                blocksByOrderId[orderId] = block
            }
        }

        val contentChanged = contentExtent != null && previousContentExtent != null &&
            contentExtent != previousContentExtent
        if (contentExtent != null) previousContentExtent = contentExtent

        if (atBottom && !isLoading && added == 0 && !contentChanged) {
            idleBottomRounds++
        } else {
            idleBottomRounds = 0
        }

        val reachedLimit = blocksByOrderId.size >= maxOrders
        return WebOrderScanProgress(
            orderCount = blocksByOrderId.size,
            addedCount = added,
            isComplete = reachedLimit || idleBottomRounds >= idleBottomRoundsToFinish,
            reachedLimit = reachedLimit,
        )
    }

    fun snapshot(): List<String> = blocksByOrderId.values.toList()

    private companion object {
        const val DEFAULT_MAX_ORDERS = 5_000
        const val DEFAULT_IDLE_BOTTOM_ROUNDS = 20
        val orderIdPattern = Regex("(?:订单号|订单编号|交易单号|订单ID)\\s*[:：]?\\s*([A-Za-z0-9-]{6,})")
    }
}
