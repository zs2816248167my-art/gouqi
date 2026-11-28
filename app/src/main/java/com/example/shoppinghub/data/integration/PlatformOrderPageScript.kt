package com.example.shoppinghub.data.integration

import com.example.shoppinghub.data.model.ShoppingPlatform

object PlatformOrderPageScript {
    val ORDER_URLS = mapOf(
        ShoppingPlatform.JD to "https://order.jd.com/center/list.action",
        ShoppingPlatform.PDD to PddOrderPageScript.ORDER_URL,
        ShoppingPlatform.TAOBAO to "https://buyertrade.taobao.com/trade/itemlist/list_bought_items.htm",
        ShoppingPlatform.TMALL to "https://buyertrade.taobao.com/trade/itemlist/list_bought_items.htm",
        ShoppingPlatform.DOUYIN to "https://www.douyin.com/",
    )

    val ORDER_DOMAINS = mapOf(
        ShoppingPlatform.JD to setOf("jd.com", "360buy.com", "jd.hk"),
        ShoppingPlatform.PDD to setOf("yangkeduo.com", "pinduoduo.com"),
        ShoppingPlatform.TAOBAO to setOf("taobao.com", "tmall.com", "alibaba.com"),
        ShoppingPlatform.TMALL to setOf("taobao.com", "tmall.com", "alibaba.com"),
        ShoppingPlatform.DOUYIN to setOf("douyin.com", "jinritemai.com"),
    )

