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

  /*
   * Apple signs in through a popup: MusicKit calls window.open(), then waits for that window
   * to post the token back. GeckoView 136 has no window API at all (no onCreateWindow), so
   * that popup never appears - which is why "登录" looked dead on this screen.
   *
   * The same service also works without an opener: authorize.music.apple.com/woa, when there
   * is no opener window to talk to, redirects to the referrer with "#<base64 token data>", and
   * MusicKit reads that hash on boot and writes media-user-token itself. So this script hands
   * the app a ready-made /woa URL (built from the page's own developer token) and rewrites the
   * one window.open call the sign-in makes, so the in-page button drives the same flow in this
   * tab instead of a window that cannot exist.
   */
  var SIGN_IN_HOST = "authorize.music.apple.com";

  function pageDeveloperToken() {
    try {
      var page = window.wrappedJSObject;
      var kit = page && page.MusicKit;
      var instance = kit && kit.getInstance ? kit.getInstance() : null;
      var token = instance && instance.developerToken;
      return token ? String(token) : "";
    } catch (e) {
      // No access to page globals in this engine build; the bundle scan below still runs.
      return "";
    }
  }

  function jwtPayload(token) {
    var part = String(token).split(".")[1] || "";
    if (!part) {
      return "";
    }
    part = part.replace(/-/g, "+").replace(/_/g, "/");
    while (part.length % 4) {
      part += "=";
    }
    try {
      return atob(part);
    } catch (e) {
      return "";
    }
  }

  /** The player bundle embeds Apple's public "AMPWebPlay" developer token. */
  function developerTokenFromText(text) {
    var found = String(text).match(/eyJ[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,}/g) || [];
    var i;
    for (i = 0; i < found.length; i++) {
      if (jwtPayload(found[i]).indexOf("AMPWebPlay") >= 0) {
        return found[i];
      }
    }
    return "";
  }

  function developerTokenFromBundles() {
    var sources = [];
    var scripts = document.querySelectorAll("script[src]");
    var i;
    for (i = 0; i < scripts.length && sources.length < 3; i++) {
      var src = scripts[i].src || "";
      if (src.indexOf(location.origin + "/assets/") === 0) {
        sources.push(src);
      }
    }
    var chain = Promise.resolve("");
    sources.forEach(function (source) {
      chain = chain.then(function (token) {
        if (token) {
          return token;
        }
        return fetch(source, { credentials: "omit" })
          .then(function (response) { return response.text(); })
          .then(function (text) { return developerTokenFromText(text); })
          .catch(function () { return ""; });
      });
    });
    return chain;
  }

  var signInUrl = "";

  function buildSignInUrl() {
    if (signInUrl) {
      return Promise.resolve(signInUrl);
    }
    try {
      var saved = window.sessionStorage.getItem("amtv.signInUrl");
      if (saved && saved.indexOf("https://" + SIGN_IN_HOST + "/") === 0) {
        signInUrl = saved;
        return Promise.resolve(signInUrl);
      }
    } catch (e) {
      // Storage may be unavailable; the URL is cheap to rebuild.
    }
    var direct = pageDeveloperToken();
    var start = direct ? Promise.resolve(direct) : developerTokenFromBundles();
    return start.then(function (token) {
      if (!token) {
        return "";
      }
      // Same shape MusicKit sends, so Apple's consent screen has a name and a (empty) set
      // of parameters to render instead of reading fields off undefined.
      var info = btoa(JSON.stringify({
        thirdPartyIconURL: "",
        thirdPartyName: String(location.host || "music.apple.com"),
        thirdPartyParameters: {},
        thirdPartyToken: token
      }));
      var back = String(location.href || (location.origin + location.pathname));
      signInUrl = "https://" + SIGN_IN_HOST + "/woa?a=" + encodeURIComponent(info) +
        "&referrer=" + encodeURIComponent(back);
      try {
        window.sessionStorage.setItem("amtv.signInUrl", signInUrl);
      } catch (e) {
        // Non-fatal: the app still receives the URL.
      }
      return signInUrl;
    });
  }

  /** Replaces the sign-in popup with a navigation of the page that asked for it. */
  function hookSignInPopup() {
    try {
      var page = window.wrappedJSObject;
      if (!page || page.__amtvSignInHook) {
        return;
      }
      var original = page.open;
      page.__amtvSignInHook = true;
      page.open = exportFunction(function (url, target, features) {
        var href = url ? String(url) : "";
        if (href.indexOf(SIGN_IN_HOST) >= 0) {
          page.location.assign(href);
          return null;
        }
        return original ? original.call(page, url, target, features) : null;
      }, page);
    } catch (e) {
      // Without page-level access the button below still works.
    }
  }

  /*
   * A visible button of our own, because the engine cannot host Apple's popup. A tap here is
   * a navigation started *by the page*, so the authorization service sees music.apple.com as
   * the referrer and remembers where to send the token back to.
   */
  var OVERLAY_ID = "__amtv-sign-in-button";

  function overlayLabel() {
    var language = String(navigator.language || "en").toLowerCase();
    return language.indexOf("zh") === 0 ? "登录 Apple 账号" : "Sign in to Apple";
  }

  function removeOverlay() {
    var node = document.getElementById(OVERLAY_ID);
    if (node && node.parentNode) {
      node.parentNode.removeChild(node);
    }
  }

  function showOverlay() {
    var body = document.body;
    if (!body || document.getElementById(OVERLAY_ID)) {
      return;
    }
    var button = document.createElement("div");
    button.id = OVERLAY_ID;
    button.setAttribute("role", "button");
    button.textContent = overlayLabel();
    button.style.cssText = [
      "position:fixed", "top:16px", "right:20px", "z-index:2147483647",
      "padding:10px 18px", "border-radius:999px",
      "background:rgba(250,35,59,0.94)", "color:#ffffff",
      "font:600 15px/1.2 -apple-system,BlinkMacSystemFont,'Segoe UI',sans-serif",
      "box-shadow:0 8px 22px rgba(0,0,0,0.35)", "cursor:pointer",
      "-webkit-user-select:none", "user-select:none"
    ].join(";");
    button.addEventListener("click", function (event) {
      event.preventDefault();
      event.stopPropagation();
      button.textContent = overlayLabel() + " …";
      buildSignInUrl().then(function (url) {
        if (!url) {
          button.textContent = String(navigator.language || "en").indexOf("zh") === 0
            ? "登录页打不开，请点重新加载"
            : "Sign-in unavailable, try Reload";
          return;
        }
        window.location.assign(url);
      });
    }, true);
    body.appendChild(button);
  }

  function refreshOverlay() {
    if (readToken()) {
      removeOverlay();
    } else {
      showOverlay();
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

  function post(payload) {
    var api = (typeof browser !== "undefined" && browser && browser.runtime) ? browser
      : (typeof chrome !== "undefined" && chrome && chrome.runtime ? chrome : null);
    if (!api || !api.runtime) {
      return;
    }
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

  /**
   * Apple's authorization service, when it has no popup to talk to, ends by navigating to
   * "<music.apple.com>#<base64 {cid,musicUserToken}>". Seeing that hash means the user really
   * did just sign in, so the app may close the screen without asking for a second tap.
   */
  function hashJustSignedIn() {
    var raw = String(location.hash || "").replace(/^#/, "");
    if (raw.length < 40) {
      return false;
    }
    try {
      return atob(raw).indexOf("musicUserToken") >= 0;
    } catch (e) {
      return false;
    }
  }

  function send() {
    var token = readToken();
    if (!token) {
      return;
    }
    post({
      token: token,
      interacted: interacted || hashJustSignedIn(),
      url: String(location.href || "")
    });
  }

  ["pointerdown", "touchstart", "keydown", "input"].forEach(function (eventName) {
    try {
      window.addEventListener(eventName, markInteraction, { capture: true, passive: true });
    } catch (e) {
      window.addEventListener(eventName, markInteraction, true);
    }
  });

  hookSignInPopup();
  refreshOverlay();

  send();
  window.setInterval(function () {
    send();
    refreshOverlay();
  }, 1500);
  window.addEventListener("focus", function () {
    send();
    refreshOverlay();
  }, false);
  document.addEventListener("visibilitychange", function () {
    send();
    refreshOverlay();
  }, false);
})();
