package com.example.shoppinghub.data.integration

import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.shoppinghub.data.model.ShoppingPlatform
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

@RunWith(AndroidJUnit4::class)
class PlatformOrderPageScriptInstrumentedTest {
    @Test
    fun jingDongLieBiaoLeiJiaDuoHangShuLiang() {
        val yeMian = """
            <html><body><table><tbody id="tb-JD123456">
              <tr><td class="p-name">耳机</td><td class="goods-number">2</td>
              <td class="amount">¥59.00</td><td class="order-status">待发货</td></tr>
              <tr><td class="p-name">充电线</td><td class="goods-number">×3</td></tr>
            </tbody></table></body></html>
        """.trimIndent()
        val jieGuo = evaluate(html = yeMian, baseUrl = orderPageUrl(ShoppingPlatform.JD),
            script = PlatformOrderPageScript.scanScriptFor(ShoppingPlatform.JD, autoScroll = false))
        assertEquals(5, jieGuo.getJSONArray("structuredOrders").getJSONObject(0).getInt("quantity"))
    }

    @Test
    fun pinDuoDuoBuQuanQuHuaBingGuoLvZhanWeiTu() {
        val yeMian = """
            <html><body>全部订单<script>
            window.rawData = {ordersStore:{orders:[{
              orderSn:'261212-123456789', orderAmountCent:5990, orderTime:1797062400, orderStatusPrompt:'待发货',
              orderGoods:[{goodsName:'耳机',goodsNumber:2,hdThumbUrl:'//img.pddpic.com/placeholder.jpg',thumbUrl:'//img.pddpic.com/ear.jpg'}],
              addressInfo:{cityName:'杭州市',districtName:'西湖区',address:'文三路100号'}
            }]}};
            </script></body></html>
        """.trimIndent()
        val jieGuo = evaluate(html = yeMian, baseUrl = orderPageUrl(ShoppingPlatform.PDD),
            script = PddOrderPageScript.scanScript(autoScroll = false))
        val dingDan = jieGuo.getJSONArray("orders").getJSONObject(0)
        assertEquals("杭州市西湖区文三路100号", dingDan.getString("shippingAddress"))
        assertEquals("https://img.pddpic.com/ear.jpg", dingDan.getString("imageUrl"))
    }

    @Test
    fun jingDongFenHangDiZhiBuHunRuTuiHuoXinXi() {
        val bianHao = "JD2026120500012345"
        val yeMian = """
            <html><body><main class="order-detail" data-order-id="$bianHao">
              <div>订单号：$bianHao</div>
              <div>退货地址：广东省深圳市南山区示例路5号</div>
              <div>收货信息</div><div>张* 138****0000</div>
              <div>浙江省 杭州市 西湖区</div><div>文三路100号 2栋302室</div>
              <div>商品总价 ¥99.00</div>
            </main></body></html>
        """.trimIndent()
        val jieGuo = evaluate(html = yeMian,
            baseUrl = "https://details.jd.com/normal/item.action?orderid=$bianHao",
            script = PlatformOrderPageScript.EXTRACT_ACTIVE_DETAIL_PAGE_SCRIPT)
        assertEquals("浙江省 杭州市 西湖区 文三路100号 2栋302室（张* 138****0000）", jieGuo.optString("shippingAddress"))
    }

    @Test
    fun jdDetailExposesViewLogisticsTargetWithoutTreatingTraceAsAddress() {
        val orderNumber = "JD2026120500012345"
        val html = """
            <html><body><main class="order-detail" data-order-id="$orderNumber">
              <div>订单号：$orderNumber</div>
              <div>商品名称：智能物流收纳箱</div>
              <div>实付款 ¥49.00</div><div>运输中</div>
              <div>陕西省西安市未央区凤城八路100号，包裹已到达转运中心</div>
              <a href="/order/track?orderId=$orderNumber">查看物流</a>
            </main></body></html>
        """.trimIndent()

        val payload = evaluate(
            html = html,
            baseUrl = "https://details.jd.com/normal/item.action?orderid=$orderNumber",
            script = PlatformOrderPageScript.EXTRACT_ACTIVE_DETAIL_PAGE_SCRIPT,
        )

        assertEquals("https://details.jd.com/order/track?orderId=$orderNumber", payload.optString("logisticsUrl"))
        assertEquals("", payload.optString("shippingAddress"))
    }

