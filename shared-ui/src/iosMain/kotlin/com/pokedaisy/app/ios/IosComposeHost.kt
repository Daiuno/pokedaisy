package com.pokedaisy.app.ios

import androidx.compose.runtime.ExperimentalComposeApi
import androidx.compose.ui.platform.AccessibilitySyncOptions
import androidx.compose.ui.uikit.ComposeUIViewControllerConfiguration
import platform.Foundation.NSProcessInfo

/**
 * Every Compose host's settings. Info.plist leaves CADisableMinimumFrameDurationOnPhone out (60 Hz on ProMotion iPhones,
 * project.yml), so Compose's strict plist check is off: it throws on every device when that key is missing, and closed the
 * app at launch. Compose 1.7 otherwise exposes semantics only while accessibility services run: opted in for
 * XCUITest, not gameplay.
 */
@OptIn(ExperimentalComposeApi::class)
internal fun ComposeUIViewControllerConfiguration.configureHost() {
    enforceStrictPlistSanityCheck = false
    if (NSProcessInfo.processInfo.environment["POKEDAISY_UI_TEST"] == "1") {
        accessibilitySyncOptions = AccessibilitySyncOptions.Always(debugLogger = null)
    }
}
