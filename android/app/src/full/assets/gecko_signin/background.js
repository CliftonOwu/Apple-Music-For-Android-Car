/*
 * Background half of the sign-in bridge.
 *
 * The content script can see document.cookie and localStorage, but not HttpOnly cookies.
 * The cookies API can see those, so this script asks Gecko for the cookies that would be
 * sent to the Apple Music origins and forwards media-user-token to the app.
 */
(function () {
  "use strict";

  function acceptable(raw) {
    if (!raw) {
      return "";
    }
    var value = String(raw);
    try {
      value = decodeURIComponent(value.replace(/\+/g, "%2B"));
    } catch (e) {
      // Keep the undecoded value; the app validates it again.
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

  function send(token, interacted) {
    if (!token) {
      return;
    }
    try {
      var result = browser.runtime.sendNativeMessage("browser", {
        token: token,
        interacted: !!interacted,
        url: ""
      });
      if (result && typeof result.catch === "function") {
        result.catch(function () {});
      }
    } catch (e) {
      // The app may not have attached its message delegate yet; the next poll retries.
    }
  }

  function fromCookies(cookies) {
    if (!cookies || !cookies.length) {
      return "";
    }
    var i;
    for (i = 0; i < cookies.length; i++) {
      if (cookies[i].name === "media-user-token") {
        var exact = acceptable(cookies[i].value);
        if (exact) {
          return exact;
        }
      }
    }
    for (i = 0; i < cookies.length; i++) {
      if (cookies[i].name.toLowerCase().indexOf("user-token") >= 0) {
        var candidate = acceptable(cookies[i].value);
        if (candidate) {
          return candidate;
        }
      }
    }
    return "";
  }

  function scanCookies() {
    var urls = [
      "https://music.apple.com/",
      "https://beta.music.apple.com/"
    ];
    urls.forEach(function (url) {
      try {
        browser.cookies.getAll({ url: url }).then(function (cookies) {
          send(fromCookies(cookies), false);
        }).catch(function () {});
      } catch (e) {
        // Older engines without the cookies API keep the content-script path working.
      }
    });
  }

  scanCookies();
  window.setInterval(scanCookies, 2000);

  try {
    browser.runtime.onMessage.addListener(function (message) {
      if (message && message.token) {
        send(acceptable(message.token), message.interacted);
      }
    });
  } catch (e) {
    // No message channel; the cookie poll above is still enough.
  }
})();
