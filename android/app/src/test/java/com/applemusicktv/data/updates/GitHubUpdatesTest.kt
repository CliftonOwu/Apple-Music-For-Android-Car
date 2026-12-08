package com.applemusicktv.data.updates

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Fixtures mirror what `.github/workflows/android.yml` publishes: one asset named after the
 * version, and the changelog as the whole body.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class GitHubUpdatesTest {

    private fun release(body: String, vararg assets: Pair<String, Long>): String {
        val array = JSONArray()
        for ((name, size) in assets) {
            array.put(
                JSONObject().put("name", name).put("size", size)
                    .put("browser_download_url",
                        "https://github.com/$UPDATE_REPO/releases/download/latest/$name")
            )
        }
        return JSONObject().put("body", body).put("tag_name", "latest")
            .put("assets", array).toString()
    }

    private val apk = "Apple_Music_Car_3.0-V92_120.apk" to 6_900_000L

    @Test fun versionComesFromTheFileNameAndNotesFromTheBody() {
        val info = GitHubUpdates().parse(
            release("- 更跟手\n- 修好了抖动", apk)
        )
        assertEquals("3.0-V92", info.version)
        assertEquals(120, info.code)
        assertEquals(6_900_000L, info.size)
        assertEquals("- 更跟手\n- 修好了抖动", info.notes)
        assertTrue(info.url.endsWith("/" + apk.first))
        assertEquals(23, info.minSdk)
    }

    /** A body shortened or rewritten by hand must never change what the update check decides. */
    @Test fun proseIsFreeForm() {
        val info = GitHubUpdates().parse(release("", apk))
        assertEquals(120, info.code)
        assertEquals("", info.notes)
    }

    @Test fun ignoresUnrelatedAssetsAndPicksTheApk() {
        val info = GitHubUpdates().parse(
            release("notes", "debug.keystore" to 1_900L, apk, "checksums.txt" to 64L)
        )
        assertEquals(6_900_000L, info.size)
        assertTrue(info.url.endsWith(".apk"))
    }

    @Test fun rejectsDownloadUrlsOutsideTheReleaseHost() {
        val array = JSONArray().put(
            JSONObject().put("name", apk.first).put("size", 1_000L)
                .put("browser_download_url", "https://evil.example.com/x.apk"))
        val json = JSONObject().put("body", "").put("assets", array).toString()
        try {
            GitHubUpdates().parse(json)
            fail("expected the foreign host to be rejected")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message.orEmpty().contains("Unexpected APK URL"))
        }
    }

    @Test fun aReleaseWithoutAVersionedApkCannotClaimAnUpdate() {
        try {
            GitHubUpdates().parse(release("just prose", "debug.keystore" to 1_900L))
            fail("expected a release without a versioned APK to be rejected")
        } catch (expected: java.io.IOException) {
            assertTrue(expected.message.orEmpty().contains("no versioned APK"))
        }
    }

    @Test fun aLegacyJsonBodyStillResolves() {
        val legacy = "app-debug.apk" to 18_000_000L
        val meta = JSONObject().put("versionName", "3.0-V90").put("versionCode", 118)
            .put("minSdk", 23).put("notes", "old").toString()
        val info = GitHubUpdates().parse(release("<!-- amtv-meta\n$meta\n-->", legacy))
        assertEquals("3.0-V90", info.version)
        assertEquals(118, info.code)
    }
}
