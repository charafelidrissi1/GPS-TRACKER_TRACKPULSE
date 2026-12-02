package com.trackpulse.app.ui.screens

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.trackpulse.app.data.ApiProvider
import com.trackpulse.app.data.CanReport
import com.trackpulse.app.data.DailyRow
import com.trackpulse.app.data.Device
import com.trackpulse.app.data.FleetRow
import com.trackpulse.app.data.FleetSummary
import com.trackpulse.app.data.HeatCell
import com.trackpulse.app.data.IdlePeriod
import com.trackpulse.app.data.Position
import com.trackpulse.app.data.ServiceLocator
import com.trackpulse.app.data.SpeedSegment
import com.trackpulse.app.data.Stop
import com.trackpulse.app.data.Trip
import com.trackpulse.app.data.safeCall
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId

enum class ReportTab(val label: String) {
    TRAVEL("Travel"), SUMMARY("Summary"), TRIPS("Trips"), STOPS("Stops"), SPEEDING("Speeding"),
    IDLE("Idle"), HEATMAP("Heatmap"), DAILY("Daily"), FLEET("Fleet"), CAN("CAN"), GPS("GPS Data")
}

class ReportsViewModel(val provider: ApiProvider) : ViewModel() {

    private val _devices = MutableStateFlow<List<Device>>(emptyList())
    val devices: StateFlow<List<Device>> = _devices.asStateFlow()

    private val _imei = MutableStateFlow<String?>(null)
    val imei: StateFlow<String?> = _imei.asStateFlow()

    //-shadow: UI uses ReportTab; keep a parallel enum via ordinal mapping
    private val _tab = MutableStateFlow(ReportTab.TRAVEL)
    val tab: StateFlow<ReportTab> = _tab.asStateFlow()

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _fromDays = MutableStateFlow("7")
    val fromDays: StateFlow<String> = _fromDays.asStateFlow()

    private val _toDays = MutableStateFlow("0")
    val toDays: StateFlow<String> = _toDays.asStateFlow()

    private val _summary = MutableStateFlow<FleetSummary?>(null)
    val summary: StateFlow<FleetSummary?> = _summary.asStateFlow()

    private val _trips = MutableStateFlow<List<Trip>>(emptyList())
    val trips: StateFlow<List<Trip>> = _trips.asStateFlow()

    private val _stops = MutableStateFlow<List<Stop>>(emptyList())
    val stops: StateFlow<List<Stop>> = _stops.asStateFlow()

    private val _speeding = MutableStateFlow<List<SpeedSegment>>(emptyList())
    val speeding: StateFlow<List<SpeedSegment>> = _speeding.asStateFlow()

    private val _idle = MutableStateFlow<List<IdlePeriod>>(emptyList())
    val idle: StateFlow<List<IdlePeriod>> = _idle.asStateFlow()

    private val _heat = MutableStateFlow<List<HeatCell>>(emptyList())
    val heat: StateFlow<List<HeatCell>> = _heat.asStateFlow()

    private val _daily = MutableStateFlow<List<DailyRow>>(emptyList())
    val daily: StateFlow<List<DailyRow>> = _daily.asStateFlow()

    private val _fleet = MutableStateFlow<List<FleetRow>>(emptyList())
    val fleet: StateFlow<List<FleetRow>> = _fleet.asStateFlow()

    private val _can = MutableStateFlow<CanReport?>(null)
    val can: StateFlow<CanReport?> = _can.asStateFlow()

    private val _positions = MutableStateFlow<List<Position>>(emptyList())
    val positions: StateFlow<List<Position>> = _positions.asStateFlow()

    private val _travelFleet = MutableStateFlow<List<FleetRow>>(emptyList())
    val travelFleet: StateFlow<List<FleetRow>> = _travelFleet.asStateFlow()

    private val _travelDetails = MutableStateFlow<Map<String, FleetSummary>>(emptyMap())
    val travelDetails: StateFlow<Map<String, FleetSummary>> = _travelDetails.asStateFlow()

    private val _travelLoading = MutableStateFlow(false)
    val travelLoading: StateFlow<Boolean> = _travelLoading.asStateFlow()

    private val _timelinePoints = MutableStateFlow<List<Position>>(emptyList())
    val timelinePoints: StateFlow<List<Position>> = _timelinePoints.asStateFlow()

