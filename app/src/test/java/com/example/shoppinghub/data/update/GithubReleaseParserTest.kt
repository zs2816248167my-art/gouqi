package com.example.shoppinghub.data.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GithubReleaseParserTest {
    @Test
    fun comparesNumericVersionParts() {
        assertTrue(AppVersionComparator.isNewer("0.1.10", "0.1.9"))
        assertTrue(AppVersionComparator.isNewer("1.0.0", "0.9.99"))
        assertTrue(AppVersionComparator.isNewer("0.2", "0.1.99"))
        assertFalse(AppVersionComparator.isNewer("0.1.8", "0.1.8"))
        assertFalse(AppVersionComparator.isNewer("0.1.7", "0.1.8"))
        assertFalse(AppVersionComparator.isNewer("preview", "0.1.8"))
    }

    @Test
    fun parsesMatchingReleaseApkAndNotes() {
        val release = GithubReleaseParser.parseLatestRelease(
            payload = """
                {
                  "tag_name":"v0.1.9",
                  "body":"修复问题",
                  "assets":[
                    {"name":"source.zip","browser_download_url":"https://github.com/example/source.zip"},
                    {"name":"gouqi-v0.1.9-android.apk","browser_download_url":"https://github.com/example/gouqi.apk"}
                  ]
                }
            """.trimIndent(),
            currentVersionName = "0.1.8",
        )

        assertEquals("0.1.9", release?.versionName)
        assertEquals("v0.1.9", release?.tagName)
        assertEquals("https://github.com/example/gouqi.apk", release?.apkUrl)
        assertEquals("修复问题", release?.releaseNotes)
    }

    @Test
    fun ignoresCurrentReleaseAndRejectsWrongAssetHost() {
        val currentRelease = """
            {"tag_name":"v0.1.8","assets":[]}
        """.trimIndent()
        assertNull(GithubReleaseParser.parseLatestRelease(currentRelease, "0.1.8"))

        val badUrlRelease = """
            {"tag_name":"v0.1.9","assets":[{"name":"gouqi-v0.1.9-android.apk","browser_download_url":"http://example.com/app.apk"}]}
        """.trimIndent()
        kotlin.runCatching {
            GithubReleaseParser.parseLatestRelease(badUrlRelease, "0.1.8")
        }.onSuccess { throw AssertionError("非 HTTPS GitHub 地址不应被接受") }

        val badTagRelease = """
            {"tag_name":"v0.1.9/../../outside","assets":[]}
        """.trimIndent()
        kotlin.runCatching {
            GithubReleaseParser.parseLatestRelease(badTagRelease, "0.1.8")
        }.onSuccess { throw AssertionError("包含路径字符的版本号不应被接受") }
    }
}
