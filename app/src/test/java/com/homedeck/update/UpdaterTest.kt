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
}
