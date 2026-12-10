package com.example.shoppinghub.data.update

import org.junit.Assert.*
import org.junit.Test

class AppUpdatePromptPolicyTest {
    private val update = AppUpdate("0.1.15", "v0.1.15", "https://github.com/example/app.apk", "更新说明")

    @Test fun promptsOnlyWhenUpdateExistsAndIsNotIgnored() {
        assertFalse(AppUpdatePromptPolicy.shouldAutoPrompt(null, null))
        assertTrue(AppUpdatePromptPolicy.shouldAutoPrompt(update, null))
        assertFalse(AppUpdatePromptPolicy.shouldAutoPrompt(update, update.tagName))
        assertTrue(AppUpdatePromptPolicy.shouldAutoPrompt(update, "v0.1.14"))
    }

    @Test fun newerVersionClearsOldIgnore() {
        assertNull(AppUpdatePromptPolicy.ignoredTagAfterCheck(update, "v0.1.14"))
        assertEquals(update.tagName, AppUpdatePromptPolicy.ignoredTagAfterCheck(update, update.tagName))
        assertEquals("v0.1.16", AppUpdatePromptPolicy.ignoredTagAfterCheck(update, "v0.1.16"))
        assertEquals("v0.1.14", AppUpdatePromptPolicy.ignoredTagAfterCheck(null, "v0.1.14"))
        assertNull(AppUpdatePromptPolicy.ignoredTagAfterCheck(update, null))
    }

    @Test fun notificationsRespectIgnoreAndDeduplicateByTag() {
        assertFalse(AppUpdatePromptPolicy.shouldPostNotification(null, null, null))
        assertFalse(AppUpdatePromptPolicy.shouldPostNotification(update, update.tagName, null))
        assertFalse(AppUpdatePromptPolicy.shouldPostNotification(update, null, update.tagName))
        assertTrue(AppUpdatePromptPolicy.shouldPostNotification(update, null, null))
        assertTrue(AppUpdatePromptPolicy.shouldPostNotification(update, "v0.1.14", "v0.1.14"))
    }
}