    @Test
    fun jdDetailImportsFullTimelineAndKeepsDeliveryTraceOutOfAddress() {
        val orderNumber = "JD2026120500012345"
        val html = """
            <html><head><style>
              .track-list { height: 140px; overflow-y: auto; }
              .trace-item { height: 74px; overflow: hidden; }
            </style><script>
              window.fixturePage = 0;
              window.fixturePages = [
                '<div class="trace-item"><div>2026-12-03/周四 23:55:28</div><div>运输中</div><div>您的订单已从分拣中心发往下一站</div></div>'
              ];
              window.addEventListener('DOMContentLoaded', () => {
                const list = document.querySelector('.track-list');
                list.addEventListener('scroll', () => {
                  if (list.scrollTop + list.clientHeight >= list.scrollHeight - 2 && window.fixturePage < window.fixturePages.length) {
                    const page = window.fixturePages[window.fixturePage++];
                    setTimeout(() => list.insertAdjacentHTML('beforeend', page), 40);
                  }
                });
              });
            </script></head><body><main class="order-detail" data-order-id="$orderNumber">
              <div>订单号：$orderNumber</div>
              <div>商品名称：智能物流收纳箱</div>
              <div>实付款 ¥49.00</div><div>运输中</div>
              <button data-href="/orderTrack/orderTrace.action?orderId=$orderNumber">订单轨迹 &gt;</button>
              <section class="track-list">
                <div class="trace-item"><div>2026-12-04/周五 10:37:15</div><div>已签收</div><div>您的订单已送达至北京市海淀区中关村大街1号（张先生）</div></div>
                <div class="trace-item"><div>08:55:54</div><div>派送中</div><div>您的订单正在派送中，请保持电话畅通</div></div>
              </section>
              <div>收货地址：广东省深圳市南山区科技路88号（李先生 138****1234）</div>
            </main></body></html>
        """.trimIndent()

        val payload = evaluate(
            html = html,
            baseUrl = "https://details.jd.com/normal/item.action?orderid=$orderNumber",
            script = PlatformOrderPageScript.EXTRACT_ACTIVE_DETAIL_PAGE_SCRIPT,
            resultScript = """
                (() => {
                  const payload = JSON.parse(${PlatformOrderPageScript.EXTRACT_ACTIVE_DETAIL_PAGE_SCRIPT});
                  return JSON.stringify(payload.timelineComplete ? payload : {waiting: true});
                })()
            """.trimIndent(),
        )

        assertEquals(
            "https://details.jd.com/orderTrack/orderTrace.action?orderId=$orderNumber",
            payload.optString("logisticsUrl"),
        )
        assertEquals("广东省深圳市南山区科技路88号（李先生 138****1234）", payload.optString("shippingAddress"))
        assertTrue("滚动到底且内容稳定后才完成：$payload", payload.getBoolean("timelineComplete"))
        val events = payload.getJSONArray("events")
        assertEquals("已累计滚动区域中的所有节点：$payload", 3, events.length())
        assertEquals("2026-12-04 10:37:15", events.getJSONObject(0).getString("time"))
        assertEquals("2026-12-04 08:55:54", events.getJSONObject(1).getString("time"))
        assertTrue(events.getJSONObject(0).getString("context").contains("订单已送达"))
        assertTrue(events.getJSONObject(2).getString("context").contains("发往下一站"))
    }

    @Test
    fun completeOrderScopeRequiresExplicitAllTabAndLastPageEvidence() {
        listOf(ShoppingPlatform.TAOBAO, ShoppingPlatform.PDD).forEach { platform ->
            val payload = evaluate(
                html = "<html><body><div role='tab' aria-selected='true'>全部订单</div><main>暂无订单</main><button disabled>下一页</button></body></html>",
                baseUrl = orderPageUrl(platform),
                script = PlatformOrderPageScript.scanScriptFor(platform, autoScroll = false),
            )
            assertTrue("全部订单范围未被识别：$payload", payload.getBoolean("allOrdersScope"))
            assertTrue("有效空列表应形成末页证据：$payload", payload.getBoolean("reachedEnd"))
            val filtered = evaluate(
                html = "<html><body><div role='tab' aria-selected='true'>待收货</div><main>暂无订单</main></body></html>",
                baseUrl = orderPageUrl(platform),
                script = PlatformOrderPageScript.scanScriptFor(platform, autoScroll = false),
            )
            assertEquals(false, filtered.getBoolean("allOrdersScope"))
        }
    }

    @Test
    fun enabledNextPagePreventsCompleteSnapshotEvenAtDocumentBottom() {
        val payload = evaluate(
            html = "<html><body><div role='tab' aria-selected='true'>全部订单</div><main>我的订单</main><button>下一页</button></body></html>",
            baseUrl = orderPageUrl(ShoppingPlatform.TAOBAO),
            script = PlatformOrderPageScript.scanScriptFor(ShoppingPlatform.TAOBAO, autoScroll = false),
        )
        assertTrue(payload.getBoolean("allOrdersScope"))
        assertEquals(false, payload.getBoolean("reachedEnd"))
    }

    @Test
    fun payloadLimitCannotTurnAClippedPageIntoCompleteSnapshot() {
        listOf(120, 121).forEach { orderCount ->
            val ordersHtml = (1..orderCount).joinToString("\n") { index ->
                val number = "2026120100000${index.toString().padStart(6, '0')}"
                """
                    <section class="js-order-container" data-id="$number">
                      <div>订单号：$number</div>
                      <div class="item-title">无线机械键盘商品 $index</div>
                      <div class="actual-fee">268.00</div><div class="status">待收货</div>
                    </section>
                """.trimIndent()
            }
            val payload = evaluate(
                html = "<html><body><div role='tab' aria-selected='true'>全部订单</div><main>$ordersHtml</main><button disabled>下一页</button></body></html>",
                baseUrl = orderPageUrl(ShoppingPlatform.TAOBAO),
                script = """
                    (() => {
                      document.scrollingElement.scrollTop = document.scrollingElement.scrollHeight;
                      return ${PlatformOrderPageScript.scanScriptFor(ShoppingPlatform.TAOBAO, autoScroll = false)};
                    })()
                """.trimIndent(),
            )
            val truncated = orderCount > 120
            assertEquals(120, payload.getJSONArray("structuredOrders").length())
            assertEquals(120, payload.getJSONArray("blocks").length())
            assertTrue(payload.getBoolean("allOrdersScope"))
            assertEquals("载荷截断证据与实际订单数不符：$orderCount", truncated, payload.getBoolean("payloadTruncated"))
            assertEquals(!truncated, payload.getBoolean("reachedEnd"))
            assertEquals(
                "被截断的单页不能授权删除对账：$orderCount",
                !truncated,
                PlatformSnapshotEvidence(
                    accountKey = "test-account",
                    authenticated = payload.getBoolean("authenticated"),
                    allOrdersScope = payload.getBoolean("allOrdersScope"),
                    reachedEnd = payload.getBoolean("reachedEnd"),
                    truncated = payload.getBoolean("payloadTruncated"),
                ).permitsReconciliation,
            )
        }
    }

