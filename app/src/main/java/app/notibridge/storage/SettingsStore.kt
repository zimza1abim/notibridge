package app.notibridge.storage

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.util.concurrent.atomic.AtomicReference

private val Context.dataStore by preferencesDataStore(name = "notibridge_settings")

data class BridgeSettings(
    val captureEnabled: Boolean = false,
    val onboardingDone: Boolean = false,
    val restrictedAck: Boolean = false,
    val connectionTested: Boolean = false,
    val theme: String = THEME_SYSTEM,
    val bodyRetentionDays: Int = 7,
    val attemptRetentionDays: Int = 30,
    val filteredRetentionDays: Int = 7,
    val maxAttempts: Int = 9,
    val quietEnabled: Boolean = false,
    val quietStartMinute: Int = 23 * 60,
    val quietEndMinute: Int = 7 * 60,
    val excludeBody: Boolean = false,
    val deviceName: String = "",
    val listenerConnected: Boolean = false,
    val listenerChangedAt: Long = 0L,
    val disconnectedSince: Long = 0L,
    val hiddenHintShown: Boolean = false,
    val appsPicked: Boolean = false,
    val messagingSeeded: Boolean = false,
) {
    companion object {
        const val THEME_DARK = "dark"
        const val THEME_LIGHT = "light"
        const val THEME_SYSTEM = "system"
    }
}

class SettingsStore(context: Context, scope: CoroutineScope) {
    private val store = context.dataStore
    private val cache = AtomicReference(BridgeSettings())

    val flow: Flow<BridgeSettings> = store.data.map { it.toSettings() }

    init {
        val initial = runBlocking { store.data.first().toSettings() }
        cache.set(initial)
        scope.launch {
            store.data.collect { cache.set(it.toSettings()) }
        }
    }

    fun current(): BridgeSettings = cache.get()

    suspend fun setCaptureEnabled(enabled: Boolean) = update { it[Keys.capture] = enabled }

    suspend fun setOnboardingDone(done: Boolean) = update { it[Keys.onboarding] = done }

    suspend fun setRestrictedAck(ack: Boolean) = update { it[Keys.restricted] = ack }

    suspend fun setConnectionTested(ok: Boolean) = update { it[Keys.tested] = ok }

    suspend fun setTheme(theme: String) = update { it[Keys.theme] = theme }

    suspend fun setBodyRetentionDays(days: Int) = update { it[Keys.bodyDays] = days }

    suspend fun setMaxAttempts(count: Int) = update { it[Keys.maxAttempts] = count }

    suspend fun setQuiet(enabled: Boolean, start: Int, end: Int) = update {
        it[Keys.quiet] = enabled
        it[Keys.quietStart] = start
        it[Keys.quietEnd] = end
    }

    suspend fun setExcludeBody(exclude: Boolean) = update { it[Keys.exclude] = exclude }

    suspend fun setDeviceName(name: String) = update { it[Keys.device] = name }

    suspend fun setListener(connected: Boolean, at: Long) = update {
        it[Keys.listener] = connected
        it[Keys.listenerAt] = at
        if (connected) it[Keys.disconnectedSince] = 0L
    }

    suspend fun setDisconnectedSince(at: Long) = update { it[Keys.disconnectedSince] = at }

    suspend fun setHiddenHintShown() = update { it[Keys.hiddenHint] = true }

    suspend fun setAppsPicked(picked: Boolean) = update { it[Keys.appsPicked] = picked }

    suspend fun setMessagingSeeded() = update { it[Keys.messagingSeeded] = true }

    private suspend fun update(block: (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        store.edit { prefs ->
            block(prefs)
            cache.set(prefs.toSettings())
        }
    }

    private fun Preferences.toSettings() = BridgeSettings(
        captureEnabled = this[Keys.capture] ?: false,
        onboardingDone = this[Keys.onboarding] ?: false,
        restrictedAck = this[Keys.restricted] ?: false,
        connectionTested = this[Keys.tested] ?: false,
        theme = this[Keys.theme] ?: BridgeSettings.THEME_SYSTEM,
        bodyRetentionDays = this[Keys.bodyDays] ?: 7,
        attemptRetentionDays = this[Keys.attemptDays] ?: 30,
        filteredRetentionDays = this[Keys.filteredDays] ?: 7,
        maxAttempts = this[Keys.maxAttempts] ?: 9,
        quietEnabled = this[Keys.quiet] ?: false,
        quietStartMinute = this[Keys.quietStart] ?: (23 * 60),
        quietEndMinute = this[Keys.quietEnd] ?: (7 * 60),
        excludeBody = this[Keys.exclude] ?: false,
        deviceName = this[Keys.device] ?: "",
        listenerConnected = this[Keys.listener] ?: false,
        listenerChangedAt = this[Keys.listenerAt] ?: 0L,
        disconnectedSince = this[Keys.disconnectedSince] ?: 0L,
        hiddenHintShown = this[Keys.hiddenHint] ?: false,
        appsPicked = this[Keys.appsPicked] ?: false,
        messagingSeeded = this[Keys.messagingSeeded] ?: false,
    )

    private object Keys {
        val capture = booleanPreferencesKey("capture")
        val onboarding = booleanPreferencesKey("onboarding")
        val restricted = booleanPreferencesKey("restricted")
        val tested = booleanPreferencesKey("tested")
        val theme = stringPreferencesKey("theme")
        val bodyDays = intPreferencesKey("body_days")
        val attemptDays = intPreferencesKey("attempt_days")
        val filteredDays = intPreferencesKey("filtered_days")
        val maxAttempts = intPreferencesKey("max_attempts")
        val quiet = booleanPreferencesKey("quiet")
        val quietStart = intPreferencesKey("quiet_start")
        val quietEnd = intPreferencesKey("quiet_end")
        val exclude = booleanPreferencesKey("exclude_body")
        val device = stringPreferencesKey("device")
        val listener = booleanPreferencesKey("listener")
        val listenerAt = longPreferencesKey("listener_at")
        val disconnectedSince = longPreferencesKey("disconnected_since")
        val hiddenHint = booleanPreferencesKey("hidden_hint")
        val appsPicked = booleanPreferencesKey("apps_picked")
        val messagingSeeded = booleanPreferencesKey("messaging_seeded")
    }
}
