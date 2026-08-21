package com.example.sensordesktop

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.focusable
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import java.util.Locale
import javax.swing.JFileChooser
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.max

private val Ink = Color(0xFFE7ECF3)
private val Muted = Color(0xFF9AA6B7)
private val Border = Color(0xFF303846)
private val CanvasBackground = Color(0xFF0E1218)
private val Panel = Color(0xFF171C24)
private val PanelAlt = Color(0xFF1D2430)
private val Primary = Color(0xFF5C86C8)
private val Success = Color(0xFF3F9A78)
private val Danger = Color(0xFFC56868)
private val Warning = Color(0xFFD09A4B)
private val SeriesColors = listOf(
    Color(0xFF315C9A), Color(0xFF2E7D6E), Color(0xFFA05A50), Color(0xFF7B61A8), Color(0xFFB17A2D),
)

@Composable
@OptIn(ExperimentalComposeUiApi::class)
fun SensorDesktopApp(controller: SensorController) {
    val state by controller.state.collectAsState()
    var dialog by remember { mutableStateOf<ToolDialog?>(null) }
    val chartListState = rememberLazyListState()
    val keyboardFocus = remember { FocusRequester() }
    val scope = rememberCoroutineScope()

    LaunchedEffect(dialog) {
        if (dialog == null) keyboardFocus.requestFocus()
    }

    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Primary, onPrimary = Color.White,
            background = CanvasBackground, surface = Panel,
            onSurface = Ink, outline = Border, error = Danger,
        ),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .focusRequester(keyboardFocus)
                .focusable()
                .onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false

                    if (event.key == Key.S) {
                        return@onPreviewKeyEvent when (dialog) {
                            null -> {
                                dialog = ToolDialog.SETTINGS
                                true
                            }
                            ToolDialog.SETTINGS -> {
                                dialog = null
                                true
                            }
                            else -> false
                        }
                    }

                    if (dialog != null) return@onPreviewKeyEvent false
                    when (event.key) {
                        Key.DirectionDown -> {
                            scope.launch {
                                chartListState.animateScrollToItem((chartListState.firstVisibleItemIndex + 1).coerceAtMost(4))
                            }
                            true
                        }
                        Key.DirectionUp -> {
                            scope.launch {
                                chartListState.animateScrollToItem((chartListState.firstVisibleItemIndex - 1).coerceAtLeast(0))
                            }
                            true
                        }
                        Key.Q -> { dialog = ToolDialog.SAVE; true }
                        Key.C -> { controller.connect(); true }
                        Key.R -> { controller.start(); true }
                        Key.D -> { controller.disconnect(); true }
                        Key.P -> { controller.stop(); true }
                        Key.M -> { controller.clearData(); true }
                        else -> false
                    }
                }
                .onPointerEvent(PointerEventType.Press) { event ->
                    if (dialog == null && event.buttons.isSecondaryPressed) {
                        dialog = ToolDialog.SETTINGS
                    }
                },
        ) {
            Scaffold(
            containerColor = CanvasBackground,
            bottomBar = {
                RelayDock(
                    state = state,
                    onRelay = controller::toggleRelay,
                )
            },
            snackbarHost = {
                AnimatedVisibility(state.message != null) {
                    Surface(
                        modifier = Modifier.padding(16.dp), shape = RoundedCornerShape(10.dp),
                        color = PanelAlt,
                        border = androidx.compose.foundation.BorderStroke(1.dp, Border),
                        shadowElevation = 4.dp,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(state.message.orEmpty(), color = Ink, modifier = Modifier.padding(14.dp))
                            TextButton(onClick = { controller.setMessage(null) }) { Text("Закрыть", color = Muted) }
                        }
                    }
                }
            },
        ) { padding ->
            DashboardWorkspace(
                state = state,
                chartListState = chartListState,
                modifier = Modifier.padding(padding),
                onRun = controller::toggleRunning,
            )
        }

            when (dialog) {
            ToolDialog.SETTINGS -> SettingsDialog(
                current = state.settings,
                state = state,
                onDismiss = { dialog = null },
                onRun = controller::toggleRunning,
                onSave = { dialog = ToolDialog.SAVE },
                onAxes = { dialog = ToolDialog.AXES },
                onApply = {
                    runCatching { controller.applySettings(it) }
                        .onSuccess { dialog = null }
                        .onFailure { error -> controller.setMessage(error.message) }
                },
            )
            ToolDialog.SAVE -> SaveDialog(
                state = state,
                onDismiss = { dialog = null },
                onBack = { dialog = ToolDialog.SETTINGS },
                onInterval = { interval ->
                    runCatching { controller.applySettings(state.settings.copy(sampleIntervalMs = interval)) }
                        .onFailure { controller.setMessage(it.message) }
                },
                onExport = controller::exportExcel,
                onSaveConfig = {
                    chooseFile("Сохранить конфигурацию", FileDialog.SAVE, "sensor.cfg")?.let(controller::saveConfiguration)
                },
                onLoadConfig = {
                    chooseFile("Открыть конфигурацию", FileDialog.LOAD, null)?.let { file ->
                        runCatching { controller.loadConfiguration(file) }.onFailure { controller.setMessage(it.message) }
                    }
                },
            )
            ToolDialog.AXES -> AxesDialog(
                current = state.settings.axes,
                onDismiss = { dialog = null },
                onBack = { dialog = ToolDialog.SETTINGS },
                onApply = { axes ->
                    runCatching { controller.updateAxes(axes) }
                        .onSuccess { dialog = null }
                        .onFailure { controller.setMessage(it.message) }
                },
            )
                null -> Unit
            }
        }
    }
}

