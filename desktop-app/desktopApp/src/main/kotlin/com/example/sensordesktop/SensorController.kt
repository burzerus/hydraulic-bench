package com.example.sensordesktop

import com.fazecast.jSerialComm.SerialPort
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import java.nio.charset.StandardCharsets
import java.util.Properties
import java.io.File
import kotlin.math.PI
import kotlin.math.abs

@OptIn(FlowPreview::class)
class SensorController {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val writeLock = Any()
    private val _state = MutableStateFlow(DashboardState())
    // Ограничиваем перерисовку Compose примерно 30 кадрами/с, даже если ESP32
    // присылает три пакета каждые 5–10 мс.
    val state: StateFlow<DashboardState> = _state
        .sample(33L)
        .stateIn(scope, SharingStarted.Eagerly, _state.value)

    private var serialPort: SerialPort? = null
    private var connectJob: Job? = null
    private var readJob: Job? = null
    private var startedAtMs = 0L
    private var accumulatedMs = 0L
    private val automationArmed = BooleanArray(2)
    private val automationPrevious = DoubleArray(2) { Double.NaN }

    fun connect() {
        if (_state.value.connection != ConnectionPhase.DISCONNECTED) return
        connectJob = scope.launch {
            _state.update { it.copy(connection = ConnectionPhase.SEARCHING, connectionText = "Поиск ESP32…", message = null) }
            val ports = SerialPort.getCommPorts().toList()
            if (ports.isEmpty()) {
                _state.update { it.copy(connection = ConnectionPhase.DISCONNECTED, connectionText = "COM-порты не найдены") }
                return@launch
            }

            val candidates = coroutineScope { ports.map { async { probe(it) } }.awaitAll().filterNotNull() }
            val selected = candidates.firstOrNull()
            candidates.drop(1).forEach { if (it.isOpen) it.closePort() }
            if (selected == null) {
                _state.update { it.copy(connection = ConnectionPhase.DISCONNECTED, connectionText = "ESP32 не найден") }
                return@launch
            }

            serialPort = selected
            // После подключения контроллер гарантированно находится в режиме ожидания.
            write(Esp32Protocol.command(0x00))
            _state.update {
                it.copy(
                    connection = ConnectionPhase.CONNECTED,
                    connectionText = "Подключено · ${selected.systemPortName}",
                    portName = selected.systemPortName,
                    running = false,
                )
            }
            startReader(selected)
        }
    }

    private fun probe(port: SerialPort): SerialPort? = try {
        port.setComPortParameters(115200, 8, SerialPort.ONE_STOP_BIT, SerialPort.NO_PARITY)
        port.setComPortTimeouts(SerialPort.TIMEOUT_NONBLOCKING, 0, 0)
        if (!port.openPort()) return null
        val input = port.inputStream
        while (input.available() > 0) input.read()
        port.writeBytes(Esp32Protocol.handshake, Esp32Protocol.handshake.size)
        if (Esp32Protocol.waitForSignature(input, port)) port else {
            port.closePort()
            null
        }
    } catch (_: Exception) {
        if (port.isOpen) port.closePort()
        null
    }

    fun disconnect() {
        connectJob?.cancel()
        if (_state.value.connection == ConnectionPhase.CONNECTED) {
            stop()
            repeat(4) { sendRelay(it, false, enforceInterlock = false) }
        }
        readJob?.cancel()
        serialPort?.let { if (it.isOpen) it.closePort() }
        serialPort = null
        _state.update {
            it.copy(
                connection = ConnectionPhase.DISCONNECTED,
                connectionText = "Отключено",
                portName = null,
                running = false,
                relays = List(4) { false },
            )
        }
    }

    fun toggleRunning() {
        if (_state.value.running) stop() else start()
    }

    fun start() {
        if (_state.value.connection != ConnectionPhase.CONNECTED || _state.value.running) return
        if (!write(Esp32Protocol.command(0x01))) return
        startedAtMs = System.currentTimeMillis()
        _state.update { it.copy(running = true, message = null) }
    }

    fun stop() {
        if (_state.value.connection != ConnectionPhase.CONNECTED) return
        if (_state.value.running) accumulatedMs += System.currentTimeMillis() - startedAtMs
        write(Esp32Protocol.command(0x00))
        _state.update { it.copy(running = false, elapsedSeconds = accumulatedMs / 1000.0) }
    }