    private val _timelineImei = MutableStateFlow<String?>(null)
    val timelineImei: StateFlow<String?> = _timelineImei.asStateFlow()

    private val _timelineLoading = MutableStateFlow(false)
    val timelineLoading: StateFlow<Boolean> = _timelineLoading.asStateFlow()

    private var serverUrl = ""
    private var attached = false
    private var loadJob: Job? = null

    fun attach(url: String) {
        serverUrl = url
        if (!attached && url.isNotBlank()) {
            attached = true
            reload()
        }
    }

    fun setImei(v: String?) {
        _imei.value = v
        reload()
    }

    fun setFromDays(v: String) {
        _fromDays.value = v.filter { it.isDigit() }.take(4)
    }

    fun setToDays(v: String) {
        _toDays.value = v.filter { it.isDigit() }.take(4)
    }

    fun useLast24h() {
        _fromDays.value = "1"
        _toDays.value = "0"
        reload()
    }

    fun useLast7d() {
        _fromDays.value = "7"
        _toDays.value = "0"
        reload()
    }

    fun useToday() {
        _fromDays.value = "1"
        _toDays.value = "0"
        reload()
    }

    fun useYesterday() {
        _fromDays.value = "2"
        _toDays.value = "1"
        reload()
    }

    fun useThisWeek() {
        _fromDays.value = "7"
        _toDays.value = "0"
        reload()
    }

    fun setTab(t: ReportTab) {
        _tab.value = t
        reload()
    }

    fun clearError() {
        _error.value = null
    }

    private fun range(): Pair<Long?, Long?> {
        val zone = ZoneId.systemDefault()
        val fromDays = _fromDays.value.toLongOrNull()
        val toDays = _toDays.value.toLongOrNull()
        val from = fromDays?.let {
            LocalDate.now().minusDays(it).atStartOfDay(zone).toInstant().toEpochMilli()
        }
        val to = toDays?.let {
            LocalDate.now().minusDays(it).plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1
        }
        return from to to
    }

