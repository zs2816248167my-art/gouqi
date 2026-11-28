package com.example.shoppinghub.data.integration

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebOrderScanAccumulatorTest {
    @Test
    fun accumulatesOrdersAcrossBatchesAndDeduplicatesThem() {
        val accumulator = WebOrderScanAccumulator(maxOrders = 10, idleBottomRoundsToFinish = 3)
        val first = "订单号 PDD20261126001\n水果礼盒\n¥88.00"
        val second = "订单号 PDD20261126002\n无线耳机\n¥199.00"

        val firstProgress = accumulator.addBatch(listOf(first), atBottom = false, isLoading = false)
        val secondProgress = accumulator.addBatch(listOf(first, second), atBottom = false, isLoading = false)

        assertEquals(1, firstProgress.addedCount)
        assertEquals(1, secondProgress.addedCount)
        assertEquals(2, accumulator.snapshot().size)
    }

    @Test
    fun loadingOrNewOrdersResetBottomIdleRounds() {
        val accumulator = WebOrderScanAccumulator(maxOrders = 10, idleBottomRoundsToFinish = 2)
        val order = "订单号 PDD20261126001\n水果礼盒\n¥88.00"

        assertFalse(accumulator.addBatch(emptyList(), atBottom = true, isLoading = false).isComplete)
        assertFalse(accumulator.addBatch(emptyList(), atBottom = true, isLoading = true).isComplete)
        assertFalse(accumulator.addBatch(listOf(order), atBottom = true, isLoading = false).isComplete)
        assertFalse(accumulator.addBatch(emptyList(), atBottom = true, isLoading = false).isComplete)
        assertTrue(accumulator.addBatch(emptyList(), atBottom = true, isLoading = false).isComplete)
    }

    @Test
    fun completesWhenOrderSafetyLimitIsReached() {
        val accumulator = WebOrderScanAccumulator(maxOrders = 1)

        val progress = accumulator.addBatch(
            listOf("订单号 PDD20261126001\n水果礼盒\n¥88.00"),
            atBottom = false,
            isLoading = true,
        )

        assertEquals(1, progress.orderCount)
        assertTrue(progress.isComplete)
        assertTrue(progress.reachedLimit)
    }

    @Test
    fun contentGrowthAtBottomRestartsTheIdleWindow() {
        val accumulator = WebOrderScanAccumulator(maxOrders = 10, idleBottomRoundsToFinish = 2)

        assertFalse(accumulator.addBatch(emptyList(), true, false, contentExtent = 1000).isComplete)
        assertFalse(accumulator.addBatch(emptyList(), true, false, contentExtent = 1400).isComplete)
        assertFalse(accumulator.addBatch(emptyList(), true, false, contentExtent = 1400).isComplete)
        assertTrue(accumulator.addBatch(emptyList(), true, false, contentExtent = 1400).isComplete)
    }

    @Test
    fun structuredBlockReplacesLongerDomBlockForSameOrder() {
        val accumulator = WebOrderScanAccumulator(maxOrders = 10)
        val orderId = "PDD20261126001"
        val domBlock = "订单号 $orderId\n水果礼盒\n¥88.00\n其他页面文字补充"
        val structuredBlock = "订单号 $orderId\n水果礼盒\n¥88.00\n运单号 ZTO123456789"

        accumulator.addBatch(listOf(domBlock), atBottom = false, isLoading = false)
        accumulator.addBatch(
            listOf(structuredBlock),
            atBottom = false,
            isLoading = false,
            preferredOrderIds = setOf(orderId),
        )

        assertEquals(structuredBlock, accumulator.snapshot().single())
    }
}
