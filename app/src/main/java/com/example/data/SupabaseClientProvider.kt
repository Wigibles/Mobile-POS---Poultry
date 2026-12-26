package com.example.data

import com.example.BuildConfig
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.createSupabaseClient
import io.github.jan.supabase.logging.LogLevel
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.realtime.Realtime
import io.github.jan.supabase.storage.Storage

/**
 * Values come from `.env` / `.env.example` via the Secrets Gradle plugin
 * (BuildConfig.SUPABASE_URL / SUPABASE_ANON_KEY). Only the publishable
 * (anon) key belongs in the app — never the service_role secret.
 */
object SupabaseConfig {
    private const val PLACEHOLDER_URL_MARKER = "YOUR_PROJECT_REF"
    private const val PLACEHOLDER_KEY_MARKER = "YOUR_SUPABASE"

    val url: String get() = BuildConfig.SUPABASE_URL.trim()
    val anonKey: String get() = BuildConfig.SUPABASE_ANON_KEY.trim()

    val isConfigured: Boolean
        get() = url.isNotBlank() && anonKey.isNotBlank() &&
            !url.contains(PLACEHOLDER_URL_MARKER) &&
            !anonKey.contains(PLACEHOLDER_KEY_MARKER)
}

object SupabaseClientProvider {
    @Volatile
    private var instance: SupabaseClient? = null

    fun getInstance(): SupabaseClient =
        instance ?: synchronized(this) {
            instance ?: buildClient().also { instance = it }
        }

    private fun buildClient(): SupabaseClient =
        createSupabaseClient(
            supabaseUrl = SupabaseConfig.url,
            supabaseKey = SupabaseConfig.anonKey,
        ) {
            // Avoid noisy SDK logs (never log tokens in production builds).
            defaultLogLevel = LogLevel.ERROR
            // Session is stored in Android's app-private SharedPreferences by the SDK.
            install(Auth) {
                alwaysAutoRefresh = true
                autoLoadFromStorage = true
            }
            install(Postgrest)
            install(Realtime)
            install(Storage)
        }
}
