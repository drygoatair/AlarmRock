package org.snrkl.pebblealarm.data

enum class VibrationPattern(val displayName: String) {
    SHORT_PULSE("Short pulse"),   // 100ms on × 3
    DOUBLE_TAP("Double tap"),     // 200ms, gap, 200ms
    LONG_BURST("Long burst"),     // 800ms continuous
    ESCALATING("Escalating")      // 100, 200, 400, 800ms growing
}