    /**
     * Idempotent fetch/XHR hook injected on page start to capture structured order API responses
     * (JD, Taobao/Tmall MTOP, PDD, Douyin) without altering page behavior.
     */
    val NETWORK_HOOK_SCRIPT = """
        (() => {
          try {
            if (window.__shoppingHubNetHookInstalled) return true;
            window.__shoppingHubNetHookInstalled = true;
            const store = window.__shoppingHubCapturedOrders || (window.__shoppingHubCapturedOrders = new Map());
            const clean = (v, limit = 120) => String(v == null ? '' : v).replace(/\u00a0/g, ' ').replace(/\s+/g, ' ').trim().slice(0, limit);
            const normImg = (raw) => {
              const u = String(raw || '').trim();
              if (!u || u.startsWith('data:')) return '';
              if (u.startsWith('//')) return 'https:' + u;
              if (u.startsWith('http://')) return 'https://' + u.slice(7);
              return u.startsWith('https://') ? u : '';
            };
            const putOrder = (item) => {
              if (!item || !item.orderId) return;
              const id = clean(item.orderId, 80);
              if (id.length < 6) return;
              const title = clean(item.title, 100);
              const amount = clean(item.amount, 40);
              const status = clean(item.status, 40);
              const createdAt = clean(item.createdAt, 40);
              if (!title || title === id || !amount || !status) return;
              if (store.size >= 250 && !store.has(id)) return;
              const prev = store.get(id);
              store.set(id, prev ? {
                ...prev,
                title: title.length > prev.title.length ? title : prev.title,
                variant: clean(item.variant, 60) || prev.variant,
                quantity: Math.max(1, Number(item.quantity) || prev.quantity || 1),
                amount: amount || prev.amount,
                status: status || prev.status,
                createdAt: createdAt || prev.createdAt,
                carrier: clean(item.carrier, 40) || prev.carrier,
                trackingNo: clean(item.trackingNo, 80) || prev.trackingNo,
                imageUrl: normImg(item.imageUrl) || prev.imageUrl,
                shippingAddress: clean(item.shippingAddress, 120) || prev.shippingAddress,
              } : {
                orderId: id,
                title,
                variant: clean(item.variant, 60),
                quantity: Math.max(1, Number(item.quantity) || 1),
                amount,
                status,
                createdAt,
                carrier: clean(item.carrier, 40),
                trackingNo: clean(item.trackingNo, 80),
                event: clean(item.event, 120),
                imageUrl: normImg(item.imageUrl),
                shippingAddress: clean(item.shippingAddress, 120),
              });
            };
            const parsePayload = (rawText) => {
              if (!rawText || typeof rawText !== 'string' || rawText.length < 20) return null;
              let trimmed = rawText.trim();
              if (!trimmed.startsWith('{') && !trimmed.startsWith('[')) {
                const start = trimmed.indexOf('(');
                const end = trimmed.lastIndexOf(')');
                if (start > 0 && end > start) {
                  trimmed = trimmed.slice(start + 1, end).trim();
                }
              }
              if (!trimmed.startsWith('{') && !trimmed.startsWith('[')) return null;
              try { return JSON.parse(trimmed); } catch (_) { return null; }
            };
            const collectFromJson = (root) => {
              if (!root || typeof root !== 'object') return;
              const seen = new Set();
              const queue = [root];
              let steps = 0;
              while (queue.length > 0 && steps < 400) {
                steps++;
                const cur = queue.shift();
                if (!cur || typeof cur !== 'object' || seen.has(cur)) continue;
                seen.add(cur);

                // Taobao / Tmall mainOrders
                if (Array.isArray(cur.mainOrders)) {
                  for (const o of cur.mainOrders) {
                    const subs = Array.isArray(o?.subOrders) ? o.subOrders : [];
                    const titles = subs.map((s) => clean(s?.itemInfo?.title, 80)).filter(Boolean);
                    const sku = subs[0]?.itemInfo?.skuText;
                    const variant = Array.isArray(sku) ? sku.map((k) => clean((k.name || '') + ':' + (k.value || ''), 30)).join(' ') : clean(sku, 60);
                    const qty = subs.reduce((sum, s) => sum + (Number(s?.quantity) || 1), 0);
                    putOrder({
                      orderId: o?.id || o?.orderInfo?.id,
                      title: titles.join('、'),
                      variant,
                      quantity: qty,
                      amount: o?.payInfo?.actualFee,
                      status: o?.statusInfo?.text,
                      createdAt: o?.orderInfo?.createTime,
                      imageUrl: subs[0]?.itemInfo?.pic || subs[0]?.itemInfo?.picUrl,
                    });
                  }
                }
                // JD dealList / orderList / orderInfoList
                for (const key of ['dealList', 'orderList', 'orderInfoList']) {
                  if (Array.isArray(cur[key])) {
                    for (const o of cur[key]) {
                      const wares = Array.isArray(o?.productList) ? o.productList : (Array.isArray(o?.wareInfoList) ? o.wareInfoList : []);
                      const titles = wares.map((w) => clean(w?.name || w?.wname || w?.title, 80)).filter(Boolean);
                      putOrder({
                        orderId: o?.dealId || o?.orderId || o?.id,
                        title: titles.join('、') || o?.title || o?.wareName,
                        quantity: wares.reduce((sum, w) => sum + (Number(w?.num || w?.count) || 1), 0),
                        amount: o?.shouldPay ?? o?.factPrice ?? o?.totalPrice ?? o?.orderPrice ?? o?.payMoney,
                        status: o?.stateName || o?.orderStateName || o?.statusName || o?.orderStatusName,
                        createdAt: o?.dateSubmit || o?.orderTime || o?.createTime || o?.submitTime,
                        carrier: o?.carrierName || o?.expressCompany,
                        trackingNo: o?.waybillCode || o?.expressNo || o?.trackingNo,
                        imageUrl: wares[0]?.img || wares[0]?.imageurl || wares[0]?.imgUrl || o?.imgUrl,
                      });
                    }
                  }
                }
                // PDD orders
                if (Array.isArray(cur.orders)) {
                  for (const o of cur.orders) {
                    const id = o?.orderSn ?? o?.order_sn;
                    if (!id) continue;
                    const goods = Array.isArray(o?.orderGoods) ? o.orderGoods : (Array.isArray(o?.order_goods) ? o.order_goods : []);
                    const titles = goods.map((g) => clean(g?.goodsName ?? g?.goods_name ?? g?.name, 80)).filter(Boolean);
                    const rawFen = o?.orderAmountCent ?? o?.order_amount ?? o?.orderAmount;
                    const fen = rawFen != null && rawFen !== '' ? Number(rawFen) : NaN;
                    const amount = Number.isFinite(fen) && fen >= 0 ? (fen / 100).toFixed(2) : '';
                    putOrder({
                      orderId: id,
                      title: titles.join('、') || o?.listItemName,
                      quantity: goods.reduce((sum, g) => sum + (Number(g?.goodsNumber ?? g?.goods_number ?? g?.quantity) || 1), 0),
                      amount,
                      status: o?.orderStatusPrompt ?? o?.order_status_prompt,
                      createdAt: String(o?.orderTime ?? o?.order_time ?? ''),
                      carrier: o?.shippingName ?? o?.shipping_name ?? o?.logisticsCompany,
                      trackingNo: o?.trackingNumber ?? o?.tracking_number,
                      imageUrl: goods[0]?.thumbUrl ?? goods[0]?.thumb_url ?? goods[0]?.hdThumbUrl ?? goods[0]?.hd_thumb_url,
                      shippingAddress: [o?.provinceName ?? o?.province_name, o?.cityName ?? o?.city_name, o?.districtName ?? o?.district_name, o?.shippingAddress ?? o?.shipping_address].filter(Boolean).join(' '),
                    });
                  }
                }
                // Douyin order_list / shop_order_list
                for (const key of ['order_list', 'shop_order_list']) {
                  if (Array.isArray(cur[key])) {
                    for (const o of cur[key]) {
                      const items = Array.isArray(o?.order_item_list) ? o.order_item_list : (Array.isArray(o?.item_list) ? o.item_list : []);
                      const title = items.map((i) => clean(i?.product_name || i?.title, 80)).filter(Boolean).join('、') || o?.product_name || o?.title;
                      const rawFen = o?.pay_amount ?? o?.actual_amount;
                      const fen = rawFen != null && rawFen !== '' ? Number(rawFen) : NaN;
                      const amount = Number.isFinite(fen) && fen >= 0 ? (fen / 100).toFixed(2) : '';
                      putOrder({
                        orderId: o?.order_id || o?.shop_order_id,
                        title,
                        amount,
                        status: o?.status_desc || o?.order_status_desc || o?.status_text,
                        createdAt: String(o?.create_time ?? o?.order_time ?? ''),
                        trackingNo: o?.tracking_no || o?.logistics_code,
                        imageUrl: items[0]?.product_img || items[0]?.cover || o?.cover,
                      });
                    }
                  }
                }

                for (const val of Object.values(cur)) {
                  if (val && typeof val === 'object') queue.push(val);
                }
              }
            };
            const shouldInspectUrl = (url) => {
              if (!url) return false;
              return /order|trade|bought|mtop|deal|list|logistics|parcel|yangkeduo|pinduoduo/i.test(String(url));
            };
            if (typeof window.fetch === 'function') {
              const origFetch = window.fetch;
              window.fetch = function (...args) {
                const reqUrl = typeof args[0] === 'string' ? args[0] : (args[0]?.url || '');
                const promise = origFetch.apply(this, args);
                if (shouldInspectUrl(reqUrl)) {
                  promise.then((res) => {
                    try {
                      res.clone().text().then((txt) => {
                        const json = parsePayload(txt);
                        if (json) collectFromJson(json);
                      }).catch(() => {});
                    } catch (_) {}
                  }).catch(() => {});
                }
                return promise;
              };
            }
            const origOpen = XMLHttpRequest.prototype.open;
            const origSend = XMLHttpRequest.prototype.send;
            XMLHttpRequest.prototype.open = function (method, url) {
              this.__shUrl = url;
              return origOpen.apply(this, arguments);
            };
            XMLHttpRequest.prototype.send = function () {
              this.addEventListener('load', function () {
                try {
                  if (shouldInspectUrl(this.__shUrl) && typeof this.responseText === 'string') {
                    const json = parsePayload(this.responseText);
                    if (json) collectFromJson(json);
                  }
                } catch (_) {}
              });
              return origSend.apply(this, arguments);
            };
            return true;
          } catch (_) {
            return false;
          }
        })()
    """.trimIndent()

