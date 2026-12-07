package com.applemusicktv.ui.screens

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast

/**
 * Where the "official website" row points. This fork publishes from its own GitHub repo,
 * so the link follows the fork while the in-app updater keeps using the upstream
 * `update.json` endpoint (it requires a matching packageName plus `/downloads/` URLs that
 * a plain repository page cannot satisfy).
 */
internal const val OFFICIAL_WEBSITE_URL = "https://github.com/CliftonOwu/Apple-Music-For-Android-Car"
internal const val OFFICIAL_WEBSITE_LABEL = "github.com/CliftonOwu/Apple-Music-For-Android-Car"

internal fun updateFailureMessage(english: Boolean): String = if (english)
    "Check your connection and try again. Some TV brands restrict app self-updates. Please visit the official website to manually download and install the update."
else
    "请检查网络或稍后重试。部分电视品牌限制应用自升级，请前往官网手动下载安装包以更新。"

internal fun officialWebsiteIntent(): Intent = Intent(Intent.ACTION_VIEW, Uri.parse(OFFICIAL_WEBSITE_URL))
    .addCategory(Intent.CATEGORY_BROWSABLE)
    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

internal fun openOfficialWebsite(context: Context, english: Boolean) {
    try {
        context.startActivity(officialWebsiteIntent())
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, if (english) "No browser available. Visit $OFFICIAL_WEBSITE_LABEL on another device." else "未找到浏览器，请在其他设备访问 $OFFICIAL_WEBSITE_LABEL。", Toast.LENGTH_LONG).show()
    } catch (_: SecurityException) {
        Toast.makeText(context, if (english) "Unable to open the browser. Visit $OFFICIAL_WEBSITE_LABEL on another device." else "无法打开浏览器，请在其他设备访问 $OFFICIAL_WEBSITE_LABEL。", Toast.LENGTH_LONG).show()
    }
}
