package com.example.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.ui.theme.AppFontScale
import com.example.ui.theme.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

private val Context.uiPrefsDataStore by preferencesDataStore(name = "alyn_ui_prefs")

/** Persists local UI display preferences (theme mode and text size scale) per device. */
class ThemePreferences(private val context: Context) {
    val themeMode: Flow<ThemeMode> = context.uiPrefsDataStore.data
        .catch { e -> if (e is IOException) emit(androidx.datastore.preferences.core.emptyPreferences()) else throw e }
        .map { prefs ->
            val raw = prefs[KEY_THEME_MODE]
            ThemeMode.entries.firstOrNull { it.name == raw } ?: ThemeMode.LIGHT
        }

    val fontScale: Flow<AppFontScale> = context.uiPrefsDataStore.data
        .catch { e -> if (e is IOException) emit(androidx.datastore.preferences.core.emptyPreferences()) else throw e }
        .map { prefs ->
            val raw = prefs[KEY_FONT_SCALE]
            AppFontScale.entries.firstOrNull { it.name == raw } ?: AppFontScale.NORMAL
        }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.uiPrefsDataStore.edit { prefs ->
            prefs[KEY_THEME_MODE] = mode.name
        }
    }

    suspend fun setFontScale(scale: AppFontScale) {
        context.uiPrefsDataStore.edit { prefs ->
            prefs[KEY_FONT_SCALE] = scale.name
        }
    }

    private companion object {
        val KEY_THEME_MODE = stringPreferencesKey("theme_mode")
        val KEY_FONT_SCALE = stringPreferencesKey("font_scale")
    }
}
