package com.example.sensordesktop

import com.fazecast.jSerialComm.SerialPort
import java.io.EOFException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

object Esp32Protocol {
    private const val HEADER = 0xEE
    private const val ADDRESS = 0x01

    val handshake: ByteArray = byteArrayOf(HEADER.toByte(), ADDRESS.toByte(), 0x04)

    fun command(code: Int, data: ByteArray = byteArrayOf()): ByteArray {
        var checksum = ADDRESS xor code xor data.size
        data.forEach { checksum = checksum xor (it.toInt() and 0xFF) }
        return byteArrayOf(HEADER.toByte(), ADDRESS.toByte(), code.toByte(), data.size.toByte()) +
            data + byteArrayOf(checksum.toByte())
    }

    fun waitForSignature(input: InputStream, port: SerialPort, timeoutMs: Long = 4_500): Boolean {
        val signature = byteArrayOf(0xAA.toByte(), 0x55, 'I'.code.toByte(), 'G'.code.toByte(), 'R'.code.toByte())
        val window = ArrayDeque<Byte>()
        val deadline = System.currentTimeMillis() + timeoutMs
        while (port.isOpen && System.currentTimeMillis() < deadline && !Thread.currentThread().isInterrupted) {
            if (input.available() <= 0) {
                Thread.sleep(5)
                continue
            }
            val value = input.read()
            if (value < 0) continue
            if (window.size == signature.size) window.removeFirst()
            window.addLast(value.toByte())
            if (window.size == signature.size && window.toByteArray().contentEquals(signature)) return true
        }
        return false
    }

    fun readPacket(input: InputStream, port: SerialPort): SensorPacket? {
        var header: Int
        do header = readByte(input, port) while (header != HEADER)

        val address = readByte(input, port)
        val command = readByte(input, port)
        val length = readByte(input, port)
        if (address != ADDRESS || length !in 0..64) return null

        val data = ByteArray(length)
        for (index in data.indices) data[index] = readByte(input, port).toByte()
        val checksum = readByte(input, port)
        var expected = address xor command xor length
        data.forEach { expected = expected xor (it.toInt() and 0xFF) }
        if (checksum != expected) return null

        fun floats(expectedCount: Int): List<Double>? {
            if (data.size != expectedCount * 4) return null
            val buffer = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
            return List(expectedCount) { buffer.float.toDouble() }
        }

        return when {
            command == 0x05 -> floats(5)?.let(SensorPacket::Pressure)
            command == 0x06 -> floats(2)?.let { SensorPacket.Speed(it[0], it[1]) }
            command == 0x07 -> floats(2)?.let { SensorPacket.Displacement(it[0], it[1]) }
            command == 0x28 && data.size == 4 -> SensorPacket.Interval(
                ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).int,
            )
            command == 0x10 && data.size == 4 -> SensorPacket.Relays(data.map { it.toInt() != 0 })
            command in 0x10..0x13 && data.size == 1 -> SensorPacket.Relay(command - 0x10, data[0].toInt() == 1)
            else -> null
        }
    }

    private fun readByte(input: InputStream, port: SerialPort): Int {
        while (port.isOpen && !Thread.currentThread().isInterrupted) {
            if (input.available() > 0) {
                val value = input.read()
                if (value >= 0) return value
            }
            Thread.sleep(5)
        }
        throw EOFException("Последовательный порт закрыт")
    }
}
