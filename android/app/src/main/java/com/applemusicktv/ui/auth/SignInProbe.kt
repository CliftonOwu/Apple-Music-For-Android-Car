package com.applemusicktv.ui.auth

import com.applemusicktv.R
import com.applemusicktv.i18n.AppLanguage
import org.json.JSONObject
import org.json.JSONTokener

/**
 * Reads the same places a person would check by hand, from inside the page.
 *
 * The native cookie jar is not enough on its own: it is read per URL, and Apple's player
 * sets its cookies on whatever host it actually runs on (`beta.music.apple.com`, a
 * storefront path, ...), so the origin we asked for is not necessarily the origin that
 * holds them. Answered as JSON, by name and by value.
 */
internal const val SIGN_IN_PROBE_JS = """
    (function(){
      function dump(store){
        var o={};
        try{
          for(var i=0;i<store.length;i++){
            var k=store.key(i);
            if(k&&/token|media|music/i.test(k)){ o[k]=String(store.getItem(k)||''); }
          }
        }catch(e){}
        return o;
      }
      var cookie='';
      try{ cookie=String(document.cookie||''); }catch(e){}
      var musicKit='';
      try{
        var m=window.MusicKit&&window.MusicKit.getInstance?window.MusicKit.getInstance():null;
        musicKit=m&&m.musicUserToken?String(m.musicUserToken):'';
      }catch(e){}
      return JSON.stringify({
        cookie:cookie,
        local:dump(window.localStorage),
        session:dump(window.sessionStorage),
        musicKit:musicKit,
        url:String(location.href||'')
      });
    })()
"""

/**
 * Pulls the media user token out of a `Cookie` header string.
 *
 * Split out from the browser so the parsing - the part that can quietly return the
 * wrong thing - is covered by a plain unit test.
 */
internal fun mediaUserTokenFromCookieHeader(header: String?): String? {
    if (header.isNullOrEmpty()) return null
    for (part in header.split(';')) {
        val pair = part.trim()
        if (!pair.startsWith("media-user-token=")) continue
        return acceptableToken(pair.substringAfter('=').trim())
    }
    return null
}

/**
 * Any cookie whose name mentions `user-token`.
 *
 * Apple's player has moved hosts and hosts its storefront under a path, so the exact
 * name is the only thing worth pinning; a name variant is still verified against Apple
 * before it is saved, so a wrong guess fails loudly instead of quietly.
 */
internal fun userTokenFromAnyCookie(header: String?): String? {
    if (header.isNullOrEmpty()) return null
    for (part in header.split(';')) {
        val pair = part.trim()
        val name = pair.substringBefore('=').trim()
        if (!name.contains("user-token", ignoreCase = true)) continue
        if ('=' !in pair) continue
        acceptableToken(pair.substringAfter('=').trim())?.let { return it }
    }
    return null
}

/** Cookie names only, for the failure report; values never leave the browser. */
internal fun cookieNamesIn(header: String?): List<String> {
    if (header.isNullOrEmpty()) return emptyList()
    return header.split(';').mapNotNull { part ->
        val name = part.trim().substringBefore('=').trim()
        name.takeIf { it.isNotEmpty() && '=' in part }
    }
}

internal fun acceptableToken(raw: String): String? {
    if (raw.isEmpty()) return null
    // A cookie value is percent-encoded, but `+` is a literal here, not a space: the
    // form-decoding that URLDecoder does would turn every `+` in the token into a space
    // and the value would then fail the printable check below.
    val decoded = runCatching {
        java.net.URLDecoder.decode(raw.replace("+", "%2B"), "UTF-8")
    }.getOrDefault(raw)
    // Same bounds the rest of the app enforces on a pasted token.
    return decoded.takeIf { it.length in 32..8192 && it.all { c -> c.code in 33..126 } }
}

/** The probe answers with a JSON string that itself contains JSON. */
internal fun probeSnapshot(raw: String?): JSONObject? {
    if (raw.isNullOrBlank() || raw == "null") return null
    return runCatching {
        when (val unwrapped = JSONTokener(raw).nextValue()) {
            is JSONObject -> unwrapped
            is String -> if (unwrapped.isBlank()) null else JSONObject(unwrapped)
            else -> null
        }
    }.getOrNull()
}

/** Order matters: whatever the player itself exposes is the most trustworthy. */
internal fun tokenFromProbe(snapshot: JSONObject): String? {
    acceptableToken(snapshot.optString("musicKit"))?.let { return it }
    mediaUserTokenFromCookieHeader(snapshot.optString("cookie"))?.let { return it }
    userTokenFromAnyCookie(snapshot.optString("cookie"))?.let { return it }
    for (store in listOf("local", "session")) {
        val obj = snapshot.optJSONObject(store) ?: continue
        for (key in obj.keys()) {
            acceptableToken(obj.optString(key))?.let { return it }
        }
    }
    return null
}

/**
 * Names only, never values: this text ends up in a screenshot on a device we cannot
 * attach a debugger to. `extraCookies` adds what the native jar knew, which the page
 * itself cannot see for HttpOnly cookies.
 */
internal fun describeProbe(snapshot: JSONObject?, extraCookies: String? = null): String {
    val cookieNames = (cookieNamesIn(snapshot?.optString("cookie")) + cookieNamesIn(extraCookies)).distinct()
    val storage = mutableListOf<String>()
    snapshot?.optJSONObject("local")?.let { obj -> obj.keys().forEach { storage += it } }
    snapshot?.optJSONObject("session")?.let { obj -> obj.keys().forEach { storage += it } }
    if (!snapshot?.optString("musicKit").isNullOrBlank()) storage += "MusicKit"
    return AppLanguage.text(
        R.string.msg_336,
        cookieNames.take(8).joinToString(",").ifEmpty { "-" },
        storage.distinct().take(8).joinToString(",").ifEmpty { "-" },
    )
}