    @Test
    fun scannerReadsVisibleImageAndAddressOnSupportedOrderPages() {
        val platforms = listOf(
            ShoppingPlatform.JD,
            ShoppingPlatform.TAOBAO,
            ShoppingPlatform.TMALL,
            ShoppingPlatform.DOUYIN,
            ShoppingPlatform.PDD,
        )

        platforms.forEach { platform ->
            val payload = evaluate(
                html = orderPageHtml,
                baseUrl = orderPageUrl(platform),
                script = PlatformOrderPageScript.scanScriptFor(platform, autoScroll = false),
            )
            val blocks = payload.optJSONArray("blocks") ?: JSONArray()
            val orderBlock = (0 until blocks.length())
                .mapNotNull(blocks::optString)
                .firstOrNull { it.contains(orderNumber) }

            assertNotNull("${platform.name} order block missing: $payload", orderBlock)
            assertTrue("${platform.name} image missing: $payload", orderBlock.orEmpty().contains(imageUrl))
            assertTrue("${platform.name} address missing: $payload", orderBlock.orEmpty().contains(address))
        }
    }

    @Test
    fun jdScannerRecognizesVoiceVerificationChallenge() {
        val payload = evaluate(
            html = "<html><body><main>请接听语音验证码后继续</main></body></html>",
            baseUrl = orderPageUrl(ShoppingPlatform.JD),
            script = PlatformOrderPageScript.scanScriptFor(ShoppingPlatform.JD, autoScroll = false),
        )

        assertTrue("京东语音验证没有被识别为安全挑战: $payload", payload.optBoolean("riskChallenge"))
    }

    @Test
    fun taobaoDetailUsesOnlyDataForOrderInTradeIdUrl() {
        val html = """
            <html><head><script>
              window.__shoppingHubCapturedDetails = new Map([
                ["TB20261130001", {orderNumber:"TB20261130001", shippingAddress:"广东省深圳市南山区科技路88号"}],
                ["TB20261130002", {orderNumber:"TB20261130002", shippingAddress:"浙江省杭州市余杭区文一西路969号"}]
              ]);
            </script></head><body><main>订单详情</main></body></html>
        """.trimIndent()

        val payload = evaluate(
            html = html,
            baseUrl = "https://buyertrade.taobao.com/trade/detail/trade_item_detail.htm?trade_id=TB20261130002",
            script = PlatformOrderPageScript.EXTRACT_ACTIVE_DETAIL_PAGE_SCRIPT,
        )

        assertEquals("TB20261130002", payload.optString("orderNumber"))
        assertEquals("浙江省杭州市余杭区文一西路969号", payload.optString("shippingAddress"))
    }

    @Test
    fun taobaoListAndDetailReadResponsiveLazyAndBackgroundProductImages() {
        val imageNodes = listOf(
            "<img data-lazy-src=\"$imageUrl\" src=\"https://img.alicdn.com/placeholder.png\" width=\"80\" height=\"80\">",
            "<img src=\"https://img.alicdn.com/small.jpg\" data-srcset=\"https://img.alicdn.com/small.jpg 80w, $imageUrl 640w\" width=\"80\" height=\"80\">",
            "<img srcset=\"$imageUrl 1x, $imageUrl 2x\" width=\"80\" height=\"80\">",
            "<img data-srcset=\"$imageUrl 1x, $imageUrl 2x\" width=\"80\" height=\"80\">",
            "<img data-ks-lazyload=\"$imageUrl\" width=\"80\" height=\"80\">",
            "<img data-lazyload=\"$imageUrl\" width=\"80\" height=\"80\">",
            "<div style=\"background-image:url('$imageUrl');width:80px;height:80px\"></div>",
        )
        imageNodes.forEach { imageNode ->
            val html = """
                <html><body><main class="js-order-container" data-id="$orderNumber" data-order-id="$orderNumber">
                  <div>订单号：$orderNumber</div>
                  <section class="recommend"><img src="https://img.alicdn.com/recommend.jpg" width="80" height="80">
                    <div style="background-image:url('https://img.alicdn.com/recommend-bg.jpg');width:80px;height:80px"></div>
                    <div>推荐草莓 ¥9.90</div>
                  </section>
                  <section class="order-product" data-order-id="TB20261130098">
                    <div style="background-image:url('https://img.alicdn.com/other-order.jpg');width:80px;height:80px"></div>
                    <div>其他订单商品</div>
                  </section>
                  <section class="order-product" data-id="SKU12345678">$imageNode<div class="item-title">本订单无线耳机</div></section>
                  <div class="actual-fee">39.90</div><div class="status">已完成</div>
                  <div>收货地址：$address</div>
                </main></body></html>
            """.trimIndent()
            val listPayload = evaluate(
                html = html,
                baseUrl = orderPageUrl(ShoppingPlatform.TAOBAO),
                script = PlatformOrderPageScript.scanScriptFor(ShoppingPlatform.TAOBAO, autoScroll = false),
            )
            val blocks = listPayload.getJSONArray("blocks")
            val orderBlock = (0 until blocks.length()).map(blocks::getString).first { it.contains(orderNumber) }
            assertTrue("淘宝列表图片来源未读取: $imageNode, $listPayload", orderBlock.contains(imageUrl))

            val detailPayload = evaluate(
                html = html,
                baseUrl = "https://buyertrade.taobao.com/trade/detail/trade_item_detail.htm?trade_id=$orderNumber",
                script = PlatformOrderPageScript.EXTRACT_ACTIVE_DETAIL_PAGE_SCRIPT,
            )
            assertEquals("淘宝详情图片来源未读取: $imageNode, $detailPayload", imageUrl, detailPayload.getString("imageUrl"))
        }
    }

