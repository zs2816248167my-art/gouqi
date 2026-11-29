package com.example.shoppinghub.data.tracking

import android.content.Context

enum class ExpressTrackingProvider(val label: String) {
    NONE("未配置（使用内置网页查件）"),
    KUAIDI100("快递100 实时查询 API"),
    KDNIAO("快递鸟 即时查询 API"),
}

data class ExpressTrackingConfig(
    val provider: ExpressTrackingProvider = ExpressTrackingProvider.NONE,
    val customerId: String = "",
    val apiKey: String = "",
    val phoneLast4: String = "",
    val userPhone: String = "",
    val kdniaoRequestType: String = DEFAULT_KDNIAO_REQUEST_TYPE,
) {
    /** 优先返回显式输入的手机尾号，否则从用户绑定的完整手机号自动提取后 4 位 */
    val effectivePhoneLast4: String
        get() {
            val explicit = phoneLast4.filter(Char::isDigit)
            if (explicit.length >= 4) return explicit.takeLast(4)
            val phoneDigits = userPhone.filter(Char::isDigit)
            return if (phoneDigits.length >= 4) phoneDigits.takeLast(4) else explicit
        }

    fun sanitized(): ExpressTrackingConfig {
        val cleanPhone = userPhone.filter(Char::isDigit).take(11)
        val cleanLast4 = phoneLast4.filter(Char::isDigit).takeLast(4)
        val cleanReqType = if (kdniaoRequestType.trim() == KDNIAO_FREE_REQUEST_TYPE) {
            KDNIAO_FREE_REQUEST_TYPE
        } else {
            DEFAULT_KDNIAO_REQUEST_TYPE
        }
        return copy(
            customerId = customerId.trim(),
            apiKey = apiKey.trim(),
            phoneLast4 = cleanLast4,
            userPhone = cleanPhone,
            kdniaoRequestType = cleanReqType,
        )
    }

    fun isConfigured(): Boolean =
        provider != ExpressTrackingProvider.NONE && customerId.trim().isNotBlank() && apiKey.trim().isNotBlank()

    companion object {
        const val DEFAULT_KDNIAO_REQUEST_TYPE = "8001"
        const val KDNIAO_FREE_REQUEST_TYPE = "1002"
    }
}

object ExpressTrackingConfigStore {
    private const val PREFERENCES = "shopping_hub"
    private const val KEY_PROVIDER = "tracking_provider"
    private const val KEY_CUSTOMER_ID = "tracking_customer_id"
    private const val KEY_API_KEY = "tracking_api_key"
    private const val KEY_PHONE_LAST4 = "tracking_phone_last4"
    private const val KEY_USER_PHONE = "tracking_user_phone"
    private const val KEY_KDNIAO_REQUEST_TYPE = "tracking_kdniao_request_type"

    fun load(context: Context): ExpressTrackingConfig {
        val prefs = preferences(context)
        val provider = prefs.getString(KEY_PROVIDER, null)
            ?.let { runCatching { ExpressTrackingProvider.valueOf(it) }.getOrNull() }
            ?: ExpressTrackingProvider.NONE
        val reqType = prefs.getString(KEY_KDNIAO_REQUEST_TYPE, ExpressTrackingConfig.DEFAULT_KDNIAO_REQUEST_TYPE)
            .orEmpty()
            .ifBlank { ExpressTrackingConfig.DEFAULT_KDNIAO_REQUEST_TYPE }
        return ExpressTrackingConfig(
            provider = provider,
            customerId = prefs.getString(KEY_CUSTOMER_ID, "").orEmpty(),
            apiKey = prefs.getString(KEY_API_KEY, "").orEmpty(),
            phoneLast4 = prefs.getString(KEY_PHONE_LAST4, "").orEmpty(),
            userPhone = prefs.getString(KEY_USER_PHONE, "").orEmpty(),
            kdniaoRequestType = reqType,
        ).sanitized()
    }

    fun save(context: Context, config: ExpressTrackingConfig) {
        val clean = config.sanitized()
        preferences(context).edit()
            .putString(KEY_PROVIDER, clean.provider.name)
            .putString(KEY_CUSTOMER_ID, clean.customerId)
            .putString(KEY_API_KEY, clean.apiKey)
            .putString(KEY_PHONE_LAST4, clean.phoneLast4)
            .putString(KEY_USER_PHONE, clean.userPhone)
            .putString(KEY_KDNIAO_REQUEST_TYPE, clean.kdniaoRequestType)
            .apply()
    }

    fun saveUserPhone(context: Context, rawPhone: String): ExpressTrackingConfig {
        val current = load(context)
        val cleanPhone = rawPhone.filter(Char::isDigit).take(11)
        val updatedLast4 = if (cleanPhone.length >= 4) {
            cleanPhone.takeLast(4)
        } else {
            current.phoneLast4
        }
        val next = current.copy(
            userPhone = cleanPhone,
            phoneLast4 = updatedLast4,
        ).sanitized()
        save(context, next)
        return next
    }

    private fun preferences(context: Context) =
        context.applicationContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
}