    fun scanScriptFor(platform: ShoppingPlatform, autoScroll: Boolean = true): String = when (platform) {
        ShoppingPlatform.PDD -> PddOrderPageScript.scanScript(autoScroll)
        ShoppingPlatform.JD -> buildPlatformScanScript("JD", autoScroll)
        ShoppingPlatform.TAOBAO, ShoppingPlatform.TMALL -> buildPlatformScanScript("TAOBAO", autoScroll)
        ShoppingPlatform.DOUYIN -> buildPlatformScanScript("DOUYIN", autoScroll)
    }

    private fun buildPlatformScanScript(mode: String, autoScroll: Boolean): String = """
        (() => {
          const mode = '$mode';
          const autoScroll = $autoScroll;
          const orderPattern = /(?:订单号|订单编号|交易单号|订单ID)\s*[:：]?\s*([A-Za-z0-9-]{6,})/g;
          const trackingPattern = /(?:运单号|物流单号|快递单号)\s*[:：]?\s*([A-Za-z0-9-]{8,})/;
          const carrierNames = ['顺丰速运', '顺丰', '中通快递', '中通', '圆通速递', '圆通', '申通快递', '申通', '韵达快递', '韵达', '百世快递', '百世', '中国邮政', '邮政', '京东物流', '京东快递', '极兔速递', '极兔', '菜鸟裹裹', '德邦快递', '德邦'];
          const clean = (v, limit = 120) => String(v || '').replace(/\u00a0/g, ' ').replace(/\s+/g, ' ').trim().slice(0, limit);
          const visible = (el) => {
            if (!el) return false;
            const style = getComputedStyle(el);
            return style.display !== 'none' && style.visibility !== 'hidden' &&
              Number(style.opacity || 1) > 0 && el.getClientRects().length > 0;
          };
          const pickText = (root, selectors) => {
            for (const sel of selectors) {
              const el = root.querySelector(sel);
              if (el) {
                const txt = clean(el.getAttribute('title') || el.innerText || el.textContent, 140);
                if (txt) return txt;
              }
            }
            return '';
          };
          const parseQty = (text) => {
            const m = String(text || '').match(/(?:[x×X*]\s*|数量\s*[:：]?\s*)(\d{1,3})/);
            return m ? Math.max(1, parseInt(m[1], 10)) : 1;
          };
          const normalizeImg = (raw) => {
            const url = String(raw || '').trim();
            if (!url || url.startsWith('data:') || /blank\.gif|spacer\.gif|placeholder|loading\.gif/i.test(url)) return '';
            if (url.startsWith('//')) return 'https:' + url;
            if (url.startsWith('http://')) return 'https://' + url.slice(7);
            return url.startsWith('https://') ? url : '';
          };
          const pickImg = (root, selectors) => {
            for (const sel of selectors) {
              const el = root.querySelector(sel);
              if (el) {
                const candidate = normalizeImg(
                  el.getAttribute('data-lazy-img') ||
                  el.getAttribute('data-src') ||
                  el.getAttribute('data-original') ||
                  el.getAttribute('src')
                );
                if (candidate) return candidate;
              }
            }
            return '';
          };

          const structured = new Map();
          const addStructured = (item) => {
            if (!item || !item.orderId || item.orderId.length < 6) return;
            if (!item.title || item.title.length < 2 || item.title === item.orderId) return;
            if (!item.amount || !item.status) return;
            if (!structured.has(item.orderId)) structured.set(item.orderId, item);
          };

          try {
            if (window.__shoppingHubCapturedOrders instanceof Map) {
              for (const captured of window.__shoppingHubCapturedOrders.values()) {
                addStructured(captured);
              }
            }
          } catch (_) {}

          if (mode === 'JD') {
            const tbodies = Array.from(document.querySelectorAll('tbody[id^="tb-"], .order-tb tbody'));
            for (const tbody of tbodies) {
              const rawId = (tbody.id || '').replace(/^tb-/, '') ||
                pickText(tbody, ['.number a', 'a[href*="orderId="]', '.order-num']);
              const orderId = (rawId.match(/[A-Za-z0-9-]{6,}/) || [])[0] || '';
              if (!orderId) continue;
              const createdAt = pickText(tbody, ['.dealtime', 'span[title*="20"]', '.order-time']);
              const titleEls = Array.from(tbody.querySelectorAll('.goods-item .p-name a, .p-name a, .p-name, .p-msg a'))
                .map((el) => clean(el.getAttribute('title') || el.innerText, 80))
                .filter((t) => t.length >= 2 && t !== orderId);
              const title = Array.from(new Set(titleEls)).join('、').slice(0, 100);
              const variant = pickText(tbody, ['.p-extra', '.p-sku', '.goods-spec']);
              const qtyText = pickText(tbody, ['.goods-number', '.p-num']);
              const amount = pickText(tbody, ['.amount span', '.amount strong', '.amount', '.price']);
              const status = pickText(tbody, ['.order-status', '.status .state', '.state']);
              const trackText = pickText(tbody, ['.tooltip .prompt-01', '.logistics-info', '.track-info']);
              const trackingMatch = (tbody.innerText || '').match(trackingPattern);
              const carrier = carrierNames.find((name) => (trackText + ' ' + (tbody.innerText || '')).includes(name)) || '';
              const imageUrl = pickImg(tbody, ['.goods-item .p-img img', '.p-img img', 'img']);
              const shippingAddress = pickText(tbody, ['.consignee .prompt-01', '.consignee-info', '.consignee .txt', '.address']);
              addStructured({
                orderId,
                title,
                variant,
                quantity: parseQty(qtyText),
                amount,
                status,
                createdAt,
                carrier,
                trackingNo: trackingMatch ? trackingMatch[1] : '',
                event: trackText,
                imageUrl,
                shippingAddress,
              });
            }

            const mobileCards = Array.from(document.querySelectorAll('[data-orderid], [class*="order_item"], [class*="order-item"]'));
            for (const card of mobileCards) {
              const text = clean(card.innerText, 1200);
              const attrId = card.getAttribute('data-orderid') || '';
              const idMatch = text.match(/(?:订单号|订单编号)\s*[:：]?\s*([A-Za-z0-9-]{6,})/);
              const orderId = attrId || (idMatch ? idMatch[1] : '');
              if (!orderId) continue;
              const title = pickText(card, ['[class*="ware_name"]', '[class*="goods-name"]', '[class*="product-name"]', '[class*="title"]']);
              const variant = pickText(card, ['[class*="sku"]', '[class*="spec"]']);
              const amount = pickText(card, ['[class*="price"]', '[class*="amount"]', '[class*="pay"]']);
              const status = pickText(card, ['[class*="state"]', '[class*="status"]']);
              const createdAt = pickText(card, ['[class*="time"]', '[class*="date"]']);
              const qtyText = pickText(card, ['[class*="count"]', '[class*="num"]']);
              const imageUrl = pickImg(card, ['[class*="ware_img"] img', '[class*="goods"] img', 'img']);
              addStructured({
                orderId,
                title,
                variant,
                quantity: parseQty(qtyText),
                amount,
                status,
                createdAt,
                carrier: carrierNames.find((n) => text.includes(n)) || '',
                trackingNo: (text.match(trackingPattern) || [])[1] || '',
                imageUrl,
              });
            }
          }

          if (mode === 'TAOBAO') {
            try {
              const initial = window.__INITIAL_DATA__ || window.__INITIAL_STATE__ || window.data || {};
              const mainOrders = Array.isArray(initial.mainOrders) ? initial.mainOrders :
                (Array.isArray(initial.data?.mainOrders) ? initial.data.mainOrders : []);
              for (const order of mainOrders) {
                const orderId = clean(order.id || order.orderInfo?.id, 60);
                const subOrders = Array.isArray(order.subOrders) ? order.subOrders : [];
                const titles = subOrders.map((s) => clean(s.itemInfo?.title, 80)).filter(Boolean);
                const firstSku = subOrders[0]?.itemInfo?.skuText;
                const variant = Array.isArray(firstSku)
                  ? firstSku.map((k) => clean((k.name || '') + ':' + (k.value || ''), 30)).join(' ')
                  : clean(firstSku, 60);
                const qty = subOrders.reduce((sum, s) => sum + (Number(s.quantity) || 1), 0);
                const imageUrl = normalizeImg(subOrders[0]?.itemInfo?.pic || subOrders[0]?.itemInfo?.picUrl);
                addStructured({
                  orderId,
                  title: titles.join('、').slice(0, 100),
                  variant,
                  quantity: Math.max(1, qty),
                  amount: clean(order.payInfo?.actualFee, 30),
                  status: clean(order.statusInfo?.text, 40),
                  createdAt: clean(order.orderInfo?.createTime, 40),
                  imageUrl,
                });
              }
            } catch (_) {}

            const containers = Array.from(document.querySelectorAll('.js-order-container, [data-id], [class*="trade-order"]'));
            for (const box of containers) {
              const text = clean(box.innerText, 1200);
              const attrId = box.getAttribute('data-id') || '';
              const idMatch = text.match(/(?:订单号|订单编号)\s*[:：]?\s*([A-Za-z0-9-]{6,})/);
              const orderId = (attrId.length >= 6 ? attrId : '') || (idMatch ? idMatch[1] : '');
              if (!orderId) continue;
              const title = pickText(box, ['a[href*="item.htm"]', 'a[href*="detail.tmall"]', '[class*="item-title"]', '[class*="title"]']);
              const variant = pickText(box, ['[class*="sku"]', '[class*="spec"]']);
              const amount = pickText(box, ['[class*="actual"]', '[class*="price"]', '[class*="amount"]']);
              const status = pickText(box, ['[class*="status"]', '[class*="state"]']);
              const createdAt = pickText(box, ['[class*="create-time"]', '[class*="time"]']);
              const qtyText = pickText(box, ['[class*="quantity"]', '[class*="num"]']);
              const imageUrl = pickImg(box, ['a[href*="item.htm"] img', 'a[href*="detail.tmall"] img', 'img']);
              addStructured({
                orderId,
                title,
                variant,
                quantity: parseQty(qtyText),
                amount,
                status,
                createdAt,
                carrier: carrierNames.find((n) => text.includes(n)) || '',
                trackingNo: (text.match(trackingPattern) || [])[1] || '',
                imageUrl,
              });
            }
          }

          if (mode === 'DOUYIN') {
            const cards = Array.from(document.querySelectorAll('[class*="order-card"], [class*="orderCard"], [data-order-id]'));
            for (const card of cards) {
              const text = clean(card.innerText, 1200);
              const attrId = card.getAttribute('data-order-id') || '';
              const idMatch = text.match(/(?:订单号|订单编号|订单ID)\s*[:：]?\s*([A-Za-z0-9-]{6,})/);
              const orderId = attrId || (idMatch ? idMatch[1] : '');
              if (!orderId) continue;
              const title = pickText(card, ['[class*="title"]', '[class*="name"]', '[class*="goods"]']);
              const amount = pickText(card, ['[class*="price"]', '[class*="amount"]']);
              const status = pickText(card, ['[class*="status"]', '[class*="state"]']);
              const createdAt = pickText(card, ['[class*="time"]', '[class*="date"]']);
              const imageUrl = pickImg(card, ['img']);
              addStructured({
                orderId,
                title,
                amount,
                status,
                createdAt,
                carrier: carrierNames.find((n) => text.includes(n)) || '',
                trackingNo: (text.match(trackingPattern) || [])[1] || '',
                imageUrl,
              });
            }
          }

          const matches = (text) => [...text.matchAll(new RegExp(orderPattern.source, 'g'))];
          const candidates = Array.from(document.body?.querySelectorAll('*') || []).filter((el) => {
            if (!visible(el)) return false;
            const text = (el.innerText || '').trim();
            return text.length >= 40 && text.length <= 4000 && matches(text).length === 1;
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

          const bodyText = document.body?.innerText || '';
          const host = location.hostname.toLowerCase();
          const loginHost = host.includes('passport.') || host.includes('login.');
          const visiblePassword = Array.from(document.querySelectorAll('input[type="password"]')).some(visible);
          const loginPrompt = /扫码登录|请先登录|未登录|登录后查看|立即登录|账号登录|手机验证码登录|短信登录/.test(bodyText);
          const emptyOrders = /暂无订单|当前没有订单|没有相关订单|还没有订单|您还没有相关订单/.test(bodyText);
          const orderPath = /order|list_bought|trade/i.test(location.pathname + location.search);
          const orderPage = !loginHost && (orderPath || /我的订单|全部订单|已买到的宝贝|待付款|待收货|退款\/售后/.test(bodyText) || emptyOrders || structured.size > 0 || byOrder.size > 0);
          const isLoginPage = loginHost || /\/(?:login|signin|passport|auth)/i.test(location.pathname) || visiblePassword;
          const loginRequired = isLoginPage || (loginPrompt && structured.size === 0 && byOrder.size === 0 && !emptyOrders);
          const authenticated = orderPage && !loginRequired &&
            (structured.size > 0 || byOrder.size > 0 || emptyOrders || /我的订单|全部订单|已买到的宝贝|待收货|待付款/.test(bodyText));
          const loggedIn = !isLoginPage && !loginRequired &&
            (authenticated || /退出登录|我的订单|待收货|个人中心|购物车/.test(bodyText));
          const loading = Array.from(document.querySelectorAll('[aria-busy="true"]')).some(visible) ||
            /正在加载|加载中|请稍候/.test(bodyText);

          let scroller = document.scrollingElement || document.documentElement;
          let maxScroll = Math.max(0, scroller.scrollHeight - scroller.clientHeight);
          for (const el of document.body?.querySelectorAll('*') || []) {
            if (!visible(el)) continue;
            const style = getComputedStyle(el);
            if (/auto|scroll/.test(style.overflowY) && el.scrollHeight - el.clientHeight > maxScroll) {
              scroller = el;
              maxScroll = el.scrollHeight - el.clientHeight;
            }
          }
          if (autoScroll && authenticated && !emptyOrders && maxScroll > 0) {
            const currentTop = scroller.scrollTop;
            if (maxScroll - currentTop > 24) {
              scroller.scrollTop = Math.min(maxScroll, currentTop + Math.max(420, scroller.clientHeight * 0.72));
            }
          }
          const atBottom = maxScroll - (scroller.scrollTop || 0) <= 24;

          return JSON.stringify({
            orderPage,
            authenticated,
            loggedIn,
            isLoginPage,
            loginRequired,
            emptyOrders,
            loading,
            atBottom,
            paginationTriggered: false,
            contentExtent: scroller.scrollHeight,
            structuredOrders: Array.from(structured.values()).slice(0, 120),
            blocks: Array.from(byOrder.values()).slice(0, 120),
          });
        })()
    """.trimIndent()
}