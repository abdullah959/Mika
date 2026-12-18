package com.wangzan101.mika.smart

import android.content.Context

/** How long Smart mode stays ON after the toggle or the last Smart task keeps it alive. */
enum class SmartModeDuration(val storageValue: String, val minutes: Int?) {
    FIVE("5", 5),
    TEN("10", 10),
    FIFTEEN("15", 15),
    THIRTY("30", 30),
    UNTIL_OFF("until_off", null),
    ;

    companion object {
        val DEFAULT = TEN

        /** Parses a stored value; anything unknown (including null) falls back to [DEFAULT]. */
        fun parse(raw: String?): SmartModeDuration =
            entries.firstOrNull { it.storageValue == raw?.trim()?.lowercase() } ?: DEFAULT
    }
}

private const val MINUTE_MS = 60_000L

/**
 * Smart mode state kept in SharedPreferences.
 *
 * OFF (default): OpenCode and its sandbox never run; Nusa's native chat/phone tools handle everything.
 * ON: Smart mode is active until [activeUntil] (or until turned off when duration is [SmartModeDuration.UNTIL_OFF]).
 * Once the chosen time runs out the state turns itself OFF on the next read/tick, so a forgotten toggle
 * cannot keep the heavy runtime alive.
 */
data class SmartModeState(
    val enabled: Boolean = false,
    val duration: SmartModeDuration = SmartModeDuration.DEFAULT,
    /** Epoch millis when Smart mode turns OFF by itself; null while enabled means "until I turn it off". */
    val activeUntil: Long? = null,
) {
    fun remainingMs(now: Long): Long? =
        if (!enabled) null else activeUntil?.let { (it - now).coerceAtLeast(0L) }

    fun expired(now: Long): Boolean = enabled && activeUntil != null && now >= activeUntil

    /** Countdown for the button/sheet; null when OFF or when the duration is "until I turn it off". */
    fun countdown(now: Long): String? = remainingMs(now)?.let(::formatSmartCountdown)

    fun start(now: Long): SmartModeState =
        copy(enabled = true, activeUntil = duration.minutes?.let { now + it * MINUTE_MS })

    fun stop(): SmartModeState = copy(enabled = false, activeUntil = null)

    /** Changing the duration while ON resets the remaining time from now. */
    fun withDuration(next: SmartModeDuration, now: Long): SmartModeState =
        if (enabled) copy(duration = next, activeUntil = next.minutes?.let { now + it * MINUTE_MS })
        else copy(duration = next, activeUntil = null)
}

/** "9:59" style countdown, rounded up so 59.1s still reads 1:00 and 0s reads 0:00. */
fun formatSmartCountdown(remainingMs: Long): String {
    val seconds = ((remainingMs.coerceAtLeast(0L) + 999L) / 1000L)
    val minutes = seconds / 60L
    val rest = seconds % 60L
    return String.format(java.util.Locale.US, "%d:%02d", minutes, rest)
}

object SmartModeStore {
    const val PREFS = "smart_mode"
    const val KEY_ENABLED = "enabled"
    const val KEY_DURATION = "duration"
    const val KEY_ACTIVE_UNTIL = "active_until"

    fun get(context: Context, now: Long = System.currentTimeMillis()): SmartModeState {
        val prefs = prefs(context)
        val state = SmartModeState(
            enabled = prefs.getBoolean(KEY_ENABLED, false),
            duration = SmartModeDuration.parse(prefs.getString(KEY_DURATION, null)),
            activeUntil = prefs.getLong(KEY_ACTIVE_UNTIL, 0L).takeIf { it > 0L },
        )
        if (state.expired(now)) {
            val stopped = state.stop()
            write(context, stopped)
            return stopped
        }
        return state
    }

    fun setEnabled(context: Context, enabled: Boolean, now: Long = System.currentTimeMillis()) {
        val state = get(context, now)
        write(context, if (enabled) state.start(now) else state.stop())
    }

    fun setDuration(context: Context, duration: SmartModeDuration, now: Long = System.currentTimeMillis()) {
        val state = get(context, now)
        write(context, state.withDuration(duration, now))
    }

    /** Restarts the countdown after new Smart work; leaves "until I turn it off" and OFF alone. */
    fun touch(context: Context, now: Long = System.currentTimeMillis()) {
        val state = get(context, now)
        if (!state.enabled) return
        val minutes = state.duration.minutes ?: return
        write(context, state.copy(activeUntil = now + minutes * MINUTE_MS))
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun write(context: Context, state: SmartModeState) {
        prefs(context).edit()
            .putBoolean(KEY_ENABLED, state.enabled)
            .putString(KEY_DURATION, state.duration.storageValue)
            .putLong(KEY_ACTIVE_UNTIL, state.activeUntil ?: 0L)
            .apply()
    }
}