    @Test
    fun taobaoNativeOrderContainersReadOnlyTheirOwnBackgroundImages() {
        val expectedImages = linkedMapOf(
            "2026120100000000001" to "https://img.alicdn.com/imgextra/i1/100000000/native-first.jpg",
            "2026120100000000002" to "https://img.alicdn.com/imgextra/i1/100000000/native-second.jpg",
        )
        val recommendation = """
            <section class="itemCard--abc123">
              <a class="image--rec" href="https://item.taobao.com/item.htm?id=99999999"
                style="display:block;width:94px;height:94px;background-image:url('https://img.alicdn.com/recommended.jpg')"></a>
              <div>推荐商品 ¥9.90</div>
            </section>
        """.trimIndent()
        val ordersHtml = expectedImages.entries.mapIndexed { index, (number, expectedImage) ->
            """
                <div class="trade-bought-list-order-container" id="shopOrderContainer_$number">
                  <div>订单号：$number</div>
                  ${if (index == 0) recommendation else ""}
                  <div class="trade-bought-list-order-info">
                    <a class="image--abc123" href="https://item.taobao.com/item.htm?id=${12345678 + index}"
                      style="display:block;width:94px;height:94px;background-image:url('$expectedImage')"></a>
                    <div>本订单无线耳机商品名称 $index</div>
                    <div>实付款 ¥268.00</div><div>已完成</div>
                  </div>
                  ${if (index == 1) recommendation else ""}
                </div>
            """.trimIndent()
        }.joinToString("\n")
        val html = "<html><body><main>$ordersHtml</main></body></html>"

        listOf(ShoppingPlatform.TAOBAO, ShoppingPlatform.TMALL).forEach { platform ->
            val payload = evaluate(
                html = html,
                baseUrl = orderPageUrl(platform),
                script = PlatformOrderPageScript.scanScriptFor(platform, autoScroll = false),
            )
            val blocks = payload.getJSONArray("blocks")
            expectedImages.forEach { (number, expectedImage) ->
                val block = (0 until blocks.length()).map(blocks::getString)
                    .firstOrNull { it.contains(number) }
                assertNotNull("${platform.name} 原生订单块缺失: $number, $payload", block)
                val actualImage = block.orEmpty().lineSequence()
                    .firstOrNull { it.startsWith("图片: ") }?.removePrefix("图片: ")
                assertEquals("${platform.name} 原生背景图丢失或串单: $number, $payload", expectedImage, actualImage)
                assertTrue("推荐商品图片不得进入订单: $payload", !block.orEmpty().contains("recommended.jpg"))
            }
        }
    }

    @Test
    fun taobaoDetailKeepsSiblingProductDataWhenOrderInfoOnlyContainsMetadata() {
        listOf("pic", "picUrl", "imageUrl", "pic_url").forEach { imageField ->
            val mainOrder = JSONObject()
                .put("id", orderNumber)
                .put("orderInfo", JSONObject().put("id", orderNumber))
                .put("subOrders", JSONArray().put(JSONObject().put("itemInfo", JSONObject().put("title", "本订单无线耳机").put(imageField, imageUrl))))
                .put("payInfo", JSONObject().put("actualFee", "39.90"))
                .put("statusInfo", JSONObject().put("text", "已完成"))
            val direct = JSONObject(mainOrder.toString()).put("orderId", orderNumber)
            val other = JSONObject(mainOrder.toString())
                .put("id", "TB20261130098")
                .put("orderInfo", JSONObject().put("id", "TB20261130098"))
                .put("subOrders", JSONArray().put(JSONObject().put("itemInfo", JSONObject().put("title", "其他订单商品").put(imageField, "https://img.alicdn.com/other.jpg"))))
            val list = JSONObject().put("mainOrders", JSONArray().put(other).put(mainOrder))

            listOf(direct, list).forEach { data ->
                val payload = evaluate(
                    html = "<html><head><script>window.__INITIAL_DATA__ = $data;</script></head><body>订单详情</body></html>",
                    baseUrl = "https://buyertrade.taobao.com/trade/detail/trade_item_detail.htm?trade_id=$orderNumber",
                    script = PlatformOrderPageScript.EXTRACT_ACTIVE_DETAIL_PAGE_SCRIPT,
                )
                assertEquals("元数据不得遮住当前单商品: $imageField, $payload", imageUrl, payload.getString("imageUrl"))
                assertEquals("本订单无线耳机", payload.getString("title"))
            }
        }
    }

    @Test
    fun logisticsDetailIgnoresProductCardsWithoutRecommendationHeading() {
        val payload = evaluate(
            html = """
                <html><body><main class="goods-express">
                  <section class="x71">
                    <div>中通快递 运单号：ZTO1234567890</div>
                    <div>【西安市】快件已到达西安转运中心</div>
                    <div>2026-11-30 12:00:00</div>
                  </section>
                  <section class="x93">
                    <a href="/goods.html?goods_id=12345678">
                      <img src="https://img.pddpic.com/recommend.jpg" width="80" height="80">
                      <div>【海底捞】11月新货牛油火锅面127g桶装速食（承诺明天送达）</div>
                    </a>
                    <div class="address">四川省成都市推荐商品路88号</div>
                    <div>【新口味】百事可乐开心果巧克力味330ml*4罐无糖汽水</div>
                    <div>【顺丰】四川大凉山草莓新鲜水果【15天内发货】</div>
                    <div>【2提】11月伊利安慕希酸奶200g*8盒整箱</div>
                  </section>
                </main></body></html>
            """.trimIndent(),
            baseUrl = "https://yangkeduo.com/goods_express.html?order_sn=PDD20261130001",
            script = PlatformOrderPageScript.EXTRACT_ACTIVE_DETAIL_PAGE_SCRIPT,
        )

        val events = payload.getJSONArray("events")
        assertEquals("推荐商品不得混入物流: $payload", 1, events.length())
        assertEquals("【西安市】快件已到达西安转运中心", events.getJSONObject(0).getString("context"))
        assertEquals("ZTO1234567890", payload.optString("trackingNo"))
        assertEquals("", payload.optString("shippingAddress"))
        assertEquals("", payload.optString("imageUrl"))
        assertEquals("", payload.optString("title"))
        assertEquals("", payload.optString("etaHint"))
    }

