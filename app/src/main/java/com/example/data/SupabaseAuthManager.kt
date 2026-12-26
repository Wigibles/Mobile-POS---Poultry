package com.example.data

import android.content.Context
import android.util.Log
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.providers.builtin.Email
import io.github.jan.supabase.auth.status.SessionStatus
import io.github.jan.supabase.postgrest.from
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

private val Context.authDataStore by preferencesDataStore(name = "supabase_session")

/** App-level auth state. [SignedIn.role] always comes from the server-side profiles row. */
sealed interface AuthState {
    data object Loading : AuthState
    data object SignedOut : AuthState
    data class SignedIn(
        val userId: String,
        val email: String,
        val role: Role,
        val displayName: String
    ) : AuthState
}

/** A message that is safe and useful to show directly to the shop staff. */
class AuthException(message: String) : Exception(message)

@Serializable
private data class ProfileRow(
    val id: String,
    val role: String,
    @SerialName("display_name") val displayName: String = ""
)

/**
 * Supabase Auth email/password sign-in + local session/profile cache.
 *
 * The Supabase SDK persists the access/refresh token and auto-refreshes it. We separately
 * cache the staff profile (role + display name) in DataStore so an offline restart still
 * knows who is signed in and can show the right screens / queue sales for later sync.
 * Security never depends on this cache: every RLS policy re-reads public.profiles using
 * the JWT's auth.uid().
 */
