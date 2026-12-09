package com.applemusicktv.ui.auth

import android.content.Context
import android.content.Intent

/** This build carries GeckoView, so sign-in works even without a system WebView. */
internal object BundledBrowserProvider : BundledBrowser {

    override val available: Boolean = true

    override fun intent(context: Context): Intent =
        Intent(context, AppleGeckoSignInActivity::class.java)
}