    @Test
    fun detailDoesNotReadAddressOrLogisticsFromOtherOrdersOrRecommendationObjects() {
        val payload = evaluate(
            html = """
                <html><head><script>
                  window.rawData = {
                    orderInfo: {
                      orderSn: "PDD20261130001",
                      recommendations: {
                        addressInfo: {province: "广东省", city: "深圳市", address: "推荐路88号"},
                        traces: [{context: "推荐包裹已签收", time: "2026-11-30 13:00:00"}]
                      },
                      otherOrder: {
                        orderSn: "PDD20261130002",
                        addressInfo: {province: "浙江省", city: "杭州市", address: "其他订单路99号"},
                        trackingNumber: "OTHER1234567890"
                      }
                    }
                  };
                </script></head><body>订单详情</body></html>
            """.trimIndent(),
            baseUrl = "https://yangkeduo.com/order.html?order_sn=PDD20261130001",
            script = PlatformOrderPageScript.EXTRACT_ACTIVE_DETAIL_PAGE_SCRIPT,
        )

        assertEquals("", payload.optString("shippingAddress"))
        assertEquals("", payload.optString("trackingNo"))
        assertEquals(0, payload.getJSONArray("events").length())
    }

    @Test
    fun logisticsIgnoresPlainDivProductCardsInsideCurrentOrderWithoutLinksOrHeading() {
        val payload = evaluate(
            html = """
                <html><body><main data-order-id="PDD20261130001">
                  <section>
                    <div>运单号：ZTO1234567890</div>
                    <div>【西安市】快件已到达西安转运中心</div>
                    <div>2026-11-30 12:00:00</div>
                  </section>
                  <div><div>
                    <img src="https://img.pddpic.com/recommend.jpg" width="80" height="80">
                    <div>【海底捞】11月牛油火锅面127g桶装速食（承诺明天送达）</div>
                    <div>¥19.90</div>
                    <div>收货地址：四川省成都市推荐商品路88号</div>
                  </div><div>
                    <img src="https://img.pddpic.com/other.jpg" width="80" height="80">
                    <div>【顺丰】草莓新鲜水果【15天内发货】</div>
                    <div>¥29.90</div>
                  </div></div>
                </main></body></html>
            """.trimIndent(),
            baseUrl = "https://yangkeduo.com/goods_express.html?order_sn=PDD20261130001",
            script = PlatformOrderPageScript.EXTRACT_ACTIVE_DETAIL_PAGE_SCRIPT,
        )

        assertEquals("ZTO1234567890", payload.getString("trackingNo"))
        assertEquals(1, payload.getJSONArray("events").length())
        assertEquals("【西安市】快件已到达西安转运中心", payload.getJSONArray("events").getJSONObject(0).getString("context"))
        assertEquals("", payload.optString("shippingAddress"))
        assertEquals("", payload.optString("imageUrl"))
        assertEquals("", payload.optString("etaHint"))
    }

    @Test
    fun detailPreservesCurrentOrderProductImageAndLogisticsLink() {
        val payload = evaluate(
            html = """
                <html><body>
                  <section data-order-id="PDD20261130001">
                    <div>订单号：PDD20261130001</div>
                    <a href="/goods.html?goods_id=11111111">
                      <img src="$imageUrl" width="80" height="80" alt="本订单商品">
                    </a>
                    <a href="/goods_express.html?order_sn=PDD20261130001">查看物流</a>
                    <div>运单号：ZTO1234567890</div>
                    <div>【西安市】快件已到达西安转运中心</div>
                    <div>2026-11-30 12:00:00</div>
                  </section>
                  <section>
                    <a href="/goods.html?goods_id=22222222">
                      <img src="https://img.pddpic.com/recommend.jpg" width="80" height="80">
                      <div>【顺丰】草莓新鲜水果【15天内发货】</div>
                    </a>
                  </section>
                </body></html>
            """.trimIndent(),
            baseUrl = "https://yangkeduo.com/order.html?order_sn=PDD20261130001",
            script = PlatformOrderPageScript.EXTRACT_ACTIVE_DETAIL_PAGE_SCRIPT,
        )

        assertEquals(imageUrl, payload.getString("imageUrl"))
        assertEquals("ZTO1234567890", payload.getString("trackingNo"))
        assertEquals(1, payload.getJSONArray("events").length())
    }

    @Test
    fun detailPreservesExplicitCurrentProductsWhenRecommendationsAndMultipleProductsExist() {
        val payload = evaluate(
            html = """
                <html><body><main data-order-id="PDD20261130001">
                  <div>订单号：PDD20261130001</div>
                  <section class="order-product"><a href="/goods.html?goods_id=11111111">
                    <img src="$imageUrl" width="80" height="80"><div>本订单无线耳机</div><div>¥19.90</div>
                  </a></section>
                  <section class="order-product"><a href="/goods.html?goods_id=22222222">
                    <img src="https://img.pddpic.com/second.jpg" width="80" height="80"><div>本订单第二件商品</div><div>¥29.90</div>
                  </a></section>
                  <section class="recommend"><a href="/goods.html?goods_id=33333333">
                    <img src="https://img.pddpic.com/recommend.jpg" width="80" height="80"><div>推荐商品</div><div>¥39.90</div>
                  </a></section>
                  <div>运单号：ZTO1234567890</div>
                </main></body></html>
            """.trimIndent(),
            baseUrl = "https://yangkeduo.com/order.html?order_sn=PDD20261130001",
            script = PlatformOrderPageScript.EXTRACT_ACTIVE_DETAIL_PAGE_SCRIPT,
        )

        assertEquals(imageUrl, payload.getString("imageUrl"))
        assertEquals("ZTO1234567890", payload.getString("trackingNo"))
    }

    @Test
    fun detailPreservesPlainSingleProductCardWithItsOwnCurrentOrderId() {
        val payload = evaluate(
            html = """
                <html><body><main>
                  <div data-order-id="PDD20261130001">
                    <img src="$imageUrl" width="80" height="80"><div>本订单无线耳机</div><div>¥19.90</div>
                  </div>
                  <div>运单号：ZTO1234567890</div>
                </main></body></html>
            """.trimIndent(),
            baseUrl = "https://yangkeduo.com/order.html?order_sn=PDD20261130001",
            script = PlatformOrderPageScript.EXTRACT_ACTIVE_DETAIL_PAGE_SCRIPT,
        )

        assertEquals(imageUrl, payload.getString("imageUrl"))
    }

