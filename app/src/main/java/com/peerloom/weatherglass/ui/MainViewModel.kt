package com.peerloom.weatherglass.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.peerloom.weatherglass.data.Forecast
import com.peerloom.weatherglass.data.Locator
import com.peerloom.weatherglass.data.OpenMeteo
import com.peerloom.weatherglass.data.Place
import com.peerloom.weatherglass.data.Repo
import com.peerloom.weatherglass.data.Settings
import com.peerloom.weatherglass.widget.Widgets
import com.peerloom.weatherglass.work.RefreshWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class UiState(
    val places: List<Place> = emptyList(),
    val selected: Int = 0,
    val forecast: Forecast? = null,
    val refreshing: Boolean = false,
    val problem: Problem? = null,
    /** The person refused location: say so, whatever screen is open. */
    val locationRefused: Boolean = false,
    val settings: Settings,
    val searchResults: List<Place> = emptyList(),
    val searching: Boolean = false,
    val searchFailed: Boolean = false,
)

/** Why there is no new forecast. */
enum class Problem { LOCATION_OFF, NO_LOCATION, NO_FORECAST }

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = Repo(app)
    private val prefs = repo.prefs

    private val _state = MutableStateFlow(UiState(settings = prefs.settings))
    val state: StateFlow<UiState> = _state

    init {
        val places = prefs.places
        val sel = prefs.selected.coerceIn(0, (places.size - 1).coerceAtLeast(0))
        _state.update { it.copy(places = places, selected = sel, forecast = places.getOrNull(sel)?.let(repo.cache::load)) }
        RefreshWorker.schedule(app)
    }

    private val place get() = _state.value.places.getOrNull(_state.value.selected)

    /** The place the forecast is loading for. Another place can be picked meanwhile and loads at once. */
    private var loading: String? = null

    // Called on open and on pull-to-refresh. A forecast under 10 minutes old
    // is kept unless the user pulled to refresh.
    fun refresh(force: Boolean = false) {
        val p = place ?: return
        if (loading == p.key) return
        val cached = _state.value.forecast
        if (!force && cached != null && !cached.alertsFailed && cached.place == p && System.currentTimeMillis() - cached.fetchedAt < 10 * 60_000) return
        loading = p.key
        _state.update { it.copy(refreshing = true, problem = null) }
        viewModelScope.launch {
            var target = p
            try {
                if (p.isCurrent) {
                    Locator.locate(getApplication())?.let { loc ->
                        target = p.copy(lat = loc.latitude, lon = loc.longitude)
                        replacePlace(p, target)
                    }
                }
                if (!target.located) {
                    report(p, if (Locator.hasPermission(getApplication())) Problem.NO_LOCATION else Problem.LOCATION_OFF)
                    return@launch
                }
                val f = repo.refresh(target)
                show(target, f)
                Widgets.updateAll(getApplication())
            } catch (e: Exception) {
                report(p, Problem.NO_FORECAST)
                repo.cache.load(target)?.let { show(target, it) } // may have new warnings
            } finally {
                if (loading == p.key) {
                    loading = null
                    _state.update { it.copy(refreshing = false) }
                }
            }
        }
    }

    private fun report(p: Place, problem: Problem) {
        if (place?.key == p.key) _state.update { it.copy(problem = problem) }
    }

    private fun show(p: Place, f: Forecast) {
        // Alerts shown on screen count as seen, so the hourly check
        // does not send a notification for them later.
        if (p == place && !f.alertsFailed) prefs.markSeen(p, f.alerts)
        _state.update { if (it.places.getOrNull(it.selected) == p) it.copy(forecast = f) else it }
    }

    /** Keeps "My location" up to date while another place is on screen, because its warnings are checked too. */
    fun moveMyLocation() {
        val p = _state.value.places.firstOrNull { it.isCurrent } ?: return
        if (p == place) return // refresh does it
        viewModelScope.launch {
            Locator.locate(getApplication())?.let { replacePlace(p, p.copy(lat = it.latitude, lon = it.longitude)) }
        }
    }

    /** Opens the place a warning was sent for. */
    fun open(key: String) {
        val i = _state.value.places.indexOfFirst { it.key == key }
        if (i >= 0) select(i)
    }

    private fun replacePlace(old: Place, new: Place) {
        val list = _state.value.places.map { if (it == old) new else it }
        prefs.places = list
        _state.update { it.copy(places = list) }
    }

    fun select(i: Int) {
        prefs.selected = i
        val p = _state.value.places.getOrNull(i)
        loading = null
        _state.update { it.copy(selected = i, forecast = p?.let(repo.cache::load), refreshing = false, problem = null) }
        refresh()
        viewModelScope.launch { Widgets.updateAll(getApplication()) }
    }

    fun addPlace(p: Place) {
        val list = _state.value.places
        val existing = list.indexOfFirst { if (p.isCurrent) it.isCurrent else !it.isCurrent && it.lat == p.lat && it.lon == p.lon }
        if (existing >= 0) { select(existing); return }
        // My location always sits first.
        val newList = if (p.isCurrent) listOf(p) + list else list + p
        prefs.places = newList
        _state.update { it.copy(places = newList, searchResults = emptyList()) }
        select(newList.indexOf(p))
    }

    fun addCurrentLocation() = addPlace(Place("My location", 0.0, 0.0, isCurrent = true))

    fun locationRefused(refused: Boolean) = _state.update { it.copy(locationRefused = refused) }

    /** Back from Android's settings: go on if location was allowed there. */
    fun checkLocation() {
        if (_state.value.locationRefused && Locator.hasPermission(getApplication())) {
            locationRefused(false)
            addCurrentLocation()
        }
    }

    fun removePlace(i: Int) {
        val list = _state.value.places
        val p = list.getOrNull(i) ?: return
        repo.cache.drop(p)
        val newList = list.filterIndexed { idx, _ -> idx != i }
        prefs.places = newList
        val sel = _state.value.selected.let { if (it >= i) (it - 1).coerceAtLeast(0) else it }
        _state.update { it.copy(places = newList) }
        select(sel)
    }

    private var searchJob: Job? = null
    fun search(q: String) {
        searchJob?.cancel()
        if (q.trim().length < 2) { _state.update { it.copy(searchResults = emptyList(), searching = false, searchFailed = false) }; return }
        searchJob = viewModelScope.launch {
            delay(350)
            _state.update { it.copy(searching = true, searchFailed = false) }
            val r = withContext(Dispatchers.IO) { runCatching { OpenMeteo.search(q) } }
            _state.update { it.copy(searchResults = r.getOrDefault(emptyList()), searching = false, searchFailed = r.isFailure) }
        }
    }

    fun updateSettings(s: Settings) {
        val old = _state.value.settings
        val alertsTurnedOn = s.alerts && !old.alerts
        prefs.settings = s
        RefreshWorker.schedule(getApplication())
        _state.update { it.copy(settings = s) }
        viewModelScope.launch { Widgets.updateAll(getApplication()) }
        if (alertsTurnedOn) refresh(force = true)
    }
}
