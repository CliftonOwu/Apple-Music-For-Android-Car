package com.applemusicktv.ui.auth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The WebView hands back the whole cookie jar as one string; picking the token out of it
 * is the part that can silently return a wrong value, so it is tested on its own.
 */
class MediaUserTokenCookieTest {

    // A real token is a long opaque string; the shape is what the app validates against.
    private val token = "A".repeat(40)

    @Test fun findsTheTokenAmongOtherCookies() {
        val header = "foo=bar; media-user-token=$token; itfe=0; aasp=abc"
        assertEquals(token, mediaUserTokenFromCookieHeader(header))
    }

    @Test fun findsItWhenItIsTheOnlyCookie() {
        assertEquals(token, mediaUserTokenFromCookieHeader("media-user-token=$token"))
    }

    @Test fun percentEncodedValueIsDecoded() {
        // Chrome URL-encodes cookie values; a token with a + must not reach Apple as %2B.
        val raw = "ab%2B$token"
        assertEquals("ab+$token", mediaUserTokenFromCookieHeader("media-user-token=$raw"))
    }

    @Test fun aLongerNameThatMerelyEndsWithTheSameSuffixIsIgnored() {
        assertNull(mediaUserTokenFromCookieHeader("x-media-user-token=$token"))
        assertNull(mediaUserTokenFromCookieHeader("dev-media-user-token=$token"))
    }

    @Test fun missingCookieIsNull() {
        assertNull(mediaUserTokenFromCookieHeader(null))
        assertNull(mediaUserTokenFromCookieHeader(""))
        assertNull(mediaUserTokenFromCookieHeader("foo=bar; itfe=0"))
    }

    @Test fun anEmptyOrTruncatedValueIsRejected() {
        assertNull(mediaUserTokenFromCookieHeader("media-user-token="))
        assertNull(mediaUserTokenFromCookieHeader("media-user-token=short"))
    }

    @Test fun aLiteralPlusSurvivesThePercentDecoding() {
        // URLDecoder treats `+` as a space; the token would then look like it has a hole in
        // it and be thrown away, which is a silent sign-in failure.
        val withPlus = "A".repeat(39) + "+"
        assertEquals(withPlus, mediaUserTokenFromCookieHeader("media-user-token=" + withPlus))
    }

    @Test fun aValueCarryingWhitespaceIsRejected() {
        // Encoded CR/LF would be a header-splitting attempt, not a token.
        assertNull(mediaUserTokenFromCookieHeader("media-user-token=" + "A".repeat(39) + "%0A"))
    }
}