    @Test
    fun detailPreservesPlainProductAndAddressWhenCurrentOrderNumberConfirmsSingleProductArea() {
        val payload = evaluate(
            html = """
                <html><body><main data-order-id="PDD20261130001">
                  <div>订单号：PDD20261130001</div>
                  <section>
                    <img data-src="$imageUrl" width="80" height="80"><div>本订单无线耳机</div><div>¥19.90</div>
                    <div>收货地址：浙江省杭州市西湖区文一路88号</div>
                  </section>
                </main></body></html>
            """.trimIndent(),
            baseUrl = "https://yangkeduo.com/order.html?order_sn=PDD20261130001",
            script = PlatformOrderPageScript.EXTRACT_ACTIVE_DETAIL_PAGE_SCRIPT,
        )

        assertEquals(imageUrl, payload.getString("imageUrl"))
        assertEquals("浙江省杭州市西湖区文一路88号", payload.getString("shippingAddress"))
    }

    @Test
    fun networkHookAssociatesNestedTracesWithTheirOrderAndSkipsRecommendations() {
        val payload = evaluateNetworkResponse(
            response = """
                {"orders":[
                  {"orderSn":"PDD20261130001","logisticsInfo":{
                    "orderSn":"PDD20261130001",
                    "trackingNumber":"ZTO1234567890",
                    "traces":[{"context":"【西安市】快件已到达转运中心","time":"2026-11-30 12:00:00"}]
                  },"recommendations":{"traces":[{"context":"推荐商品包裹已签收","time":"2026-11-30 14:00:00"}]}},
                  {"orderSn":"PDD20261130002","logisticsInfo":{
                    "trackingNumber":"OTHER1234567890",
                    "traces":[{"context":"另一订单包裹已签收","time":"2026-11-30 13:00:00"}]
                  }}
                ]}
            """.trimIndent(),
            requestUrl = "https://yangkeduo.com/proxy/api/order/list",
        )

        val details = payload.getJSONArray("details")
        val first = (0 until details.length()).map(details::getJSONObject)
            .first { it.getString("orderNumber") == "PDD20261130001" }
        val second = (0 until details.length()).map(details::getJSONObject)
            .first { it.getString("orderNumber") == "PDD20261130002" }
        assertEquals("【西安市】快件已到达转运中心", first.getJSONArray("events").getJSONObject(0).getString("context"))
        assertEquals("另一订单包裹已签收", second.getJSONArray("events").getJSONObject(0).getString("context"))
    }

    @Test
    fun networkHookRejectsExplicitOtherOrderLogisticsBeforeReadingFields() {
        listOf("logisticsInfo", "expressInfo", "express_info").forEach { logisticsKey ->
            listOf(
                "https://yangkeduo.com/proxy/api/order/detail?order_sn=PDD20261130001",
                "https://yangkeduo.com/proxy/api/order/list",
            ).forEach { requestUrl ->
                val response = JSONObject()
                    .put("orderSn", "PDD20261130001")
                    .put("trackingNumber", "ZTO1234567890")
                    .put(
                        logisticsKey,
                        JSONObject()
                            .put("orderSn", "PDD20261130002")
                            .put("trackingNumber", "OTHER1234567890")
                            .put("companyName", "其他订单快递")
                            .put("pickupCode", "OTHER123")
                            .put("stationName", "其他订单驿站")
                            .put("promiseTimeDesc", "预计其他订单明天送达")
                            .put("traces", JSONArray().put(JSONObject().put("context", "其他订单包裹已签收").put("time", "2026-11-30 12:00:00"))),
                    ).toString()
                val payload = evaluateNetworkResponse(response, requestUrl)
                val details = payload.getJSONArray("details")

                assertEquals("其他订单子节点不得被单独捕获: $payload", 1, details.length())
                val detail = details.getJSONObject(0)
                assertEquals("PDD20261130001", detail.getString("orderNumber"))
                assertEquals("ZTO1234567890", detail.getString("trackingNo"))
                assertEquals("", detail.optString("carrier"))
                assertEquals("", detail.optString("pickupCode"))
                assertEquals("", detail.optString("pickupStation"))
                assertEquals("", detail.optString("etaHint"))
                assertEquals(0, detail.getJSONArray("events").length())
            }
        }
    }

    @Test
    fun networkHookRejectsTraceEntriesWithExplicitOtherOrderId() {
        val payload = evaluateNetworkResponse(
            response = """
                {"orderSn":"PDD20261130001","trackingNumber":"ZTO1234567890","traces":[
                  {"orderSn":"PDD20261130002","context":"其他订单包裹已签收","time":"2026-11-30 13:00:00"},
                  {"orderSn":"PDD20261130001","context":"当前订单快件已到达转运中心","time":"2026-11-30 12:00:00"}
                ]}
            """.trimIndent(),
            requestUrl = "https://yangkeduo.com/proxy/api/order/list",
        )

        val detail = payload.getJSONArray("details").getJSONObject(0)
        assertEquals(1, detail.getJSONArray("events").length())
        assertEquals("当前订单快件已到达转运中心", detail.getJSONArray("events").getJSONObject(0).getString("context"))
    }

