package com.example.shoppinghub.data.tracking

import org.json.JSONObject

data class ExpressLookupChannel(
    val id: String,
    val name: String,
    val shortLabel: String,
    val url: String,
    val hint: String,
)

/**
 * 各大快递运输公司官方查件入口与手机号自动预填、包裹运单提取脚本。
 */
object ExpressPhoneLookup {
    val channels: List<ExpressLookupChannel> = listOf(
        ExpressLookupChannel(
            id = "cainiao",
            name = "菜鸟裹裹",
            shortLabel = "全网包裹聚合",
            url = "https://www.guoguo-app.com/",
            hint = "可查淘宝/天猫/多快递公司手机号名下在途与待取件包裹",
        ),
        ExpressLookupChannel(
            id = "kuaidi100",
            name = "快递100",
            shortLabel = "全网单号/我的快递",
            url = "https://m.kuaidi100.com/",
            hint = "登录手机号后可同步查询中通/圆通/申通/韵达等名下快件",
        ),
        ExpressLookupChannel(
            id = "sf",
            name = "顺丰速运",
            shortLabel = "顺丰官网查件",
            url = "https://www.sf-express.com/chn/sc/dynamic_function/waybill/",
            hint = "支持手机号验证查看名下顺丰在途快件",
        ),
        ExpressLookupChannel(
            id = "jd",
            name = "京东物流",
            shortLabel = "京东快递查件",
            url = "https://www.jdl.com/",
            hint = "手机号登录后可查询名下京东物流快件",
        ),
        ExpressLookupChannel(
            id = "zto",
            name = "中通快递",
            shortLabel = "中通官网查件",
            url = "https://www.zto.com/express/expressCheck.html",
            hint = "支持手机号验证或单号查询中通快件",
        ),
        ExpressLookupChannel(
            id = "yto",
            name = "圆通速递",
            shortLabel = "圆通官网查件",
            url = "https://www.yto.net.cn/gw/service/order.html",
            hint = "支持圆通运单与手机号实时查询",
        ),
        ExpressLookupChannel(
            id = "sto",
            name = "申通快递",
            shortLabel = "申通官网查件",
            url = "https://www.sto.cn/pc/service/waybill",
            hint = "支持申通官网在线查件",
        ),
        ExpressLookupChannel(
            id = "yd",
            name = "韵达快递",
            shortLabel = "韵达官网查件",
            url = "https://www.yundaex.com/cn/index.php",
            hint = "支持韵达快递单号与收寄件查询",
        ),
        ExpressLookupChannel(
            id = "jt",
            name = "极兔速递",
            shortLabel = "极兔官网查件",
            url = "https://www.jtexpress.cn/trajectoryQuery",
            hint = "支持极兔速递实时轨迹查询",
        ),
        ExpressLookupChannel(
            id = "ems",
            name = "中国邮政 EMS",
            shortLabel = "邮政官方查件",
            url = "https://www.ems.com.cn/",
            hint = "支持中国邮政与 EMS 邮件实时轨迹查询",
        ),
    )

    fun maskPhone(phone: String): String {
        val digits = phone.filter(Char::isDigit)
        return if (digits.length == 11) {
            "${digits.take(3)}****${digits.takeLast(4)}"
        } else {
            digits
        }
    }

    /** 在官方查件页自动填入用户绑定的收件手机号，减少重复输入 */
    fun buildPhoneAutofillScript(phone: String): String {
        val cleanPhone = phone.filter(Char::isDigit).take(11)
        if (cleanPhone.isEmpty()) return "false"
        val quoted = JSONObject.quote(cleanPhone)
        return """
            (() => {
              const target = $quoted;
              if (!target) return false;
              const inputs = Array.from(document.querySelectorAll('input[type="tel"], input[type="text"], input[type="number"], input:not([type])'));
              let filled = false;
              const setter = Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'value')?.set;
              for (const el of inputs) {
                if (el.disabled || el.readOnly) continue;
                const style = getComputedStyle(el);
                if (style.display === 'none' || style.visibility === 'hidden') continue;
                const meta = [
                  el.getAttribute('placeholder'),
                  el.getAttribute('name'),
                  el.getAttribute('id'),
                  el.getAttribute('aria-label'),
                  el.className,
                ].filter(Boolean).join(' ');
                if (/手机|电话|phone|mobile|tel|账号/i.test(meta) && !/单号|验证码|code|pwd|password/i.test(meta)) {
                  if (!el.value) {
                    if (setter) setter.call(el, target); else el.value = target;
                    el.dispatchEvent(new Event('input', { bubbles: true }));
                    el.dispatchEvent(new Event('change', { bubbles: true }));
                    filled = true;
                  }
                }
              }
              return filled;
            })()
        """.trimIndent()
    }

