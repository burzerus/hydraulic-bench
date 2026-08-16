package com.example.sensordesktop

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowState
import androidx.compose.ui.window.application

fun main() = application {
    val controller = remember { SensorController() }
    DisposableEffect(Unit) { onDispose(controller::close) }
    Window(
        onCloseRequest = ::exitApplication,
        title = "Гидравлический стенд",
        state = WindowState(
            placement = WindowPlacement.Maximized,
            size = DpSize(1440.dp, 900.dp),
        ),
    ) {
        SensorDesktopApp(controller)
    }
}
