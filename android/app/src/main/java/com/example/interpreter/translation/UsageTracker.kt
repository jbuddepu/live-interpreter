package com.example.interpreter.translation

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

interface UsageStore {
    fun getLong(key: String, defaultValue: Long): Long
    fun putLong(key: String, value: Long)
}

class SharedPreferencesUsageStore(context: Context) : UsageStore {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun getLong(key: String, defaultValue: Long): Long = prefs.getLong(key, defaultValue)

    override fun putLong(key: String, value: Long) {
        prefs.edit().putLong(key, value).apply()
    }

    companion object {
        private const val PREFS_NAME = "azure_usage_tracker"
    }
}

class UsageTracker(
    private val store: UsageStore,
    private val monthProvider: () -> String = {
        SimpleDateFormat("yyyy-MM", Locale.US).format(Date())
    },
) {
    constructor(context: Context) : this(SharedPreferencesUsageStore(context))

    @Volatile
    private var accumulatedFractionSec: Double = 0.0

    fun currentMonthKey(): String = monthProvider()

    fun getUsedSeconds(): Long {
        return store.getLong(keyForCurrentMonth(), 0L)
    }

    fun getRemainingSeconds(): Long {
        return (HARD_LIMIT_SECONDS - getUsedSeconds()).coerceAtLeast(0L)
    }

    fun isWarningReached(): Boolean = getUsedSeconds() >= WARNING_LIMIT_SECONDS

    fun isLimitReached(): Boolean = getUsedSeconds() >= HARD_LIMIT_SECONDS

    fun addAudioSamples(sampleCount: Int, sampleRateHz: Int = 16_000): Long {
        if (sampleCount <= 0) return getUsedSeconds()
        accumulatedFractionSec += sampleCount.toDouble() / sampleRateHz.toDouble()
        val wholeSeconds = accumulatedFractionSec.toLong()
        if (wholeSeconds >= 1L) {
            accumulatedFractionSec -= wholeSeconds.toDouble()
            val key = keyForCurrentMonth()
            val updated = store.getLong(key, 0L) + wholeSeconds
            store.putLong(key, updated)
            return updated
        }
        return getUsedSeconds()
    }

    private fun keyForCurrentMonth(): String = "usage_sec_${currentMonthKey()}"

    companion object {
        const val WARNING_LIMIT_SECONDS: Long = 14_400L // 4.0 hours
        const val HARD_LIMIT_SECONDS: Long = 16_200L    // 4.5 hours (F0 free tier limit is 5 h/month)
    }
}
