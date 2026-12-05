package ru.investnavigator.app.feature

import ru.investnavigator.app.chart.Candle
import java.time.LocalTime
import java.time.ZoneOffset

// Synthetic 15-minute OHLCV fixture. Aggregation reproduces the SBER daily snapshot.
// The 15:30 bar accepts the final five prints during educational playback.
internal val sberQuarterHours by lazy {
    val rows = """
        12:00 255.10 256.40 254.60 255.85 3000
        12:15 255.85 256.05 253.20 254.00 4000
        12:30 254.00 255.70 253.90 255.40 2500
        12:45 255.40 257.05 255.00 256.90 3000
        13:00 256.90 258.20 256.65 257.80 3000
        13:15 257.80 258.30 256.95 257.30 2000
        13:30 257.30 259.10 257.05 258.85 3500
        13:45 258.85 259.30 258.30 258.55 2500
        14:00 258.55 260.20 258.15 259.95 3500
        14:15 259.95 261.75 259.60 261.40 4000
        14:30 261.40 262.40 260.85 261.05 4000
        14:45 261.05 261.25 259.50 259.90 3000
        15:00 259.90 260.55 259.20 260.15 2500
        15:15 260.15 260.75 259.90 260.20 2000
        15:30 260.20 260.35 259.75 260.00 2500
    """.trimIndent()
    rows.lines().map { row ->
        val values = row.split(' ')
        val date = fixtureTime.toLocalDate()
        val time = date.atTime(LocalTime.parse(values[0])).atOffset(ZoneOffset.UTC)
        Candle(time, values[1], values[2], values[3], values[4], values[5], true, date)
    }
}
