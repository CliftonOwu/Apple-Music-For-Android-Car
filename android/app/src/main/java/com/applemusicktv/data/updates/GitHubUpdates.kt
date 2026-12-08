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

/**
 * The asset is `Apple_Music_Car_<versionName>_<versionCode>.apk`. The name is the metadata
 * channel on purpose: the release body is prose for humans and can be edited or shortened at
 * any time, while a name the build writes can be checked byte for byte.
 */
private val APK_NAME = Regex("""^Apple_Music_Car_(.+)_(\d+)\.apk$""")

/** Marks the machine-readable half of a release body, as published before the name carried it. */
private const val META_START = "<!-- amtv-meta"
private const val META_END = "-->"

/**
 * Update source for this fork.
 *
 * The upstream app ships a hand-maintained `update.json` next to the APK. Here the APK is
 * built by CI, so the least error-prone arrangement is to let the build describe itself:
 * every run rewrites a single `latest` release whose only asset is the APK, and the version
 * lives in that asset's file name. The whole body is handed to the user as the changelog.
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
        val notes = release.optString("body", "").take(3000)
        val assets = release.optJSONArray("assets") ?: throw IOException("Release has no assets")
        var url = ""
        var size = 0L
        var version = ""
        var code = 0
        for (i in 0 until assets.length()) {
            val asset = assets.getJSONObject(i)
            val name = asset.optString("name")
            val match = APK_NAME.find(name) ?: continue
            url = asset.optString("browser_download_url")
            size = asset.optLong("size")
            version = match.groupValues[1]
            code = match.groupValues[2].toIntOrNull() ?: 0
        }
        var minSdk = 23
        if (version.isEmpty()) {
            // A release published before the name carried the version. Read the metadata out
            // of the body instead, so an older channel keeps working.
            val meta = legacyMetadata(release.optString("body", ""))
                ?: throw IOException("Release has no versioned APK")
            version = meta.optString("versionName")
            code = meta.optInt("versionCode")
            minSdk = meta.optInt("minSdk", 23)
            for (i in 0 until assets.length()) {
                val asset = assets.getJSONObject(i)
                if (asset.optString("name").endsWith(".apk", ignoreCase = true)) {
                    url = asset.optString("browser_download_url")
                    size = asset.optLong("size")
                }
            }
        }
        require(version.length in 1..64 && code > 0) { "Invalid release metadata" }
        require(minSdk in 1..100) { "Invalid minSdk" }
        require(url.startsWith("https://github.com/$UPDATE_REPO/releases/download/")) { "Unexpected APK URL" }
        require(size in 1..150_000_000) { "Unexpected APK size" }
        // No checksum is published; the APK's own signature, package name and version are
        // verified against the installed copy before anything is installed, which is the
        // part that actually matters.
        return UpdateInfo(version, code, url, size, "", minSdk, notes.trim())
    }

    private fun legacyMetadata(body: String): JSONObject? {
        val start = body.indexOf(META_START)
        val json = if (start >= 0) {
            val end = body.indexOf(META_END, start + META_START.length)
            if (end > start) body.substring(start + META_START.length, end).trim() else body
        } else body
        return runCatching { JSONObject(json) }.getOrNull()
    }
}