    fun toggleRelay(index: Int) {
        val current = _state.value
        if (current.connection != ConnectionPhase.CONNECTED || index !in 0..3) return
        sendRelay(index, !current.relays[index])
    }

    private fun sendRelay(index: Int, enabled: Boolean, enforceInterlock: Boolean = true) {
        if (index !in 0..3 || serialPort?.isOpen != true) return
        if (enabled && enforceInterlock && index == 0 && _state.value.relays[1]) sendRelay(1, false, false)
        if (enabled && enforceInterlock && index == 1 && _state.value.relays[0]) sendRelay(0, false, false)
        if (!write(Esp32Protocol.command(0x10 + index, byteArrayOf(if (enabled) 1 else 0)))) return
        updateRelay(index, enabled)
    }

    fun applySettings(settings: SensorSettings) {
        require(settings.maxPressure in 0.0..250.0) { "Pmax должен быть от 0 до 250" }
        require(settings.maxDisplacementMm > 0) { "S должен быть больше нуля" }
        require(settings.pistonDiameterMm > 0) { "D должен быть больше нуля" }
        require(settings.rodDiameterMm in 0.0..<settings.pistonDiameterMm) { "Диаметр штока должен быть меньше D" }
        require(settings.sampleIntervalMs in 5..60_000) { "Интервал должен быть от 5 до 60000 мс" }
        _state.update { it.copy(settings = settings, message = "Настройки применены") }
        if (_state.value.connection == ConnectionPhase.CONNECTED) {
            val text = "AA${settings.sampleIntervalMs}BB".toByteArray(StandardCharsets.US_ASCII)
            synchronized(writeLock) { serialPort?.writeBytes(text, text.size) }
        }
        automationArmed.fill(false)
        automationPrevious.fill(Double.NaN)
    }

    fun updateAxes(axes: List<AxisRange>) {
        axes.forEach { axis ->
            validateAxis(axis.xFrom, axis.xTo, axis.xStep, "X")
            validateAxis(axis.yFrom, axis.yTo, axis.yStep, "Y")
        }
        _state.update { it.copy(settings = it.settings.copy(axes = axes), message = "Оси обновлены") }
    }

    private fun validateAxis(from: Double?, to: Double?, step: Double?, name: String) {
        if (from == null && to == null && step == null) return
        require(from != null && to != null) { "Для оси $name укажите значения «от» и «до»" }
        require(to > from) { "Для оси $name значение «до» должно быть больше «от»" }
        if (step != null) require(step > 0 && step < to - from) { "Некорректный шаг оси $name" }
    }

    fun clearData() {
        accumulatedMs = 0
        if (_state.value.running) startedAtMs = System.currentTimeMillis()
        _state.update {
            it.copy(
                elapsedSeconds = 0.0,
                pressures = List(5) { 0.0 }, speeds = List(2) { 0.0 },
                displacements = List(2) { 0.0 }, phi = 0.0, flows = List(3) { 0.0 },
                history = SensorHistory(), message = "Данные очищены",
            )
        }
    }

    private fun startReader(port: SerialPort) {
        readJob?.cancel()
        readJob = scope.launch {
            try {
                val input = port.inputStream
                while (isActive && port.isOpen) Esp32Protocol.readPacket(input, port)?.let(::accept)
            } catch (_: CancellationException) {
            } catch (_: Exception) {
                if (serialPort === port) lostConnection()
            }
        }
    }

    private fun accept(packet: SensorPacket) {
        if (packet is SensorPacket.Relay) {
            updateRelay(packet.index, packet.enabled)
            return
        }
        if (packet is SensorPacket.Relays) {
            _state.update { it.copy(relays = packet.states.take(4).let { values -> values + List(4 - values.size) { false } }) }
            return
        }
        if (packet is SensorPacket.Interval) return
        if (!_state.value.running) return

        val now = (accumulatedMs + System.currentTimeMillis() - startedAtMs) / 1000.0
        when (packet) {
            is SensorPacket.Pressure -> acceptPressure(packet.values, now)
            is SensorPacket.Speed -> acceptSpeed(packet.first, packet.second, now)
            is SensorPacket.Displacement -> acceptDisplacement(packet.first, packet.second, now)
            else -> Unit
        }
    }

