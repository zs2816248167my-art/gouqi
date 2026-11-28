package com.example.shoppinghub.data.integration

object PddOrderPageScript {
    const val ORDER_URL = "https://mobile.yangkeduo.com/orders.html"

    val SCAN_AND_SCROLL: String
        get() = scanScript(autoScroll = true)

    fun scanScript(autoScroll: Boolean = true): String = """
        (() => {
          const autoScroll = $autoScroll;
          const orderPattern = /(?:订单号|订单编号|交易单号|订单ID)\s*[:：]?\s*([A-Za-z0-9-]{6,})/g;
          const carrierNames = ['顺丰速运', '顺丰', '中通快递', '中通', '圆通速递', '圆通', '申通快递', '申通', '韵达快递', '韵达', '百世快递', '百世', '中国邮政', '邮政', '京东物流', '极兔速递', '极兔', '菜鸟裹裹'];
          const asOrderList = (value) => Array.isArray(value) ? value :
            (value && typeof value === 'object' ? Object.values(value).flatMap((items) => Array.isArray(items) ? items : []) : []);
          const cleanText = (value, limit) => String(value || '').replace(/\s+/g, ' ').trim().slice(0, limit);
          const extractStructuredOrders = () => {
            const store = window.rawData?.ordersStore;
            const records = new Map();
            if (store) {
              const source = [
                ...(Array.isArray(store.orders) ? store.orders : []),
                ...asOrderList(store.currentList),
                ...asOrderList(store.initOdersList),
                ...asOrderList(store.expressOrdersList),
              ];
              for (const order of source) {
                const orderId = cleanText(order.orderSn ?? order.order_sn, 80);
                if (!orderId) continue;
                const goods = asOrderList(order.orderGoods ?? order.order_goods);
                const title = cleanText(goods.map((item) => {
                  const name = item.goodsName ?? item.goods_name ?? item.name ?? '';
                  const spec = typeof item.spec === 'string' ? item.spec : '';
                  const quantity = Number(item.goodsNumber ?? item.goods_number ?? item.quantity ?? 1);
                  return [name, spec, quantity > 1 ? '×' + quantity : ''].filter(Boolean).join(' ');
                }).filter(Boolean).join('、') || order.listItemName, 100);
                const amountValue = Number(order.orderAmountCent ?? order.order_amount ?? order.orderAmount);
                const timeValue = Number(order.orderTime ?? order.order_time);
                const hint = order.expressHint ?? order.express_hint ?? {};
                let hintText = '';
                try { hintText = typeof hint === 'string' ? hint : JSON.stringify(hint); } catch (_) {}
                const carrierSource = [order.shippingName, order.shipping_name, order.logisticsCompany, hintText]
                  .filter(Boolean).join(' ');
                const rawThumb = String(goods[0]?.thumbUrl ?? goods[0]?.thumb_url ?? goods[0]?.hdThumbUrl ?? goods[0]?.hd_thumb_url ?? goods[0]?.goodsThumbUrl ?? '').trim();
                const imageUrl = rawThumb.startsWith('//') ? 'https:' + rawThumb : (rawThumb.startsWith('http://') ? 'https://' + rawThumb.slice(7) : (rawThumb.startsWith('https://') ? rawThumb : ''));
                const shippingAddress = cleanText([order.provinceName ?? order.province_name, order.cityName ?? order.city_name, order.districtName ?? order.district_name, order.shippingAddress ?? order.shipping_address ?? order.address].filter(Boolean).join(' '), 120);
                const record = {
                  orderId,
                  title,
                  amountFen: Number.isFinite(amountValue) ? Math.round(amountValue) : null,
                  orderTime: Number.isFinite(timeValue) ? Math.round(timeValue) : null,
                  status: cleanText(order.orderStatusPrompt ?? order.order_status_prompt, 80),
                  carrier: carrierNames.find((name) => carrierSource.includes(name)) || '',
                  trackingNo: cleanText(order.trackingNumber ?? order.tracking_number, 80),
                  imageUrl,
                  shippingAddress,
                };
                const previous = records.get(orderId);
                records.set(orderId, previous ? {
                  ...previous,
                  title: record.title.length > previous.title.length ? record.title : previous.title,
                  amountFen: record.amountFen ?? previous.amountFen,
                  orderTime: record.orderTime ?? previous.orderTime,
                  status: record.status || previous.status,
                  carrier: record.carrier || previous.carrier,
                  trackingNo: record.trackingNo || previous.trackingNo,
                  imageUrl: record.imageUrl || previous.imageUrl,
                  shippingAddress: record.shippingAddress || previous.shippingAddress,
                } : record);
                if (records.size >= 5000) break;
              }
            }
            return { available: Boolean(store), records: Array.from(records.values()) };
          };
          const structured = extractStructuredOrders();
          const allStructuredOrders = structured.records;
          const sentOrderIds = window.__shoppingHubPddSentOrderIds || (window.__shoppingHubPddSentOrderIds = new Set());
          const orderBatch = allStructuredOrders.filter((order) => !sentOrderIds.has(order.orderId)).slice(0, 120);

          const visible = (el) => {
            const style = getComputedStyle(el);
            return style.display !== 'none' && style.visibility !== 'hidden' &&
              Number(style.opacity || 1) > 0 && el.getClientRects().length > 0;
          };
          const matches = (text) => [...text.matchAll(new RegExp(orderPattern.source, 'g'))];
          const bodyText = document.body?.innerText || '';
          const candidates = Array.from(document.body?.querySelectorAll('*') || []).filter((el) => {
            if (!visible(el)) return false;
            const text = (el.innerText || '').trim();
            return text.length >= 30 && text.length <= 4000 && matches(text).length === 1;
          });
          const byOrder = new Map();
          for (const node of candidates) {
            let best = node;
            let current = node;
            for (let level = 0; level < 10 && current.parentElement; level++) {
              const parent = current.parentElement;
              const text = (parent.innerText || '').trim();
              if (text.length > 4000 || matches(text).length !== 1) break;
              best = parent;
              current = parent;
            }
            const text = (best.innerText || '').replace(/\u00a0/g, ' ')
              .replace(/\r/g, '').split('\n').map((line) => line.trim())
              .filter(Boolean).join('\n').slice(0, 4000);
            const id = matches(text)[0]?.[1];
            if (id && (!byOrder.has(id) || byOrder.get(id).length < text.length)) byOrder.set(id, text);
          }

          const routeIsOrders = /\/orders?(?:\.html)?(?:\/|$)/i.test(location.pathname);
          const emptyOrders = /暂无订单|当前没有订单|没有相关订单|还没有订单/.test(bodyText);
          const orderPage = routeIsOrders || /我的订单|全部订单|订单列表/.test(bodyText) || emptyOrders;
          const visiblePassword = Array.from(document.querySelectorAll('input[type="password"]')).some(visible);
          const loginPrompt = /扫码登录|请先登录|未登录|登录后查看订单|登录查看订单|登录后继续|立即登录|手机号登录|手机号码登录|短信验证码登录|账号密码登录/.test(bodyText);
          const accountOrdersVisible = /全部订单|待付款|待发货|待收货|退款售后/.test(bodyText);
          const loginRequired = (visiblePassword || loginPrompt) && byOrder.size === 0 && allStructuredOrders.length === 0 && !emptyOrders;
          const authenticated = orderPage && !loginRequired &&
            (byOrder.size > 0 || allStructuredOrders.length > 0 || emptyOrders || accountOrdersVisible);
          const isLoginPage = /\/login(?:\.html)?/i.test(location.pathname) || visiblePassword || (loginPrompt && !authenticated);
          const loggedIn = !isLoginPage && !loginRequired &&
            (authenticated || /个人中心|我的订单|待付款|待发货|待收货|收藏/.test(bodyText));
          const networkLoading = Array.from(document.querySelectorAll('[aria-busy="true"]')).some(visible) ||
            /正在加载|加载中|请稍候/.test(bodyText);
          const pageSignature = location.pathname + location.search + '|' + Array.from(new Set([
            ...allStructuredOrders.map((order) => order.orderId),
            ...byOrder.keys(),
          ])).join(',');
          const previousPageClick = window.__shoppingHubPddPageClick;
          const samePageClick = Boolean(previousPageClick && previousPageClick.signature === pageSignature);
          const pageClickExpired = samePageClick && Date.now() - Number(previousPageClick.clickedAt || 0) >= 15000;
          const paginationFailed = Boolean(pageClickExpired && Number(previousPageClick.attempts || 1) >= 2);
          let paginationPending = samePageClick && !pageClickExpired;
          if (previousPageClick && (!samePageClick || pageClickExpired)) delete window.__shoppingHubPddPageClick;
          let loading = networkLoading || paginationPending ||
            Boolean(structured.available && window.rawData.ordersStore.isFinishInitLoading === false);

          let scroller = document.scrollingElement || document.documentElement;
          let maxScroll = Math.max(0, scroller.scrollHeight - scroller.clientHeight);
          for (const el of document.body?.querySelectorAll('*') || []) {
            if (!visible(el)) continue;
            const style = getComputedStyle(el);
            const canScroll = /auto|scroll/.test(style.overflowY) && el.scrollHeight - el.clientHeight > maxScroll;
            if (canScroll) {
              scroller = el;
              maxScroll = el.scrollHeight - el.clientHeight;
            }
          }
          if (autoScroll && orderPage && !loginRequired && !emptyOrders && maxScroll > 0) {
            const currentTop = scroller.scrollTop;
            if (maxScroll - currentTop > 24) {
              scroller.scrollTop = Math.min(maxScroll, currentTop + Math.max(400, scroller.clientHeight * 0.72));
            }
          }
          const atBottom = maxScroll - (scroller.scrollTop || 0) <= 24;
          let paginationTriggered = false;
          if (autoScroll && orderPage && !loginRequired && !emptyOrders && atBottom && !loading && !paginationFailed) {
            const control = Array.from(document.querySelectorAll('button, a, [role="button"]')).find((el) => {
              if (!visible(el) || el.disabled || el.getAttribute('aria-disabled') === 'true' ||
                  /disabled/i.test(String(el.className || ''))) return false;
              const labels = [el.innerText, el.getAttribute('aria-label'), el.getAttribute('title')]
                .filter(Boolean).map((label) => label.replace(/\s+/g, ' ').trim());
              return labels.some((label) => /^(加载更多(?:订单)?|查看更多订单|下一页|后页|下一页\s*[›>])$/.test(label));
            });
            if (control) {
              control.click();
              paginationTriggered = true;
              loading = true;
              window.__shoppingHubPddPageClick = {
                signature: pageSignature,
                clickedAt: Date.now(),
                attempts: samePageClick ? Number(previousPageClick.attempts || 1) + 1 : 1,
              };
            }
          }
          return JSON.stringify({
            orderPage,
            authenticated,
            loggedIn,
            isLoginPage,
            loginRequired,
            emptyOrders,
            structuredStateAvailable: structured.available,
            totalOrderCount: allStructuredOrders.length,
            orders: orderBatch,
            batchOrderIds: orderBatch.map((order) => order.orderId),
            blocks: Array.from(byOrder.values()).slice(0, 120),
            atBottom: atBottom && !paginationTriggered,
            loading,
            paginationTriggered,
            paginationFailed,
            contentExtent: scroller.scrollHeight,
          });
        })()
    """.trimIndent()
}