class SupabaseAuthManager(
    private val context: Context,
    private val supabase: SupabaseClient
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow<AuthState>(AuthState.Loading)
    val state: StateFlow<AuthState> = _state.asStateFlow()
    private val profileMutex = Mutex()

    init {
        scope.launch {
            restoreSession()
            supabase.auth.sessionStatus.collect { status ->
                when (status) {
                    is SessionStatus.NotAuthenticated -> {
                        if (_state.value is AuthState.SignedIn) {
                            clearCache()
                            _state.value = AuthState.SignedOut
                        }
                    }

                    is SessionStatus.Authenticated -> {
                        // Covers sign-in paths not initiated by signIn() (e.g. a late/storage
                        // restoration after initialization timed out) and account switches.
                        val uid = status.session.user?.id ?: return@collect
                        val current = _state.value
                        if (current is AuthState.Loading ||
                            (current is AuthState.SignedOut || (current is AuthState.SignedIn && current.userId != uid))
                        ) {
                            loadProfileOrSignOut(uid)
                        }
                    }

                    else -> Unit // Initializing / RefreshFailure: keep the cached state if we have one
                }
            }
        }
    }

    private suspend fun restoreSession() {
        try {
            supabase.auth.awaitInitialization()
        } catch (e: Exception) {
            Log.w(TAG, "Auth initialization failed", e)
        }

        val hasServerSession = supabase.auth.currentSessionOrNull() != null
        val cached = readCache()
        when {
            hasServerSession -> {
                val uid = supabase.auth.currentUserOrNull()?.id
                when {
                    uid == null -> setSignedOut()
                    cached != null && cached.userId == uid -> {
                        // Show the last known profile immediately (works offline), then refresh.
                        _state.value = cached
                        refreshProfile(uid)
                    }
                    else -> loadProfileOrSignOut(uid)
                }
            }
            cached != null && supabase.auth.sessionStatus.value is SessionStatus.RefreshFailure -> {
                // Could not refresh the token (e.g. offline). Keep the cached role/name.
                _state.value = cached
            }
            else -> setSignedOut()
        }
    }

    private suspend fun refreshProfile(uid: String) {
        try {
            val profile = loadProfile(uid) ?: return
            val signedIn = AuthState.SignedIn(
                userId = uid,
                email = supabase.auth.currentUserOrNull()?.email ?: readCache()?.email.orEmpty(),
                role = profile.role.toRole(),
                displayName = profile.displayName.ifBlank { profile.role }
            )
            saveCache(signedIn)
            _state.value = signedIn
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't refresh profile; keeping cached session", e)
        }
    }

    private suspend fun loadProfileOrSignOut(uid: String) {
        try {
            val profile = loadProfile(uid)
            if (profile == null) {
                Log.w(TAG, "Signed-in user $uid has no profiles row")
                setSignedOutAfterAuthCleanup()
                return
            }
            val signedIn = AuthState.SignedIn(
                userId = uid,
                email = supabase.auth.currentUserOrNull()?.email.orEmpty(),
                role = profile.role.toRole(),
                displayName = profile.displayName.ifBlank { profile.role }
            )
            saveCache(signedIn)
            _state.value = signedIn
        } catch (e: Exception) {
            // No cached profile and we cannot reach the server — show the login screen.
            Log.w(TAG, "Couldn't load profile for signed-in user", e)
            _state.value = AuthState.SignedOut
        }
    }

    private suspend fun loadProfile(uid: String): ProfileRow? = profileMutex.withLock {
        supabase.from("profiles")
            .select {
                filter { eq("id", uid) }
                limit(1)
            }
            .decodeList<ProfileRow>()
            .firstOrNull()
    }

    /**
     * Signs in with a staff account using either a simple username (e.g. "maria",
     * resolved to `maria@staff.alynpos.local`) or a full email address.
     * The role/display name always come from the profiles row, never from the app.
     */
    suspend fun signIn(identifier: String, password: String): AuthState.SignedIn {
        val cleanEmail = resolveLoginEmail(identifier)
        if (cleanEmail.isBlank() || password.isBlank()) {
            throw AuthException("Enter your username or email and password.")
        }
        supabase.auth.signInWith(Email) {
            this.email = cleanEmail
            this.password = password
        }
        val user = supabase.auth.currentUserOrNull()
            ?: throw AuthException("Sign-in succeeded but no account was returned. Try again.")
        val profile = try {
            loadProfile(user.id)
        } catch (e: Exception) {
            runCatching { supabase.auth.clearSession() }
            throw AuthException("Signed in, but couldn't load your staff profile: ${e.message ?: "network error"}")
        }
        if (profile == null) {
            runCatching { supabase.auth.clearSession() }
            throw AuthException("This account has no staff profile. Ask the owner to set one up in Supabase.")
        }
        val signedIn = AuthState.SignedIn(
            userId = user.id,
            email = user.email ?: cleanEmail,
            role = profile.role.toRole(),
            displayName = profile.displayName.ifBlank { profile.role }
        )
        saveCache(signedIn)
        _state.value = signedIn
        return signedIn
    }

    suspend fun signOut() {
        try {
            supabase.auth.signOut()
        } catch (e: Exception) {
            Log.w(TAG, "Server sign-out failed; clearing the local session anyway", e)
            runCatching { supabase.auth.clearSession() }
        }
        clearCache()
        _state.value = AuthState.SignedOut
    }

    /** Changes the password for the currently signed-in account. */
    suspend fun changePassword(newPassword: String) {
        if (newPassword.length < 8) {
            throw AuthException("Password must be at least 8 characters.")
        }
        supabase.auth.updateUser { password = newPassword }
    }

    private suspend fun setSignedOut() {
        clearCache()
        _state.value = AuthState.SignedOut
    }

    private suspend fun setSignedOutAfterAuthCleanup() {
        runCatching { supabase.auth.clearSession() }
        clearCache()
        _state.value = AuthState.SignedOut
    }

    // ── Local profile cache ──────────────────────────────────────────────────
    private fun String.toRole(): Role =
        if (equals("admin", ignoreCase = true)) Role.ADMIN else Role.CASHIER

    private suspend fun readCache(): AuthState.SignedIn? {
        val prefs = try {
            context.authDataStore.data.first()
        } catch (e: Exception) {
            return null
        }
        val userId = prefs[KEY_USER_ID] ?: return null
        val role = prefs[KEY_ROLE]?.toRole() ?: return null
        return AuthState.SignedIn(
            userId = userId,
            email = prefs[KEY_EMAIL].orEmpty(),
            role = role,
            displayName = prefs[KEY_DISPLAY_NAME].orEmpty()
        )
    }

    private suspend fun saveCache(signedIn: AuthState.SignedIn) {
        context.authDataStore.edit { prefs ->
            prefs[KEY_USER_ID] = signedIn.userId
            prefs[KEY_EMAIL] = signedIn.email
            prefs[KEY_ROLE] = signedIn.role.name
            prefs[KEY_DISPLAY_NAME] = signedIn.displayName
        }
    }

    private suspend fun clearCache() {
        runCatching { context.authDataStore.edit { it.clear() } }
    }

    companion object {
        private const val TAG = "SupabaseAuth"
        const val STAFF_EMAIL_DOMAIN = "staff.alynpos.local"
        private val KEY_USER_ID = stringPreferencesKey("user_id")
        private val KEY_EMAIL = stringPreferencesKey("email")
        private val KEY_ROLE = stringPreferencesKey("role")
        private val KEY_DISPLAY_NAME = stringPreferencesKey("display_name")

        /**
         * Maps a plain username (no `@`) to the internal synthetic staff email,
         * while keeping full email addresses unchanged.
         */
        fun resolveLoginEmail(raw: String): String {
            val clean = raw.trim().lowercase()
            if (clean.isBlank()) return ""
            return if (clean.contains('@')) clean else "$clean@$STAFF_EMAIL_DOMAIN"
        }
    }
}