    fun reload() {
        if (serverUrl.isBlank()) return
        // Drop stale tab loads when the user switches tabs quickly.
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _loading.value = true
            _error.value = null
            try {
                // Device list is retried on every reload until it succeeds, so a
                // single transient failure can never wedge the screen empty.
                if (_devices.value.isEmpty()) {
                    val dev = safeCall(provider, { it.devices() }, serverUrl).getOrNull()
                    if (dev != null) {
                        _devices.value = dev.devices
                        if (_imei.value == null) _imei.value = dev.devices.firstOrNull()?.imei
                    }
                }
                val (from, to) = range()
                val current = _tab.value
                when (current) {
                    ReportTab.TRAVEL -> {
                        _travelLoading.value = true
                        try {
                            val fleetRows = safeCall(
                                provider, { it.fleet(from, to) }, serverUrl
                            ).getOrThrow().fleet
                            _travelFleet.value = fleetRows
                            // Concurrent per-device summaries (best-effort per device).
                            val pairs = fleetRows.map { row ->
                                async {
                                    val s = safeCall(
                                        provider, { it.summary(row.imei, from, to) }, serverUrl
                                    ).getOrNull()
                                    row.imei to s
                                }
                            }.awaitAll()
                                .filter { it.second != null }
                                .associate { it.first to it.second!! }
                            _travelDetails.value = pairs
                        } finally {
                            _travelLoading.value = false
                        }
                    }
                    ReportTab.SUMMARY -> {
                        val id = _imei.value ?: throw IllegalStateException("No devices found — tap Reload to retry.")
                        _summary.value = safeCall(
                            provider, { it.summary(id, from, to) }, serverUrl
                        ).getOrThrow()
                    }
                    ReportTab.TRIPS -> {
                        val id = _imei.value ?: throw IllegalStateException("No devices found — tap Reload to retry.")
                        _trips.value = safeCall(
                            provider, { it.trips(id, from, to) }, serverUrl
                        ).getOrThrow().trips
                    }
                    ReportTab.STOPS -> {
                        val id = _imei.value ?: throw IllegalStateException("No devices found — tap Reload to retry.")
                        _stops.value = safeCall(
                            provider, { it.stops(id, from, to) }, serverUrl
                        ).getOrThrow().stops
                    }
                    ReportTab.SPEEDING -> {
                        val id = _imei.value ?: throw IllegalStateException("No devices found — tap Reload to retry.")
                        _speeding.value = safeCall(
                            provider, { it.speeding(id, from, to) }, serverUrl
                        ).getOrThrow().segments
                    }
                    ReportTab.IDLE -> {
                        val id = _imei.value ?: throw IllegalStateException("No devices found — tap Reload to retry.")
                        _idle.value = safeCall(
                            provider, { it.idle(id, from, to) }, serverUrl
                        ).getOrThrow().periods
                    }
                    ReportTab.HEATMAP -> {
                        _heat.value = safeCall(
                            provider, { it.heatmap(_imei.value, from, to) }, serverUrl
                        ).getOrThrow().cells
                    }
                    ReportTab.DAILY -> {
                        val id = _imei.value ?: throw IllegalStateException("No devices found — tap Reload to retry.")
                        _daily.value = safeCall(
                            provider, { it.daily(id, from, to) }, serverUrl
                        ).getOrThrow().daily
                    }
                    ReportTab.FLEET -> {
                        _fleet.value = safeCall(
                            provider, { it.fleet(from, to) }, serverUrl
                        ).getOrThrow().fleet
                    }
                    ReportTab.CAN -> {
                        val id = _imei.value ?: throw IllegalStateException("No devices found — tap Reload to retry.")
                        _can.value = safeCall(
                            provider, { it.can(id, from, to) }, serverUrl
                        ).getOrNull()
                    }
                    ReportTab.GPS -> {
                        val id = _imei.value ?: throw IllegalStateException("No devices found — tap Reload to retry.")
                        _positions.value = safeCall(
                            provider, { it.tracks(id, from, to, limit = 2000) }, serverUrl
                        ).getOrThrow().positions
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _error.value = e.message
            } finally {
                _loading.value = false
                _travelLoading.value = false
            }
        }
    }

    fun loadTimeline(imei: String) {
        if (_timelineImei.value == imei && _timelinePoints.value.isNotEmpty()) return
        _timelineImei.value = imei
        _timelineLoading.value = true
        viewModelScope.launch {
            try {
                val (from, to) = range()
                _timelinePoints.value = safeCall(
                    provider, { it.tracks(imei, from, to, limit = 2000) }, serverUrl
                ).getOrNull()?.positions ?: emptyList()
            } finally {
                _timelineLoading.value = false
            }
        }
    }

    /** Downloads the CSV for the active tab (per-endpoint format=csv). */
    suspend fun exportCsv(): ByteArray? {
        if (serverUrl.isBlank()) return null
        val (from, to) = range()
        return try {
            val current = _tab.value
            val api = provider.apiFor(ApiProvider.normalizeServerUrl(serverUrl))
            val response = when (current) {
                ReportTab.TRAVEL -> api.fleetCsv(from, to)
                ReportTab.FLEET -> api.fleetCsv(from, to)
                ReportTab.TRIPS -> {
                    val id = _imei.value ?: return null
                    api.tripsCsv(id, from, to)
                }
                ReportTab.STOPS -> {
                    val id = _imei.value ?: return null
                    api.stopsCsv(id, from, to)
                }
                ReportTab.DAILY -> {
                    val id = _imei.value ?: return null
                    api.dailyCsv(id, from, to)
                }
                ReportTab.SPEEDING -> {
                    val id = _imei.value ?: return null
                    api.speedingCsv(id, from, to)
                }
                ReportTab.IDLE -> {
                    val id = _imei.value ?: return null
                    api.idleCsv(id, from, to)
                }
                ReportTab.HEATMAP -> api.heatmapCsv(_imei.value, from, to)
                ReportTab.CAN -> {
                    val id = _imei.value ?: return null
                    api.canCsv(id, from, to)
                }
                ReportTab.GPS -> {
                    val id = _imei.value ?: return null
                    api.tracksCsv(id, from, to)
                }
                else -> {
                    val id = _imei.value ?: return null
                    api.summaryCsv(id, from, to)
                }
            }
            if (response.isSuccessful) response.body()?.bytes() else null
        } catch (_: Exception) {
            null
        }
    }
}

object ReportsVmFactory : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        val provider = ServiceLocator.provider ?: error("ServiceLocator not initialized")
        return ReportsViewModel(provider) as T
    }
}
