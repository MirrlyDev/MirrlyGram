/*
 * This is the source code of exteraGram for Android, adapted for MirrlyGram V2.
 * Copyright @exteraGram, 2022-2026.
 */

@file:JvmName("ExteraServices")

package com.exteragram.messenger

import com.exteragram.messenger.plugins.PluginsConstants
import com.exteragram.messenger.plugins.PluginsController
import org.telegram.messenger.ApplicationLoader
import java.util.concurrent.atomic.AtomicBoolean

private val servicesStarted = AtomicBoolean(false)

fun startServices() {
    if (!servicesStarted.compareAndSet(false, true)) return
    com.exteragram.messenger.adblock.backend.AdBlockManager.preload()
    PluginsController.getInstance().init(pluginsSafeMode) {
        PluginsController.getInstance().executeOnAppEvent(PluginsConstants.APP_START)
        if (!ApplicationLoader.mainInterfacePaused) {
            PluginsController.getInstance().executeOnAppEvent(PluginsConstants.APP_RESUME)
        }
    }
}
