package org.snrkl.pebblealarm.data

data class AlarmIconDef(val index: Int, val name: String, val codepoint: Int, val emoji: String) {
    /** The Unicode character string for this icon (from the uicons font). */
    val char: String get() = String(Character.toChars(codepoint))
    /** Display label shown in pickers: emoji + name. */
    val displayLabel: String get() = "$emoji  $name"
}

object AlarmIcons {
    val ALL: List<AlarmIconDef> = listOf(
        AlarmIconDef( 0, "Alarm",       0xE06A, "⏰"),
        AlarmIconDef( 1, "Snooze",      0xE06E, "😴"),
        AlarmIconDef( 2, "Reminder",    0xE1DE, "🔔"),
        AlarmIconDef( 3, "Coffee",      0xED8E, "☕"),
        AlarmIconDef( 4, "Morning",     0xF331, "☀️"),
        AlarmIconDef( 5, "Sunrise",     0xF338, "🌅"),
        AlarmIconDef( 6, "Evening",     0xF33B, "🌇"),
        AlarmIconDef( 7, "Night",       0xED67, "🌙"),
        AlarmIconDef( 8, "Run",         0xF0D9, "🏃"),
        AlarmIconDef( 9, "Gym",         0xE73B, "🏋️"),
        AlarmIconDef(10, "Meditation",  0xECD2, "🧘"),
        AlarmIconDef(11, "Work",        0xE2EA, "💼"),
        AlarmIconDef(12, "School",      0xF10F, "🏫"),
        AlarmIconDef(13, "Home",        0xEA8B, "🏠"),
        AlarmIconDef(14, "Health",      0xEA5A, "❤️"),
        AlarmIconDef(15, "Favourite",   0xF2E0, "⭐"),
        AlarmIconDef(16, "Music",       0xEDA3, "🎵"),
        AlarmIconDef(17, "Travel",      0xEF56, "✈️"),
        AlarmIconDef(18, "Train",       0xF440, "🚂"),
        AlarmIconDef(19, "Cycling",     0xE1F5, "🚲"),
        AlarmIconDef(20, "Dog walk",    0xE6EF, "🐕"),
        AlarmIconDef(21, "Goal",        0xF48F, "🏆"),
        AlarmIconDef(22, "Drive",       0xF2F7, "🚗"),
        AlarmIconDef(23, "Taxi",        0xF394, "🚕"),
        AlarmIconDef(24, "Appointment", 0xF068, "📅"),
    )

    fun forIndex(index: Int): AlarmIconDef = ALL.getOrElse(index) { ALL[0] }
}
