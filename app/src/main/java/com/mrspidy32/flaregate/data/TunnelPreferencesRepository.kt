package com.mrspidy32.flaregate.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import com.mrspidy32.flaregate.model.TunnelMode
import com.mrspidy32.flaregate.model.TunnelProtocol
import com.mrspidy32.flaregate.model.TunnelSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class TunnelPreferencesRepository(context: Context) {

    // Scoped to this repository instance rather than a process-static delegate so fresh app
    // contexts (e.g., per-test Robolectric applications) do not share deleted DataStore files.
    private val dataStore: DataStore<Preferences> = PreferenceDataStoreFactory.create(
        produceFile = { (context.applicationContext ?: context).preferencesDataStoreFile(DATA_STORE_NAME) },
    )

    private object Keys {
        val MODE = stringPreferencesKey("tunnel_mode")
        val LOCAL_TARGET_URL = stringPreferencesKey("local_target_url")
        val USE_HELLO_WORLD = booleanPreferencesKey("use_hello_world")
        val CF_TOKEN_ENC = stringPreferencesKey("cf_token_enc")
        val PERMANENT_URL_HINT = stringPreferencesKey("permanent_url_hint")
        val PROTOCOL = stringPreferencesKey("tunnel_protocol")
    }

    val settingsFlow: Flow<TunnelSettings> = dataStore.data.map { prefs ->
        val mode = prefs[Keys.MODE]?.let { runCatching { TunnelMode.valueOf(it) }.getOrNull() }
            ?: TunnelMode.QUICK
        val protocol = prefs[Keys.PROTOCOL]?.let { runCatching { TunnelProtocol.valueOf(it) }.getOrNull() }
            ?: TunnelProtocol.AUTO
        val encryptedToken = prefs[Keys.CF_TOKEN_ENC].orEmpty()

        TunnelSettings(
            mode = mode,
            localTargetUrl = prefs[Keys.LOCAL_TARGET_URL] ?: TunnelSettings.DEFAULT_LOCAL_TARGET_URL,
            useHelloWorldOrigin = prefs[Keys.USE_HELLO_WORLD] ?: false,
            cfToken = TokenCipher.decrypt(encryptedToken),
            permanentUrlHint = prefs[Keys.PERMANENT_URL_HINT].orEmpty(),
            protocol = protocol,
        )
    }

    suspend fun updateMode(mode: TunnelMode) {
        dataStore.edit { it[Keys.MODE] = mode.name }
    }

    suspend fun updateTokenSettings(
        cfToken: String,
        permanentUrlHint: String,
    ) {
        val cleanToken = cfToken.trim().replace("\\s+".toRegex(), "")
        dataStore.edit { prefs ->
            prefs[Keys.CF_TOKEN_ENC] = TokenCipher.encrypt(cleanToken)
            prefs[Keys.PERMANENT_URL_HINT] = permanentUrlHint.trim()
        }
    }

    suspend fun clearToken() {
        dataStore.edit { prefs ->
            prefs.remove(Keys.CF_TOKEN_ENC)
            prefs.remove(Keys.PERMANENT_URL_HINT)
            if (prefs[Keys.MODE] == TunnelMode.TOKEN.name) {
                prefs[Keys.MODE] = TunnelMode.QUICK.name
            }
        }
    }

    suspend fun updateQuickOptions(
        localTargetUrl: String,
        useHelloWorldOrigin: Boolean,
        protocol: TunnelProtocol,
    ) {
        dataStore.edit { prefs ->
            prefs[Keys.LOCAL_TARGET_URL] = localTargetUrl.trim().ifEmpty { TunnelSettings.DEFAULT_LOCAL_TARGET_URL }
            prefs[Keys.USE_HELLO_WORLD] = useHelloWorldOrigin
            prefs[Keys.PROTOCOL] = protocol.name
        }
    }

    private companion object {
        const val DATA_STORE_NAME = "flaregate_prefs"
    }
}
