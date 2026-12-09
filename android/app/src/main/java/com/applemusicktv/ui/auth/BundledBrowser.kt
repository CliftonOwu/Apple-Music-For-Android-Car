package com.applemusicktv.ui.auth

import android.content.Context
import android.content.Intent

/**
 * The browser that ships inside the APK, used only when the device has no usable system WebView.
 *
 * The regular build bundles GeckoView, which is why its APK is ~300 MB. The "SE" build ships no
 * engine at all: smaller APK, but sign-in only works where Android System WebView exists. Both
 * builds implement this, so the rest of the app never has to know which one it is running on.
 */
internal interface BundledBrowser {

    /** False when this APK carries no browser of its own. */
    val available: Boolean

    /** The screen that renders Apple's page on the bundled engine, or null when there is none. */
    fun intent(context: Context): Intent?
}
