package com.example.shoppinghub.data.integration

object PddOrderPageScript {
    const val ORDER_URL = "https://yangkeduo.com/orders.html"

    val SCAN_AND_SCROLL: String
        get() = scanScript(autoScroll = true)

    fun scanScript(autoScroll: Boolean = true): String = """
        (() => {
          const autoScroll = $autoScroll;
          const orderPattern = /(?:订单号|订单编号|交易单号|订单ID)\s*[:：]?\s*([A-Za-z0-9-]{6,})/g;
          const carrierNames = ['顺丰速运', '顺丰', '中通快递', '中通', '圆通速递', '圆通', '申通快递', '申通', '韵达快递', '韵达', '百世快递', '百世', '中国邮政', '邮政', '京东物流', '极兔速递', '极兔', '菜鸟裹裹', '德邦快递', '德邦'];
          const asOrderList = (value) => Array.isArray(value) ? value :
            (value && typeof value === 'object' ? Object.values(value).flatMap((items) => Array.isArray(items) ? items : []) : []);
          const cleanText = (value, limit) => String(value == null ? '' : value).replace(/\s+/g, ' ').trim().slice(0, limit);
          const normalizeImageUrl = (raw) => {
            const value = String(raw || '').trim();
            if (!value || value.startsWith('data:') || value.startsWith('blob:') || /blank\.gif|spacer\.gif|placeholder|loading\.gif|avatar|logo|\/icon[-_.]/i.test(value)) return '';
            try {
              const url = new URL(value.startsWith('//') ? 'https:' + value : value, location.href);
              return /^https?:$/.test(url.protocol) ? url.href.replace(/^http:/i, 'https:') : '';
            } catch (_) {
              return '';
            }
          };
          const pickImageUrl = (root) => {
            for (const img of root.querySelectorAll('img')) {
              const rect = img.getBoundingClientRect();
              if (rect.width <= 0 || rect.height <= 0 || rect.width <= 28 || rect.height <= 28) continue;
              const attrs = [
                img.getAttribute('data-lazy-src'), img.getAttribute('data-lazy-img'),
                img.getAttribute('data-src'), img.getAttribute('data-original'),
                img.getAttribute('data-lazy'), img.getAttribute('data-img'),
                img.currentSrc, img.getAttribute('src'),
              ];
              for (const raw of attrs) {
                const imageUrl = normalizeImageUrl(raw);
                if (imageUrl) return imageUrl;
              }
              const srcset = String(img.getAttribute('srcset') || img.getAttribute('data-srcset') || '')
                .split(',')[0]?.trim().split(/\s+/)[0];
              const fromSrcset = normalizeImageUrl(srcset);
              if (fromSrcset) return fromSrcset;
              try {
                const background = getComputedStyle(img).backgroundImage.match(/url\((['"]?)(.*?)\1\)/i)?.[2];
                const fromBackground = normalizeImageUrl(background);
                if (fromBackground) return fromBackground;
              } catch (_) {}
            }
            return '';
          };
          const pickAddress = (order) => {
            const addrObj = order.addressInfo ?? order.address_info ?? order.receiveAddress ?? order.receive_address ??
              order.shippingInfo ?? order.shipping_info ?? order.orderAddress ?? order.order_address ??
              order.receiveAddressInfo ?? order.receive_address_info ?? order.userAddress ?? order.user_address ??
              order.buyerAddress ?? order.buyer_address ?? order.shippingAddressInfo ?? order.shipping_address_info ??
              order.orderAddressInfo ?? order.order_address_info ?? order.addressInfoVo ?? order.address_info_vo ??
              order.consignee ?? order.receiverInfo ?? order.receiver_info ?? order;
            const rawStr = typeof addrObj === 'string' ? addrObj : '';
            const prov = addrObj.provinceName ?? addrObj.province_name ?? addrObj.province ?? order.provinceName ?? order.province_name;
            const city = addrObj.cityName ?? addrObj.city_name ?? addrObj.city ?? order.cityName ?? order.city_name;
            const dist = addrObj.districtName ?? addrObj.district_name ?? addrObj.district ?? addrObj.area ?? order.districtName ?? order.district_name;
            const street = addrObj.streetName ?? addrObj.street_name ?? addrObj.townName ?? addrObj.town_name ?? addrObj.town;
            const detail = addrObj.addressDisplay ?? addrObj.address_display ?? addrObj.displayAddress ?? addrObj.display_address ??
              addrObj.maskedAddress ?? addrObj.masked_address ?? addrObj.addressDesc ?? addrObj.address_desc ??
              addrObj.shippingAddress ?? addrObj.shipping_address ?? addrObj.fullAddress ?? addrObj.full_address ??
              addrObj.addressContent ?? addrObj.address_content ?? addrObj.addressText ?? addrObj.address_text ??
              addrObj.receiveAddress ?? addrObj.receive_address ?? addrObj.address ?? addrObj.detailAddress ?? addrObj.detail_address ??
              order.addressDisplay ?? order.address_display ?? order.shippingAddress ?? order.shipping_address ??
              order.receiveAddress ?? order.receive_address ?? order.address;
            const detailStr = typeof detail === 'string' ? detail.trim() : '';
            const prefix = [prov, city, dist, street].filter(Boolean).join('');
            const region = rawStr || (detailStr && prefix && (detailStr.startsWith(String(prov || '')) || detailStr.startsWith(String(city || '')))
              ? detailStr
              : [prov, city, dist, street, detailStr].filter(Boolean).join(''));
            const receiver = [
              addrObj.receiveName ?? addrObj.receive_name ?? addrObj.receiverName ?? addrObj.receiver_name ?? addrObj.name ??
                order.receiveName ?? order.receive_name ?? order.receiverName ?? order.receiver_name,
              addrObj.mobile ?? addrObj.phone ?? addrObj.receiveMobile ?? addrObj.receive_mobile ?? addrObj.receiverMobile ?? addrObj.receiver_mobile ??
                order.mobile ?? order.receiveMobile ?? order.receive_mobile,
            ].filter(Boolean).join(' ');
            if (/退货地址|寄件地址|商家地址|售后地址|卖家地址|运费险|隐私保护/.test(region)) return '';
            return cleanText(receiver && !region.includes(receiver) ? (region ? region + '（' + receiver + '）' : receiver) : region, 120);
          };
          const extractStructuredOrders = () => {
            const store = window.rawData?.ordersStore;
            const records = new Map();
            const mergeRecord = (record) => {
              if (!record || !record.orderId) return;
              const previous = records.get(record.orderId);
              records.set(record.orderId, previous ? {
                ...previous,
                title: record.title.length > previous.title.length ? record.title : previous.title,
                variant: record.variant || previous.variant || '',
                quantity: Math.max(previous.quantity || 1, record.quantity || 1),
                amountFen: record.amountFen ?? previous.amountFen,
                orderTime: record.orderTime ?? previous.orderTime,
                status: record.status || previous.status,
                carrier: record.carrier || previous.carrier,
                trackingNo: record.trackingNo || previous.trackingNo,
                imageUrl: record.imageUrl || previous.imageUrl,
                shippingAddress: record.shippingAddress || previous.shippingAddress,
              } : record);
            };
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
                  return item.goodsName ?? item.goods_name ?? item.name ?? '';
                }).filter(Boolean).join('、') || order.listItemName, 100);
                const variant = cleanText(goods.map((item) => {
                  return typeof item.spec === 'string' ? item.spec : (item.skuSpec ?? item.sku_spec ?? '');
                }).filter(Boolean).join('；'), 60);
                const quantity = goods.reduce((sum, item) => sum + Math.max(1, Number(item.goodsNumber ?? item.goods_number ?? item.quantity ?? 1) || 1), 0) || 1;
                const amountValue = Number(order.orderAmountCent ?? order.order_amount ?? order.orderAmount);
                const timeValue = Number(order.orderTime ?? order.order_time);
                const hint = order.expressHint ?? order.express_hint ?? {};
                let hintText = '';
                try { hintText = typeof hint === 'string' ? hint : JSON.stringify(hint); } catch (_) {}
                const carrierSource = [order.shippingName, order.shipping_name, order.logisticsCompany, hintText]
                  .filter(Boolean).join(' ');
                const rawThumb = String(goods[0]?.thumbUrl ?? goods[0]?.thumb_url ?? goods[0]?.hdThumbUrl ?? goods[0]?.hd_thumb_url ?? goods[0]?.goodsThumbUrl ?? '').trim();
                const imageUrl = rawThumb.startsWith('//') ? 'https:' + rawThumb : (rawThumb.startsWith('http://') ? 'https://' + rawThumb.slice(7) : (rawThumb.startsWith('https://') ? rawThumb : ''));
                const shippingAddress = pickAddress(order);
                mergeRecord({
                  orderId,
                  title,
                  variant,
                  quantity,
                  amountFen: Number.isFinite(amountValue) ? Math.round(amountValue) : null,
                  orderTime: Number.isFinite(timeValue) ? Math.round(timeValue) : null,
                  status: cleanText(order.orderStatusPrompt ?? order.order_status_prompt, 80),
                  carrier: carrierNames.find((name) => carrierSource.includes(name)) || cleanText(order.shippingName ?? order.shipping_name ?? order.logisticsCompany, 30),
                  trackingNo: cleanText(order.trackingNumber ?? order.tracking_number ?? order.shippingId ?? order.shipping_id, 80),
                  imageUrl,
                  shippingAddress,
                });
                if (records.size >= 1500) break;
              }
            }
            try {
              if (window.__shoppingHubCapturedOrders instanceof Map) {
                for (const captured of window.__shoppingHubCapturedOrders.values()) {
                  const id = cleanText(captured.orderId, 80);
                  if (!id) continue;
                  const amtNum = Number(String(captured.amount || '').replace(/[^\d.]/g, ''));
                  const parsedTime = Number(captured.createdAt);
                  mergeRecord({
                    orderId: id,
                    title: cleanText(captured.title, 100),
                    variant: cleanText(captured.variant, 60),
                    quantity: Math.max(1, Number(captured.quantity) || 1),
                    amountFen: Number.isFinite(amtNum) && amtNum >= 0 ? Math.round(amtNum * 100) : null,
                    orderTime: Number.isFinite(parsedTime) && parsedTime > 0 ? Math.round(parsedTime) : null,
                    status: cleanText(captured.status, 80),
                    carrier: cleanText(captured.carrier, 40),
                    trackingNo: cleanText(captured.trackingNo, 80),
                    imageUrl: cleanText(captured.imageUrl, 512),
                    shippingAddress: cleanText(captured.shippingAddress, 120),
                  });
                }
              }
              if (window.__shoppingHubCapturedDetails instanceof Map) {
                for (const detail of window.__shoppingHubCapturedDetails.values()) {
                  const id = cleanText(detail.orderNumber, 80);
                  if (!id || !records.has(id)) continue;
                  const prev = records.get(id);
                  records.set(id, {
                    ...prev,
                    variant: prev.variant || cleanText(detail.variant, 60),
                    carrier: prev.carrier || cleanText(detail.carrier, 40),
                    trackingNo: prev.trackingNo || cleanText(detail.trackingNo, 80),
                    imageUrl: prev.imageUrl || cleanText(detail.imageUrl, 512),
                    shippingAddress: prev.shippingAddress || cleanText(detail.shippingAddress, 120),
                  });
                }
              }
            } catch (_) {}
            return { available: Boolean(store) || records.size > 0, records: Array.from(records.values()) };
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
            if (id) {
              const imageUrl = pickImageUrl(best);
              const enrichedText = imageUrl ? text + '\n图片: ' + imageUrl : text;
              if (!byOrder.has(id) || byOrder.get(id).length < enrichedText.length) byOrder.set(id, enrichedText);
            }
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
          ${PlatformOrderPageScript.ORDER_LIST_COVERAGE_SCRIPT}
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
            allOrdersScope: orderListCoverage.allOrdersScope,
            reachedEnd: orderListCoverage.reachedEnd && !paginationTriggered && !loading && !paginationFailed,
            contentExtent: scroller.scrollHeight,
          });
        })()
    """.trimIndent()
}
