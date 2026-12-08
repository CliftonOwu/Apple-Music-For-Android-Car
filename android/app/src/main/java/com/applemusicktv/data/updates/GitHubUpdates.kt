package com.applemusicktv.data.updates

import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.CacheControl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

/** This fork's update channel: CI rewrites one "latest" release on every build. */
internal const val UPDATE_REPO = "CliftonOwu/Apple-Music-For-Android-Car"

/** Marks the machine-readable half of a release body. */
private const val META_START = "<!-- amtv-meta"
private const val META_END = "-->"

/**
 * Update source for this fork.
 *
 * The upstream app ships a hand-maintained `update.json` next to the APK. Here the APK is
 * built by CI, so the least error-prone arrangement is to let the build describe itself:
 * every run rewrites a single `latest` release whose body carries both a human changelog
 * and one metadata block, and whose APK is the only `.apk` asset.
 *
 * GitHub answers release downloads with a redirect to objects.githubusercontent.com. The
 * shared [updateHttpClient] pins updates to one host and refuses redirects, which is right
 * for a manifest served from a single origin but fatal here — so downloads use their own
 * redirect-following client.
 */
class GitHubUpdates(
    private val apiUrl: String = "https://api.github.com/repos/$UPDATE_REPO/releases/tags/latest",
) {
    val downloadClient: OkHttpClient = OkHttpClient.Builder()
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    suspend fun check(): UpdateInfo = withContext(Dispatchers.IO) {
        val response = downloadClient.newCall(
            Request.Builder().url(apiUrl)
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .cacheControl(CacheControl.FORCE_NETWORK)
                .build()
        ).execute()
        response.use {
            if (!it.isSuccessful) throw IOException("HTTP ${it.code}")
            val body = it.body ?: throw IOException("Empty release response")
            if (body.contentLength() > 65536) throw IOException("Release response too large")
            parse(body.string())
        }
    }

    internal fun parse(raw: String): UpdateInfo {
        val release = JSONObject(raw)
        val body = release.optString("body", "").ifBlank { throw IOException("Release has no metadata") }
        val meta = metadata(body)
        val assets = release.optJSONArray("assets") ?: throw IOException("Release has no assets")
        var url = ""
        var size = 0L
        for (i in 0 until assets.length()) {
            val asset = assets.getJSONObject(i)
            // The asset is named after the version (Apple_Music_Car_3.0-V91.apk), so the
            // name changes every release; the extension is what identifies it.
            if (asset.optString("name").endsWith(".apk", ignoreCase = true)) {
                url = asset.optString("browser_download_url")
                size = asset.optLong("size")
            }
        }
        require(url.startsWith("https://github.com/$UPDATE_REPO/releases/download/")) { "Unexpected APK URL" }
        require(size in 1..150_000_000) { "Unexpected APK size" }
        val version = meta.optString("versionName")
        val code = meta.optInt("versionCode")
        require(version.length in 1..64 && code > 0) { "Invalid release metadata" }
        val minSdk = meta.optInt("minSdk", 23)
        require(minSdk in 1..100) { "Invalid minSdk" }
        // No checksum is published; the APK's own signature, package name and version are
        // verified against the installed copy before anything is installed, which is the
        // part that actually matters.
        return UpdateInfo(version, code, url, size, "", minSdk, meta.optString("notes", "").take(3000))
    }

    /**
     * Release bodies carry a changelog for humans with the JSON tucked into an HTML comment,
     * because the release page must stay readable. A body that is pure JSON is still accepted
     * — that is what earlier builds published, and an older client may be pointed at it.
     */
    private fun metadata(body: String): JSONObject {
        val start = body.indexOf(META_START)
        if (start >= 0) {
            val end = body.indexOf(META_END, start + META_START.length)
            if (end > start) {
                val json = body.substring(start + META_START.length, end).trim()
                runCatching { return JSONObject(json) }
            }
        }
        return JSONObject(body)
    }
}
