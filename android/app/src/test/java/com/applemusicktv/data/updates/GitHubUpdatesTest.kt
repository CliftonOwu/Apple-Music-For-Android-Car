package com.applemusicktv.data.updates

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The release body is written by CI, so these fixtures are exactly what the workflow in
 * `.github/workflows/android.yml` generates: a changelog, then a JSON block in an HTML
 * comment, then a single asset named after the version.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class GitHubUpdatesTest {

    private fun release(body: String, assets: List<Pair<String, Long>> = listOf("Apple_Music_Car_3.0-V91.apk" to 18_000_000L)): String {
        val json = JSONObject().put("body", body).put("tag_name", "latest")
        val array = org.json.JSONArray()
        for ((name, size) in assets) {
            array.put(
                JSONObject().put("name", name).put("size", size)
                    .put("browser_download_url",
                        "https://github.com/$UPDATE_REPO/releases/download/latest/$name")
            )
        }
        return json.put("assets", array).toString()
    }

    private fun meta(version: String = "3.0-V91", code: Int = 119, notes: String = "修好了") =
        JSONObject().put("versionName", version).put("versionCode", code)
            .put("minSdk", 23).put("notes", notes).toString()

    @Test fun readsMetadataOutOfAChangelogBody() {
        val body = "## Apple Music Car 3.0-V91 (119)\n\n- 更跟手\n- 修抖动\n\n<!-- amtv-meta\n${meta()}\n-->"
        val info = GitHubUpdates().parse(release(body))
        assertEquals("3.0-V91", info.version)
        assertEquals(119, info.code)
        assertEquals(18_000_000L, info.size)
        assertEquals("修好了", info.notes)
        assertTrue(info.url.endsWith("/Apple_Music_Car_3.0-V91.apk"))
    }

    /** Bodies published before the changelog existed were pure JSON; an old client may still
     *  be pointed at one, and an old release may still be served. */
    @Test fun stillAcceptsAPureJsonBody() {
        val info = GitHubUpdates().parse(release(meta()))
        assertEquals(119, info.code)
    }

    @Test fun picksTheApkByExtensionNotByName() {
        val info = GitHubUpdates().parse(
            release(
                "<!-- amtv-meta\n${meta()}\n-->",
                listOf("debug.keystore" to 1_900L, "Apple_Music_Car_3.0-V91.apk" to 17_500_000L),
            )
        )
        assertEquals(17_500_000L, info.size)
        assertTrue(info.url.endsWith(".apk"))
    }

    @Test fun rejectsDownloadUrlsOutsideTheReleaseHost() {
        val json = JSONObject().put("body", "<!-- amtv-meta\n${meta()}\n-->")
            .put("assets", org.json.JSONArray().put(
                JSONObject().put("name", "Apple_Music_Car_3.0-V91.apk").put("size", 1_000L)
                    .put("browser_download_url", "https://evil.example.com/x.apk")))
        try {
            GitHubUpdates().parse(json.toString())
            fail("expected the foreign host to be rejected")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message.orEmpty().contains("Unexpected APK URL"))
        }
    }

    @Test fun aBodyWithoutMetadataCannotClaimAVersion() {
        try {
            GitHubUpdates().parse(release("- only prose, no metadata block"))
            fail("expected a missing metadata block to be rejected")
        } catch (expected: org.json.JSONException) {
            // JSONObject refuses the prose outright; the updater reports it as a failed check.
        }
    }
}
