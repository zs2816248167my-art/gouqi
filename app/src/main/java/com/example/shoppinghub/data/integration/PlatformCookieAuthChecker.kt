package com.example.shoppinghub.data.integration

import com.example.shoppinghub.data.model.ShoppingPlatform

/**
 * Pure-Kotlin cookie parser and authentication heuristic for supported shopping platforms.
 */
object PlatformCookieAuthChecker {
    private val authCookieNames: Map<ShoppingPlatform, Set<String>> = mapOf(
        ShoppingPlatform.JD to setOf("pt_key", "thor", "wskey"),
        ShoppingPlatform.PDD to setOf("pddaccesstoken", "pdd_user_id"),
        ShoppingPlatform.TAOBAO to setOf("unb", "sgcookie", "csg", "lgc", "_nk_", "dnk"),
        ShoppingPlatform.TMALL to setOf("unb", "sgcookie", "csg", "lgc", "_nk_", "dnk"),
        ShoppingPlatform.DOUYIN to setOf("sessionid", "sessionid_ss", "sid_tt", "uid_tt"),
    )

    fun parseCookies(cookieHeader: String?): Map<String, String> {
        if (cookieHeader.isNullOrBlank()) return emptyMap()
        val result = linkedMapOf<String, String>()
        cookieHeader.split(';').forEach { segment ->
            val trimmed = segment.trim()
            if (trimmed.isEmpty()) return@forEach
            val eqIndex = trimmed.indexOf('=')
            if (eqIndex <= 0) return@forEach
            val name = trimmed.substring(0, eqIndex).trim().lowercase()
            val value = trimmed.substring(eqIndex + 1).trim()
            if (name.isNotEmpty() && value.isNotEmpty() && value != "\"\"") {
                result[name] = value
            }
        }
        return result
    }

    fun hasAuthCookie(platform: ShoppingPlatform, cookieHeader: String?): Boolean {
        val cookies = parseCookies(cookieHeader)
        if (cookies.isEmpty()) return false
        val expected = authCookieNames[platform].orEmpty()
        return expected.any { key ->
            val value = cookies[key]
            !value.isNullOrBlank() && !value.equals("null", ignoreCase = true) && !value.equals("undefined", ignoreCase = true)
        }
    }
}
