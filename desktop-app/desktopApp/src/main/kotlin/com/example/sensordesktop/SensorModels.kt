package com.example.sensordesktop

data class DataPoint(val time: Double, val value: Double)

enum class ConnectionPhase { DISCONNECTED, SEARCHING, CONNECTED }

data class AxisRange(
    val xFrom: Double? = null,
    val xTo: Double? = null,
    val xStep: Double? = null,
    val yFrom: Double? = null,
    val yTo: Double? = null,
    val yStep: Double? = null,
)

data class RelayAutomation(
    val onAtMm: Double? = null,
    val offAtMm: Double? = null,
    val displacementIndex: Int = 0,
    val repeat: Boolean = false,
)

data class SensorSettings(
    val maxPressure: Double = 250.0,
    val maxDisplacementMm: Double = 570.0,
    val pistonDiameterMm: Double = 63.0,
    val rodDiameterMm: Double = 40.0,
    val sampleIntervalMs: Int = 100,
    // Исходные диапазоны из DataWindow.setupChart() старого проекта Sensor.
    val axes: List<AxisRange> = listOf(
        AxisRange(0.0, 10.0, 1.0, -0.1, 0.6, 0.2),
        AxisRange(0.0, 10.0, 1.0, -0.1, 0.6, 0.2),
        AxisRange(0.0, 10.0, 1.0, -0.1, 0.1, 0.05),
        AxisRange(0.0, 10.0, 1.0, 0.0, 1.0, 0.2),
        AxisRange(0.0, 10.0, 1.0, 0.0, 250.0, 50.0),
    ),
    val relayAutomation: List<RelayAutomation> = listOf(
        RelayAutomation(displacementIndex = 0),
        RelayAutomation(displacementIndex = 1),
    ),
)

data class SensorHistory(
    val pressures: List<List<DataPoint>> = List(5) { emptyList() },
    val speeds: List<List<DataPoint>> = List(2) { emptyList() },
    val displacements: List<List<DataPoint>> = List(2) { emptyList() },
    val phi: List<DataPoint> = emptyList(),
    val flows: List<List<DataPoint>> = List(3) { emptyList() },
    val relayStates: List<Pair<Double, List<Boolean>>> = emptyList(),
)

data class DashboardState(
    val connection: ConnectionPhase = ConnectionPhase.DISCONNECTED,
    val connectionText: String = "Не подключено",
    val portName: String? = null,
    val running: Boolean = false,
    val elapsedSeconds: Double = 0.0,
    val pressures: List<Double> = List(5) { 0.0 },
    val speeds: List<Double> = List(2) { 0.0 },
    val displacements: List<Double> = List(2) { 0.0 },
    val phi: Double = 0.0,
    val flows: List<Double> = List(3) { 0.0 }, // Q1, Q2, Qобщ
    val relays: List<Boolean> = List(4) { false },
    val history: SensorHistory = SensorHistory(),
    val settings: SensorSettings = SensorSettings(),
    val message: String? = null,
    val exportInProgress: Boolean = false,
    val exportResult: String? = null,
)

sealed interface SensorPacket {
    data class Pressure(val values: List<Double>) : SensorPacket
    data class Speed(val first: Double, val second: Double) : SensorPacket
    data class Displacement(val first: Double, val second: Double) : SensorPacket
    data class Relay(val index: Int, val enabled: Boolean) : SensorPacket
    data class Relays(val states: List<Boolean>) : SensorPacket
    data class Interval(val milliseconds: Int) : SensorPacket
}
