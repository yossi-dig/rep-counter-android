package com.digrobotics.repcounter

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * UI state exposed to Compose.
 * fluxWindow: last ~6s of flux samples for plot.
 * specWindow: last ~6s of spectrogram columns (each is FloatArray of dB).
 * squeezeMarkers / releaseMarkers: event times in seconds (current set only).
 */
data class UiState(
    val state: SetController.State = SetController.State.IDLE,
    val count: Int = 0,
    val remainingSec: Float = 30f,
    val cadenceRpm: Float = 0f,
    val consistencyStdSec: Float = 0f,
    val currentTimeSec: Float = 0f,
    val fluxWindow: List<StreamingDetector.FluxSample> = emptyList(),
    val specWindow: List<StreamingDetector.SpecColumn> = emptyList(),
    val squeezeMarkers: List<Float> = emptyList(),
    val releaseMarkers: List<Float> = emptyList(),
    val hasPermission: Boolean = false,
    val isRunning: Boolean = false,
    val profile: Profile = Profile(),
)

class RepCounterViewModel(app: Application) : AndroidViewModel(app) {

    private val _profile = MutableStateFlow(Profile())
    val profile: StateFlow<Profile> = _profile.asStateFlow()

    private val detector = StreamingDetector(_profile.value)
    private val controller = SetController(_profile.value)
    private val audio = AudioEngine(app.applicationContext, detector)

    private val _ui = MutableStateFlow(UiState(hasPermission = audio.hasPermission()))
    val ui: StateFlow<UiState> = _ui.asStateFlow()

    private val fluxWindow = ArrayDeque<StreamingDetector.FluxSample>()
    private val specWindow = ArrayDeque<StreamingDetector.SpecColumn>()
    private val WINDOW_SEC = 6f

    private var loopJob: Job? = null

    fun onPermissionResult(granted: Boolean) {
        _ui.update { it.copy(hasPermission = granted) }
        if (granted) start()
    }

    fun start() {
        if (_ui.value.isRunning) return
        audio.start()
        _ui.update { it.copy(isRunning = true) }
        loopJob = viewModelScope.launch(Dispatchers.Default) {
            while (true) {
                tickOnce()
                delay(33)  // ~30 Hz UI refresh
            }
        }
    }

    fun stop() {
        loopJob?.cancel(); loopJob = null
        audio.stop()
        _ui.update { it.copy(isRunning = false) }
    }

    fun resetCount() {
        controller.reset()
        fluxWindow.clear()
        specWindow.clear()
        _ui.update {
            it.copy(
                count = 0,
                state = SetController.State.IDLE,
                squeezeMarkers = emptyList(),
                releaseMarkers = emptyList(),
                fluxWindow = emptyList(),
                specWindow = emptyList(),
            )
        }
    }

    fun updateProfile(transform: (Profile) -> Profile) {
        val p = transform(_profile.value)
        _profile.value = p
        detector.updateProfile(p)
        controller.profile = p
    }

    override fun onCleared() {
        super.onCleared()
        stop()
    }

    private suspend fun tickOnce() = withContext(Dispatchers.Default) {
        // Drain detector outputs
        val events = detector.drainEvents()
        val newFlux = detector.drainFlux()
        val newSpec = detector.drainSpec()
        val now = detector.currentTime

        // Feed events to controller
        for (e in events) controller.handleEvent(e.timeSec, e.kind)
        controller.tick(now)

        // Maintain rolling windows
        fluxWindow.addAll(newFlux)
        specWindow.addAll(newSpec)
        val cutoff = now - WINDOW_SEC
        while (fluxWindow.isNotEmpty() && fluxWindow.first().timeSec < cutoff) fluxWindow.removeFirst()
        while (specWindow.isNotEmpty() && specWindow.first().timeSec < cutoff) specWindow.removeFirst()

        _ui.update {
            it.copy(
                state = controller.state,
                count = controller.count,
                remainingSec = controller.remaining(now),
                cadenceRpm = controller.cadenceRpm(),
                consistencyStdSec = controller.consistencyStdSec(),
                currentTimeSec = now,
                fluxWindow = fluxWindow.toList(),
                specWindow = specWindow.toList(),
                squeezeMarkers = controller.squeezeTimesSnapshot(),
                releaseMarkers = controller.releaseTimesSnapshot(),
                profile = _profile.value,
            )
        }
    }
}