private enum class ToolDialog { SETTINGS, SAVE, AXES }

@Composable
private fun DashboardToolbar(
    state: DashboardState,
    onConnection: () -> Unit,
    onRun: () -> Unit,
    onClear: () -> Unit,
    onSettings: () -> Unit,
    onSave: () -> Unit,
    onAxes: () -> Unit,
) {
    Surface(color = Panel, shadowElevation = 1.dp) {
        Row(
            modifier = Modifier.fillMaxWidth().height(66.dp).padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.widthIn(min = 160.dp)) {
                Text("Гидравлический стенд", fontWeight = FontWeight.SemiBold, fontSize = 18.sp, color = Ink)
                Text("5 каналов давления", fontSize = 12.sp, color = Muted)
            }
            Spacer(Modifier.width(24.dp))
            ConnectionControl(state, onConnection)
            Spacer(Modifier.weight(1f))
            ToolButton(if (state.running) "Пауза" else "Старт", onRun, state.connection == ConnectionPhase.CONNECTED)
            Spacer(Modifier.width(8.dp))
            ToolButton("Очистить", onClear)
            Spacer(Modifier.width(18.dp))
            ToolbarLink("Настройки", onSettings)
            ToolbarLink("Сохранить", onSave)
            ToolbarLink("Оси", onAxes)
        }
    }
}

@Composable
private fun ConnectionControl(state: DashboardState, onClick: () -> Unit) {
    val color = when (state.connection) {
        ConnectionPhase.CONNECTED -> Success
        ConnectionPhase.SEARCHING -> Warning
        ConnectionPhase.DISCONNECTED -> Muted
    }
    Surface(shape = RoundedCornerShape(12.dp), color = CanvasBackground, border = androidx.compose.foundation.BorderStroke(1.dp, Border)) {
        Row(
            modifier = Modifier.padding(start = 12.dp, end = 5.dp, top = 5.dp, bottom = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (state.connection == ConnectionPhase.SEARCHING) {
                CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = color)
            } else Box(Modifier.size(9.dp).clip(CircleShape).background(color))
            Spacer(Modifier.width(8.dp))
            Text(state.connectionText, fontSize = 13.sp, color = Ink, maxLines = 1)
            Spacer(Modifier.width(10.dp))
            TextButton(onClick = onClick, enabled = state.connection != ConnectionPhase.SEARCHING) {
                Text(if (state.connection == ConnectionPhase.CONNECTED) "Отключить" else "Подключить")
            }
        }
    }
}

@Composable
private fun ToolButton(text: String, onClick: () -> Unit, enabled: Boolean = true) {
    Button(
        onClick = onClick, enabled = enabled, shape = RoundedCornerShape(9.dp),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
        elevation = ButtonDefaults.buttonElevation(0.dp),
    ) { Text(text, fontWeight = FontWeight.Medium) }
}

@Composable
private fun ToolbarLink(text: String, onClick: () -> Unit) {
    TextButton(onClick = onClick, shape = RoundedCornerShape(8.dp)) { Text(text, color = Ink) }
}

