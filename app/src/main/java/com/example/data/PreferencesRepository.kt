package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.drexPrefsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "drex_ai_preferences"
)

class PreferencesRepository(context: Context) {
    private val dataStore = context.applicationContext.drexPrefsDataStore

    private val themeKey = stringPreferencesKey("theme_preference")
    private val languageKey = stringPreferencesKey("default_language")

    val themePreference: Flow<ThemePreference> = dataStore.data.map { prefs ->
        ThemePreference.fromCode(prefs[themeKey])
    }

    val defaultLanguage: Flow<AppLanguage> = dataStore.data.map { prefs ->
        AppLanguage.fromCode(prefs[languageKey])
    }

    suspend fun setThemePreference(preference: ThemePreference) {
        dataStore.edit { prefs ->
            prefs[themeKey] = preference.code
        }
    }

    suspend fun setDefaultLanguage(language: AppLanguage) {
        dataStore.edit { prefs ->
            prefs[languageKey] = language.code
        }
    }
}
