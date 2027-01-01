package com.phonepilot.android.ui

/**
 * Root-only controls are shown when Root is actually available, or when the user explicitly opts
 * into seeing them in advanced settings (so a Root grant can still be requested on a fresh
 * device). Without either, the no-Root UI stays free of Root authorization and LSPosed controls.
 */
fun shouldShowRootUi(rootGranted: Boolean, showRootFeatures: Boolean): Boolean =
    rootGranted || showRootFeatures
