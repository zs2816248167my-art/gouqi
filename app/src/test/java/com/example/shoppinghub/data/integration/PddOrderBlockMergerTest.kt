package com.example.shoppinghub.data.integration

import org.junit.Assert.assertEquals
import org.junit.Test

class PddOrderBlockMergerTest {
    @Test
    fun structuredOrdersTakePriorityAndDomFillsMissingOrders() {
        val structured = listOf(
            "订单号: PDD-100001\n无线耳机\n实付款: ¥12.00\n待发货",
        )
        val dom = listOf(
            "订单号: PDD-100001\n无线耳机\n订单金额: ¥12.00\n待发货\n查看更多",
            "订单号: PDD-100002\n充电器\n实付款: ¥8.00\n待收货",
        )

        assertEquals(
            listOf(structured.single(), dom.last()),
            PddOrderBlockMerger.merge(structured, dom),
        )
    }
}
