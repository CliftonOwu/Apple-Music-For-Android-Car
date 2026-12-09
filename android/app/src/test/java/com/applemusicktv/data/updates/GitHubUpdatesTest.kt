package com.applemusicktv.data.updates

import com.applemusicktv.BuildConfig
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
 * Fixtures mirror what `.github/workflows/android.yml` publishes: an asset named after the
 * version, the release title carrying the version code, and the changelog as the whole body.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class GitHubUpdatesTest {

    private fun release(
        body: String,
        title: String = "Apple Music Car 3.0-V93 (121)",
        assets: List<Pair<String, Long>> = listOf(apkName to 6_900_000L),
    ): String {
        val array = JSONArray()
        for ((name, size) in assets) {
            array.put(
                JSONObject().put("name", name).put("size", size)
                    .put("browser_download_url",
                        "https://github.com/$UPDATE_REPO/releases/download/latest/$name")
            )
        }
        return JSONObject().put("body", body).put("name", title).put("tag_name", "latest")
            .put("assets", array).toString()
    }

    // The asset prefix belongs to the flavor, so this fixture describes whichever channel the
    // tests were compiled for (full: Apple_Music_Car_, SE: Apple_Music_Car_SE_).
    private val apkName = BuildConfig.APK_PREFIX + "3.0-V93.apk"
    private val apk = apkName to 6_900_000L

    @Test fun versionComesFromTheFileNameAndCodeFromTheTitle() {
        val info = GitHubUpdates().parse(release("- 更跟手\n- 修好了抖动", assets = listOf(apk)))
        assertEquals("3.0-V93", info.version)
        assertEquals(121, info.code)
        assertEquals(6_900_000L, info.size)
        assertEquals("- 更跟手\n- 修好了抖动", info.notes)
        assertTrue(info.url.endsWith("/$apkName"))
        assertEquals(23, info.minSdk)
    }

    /** A body shortened or rewritten by hand must never change what the update check decides. */
    @Test fun proseIsFreeForm() {
        val info = GitHubUpdates().parse(release("", assets = listOf(apk)))
        assertEquals(121, info.code)
        assertEquals("", info.notes)
    }

    @Test fun ignoresUnrelatedAssetsAndPicksTheApk() {
        val info = GitHubUpdates().parse(
            release("notes", assets = listOf("debug.keystore" to 1_900L, apk, "checksums.txt" to 64L))
        )
        assertEquals(6_900_000L, info.size)
        assertTrue(info.url.endsWith(".apk"))
    }

    @Test fun aReleaseWithTheBundledBrowserEngineIsStillAnUpdate() {
        // The build that ships GeckoView weighs ~300 MB; the size guard must not read that as a
        // corrupt manifest, which is what made every update check fail with "HTTP..." errors.
        val big = apkName to 312_630_505L
        val info = GitHubUpdates().parse(release("内置浏览器内核", assets = listOf(big)))
        assertEquals(312_630_505L, info.size)
        assertEquals("3.0-V93", info.version)
    }

    @Test fun theOtherChannelAssetIsNotMistakenForThisOne() {
        // The SE APK sits in the full release page too, so each channel's parser must only
        // accept its own asset name - otherwise the full build would offer the small APK
        // (and its different certificate) and the update could never install.
        val other = if (BuildConfig.APK_PREFIX == "Apple_Music_Car_")
            "Apple_Music_Car_SE_3.0-V108.apk" else "Apple_Music_Car_3.0-V108.apk"
        val info = GitHubUpdates().parse(
            release("", assets = listOf(apkName to 6_900_000L, other to 1_000L))
        )
        assertEquals("3.0-V93", info.version)
        assertEquals(6_900_000L, info.size)
        assertTrue(info.url.endsWith("/$apkName"))
    }

    @Test fun notesAreCappedSoTheSettingsRowStaysReadable() {
        val info = GitHubUpdates().parse(release("x".repeat(5_000), assets = listOf(apk)))
        assertEquals(3_000, info.notes.length)
    }

    @Test fun rejectsDownloadUrlsOutsideTheReleaseHost() {
        val array = JSONArray().put(
            JSONObject().put("name", apkName).put("size", 1_000L)
                .put("browser_download_url", "https://evil.example.com/x.apk"))
        val json = JSONObject().put("body", "").put("name", "Apple Music Car 3.0-V93 (121)")
            .put("assets", array).toString()
        try {
            GitHubUpdates().parse(json)
            fail("expected the foreign host to be rejected")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message.orEmpty().contains("Unexpected APK URL"))
        }
    }

    @Test fun aReleaseWithNoVersionInformationCannotClaimAnUpdate() {
        try {
            GitHubUpdates().parse(
                release("just prose", title = "Apple Music Car", assets = listOf("debug.keystore" to 1_900L))
            )
            fail("expected a release without a versioned APK to be rejected")
        } catch (expected: java.io.IOException) {
            assertTrue(expected.message.orEmpty().contains("no version metadata"))
        }
    }

    @Test fun aLegacyJsonBodyStillResolves() {
        val legacy = "app-debug.apk" to 18_000_000L
        val meta = JSONObject().put("versionName", "3.0-V90").put("versionCode", 118)
            .put("minSdk", 23).put("notes", "old").toString()
        val info = GitHubUpdates().parse(
            release("<!-- amtv-meta\n$meta\n-->", title = "Latest build", assets = listOf(legacy))
        )
        assertEquals("3.0-V90", info.version)
        assertEquals(118, info.code)
    }
}
