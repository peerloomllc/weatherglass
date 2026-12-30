package com.peerloom.weatherglass.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableIntStateOf
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.peerloom.weatherglass.skin.Skins
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()

    // Counts openings, so the opening animation plays once per opening. It
    // moves on when the app goes to the background, so the screen is already
    // set to animate when it comes back and the finished icon never flashes
    // first.
    private var opens by mutableIntStateOf(1)

    // Whether the app is on screen. Android can still redraw a hidden app,
    // and the animation must not play (and count as played) out of sight.
    private var onScreen by mutableStateOf(false)

    override fun onStart() {
        super.onStart()
        onScreen = true
    }

    override fun onStop() {
        super.onStop()
        onScreen = false
        opens++
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // A tap on a warning opens its place, but not again when the screen
        // turns or the app comes back from the list of recent apps.
        if (savedInstanceState == null && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) {
            intent.getStringExtra(PLACE)?.let(vm::open)
        }
        // Refresh whenever the app comes to the front. The view model skips
        // the network if the forecast is under 10 minutes old.
        lifecycleScope.launch { repeatOnLifecycle(Lifecycle.State.STARTED) { vm.checkLocation(); vm.refresh(); vm.moveMyLocation() } }
        setContent {
            val state by vm.state.collectAsStateWithLifecycle()
            val skin = Skins.byId(state.settings.skin)
            val lk = Look(skin, skin.palette(isSystemInDarkTheme()))
            val darkBg = Color(lk.p.bgTop).luminance() < 0.5f
            LaunchedEffect(darkBg) {
                val bar = if (darkBg) SystemBarStyle.dark(Color.Transparent.toArgb())
                else SystemBarStyle.light(Color.Transparent.toArgb(), Color.Transparent.toArgb())
                enableEdgeToEdge(bar, bar)
            }
            val askLocation = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
                if (ok) vm.addCurrentLocation() else vm.locationRefused(true)
            }
            val askNotify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
            // Alerts are on by default, so ask for notifications once, right
            // after the first place is added. Never again after that.
            val hasPlace = state.places.isNotEmpty()
            LaunchedEffect(hasPlace) {
                val prefs = getSharedPreferences("weatherglass", MODE_PRIVATE)
                if (hasPlace && state.settings.alerts && !prefs.getBoolean("askedNotify", false) &&
                    checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                ) {
                    prefs.edit().putBoolean("askedNotify", true).apply()
                    askNotify.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
            CompositionLocalProvider(LocalLook provides lk) {
                WeatherScreen(
                    state = state,
                    openKey = if (onScreen) opens else null,
                    onRefresh = { vm.refresh(force = true) },
                    onSelect = vm::select,
                    onRemove = vm::removePlace,
                    onAdd = vm::addPlace,
                    onUseLocation = {
                        if (com.peerloom.weatherglass.data.Locator.hasPermission(this)) vm.addCurrentLocation()
                        else askLocation.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
                    },
                    onLocationClosed = { vm.locationRefused(false) },
                    onSearch = vm::search,
                    onSettings = { s ->
                        val old = state.settings
                        val turnedOn = (s.alerts && !old.alerts) || (s.freezeAlert && !old.freezeAlert) ||
                            (s.rainSoonAlert && !old.rainSoonAlert)
                        if (turnedOn && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                            askNotify.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                        vm.updateSettings(s)
                    },
                )
            }
        }
    }

    companion object {
        /** The [com.peerloom.weatherglass.data.Place.key] to open. */
        const val PLACE = "place"
    }
}