    private fun acceptPressure(values: List<Double>, time: Double) {
        val five = values.take(5) + List((5 - values.size).coerceAtLeast(0)) { 0.0 }
        _state.update { old ->
            val series = old.history.pressures.mapIndexed { index, points -> append(points, DataPoint(time, five[index])) }
            old.copy(elapsedSeconds = time, pressures = five, history = old.history.copy(pressures = series))
        }
        if (five.any { it > _state.value.settings.maxPressure } && _state.value.relays[0]) sendRelay(0, false)
    }

    private fun acceptSpeed(first: Double, second: Double, time: Double) {
        // Значения меньше половины отображаемого шага 0.001 м/с являются шумом
        // датчика. Обнуляем их до вычисления Q и Ф, иначе отношение двух почти
        // нулевых величин даёт ложное значение Ф вплоть до 1.000.
        fun withoutNoise(value: Double) = if (abs(value) < 0.0005) 0.0 else value
        val speed1 = withoutNoise(first)
        val speed2 = withoutNoise(second)
        val sum = speed1 + speed2
        val phi = if (speed1 == 0.0 && speed2 == 0.0) 0.0
            else if (abs(sum) < 1e-9) 0.0
            else abs((speed1 - speed2) / sum).coerceIn(0.0, 1.0)
        val settings = _state.value.settings
        val pistonM = settings.pistonDiameterMm / 1000.0
        val rodM = settings.rodDiameterMm / 1000.0
        val fullArea = PI * pistonM * pistonM / 4.0
        val annulusArea = PI * (pistonM * pistonM - rodM * rodM) / 4.0
        fun flow(speed: Double) = speed * (if (speed >= 0) fullArea else annulusArea) * 60_000.0
        val q1 = flow(speed1)
        val q2 = flow(speed2)
        val flowValues = listOf(q1, q2, q1 + q2)
        _state.update { old ->
            old.copy(
                elapsedSeconds = time, speeds = listOf(speed1, speed2), phi = phi, flows = flowValues,
                history = old.history.copy(
                    speeds = old.history.speeds.mapIndexed { index, points -> append(points, DataPoint(time, if (index == 0) speed1 else speed2)) },
                    phi = append(old.history.phi, DataPoint(time, phi)),
                    flows = old.history.flows.mapIndexed { index, points -> append(points, DataPoint(time, flowValues[index])) },
                ),
            )
        }
    }

    private fun acceptDisplacement(first: Double, second: Double, time: Double) {
        _state.update { old ->
            old.copy(
                elapsedSeconds = time, displacements = listOf(first, second),
                history = old.history.copy(displacements = old.history.displacements.mapIndexed { index, points ->
                    append(points, DataPoint(time, if (index == 0) first else second))
                }),
            )
        }
        checkLimits(first, second)
        checkAutomation(first, second)
    }

    private fun checkLimits(first: Double, second: Double) {
        val max = _state.value.settings.maxDisplacementMm
        if (first >= max && second >= max && _state.value.relays[0]) sendRelay(0, false)
        if (first <= 0.000001 && second <= 0.000001 && _state.value.relays[1]) sendRelay(1, false)
    }

    private fun checkAutomation(first: Double, second: Double) {
        val currentValues = doubleArrayOf(first, second)
        _state.value.settings.relayAutomation.forEachIndexed { automationIndex, rule ->
            val current = currentValues[rule.displacementIndex.coerceIn(0, 1)]
            val previous = automationPrevious[automationIndex]
            automationPrevious[automationIndex] = current
            if (previous.isNaN()) return@forEachIndexed
            val relayIndex = automationIndex + 2
            fun crossed(target: Double) = (previous < target && current >= target) || (previous > target && current <= target)
            if (!automationArmed[automationIndex] && rule.onAtMm?.let(::crossed) == true) {
                sendRelay(relayIndex, true)
                automationArmed[automationIndex] = true
            }
            if (automationArmed[automationIndex] && rule.offAtMm?.let(::crossed) == true) {
                sendRelay(relayIndex, false)
                automationArmed[automationIndex] = rule.repeat.not()
            }
        }
    }