    @Test
    fun taobaoNetworkHookRejectsLogisticsInfoForAnotherMainOrder() {
        val payload = evaluateNetworkResponse(
            response = """
                {"mainOrders":[{"id":"TB20261130001","subOrders":[{"itemInfo":{"title":"本订单无线耳机"}}],
                  "payInfo":{"actualFee":"39.90"},"statusInfo":{"text":"已完成"},
                  "logisticsInfo":{"orderId":"TB20261130002","companyName":"其他订单快递","mailNo":"OTHER1234567890"}
                }]}
            """.trimIndent(),
            requestUrl = "https://buyertrade.taobao.com/trade/itemlist/list_bought_items.htm",
        )

        val orders = payload.getJSONArray("orders")
        assertEquals("本单完整订单应保留: $payload", 1, orders.length())
        val order = orders.getJSONObject(0)
        assertEquals("TB20261130001", order.getString("orderId"))
        assertEquals("", order.optString("carrier"))
        assertEquals("", order.optString("trackingNo"))
        assertEquals("其他订单物流子节点不得捕获", 0, payload.getJSONArray("details").length())
    }

    @Test
    fun pddDetailRefreshQueriesFreshLogisticsForEveryOrderBeyondEight() {
        val ids = (1..9).map { "PDD2026113000$it" }
        val idsLiteral = JSONArray(ids).toString()
        val payload = evaluate(
            html = """
                <html><head><script>
                  window.fixtureRequestCount = 0;
                  window.__shoppingHubCapturedDetails = new Map($idsLiteral.map((id) => [id, {
                    orderNumber: id, shippingAddress: "浙江省杭州市文一路88号", trackingNo: "ZTO1234567890",
                    events: [{context: "旧轨迹", time: "2026-11-29 12:00:00"}]
                  }]));
                  window.fetch = async (url) => {
                    window.fixtureRequestCount++;
                    const id = new URL(url, location.origin).searchParams.get('order_sn');
                    return {ok: true, text: async () => JSON.stringify({orderInfo: {
                      orderSn: id, shippingAddress: "浙江省杭州市文一路88号", trackingNumber: "ZTO1234567890",
                      traces: Array.from({length: 20}, (_, index) => ({
                        context: index === 0 ? "快件已到达最新转运中心" : "快件已到达第" + (index + 1) + "号转运中心",
                        time: "2026-11-30 12:00:00"
                      }))
                    }})};
                  };
                </script></head><body>订单列表</body></html>
            """.trimIndent(),
            baseUrl = orderPageUrl(ShoppingPlatform.PDD),
            script = PlatformOrderPageScript.startDetailEnrichScript(ShoppingPlatform.PDD, ids, refreshLogistics = true),
            resultScript = """
                JSON.stringify(window.__shoppingHubDetailEnrich.done ? {
                  patches: window.__shoppingHubDetailEnrich.patches, requestCount: window.fixtureRequestCount
                } : {waiting: true})
            """.trimIndent(),
        )

        val patches = payload.getJSONArray("patches")
        assertEquals("不得截断第9笔订单", 9, patches.length())
        assertEquals("每笔应重新读取订单详情与物流页", 18, payload.getInt("requestCount"))
        (0 until patches.length()).forEach { index ->
            val events = patches.getJSONObject(index).getJSONArray("events")
            assertEquals("不得截断第16至20条轨迹", 20, events.length())
            assertEquals("快件已到达最新转运中心", events.getJSONObject(0).getString("context"))
            assertEquals("快件已到达第20号转运中心", events.getJSONObject(19).getString("context"))
        }
    }

    @Test
    fun pddDetailRefreshWaitsForSlowResponseBeforeReturningRealPatches() {
        val payload = evaluate(
            html = """
                <html><head><script>
                  window.fixtureRequestCount = 0;
                  window.fetch = async (url, options = {}) => {
                    window.fixtureRequestCount++;
                    // 两次请求各三秒，单次未超时但累计超过原先五秒的批任务等待窗口。
                    await new Promise((resolve, reject) => {
                      const signal = options.signal;
                      let timer;
                      const abort = () => {
                        clearTimeout(timer);
                        signal?.removeEventListener('abort', abort);
                        reject(new DOMException('请求已取消', 'AbortError'));
                      };
                      if (signal?.aborted) { abort(); return; }
                      signal?.addEventListener('abort', abort, {once: true});
                      timer = setTimeout(() => {
                        signal?.removeEventListener('abort', abort);
                        resolve();
                      }, 3000);
                    });
                    const id = new URL(url, location.origin).searchParams.get('order_sn');
                    return {ok: true, text: async () => JSON.stringify({orderInfo: {
                      orderSn: id, shippingAddress: "浙江省杭州市文一路88号", trackingNumber: "ZTO1234567890",
                      traces: [{context: "快件已到达最新转运中心", time: "2026-11-30 12:00:00"}]
                    }})};
                  };
                </script></head><body>订单列表</body></html>
            """.trimIndent(),
            baseUrl = orderPageUrl(ShoppingPlatform.PDD),
            script = PlatformOrderPageScript.startDetailEnrichScript(
                ShoppingPlatform.PDD,
                listOf("PDD20261130001"),
                refreshLogistics = true,
            ),
            resultScript = """
                JSON.stringify(window.__shoppingHubDetailEnrich.done ? {
                  patches: window.__shoppingHubDetailEnrich.patches, requestCount: window.fixtureRequestCount
                } : {waiting: true})
            """.trimIndent(),
        )

        assertEquals(2, payload.getInt("requestCount"))
        val patch = payload.getJSONArray("patches").getJSONObject(0)
        assertEquals("PDD20261130001", patch.getString("orderNumber"))
        assertEquals("ZTO1234567890", patch.getString("trackingNo"))
        assertEquals("快件已到达最新转运中心", patch.getJSONArray("events").getJSONObject(0).getString("context"))
    }

    @Test
    fun jdNetworkHookFallsBackFromEmptyConsigneeInfoToAddressInfo() {
        yanZhengJingDongDiZhi("文一西路969号")
        yanZhengJingDongDiZhi("杭州市余杭区文一西路969号")
        yanZhengJingDongDiZhi("浙江省杭州市余杭区文一西路969号")
    }

