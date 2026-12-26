package com.example.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.ui.theme.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

private val Context.uiPrefsDataStore by preferencesDataStore(name = "alyn_ui_prefs")

/** Persists local UI display preferences (such as Light / Dark / System theme). */
class ThemePreferences(private val context: Context) {
    val themeMode: Flow<ThemeMode> = context.uiPrefsDataStore.data
        .catch { e -> if (e is IOException) emit(androidx.datastore.preferences.core.emptyPreferences()) else throw e }
        .map { prefs ->
            val raw = prefs[KEY_THEME_MODE]
            ThemeMode.entries.firstOrNull { it.name == raw } ?: ThemeMode.LIGHT
        }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.uiPrefsDataStore.edit { prefs ->
            prefs[KEY_THEME_MODE] = mode.name
        }
    }

    private companion object {
        val KEY_THEME_MODE = stringPreferencesKey("theme_mode")
    }
}
