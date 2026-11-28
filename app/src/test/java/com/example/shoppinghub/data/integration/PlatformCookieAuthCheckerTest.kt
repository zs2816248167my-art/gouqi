package com.example.shoppinghub.data.integration

import com.example.shoppinghub.data.model.ShoppingPlatform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlatformCookieAuthCheckerTest {
    @Test
    fun parsesCookieHeaderCaseInsensitivelyAndIgnoresBlanks() {
        val parsed = PlatformCookieAuthChecker.parseCookies(" ; pt_key=AAbbCC; THOR=xyz123; empty=; quoted=\"\"")
        assertEquals(mapOf("pt_key" to "AAbbCC", "thor" to "xyz123"), parsed)
    }

    @Test
    fun detectsJdAuthCookiesOnlyWhenPresent() {
        assertTrue(PlatformCookieAuthChecker.hasAuthCookie(ShoppingPlatform.JD, "pin=u1; pt_key=token123"))
        assertTrue(PlatformCookieAuthChecker.hasAuthCookie(ShoppingPlatform.JD, "thor=abc999"))
        assertFalse(PlatformCookieAuthChecker.hasAuthCookie(ShoppingPlatform.JD, "__jda=123; __jdb=456"))
    }

    @Test
    fun detectsPddAndDouyinAuthCookies() {
        assertTrue(PlatformCookieAuthChecker.hasAuthCookie(ShoppingPlatform.PDD, "PDDAccessToken=tok; api_uid=1"))
        assertTrue(PlatformCookieAuthChecker.hasAuthCookie(ShoppingPlatform.PDD, "pdd_user_id=998877"))
        assertFalse(PlatformCookieAuthChecker.hasAuthCookie(ShoppingPlatform.PDD, "api_uid=guest_only"))

        assertTrue(PlatformCookieAuthChecker.hasAuthCookie(ShoppingPlatform.DOUYIN, "sessionid=sid_1; ttwid=x"))
        assertTrue(PlatformCookieAuthChecker.hasAuthCookie(ShoppingPlatform.DOUYIN, "sid_tt=abc"))
        assertFalse(PlatformCookieAuthChecker.hasAuthCookie(ShoppingPlatform.DOUYIN, "ttwid=guest"))
    }

    @Test
    fun avoidsFalsePositiveForAnonymousTaobaoCookies() {
        assertFalse(PlatformCookieAuthChecker.hasAuthCookie(ShoppingPlatform.TAOBAO, "cookie2=anon; _tb_token_=csrf"))
        assertFalse(PlatformCookieAuthChecker.hasAuthCookie(ShoppingPlatform.TMALL, "cna=visitor; cookie2=anon"))
        assertTrue(PlatformCookieAuthChecker.hasAuthCookie(ShoppingPlatform.TAOBAO, "cookie2=anon; unb=123456; _tb_token_=csrf"))
        assertTrue(PlatformCookieAuthChecker.hasAuthCookie(ShoppingPlatform.TMALL, "sgcookie=valid_session"))
    }

    @Test
    fun handlesNullOrBlankCookieStrings() {
        assertFalse(PlatformCookieAuthChecker.hasAuthCookie(ShoppingPlatform.JD, null))
        assertFalse(PlatformCookieAuthChecker.hasAuthCookie(ShoppingPlatform.PDD, "   "))
        assertFalse(PlatformCookieAuthChecker.hasAuthCookie(ShoppingPlatform.TAOBAO, "unb=null"))
    }
}
