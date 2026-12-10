package com.example.shoppinghub.data.tracking

import org.json.JSONObject

data class ExpressLookupChannel(val id: String, val name: String, val shortLabel: String, val url: String, val hint: String)

/** 各大快递运输公司官方查件入口与手机号自动预填、包裹运单提取脚本。 */
object ExpressPhoneLookup {
    val channels: List<ExpressLookupChannel> = listOf(
        ExpressLookupChannel("cainiao", "菜鸟裹裹", "全网包裹聚合", "https://www.guoguo-app.com/", "可查淘宝/天猫/多快递公司手机号名下在途与待取件包裹"),
        ExpressLookupChannel("kuaidi100", "快递100", "全网单号/我的快递", "https://m.kuaidi100.com/", "登录手机号后可同步查询中通/圆通/申通/韵达等名下快件"),
        ExpressLookupChannel("sf", "顺丰速运", "顺丰官网查件", "https://www.sf-express.com/chn/sc/dynamic_function/waybill/", "支持手机号验证查看名下顺丰在途快件"),
        ExpressLookupChannel("jd", "京东物流", "京东快递查件", "https://www.jdl.com/", "手机号登录后可查询名下京东物流快件"),
        ExpressLookupChannel("zto", "中通快递", "中通官网查件", "https://www.zto.com/express/expressCheck.html", "支持手机号验证或单号查询中通快件"),
        ExpressLookupChannel("yto", "圆通速递", "圆通官网查件", "https://www.yto.net.cn/gw/service/order.html", "支持圆通运单与手机号实时查询"),
        ExpressLookupChannel("sto", "申通快递", "申通官网查件", "https://www.sto.cn/pc/service/waybill", "支持申通官网在线查件"),
        ExpressLookupChannel("yd", "韵达快递", "韵达官网查件", "https://www.yundaex.com/cn/index.php", "支持韵达快递单号与收寄件查询"),
        ExpressLookupChannel("jt", "极兔速递", "极兔官网查件", "https://www.jtexpress.cn/trajectoryQuery", "支持极兔速递实时轨迹查询"),
        ExpressLookupChannel("ems", "中国邮政 EMS", "邮政官方查件", "https://www.ems.com.cn/", "支持中国邮政与 EMS 邮件实时轨迹查询"),
    )

    fun maskPhone(phone: String): String = phone.filter(Char::isDigit).let { d -> if (d.length == 11) "${d.take(3)}****${d.takeLast(4)}" else d }

    fun buildPhoneAutofillScript(phone: String): String {
        val clean = phone.filter(Char::isDigit).take(11).ifEmpty { return "false" }
        return """
            (() => {
              const target = ${JSONObject.quote(clean)}; if (!target) return false;
              let filled = false;
              const setter = Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'value')?.set;
              for (const el of document.querySelectorAll('input[type="tel"], input[type="text"], input[type="number"], input:not([type])')) {
                const st = getComputedStyle(el);
                if (el.disabled || el.readOnly || st.display === 'none' || st.visibility === 'hidden' || el.value) continue;
                const meta = [el.getAttribute('placeholder'), el.getAttribute('name'), el.getAttribute('id'), el.getAttribute('aria-label'), el.className].filter(Boolean).join(' ');
                if (/手机|电话|phone|mobile|tel|账号/i.test(meta) && !/单号|验证码|code|pwd|password/i.test(meta)) {
                  if (setter) setter.call(el, target); else el.value = target;
                  el.dispatchEvent(new Event('input', { bubbles: true })); el.dispatchEvent(new Event('change', { bubbles: true })); filled = true;
                }
              }
              return filled;
            })()
        """.trimIndent()
    }

    fun buildParcelExtractScript(carrierName: String, excludePhone: String = ""): String = """
        (() => {
          const carrierHint = ${JSONObject.quote(carrierName)};
          const excludePhone = ${JSONObject.quote(excludePhone.filter(Char::isDigit).take(11))};
          const clean = (v) => String(v || '').replace(/\u00a0/g, ' ').replace(/\s+/g, ' ').trim();
          const text = clean(document.body?.innerText || '').slice(0, 12000);
          const results = [], seen = new Set();
          const trackingRe = /\b(SF\d{10,15}|JD[A-Z0-9]{10,16}|JT\d{10,16}|YT\d{10,16}|ZTO?\d{10,16}|STO?\d{10,16}|DPK\d{10,16}|(?:73|75|77|78|43|46|31|97|98)\d{10,14})\b/gi;
          const labeledRe = /(?:运单号|快递单号|物流单号|(?<![订交易账退售后手])单号)\s*[:：]?\s*([A-Za-z0-9]{10,20})/g;
          const pushMatch = (no, snippet) => {
            const code = String(no || '').trim().toUpperCase();
            if (!code || code.length < 10 || seen.has(code) || /^1[3-9]\d{9}$/.test(code) || (excludePhone && code === excludePhone) || /^(?:SF)?12345678\d*$/.test(code) || /00000000/.test(code)) return;
            seen.add(code);
            const cm = snippet.match(/(?:取件码|提货码|取货码)\s*[:：为是]?\s*([A-Za-z0-9-]{4,14})/);
            const sm = snippet.match(/(?:暂存至|存入|已到达|自提点)\s*[:：]?\s*([^\n，。,]{4,36}(?:驿站|快递柜|丰巢|菜鸟|兔喜))/);
            results.push({ trackingNo: code, carrier: carrierHint, snippet: clean(snippet).slice(0, 220), pickupCode: cm ? cm[1] : '', pickupStation: sm ? sm[1] : '' });
          };
          for (const el of document.querySelectorAll('li, tr, [class*="order"], [class*="parcel"], [class*="waybill"], [class*="express"], [class*="card"], [class*="item"]')) {
            const b = clean(el.innerText || ''); if (b.length < 10 || b.length > 500) continue;
            for (const m of b.matchAll(labeledRe)) pushMatch(m[1], b);
            for (const m of b.matchAll(trackingRe)) pushMatch(m[1], b);
            if (results.length >= 20) break;
          }
          if (!results.length) {
            for (const re of [labeledRe, trackingRe]) for (const m of text.matchAll(re)) pushMatch(m[1], text.slice(Math.max(0, (m.index || 0) - 40), (m.index || 0) + 140));
          }
          return JSON.stringify({ items: results.slice(0, 20) });
        })()
    """.trimIndent()
}
