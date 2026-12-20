package com.ishar.doom

import android.content.Context
import android.content.SharedPreferences

/**
 * Safe mode (Doom 1.0.14, Fase 4).
 *
 * The renderer-death cap already existed: three renderer deaths in 60 s
 * stopped the recreate loop. It only showed the generic load-failure
 * screen, and an app-level crash had no counter at all. Safe mode closes
 * both gaps with the same 3-in-60 s rule:
 *
 * - Renderer deaths still count in [BrowserFrame]; past the cap the app
 *   enters safe mode instead of looping recreates.
 * - App crashes are recorded by an uncaught-exception handler installed
 *   in [MainActivity]; three crashes in 60 s enter safe mode on the next
 *   launch.
 *
 * In safe mode the native player is off and the WebView runs plain, with
 * no JS automation installed — the two moving parts most likely to crash
 * again. The overlay offers Retry (reload, stay safe) and "Kembali ke
 * mode normal" (clear the flag, reload with automation and native play).
 * Safe mode survives a restart (it is stored in SharedPreferences) until
 * the user leaves it.
 */
internal object CrashCounter {
    const val WINDOW_MILLIS = 60_000L
    const val MAX_CRASHES = 3

    /** True when [crashTimes] already holds [MAX_CRASHES] crashes inside the window ending at [nowMillis]. */
    fun shouldEnterSafeMode(crashTimes: List<Long>, nowMillis: Long): Boolean =
        prunedTimes(crashTimes, nowMillis).size >= MAX_CRASHES

    /** Only the crashes inside the window ending at [nowMillis]; older ones can never trip the cap. */
    fun prunedTimes(crashTimes: List<Long>, nowMillis: Long): List<Long> =
        crashTimes.filter { nowMillis - it in 0..WINDOW_MILLIS }
}

/** Thin SharedPreferences storage for the safe-mode flag and crash times. */
internal class SafeModeStore(context: Context) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isSafeMode(): Boolean = prefs.getBoolean(KEY_SAFE_MODE, false)

    fun setSafeMode(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_SAFE_MODE, enabled).apply()
    }

    /**
     * Records one app crash at [nowMillis] and returns true when the
     * 3-in-60 s cap is reached, i.e. the next launch must start in safe mode.
     */
    fun recordCrash(nowMillis: Long): Boolean {
        val times = loadCrashTimes().toMutableList().apply { add(nowMillis) }
        val pruned = CrashCounter.prunedTimes(times, nowMillis)
        prefs.edit().putString(KEY_CRASH_TIMES, pruned.joinToString(",")).apply()
        return CrashCounter.shouldEnterSafeMode(pruned, nowMillis)
    }

    private fun loadCrashTimes(): List<Long> =
        prefs.getString(KEY_CRASH_TIMES, null)
            ?.split(",")
            ?.mapNotNull { it.toLongOrNull() }
            ?: emptyList()

    companion object {
        const val PREFS_NAME = "doom_safe_mode"
        const val KEY_SAFE_MODE = "safe_mode"
        const val KEY_CRASH_TIMES = "crash_times"
    }
}