    /** 从快递公司查件页面提取可见快件运单号、状态与取件码 */
    fun buildParcelExtractScript(carrierName: String, excludePhone: String = ""): String {
        val quotedCarrier = JSONObject.quote(carrierName)
        val quotedPhone = JSONObject.quote(excludePhone.filter(Char::isDigit).take(11))
        return """
            (() => {
              const carrierHint = $quotedCarrier;
              const excludePhone = $quotedPhone;
              const clean = (v) => String(v || '').replace(/\u00a0/g, ' ').replace(/\s+/g, ' ').trim();
              const text = clean(document.body?.innerText || '').slice(0, 12000);
              const results = [];
              const seen = new Set();
              const trackingRegex = /\b(SF\d{10,15}|JD[A-Z0-9]{10,16}|JT\d{10,16}|YT\d{10,16}|ZTO?\d{10,16}|STO?\d{10,16}|DPK\d{10,16}|(?:73|75|77|78|43|46|31|97|98)\d{10,14})\b/gi;
              const labeledRegex = /(?:运单号|快递单号|物流单号|(?<![订交易账退售后手])单号)\s*[:：]?\s*([A-Za-z0-9]{10,20})/g;
              const pushMatch = (no, snippet) => {
                const code = String(no || '').trim().toUpperCase();
                if (!code || code.length < 10 || seen.has(code)) return;
                if (/^1[3-9]\d{9}$/.test(code)) return;
                if (excludePhone && code === excludePhone) return;
                if (/^(?:SF)?12345678\d*$/.test(code) || /00000000/.test(code)) return;
                seen.add(code);
                const codeMatch = snippet.match(/(?:取件码|提货码|取货码)\s*[:：为是]?\s*([A-Za-z0-9-]{4,14})/);
                const stationMatch = snippet.match(/(?:暂存至|存入|已到达|自提点)\s*[:：]?\s*([^\n，。,]{4,36}(?:驿站|快递柜|丰巢|菜鸟|兔喜))/);
                results.push({
                  trackingNo: code,
                  carrier: carrierHint,
                  snippet: clean(snippet).slice(0, 220),
                  pickupCode: codeMatch ? codeMatch[1] : '',
                  pickupStation: stationMatch ? stationMatch[1] : '',
                });
              };
              const blocks = Array.from(document.querySelectorAll('li, tr, [class*="order"], [class*="parcel"], [class*="waybill"], [class*="express"], [class*="card"], [class*="item"]'));
              for (const el of blocks) {
                const bText = clean(el.innerText || '');
                if (bText.length < 10 || bText.length > 500) continue;
                for (const m of bText.matchAll(labeledRegex)) pushMatch(m[1], bText);
                for (const m of bText.matchAll(trackingRegex)) pushMatch(m[1], bText);
                if (results.length >= 20) break;
              }
              if (results.length === 0) {
                for (const m of text.matchAll(labeledRegex)) pushMatch(m[1], text.slice(Math.max(0, (m.index || 0) - 40), (m.index || 0) + 140));
                for (const m of text.matchAll(trackingRegex)) pushMatch(m[1], text.slice(Math.max(0, (m.index || 0) - 40), (m.index || 0) + 140));
              }
              return JSON.stringify({ items: results.slice(0, 20) });
            })()
        """.trimIndent()
    }
}
