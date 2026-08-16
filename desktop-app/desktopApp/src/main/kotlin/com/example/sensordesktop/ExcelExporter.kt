package com.example.sensordesktop

import org.apache.poi.ss.usermodel.CellStyle
import org.apache.poi.xssf.streaming.SXSSFWorkbook
import java.io.File
import kotlin.math.round

object ExcelExporter {
    fun export(state: DashboardState, file: File) {
        val workbook = SXSSFWorkbook(500).apply { setCompressTempFiles(true) }
        val timeStyle: CellStyle = workbook.createCellStyle().apply {
            dataFormat = workbook.createDataFormat().getFormat("0.000")
        }
        val threeDecimalStyle = workbook.createCellStyle().apply {
            dataFormat = workbook.createDataFormat().getFormat("0.000")
        }
        val twoDecimalStyle = workbook.createCellStyle().apply {
            dataFormat = workbook.createDataFormat().getFormat("0.00")
        }
        val integerStyle = workbook.createCellStyle().apply {
            dataFormat = workbook.createDataFormat().getFormat("0")
        }
        try {
            createSheet(
                workbook, "Перемещение",
                listOf("Скорость 1", "Скорость 2", "Перемещение 1", "Перемещение 2"),
                state.history.speeds + state.history.displacements,
                state.settings.sampleIntervalMs,
                timeStyle,
                listOf(threeDecimalStyle, threeDecimalStyle, integerStyle, integerStyle),
            )
            createSheet(
                workbook, "Давление",
                List(5) { "Д${it + 1}, бар" }, state.history.pressures,
                state.settings.sampleIntervalMs, timeStyle,
                List(5) { twoDecimalStyle },
            )
            createSheet(
                workbook, "Ф",
                listOf("Ф"), listOf(state.history.phi),
                state.settings.sampleIntervalMs, timeStyle,
                listOf(threeDecimalStyle),
            )
            createSheet(
                workbook, "Q",
                listOf("Q1, л/мин", "Q2, л/мин", "Qобщ, л/мин"), state.history.flows,
                state.settings.sampleIntervalMs, timeStyle,
                List(3) { threeDecimalStyle },
            )
            createRelaySheet(workbook, state.history.relayStates, state.settings.sampleIntervalMs, timeStyle)
            file.outputStream().use(workbook::write)
        } finally {
            workbook.dispose()
            workbook.close()
        }
    }

    private fun createSheet(
        workbook: SXSSFWorkbook,
        name: String,
        headers: List<String>,
        series: List<List<DataPoint>>,
        intervalMs: Int,
        timeStyle: CellStyle,
        valueStyles: List<CellStyle>,
    ) {
        val sheet = workbook.createSheet(name)
        val header = sheet.createRow(0)
        header.createCell(0).setCellValue("Время, с")
        headers.forEachIndexed { index, value -> header.createCell(index + 1).setCellValue(value) }
        val maxTime = series.maxOfOrNull { it.lastOrNull()?.time ?: 0.0 } ?: 0.0
        val step = intervalMs.coerceAtLeast(1) / 1000.0
        var time = 0.0
        var rowIndex = 1
        while (time <= maxTime + step / 2) {
            val row = sheet.createRow(rowIndex++)
            row.createCell(0).apply { setCellValue(round(time * 1000.0) / 1000.0); cellStyle = timeStyle }
            series.forEachIndexed { index, points ->
                interpolate(points, time)?.let { value ->
                    row.createCell(index + 1).apply {
                        setCellValue(value)
                        cellStyle = valueStyles.getOrElse(index) { valueStyles.last() }
                    }
                }
            }
            time += step
        }
        repeat(headers.size + 1) { sheet.setColumnWidth(it, if (it == 0) 3_500 else 5_000) }
    }

    private fun createRelaySheet(
        workbook: SXSSFWorkbook,
        events: List<Pair<Double, List<Boolean>>>,
        intervalMs: Int,
        timeStyle: CellStyle,
    ) {
        val sheet = workbook.createSheet("Реле")
        val header = sheet.createRow(0)
        header.createCell(0).setCellValue("Время, с")
        repeat(4) { header.createCell(it + 1).setCellValue("Реле ${it + 1}") }
        val maxTime = events.lastOrNull()?.first ?: 0.0
        val step = intervalMs.coerceAtLeast(1) / 1000.0
        var time = 0.0
        var eventIndex = 0
        var states = List(4) { false }
        var rowIndex = 1
        while (time <= maxTime + step / 2) {
            while (eventIndex < events.size && events[eventIndex].first <= time) states = events[eventIndex++].second
            val row = sheet.createRow(rowIndex++)
            row.createCell(0).apply { setCellValue(round(time * 1000.0) / 1000.0); cellStyle = timeStyle }
            repeat(4) { row.createCell(it + 1).setCellValue(if (states.getOrElse(it) { false }) 1.0 else 0.0) }
            time += step
        }
        repeat(5) { sheet.setColumnWidth(it, 3_500) }
    }

    private fun interpolate(points: List<DataPoint>, time: Double): Double? {
        if (points.isEmpty()) return null
        if (time <= points.first().time) return points.first().value
        if (time >= points.last().time) return points.last().value
        var low = 0
        var high = points.lastIndex
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (points[mid].time < time) low = mid + 1 else high = mid - 1
        }
        val right = points[low]
        val left = points[low - 1]
        val ratio = (time - left.time) / (right.time - left.time)
        return left.value + (right.value - left.value) * ratio
    }
}
