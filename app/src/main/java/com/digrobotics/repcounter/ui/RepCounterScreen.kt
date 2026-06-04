package com.digrobotics.repcounter.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.digrobotics.repcounter.Profile
import com.digrobotics.repcounter.SetController
import com.digrobotics.repcounter.UiState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RepCounterScreen(
    state: UiState,
    onReset: () -> Unit,
    onProfileChange: ((Profile) -> Profile) -> Unit,
    onSaveRecording: () -> Unit,
    onClearSaveStatus: () -> Unit,
) {
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(state.saveStatus) {
        val msg = state.saveStatus
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            onClearSaveStatus()
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        containerColor = Color(0xFF0A0A0A),
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 12.dp)
                .padding(top = 32.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            StatsRow(state)
            SpectrogramPanel(state)
            FluxPanel(state)
            CalibrationPanel(state.profile, onProfileChange)
            ActionRow(onReset = onReset, onSaveRecording = onSaveRecording)
        }
    }
}

@Composable
private fun StatsRow(state: UiState) {
    Surface(
        Modifier.fillMaxWidth(),
        color = Color(0xFF161616),
        shape = RoundedCornerShape(12.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StatCell(state.count.toString(), "reps", big = true)
            StatCell(
                "%4.1fs".format(state.remainingSec),
                "auto-stop in",
                medium = true,
            )
            StatCell(
                if (state.cadenceRpm > 0f) "%.0f".format(state.cadenceRpm) else "—",
                "rpm",
                medium = true,
            )
            StatCell(
                if (state.consistencyStdSec > 0f) "σ=%.2fs".format(state.consistencyStdSec) else "σ=—",
                "consistency",
            )
            StatusBadge(state.state)
        }
    }
}

@Composable
private fun StatCell(value: String, label: String, big: Boolean = false, medium: Boolean = false) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            value,
            fontSize = if (big) 56.sp else if (medium) 22.sp else 18.sp,
            fontWeight = FontWeight.Medium,
            color = Color(0xFFEFEFEF),
        )
        Spacer(Modifier.height(2.dp))
        Text(label, fontSize = 10.sp, color = Color(0xFF888888))
    }
}

@Composable
private fun StatusBadge(state: SetController.State) {
    val (text, color) = when (state) {
        SetController.State.IDLE -> "IDLE" to Color(0xFF888888)
        SetController.State.COUNTING -> "REC" to Color(0xFFE24B4A)
        SetController.State.DONE -> "DONE" to Color(0xFFFAC775)
    }
    Surface(
        color = color.copy(alpha = 0.15f),
        shape = RoundedCornerShape(8.dp),
    ) {
        Text(
            text,
            Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            fontSize = 12.sp, fontWeight = FontWeight.Medium, color = color,
        )
    }
}

@Composable
private fun SpectrogramPanel(state: UiState) {
    Surface(
        Modifier.fillMaxWidth(),
        color = Color(0xFF050505),
        shape = RoundedCornerShape(10.dp),
    ) {
        Column(Modifier.padding(10.dp)) {
            Text("spectrogram · 0–10 kHz · last 6s",
                fontSize = 10.sp, color = Color(0xFF888888))
            Spacer(Modifier.height(6.dp))
            SpectrogramView(
                spec = state.specWindow,
                currentTime = state.currentTimeSec,
                squeezeBand = state.profile.squeezeBandLo to state.profile.squeezeBandHi,
                releaseBand = state.profile.releaseBandLo to state.profile.releaseBandHi,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(140.dp)
                    .clip(RoundedCornerShape(6.dp)),
            )
        }
    }
}

@Composable
private fun FluxPanel(state: UiState) {
    Surface(
        Modifier.fillMaxWidth(),
        color = Color(0xFF050505),
        shape = RoundedCornerShape(10.dp),
    ) {
        Column(Modifier.padding(10.dp)) {
            Text(
                "flux + threshold · squeezes ▼ red · releases ▲ blue",
                fontSize = 10.sp, color = Color(0xFF888888),
            )
            Spacer(Modifier.height(6.dp))
            FluxTimelineView(
                flux = state.fluxWindow,
                squeezeMarkers = state.squeezeMarkers,
                releaseMarkers = state.releaseMarkers,
                currentTime = state.currentTimeSec,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(130.dp)
                    .clip(RoundedCornerShape(6.dp)),
            )
        }
    }
}

@Composable
private fun CalibrationPanel(profile: Profile, onChange: ((Profile) -> Profile) -> Unit) {
    Surface(
        Modifier.fillMaxWidth(),
        color = Color(0xFF161616),
        shape = RoundedCornerShape(10.dp),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Text("Calibration", fontSize = 12.sp, color = Color(0xFFCCCCCC),
                fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(4.dp))
            SliderRow(
                label = "squeeze band low",
                value = profile.squeezeBandLo,
                range = 200f..8000f, step = 50f, suffix = "Hz",
                onChange = { v -> onChange { it.copy(squeezeBandLo = v) } },
            )
            SliderRow(
                label = "squeeze band high",
                value = profile.squeezeBandHi,
                range = 1000f..16000f, step = 100f, suffix = "Hz",
                onChange = { v -> onChange { it.copy(squeezeBandHi = v) } },
            )
            SliderRow(
                label = "sensitivity (k·MAD)",
                value = profile.sqKMad,
                range = 1.5f..6f, step = 0.1f, suffix = "",
                onChange = { v -> onChange { it.copy(sqKMad = v) } },
                decimals = 1,
            )
            SliderRow(
                label = "refractory",
                value = profile.sqRefractorySec,
                range = 0.10f..1.50f, step = 0.01f, suffix = "s",
                onChange = { v -> onChange { it.copy(sqRefractorySec = v) } },
                decimals = 2,
            )
            SliderRow(
                label = "set timeout",
                value = profile.setTimeoutSec,
                range = 5f..120f, step = 1f, suffix = "s",
                onChange = { v -> onChange { it.copy(setTimeoutSec = v) } },
            )
            SliderRow(
                label = "quiet timeout",
                value = profile.quietTimeoutSec,
                range = 1f..15f, step = 0.5f, suffix = "s",
                onChange = { v -> onChange { it.copy(quietTimeoutSec = v) } },
                decimals = 1,
            )
        }
    }
}

@Composable
private fun SliderRow(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    step: Float,
    suffix: String,
    onChange: (Float) -> Unit,
    decimals: Int = 0,
) {
    val steps = ((range.endInclusive - range.start) / step).toInt() - 1
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            fontSize = 12.sp, color = Color(0xFFAAAAAA),
            modifier = Modifier.width(150.dp),
        )
        Slider(
            value = value.coerceIn(range),
            onValueChange = onChange,
            valueRange = range,
            steps = steps.coerceAtLeast(0),
            modifier = Modifier.weight(1f),
            colors = SliderDefaults.colors(
                activeTrackColor = Color(0xFF1D9E75),
                thumbColor = Color(0xFFEFEFEF),
            ),
        )
        Text(
            "%.${decimals}f%s".format(value, if (suffix.isNotEmpty()) " $suffix" else ""),
            fontSize = 12.sp, color = Color(0xFFEFEFEF),
            modifier = Modifier.width(80.dp),
        )
    }
}

@Composable
private fun ActionRow(onReset: () -> Unit, onSaveRecording: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(top = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OutlinedButton(
            onClick = onReset,
            modifier = Modifier.weight(1f),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFEFEFEF)),
        ) { Text("Reset count") }
        Button(
            onClick = onSaveRecording,
            modifier = Modifier.weight(1f),
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1D9E75)),
        ) { Text("Save & share") }
    }
}
