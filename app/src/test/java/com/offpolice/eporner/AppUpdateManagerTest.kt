package com.offpolice.eporner

import com.offpolice.eporner.model.GitHubAsset
import com.offpolice.eporner.model.GitHubRelease
import com.offpolice.eporner.update.AppUpdateManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateManagerTest {

    @Test
    fun `formatDisplayVersion always prefixes single lowercase v`() {
        assertEquals("v1.0.0", AppUpdateManager.formatDisplayVersion("1.0.0"))
        assertEquals("v1.0.1", AppUpdateManager.formatDisplayVersion("v1.0.1"))
        assertEquals("v2.3.4", AppUpdateManager.formatDisplayVersion("V2.3.4"))
    }

    @Test
    fun `isNewerVersion compares semantic versions numerically`() {
        assertTrue(AppUpdateManager.isNewerVersion("v1.0.1", "1.0.0"))
        assertTrue(AppUpdateManager.isNewerVersion("v1.0.10", "1.0.2"))
        assertTrue(AppUpdateManager.isNewerVersion("v1.1.0", "1.0.99"))
        assertTrue(AppUpdateManager.isNewerVersion("v2.0.0", "1.9.9"))
        assertTrue(AppUpdateManager.isNewerVersion("v1.0.1", "1.0.1-rc1"))

        assertFalse(AppUpdateManager.isNewerVersion("v1.0.0", "1.0.0"))
        assertFalse(AppUpdateManager.isNewerVersion("v1.0.0", "1.0.1"))
        assertFalse(AppUpdateManager.isNewerVersion("v1.0.1-beta", "1.0.1"))
    }

    @Test
    fun `selectApkAsset prefers release apk over non-apk and debug apk`() {
        val release = GitHubRelease(
            tagName = "v1.0.1",
            assets = listOf(
                GitHubAsset(name = "checksums.txt", browserDownloadUrl = "https://example.com/checksums.txt"),
                GitHubAsset(name = "eporner-debug.apk", browserDownloadUrl = "https://example.com/debug.apk"),
                GitHubAsset(name = "eporner-v1.0.1.apk", browserDownloadUrl = "https://example.com/eporner-v1.0.1.apk")
            )
        )
        assertEquals("eporner-v1.0.1.apk", AppUpdateManager.selectApkAsset(release)?.name)

        val noApkRelease = GitHubRelease(
            tagName = "v1.0.1",
            assets = listOf(GitHubAsset(name = "source.zip", browserDownloadUrl = "https://example.com/source.zip"))
        )
        assertNull(AppUpdateManager.selectApkAsset(noApkRelease))
    }

    @Test
    fun `sanitizeReleaseNotes removes urls and full changelog lines`() {
        val raw = """
            ## What's Changed
            * Fix player bug by @dev in https://github.com/user/repo/pull/12
            * See [details](https://github.com/user/repo/issues/5)

            **Full Changelog**: https://github.com/user/repo/compare/v1.0.0...v1.0.1
        """.trimIndent()

        val cleaned = AppUpdateManager.sanitizeReleaseNotes(raw)
        assertFalse(cleaned.contains("http"))
        assertFalse(cleaned.contains("Full Changelog"))
        assertTrue(cleaned.contains("Fix player bug by @dev"))
        assertTrue(cleaned.contains("See details"))
    }
}