@Composable
private fun DashboardWorkspace(
    state: DashboardState,
    chartListState: LazyListState,
    modifier: Modifier = Modifier,
    onRun: () -> Unit,
) {
    BoxWithConstraints(modifier.fillMaxSize().padding(14.dp)) {
        val tableWidth = if (maxWidth < 1_050.dp) 260.dp else 320.dp
        Row(Modifier.fillMaxSize()) {
            LazyColumn(
                state = chartListState,
                modifier = Modifier.weight(1f).fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding = PaddingValues(bottom = 8.dp),
            ) {
                item {
                    ChartCard(
                        "gr1-pr1",
                        listOf(
                            ChartLine("ГР1", state.history.speeds[0], SeriesColors[0]),
                            ChartLine("ПР1", state.history.displacements[0], SeriesColors[1]),
                        ), state.settings.axes[0], state.elapsedSeconds,
                    )
                }
                item {
                    ChartCard(
                        "gr2-pr2",
                        listOf(
                            ChartLine("ГР2", state.history.speeds[1], SeriesColors[0]),
                            ChartLine("ПР2", state.history.displacements[1], SeriesColors[1]),
                        ), state.settings.axes[1], state.elapsedSeconds,
                    )
                }
                item {
                    ChartCard(
                        "speed",
                        listOf(
                            ChartLine("ГР1", state.history.speeds[0], SeriesColors[0]),
                            ChartLine("ГР2", state.history.speeds[1], SeriesColors[2]),
                        ), state.settings.axes[2], state.elapsedSeconds,
                    )
                }
                item {
                    ChartCard(
                        "phi",
                        listOf(ChartLine("Ф", state.history.phi, SeriesColors[3])),
                        state.settings.axes[3], state.elapsedSeconds,
                    )
                }
                item {
                    ChartCard(
                        "pressure",
                        List(5) { index -> ChartLine("Д${index + 1}", state.history.pressures[index], SeriesColors[index]) },
                        state.settings.axes[4], state.elapsedSeconds,
                    )
                }
            }
            Spacer(Modifier.width(6.dp))
            ReadingsPanel(
                state, Modifier.width(tableWidth).fillMaxHeight(),
                onRun,
            )
        }
    }
}

private data class ChartLine(val name: String, val points: List<DataPoint>, val color: Color)

