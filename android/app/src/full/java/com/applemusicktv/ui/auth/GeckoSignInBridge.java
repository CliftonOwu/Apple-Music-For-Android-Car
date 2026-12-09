package com.applemusicktv.ui.auth;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONObject;
import org.mozilla.geckoview.GeckoResult;
import org.mozilla.geckoview.WebExtension;

/**
 * Receives the token from the bundled sign-in WebExtension.
 *
 * GeckoView 136 has no public JavaScript-evaluation API, so the page cannot be polled from
 * the embedding app. The extension runs a content script in the page instead and sends the
 * token here with runtime.sendNativeMessage. The Java implementation keeps the raw
 * GeckoResult signature from the GeckoView interface, which is awkward to override from
 * Kotlin.
 */
public final class GeckoSignInBridge implements WebExtension.MessageDelegate {
    public interface Listener {
        void onToken(@NonNull String token, boolean interacted);
    }

    private final Listener listener;

    public GeckoSignInBridge(@NonNull Listener listener) {
        this.listener = listener;
    }

    @Nullable
    @Override
    public GeckoResult onMessage(
            @NonNull String nativeApp,
            @NonNull Object message,
            @NonNull WebExtension.MessageSender sender
    ) {
        if (!(message instanceof JSONObject)) {
            return null;
        }
        JSONObject object = (JSONObject) message;
        String token = object.optString("token", "");
        if (!token.isEmpty()) {
            listener.onToken(token, object.optBoolean("interacted", false));
        }
        return null;
    }
}
