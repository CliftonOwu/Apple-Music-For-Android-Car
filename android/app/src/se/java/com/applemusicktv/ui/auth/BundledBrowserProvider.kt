package com.applemusicktv.ui.auth

import android.content.Context
import android.content.Intent

/**
 * The "SE" build ships no browser engine: the APK stays small, but a device whose system image
 * has no Android System WebView cannot render Apple's sign-in page at all. The screen says so
 * instead of closing by itself.
 */
internal object BundledBrowserProvider : BundledBrowser {

    override val available: Boolean = false

    override fun intent(context: Context): Intent? = null
}
