package com.example.m120

object MeasurementParser {
    /** Возвращает дистанцию в метрах или null, если это не замер. */
    fun parse(data: ByteArray): Double? {
        // Вариант 1: бинарный кадр Mileseey — дистанция в мм (4 байта)
        if (data.size >= 8 && data[0] == 0xAA.toByte()) {
            for (off in 2..data.size - 4) {
                val mm = ((data[off].toLong() and 0xFF) shl 24) or
                        ((data[off + 1].toLong() and 0xFF) shl 16) or
                        ((data[off + 2].toLong() and 0xFF) shl 8) or
                        (data[off + 3].toLong() and 0xFF)
                if (mm in 30..120_000) return mm / 1000.0
            }
        }
        // Вариант 2: текст вида "12.345m"
        val text = data.toString(Charsets.US_ASCII)
        Regex("""(\d+\.?\d*)\s*m""").find(text)?.let {
            return it.groupValues[1].toDoubleOrNull()
        }
        return null
    }
}