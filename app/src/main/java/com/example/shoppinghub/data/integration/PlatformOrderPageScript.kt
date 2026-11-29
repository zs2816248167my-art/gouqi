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
            const detailStore = window.__shoppingHubCapturedDetails || (window.__shoppingHubCapturedDetails = new Map());
            const clean = (v, limit = 120) => String(v == null ? '' : v).replace(/\u00a0/g, ' ').replace(/\s+/g, ' ').trim().slice(0, limit);
            const normImg = (raw) => {
              const u = String(raw || '').trim();
              if (!u || u.startsWith('data:') || /^(?:done|null|undefined)$/i.test(u)) return '';
              const isJdProductImg = /360buyimg\.com.*\/jfs\//i.test(u) || /(?:^|\/)jfs\//i.test(u);
              if (!isJdProductImg && /blank\.gif|spacer\.gif|placeholder|loading\.gif|\/icon[-_.]|avatar|logo/i.test(u)) return '';
              let full = '';
              if (u.startsWith('//')) full = 'https:' + u;
              else if (u.startsWith('http://')) full = 'https://' + u.slice(7);
              else if (u.startsWith('https://')) full = u;
              else if (/^(?:\/)?(?:(?:[Nn]\d+|pop|mobilecms)\/)?(?:s\d+x\d+_)?jfs\//i.test(u)) {
                const p = u.replace(/^\//, '');
                full = /^(?:[Nn]\d+|pop|mobilecms)\//i.test(p) ? ('https://img10.360buyimg.com/' + p) : ('https://img10.360buyimg.com/n1/' + p);
              }
              else return '';
              return full
                .replace(/\.(jpe?g|png|webp)(?:![^/?#]*)?\.avif(?=$|[?#])/i, '.$1')
                .replace(/\.avif(?=$|[?#])/i, '')
                .replace(/\.(jpe?g|png|webp)(?:![^/?#]*)?\.dpg(?:\.webp)?(?=$|[?#])/i, '.$1')
                .replace(/\.dpg(?:\.webp)?(?=$|[?#])/i, '')
                .replace(/!cc_\d+x\d+(?:[^/?#]*)?(?=$|[?#])/i, '')
                .replace(/!q\d+(?:\.dpg)?(?:\.webp)?(?=$|[?#])/i, '');
            };
            const isValidAddr = (raw) => {
              const s = clean(raw, 120);
              if (s.length < 6) return false;
              if (/退货地址|寄件地址|商家地址|售后地址|卖家地址|发票抬头|营业执照|运费险|隐私保护/.test(s)) return false;
              const tokens = ['省', '市', '区', '县', '镇', '乡', '村', '路', '街', '道', '巷', '弄', '号', '栋', '楼', '单元', '室', '园', '苑', '小区', '广场', '大厦', '座', '层'];
              const hits = tokens.filter((t) => s.includes(t)).length;
              if (hits >= 2) return true;
              const hasAdmin = /[省市区县]/.test(s) || /^(?:北京|上海|天津|重庆)/.test(s);
              const hasNumOrMask = /1\d{2}\*{2,4}\d{3,4}|\d|\*/.test(s);
              if (hasAdmin && (hasNumOrMask || s.length >= 8)) return true;
              return s.includes('*') && hits >= 1 && s.length >= 7;
            };
            const normDetailUrl = (raw) => {
              const u = String(raw || '').trim();
              if (!u || u.startsWith('javascript:')) return '';
              if (u.startsWith('//')) return 'https:' + u;
              if (u.startsWith('http://')) return 'https://' + u.slice(7);
              if (u.startsWith('/')) return location.origin + u;
              return u.startsWith('https://') ? u : '';
            };
            const putDetail = (detail) => {
              const id = clean(detail?.orderNumber, 80);
              if (!id || id.length < 6) return;
              const shippingAddress = clean(detail.shippingAddress, 120);
              const carrier = clean(detail.carrier, 40);
              const trackingNo = clean(detail.trackingNo, 80);
              const variant = clean(detail.variant, 60);
              const imageUrl = normImg(detail.imageUrl);
              const pickupCode = clean(detail.pickupCode, 30);
              const pickupStation = clean(detail.pickupStation, 80);
              const title = clean(detail.title, 100);
              const etaHint = clean(detail.etaHint, 40);
              const events = Array.isArray(detail.events) ? detail.events.filter((e) => e && e.context).slice(0, 15) : [];
              if (!shippingAddress && !carrier && !trackingNo && !pickupCode && !pickupStation && !imageUrl && events.length === 0 && !etaHint) return;
              const prev = detailStore.get(id) || {};
              const prevEvents = Array.isArray(prev.events) ? prev.events : [];
              const mergedEvents = events.length >= prevEvents.length ? events : prevEvents;
              const merged = {
                orderNumber: id,
                title: title || prev.title || '',
                shippingAddress: shippingAddress || prev.shippingAddress || '',
                carrier: carrier || prev.carrier || '',
                trackingNo: trackingNo || prev.trackingNo || '',
                variant: variant || prev.variant || '',
                imageUrl: imageUrl || prev.imageUrl || '',
                pickupCode: pickupCode || prev.pickupCode || '',
                pickupStation: pickupStation || prev.pickupStation || '',
                etaHint: etaHint || prev.etaHint || '',
                events: mergedEvents,
              };
              detailStore.set(id, merged);
              const existingOrder = store.get(id);
              if (existingOrder) {
                store.set(id, {
                  ...existingOrder,
                  shippingAddress: merged.shippingAddress || existingOrder.shippingAddress,
                  carrier: merged.carrier || existingOrder.carrier,
                  trackingNo: merged.trackingNo || existingOrder.trackingNo,
                  variant: merged.variant || existingOrder.variant,
                  imageUrl: merged.imageUrl || existingOrder.imageUrl,
                  event: merged.events[0]?.context || existingOrder.event,
                });
              }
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
              if (store.size >= 600 && !store.has(id)) return;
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
                shippingAddress: isValidAddr(item.shippingAddress) ? clean(item.shippingAddress, 120) : '',
                detailUrl: normDetailUrl(item.detailUrl),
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
            const extractIdFromUrl = (url) => {
              const m = String(url || '').match(/(?:order_sn|orderSn|bizOrderId|biz_order_id|orderid|orderId|dealId|deal_id)=([A-Za-z0-9-]{6,})/i);
              return m ? m[1] : '';
            };
            const collectFromJson = (root, reqUrl) => {
              if (!root || typeof root !== 'object') return;
              const urlOrderId = extractIdFromUrl(reqUrl);
              const findRootOrderId = (obj) => {
                if (urlOrderId) return urlOrderId;
                const q = [obj];
                const s = new Set();
                let n = 0;
                while (q.length > 0 && n < 80) {
                  n++;
                  const node = q.shift();
                  if (!node || typeof node !== 'object' || s.has(node)) continue;
                  s.add(node);
                  const idVal = node.orderSn ?? node.order_sn ?? node.bizOrderId ?? node.dealId ?? node.orderId;
                  if (idVal && typeof idVal !== 'object' && String(idVal).length >= 6) return String(idVal);
                  for (const v of Object.values(node)) {
                    if (v && typeof v === 'object') q.push(v);
                  }
                }
                return '';
              };
              const rootOrderId = findRootOrderId(root);
              const seen = new Set();
              const queue = [root];
              let steps = 0;
              while (queue.length > 0 && steps < 1500) {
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
                    const delivery = o?.deliveryInfo || o?.addressInfo || o?.receiverInfo || {};
                    const logistics = o?.logisticsInfo || {};
                    const rawFullAddr = typeof delivery.address === 'string' ? delivery.address : (typeof delivery.fullAddress === 'string' ? delivery.fullAddress : '');
                    const addrParts = [
                      delivery.province, delivery.city, delivery.area || delivery.district,
                      delivery.town, delivery.addressDetail || delivery.detailAddress || delivery.fullAddress || delivery.address,
                    ].filter(Boolean).join('');
                    const addrBody = rawFullAddr.length >= addrParts.length ? rawFullAddr : addrParts;
                    const receiver = [delivery.fullName || delivery.name || delivery.receiverName, delivery.mobile || delivery.phone].filter(Boolean).join(' ');
                    const shippingAddress = isValidAddr(addrBody)
                      ? clean(receiver && !addrBody.includes(receiver) ? addrBody + '（' + receiver + '）' : addrBody, 120)
                      : '';
                    const ops = Array.isArray(o?.statusInfo?.operations) ? o.statusInfo.operations : [];
                    const detailOp = ops.find((op) => /detail|订单详情/i.test(String(op?.text || '') + ' ' + String(op?.url || '')));
                    putOrder({
                      orderId: o?.id || o?.orderInfo?.id,
                      title: titles.join('、'),
                      variant,
                      quantity: qty,
                      amount: o?.payInfo?.actualFee,
                      status: o?.statusInfo?.text,
                      createdAt: o?.orderInfo?.createTime,
                      carrier: delivery.shipType || logistics.companyName || logistics.cpName,
                      trackingNo: delivery.mailNo || logistics.mailNo || logistics.logisticsNum,
                      imageUrl: subs[0]?.itemInfo?.pic || subs[0]?.itemInfo?.picUrl,
                      shippingAddress,
                      detailUrl: detailOp?.url || o?.orderInfo?.detailUrl || '',
                    });
                  }
                }
                // JD dealList / orderList / orderInfoList
                for (const key of ['dealList', 'orderList', 'orderInfoList']) {
                  if (Array.isArray(cur[key])) {
                    for (const o of cur[key]) {
                      const wares = Array.isArray(o?.productList) ? o.productList : (Array.isArray(o?.wareInfoList) ? o.wareInfoList : []);
                      const titles = wares.map((w) => clean(w?.name || w?.wname || w?.title, 80)).filter(Boolean);
                      const variant = clean(wares[0]?.spec || wares[0]?.extInfo || [wares[0]?.color, wares[0]?.size].filter(Boolean).join(' '), 60);
                      const consignee = o?.consigneeInfo || o?.addressInfo || {};
                      const addrText = [
                        consignee.province || o?.provinceName,
                        consignee.city || o?.cityName,
                        consignee.county || consignee.area || o?.countyName,
                        consignee.town || o?.townName,
                        consignee.fullAddress || consignee.address || o?.address || o?.detailAddress,
                      ].filter(Boolean).join('');
                      const receiver = [consignee.fullname || consignee.name || o?.consigneeName, consignee.mobile || consignee.phone || o?.mobile].filter(Boolean).join(' ');
                      const shippingAddress = isValidAddr(addrText)
                        ? clean(receiver && !addrText.includes(receiver) ? addrText + '（' + receiver + '）' : addrText, 120)
                        : '';
                      putOrder({
                        orderId: o?.dealId || o?.orderId || o?.id,
                        title: titles.join('、') || o?.title || o?.wareName,
                        variant,
                        quantity: wares.reduce((sum, w) => sum + (Number(w?.num || w?.count) || 1), 0),
                        amount: o?.shouldPay ?? o?.factPrice ?? o?.totalPrice ?? o?.orderPrice ?? o?.payMoney,
                        status: o?.stateName || o?.orderStateName || o?.statusName || o?.orderStatusName,
                        createdAt: o?.dateSubmit || o?.orderTime || o?.createTime || o?.submitTime,
                        carrier: o?.carrierName || o?.expressCompany,
                        trackingNo: o?.waybillCode || o?.expressNo || o?.trackingNo,
                        imageUrl: wares[0]?.img || wares[0]?.imageurl || wares[0]?.imgUrl || wares[0]?.imgPath || wares[0]?.imagePath || wares[0]?.wareImg || wares[0]?.skuImg || wares[0]?.picUrl || o?.imgUrl || o?.imagePath,
                        shippingAddress,
                        detailUrl: o?.detailUrl || o?.orderDetailUrl || '',
                      });
                    }
                  }
                }
                // PDD orders
                for (const pddKey of ['orders', 'orderList']) {
                  if (Array.isArray(cur[pddKey])) {
                    for (const o of cur[pddKey]) {
                      const id = o?.orderSn ?? o?.order_sn;
                      if (!id) continue;
                      const goods = Array.isArray(o?.orderGoods) ? o.orderGoods : (Array.isArray(o?.order_goods) ? o.order_goods : []);
                      const titles = goods.map((g) => clean(g?.goodsName ?? g?.goods_name ?? g?.name, 80)).filter(Boolean);
                      const variant = clean(goods.map((g) => typeof g?.spec === 'string' ? g.spec : (g?.skuSpec ?? g?.sku_spec ?? '')).filter(Boolean).join('；'), 60);
                      const rawFen = o?.orderAmountCent ?? o?.order_amount ?? o?.orderAmount;
                      const fen = rawFen != null && rawFen !== '' ? Number(rawFen) : NaN;
                      const amount = Number.isFinite(fen) && fen >= 0 ? (fen / 100).toFixed(2) : '';
                      const addrObj = o?.addressInfo ?? o?.address_info ?? o?.receiveAddress ?? o?.receive_address ??
                        o?.shippingInfo ?? o?.shipping_info ?? o?.orderAddress ?? o?.order_address ??
                        o?.receiveAddressInfo ?? o?.receive_address_info ?? o?.userAddress ?? o?.user_address ??
                        o?.buyerAddress ?? o?.buyer_address ?? o?.shippingAddressInfo ?? o?.shipping_address_info ??
                        o?.orderAddressInfo ?? o?.order_address_info ?? o?.addressInfoVo ?? o?.address_info_vo ?? o;
                      const addrProv = addrObj?.provinceName ?? addrObj?.province_name ?? o?.provinceName ?? o?.province_name;
                      const addrCity = addrObj?.cityName ?? addrObj?.city_name ?? o?.cityName ?? o?.city_name;
                      const addrDist = addrObj?.districtName ?? addrObj?.district_name ?? o?.districtName ?? o?.district_name;
                      const addrStreet = addrObj?.streetName ?? addrObj?.street_name ?? addrObj?.townName ?? addrObj?.town_name;
                      const addrDetail = addrObj?.addressDisplay ?? addrObj?.address_display ?? addrObj?.displayAddress ?? addrObj?.display_address ??
                        addrObj?.maskedAddress ?? addrObj?.masked_address ?? addrObj?.addressDesc ?? addrObj?.address_desc ??
                        addrObj?.shippingAddress ?? addrObj?.shipping_address ?? addrObj?.addressContent ?? addrObj?.address_content ??
                        addrObj?.addressText ?? addrObj?.address_text ?? addrObj?.receiveAddress ?? addrObj?.receive_address ??
                        addrObj?.address ?? addrObj?.detailAddress ?? addrObj?.detail_address ??
                        o?.addressDisplay ?? o?.address_display ?? o?.shippingAddress ?? o?.shipping_address ?? o?.address;
                      const addrPrefix = [addrProv, addrCity, addrDist, addrStreet].filter(Boolean).join('');
                      const addrDetailStr = typeof addrDetail === 'string' ? addrDetail.trim() : '';
                      const addrRegion = addrDetailStr && addrPrefix && (addrDetailStr.startsWith(String(addrProv || '')) || addrDetailStr.startsWith(String(addrCity || '')))
                        ? addrDetailStr
                        : [addrProv, addrCity, addrDist, addrStreet, addrDetailStr].filter(Boolean).join('');
                      const receiver = [
                        addrObj?.receiveName ?? addrObj?.receive_name ?? addrObj?.receiverName ?? o?.receiveName ?? o?.receive_name,
                        addrObj?.mobile ?? addrObj?.phone ?? o?.mobile,
                      ].filter(Boolean).join(' ');
                      const shippingAddress = isValidAddr(addrRegion)
                        ? clean(receiver && !addrRegion.includes(receiver) ? addrRegion + '（' + receiver + '）' : addrRegion, 120)
                        : '';
                      putOrder({
                        orderId: id,
                        title: titles.join('、') || o?.listItemName,
                        variant,
                        quantity: goods.reduce((sum, g) => sum + (Number(g?.goodsNumber ?? g?.goods_number ?? g?.quantity) || 1), 0),
                        amount,
                        status: o?.orderStatusPrompt ?? o?.order_status_prompt,
                        createdAt: String(o?.orderTime ?? o?.order_time ?? ''),
                        carrier: o?.shippingName ?? o?.shipping_name ?? o?.logisticsCompany,
                        trackingNo: o?.trackingNumber ?? o?.tracking_number ?? o?.shippingId ?? o?.shipping_id,
                        imageUrl: goods[0]?.thumbUrl ?? goods[0]?.thumb_url ?? goods[0]?.hdThumbUrl ?? goods[0]?.hd_thumb_url,
                        shippingAddress,
                      });
                    }
                  }
                }
                // Douyin order_list / shop_order_list
                for (const key of ['order_list', 'shop_order_list']) {
                  if (Array.isArray(cur[key])) {
                    for (const o of cur[key]) {
                      const items = Array.isArray(o?.order_item_list) ? o.order_item_list : (Array.isArray(o?.item_list) ? o.item_list : []);
                      const title = items.map((i) => clean(i?.product_name || i?.title, 80)).filter(Boolean).join('、') || o?.product_name || o?.title;
                      const variant = clean(items[0]?.sku_spec || items[0]?.spec_desc || items[0]?.spec, 60);
                      const qty = items.reduce((sum, i) => sum + (Number(i?.item_num || i?.quantity || i?.buy_num) || 1), 0);
                      const rawFen = o?.pay_amount ?? o?.actual_amount;
                      const fen = rawFen != null && rawFen !== '' ? Number(rawFen) : NaN;
                      const amount = Number.isFinite(fen) && fen >= 0 ? (fen / 100).toFixed(2) : '';
                      const recv = o?.receiver_info || o?.address_info || o?.post_addr || {};
                      const addrText = [
                        recv?.province?.name || recv?.province,
                        recv?.city?.name || recv?.city,
                        recv?.town?.name || recv?.district || recv?.area,
                        recv?.detail || recv?.address_detail || recv?.address,
                      ].filter(Boolean).join('');
                      const receiver = [recv?.name || recv?.receiver_name, recv?.mobile || recv?.tel].filter(Boolean).join(' ');
                      const shippingAddress = clean(receiver ? (addrText ? addrText + '（' + receiver + '）' : receiver) : addrText, 120);
                      putOrder({
                        orderId: o?.order_id || o?.shop_order_id,
                        title,
                        variant,
                        quantity: Math.max(1, qty || 1),
                        amount,
                        status: o?.status_desc || o?.order_status_desc || o?.status_text,
                        createdAt: String(o?.create_time ?? o?.order_time ?? ''),
                        carrier: o?.logistics_company || o?.company_name || o?.express_name,
                        trackingNo: o?.tracking_no || o?.logistics_code,
                        imageUrl: items[0]?.product_img || items[0]?.cover || o?.cover,
                        shippingAddress,
                      });
                    }
                  }
                }

                // 单笔订单详情对象（PDD / 淘宝 / 京东 / 抖音详情 XHR 接口，支持跨层级挂靠到根订单号）
                const localId = cur.orderSn ?? cur.order_sn ?? cur.bizOrderId ?? cur.dealId ?? cur.orderId;
                const effectiveId = (localId && typeof localId !== 'object') ? String(localId) : rootOrderId;
                if (effectiveId && effectiveId.length >= 6) {
                  const a = cur.addressInfo ?? cur.address_info ?? cur.receiveAddress ?? cur.receive_address ??
                    cur.shippingInfo ?? cur.shipping_info ?? cur.orderAddress ?? cur.order_address ??
                    cur.receiveAddressInfo ?? cur.receive_address_info ?? cur.userAddress ?? cur.user_address ??
                    cur.buyerAddress ?? cur.buyer_address ?? cur.shippingAddressInfo ?? cur.shipping_address_info ??
                    cur.orderAddressInfo ?? cur.order_address_info ?? cur.addressInfoVo ?? cur.address_info_vo ??
                    cur.addressModel ?? cur.address_model ?? cur.receiverAddress ?? cur.receiver_address ??
                    cur.consigneeInfo ?? cur.deliveryInfo ?? cur.receiverInfo ?? cur.receiver_info ?? cur.post_addr ?? cur;
                  const region = typeof a === 'string' ? a : [
                    a?.provinceName ?? a?.province_name ?? a?.province?.name ?? (typeof a?.province === 'string' ? a.province : '') ?? cur.provinceName ?? cur.province_name,
                    a?.cityName ?? a?.city_name ?? a?.city?.name ?? (typeof a?.city === 'string' ? a.city : '') ?? cur.cityName ?? cur.city_name,
                    a?.districtName ?? a?.district_name ?? a?.county ?? a?.area ?? a?.town?.name ?? (typeof a?.district === 'string' ? a.district : '') ?? cur.districtName ?? cur.district_name,
                    a?.streetName ?? a?.street_name ?? a?.townName ?? a?.town_name ?? (typeof a?.town === 'string' ? a.town : ''),
                    a?.addressDisplay ?? a?.address_display ?? a?.displayAddress ?? a?.display_address ??
                      a?.maskedAddress ?? a?.masked_address ?? a?.addressDesc ?? a?.address_desc ??
                      a?.shippingAddress ?? a?.shipping_address ?? a?.addressDetail ?? a?.address_detail ??
                      a?.addressContent ?? a?.address_content ?? a?.addressText ?? a?.address_text ??
                      a?.receiveAddress ?? a?.receive_address ??
                      a?.detailAddress ?? a?.detail_address ?? a?.fullAddress ?? a?.full_address ?? a?.detail ??
                      a?.address ?? cur.addressDisplay ?? cur.address_display ?? cur.shippingAddress ?? cur.shipping_address ?? cur.detailAddress,
                  ].filter(Boolean).join('');
                  const recv = typeof a === 'object' && a ? [
                    (a !== cur ? (a.receiveName ?? a.receive_name ?? a.receiverName ?? a.receiver_name ?? a.fullName ?? a.fullname ?? a.name) : (a.receiveName ?? a.receive_name ?? a.receiverName ?? a.receiver_name)) ?? cur.receiveName ?? cur.receive_name,
                    a.mobile ?? a.phone ?? a.tel ?? a.receiveMobile ?? a.receive_mobile ?? cur.mobile,
                  ].filter(Boolean).join(' ') : '';
                  const addr = isValidAddr(region)
                    ? clean(recv && !region.includes(recv) ? region + '（' + recv + '）' : region, 120)
                    : '';
                  const logs = cur.logisticsInfo || cur.expressInfo || cur.express_info || cur;
                  const pCode = clean(logs?.pickupCode ?? logs?.pickup_code ?? logs?.pickUpCode ?? logs?.takeCode ?? cur.pickupCode ?? cur.pickup_code, 30);
                  const pStation = clean(logs?.stationName ?? logs?.station_name ?? logs?.pickupAddress ?? logs?.pickup_address ?? logs?.stationAddress ?? cur.stationName ?? cur.station_name, 80);
                  const track = clean(logs?.trackingNumber ?? logs?.tracking_number ?? logs?.waybillCode ?? logs?.mailNo ?? logs?.logisticsNum ?? logs?.shippingId ?? logs?.shipping_id ?? cur.trackingNumber ?? cur.tracking_number, 80);
                  const carr = clean(logs?.shippingName ?? logs?.shipping_name ?? logs?.logisticsCompany ?? logs?.companyName ?? logs?.cpName ?? cur.shippingName ?? cur.shipping_name, 40);
                  const rawTraces = Array.isArray(cur.traces) ? cur.traces
                    : (Array.isArray(cur.traceList) ? cur.traceList
                    : (Array.isArray(cur.transitStepInfo) ? cur.transitStepInfo
                    : (Array.isArray(cur.orderTrack) ? cur.orderTrack
                    : (Array.isArray(cur.trackList) ? cur.trackList
                    : (Array.isArray(logs?.traces) ? logs.traces
                    : (Array.isArray(logs?.track_list) ? logs.track_list : []))))));
                  const traceEvents = rawTraces.map((tr) => {
                    const desc = clean(tr?.info ?? tr?.context ?? tr?.desc ?? tr?.statusDesc ?? tr?.statusDescText ?? tr?.content ?? tr?.message, 160);
                    const tm = clean(tr?.time ?? tr?.ftime ?? tr?.opTime ?? tr?.createTime ?? tr?.occurTime ?? tr?.msgTime, 32);
                    const loc = clean(tr?.city ?? tr?.areaName ?? tr?.location, 30);
                    return desc ? { time: tm, context: desc, location: loc } : null;
                  }).filter(Boolean).slice(0, 15);
                  const etaHint = clean(logs?.promiseTimeDesc ?? logs?.etaDesc ?? cur.promiseTimeDesc ?? cur.deliveryTimeDesc, 40);
                  const goods = Array.isArray(cur.orderGoods) ? cur.orderGoods : (Array.isArray(cur.order_goods) ? cur.order_goods : (Array.isArray(cur.subOrders) ? cur.subOrders : (Array.isArray(cur.productList) ? cur.productList : (Array.isArray(cur.wareInfoList) ? cur.wareInfoList : []))));
                  const img = goods[0]?.thumbUrl ?? goods[0]?.thumb_url ?? goods[0]?.hdThumbUrl ?? goods[0]?.itemInfo?.pic ?? goods[0]?.img ?? goods[0]?.imageurl ?? goods[0]?.imgUrl ?? goods[0]?.imgPath ?? goods[0]?.imagePath ?? goods[0]?.wareImg ?? goods[0]?.skuImg ?? goods[0]?.picUrl ?? '';
                  const spec = typeof goods[0]?.spec === 'string' ? goods[0].spec : (goods[0]?.skuSpec ?? goods[0]?.sku_spec ?? '');
                  if (addr || track || carr || pCode || pStation || img || traceEvents.length > 0 || etaHint) {
                    putDetail({
                      orderNumber: effectiveId,
                      shippingAddress: addr,
                      carrier: carr,
                      trackingNo: track,
                      variant: spec,
                      imageUrl: img,
                      pickupCode: pCode,
                      pickupStation: pStation,
                      events: traceEvents,
                      etaHint,
                    });
                  }
                }

                for (const val of Object.values(cur)) {
                  if (val && typeof val === 'object') queue.push(val);
                }
              }
            };
            const shouldInspectUrl = (url) => {
              if (!url) return false;
              return /order|trade|bought|mtop|deal|list|logistics|parcel|yangkeduo|pinduoduo|detail|aristotle|address|delivery|express|waybill|shipping|consignee|buyer/i.test(String(url));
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
                        if (json) collectFromJson(json, reqUrl);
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
                    if (json) collectFromJson(json, this.__shUrl);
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
        ShoppingPlatform.OTHER -> "(() => JSON.stringify({}))()"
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
            if (!url || url.startsWith('data:') || /^(?:done|null|undefined)$/i.test(url)) return '';
            const isJdProductImg = /360buyimg\.com.*\/jfs\//i.test(url) || /(?:^|\/)jfs\//i.test(url);
            if (!isJdProductImg && /blank\.gif|spacer\.gif|placeholder|loading\.gif|\/icon[-_.]|avatar|logo/i.test(url)) return '';
            let full = '';
            if (url.startsWith('//')) full = 'https:' + url;
            else if (url.startsWith('http://')) full = 'https://' + url.slice(7);
            else if (url.startsWith('https://')) full = url;
            else if (/^(?:\/)?(?:(?:[Nn]\d+|pop|mobilecms)\/)?(?:s\d+x\d+_)?jfs\//i.test(url)) {
              const p = url.replace(/^\//, '');
              full = /^(?:[Nn]\d+|pop|mobilecms)\//i.test(p) ? ('https://img10.360buyimg.com/' + p) : ('https://img10.360buyimg.com/n1/' + p);
            }
            else return '';
            return full
              .replace(/\.(jpe?g|png|webp)(?:![^/?#]*)?\.avif(?=$|[?#])/i, '.$1')
              .replace(/\.avif(?=$|[?#])/i, '')
              .replace(/\.(jpe?g|png|webp)(?:![^/?#]*)?\.dpg(?:\.webp)?(?=$|[?#])/i, '.$1')
              .replace(/\.dpg(?:\.webp)?(?=$|[?#])/i, '')
              .replace(/!cc_\d+x\d+(?:[^/?#]*)?(?=$|[?#])/i, '')
              .replace(/!q\d+(?:\.dpg)?(?:\.webp)?(?=$|[?#])/i, '');
          };
          const isValidAddr = (raw) => {
            const s = clean(raw, 120);
            if (s.length < 6) return false;
            if (/退货地址|寄件地址|商家地址|售后地址|卖家地址|发票抬头|营业执照|运费险|隐私保护/.test(s)) return false;
            const tokens = ['省', '市', '区', '县', '镇', '乡', '村', '路', '街', '道', '巷', '弄', '号', '栋', '楼', '单元', '室', '园', '苑', '小区', '广场', '大厦', '座', '层'];
            const hits = tokens.filter((t) => s.includes(t)).length;
            if (hits >= 2) return true;
            const hasAdmin = /[省市区县]/.test(s) || /^(?:北京|上海|天津|重庆)/.test(s);
            const hasNumOrMask = /1\d{2}\*{2,4}\d{3,4}|\d|\*/.test(s);
            if (hasAdmin && (hasNumOrMask || s.length >= 8)) return true;
            return s.includes('*') && hits >= 1 && s.length >= 7;
          };
          const normDetailUrl = (raw) => {
            const u = String(raw || '').trim();
            if (!u || u.startsWith('javascript:')) return '';
            if (u.startsWith('//')) return 'https:' + u;
            if (u.startsWith('http://')) return 'https://' + u.slice(7);
            if (u.startsWith('/')) return location.origin + u;
            return u.startsWith('https://') ? u : '';
          };
          const pickFromSrcset = (rawSet) => {
            const first = String(rawSet || '').split(',')[0]?.trim().split(/\s+/)[0] || '';
            return normalizeImg(first);
          };
          const pickImg = (root, selectors) => {
            for (const sel of selectors) {
              const els = root.querySelectorAll(sel);
              for (const el of els) {
                if (el.naturalWidth > 0 && el.naturalWidth < 28 && el.naturalHeight < 28) continue;
                const attrs = [
                  el.getAttribute('data-lazy-img'),
                  el.getAttribute('data-src'),
                  el.getAttribute('data-original'),
                  el.getAttribute('data-lazy'),
                  el.getAttribute('data-img'),
                  el.getAttribute('data-url'),
                  el.getAttribute('err-poster'),
                  el.currentSrc,
                  el.getAttribute('src'),
                ];
                for (const rawAttr of attrs) {
                  const candidate = normalizeImg(rawAttr);
                  if (candidate) return candidate;
                }
                const fromSrcset = pickFromSrcset(el.getAttribute('srcset') || el.getAttribute('data-srcset'));
                if (fromSrcset) return fromSrcset;
                try {
                  const bg = getComputedStyle(el).backgroundImage || '';
                  const m = bg.match(/url\((['"]?)(.*?)\1\)/i);
                  if (m) {
                    const fromBg = normalizeImg(m[2]);
                    if (fromBg) return fromBg;
                  }
                } catch (_) {}
              }
            }
            const sources = root.querySelectorAll('picture source[srcset]');
            for (const srcEl of sources) {
              const candidate = pickFromSrcset(srcEl.getAttribute('srcset'));
              if (candidate) return candidate;
            }
            return '';
          };

          const structured = new Map();
          const addStructured = (item) => {
            if (!item || !item.orderId || item.orderId.length < 6) return;
            if (!item.title || item.title.length < 2 || item.title === item.orderId) return;
            if (!item.amount || !item.status) return;
            const normImageUrl = normalizeImg(item.imageUrl);
            const prev = structured.get(item.orderId);
            if (!prev) {
              structured.set(item.orderId, { ...item, imageUrl: normImageUrl });
              return;
            }
            const nextTitle = clean(item.title, 100);
            structured.set(item.orderId, {
              ...prev,
              title: nextTitle.length > String(prev.title || '').length ? nextTitle : prev.title,
              variant: prev.variant || clean(item.variant, 60),
              quantity: Math.max(Number(prev.quantity) || 1, Number(item.quantity) || 1),
              carrier: prev.carrier || clean(item.carrier, 40),
              trackingNo: prev.trackingNo || clean(item.trackingNo, 80),
              event: prev.event || clean(item.event, 120),
              imageUrl: prev.imageUrl || normImageUrl,
              shippingAddress: prev.shippingAddress || (isValidAddr(item.shippingAddress) ? clean(item.shippingAddress, 120) : ''),
              detailUrl: prev.detailUrl || normDetailUrl(item.detailUrl),
            });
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
              const imageUrl = pickImg(tbody, ['.goods-item .p-img img', '.p-img img', 'img[src*="360buyimg"]', 'img[data-lazy-img*="360buyimg"]', 'img']);
              const consigneeLines = Array.from(tbody.querySelectorAll('.consignee .prompt-01 p, .consignee .pc p, .consignee .p-address, .consignee-info, .consignee .prompt-01'))
                .map((el) => clean(el.textContent, 100))
                .filter(Boolean);
              const rawConsigneeAddr = clean(consigneeLines.join(' '), 120);
              const shippingAddress = isValidAddr(rawConsigneeAddr) ? rawConsigneeAddr : '';
              const detailLink = tbody.querySelector('a[href*="details.jd.com"], a[href*="orderdetail"], a[href*="item.action"], a[href*="orderid="]');
              const detailUrl = normDetailUrl(detailLink?.getAttribute('href'));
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
                detailUrl,
              });
            }

            const mobileCards = Array.from(document.querySelectorAll('[data-orderid], [class*="order_item"], [class*="order-item"], [class*="order-card"], [class*="orderItem"], .tr-bd'));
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
              const imageUrl = pickImg(card, ['[class*="ware_img"] img', '[class*="goods"] img', '[class*="p-img"] img', 'img[src*="360buyimg"]', 'img[data-lazy-img*="360buyimg"]', 'img']);
              const rawCardAddr = pickText(card, ['[class*="address"]', '[class*="consignee"]']);
              const shippingAddress = isValidAddr(rawCardAddr) ? rawCardAddr : '';
              const detailLink = card.querySelector('a[href*="details.jd.com"], a[href*="orderdetail"], a[href*="item.action"], a[href*="orderid="]');
              const detailUrl = normDetailUrl(detailLink?.getAttribute('href'));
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
                shippingAddress,
                detailUrl,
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
                const ops = Array.isArray(order.statusInfo?.operations) ? order.statusInfo.operations : [];
                const detailOp = ops.find((op) => /detail|订单详情/i.test(String(op?.text || '') + ' ' + String(op?.url || '')));
                const detailUrl = normDetailUrl(detailOp?.url || order.orderInfo?.detailUrl);
                addStructured({
                  orderId,
                  title: titles.join('、').slice(0, 100),
                  variant,
                  quantity: Math.max(1, qty),
                  amount: clean(order.payInfo?.actualFee, 30),
                  status: clean(order.statusInfo?.text, 40),
                  createdAt: clean(order.orderInfo?.createTime, 40),
                  imageUrl,
                  detailUrl,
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
              const rawAddr = pickText(box, ['[class*="address"]', '[class*="consignee"]', '[class*="receiver"]']);
              const shippingAddress = isValidAddr(rawAddr) ? rawAddr : '';
              const detailLink = box.querySelector('a[href*="trade_item_detail"], a[href*="orderDetail"], a[href*="detail"]');
              const detailUrl = normDetailUrl(detailLink?.getAttribute('href'));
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
                shippingAddress,
                detailUrl,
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
              const shippingAddress = pickText(card, ['[class*="address"]', '[class*="receiver"]']);
              addStructured({
                orderId,
                title,
                amount,
                status,
                createdAt,
                carrier: carrierNames.find((n) => text.includes(n)) || '',
                trackingNo: (text.match(trackingPattern) || [])[1] || '',
                imageUrl,
                shippingAddress,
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
              .filter(Boolean).join('\n').slice(0, 3800);
            const id = matches(text)[0]?.[1];
            if (id) {
              const imgUrl = pickImg(best, ['img[src*="360buyimg"]', 'img[data-lazy-img*="360buyimg"]', 'img[src*="alicdn"]', 'img[src*="pddpic"]', '.p-img img', 'img']);
              const enrichedText = imgUrl ? (text + '\n图片: ' + imgUrl) : text;
              if (!byOrder.has(id) || byOrder.get(id).length < enrichedText.length) byOrder.set(id, enrichedText);
            }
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
          const hasVisibleLoadingWidget = Array.from(document.querySelectorAll('[aria-busy="true"], [class*="loading"], [class*="spinner"]')).some((el) => {
            if (!visible(el)) return false;
            const r = el.getBoundingClientRect();
            return r.width >= 16 && r.height >= 16;
          });
          const hasVisibleLoadingText = structured.size === 0 && byOrder.size === 0 && !emptyOrders &&
            Array.from(document.querySelectorAll('div, span, p')).some((el) => {
              if (!visible(el)) return false;
              const t = clean(el.innerText, 24);
              return /^(?:正在加载|加载中|请稍候)[.…]*$/.test(t);
            });
          const loading = hasVisibleLoadingWidget || hasVisibleLoadingText;
          const riskChallenge = /sec\.taobao\.com|punish|baxia|cfe\.m\.jd\.com|\/verify|captcha/i.test(location.href) ||
            (structured.size === 0 && byOrder.size === 0 && /请拖动滑块|拖动滑块|人机验证|安全验证|访问过于频繁|验证码验证/.test(bodyText));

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
            riskChallenge,
            atBottom,
            paginationTriggered: false,
            contentExtent: scroller.scrollHeight,
            structuredOrders: Array.from(structured.values()).slice(0, 120),
            blocks: Array.from(byOrder.values()).slice(0, 120),
          });
        })()
    """.trimIndent()

    /**
     * 启动同源订单详情异步补抓任务，补充列表页缺失的收货地址、快递单号与商品规格。
     * WebView evaluateJavascript 不等待 Promise，需配合 POLL_DETAIL_ENRICH_SCRIPT 轮询结果。
     */
    fun startDetailEnrichScript(platform: ShoppingPlatform, orderIds: List<String>): String {
        val idsJson = org.json.JSONArray(orderIds.take(8)).toString()
        return """
            (() => {
              const mode = '${platform.name}';
              const ids = $idsJson;
              const state = { done: false, patches: [] };
              window.__shoppingHubDetailEnrich = state;
              if (!Array.isArray(ids) || ids.length === 0) {
                state.done = true;
                return true;
              }
              const clean = (v, limit = 120) => String(v == null ? '' : v).replace(/\u00a0/g, ' ').replace(/\s+/g, ' ').trim().slice(0, limit);
              const normImg = (raw) => {
                const u = String(raw || '').trim();
                if (!u || u.startsWith('data:') || /^(?:done|null|undefined)$/i.test(u)) return '';
                const isJdProductImg = /360buyimg\.com.*\/jfs\//i.test(u) || /(?:^|\/)jfs\//i.test(u);
                if (!isJdProductImg && /blank\.gif|spacer\.gif|placeholder|loading\.gif/i.test(u)) return '';
                let full = '';
                if (u.startsWith('//')) full = 'https:' + u;
                else if (u.startsWith('http://')) full = 'https://' + u.slice(7);
                else if (u.startsWith('https://')) full = u;
                else if (/^(?:\/)?(?:(?:[Nn]\d+|pop|mobilecms)\/)?(?:s\d+x\d+_)?jfs\//i.test(u)) {
                  const p = u.replace(/^\//, '');
                  full = /^(?:[Nn]\d+|pop|mobilecms)\//i.test(p) ? ('https://img10.360buyimg.com/' + p) : ('https://img10.360buyimg.com/n1/' + p);
                }
                else return '';
                return full
                  .replace(/\.(jpe?g|png|webp)(?:![^/?#]*)?\.avif(?=$|[?#])/i, '.$1')
                  .replace(/\.avif(?=$|[?#])/i, '')
                  .replace(/\.(jpe?g|png|webp)(?:![^/?#]*)?\.dpg(?:\.webp)?(?=$|[?#])/i, '.$1')
                  .replace(/\.dpg(?:\.webp)?(?=$|[?#])/i, '')
                  .replace(/!cc_\d+x\d+(?:[^/?#]*)?(?=$|[?#])/i, '')
                  .replace(/!q\d+(?:\.dpg)?(?:\.webp)?(?=$|[?#])/i, '');
              };
              const isValidAddr = (raw) => {
                const s = clean(raw, 120);
                if (s.length < 6) return false;
                if (/退货地址|寄件地址|商家地址|售后地址|卖家地址|发票抬头|营业执照|运费险|隐私保护/.test(s)) return false;
                const tokens = ['省', '市', '区', '县', '镇', '乡', '村', '路', '街', '道', '巷', '弄', '号', '栋', '楼', '单元', '室', '园', '苑', '小区', '广场', '大厦', '座', '层'];
                const hits = tokens.filter((t) => s.includes(t)).length;
                if (hits >= 2) return true;
                const hasAdmin = /[省市区县]/.test(s) || /^(?:北京|上海|天津|重庆)/.test(s);
                const hasNumOrMask = /1\d{2}\*{2,4}\d{3,4}|\d|\*/.test(s);
                if (hasAdmin && (hasNumOrMask || s.length >= 8)) return true;
                return s.includes('*') && hits >= 1 && s.length >= 7;
              };
              const decodeUnicode = (s) => String(s || '').replace(/\\u([0-9a-fA-F]{4})/g, (_, h) => String.fromCharCode(parseInt(h, 16)));
              const extractJsonParseCall = (text) => {
                if (!text) return null;
                const m = text.match(/(?:window\.__INITIAL_DATA__|window\.data|var\s+data)\s*=\s*JSON\.parse\s*\(\s*(['"])/);
                if (!m || m.index == null) return null;
                const quote = m[1];
                let i = m.index + m[0].length;
                let buf = '';
                let esc = false;
                for (; i < text.length && buf.length < 400000; i++) {
                  const ch = text[i];
                  if (esc) { buf += '\\' + ch; esc = false; continue; }
                  if (ch === '\\') { esc = true; continue; }
                  if (ch === quote) {
                    try {
                      const unescaped = JSON.parse('"' + buf.replace(/"/g, '\\"').replace(/\\'/g, "'") + '"');
                      return JSON.parse(unescaped);
                    } catch (_) {
                      try { return JSON.parse(buf); } catch (__) { return null; }
                    }
                  }
                  buf += ch;
                }
                return null;
              };
              const extractJsonAfter = (text, markerRegex) => {
                if (!text) return null;
                const fromParse = extractJsonParseCall(text);
                if (fromParse) return fromParse;
                const m = text.match(markerRegex);
                if (!m || m.index == null) return null;
                let idx = text.indexOf('{', m.index + m[0].length - 1);
                if (idx < 0) return null;
                let depth = 0;
                let inStr = false;
                let escape = false;
                for (let i = idx; i < text.length && i - idx < 400000; i++) {
                  const ch = text[i];
                  if (escape) { escape = false; continue; }
                  if (ch === '\\' && inStr) { escape = true; continue; }
                  if (ch === '"') { inStr = !inStr; continue; }
                  if (inStr) continue;
                  if (ch === '{') depth++;
                  else if (ch === '}') {
                    depth--;
                    if (depth === 0) {
                      try { return JSON.parse(text.slice(idx, i + 1)); } catch (_) { return null; }
                    }
                  }
                }
                return null;
              };
              const extractAddressFromObj = (root) => {
                if (!root || typeof root !== 'object') return '';
                const queue = [root];
                const seen = new Set();
                let steps = 0;
                while (queue.length > 0 && steps < 1200) {
                  steps++;
                  const cur = queue.shift();
                  if (!cur || typeof cur !== 'object' || seen.has(cur)) continue;
                  seen.add(cur);
                  const a = cur.addressInfo ?? cur.address_info ?? cur.receiveAddress ?? cur.receive_address ??
                    cur.shippingInfo ?? cur.shipping_info ?? cur.orderAddress ?? cur.order_address ??
                    cur.receiveAddressInfo ?? cur.receive_address_info ?? cur.userAddress ?? cur.user_address ??
                    cur.buyerAddress ?? cur.buyer_address ?? cur.shippingAddressInfo ?? cur.shipping_address_info ??
                    cur.orderAddressInfo ?? cur.order_address_info ?? cur.addressInfoVo ?? cur.address_info_vo ??
                    cur.addressModel ?? cur.address_model ?? cur.receiverAddress ?? cur.receiver_address ??
                    cur.consigneeInfo ?? cur.deliveryInfo ?? cur.receiverInfo ?? cur.receiver_info ?? cur.post_addr ?? cur;
                  if (a && typeof a === 'object') {
                    const directStr = typeof a.addressDisplay === 'string' ? a.addressDisplay
                      : (typeof a.address_display === 'string' ? a.address_display
                      : (typeof a.displayAddress === 'string' ? a.displayAddress
                      : (typeof a.display_address === 'string' ? a.display_address
                      : (typeof a.maskedAddress === 'string' ? a.maskedAddress
                      : (typeof a.masked_address === 'string' ? a.masked_address
                      : (typeof a.address === 'string' ? a.address
                      : (typeof a.fullAddress === 'string' ? a.fullAddress
                      : (typeof a.addressContent === 'string' ? a.addressContent : ''))))))));
                    const regionParts = [
                      a.provinceName ?? a.province_name ?? a.province?.name ?? (typeof a.province === 'string' ? a.province : ''),
                      a.cityName ?? a.city_name ?? a.city?.name ?? (typeof a.city === 'string' ? a.city : ''),
                      a.districtName ?? a.district_name ?? a.county ?? a.area ?? a.town?.name ?? (typeof a.district === 'string' ? a.district : ''),
                      a.streetName ?? a.street_name ?? a.townName ?? a.town_name ?? (typeof a.town === 'string' ? a.town : ''),
                      a.addressDisplay ?? a.address_display ?? a.displayAddress ?? a.display_address ??
                        a.maskedAddress ?? a.masked_address ?? a.addressDesc ?? a.address_desc ??
                        a.shippingAddress ?? a.shipping_address ?? a.addressDetail ?? a.address_detail ??
                        a.addressContent ?? a.address_content ?? a.addressText ?? a.address_text ??
                        a.receiveAddress ?? a.receive_address ??
                        a.detailAddress ?? a.detail_address ?? a.fullAddress ?? a.full_address ?? a.detail ??
                        (typeof a.address === 'string' ? a.address : ''),
                    ].filter(Boolean).join('');
                    const region = directStr.length >= regionParts.length ? directStr : regionParts;
                    const recv = [
                      (a !== cur ? (a.receiveName ?? a.receive_name ?? a.receiverName ?? a.receiver_name ?? a.fullName ?? a.fullname ?? a.name) : (a.receiveName ?? a.receive_name ?? a.receiverName ?? a.receiver_name)),
                      a.mobile ?? a.phone ?? a.tel ?? a.receiveMobile ?? a.receive_mobile,
                    ].filter(Boolean).join(' ');
                    if (isValidAddr(region)) {
                      return clean(recv && !region.includes(recv) ? region + '（' + recv + '）' : region, 120);
                    }
                  }
                  for (const v of Object.values(cur)) {
                    if (v && typeof v === 'object') queue.push(v);
                  }
                }
                return '';
              };
              const fetchTextWithTimeout = async (url, extraHeaders) => {
                const ctrl = typeof AbortController === 'function' ? new AbortController() : null;
                const timer = ctrl ? setTimeout(() => { try { ctrl.abort(); } catch (_) {} }, 5000) : null;
                try {
                  const res = await fetch(url, {
                    credentials: 'include',
                    headers: extraHeaders || undefined,
                    signal: ctrl ? ctrl.signal : undefined,
                  });
                  if (!res.ok) return '';
                  return await res.text();
                } catch (_) {
                  return '';
                } finally {
                  if (timer) clearTimeout(timer);
                }
              };
              const parsePddDetail = (id, rawText) => {
                if (!rawText) return null;
                let addr = '';
                let carrier = '';
                let trackingNo = '';
                let variant = '';
                let imageUrl = '';
                let pickupCode = '';
                let pickupStation = '';
                let etaHint = '';
                let events = [];
                try {
                  const data = rawText.trim().startsWith('{')
                    ? JSON.parse(rawText)
                    : (extractJsonAfter(rawText, /window\.rawData\s*=\s*/) ||
                       extractJsonAfter(rawText, /window\.__INITIAL_STATE__\s*=\s*/));
                  if (data) {
                    const info = data?.orderInfo || data?.data?.orderInfo || data?.data || data || {};
                    addr = extractAddressFromObj(info) || extractAddressFromObj(data);
                    carrier = clean(info?.shippingName || info?.shipping_name || info?.logisticsCompany || data?.shippingName || data?.shipping_name, 40);
                    trackingNo = clean(info?.trackingNumber || info?.tracking_number || info?.shippingId || info?.shipping_id || data?.trackingNumber || data?.tracking_number, 60);
                    const g = Array.isArray(info?.orderGoods) ? info.orderGoods[0] : (Array.isArray(info?.order_goods) ? info.order_goods[0] : null);
                    variant = clean(g?.spec || g?.skuSpec || g?.sku_spec, 60);
                    imageUrl = normImg(g?.thumbUrl || g?.thumb_url || g?.hdThumbUrl || g?.hd_thumb_url);
                    pickupCode = clean(info?.pickupCode || info?.pickup_code || info?.pickUpCode, 30);
                    pickupStation = clean(info?.stationName || info?.station_name || info?.pickupAddress || info?.pickup_address, 80);
                    etaHint = clean(info?.promiseTimeDesc || info?.etaDesc || data?.promiseTimeDesc, 40);
                    const rawTraces = Array.isArray(info?.traces) ? info.traces
                      : (Array.isArray(data?.traces) ? data.traces
                      : (Array.isArray(data?.track_list) ? data.track_list : []));
                    events = rawTraces.map((tr) => {
                      const desc = clean(tr?.info || tr?.context || tr?.desc || tr?.statusDesc || tr?.content, 160);
                      const tm = clean(tr?.time || tr?.ftime || tr?.opTime || tr?.createTime, 32);
                      return desc ? { time: tm, context: desc } : null;
                    }).filter(Boolean).slice(0, 15);
                  }
                } catch (_) {}
                if (!addr) {
                  const decoded = decodeUnicode(rawText);
                  const mProv = decoded.match(/"province(?:_name|Name)"\s*:\s*"([^"]+)"/);
                  const mCity = decoded.match(/"city(?:_name|Name)"\s*:\s*"([^"]+)"/);
                  const mDist = decoded.match(/"district(?:_name|Name)"\s*:\s*"([^"]+)"/);
                  const mAddr = decoded.match(/"(?:address_display|addressDisplay|display_address|displayAddress|masked_address|maskedAddress|address_desc|addressDesc|shipping_address|shippingAddress|receive_address|receiveAddress|detail_address|detailAddress|full_address|fullAddress|address)"\s*:\s*"([^"]+)"/);
                  const mName = decoded.match(/"(?:receive_name|receiveName|receiverName|receiver_name)"\s*:\s*"([^"]+)"/);
                  const mMob = decoded.match(/"(?:mobile|phone|receive_mobile|receiveMobile)"\s*:\s*"([^"]+)"/);
                  const region = [mProv?.[1], mCity?.[1], mDist?.[1], mAddr?.[1]].filter(Boolean).join('');
                  const recv = [mName?.[1], mMob?.[1]].filter(Boolean).join(' ');
                  const candidateAddr = clean(recv ? (region ? region + '（' + recv + '）' : recv) : region, 120);
                  if (isValidAddr(candidateAddr)) addr = candidateAddr;
                }
                if (!trackingNo) {
                  const mTrack = rawText.match(/"(?:tracking_number|trackingNumber|shipping_id|shippingId)"\s*:\s*"([A-Za-z0-9-]{8,})"/);
                  if (mTrack) trackingNo = clean(mTrack[1], 60);
                }
                if (!carrier) {
                  const mCarr = decodeUnicode(rawText).match(/"(?:shipping_name|shippingName|logisticsCompany)"\s*:\s*"([^"]+)"/);
                  if (mCarr) carrier = clean(mCarr[1], 40);
                }
                if (!addr && !trackingNo && !carrier && !variant && !imageUrl && !pickupCode && !pickupStation && events.length === 0 && !etaHint) return null;
                return { orderNumber: id, shippingAddress: addr, carrier, trackingNo, variant, imageUrl, pickupCode, pickupStation, etaHint, events };
              };
              const parseTextLinesDetail = (id, html, isTaobao) => {
                if (!html) return null;
                let addr = '';
                let carrier = '';
                let trackingNo = '';
                let pickupCode = '';
                let pickupStation = '';
                try {
                  const jsonCandidate = extractJsonAfter(html, /(?:window\.__INITIAL_DATA__|window\.data|var\s+data)\s*=\s*/);
                  if (jsonCandidate) addr = extractAddressFromObj(jsonCandidate);
                  const doc = new DOMParser().parseFromString(html, 'text/html');
                  const rawLines = (doc.body?.innerText || doc.body?.textContent || '')
                    .replace(/\u00a0/g, ' ').replace(/\r/g, '').split('\n')
                    .map((l) => l.replace(/\s+/g, ' ').trim()).filter(Boolean).join('\n').slice(0, 5000);
                  if (!addr) {
                    const mAddr = isTaobao
                      ? rawLines.match(/(?:收货地址|收货信息)\s*[:：]\s*([^\n]{6,110})/)
                      : rawLines.match(/(?:收货地址|地址)\s*[:：]\s*([^\n]{6,100})/);
                    const mRecv = rawLines.match(/(?:收货人)\s*[:：]\s*([^\n]{2,40})/);
                    const rawAddr = clean(mAddr?.[1], 90);
                    const rawRecv = clean(mRecv?.[1], 30);
                    addr = clean(rawRecv && rawAddr && !rawAddr.includes(rawRecv) ? rawAddr + '（' + rawRecv + '）' : (rawAddr || rawRecv), 120);
                  }
                  const mTrack = rawLines.match(/(?:运单号码|运单号|货运单号|物流单号|快递单号)\s*[:：]?\s*([A-Za-z0-9-]{8,})/);
                  if (mTrack) trackingNo = clean(mTrack[1], 60);
                  const mCarr = rawLines.match(/(?:承运人|快递公司|物流公司)\s*[:：]\s*([^\s\n]{2,20})/);
                  if (mCarr) carrier = clean(mCarr[1], 40);
                  const mCode = rawLines.match(/(?:取件码|提货码|取货码)\s*[:：为是]?\s*([A-Za-z0-9-]{4,14})/);
                  if (mCode) pickupCode = clean(mCode[1], 30);
                  const mStation = rawLines.match(/(?:暂存至|存入|已到达)\s*([^\n，。,]{4,40}(?:驿站|快递柜|丰巢|菜鸟|兔喜|自提点))/);
                  if (mStation) pickupStation = clean(mStation[1], 80);
                } catch (_) {}
                if (!addr && !trackingNo && !carrier && !pickupCode && !pickupStation) return null;
                return { orderNumber: id, shippingAddress: addr, carrier, trackingNo, variant: '', imageUrl: '', pickupCode, pickupStation };
              };
              const fetchOne = async (id) => {
                if (window.__shoppingHubCapturedDetails instanceof Map && window.__shoppingHubCapturedDetails.has(id)) {
                  const cached = window.__shoppingHubCapturedDetails.get(id);
                  if (cached && cached.shippingAddress) return cached;
                }
                if (mode === 'PDD') {
                  const html = await fetchTextWithTimeout('/order.html?order_sn=' + encodeURIComponent(id));
                  let merged = parsePddDetail(id, html);
                  if (!merged || !merged.shippingAddress || !merged.trackingNo) {
                    const pddTokenMatch = (document.cookie || '').match(/(?:^|;\s*)PDDAccessToken=([^;]+)/i);
                    const pddHeaders = pddTokenMatch ? { AccessToken: decodeURIComponent(pddTokenMatch[1]) } : undefined;
                    const apiJson = await fetchTextWithTimeout('/proxy/api/api/aristotle/order_detail?order_sn=' + encodeURIComponent(id), pddHeaders);
                    const fromApi = parsePddDetail(id, apiJson);
                    if (fromApi) merged = merged ? { ...fromApi, ...merged, shippingAddress: merged.shippingAddress || fromApi.shippingAddress, trackingNo: merged.trackingNo || fromApi.trackingNo, carrier: merged.carrier || fromApi.carrier, events: (merged.events?.length ? merged.events : fromApi.events) } : fromApi;
                    if (!merged || !merged.shippingAddress) {
                      const apiJsonV2 = await fetchTextWithTimeout('/proxy/api/api/aristotle/order_detail_v2?order_sn=' + encodeURIComponent(id), pddHeaders);
                      const fromApiV2 = parsePddDetail(id, apiJsonV2);
                      if (fromApiV2) merged = merged ? { ...fromApiV2, ...merged, shippingAddress: merged.shippingAddress || fromApiV2.shippingAddress, trackingNo: merged.trackingNo || fromApiV2.trackingNo, carrier: merged.carrier || fromApiV2.carrier, events: (merged.events?.length ? merged.events : fromApiV2.events) } : fromApiV2;
                    }
                  }
                  if (!merged || !merged.trackingNo || !(merged.events && merged.events.length > 0)) {
                    const expressHtml = await fetchTextWithTimeout('/goods_express.html?order_sn=' + encodeURIComponent(id));
                    const fromExpress = parsePddDetail(id, expressHtml);
                    if (fromExpress) {
                      merged = merged ? {
                        ...merged,
                        shippingAddress: merged.shippingAddress || fromExpress.shippingAddress,
                        carrier: merged.carrier || fromExpress.carrier,
                        trackingNo: merged.trackingNo || fromExpress.trackingNo,
                        etaHint: merged.etaHint || fromExpress.etaHint,
                        events: (fromExpress.events && fromExpress.events.length > 0) ? fromExpress.events : (merged.events || []),
                      } : fromExpress;
                    }
                  }
                  return merged;
                }
                if (mode === 'JD') {
                  const html = await fetchTextWithTimeout('https://details.jd.com/normal/item.action?orderid=' + encodeURIComponent(id));
                  return parseTextLinesDetail(id, html, false);
                }
                if (mode === 'TAOBAO' || mode === 'TMALL') {
                  const html = await fetchTextWithTimeout('/trade/detail/trade_item_detail.htm?biz_order_id=' + encodeURIComponent(id));
                  return parseTextLinesDetail(id, html, true);
                }
                return null;
              };
              (async () => {
                for (let i = 0; i < ids.length; i += 3) {
                  const slice = ids.slice(i, i + 3);
                  const results = await Promise.all(slice.map((id) => fetchOne(id)));
                  for (const item of results) {
                    if (item) state.patches.push(item);
                  }
                }
                state.done = true;
              })().catch(() => { state.done = true; });
              return true;
            })()
        """.trimIndent()
    }

    const val POLL_DETAIL_ENRICH_SCRIPT: String = """
        (() => JSON.stringify(window.__shoppingHubDetailEnrich || { done: true, patches: [] }))()
    """

    fun detailUrlFor(platform: ShoppingPlatform, orderId: String): String? {
        val encoded = android.net.Uri.encode(orderId)
        return when (platform) {
            ShoppingPlatform.PDD -> "https://yangkeduo.com/order.html?order_sn=$encoded"
            ShoppingPlatform.JD -> "https://details.jd.com/normal/item.action?orderid=$encoded"
            ShoppingPlatform.TAOBAO ->
                "https://buyertrade.taobao.com/trade/detail/trade_item_detail.htm?bizOrderId=$encoded"
            ShoppingPlatform.TMALL ->
                "https://trade.tmall.com/detail/orderDetail.htm?bizOrderId=$encoded"
            ShoppingPlatform.DOUYIN, ShoppingPlatform.OTHER -> null
        }
    }

    /** 各平台原生“查看物流”页 URL，包含快递单号、实时物流轨迹、预计送达与明文收货地址 */
    fun logisticsUrlFor(platform: ShoppingPlatform, orderId: String): String? {
        val encoded = android.net.Uri.encode(orderId)
        return when (platform) {
            ShoppingPlatform.PDD -> "https://yangkeduo.com/goods_express.html?order_sn=$encoded"
            ShoppingPlatform.TAOBAO, ShoppingPlatform.TMALL ->
                "https://wuliu.taobao.com/user/order_detail_new.htm?trade_id=$encoded"
            ShoppingPlatform.JD -> "https://details.jd.com/normal/item.action?orderid=$encoded"
            ShoppingPlatform.DOUYIN, ShoppingPlatform.OTHER -> null
        }
    }

    /**
     * 在无头 WebView 已导航并渲染订单详情页后执行，绕过跨域 CORS 与纯客户端渲染空壳问题，
     * 综合读取网络拦截详情、页面全局状态与渲染后 DOM 文本提取收货地址、运单号、主图与取件信息。
     */
    val EXTRACT_ACTIVE_DETAIL_PAGE_SCRIPT: String = """
        (() => {
          const clean = (v, limit = 120) => String(v == null ? '' : v).replace(/\u00a0/g, ' ').replace(/\s+/g, ' ').trim().slice(0, limit);
          const normImg = (raw) => {
            const u = String(raw || '').trim();
            if (!u || u.startsWith('data:') || /^(?:done|null|undefined)$/i.test(u)) return '';
            const isJdProductImg = /360buyimg\.com.*\/jfs\//i.test(u) || /(?:^|\/)jfs\//i.test(u);
            if (!isJdProductImg && /blank\.gif|spacer\.gif|placeholder|loading\.gif|\/icon[-_.]|avatar|logo/i.test(u)) return '';
            let full = '';
            if (u.startsWith('//')) full = 'https:' + u;
            else if (u.startsWith('http://')) full = 'https://' + u.slice(7);
            else if (u.startsWith('https://')) full = u;
            else if (/^(?:\/)?(?:(?:[Nn]\d+|pop|mobilecms)\/)?(?:s\d+x\d+_)?jfs\//i.test(u)) {
              const p = u.replace(/^\//, '');
              full = /^(?:[Nn]\d+|pop|mobilecms)\//i.test(p) ? ('https://img10.360buyimg.com/' + p) : ('https://img10.360buyimg.com/n1/' + p);
            }
            else return '';
            return full
              .replace(/\.(jpe?g|png|webp)(?:![^/?#]*)?\.avif(?=$|[?#])/i, '.$1')
              .replace(/\.avif(?=$|[?#])/i, '')
              .replace(/\.(jpe?g|png|webp)(?:![^/?#]*)?\.dpg(?:\.webp)?(?=$|[?#])/i, '.$1')
              .replace(/\.dpg(?:\.webp)?(?=$|[?#])/i, '')
              .replace(/!cc_\d+x\d+(?:[^/?#]*)?(?=$|[?#])/i, '')
              .replace(/!q\d+(?:\.dpg)?(?:\.webp)?(?=$|[?#])/i, '');
          };
          const isValidAddr = (raw) => {
            const s = clean(raw, 120);
            if (s.length < 6) return false;
            if (/退货地址|寄件地址|商家地址|售后地址|卖家地址|发票抬头|营业执照|运费险|隐私保护/.test(s)) return false;
            const tokens = ['省', '市', '区', '县', '镇', '乡', '村', '路', '街', '道', '巷', '弄', '号', '栋', '楼', '单元', '室', '园', '苑', '小区', '广场', '大厦', '座', '层'];
            const hits = tokens.filter((t) => s.includes(t)).length;
            if (hits >= 2) return true;
            const hasAdmin = /[省市区县]/.test(s) || /^(?:北京|上海|天津|重庆)/.test(s);
            const hasNumOrMask = /1\d{2}\*{2,4}\d{3,4}|\d|\*/.test(s);
            if (hasAdmin && (hasNumOrMask || s.length >= 8)) return true;
            return s.includes('*') && hits >= 1 && s.length >= 7;
          };
          let addr = '';
          let carrier = '';
          let trackingNo = '';
          let variant = '';
          let imageUrl = '';
          let pickupCode = '';
          let pickupStation = '';
          let title = '';
          let etaHint = '';
          let events = [];

          const urlIdMatch = location.href.match(/(?:order_sn|orderSn|bizOrderId|biz_order_id|orderid|orderId|dealId)=([A-Za-z0-9-]{6,})/i);
          const urlOrderId = urlIdMatch ? urlIdMatch[1] : '';
          const applyCaptured = (d) => {
            if (!d) return;
            if (!addr && isValidAddr(d.shippingAddress)) addr = clean(d.shippingAddress, 120);
            carrier = carrier || clean(d.carrier, 40);
            trackingNo = trackingNo || clean(d.trackingNo, 80);
            variant = variant || clean(d.variant, 60);
            imageUrl = imageUrl || normImg(d.imageUrl);
            pickupCode = pickupCode || clean(d.pickupCode, 30);
            pickupStation = pickupStation || clean(d.pickupStation, 80);
            title = title || clean(d.title, 100);
            etaHint = etaHint || clean(d.etaHint, 40);
            if ((!events || events.length === 0) && Array.isArray(d.events) && d.events.length > 0) {
              events = d.events.slice(0, 15);
            }
          };

          try {
            if (window.__shoppingHubCapturedDetails instanceof Map) {
              if (urlOrderId && window.__shoppingHubCapturedDetails.has(urlOrderId)) {
                applyCaptured(window.__shoppingHubCapturedDetails.get(urlOrderId));
              }
              for (const d of window.__shoppingHubCapturedDetails.values()) {
                applyCaptured(d);
              }
            }
          } catch (_) {}

          const extractAddrFromObj = (root) => {
            if (!root || typeof root !== 'object') return '';
            const queue = [root];
            const seen = new Set();
            let steps = 0;
            while (queue.length > 0 && steps < 1500) {
              steps++;
              const cur = queue.shift();
              if (!cur || typeof cur !== 'object' || seen.has(cur)) continue;
              seen.add(cur);
              const a = cur.addressInfo ?? cur.address_info ?? cur.receiveAddress ?? cur.receive_address ??
                cur.shippingInfo ?? cur.shipping_info ?? cur.orderAddress ?? cur.order_address ??
                cur.receiveAddressInfo ?? cur.receive_address_info ?? cur.userAddress ?? cur.user_address ??
                cur.buyerAddress ?? cur.buyer_address ?? cur.shippingAddressInfo ?? cur.shipping_address_info ??
                cur.orderAddressInfo ?? cur.order_address_info ?? cur.addressInfoVo ?? cur.address_info_vo ??
                cur.addressModel ?? cur.address_model ?? cur.receiverAddress ?? cur.receiver_address ??
                cur.consigneeInfo ?? cur.deliveryInfo ?? cur.receiverInfo ?? cur.receiver_info ?? cur.post_addr ?? cur;
              if (a && typeof a === 'object') {
                const directStr = typeof a.addressDisplay === 'string' ? a.addressDisplay
                  : (typeof a.address_display === 'string' ? a.address_display
                  : (typeof a.displayAddress === 'string' ? a.displayAddress
                  : (typeof a.display_address === 'string' ? a.display_address
                  : (typeof a.maskedAddress === 'string' ? a.maskedAddress
                  : (typeof a.masked_address === 'string' ? a.masked_address
                  : (typeof a.address === 'string' ? a.address
                  : (typeof a.fullAddress === 'string' ? a.fullAddress
                  : (typeof a.addressContent === 'string' ? a.addressContent : ''))))))));
                const regionParts = [
                  a.provinceName ?? a.province_name ?? a.province?.name ?? (typeof a.province === 'string' ? a.province : ''),
                  a.cityName ?? a.city_name ?? a.city?.name ?? (typeof a.city === 'string' ? a.city : ''),
                  a.districtName ?? a.district_name ?? a.county ?? a.area ?? a.town?.name ?? (typeof a.district === 'string' ? a.district : ''),
                  a.streetName ?? a.street_name ?? a.townName ?? a.town_name ?? (typeof a.town === 'string' ? a.town : ''),
                  a.addressDisplay ?? a.address_display ?? a.displayAddress ?? a.display_address ??
                    a.maskedAddress ?? a.masked_address ?? a.addressDesc ?? a.address_desc ??
                    a.shippingAddress ?? a.shipping_address ?? a.addressDetail ?? a.address_detail ??
                    a.addressContent ?? a.address_content ?? a.addressText ?? a.address_text ??
                    a.receiveAddress ?? a.receive_address ??
                    a.detailAddress ?? a.detail_address ?? a.fullAddress ?? a.full_address ?? a.detail ??
                    (typeof a.address === 'string' ? a.address : ''),
                ].filter(Boolean).join('');
                const region = directStr.length >= regionParts.length ? directStr : regionParts;
                const recv = [
                  (a !== cur ? (a.receiveName ?? a.receive_name ?? a.receiverName ?? a.receiver_name ?? a.fullName ?? a.fullname ?? a.name) : (a.receiveName ?? a.receive_name ?? a.receiverName ?? a.receiver_name)),
                  a.mobile ?? a.phone ?? a.tel ?? a.receiveMobile ?? a.receive_mobile,
                ].filter(Boolean).join(' ');
                if (isValidAddr(region)) {
                  return clean(recv && !region.includes(recv) ? region + '（' + recv + '）' : region, 120);
                }
              }
              for (const v of Object.values(cur)) {
                if (v && typeof v === 'object') queue.push(v);
              }
            }
            return '';
          };

          const parseScriptJson = (rawScript) => {
            if (!rawScript || rawScript.length < 30) return null;
            const mParse = rawScript.match(/(?:window\.__INITIAL_DATA__|window\.data|var\s+data)\s*=\s*JSON\.parse\s*\(\s*(['"])/);
            if (mParse && mParse.index != null) {
              const quote = mParse[1];
              let i = mParse.index + mParse[0].length;
              let buf = '';
              let esc = false;
              for (; i < rawScript.length && buf.length < 400000; i++) {
                const ch = rawScript[i];
                if (esc) { buf += '\\' + ch; esc = false; continue; }
                if (ch === '\\') { esc = true; continue; }
                if (ch === quote) {
                  try {
                    const unescaped = JSON.parse('"' + buf.replace(/"/g, '\\"').replace(/\\'/g, "'") + '"');
                    return JSON.parse(unescaped);
                  } catch (_) {
                    try { return JSON.parse(buf); } catch (__) { return null; }
                  }
                }
                buf += ch;
              }
            }
            const mObj = rawScript.match(/(?:window\.rawData|window\.__INITIAL_DATA__|window\.__INITIAL_STATE__|window\.data|var\s+data)\s*=\s*\{/);
            if (mObj && mObj.index != null) {
              const idx = rawScript.indexOf('{', mObj.index);
              let depth = 0, inStr = false, escape = false;
              for (let i = idx; i < rawScript.length && i - idx < 400000; i++) {
                const ch = rawScript[i];
                if (escape) { escape = false; continue; }
                if (ch === '\\' && inStr) { escape = true; continue; }
                if (ch === '"') { inStr = !inStr; continue; }
                if (inStr) continue;
                if (ch === '{') depth++;
                else if (ch === '}') {
                  depth--;
                  if (depth === 0) {
                    try { return JSON.parse(rawScript.slice(idx, i + 1)); } catch (_) { return null; }
                  }
                }
              }
            }
            return null;
          };

          try {
            const roots = [
              window.rawData?.data,
              window.rawData?.store,
              window.rawData?.orderDetail,
              window.rawData?.initData,
              window.rawData,
              window.__INITIAL_DATA__,
              window.__INITIAL_STATE__,
              window.data,
              window.__ORDER_DETAIL__,
            ];
            for (const sc of Array.from(document.scripts || [])) {
              const txt = sc.textContent || '';
              if (/addressInfo|deliveryInfo|consignee|receiveAddress|mainOrders|orderInfo|address_display|masked_address/i.test(txt)) {
                const parsed = parseScriptJson(txt);
                if (parsed) roots.push(parsed);
              }
            }
            for (const r of roots) {
              if (!r || typeof r !== 'object') continue;
              if (!addr) addr = extractAddrFromObj(r);
              const info = r.orderInfo || r.data?.orderInfo || r.data || r;
              if (!carrier) carrier = clean(info?.shippingName || info?.shipping_name || info?.logisticsCompany || info?.expressCompany, 40);
              if (!trackingNo) trackingNo = clean(info?.trackingNumber || info?.tracking_number || info?.shippingId || info?.shipping_id || info?.waybillCode, 60);
              if (!pickupCode) pickupCode = clean(info?.pickupCode || info?.pickup_code || info?.pickUpCode, 30);
              if (!pickupStation) pickupStation = clean(info?.stationName || info?.station_name || info?.pickupAddress || info?.pickup_address, 80);
              const g = Array.isArray(info?.orderGoods) ? info.orderGoods[0]
                : (Array.isArray(info?.order_goods) ? info.order_goods[0]
                : (Array.isArray(info?.productList) ? info.productList[0]
                : (Array.isArray(info?.wareInfoList) ? info.wareInfoList[0] : null)));
              if (g) {
                if (!variant) variant = clean(g.spec || g.skuSpec || g.sku_spec, 60);
                if (!imageUrl) imageUrl = normImg(g.thumbUrl || g.thumb_url || g.hdThumbUrl || g.hd_thumb_url || g.img || g.imageurl || g.imgUrl || g.imgPath || g.imagePath || g.wareImg || g.skuImg || g.picUrl);
                if (!title) title = clean(g.goodsName || g.goods_name || g.name || g.wname || g.title, 100);
              }
            }
          } catch (_) {}

          const lines = (document.body?.innerText || '').replace(/\u00a0/g, ' ').replace(/\r/g, '')
            .split('\n').map((l) => l.replace(/\s+/g, ' ').trim()).filter(Boolean);
          const joined = lines.join('\n');

          if (!addr) {
            const addrDomNodes = Array.from(document.querySelectorAll('[class*="address"], [class*="receiver"], [class*="consignee"], [class*="shipping"]'));
            for (const el of addrDomNodes) {
              const t = clean(el.innerText || el.textContent, 140)
                .replace(/(?:修改地址|修改|复制|隐私保护中|号码保护中|已开启隐私保护)\s*/g, '')
                .trim();
              if (t && isValidAddr(t) && !/退货|寄件|商家|售后|发票/.test(t)) {
                addr = clean(t, 120);
                break;
              }
            }
          }
          if (!addr) {
            // 手机号锚点卡片提取：绕过拼多多等平台混淆 CSS 类名
            const phoneAnchorRegex = /1\d{2}\*{2,4}\d{3,4}|1[3-9]\d{9}/;
            const leafCandidates = Array.from(document.querySelectorAll('div, span, p, section')).filter((el) => {
              const t = (el.innerText || '').trim();
              return t.length >= 11 && t.length <= 45 && phoneAnchorRegex.test(t) && el.children.length <= 2;
            });
            for (const leaf of leafCandidates) {
              let container = leaf;
              for (let depth = 0; depth < 3 && container.parentElement; depth++) {
                const parent = container.parentElement;
                const pText = (parent.innerText || '').trim();
                if (pText.length > 220) break;
                container = parent;
                const cardLines = pText.split('\n').map((x) => clean(x, 120)).filter((x) => {
                  return x && !/^(?:修改地址|修改|复制|收货信息|收货地址|隐私保护中|号码保护中|已开启隐私保护)$/.test(x);
                });
                const cardJoined = clean(cardLines.join(' '), 120);
                if (cardLines.length >= 1 && isValidAddr(cardJoined) && !/退货|寄件|商家|售后|客服|订单号/.test(cardJoined)) {
                  addr = cardJoined;
                  break;
                }
              }
              if (addr) break;
            }
          }
          if (!addr) {
            const addrMatch = joined.match(/(?:收货地址|收货信息|配送地址|寄送至|地址)\s*[:：]\s*([^\n]{6,110})/);
            const recvMatch = joined.match(/(?:收货人)\s*[:：]\s*([^\n]{2,40})/);
            const phoneMatch = joined.match(/(?:手机号码|联系电话|电话)\s*[:：]\s*(1\d{2}\*{2,4}\d{3,4}|1[3-9]\d{9})/);
            if (addrMatch && isValidAddr(addrMatch[1])) {
              const rawAddr = clean(addrMatch[1], 95);
              const rawRecv = clean([recvMatch?.[1], phoneMatch?.[1]].filter(Boolean).join(' '), 35);
              addr = clean(rawRecv && !rawAddr.includes(rawRecv) ? rawAddr + '（' + rawRecv + '）' : rawAddr, 120);
            } else {
              for (let i = 0; i < lines.length; i++) {
                const l = lines[i].replace(/(?:修改地址|修改|复制)\s*$/, '').trim();
                if (/^(?:收货地址|收货信息|收货人信息|配送地址|寄送至|地址)[:：]?$/.test(l) && i + 1 < lines.length) {
                  const next1 = lines[i + 1];
                  const next2 = i + 2 < lines.length ? lines[i + 2] : '';
                  const combined12 = clean(next1 + ' ' + next2, 120);
                  if (isValidAddr(next1)) {
                    addr = clean(next1, 120);
                    break;
                  } else if (isValidAddr(next2)) {
                    addr = clean(next2 + '（' + next1 + '）', 120);
                    break;
                  } else if (isValidAddr(combined12)) {
                    addr = combined12;
                    break;
                  }
                }
                const maskedLine = l.match(/^([^\n]{1,22})\s+(1\d{2}\*{2,4}\d{3,4}|1[3-9]\d{9})$/);
                if (maskedLine) {
                  const prev = i > 0 ? lines[i - 1] : '';
                  const next1 = i + 1 < lines.length ? lines[i + 1] : '';
                  const next2 = i + 2 < lines.length ? lines[i + 2] : '';
                  const nextCombined = clean(next1 + (next2 && !/订单号|商品|店铺|联系|申请/.test(next2) ? ' ' + next2 : ''), 100);
                  if (isValidAddr(nextCombined)) {
                    addr = clean(nextCombined + '（' + l + '）', 120);
                    break;
                  } else if (isValidAddr(next1)) {
                    addr = clean(next1 + '（' + l + '）', 120);
                    break;
                  } else if (isValidAddr(prev)) {
                    addr = clean(prev + '（' + l + '）', 120);
                    break;
                  }
                }
                const inlinePhoneMatch = l.match(/(1\d{2}\*{2,4}\d{3,4}|1[3-9]\d{9})/);
                if (inlinePhoneMatch) {
                  const idx = l.indexOf(inlinePhoneMatch[1]);
                  const recvPart = clean(l.slice(0, idx + inlinePhoneMatch[1].length), 40);
                  const tailPart = clean(l.slice(idx + inlinePhoneMatch[1].length), 60);
                  const nextLine = i + 1 < lines.length ? lines[i + 1] : '';
                  const nextLine2 = i + 2 < lines.length ? lines[i + 2] : '';
                  const combinedTail = clean((tailPart ? tailPart + ' ' : '') + nextLine + (nextLine2 && !/订单号|商品|店铺|联系/.test(nextLine2) ? ' ' + nextLine2 : ''), 100);
                  if (isValidAddr(combinedTail) && !/退货|寄件|商家|售后/.test(combinedTail)) {
                    addr = clean(combinedTail + (recvPart ? '（' + recvPart + '）' : ''), 120);
                    break;
                  }
                }
                if (l.length >= 8 && l.length <= 105 && isValidAddr(l) &&
                    !/订单号|商品|店铺|客服|退款|优惠|发票|退货|寄件/.test(l)) {
                  addr = clean(l, 120);
                  break;
                }
              }
            }
          }
          if (!trackingNo) {
            const mTrack = joined.match(/(?:运单号码|运单号|货运单号|物流单号|快递单号)\s*[:：]?\s*([A-Za-z0-9-]{8,})/);
            if (mTrack) trackingNo = clean(mTrack[1], 60);
          }
          if (!trackingNo) {
            const mCarrierTrack = joined.match(/(顺丰(?:速运)?|中通(?:快递)?|圆通(?:速递)?|申通(?:快递)?|韵达(?:快递)?|极兔(?:速递)?|百世(?:快递)?|德邦(?:快递|物流)?|京东(?:物流|快递)?|中国邮政|邮政(?:快递)?|EMS|菜鸟(?:速递|裹裹)?)\s*[:：]\s*([A-Za-z0-9-]{8,24})/);
            if (mCarrierTrack) {
              if (!carrier) carrier = clean(mCarrierTrack[1], 40);
              trackingNo = clean(mCarrierTrack[2], 60);
            }
          }
          if (!carrier) {
            const mCarr = joined.match(/(?:承运人|快递公司|物流公司)\s*[:：]\s*([^\s\n]{2,20})/);
            if (mCarr) carrier = clean(mCarr[1], 40);
          }
          if (!etaHint) {
            const mEta = joined.match(/(?:承诺|预计)[^\n，。]{2,18}(?:送达|到达|内到[^\s>›]{0,8})/);
            if (mEta) etaHint = clean(mEta[0], 40);
          }
          if (!events || events.length === 0) {
            const seenEvents = new Set();
            const extractedEvents = [];
            const timeRegex = /((?:20\d{2}[-/])?\d{1,2}[-/]\d{1,2}\s+\d{1,2}:\d{2}(?::\d{2})?|(?:今天|昨天)\s+\d{1,2}:\d{2}(?::\d{2})?)/;
            const traceHint = /(?:快件|包裹|快递|邮件).*(?:发往|到达|离开|揽收|签收|派送|投递|暂存|存入|发出|转运)|(?:已签收|派送中|正在派送|已揽收|已发出)/;
            for (let i = 0; i < lines.length; i++) {
              const line = lines[i];
              if (line.length < 6 || line.length > 180) continue;
              if (/若送达延迟赔付|承诺达保障中|超时赔付|7天价保|坏了包赔|物流服务/.test(line)) continue;
              if (!traceHint.test(line) && !(line.startsWith('【') && line.includes('】') && line.length >= 8)) continue;
              const desc = clean(line.replace(/^(?:运输中|派送中)\s+/, ''), 160);
              if (desc.length < 6 || seenEvents.has(desc)) continue;
              seenEvents.add(desc);
              const tMatch = line.match(timeRegex) || (lines[i + 1] || '').match(timeRegex) || (lines[i - 1] || '').match(timeRegex);
              extractedEvents.push({ time: tMatch ? tMatch[1] : '', context: desc });
              if (extractedEvents.length >= 15) break;
            }
            events = extractedEvents;
          }
          if (!pickupCode) {
            const mCode = joined.match(/(?:取件码|提货码|取货码|取件密码)\s*[:：为是]?\s*([A-Za-z0-9-]{4,14})/);
            if (mCode) pickupCode = clean(mCode[1], 30);
          }
          if (!pickupStation) {
            const mStation = joined.match(/(?:暂存至|存入|已放入|已到达|自提点|代收点)\s*[:：]?\s*([^\n，。,]{4,45}(?:驿站|快递柜|丰巢|菜鸟|兔喜|自提点|超市))/);
            if (mStation) pickupStation = clean(mStation[1], 80);
          }
          if (!imageUrl) {
            const imgs = Array.from(document.querySelectorAll('img'));
            const candidateImgs = [];
            for (const img of imgs) {
              const rect = img.getBoundingClientRect();
              if (rect.width > 0 && rect.height > 0 && (rect.width < 28 || rect.height < 28)) continue;
              const attrs = [
                img.getAttribute('data-lazy-img'),
                img.getAttribute('data-src'),
                img.getAttribute('data-original'),
                img.getAttribute('data-lazy'),
                img.getAttribute('data-img'),
                img.getAttribute('data-url'),
                img.currentSrc,
                img.getAttribute('src'),
              ];
              for (const rawAttr of attrs) {
                const candidate = normImg(rawAttr);
                if (candidate) { candidateImgs.push(candidate); break; }
              }
            }
            imageUrl = candidateImgs.find((u) => /(?:360buyimg\.com.*\/jfs\/|alicdn\.com|pddpic\.com)/i.test(u)) || candidateImgs[0] || '';
          }

          const ready = Boolean(addr || trackingNo || pickupCode || (events && events.length > 0) || lines.length >= 6);
          return JSON.stringify({
            ready,
            title,
            shippingAddress: addr,
            carrier,
            trackingNo,
            variant,
            imageUrl,
            pickupCode,
            pickupStation,
            etaHint,
            events,
          });
        })()
    """.trimIndent()
}
