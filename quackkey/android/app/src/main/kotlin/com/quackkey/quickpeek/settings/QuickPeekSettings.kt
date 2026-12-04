package com.quackkey.quickpeek.settings

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.quickPeekSettingsStore by preferencesDataStore("quickpeek_settings")

enum class PopupSide { LEFT, RIGHT }
enum class TriggerMode { SINGLE, DOUBLE }

data class QuickPeekPreferences(
    val consentGiven: Boolean = false,
    val active: Boolean = true,
    val paused: Boolean = false,
    val popupSide: PopupSide = PopupSide.RIGHT,
    val triggerMode: TriggerMode = TriggerMode.SINGLE,
    val timeoutSeconds: Int = 3,
    val haptics: Boolean = true,
    val blockScreenshots: Boolean = false,
)

class QuickPeekSettings(private val context: Context) {
    private val consent = booleanPreferencesKey("consent_given")
    private val active = booleanPreferencesKey("active")
    private val paused = booleanPreferencesKey("paused")
    private val popupSide = intPreferencesKey("popup_side")
    private val triggerMode = intPreferencesKey("trigger_mode")
    private val timeoutSeconds = intPreferencesKey("timeout_seconds")
    private val haptics = booleanPreferencesKey("haptics")
    private val blockScreenshots = booleanPreferencesKey("block_screenshots")

    val preferences: Flow<QuickPeekPreferences> =
        context.quickPeekSettingsStore.data.map { preferences ->
            QuickPeekPreferences(
                consentGiven = preferences[consent] ?: false,
                active = preferences[active] ?: true,
                paused = preferences[paused] ?: false,
                popupSide = PopupSide.entries.getOrElse(preferences[popupSide] ?: 1) { PopupSide.RIGHT },
                triggerMode = TriggerMode.entries.getOrElse(preferences[triggerMode] ?: 0) { TriggerMode.SINGLE },
                timeoutSeconds = (preferences[timeoutSeconds] ?: 3).coerceIn(1, 10),
                haptics = preferences[haptics] ?: true,
                blockScreenshots = preferences[blockScreenshots] ?: false,
            )
        }

    suspend fun setConsentGiven(value: Boolean) {
        context.quickPeekSettingsStore.edit { it[consent] = value }
    }

    suspend fun setActive(value: Boolean) {
        context.quickPeekSettingsStore.edit { it[active] = value }
    }

    suspend fun setPaused(value: Boolean) {
        context.quickPeekSettingsStore.edit { it[paused] = value }
    }

    suspend fun setPopupSide(value: PopupSide) {
        context.quickPeekSettingsStore.edit { it[popupSide] = value.ordinal }
    }

    suspend fun setTriggerMode(value: TriggerMode) {
        context.quickPeekSettingsStore.edit { it[triggerMode] = value.ordinal }
    }

    suspend fun setTimeoutSeconds(value: Int) {
        context.quickPeekSettingsStore.edit { it[timeoutSeconds] = value.coerceIn(1, 10) }
    }

    suspend fun setHaptics(value: Boolean) {
        context.quickPeekSettingsStore.edit { it[haptics] = value }
    }

    suspend fun setBlockScreenshots(value: Boolean) {
        context.quickPeekSettingsStore.edit { it[blockScreenshots] = value }
    }
}