    private fun updateRelay(index: Int, enabled: Boolean) {
        _state.update { old ->
            val relays = old.relays.toMutableList().also { if (index in it.indices) it[index] = enabled }
            val time = old.elapsedSeconds
            old.copy(relays = relays, history = old.history.copy(relayStates = append(old.history.relayStates, time to relays)))
        }
    }

    private fun write(bytes: ByteArray): Boolean = try {
        val port = serialPort ?: return false
        if (!port.isOpen) return false
        synchronized(writeLock) { port.writeBytes(bytes, bytes.size) == bytes.size }
    } catch (_: Exception) { false }

    private fun lostConnection() {
        serialPort?.let { if (it.isOpen) it.closePort() }
        serialPort = null
        _state.update {
            it.copy(connection = ConnectionPhase.DISCONNECTED, connectionText = "Соединение потеряно", running = false, portName = null)
        }
    }

    fun saveConfiguration(file: File) {
        val s = _state.value.settings
        val properties = Properties().apply {
            setProperty("pressure", s.maxPressure.toString())
            setProperty("maxDisplacement", s.maxDisplacementMm.toString())
            setProperty("pistonDiameter", s.pistonDiameterMm.toString())
            setProperty("rodDiameter", s.rodDiameterMm.toString())
            setProperty("interval", s.sampleIntervalMs.toString())
            s.axes.forEachIndexed { i, axis ->
                setProperty("x_from_$i", axis.xFrom?.toString().orEmpty())
                setProperty("x_to_$i", axis.xTo?.toString().orEmpty())
                setProperty("x_tick_$i", axis.xStep?.toString().orEmpty())
                setProperty("y_from_$i", axis.yFrom?.toString().orEmpty())
                setProperty("y_to_$i", axis.yTo?.toString().orEmpty())
                setProperty("y_tick_$i", axis.yStep?.toString().orEmpty())
            }
        }
        file.outputStream().use { properties.store(it, "SensorDesktop configuration") }
        _state.update { it.copy(message = "Конфигурация сохранена") }
    }

    fun loadConfiguration(file: File) {
        val p = Properties().apply { file.inputStream().use(::load) }
        fun number(key: String, fallback: Double) = p.getProperty(key)?.replace(',', '.')?.toDoubleOrNull() ?: fallback
        val old = _state.value.settings
        val axes = List(5) { i -> AxisRange(
            p.getProperty("x_from_$i")?.toDoubleOrNull(), p.getProperty("x_to_$i")?.toDoubleOrNull(),
            p.getProperty("x_tick_$i")?.toDoubleOrNull(), p.getProperty("y_from_$i")?.toDoubleOrNull(),
            p.getProperty("y_to_$i")?.toDoubleOrNull(), p.getProperty("y_tick_$i")?.toDoubleOrNull(),
        ) }
        applySettings(old.copy(
            maxPressure = number("pressure", old.maxPressure),
            maxDisplacementMm = number("maxDisplacement", old.maxDisplacementMm),
            pistonDiameterMm = number("pistonDiameter", old.pistonDiameterMm),
            rodDiameterMm = number("rodDiameter", old.rodDiameterMm),
            sampleIntervalMs = p.getProperty("interval")?.toIntOrNull() ?: old.sampleIntervalMs,
            axes = axes,
        ))
        _state.update { it.copy(message = "Конфигурация загружена") }
    }

    fun setMessage(message: String?) = _state.update { it.copy(message = message) }

    fun exportExcel(file: File) {
        if (_state.value.exportInProgress) return
        val snapshot = _state.value
        _state.update { it.copy(exportInProgress = true, exportResult = null) }
        scope.launch {
            try {
                ExcelExporter.export(snapshot, file)
                _state.update {
                    it.copy(
                        exportInProgress = false,
                        exportResult = "Excel успешно сохранён: ${file.absolutePath}",
                        message = "Excel успешно сохранён",
                    )
                }
            } catch (error: Exception) {
                val details = error.message ?: "неизвестная ошибка"
                _state.update {
                    it.copy(
                        exportInProgress = false,
                        exportResult = "Не удалось сохранить Excel: $details",
                        message = "Ошибка сохранения Excel",
                    )
                }
            }
        }
    }

    fun close() {
        disconnect()
        scope.cancel()
    }

    private fun <T> append(source: List<T>, value: T, limit: Int = 5_000): List<T> =
        if (source.size < limit) source + value else source.drop(source.size - limit + 1) + value
}
