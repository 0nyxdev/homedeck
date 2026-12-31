package com.homedeck.update

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdaterTest {
    @Test
    fun onlyLaterReleasesAreNewer() {
        assertTrue(newer("2026.12.64", "2026.12.63"))
        assertTrue(newer("2027.1.1", "2026.12.63"))
        assertTrue(newer("2026.12.100", "2026.12.99"))
        assertFalse(newer("2026.12.63", "2026.12.63"))
        assertFalse(newer("2026.11.90", "2026.12.1"))
        assertFalse(newer("nightly", "2026.12.1"))
        assertFalse(newer("2026.12.64", "0.1.0-dev"))
    }

    @Test
    fun theApkIsFoundAmongTheReleaseFiles() {
        val release = Json { ignoreUnknownKeys = true }.decodeFromString<Release>(
            """{"tag_name":"v2026.12.62","assets":[
                {"name":"homedeck-companion-2026.12.62.exe","browser_download_url":"https://x/c.exe","digest":"sha256:aa"},
                {"name":"homedeck-2026.12.60.apk","browser_download_url":"https://x/a.apk","digest":"sha256:bb"}]}""",
        )
        assertEquals("2026.12.60", release.apk?.version)
        assertEquals("https://x/a.apk", release.apk?.url)
    }

    @Test
    fun whatsNewCoversEveryReleaseSinceTheOneInstalled() {
        val releases = listOf(
            Release("v2026.12.78", "## What's new\r\n- **Weather** on the clock\r\n\r\n## What's Changed\r\n* Tidy up by @x"),
            Release("v2026.12.77", "## What's new\n* Faster wheel"),
            Release("v2026.12.76", "## What's new\n- Old"),
            Release("v2026.12.75", null),
        )
        assertEquals(listOf("Weather on the clock", "Faster wheel"), whatsNew(releases, after = "2026.12.76", upTo = "2026.12.78"))
        assertEquals(listOf("Faster wheel"), whatsNew(releases, after = "2026.12.76", upTo = "2026.12.77"))
        assertEquals(emptyList<String>(), whatsNew(releases, after = "2026.12.78", upTo = "2026.12.78"))
    }

    @Test
    fun restartsOnceForNewlyCompiledCode() {
        assertTrue(restartFor(compiled = 200, started = 100, restartedFor = 0))
        assertFalse("already running it", restartFor(compiled = 200, started = 300, restartedFor = 0))
        assertFalse("never twice, even if the clock jumped", restartFor(compiled = 200, started = 100, restartedFor = 200))
        assertTrue("a later update counts again", restartFor(compiled = 900, started = 500, restartedFor = 200))
        assertFalse("not compiled at all", restartFor(compiled = 0, started = 100, restartedFor = 0))
    }
}