@Composable
private fun ChartCard(chartKey: String, lines: List<ChartLine>, axis: AxisRange, elapsed: Double) {
    var hiddenSeries by remember(chartKey) { mutableStateOf(emptySet<String>()) }
    Surface(
        modifier = Modifier.fillMaxWidth().height(330.dp), shape = RoundedCornerShape(8.dp),
        color = Panel, border = androidx.compose.foundation.BorderStroke(1.dp, Border),
    ) {
        Column(Modifier.padding(18.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Start,
            ) {
                lines.forEach { line ->
                    val hidden = line.name in hiddenSeries
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .padding(start = 6.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .clickable {
                                hiddenSeries = if (hidden) hiddenSeries - line.name else hiddenSeries + line.name
                            }
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                    ) {
                        Box(Modifier.size(7.dp).clip(CircleShape).background(if (hidden) Muted else line.color))
                        Spacer(Modifier.width(5.dp))
                        Text(
                            line.name,
                            fontSize = 12.sp,
                            color = if (hidden) Muted.copy(alpha = .55f) else Muted,
                            textDecoration = if (hidden) TextDecoration.LineThrough else TextDecoration.None,
                        )
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            LineChart(lines.filterNot { it.name in hiddenSeries }, axis, elapsed, Modifier.fillMaxSize())
        }
    }
}

@Composable
private fun LineChart(lines: List<ChartLine>, axis: AxisRange, elapsed: Double, modifier: Modifier = Modifier) {
    val textMeasurer = rememberTextMeasurer()
    val allPoints = lines.flatMap { it.points }
    val legacyAutoRange = axis.xFrom == 0.0 && axis.xTo == 10.0 && axis.xStep == 1.0
    val autoXTo = max(10.0, elapsed)
    val autoStep = niceStep(autoXTo / 9.0)
    val xTo = if (legacyAutoRange) autoStep * kotlin.math.ceil(autoXTo / autoStep) else axis.xTo ?: autoXTo
    val xFrom = if (legacyAutoRange) 0.0 else axis.xFrom ?: 0.0
    val visibleValues = allPoints.filter { it.time in xFrom..xTo }.map { it.value }
    val rawMin = axis.yFrom ?: visibleValues.minOrNull() ?: 0.0
    val rawMax = axis.yTo ?: visibleValues.maxOrNull() ?: 1.0
    val padding = if (rawMax == rawMin) max(1.0, abs(rawMax) * .1) else (rawMax - rawMin) * .08
    val yFrom = axis.yFrom ?: rawMin - padding
    val yTo = axis.yTo ?: rawMax + padding

    Box(modifier.clip(RoundedCornerShape(9.dp)).background(PanelAlt).border(1.dp, Border, RoundedCornerShape(9.dp))) {
        Canvas(Modifier.fillMaxSize().padding(12.dp)) {
            val effectiveXStep = if (legacyAutoRange) autoStep else axis.xStep
            val xDivisions = effectiveXStep?.takeIf { it > 0 }?.let { ((xTo - xFrom) / it).toInt().coerceIn(1, 50) } ?: 5
            val yDivisions = axis.yStep?.takeIf { it > 0 }?.let { ((yTo - yFrom) / it).toInt().coerceIn(1, 50) } ?: 5
            repeat(xDivisions + 1) { index ->
                val x = size.width * index / xDivisions
                drawLine(Border.copy(alpha = .65f), Offset(x, 0f), Offset(x, size.height), 1f)
                if (xDivisions <= 12 || index % 2 == 0) {
                    val label = axisLabel(xFrom + (xTo - xFrom) * index / xDivisions)
                    val measured = textMeasurer.measure(label, TextStyle(color = Muted, fontSize = 9.sp))
                    drawText(
                        textMeasurer, label,
                        Offset((x - measured.size.width / 2f).coerceAtLeast(0f), size.height - measured.size.height),
                        TextStyle(color = Muted, fontSize = 9.sp),
                    )
                }
            }
            repeat(yDivisions + 1) { index ->
                val y = size.height * index / yDivisions
                drawLine(Border.copy(alpha = .65f), Offset(0f, y), Offset(size.width, y), 1f)
                if (yDivisions <= 12 || index % 2 == 0) {
                    val label = axisLabel(yTo - (yTo - yFrom) * index / yDivisions)
                    drawText(textMeasurer, label, Offset(3f, (y + 2f).coerceAtMost(size.height - 12f)), TextStyle(color = Muted, fontSize = 9.sp))
                }
            }
            if (xTo <= xFrom || yTo <= yFrom) return@Canvas
            lines.forEach { line ->
                val visible = line.points.filter { it.time in xFrom..xTo }
                if (visible.size < 2) return@forEach
                val sampleStep = (visible.size / size.width.coerceAtLeast(1f).toInt()).coerceAtLeast(1)
                val sampled = if (sampleStep == 1) visible else visible.filterIndexed { index, _ -> index % sampleStep == 0 }
                val path = Path()
                sampled.forEachIndexed { index, point ->
                    val offset = chartOffset(point, xFrom, xTo, yFrom, yTo)
                    if (index == 0) path.moveTo(offset.x, offset.y) else path.lineTo(offset.x, offset.y)
                }
                drawPath(
                    path,
                    line.color,
                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.2f, cap = StrokeCap.Round),
                )
            }
        }
    }
}

private fun DrawScope.chartOffset(point: DataPoint, xFrom: Double, xTo: Double, yFrom: Double, yTo: Double) = Offset(
    x = ((point.time - xFrom) / (xTo - xFrom) * size.width).toFloat(),
    y = (size.height - (point.value - yFrom) / (yTo - yFrom) * size.height).toFloat(),
)

@Composable
private fun ReadingsPanel(
    state: DashboardState,
    modifier: Modifier = Modifier,
    onRun: () -> Unit,
) {
    Surface(
        modifier = modifier, shape = RoundedCornerShape(8.dp), color = Panel,
        border = androidx.compose.foundation.BorderStroke(1.dp, Border),
    ) {
        Column(Modifier.padding(16.dp)) {
            Button(
                onClick = onRun,
                enabled = state.connection == ConnectionPhase.CONNECTED,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(8.dp),
                contentPadding = PaddingValues(vertical = 9.dp),
            ) { Text(if (state.running) "Стоп" else "Старт", fontSize = 12.sp) }
            Spacer(Modifier.height(8.dp))
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                DataGroup(
                    "Давление",
                    List(5) { index -> "Д${index + 1}" to decimalComma(state.pressures[index], 2) },
                    unit = "бар",
                )
                DataGroup(
                    "ГР / ПР",
                    listOf(
                        "ГР1" to decimalComma(state.speeds[0], 3),
                        "ГР2" to decimalComma(state.speeds[1], 3),
                        "ПР1" to whole(state.displacements[0]),
                        "ПР2" to whole(state.displacements[1]),
                    ),
                    unit = "м/с / мм",
                )
                DataGroup(
                    "Q / Ф",
                    listOf(
                        "Q1" to decimalComma(state.flows[0], 3),
                        "Q2" to decimalComma(state.flows[1], 3),
                        "Qобщ" to decimalComma(state.flows[2], 3),
                        "Ф" to decimalComma(state.phi, 3),
                    ),
                    unit = "л/мин / —",
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "${whole(state.elapsedSeconds)} с",
                modifier = Modifier.align(Alignment.End),
                fontSize = 12.sp,
                color = Muted,
            )
        }
    }
}

@Composable
private fun DataGroup(title: String, values: List<Pair<String, String>>, unit: String? = null) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(8.dp),
        color = PanelAlt,
        border = androidx.compose.foundation.BorderStroke(1.dp, Border),
    ) {
        Column(Modifier.padding(9.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, fontSize = 11.sp, color = Muted, fontWeight = FontWeight.Medium)
                Spacer(Modifier.weight(1f))
                if (unit != null) Text(unit, fontSize = 10.sp, color = Muted.copy(alpha = .65f))
            }
            Spacer(Modifier.height(7.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                values.forEach { (name, value) ->
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(name, fontSize = 10.sp, color = Muted)
                        Text(value, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Ink, maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
private fun RelayDock(state: DashboardState, onRelay: (Int) -> Unit) {
    Surface(color = CanvasBackground) {
        Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
            Surface(
                modifier = Modifier.align(Alignment.Center),
                shape = RoundedCornerShape(16.dp),
                color = Color(0xFF232A34),
                border = androidx.compose.foundation.BorderStroke(1.dp, Border),
                shadowElevation = 10.dp,
            ) {
                Row(Modifier.padding(7.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val names = listOf("Подача", "Спуск", "Дроссель 1", "Дроссель 2")
                    names.forEachIndexed { index, name ->
                        RelayButton(name, state.relays[index], state.connection == ConnectionPhase.CONNECTED) { onRelay(index) }
                    }
                }
            }
            ConnectionStatus(state, Modifier.align(Alignment.CenterEnd))
        }
    }
}

@Composable
private fun ConnectionStatus(state: DashboardState, modifier: Modifier = Modifier) {
    val statusColor = when (state.connection) {
        ConnectionPhase.CONNECTED -> Success
        ConnectionPhase.SEARCHING -> Warning
        ConnectionPhase.DISCONNECTED -> Muted
    }
    Row(
        modifier = modifier.padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (state.connection == ConnectionPhase.SEARCHING) {
            CircularProgressIndicator(Modifier.size(12.dp), strokeWidth = 2.dp, color = statusColor)
        } else {
            Box(Modifier.size(8.dp).clip(CircleShape).background(statusColor))
        }
        Spacer(Modifier.width(7.dp))
        Text(state.connectionText, fontSize = 12.sp, color = Muted, maxLines = 1)
    }
}

@Composable
private fun RelayButton(name: String, active: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val background = if (active) Success else Color(0xFF293449)
    Surface(
        modifier = Modifier.widthIn(min = 112.dp).height(48.dp).clickable(enabled = enabled, onClick = onClick),
        shape = RoundedCornerShape(11.dp), color = background,
    ) {
        Row(Modifier.padding(horizontal = 13.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(if (active) Color(0xFFBDEBD9) else Color(0xFF69758A)))
            Spacer(Modifier.width(8.dp))
            Text(name, color = if (enabled) Color.White else Color(0xFF7C8799), fontSize = 12.sp, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
private fun SettingsDialog(
    current: SensorSettings,
    state: DashboardState,
    onDismiss: () -> Unit,
    onRun: () -> Unit,
    onSave: () -> Unit,
    onAxes: () -> Unit,
    onApply: (SensorSettings) -> Unit,
) {
    var pmax by remember { mutableStateOf(format(current.maxPressure, 1)) }
    var maxS by remember { mutableStateOf(format(current.maxDisplacementMm, 1)) }
    var piston by remember { mutableStateOf(format(current.pistonDiameterMm, 1)) }
    var rod by remember { mutableStateOf(format(current.rodDiameterMm, 1)) }
    val relayDrafts = remember(current) { current.relayAutomation.map { mutableStateOf(it) } }

    DialogSurface("Настройки", onDismiss, 640.dp) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = onRun,
                enabled = state.connection == ConnectionPhase.CONNECTED,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(8.dp),
            ) { Text(if (state.running) "Остановить" else "Запустить") }
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onAxes, modifier = Modifier.weight(1f), shape = RoundedCornerShape(8.dp)) {
                Text("Оси графиков")
            }
            OutlinedButton(onClick = onSave, modifier = Modifier.weight(1f), shape = RoundedCornerShape(8.dp)) {
                Text("Сохранение и файлы")
            }
        }
        Spacer(Modifier.height(14.dp))
        HorizontalDivider(color = Border)
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            NumberField("Pmax, бар", pmax, { pmax = it }, Modifier.weight(1f))
            NumberField("S max, мм", maxS, { maxS = it }, Modifier.weight(1f))
            NumberField("D поршня, мм", piston, { piston = it }, Modifier.weight(1f))
            NumberField("D штока, мм", rod, { rod = it }, Modifier.weight(1f))
        }
        Spacer(Modifier.height(22.dp))
        Text("Автоматика дросселей", fontWeight = FontWeight.SemiBold)
        Text("Порог включения и выключения по ПР1 или ПР2", fontSize = 12.sp, color = Muted)
        Spacer(Modifier.height(10.dp))
        relayDrafts.forEachIndexed { index, holder ->
            RelayAutomationEditor("Дроссель ${index + 1}", holder.value) { holder.value = it }
            if (index == 0) Spacer(Modifier.height(8.dp))
        }
        Spacer(Modifier.height(14.dp))
        Text(
            "Горячие клавиши:  C — подключить   R — пуск   D — отключить\nP — пауза   M — очистить   Q — сохранение   ↑/↓ — графики",
            fontSize = 10.sp,
            lineHeight = 15.sp,
            color = Muted.copy(alpha = .8f),
        )
        Spacer(Modifier.height(14.dp))
        DialogActions(onDismiss) {
            onApply(current.copy(
                maxPressure = parseNumber(pmax) ?: Double.NaN,
                maxDisplacementMm = parseNumber(maxS) ?: Double.NaN,
                pistonDiameterMm = parseNumber(piston) ?: Double.NaN,
                rodDiameterMm = parseNumber(rod) ?: Double.NaN,
                relayAutomation = relayDrafts.map { it.value },
            ))
        }
    }
}

@Composable
private fun RelayAutomationEditor(title: String, value: RelayAutomation, onChange: (RelayAutomation) -> Unit) {
    var onText by remember(value.onAtMm) { mutableStateOf(value.onAtMm?.let { format(it, 1) }.orEmpty()) }
    var offText by remember(value.offAtMm) { mutableStateOf(value.offAtMm?.let { format(it, 1) }.orEmpty()) }
    Surface(shape = RoundedCornerShape(10.dp), color = PanelAlt, border = androidx.compose.foundation.BorderStroke(1.dp, Border)) {
        Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, Modifier.width(92.dp), fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1)
            NumberField("Вкл, мм", onText, { onText = it; onChange(value.copy(onAtMm = parseNumber(it))) }, Modifier.width(100.dp))
            NumberField("Выкл, мм", offText, { offText = it; onChange(value.copy(offAtMm = parseNumber(it))) }, Modifier.width(100.dp))
            TextButton(onClick = { onChange(value.copy(displacementIndex = 1 - value.displacementIndex)) }) {
                Text(if (value.displacementIndex == 0) "ПР1" else "ПР2")
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(value.repeat, { onChange(value.copy(repeat = it)) })
                Text("Авто", fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun SaveDialog(
    state: DashboardState,
    onDismiss: () -> Unit,
    onBack: () -> Unit,
    onInterval: (Int) -> Unit,
    onExport: (File) -> Unit,
    onSaveConfig: () -> Unit,
    onLoadConfig: () -> Unit,
) {
    var interval by remember { mutableStateOf(state.settings.sampleIntervalMs.toString()) }
    val initialFolder = remember {
        File(System.getProperty("user.home"), "Documents").let { if (it.isDirectory) it.absolutePath else System.getProperty("user.home") }
    }
    var folder by remember { mutableStateOf(initialFolder) }
    var fileName by remember { mutableStateOf("measurements.xlsx") }
    var overwriteFile by remember { mutableStateOf<File?>(null) }
    val outputFile = File(folder, fileName.ifBlank { "measurements.xlsx" }.let { if (it.endsWith(".xlsx", true)) it else "$it.xlsx" })
    DialogSurface("Сохранение", onDismiss, 560.dp, onBack) {
        Text("Интервал измерений", fontWeight = FontWeight.SemiBold)
        Text("Передаётся в ESP32 и используется как шаг времени в Excel", fontSize = 12.sp, color = Muted)
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            NumberField("Интервал, мс", interval, { interval = it }, Modifier.weight(1f))
            Spacer(Modifier.width(10.dp))
            Button(onClick = { interval.toIntOrNull()?.let(onInterval) }, shape = RoundedCornerShape(9.dp)) { Text("Применить") }
        }
        Spacer(Modifier.height(20.dp))
        HorizontalDivider(color = Border)
        Spacer(Modifier.height(16.dp))
        Text("Файл измерений", fontWeight = FontWeight.SemiBold)
        Text("Выберите папку и укажите имя Excel-файла", fontSize = 12.sp, color = Muted)
        Spacer(Modifier.height(9.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = folder,
                onValueChange = { folder = it },
                label = { Text("Папка") },
                singleLine = true,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(9.dp),
            )
            Spacer(Modifier.width(8.dp))
            OutlinedButton(
                onClick = { chooseDirectory(folder)?.let { folder = it } },
                shape = RoundedCornerShape(9.dp),
            ) { Text("Выбрать") }
        }
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = fileName,
            onValueChange = { fileName = it },
            label = { Text("Имя файла") },
            supportingText = { Text("Будет сохранено: ${outputFile.absolutePath}", color = Muted, maxLines = 2) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(9.dp),
        )
        Spacer(Modifier.height(10.dp))
        if (overwriteFile != null) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(9.dp),
                color = Warning.copy(alpha = .12f),
                border = androidx.compose.foundation.BorderStroke(1.dp, Warning.copy(alpha = .55f)),
            ) {
                Column(Modifier.padding(12.dp)) {
                    Text("Файл уже существует", fontWeight = FontWeight.SemiBold, color = Ink)
                    Text("Заменить ${overwriteFile?.name}?", fontSize = 12.sp, color = Muted)
                    Row(Modifier.align(Alignment.End)) {
                        TextButton(onClick = { overwriteFile = null }) { Text("Отмена", color = Muted) }
                        TextButton(onClick = {
                            overwriteFile?.let(onExport)
                            overwriteFile = null
                        }) { Text("Заменить", color = Warning) }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
        WideAction(
            if (state.exportInProgress) "Сохранение…" else "Сохранить Excel",
            onClick = {
                if (File(folder).isDirectory) {
                    if (outputFile.exists()) overwriteFile = outputFile else onExport(outputFile)
                }
            },
            enabled = !state.exportInProgress && state.history.pressures.any { it.isNotEmpty() } && File(folder).isDirectory,
        )
        if (state.exportInProgress) {
            Spacer(Modifier.height(9.dp))
            LinearProgressIndicator(Modifier.fillMaxWidth(), color = Primary, trackColor = Border)
            Spacer(Modifier.height(5.dp))
            Text("Формируем Excel-файл…", fontSize = 11.sp, color = Muted)
        } else if (state.exportResult != null) {
            Spacer(Modifier.height(9.dp))
            val resultText = state.exportResult.orEmpty()
            val success = resultText.startsWith("Excel успешно")
            Text(
                resultText,
                fontSize = 11.sp,
                lineHeight = 15.sp,
                color = if (success) Success else Danger,
                maxLines = 3,
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onSaveConfig, modifier = Modifier.weight(1f), shape = RoundedCornerShape(9.dp)) { Text("Сохранить конфигурацию") }
            OutlinedButton(onClick = onLoadConfig, modifier = Modifier.weight(1f), shape = RoundedCornerShape(9.dp)) { Text("Загрузить конфигурацию") }
        }
        Spacer(Modifier.height(14.dp))
        TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) { Text("Закрыть") }
    }
}

@Composable
private fun AxesDialog(current: List<AxisRange>, onDismiss: () -> Unit, onBack: () -> Unit, onApply: (List<AxisRange>) -> Unit) {
    val drafts = remember(current) { current.map { AxisDraft(it) } }
    val names = listOf("ГР1 / ПР1", "ГР2 / ПР2", "Скорость", "Ф", "Давление")
    DialogSurface("Оси графиков", onDismiss, 800.dp, onBack) {
        Row(Modifier.fillMaxWidth().padding(bottom = 7.dp)) {
            Text("График", Modifier.width(120.dp), fontSize = 12.sp, color = Muted, textAlign = TextAlign.Center)
            Text("Ось X: от / до / шаг", Modifier.weight(1f), fontSize = 12.sp, color = Muted, textAlign = TextAlign.Center)
            Spacer(Modifier.width(12.dp))
            Text("Ось Y: от / до / шаг", Modifier.weight(1f), fontSize = 12.sp, color = Muted, textAlign = TextAlign.Center)
        }
        Column(Modifier.heightIn(max = 450.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            drafts.forEachIndexed { index, draft -> AxisEditor(names[index], draft) }
        }
        Spacer(Modifier.height(18.dp))
        DialogActions(onDismiss, onReset = { onApply(SensorSettings().axes) }) { onApply(drafts.map(AxisDraft::toRange)) }
    }
}

private class AxisDraft(initial: AxisRange) {
    var xFrom by mutableStateOf(initial.xFrom?.let { format(it) }.orEmpty())
    var xTo by mutableStateOf(initial.xTo?.let { format(it) }.orEmpty())
    var xStep by mutableStateOf(initial.xStep?.let { format(it) }.orEmpty())
    var yFrom by mutableStateOf(initial.yFrom?.let { format(it) }.orEmpty())
    var yTo by mutableStateOf(initial.yTo?.let { format(it) }.orEmpty())
    var yStep by mutableStateOf(initial.yStep?.let { format(it) }.orEmpty())
    fun toRange() = AxisRange(parseNumber(xFrom), parseNumber(xTo), parseNumber(xStep), parseNumber(yFrom), parseNumber(yTo), parseNumber(yStep))
}

@Composable
private fun AxisEditor(name: String, draft: AxisDraft) {
    Surface(shape = RoundedCornerShape(9.dp), color = PanelAlt) {
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(name, Modifier.width(112.dp), fontSize = 12.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)
            AxisFields(draft.xFrom, { draft.xFrom = it }, draft.xTo, { draft.xTo = it }, draft.xStep, { draft.xStep = it }, Modifier.weight(1f))
            Spacer(Modifier.width(12.dp))
            AxisFields(draft.yFrom, { draft.yFrom = it }, draft.yTo, { draft.yTo = it }, draft.yStep, { draft.yStep = it }, Modifier.weight(1f))
        }
    }
}

@Composable
private fun AxisFields(from: String, onFrom: (String) -> Unit, to: String, onTo: (String) -> Unit, step: String, onStep: (String) -> Unit, modifier: Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        CompactField("от", from, onFrom, Modifier.weight(1f))
        CompactField("до", to, onTo, Modifier.weight(1f))
        CompactField("шаг", step, onStep, Modifier.weight(1f))
    }
}

@Composable
private fun NumberField(label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier) {
    OutlinedTextField(
        value = value, onValueChange = onChange, label = { Text(label, fontSize = 11.sp) },
        modifier = modifier, singleLine = true, shape = RoundedCornerShape(9.dp),
    )
}

@Composable
private fun CompactField(label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier) {
    BasicTextField(
        value = value,
        onValueChange = onChange,
        modifier = modifier.height(44.dp),
        singleLine = true,
        textStyle = LocalTextStyle.current.copy(color = Ink, fontSize = 11.sp, lineHeight = 14.sp, textAlign = TextAlign.Center),
        cursorBrush = SolidColor(Primary),
        decorationBox = { input ->
            Box(
                Modifier.fillMaxSize().border(1.dp, Border, RoundedCornerShape(7.dp)).padding(horizontal = 5.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (value.isEmpty()) Text(label, fontSize = 10.sp, color = Muted, textAlign = TextAlign.Center)
                input()
            }
        },
    )
}

@Composable
private fun DialogSurface(
    title: String,
    onDismiss: () -> Unit,
    width: Dp,
    onBack: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val backdropInteraction = remember { MutableInteractionSource() }
    val panelInteraction = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = .62f))
            .clickable(
                interactionSource = backdropInteraction,
                indication = null,
                onClick = onDismiss,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(.9f)
                .widthIn(max = width)
                .heightIn(max = 720.dp)
                .wrapContentHeight()
                .clickable(
                    interactionSource = panelInteraction,
                    indication = null,
                    onClick = {},
                ),
            shape = RoundedCornerShape(16.dp),
            color = Panel, shadowElevation = 16.dp,
        ) {
            Column(Modifier.padding(22.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (onBack != null) {
                        TextButton(onClick = onBack, contentPadding = PaddingValues(horizontal = 8.dp)) {
                            Text("← Назад", color = Muted)
                        }
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(title, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onDismiss) { Text("Закрыть", color = Muted) }
                }
                Spacer(Modifier.height(14.dp))
                content()
            }
        }
    }
}

@Composable
private fun DialogActions(onDismiss: () -> Unit, onReset: (() -> Unit)? = null, onApply: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (onReset != null) TextButton(onClick = onReset) { Text("Сбросить", color = Muted) }
        Spacer(Modifier.weight(1f))
        TextButton(onClick = onDismiss) { Text("Отмена", color = Muted) }
        Spacer(Modifier.width(6.dp))
        Button(onClick = onApply, shape = RoundedCornerShape(9.dp)) { Text("Применить") }
    }
}

@Composable
private fun WideAction(text: String, onClick: () -> Unit, enabled: Boolean = true) {
    Button(onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(9.dp)) { Text(text) }
}

private fun chooseFile(title: String, mode: Int, defaultName: String?): File? {
    val dialog = FileDialog(null as Frame?, title, mode)
    if (defaultName != null) dialog.file = defaultName
    dialog.isVisible = true
    val directory = dialog.directory ?: return null
    val name = dialog.file ?: return null
    return File(directory, name)
}

private fun chooseDirectory(initialPath: String): String? {
    val chooser = JFileChooser(File(initialPath)).apply {
        dialogTitle = "Выберите папку"
        fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
        isAcceptAllFileFilterUsed = false
    }
    return if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) chooser.selectedFile.absolutePath else null
}

private fun parseNumber(value: String): Double? = value.trim().replace(',', '.').takeIf(String::isNotEmpty)?.toDoubleOrNull()
private fun format(value: Double, decimals: Int = 3): String = String.format(Locale.US, "%.${decimals}f", value)
private fun axisLabel(value: Double): String = when {
    abs(value) >= 10.0 || value == kotlin.math.floor(value) -> String.format(Locale.US, "%.0f", value)
    abs(value) >= 1.0 -> String.format(Locale.US, "%.1f", value)
    else -> String.format(Locale.US, "%.2f", value)
}
private fun whole(value: Double): String = if (value.isFinite()) kotlin.math.round(value).toLong().toString() else "—"
private fun decimalComma(value: Double, decimals: Int): String =
    if (value.isFinite()) String.format(Locale("ru", "RU"), "%.${decimals}f", value) else "—"

private fun niceStep(value: Double): Double {
    if (!value.isFinite() || value <= 0.0) return 1.0
    val magnitude = Math.pow(10.0, kotlin.math.floor(kotlin.math.log10(value)))
    val normalized = value / magnitude
    return when {
        normalized <= 1.0 -> magnitude
        normalized <= 2.0 -> 2.0 * magnitude
        normalized <= 5.0 -> 5.0 * magnitude
        else -> 10.0 * magnitude
    }
}
