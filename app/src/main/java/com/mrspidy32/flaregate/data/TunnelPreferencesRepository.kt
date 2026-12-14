package com.mrspidy32.flaregate.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.mrspidy32.flaregate.model.TunnelMode
import com.mrspidy32.flaregate.model.TunnelProtocol
import com.mrspidy32.flaregate.model.TunnelSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.tunnelDataStore by preferencesDataStore(name = "flaregate_prefs")

class TunnelPreferencesRepository(private val context: Context) {

    private object Keys {
        val MODE = stringPreferencesKey("tunnel_mode")
        val LOCAL_TARGET_URL = stringPreferencesKey("local_target_url")
        val USE_HELLO_WORLD = booleanPreferencesKey("use_hello_world")
        val CF_TOKEN_ENC = stringPreferencesKey("cf_token_enc")
        val PERMANENT_URL_HINT = stringPreferencesKey("permanent_url_hint")
        val PROTOCOL = stringPreferencesKey("tunnel_protocol")
    }

    val settingsFlow: Flow<TunnelSettings> = context.tunnelDataStore.data.map { prefs ->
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
        context.tunnelDataStore.edit { it[Keys.MODE] = mode.name }
    }

    suspend fun updateTokenSettings(
        cfToken: String,
        permanentUrlHint: String,
    ) {
        val cleanToken = cfToken.trim().replace("\\s+".toRegex(), "")
        context.tunnelDataStore.edit { prefs ->
            prefs[Keys.CF_TOKEN_ENC] = TokenCipher.encrypt(cleanToken)
            prefs[Keys.PERMANENT_URL_HINT] = permanentUrlHint.trim()
        }
    }

    suspend fun clearToken() {
        context.tunnelDataStore.edit { prefs ->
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
        context.tunnelDataStore.edit { prefs ->
            prefs[Keys.LOCAL_TARGET_URL] = localTargetUrl.trim().ifEmpty { TunnelSettings.DEFAULT_LOCAL_TARGET_URL }
            prefs[Keys.USE_HELLO_WORLD] = useHelloWorldOrigin
            prefs[Keys.PROTOCOL] = protocol.name
        }
    }
}
