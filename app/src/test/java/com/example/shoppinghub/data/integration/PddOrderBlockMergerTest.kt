package com.example.shoppinghub.data.integration

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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

    @Test
    fun duplicateDomBlockFillsMissingImageAndAddress() {
        val structured = listOf(
            "订单号: PDD-100001\n无线耳机\n实付款: ¥12.00\n待发货",
        )
        val dom = listOf(
            "订单号: PDD-100001\n图片: https://img.pddpic.com/earbuds.jpg\n收货地址: 广东省深圳市南山区科技路88号",
        )

        val merged = PddOrderBlockMerger.merge(structured, dom).single()

        assertTrue(merged.contains("图片: https://img.pddpic.com/earbuds.jpg"))
        assertTrue(merged.contains("收货地址: 广东省深圳市南山区科技路88号"))
    }
}