    private fun yanZhengJingDongDiZhi(xiangXi: String) {
        val orderId = "JD20261130001"
        val response = JSONObject().put(
            "dealList",
            JSONArray().put(
                JSONObject()
                    .put("dealId", orderId)
                    .put("productList", JSONArray().put(JSONObject().put("name", "测试商品").put("imgUrl", imageUrl)))
                    .put("consigneeInfo", JSONObject())
                    .put(
                        "addressInfo",
                        JSONObject()
                            .put("province", "浙江省")
                            .put("city", "杭州市")
                            .put("county", "余杭区")
                            .put("address", xiangXi),
                    )
                    .put("shouldPay", "39.90")
                    .put("stateName", "已完成")
                    .put("dateSubmit", "2026-11-30 12:00:00"),
            ),
        ).toString()
        val payload = evaluateNetworkResponse(response, "https://api.jd.com/order/list")
        val orders = payload.optJSONArray("orders") ?: JSONArray()
        val order = (0 until orders.length()).map(orders::optJSONObject).firstOrNull { it?.optString("orderId") == orderId }

        assertNotNull("京东结构化订单缺失: $payload", order)
        assertEquals("浙江省杭州市余杭区文一西路969号", order?.optString("shippingAddress"))
        assertEquals(imageUrl, order?.optString("imageUrl"))
    }

    private fun evaluateNetworkResponse(response: String, requestUrl: String): JSONObject {
        val responseLiteral = JSONArray().put(response).toString()
        val urlLiteral = JSONArray().put(requestUrl).toString()
        return evaluate(
            html = "<html><body>订单列表</body></html>",
            baseUrl = requestUrl,
            script = """
                (() => {
                  class FixtureXhr {
                    constructor() { this.handlers = {}; this.responseText = ''; }
                    addEventListener(type, callback) {
                      this.handlers[type] = this.handlers[type] || [];
                      this.handlers[type].push(callback);
                    }
                    open(method, url) { this.url = url; }
                    send() {
                      this.responseText = $responseLiteral[0];
                      (this.handlers.load || []).forEach((callback) => callback.call(this));
                    }
                  }
                  window.XMLHttpRequest = FixtureXhr;
                  ${PlatformOrderPageScript.NETWORK_HOOK_SCRIPT}
                  const request = new XMLHttpRequest();
                  request.open('GET', $urlLiteral[0]);
                  request.send();
                  return JSON.stringify({
                    orders: Array.from(window.__shoppingHubCapturedOrders.values()),
                    details: Array.from(window.__shoppingHubCapturedDetails.values())
                  });
                })()
            """.trimIndent(),
        )
    }

    private fun evaluate(html: String, baseUrl: String, script: String, resultScript: String? = null): JSONObject {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val encodedResult = AtomicReference<String?>()
        val completed = CountDownLatch(1)
        val closed = AtomicBoolean(false)
        val mainHandler = Handler(Looper.getMainLooper())
        lateinit var webView: WebView

        instrumentation.runOnMainSync {
            webView = WebView(instrumentation.targetContext).apply {
                settings.javaScriptEnabled = true
                settings.blockNetworkLoads = true
                webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView, url: String) {
                        view.evaluateJavascript(script) { result ->
                            if (resultScript == null) {
                                encodedResult.set(result)
                                completed.countDown()
                            } else {
                                fun readAsyncResult() {
                                    if (closed.get()) return
                                    view.evaluateJavascript(resultScript) { asyncResult ->
                                        val jsonText = JSONTokener(asyncResult ?: "null").nextValue() as? String
                                        if (jsonText != null && JSONObject(jsonText).optBoolean("waiting")) {
                                            mainHandler.postDelayed({ readAsyncResult() }, 25L)
                                        } else {
                                            encodedResult.set(asyncResult)
                                            completed.countDown()
                                        }
                                    }
                                }
                                readAsyncResult()
                            }
                        }
                    }
                }
                measure(
                    android.view.View.MeasureSpec.makeMeasureSpec(1024, android.view.View.MeasureSpec.EXACTLY),
                    android.view.View.MeasureSpec.makeMeasureSpec(768, android.view.View.MeasureSpec.EXACTLY),
                )
                layout(0, 0, 1024, 768)
                loadDataWithBaseURL(baseUrl, html, "text/html", "UTF-8", null)
            }
        }

        try {
            assertTrue("WebView fixture未完成加载", completed.await(15, TimeUnit.SECONDS))
            val jsonText = JSONTokener(encodedResult.get() ?: "null").nextValue() as? String
            return JSONObject(jsonText ?: error("脚本没有返回 JSON"))
        } finally {
            closed.set(true)
            instrumentation.runOnMainSync {
                webView.stopLoading()
                webView.destroy()
            }
        }
    }

    private fun orderPageUrl(platform: ShoppingPlatform): String = when (platform) {
        ShoppingPlatform.JD -> "https://order.jd.com/center/list.action"
        ShoppingPlatform.PDD -> "https://yangkeduo.com/orders.html"
        ShoppingPlatform.TAOBAO, ShoppingPlatform.TMALL -> "https://buyertrade.taobao.com/trade/itemlist/list_bought_items.htm"
        ShoppingPlatform.DOUYIN -> "https://www.douyin.com/order-list"
        ShoppingPlatform.OTHER -> error("不支持网页订单扫描")
    }

    private companion object {
        const val orderNumber = "TB20261130099"
        const val imageUrl = "https://img.alicdn.com/imgextra/i1/100000000/O1CN01product.jpg"
        const val address = "浙江省杭州市余杭区文一西路969号"
        val orderPageHtml = """
            <html><head><meta name="viewport" content="width=device-width, initial-scale=1"></head>
            <body><main class="order-card" data-order-id="$orderNumber">
              <div>订单号：$orderNumber</div>
              <div>商品名称：测试无线耳机</div>
              <div>实付款 ¥39.90</div>
              <div>已完成</div>
              <div>收货地址：$address</div>
              <img data-src="$imageUrl" src="$imageUrl" width="80" height="80" alt="测试商品">
            </main></body></html>
        """.trimIndent()
    }
}
