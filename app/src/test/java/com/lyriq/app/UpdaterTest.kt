package com.lyriq.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.HttpURLConnection
import java.net.URL

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class UpdaterTest {
    @Test fun versionCompare() {
        assertTrue(Updater.newer("1.7", "1.6"))
        assertTrue(Updater.newer("v1.10", "1.9"))
        assertTrue(Updater.newer("1.6.1", "1.6"))
        assertTrue(Updater.newer("2.0", "1.99"))
        assertFalse(Updater.newer("1.6", "1.6"))
        assertFalse(Updater.newer("1.6", "1.6.0"))
        assertFalse(Updater.newer("1.5", "1.6"))
    }

    @Test fun parseIgnoresDraftsAndNonApk() {
        val ok = """{"tag_name":"v1.8","html_url":"h","draft":false,"prerelease":false,
            "assets":[{"name":"notes.txt","browser_download_url":"x","size":1},
                      {"name":"Lyriq-1.8.apk","browser_download_url":"https://e/a.apk","size":1234}]}"""
        val r = Updater.parse(ok)!!
        assertEquals("1.8", r.version); assertEquals("https://e/a.apk", r.apkUrl); assertEquals(1234L, r.size)
        assertEquals(null, Updater.parse(ok.replace("\"draft\":false", "\"draft\":true")))
        assertEquals(null, Updater.parse("""{"tag_name":"v2","assets":[]}"""))
        assertEquals(null, Updater.parse("not json"))
    }

    /** Live: the real latest release parses and its APK downloads through GitHub's redirect. */
    @Test fun liveLatestRelease() {
        val r = Updater.fetchLatest()
        assertNotNull("GitHub latest release", r)
        println("latest: v${r!!.version}  ${r.size} B  ${r.apkUrl}")
        val c = URL(r.apkUrl).openConnection() as HttpURLConnection
        c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", Http.UA)
        val bytes = c.inputStream.use { it.readBytes() }
        println("downloaded ${bytes.size} B from ${c.url.host}")
        assertEquals(r.size, bytes.size.toLong())
        assertTrue("zip magic", bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte())
    }
}
