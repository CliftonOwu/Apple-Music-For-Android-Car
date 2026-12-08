package com.applemusicktv.ui.auth

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Where the token is looked for, and what gets reported when nothing is found.
 *
 * The first release read only `https://music.apple.com`; a player running on another
 * host (or a storefront path) keeps its cookies somewhere that URL cannot see, and the
 * sign-in then looks successful while nothing happens. These cover the wider net.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class SignInProbeTest {

    private val token = "B".repeat(48)

    @Test fun theExactCookieIsFound() {
        assertEquals(token, userTokenFromAnyCookie("a=1; media-user-token=$token; b=2"))
    }

    @Test fun aHostScopedNameVariantIsFoundToo() {
        // Apple's player has moved hosts more than once; the exact name is not guaranteed.
        assertEquals(token, userTokenFromAnyCookie("music-apple-media-user-token=$token"))
    }

    @Test fun unrelatedCookiesAreIgnored() {
        assertNull(userTokenFromAnyCookie("itfe=0; aasp=abc; session=1"))
        assertNull(userTokenFromAnyCookie(null))
    }

    @Test fun namesAreReportedButNeverValues() {
        val names = cookieNamesIn("media-user-token=$token; itfe=0; aasp=abc")
        assertEquals(listOf("media-user-token", "itfe", "aasp"), names)
        assertTrue(names.none { token in it })
    }

    @Test fun theJavaScriptStringLiteralIsUnwrapped() {
        // WebView hands back a JS string literal, so the payload is quoted and escaped.
        val payload = """{"musicKit":"$token","cookie":"","local":{},"session":{}}"""
        val snapshot = probeSnapshot(JSONObject.quote(payload))!!
        assertEquals(token, tokenFromProbe(snapshot))
    }

    @Test fun storageIsUsedWhenTheCookieIsMissing() {
        val payload = """{"musicKit":"","cookie":"itfe=0","local":{"mediaUserToken":"$token"},"session":{}}"""
        val snapshot = probeSnapshot(JSONObject.quote(payload))!!
        assertEquals(token, tokenFromProbe(snapshot))
    }

    @Test fun anEmptyProbeYieldsNothing() {
        assertNull(probeSnapshot("null"))
        assertNull(probeSnapshot(""))
        val snapshot = probeSnapshot(JSONObject.quote("""{"musicKit":"","cookie":"","local":{},"session":{}}"""))!!
        assertNull(tokenFromProbe(snapshot))
    }
}
