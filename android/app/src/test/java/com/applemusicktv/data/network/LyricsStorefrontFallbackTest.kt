package com.applemusicktv.data.network

import android.app.Application
import com.applemusicktv.data.MutPreferences
import com.applemusicktv.data.datasource.DirectLyricsSource
import com.applemusicktv.media.AppleDirectClient
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28],application=Application::class)
class LyricsStorefrontFallbackTest {
    @Test fun blankRegionUsesChinaWithoutOverridingExplicitAccountRegion()=runBlocking {
        val urls=mutableListOf<String>()
        val client=OkHttpClient.Builder().addInterceptor { chain ->
            urls += chain.request().url.toString()
            val body=JSONObject().put("data",JSONArray().put(JSONObject().put("attributes",JSONObject()
                .put("ttml","""<tt><body><p begin="0s" end="1s">测试文本</p></body></tt>""")))).toString()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("fixture").body(body.toResponseBody()).build()
        }.build()
        val apple=AppleDirectClient()
        apple.javaClass.getDeclaredField("cachedBearer").apply { isAccessible=true }.set(apple,"fixture-no-network")
        val prefs=MutPreferences(RuntimeEnvironment.getApplication());prefs.setMUT("fixture")
        val source=DirectLyricsSource(apple,prefs,client)
        assertEquals(1,source.getLyrics("123","").size)
        assertEquals(1,source.getLyrics("456","jp").size)
        assertTrue(urls[0].contains("/catalog/cn/songs/123/"))
        assertTrue(urls[1].contains("/catalog/jp/songs/456/"))
    }

    /** Apple ships the 简体 and 繁体 editions of the same lyrics as two <div xml:lang> blocks. */
    private val bothEditions = """
        <tt xmlns="http://www.w3.org/ns/ttml" xmlns:ttm="http://www.w3.org/ns/ttml#metadata">
          <body>
            <div xml:lang="zh-Hant"><p begin="0s" end="1s">我們的歌</p><p begin="2s" end="3s">時間</p></div>
            <div xml:lang="zh-Hans"><p begin="0s" end="1s">我们的歌</p><p begin="2s" end="3s">时间</p></div>
          </body>
        </tt>
    """.trimIndent()

    private fun source(ttml: String, urls: MutableList<String> = mutableListOf()): DirectLyricsSource {
        val client=OkHttpClient.Builder().addInterceptor { chain ->
            urls += chain.request().url.toString()
            val body=JSONObject().put("data",JSONArray().put(JSONObject().put("attributes",JSONObject()
                .put("ttml",ttml)))).toString()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("fixture").body(body.toResponseBody()).build()
        }.build()
        val apple=AppleDirectClient()
        apple.javaClass.getDeclaredField("cachedBearer").apply { isAccessible=true }.set(apple,"fixture-no-network")
        val prefs=MutPreferences(RuntimeEnvironment.getApplication());prefs.setMUT("fixture")
        return DirectLyricsSource(apple,prefs,client)
    }

    @Test fun chineseUiShowsTheSimplifiedEditionAndAsksForIt()=runBlocking {
        val urls=mutableListOf<String>()
        com.applemusicktv.i18n.AppLanguage.select(com.applemusicktv.i18n.LanguageChoice.Chinese)
        try {
            val lines=source(bothEditions,urls).getLyrics("700","cn")
            assertEquals(listOf("我们的歌","时间"), lines.map { it.text })
            assertTrue("the request should ask Apple for 简体: $urls", urls.first().contains("l=zh-Hans"))
        } finally {
            com.applemusicktv.i18n.AppLanguage.select(com.applemusicktv.i18n.LanguageChoice.System)
        }
    }

    /** The bug report's case: Apple only sends 繁体, so the app has to convert it itself. */
    @Test fun singleTraditionalEditionIsConvertedForAChineseUi()=runBlocking {
        com.applemusicktv.i18n.AppLanguage.select(com.applemusicktv.i18n.LanguageChoice.Chinese)
        try {
            val onlyHant=bothEditions.substringBefore("""<div xml:lang="zh-Hans">""")+"""</body></tt>"""
            val lines=source(onlyHant).getLyrics("701","cn")
            assertEquals(listOf("我们的歌","时间"), lines.map { it.text })
        } finally {
            com.applemusicktv.i18n.AppLanguage.select(com.applemusicktv.i18n.LanguageChoice.System)
        }
    }

    /** An English UI keeps whatever edition the song/storefront yields. */
    @Test fun englishUiLeavesTheEditionAlone()=runBlocking {
        com.applemusicktv.i18n.AppLanguage.select(com.applemusicktv.i18n.LanguageChoice.English)
        try {
            val onlyHant=bothEditions.substringBefore("""<div xml:lang="zh-Hans">""")+"""</body></tt>"""
            val lines=source(onlyHant).getLyrics("703","cn")
            assertEquals(listOf("我們的歌","時間"), lines.map { it.text })
        } finally {
            com.applemusicktv.i18n.AppLanguage.select(com.applemusicktv.i18n.LanguageChoice.System)
        }
    }

    /** The word spans must convert in step with the line, or the wipe loses them. */
    @Test fun wordSpansStayAlignedWithTheConvertedLine()=runBlocking {
        com.applemusicktv.i18n.AppLanguage.select(com.applemusicktv.i18n.LanguageChoice.Chinese)
        try {
            val wordTimed="""
                <tt xmlns="http://www.w3.org/ns/ttml" xmlns:ttm="http://www.w3.org/ns/ttml#metadata">
                  <body><div xml:lang="zh-Hant">
                    <p begin="0s" end="2s"><span begin="0s" end="1s">我們</span><span begin="1s" end="2s">的歌</span></p>
                  </div></body>
                </tt>
            """.trimIndent()
            val line=source(wordTimed).getLyrics("704","cn").single()
            assertEquals("我们的歌", line.text)
            assertEquals(listOf("我们","的歌"), line.words.map { it.text })
            line.words.forEach { assertTrue("span '${it.text}' is not in '${line.text}'", line.text.contains(it.text)) }
        } finally {
            com.applemusicktv.i18n.AppLanguage.select(com.applemusicktv.i18n.LanguageChoice.System)
        }
    }
}

    /** Same timestamp: a 繁体 original next to its 简体 translation line. */
    @Test fun simplifiedTranslationWinsOverTraditionalOriginal()=runBlocking {
        com.applemusicktv.i18n.AppLanguage.select(com.applemusicktv.i18n.LanguageChoice.Chinese)
        try {
            val paired="""
                <tt xmlns="http://www.w3.org/ns/ttml" xmlns:ttm="http://www.w3.org/ns/ttml#metadata">
                  <body><div xml:lang="zh-Hant">
                    <p begin="0s" end="1s">我們的歌</p>
                    <p begin="0s" end="1s" ttm:role="x-translation">我们的歌</p>
                  </div></body>
                </tt>
            """.trimIndent()
            val lines=source(paired).getLyrics("702","cn")
            assertEquals(listOf("我们的歌"), lines.map { it.text })
        } finally {
            com.applemusicktv.i18n.AppLanguage.select(com.applemusicktv.i18n.LanguageChoice.System)
        }
    }
}
