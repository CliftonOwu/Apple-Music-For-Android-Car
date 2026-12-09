package com.applemusicktv.ui.auth

/**
 * Injected into the Apple Music page when the sign-in screen runs on the system WebView.
 *
 * MusicKit signs in through `window.open()`, then waits for that popup to post the token
 * back. A plain `WebView` has multiple windows switched off, so `window.open()` returns
 * null and the tap looks like it did nothing at all - no error, no page change. Rather
 * than host a second window, this script opens the very same authorization page in the
 * current tab, where Apple's service falls back to redirecting to the referrer with the
 * token in the URL hash and MusicKit turns that hash into the `media-user-token` cookie
 * this screen already polls.
 *
 * The bundled Gecko build does the same thing from an extension; this is the WebView
 * equivalent and needs no bridge, because `evaluateJavascript` runs in the page itself.
 *
 * Kept in one place so the URL shape only has to be right once.
 */
internal const val SIGN_IN_PAGE_JS = """
(function () {
  "use strict";

  var host = String(location.host || "");
  // Only the player page: Apple's authorization page is its own host and must not get a
  // second copy of this button.
  if (host.indexOf("music.apple.com") < 0 || host.indexOf("authorize") >= 0) {
    return;
  }
  if (window.__amtvSignInInstalled) {
    if (window.__amtvSignInRefresh) {
      window.__amtvSignInRefresh();
    }
    return;
  }
  window.__amtvSignInInstalled = true;

  var SIGN_IN_HOST = "authorize.music.apple.com";
  var OVERLAY_ID = "__amtv-sign-in-button";
  var signInUrl = "";
  var buildFailed = false;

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

  // The player bundle embeds Apple's public "AMPWebPlay" developer token; it is what the
  // web player itself sends to the authorization service.
  function tokenFromText(text) {
    var found = String(text).match(/eyJ[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,}/g) || [];
    for (var i = 0; i < found.length; i++) {
      if (jwtPayload(found[i]).indexOf("AMPWebPlay") >= 0) {
        return found[i];
      }
    }
    return "";
  }

  function pageToken() {
    try {
      var kit = window.MusicKit;
      var instance = kit && kit.getInstance ? kit.getInstance() : null;
      var token = instance && instance.developerToken;
      if (!token && kit) {
        token = kit.developerToken;
      }
      return token ? String(token) : "";
    } catch (e) {
      return "";
    }
  }

  function bundleToken() {
    var sources = [];
    var scripts = document.querySelectorAll("script[src]");
    for (var i = 0; i < scripts.length && sources.length < 4; i++) {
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
          .then(function (text) { return tokenFromText(text); })
          .catch(function () { return ""; });
      });
    });
    return chain;
  }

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
      // Storage can be unavailable; the URL is cheap to rebuild.
    }
    var direct = pageToken();
    var start = direct ? Promise.resolve(direct) : bundleToken();
    return start.then(function (token) {
      if (!token) {
        buildFailed = true;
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
      // MusicKit sends the full current URL; Apple only compares origins before using it.
      var back = String(location.href || (location.origin + location.pathname));
      signInUrl = "https://" + SIGN_IN_HOST + "/woa?a=" + encodeURIComponent(info) +
        "&referrer=" + encodeURIComponent(back);
      try {
        window.sessionStorage.setItem("amtv.signInUrl", signInUrl);
      } catch (e) {
        // Non-fatal: this page keeps the URL in memory anyway.
      }
      return signInUrl;
    });
  }

  /*
   * Apple's authorization page, when it has no popup to answer to, comes back as
   * "<this page>#<base64 {cid,itre,musicUserToken}>". MusicKit normally parses that hash on
   * boot and writes the cookie itself; this does the same job directly so the token is not
   * lost if the player's own bootstrap is still running (or already ran).
   */
  function consumeHash() {
    var raw = String(location.hash || "").replace(/^#/, "");
    if (raw.length < 40) {
      return;
    }
    var decoded = "";
    try {
      decoded = atob(raw);
    } catch (e) {
      return;
    }
    if (decoded.indexOf("musicUserToken") < 0) {
      return;
    }
    var match = decoded.match(/"musicUserToken"\s*:\s*"([^"]+)"/);
    if (!match || !match[1]) {
      return;
    }
    try {
      document.cookie = "media-user-token=" + match[1] +
        "; path=/; max-age=2592000; SameSite=Lax";
    } catch (e) {
      // The poll below still finds it once MusicKit writes it.
    }
    try {
      history.replaceState(null, "", location.pathname + location.search);
    } catch (e) {
      // Leaving the hash in place is harmless.
    }
  }

  function hasAccount() {
    try {
      var kit = window.MusicKit;
      var instance = kit && kit.getInstance ? kit.getInstance() : null;
      if (instance && instance.musicUserToken) {
        return true;
      }
    } catch (e) {
      // Not configured yet.
    }
    var cookie = "";
    try {
      cookie = document.cookie || "";
    } catch (e) {
      cookie = "";
    }
    return cookie.indexOf("media-user-token=") >= 0;
  }

  function label() {
    var language = String(navigator.language || "en").toLowerCase();
    return language.indexOf("zh") === 0 ? "登录 Apple 账号" : "Sign in to Apple";
  }

  function setButtonText(text) {
    var node = document.getElementById(OVERLAY_ID);
    if (node) {
      node.textContent = text;
    }
  }

  function removeOverlay() {
    var node = document.getElementById(OVERLAY_ID);
    if (node && node.parentNode) {
      node.parentNode.removeChild(node);
    }
  }

  function showOverlay() {
    if (!document.body || document.getElementById(OVERLAY_ID)) {
      return;
    }
    var button = document.createElement("div");
    button.id = OVERLAY_ID;
    button.setAttribute("role", "button");
    button.textContent = label();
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
      window.__amtvSignIn();
    }, true);
    document.body.appendChild(button);
  }

  function refresh() {
    if (hasAccount()) {
      removeOverlay();
    } else {
      showOverlay();
    }
  }
  window.__amtvSignInRefresh = refresh;

  /*
   * A tap is a navigation started by the page itself, so Apple's service sees
   * music.apple.com as the referrer and knows where to send the token back to. That is
   * why the app does not load this URL itself.
   */
  window.__amtvSignIn = function () {
    if (buildFailed) {
      setButtonText(label() + "  ✕");
      return false;
    }
    setButtonText(label() + " …");
    buildSignInUrl().then(function (url) {
      if (!url) {
        setButtonText(String(navigator.language || "en").indexOf("zh") === 0
          ? "登录页打不开，请点重新加载"
          : "Sign-in unavailable, try Reload");
        return;
      }
      location.assign(url);
    });
    return true;
  };

  // The page's own 登录 button asks for a popup; load the same address in this tab instead.
  try {
    var originalOpen = window.open;
    window.open = function (url, target, features) {
      var href = url ? String(url) : "";
      if (href.indexOf(SIGN_IN_HOST) >= 0 || href.indexOf("/woa?") >= 0 ||
          href.indexOf("idmsa.apple.com") >= 0) {
        location.assign(href);
        return null;
      }
      return originalOpen ? originalOpen.call(window, url, target, features) : null;
    };
  } catch (e) {
    // Without the hook the button above still starts the same flow.
  }

  consumeHash();
  refresh();
  window.setInterval(refresh, 1500);
  window.addEventListener("focus", refresh, false);
  window.addEventListener("hashchange", consumeHash, false);
})();
"""
