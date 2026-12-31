package com.peerloom.weatherglass

import android.app.Application
import android.content.res.Configuration
import com.peerloom.weatherglass.widget.Widgets
import com.peerloom.weatherglass.work.RefreshWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class App : Application() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var fontScale = 0f
    private var nightMode = 0

    override fun onCreate() {
        super.onCreate()
        fontScale = resources.configuration.fontScale
        nightMode = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        RefreshWorker.createChannel(this)
        RefreshWorker.watchFontScale(this)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val newScale = newConfig.fontScale
        val newNight = newConfig.uiMode and Configuration.UI_MODE_NIGHT_MASK
        if (newScale == fontScale && newNight == nightMode) return
        fontScale = newScale
        nightMode = newNight
        if (Widgets.placed(this)) scope.launch { Widgets.updateAll(this@App) }
    }
}
