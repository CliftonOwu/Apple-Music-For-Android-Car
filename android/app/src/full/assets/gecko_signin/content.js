/*
 * Runs inside the Apple Music page in the bundled Gecko engine.
 *
 * GeckoView 136 has no public API for evaluating JavaScript from the app, so this content
 * script is the bridge: it reads the same places the WebView probe reads, and sends the
 * token to the app with runtime.sendNativeMessage. It keeps sending until the screen is
 * closed; the app ignores duplicates.
 */
(function () {
  "use strict";

  if (window.__appleMusicCarSignInBridge) {
    return;
  }
  window.__appleMusicCarSignInBridge = true;

  // A token that appears without any touch or key press belongs to an account that was
  // already signed in; the app shows it and waits for a tap. A token that follows real
  // input is the account the user just signed in with and may return immediately.
  var interacted = false;
  function markInteraction() {
    interacted = true;
  }

  function acceptable(raw) {
    if (!raw) {
      return "";
    }
    var value = String(raw);
    try {
      value = decodeURIComponent(value.replace(/\+/g, "%2B"));
    } catch (e) {
      // Keep the undecoded value: a percent sign in a token is rarer than a broken
      // escape sequence, and the app validates the result again.
    }
    if (value.length < 32 || value.length > 8192) {
      return "";
    }
    for (var i = 0; i < value.length; i++) {
      var code = value.charCodeAt(i);
      if (code < 33 || code > 126) {
        return "";
      }
    }
    return value;
  }

  function tokenFromCookieHeader(header) {
    if (!header) {
      return "";
    }
    var parts = String(header).split(";");
    var i;
    for (i = 0; i < parts.length; i++) {
      var pair = parts[i].replace(/^\s+|\s+$/g, "");
      if (pair.indexOf("media-user-token=") === 0) {
        var exact = acceptable(pair.substring("media-user-token=".length));
        if (exact) {
          return exact;
        }
      }
    }
    for (i = 0; i < parts.length; i++) {
      var item = parts[i].replace(/^\s+|\s+$/g, "");
      var eq = item.indexOf("=");
      if (eq < 0) {
        continue;
      }
      var name = item.substring(0, eq).replace(/^\s+|\s+$/g, "");
      if (name.toLowerCase().indexOf("user-token") >= 0) {
        var candidate = acceptable(item.substring(eq + 1));
        if (candidate) {
          return candidate;
        }
      }
    }
    return "";
  }

  function tokenFromStorage(store) {
    if (!store) {
      return "";
    }
    try {
      for (var i = 0; i < store.length; i++) {
        var key = store.key(i);
        if (!key || !/token|media|music/i.test(key)) {
          continue;
        }
        var value = acceptable(store.getItem(key));
        if (value) {
          return value;
        }
      }
    } catch (e) {
      // Storage can be unavailable while the player is bootstrapping.
    }
    return "";
  }

  function musicKitToken() {
    try {
      var kit = window.MusicKit;
      var instance = kit && kit.getInstance ? kit.getInstance() : null;
      return instance && instance.musicUserToken ? acceptable(instance.musicUserToken) : "";
    } catch (e) {
      return "";
    }
  }

  function readToken() {
    var token = musicKitToken();
    if (token) {
      return token;
    }
    var cookie = "";
    try {
      cookie = document.cookie || "";
    } catch (e) {
      cookie = "";
    }
    token = tokenFromCookieHeader(cookie);
    if (token) {
      return token;
    }
    token = tokenFromStorage(window.localStorage);
    if (token) {
      return token;
    }
    return tokenFromStorage(window.sessionStorage);
  }

  function send() {
    var token = readToken();
    if (!token) {
      return;
    }
    var api = (typeof browser !== "undefined" && browser && browser.runtime) ? browser
      : (typeof chrome !== "undefined" && chrome && chrome.runtime ? chrome : null);
    if (!api || !api.runtime) {
      return;
    }
    var payload = {
      token: token,
      interacted: interacted,
      url: String(location.href || "")
    };
    // Direct path: delivered to the session-level delegate. Some GeckoView builds do
    // not expose this to content scripts even with the permission, hence the fallback.
    if (typeof api.runtime.sendNativeMessage === "function") {
      try {
        var nativeResult = api.runtime.sendNativeMessage("browser", payload);
        if (nativeResult && typeof nativeResult.catch === "function") {
          nativeResult.catch(function () {});
        }
      } catch (e) {
        // Fall through to the background page.
      }
    }
    // Background path: the background page forwards the same payload to the extension
    // level delegate. Sending both is deliberate; the app ignores duplicates.
    try {
      var result = api.runtime.sendMessage(payload);
      if (result && typeof result.catch === "function") {
        result.catch(function () {});
      }
    } catch (e) {
      // The background page is not ready yet; the next tick retries.
    }
  }

  ["pointerdown", "touchstart", "keydown", "input"].forEach(function (eventName) {
    try {
      window.addEventListener(eventName, markInteraction, { capture: true, passive: true });
    } catch (e) {
      window.addEventListener(eventName, markInteraction, true);
    }
  });

  send();
  window.setInterval(send, 1500);
  window.addEventListener("focus", send, false);
  document.addEventListener("visibilitychange", send, false);
})();
