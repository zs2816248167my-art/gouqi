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
) {
    fun isConfigured(): Boolean =
        provider != ExpressTrackingProvider.NONE && customerId.isNotBlank() && apiKey.isNotBlank()
}

object ExpressTrackingConfigStore {
    private const val PREFERENCES = "shopping_hub"
    private const val KEY_PROVIDER = "tracking_provider"
    private const val KEY_CUSTOMER_ID = "tracking_customer_id"
    private const val KEY_API_KEY = "tracking_api_key"
    private const val KEY_PHONE_LAST4 = "tracking_phone_last4"

    fun load(context: Context): ExpressTrackingConfig {
        val prefs = preferences(context)
        val provider = prefs.getString(KEY_PROVIDER, null)
            ?.let { runCatching { ExpressTrackingProvider.valueOf(it) }.getOrNull() }
            ?: ExpressTrackingProvider.NONE
        return ExpressTrackingConfig(
            provider = provider,
            customerId = prefs.getString(KEY_CUSTOMER_ID, "").orEmpty(),
            apiKey = prefs.getString(KEY_API_KEY, "").orEmpty(),
            phoneLast4 = prefs.getString(KEY_PHONE_LAST4, "").orEmpty(),
        )
    }

    fun save(context: Context, config: ExpressTrackingConfig) {
        preferences(context).edit()
            .putString(KEY_PROVIDER, config.provider.name)
            .putString(KEY_CUSTOMER_ID, config.customerId.trim())
            .putString(KEY_API_KEY, config.apiKey.trim())
            .putString(KEY_PHONE_LAST4, config.phoneLast4.trim())
            .apply()
    }

    private fun preferences(context: Context) =
        context.applicationContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
}
