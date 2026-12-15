package com.mrspidy32.flaregate.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import com.mrspidy32.flaregate.model.LocalOriginMode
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
        val ORIGIN_MODE = stringPreferencesKey("origin_mode")
        val USE_HELLO_WORLD = booleanPreferencesKey("use_hello_world")
        val SHARED_URI = stringPreferencesKey("shared_uri")
        val SHARED_DISPLAY_NAME = stringPreferencesKey("shared_display_name")
        val SHARED_IS_DIRECTORY = booleanPreferencesKey("shared_is_directory")
        val PROXY_AUTH_ENABLED = booleanPreferencesKey("proxy_auth_enabled")
        val PROXY_USERNAME = stringPreferencesKey("proxy_username")
        val PROXY_PASSWORD_ENC = stringPreferencesKey("proxy_password_enc")
        val CF_TOKEN_ENC = stringPreferencesKey("cf_token_enc")
        val PERMANENT_URL_HINT = stringPreferencesKey("permanent_url_hint")
        val PROTOCOL = stringPreferencesKey("tunnel_protocol")
    }

    val settingsFlow: Flow<TunnelSettings> = dataStore.data.map { prefs ->
        val mode = prefs[Keys.MODE]?.let { runCatching { TunnelMode.valueOf(it) }.getOrNull() }
            ?: TunnelMode.QUICK
        val protocol = prefs[Keys.PROTOCOL]?.let { runCatching { TunnelProtocol.valueOf(it) }.getOrNull() }
            ?: TunnelProtocol.AUTO
        val legacyHello = prefs[Keys.USE_HELLO_WORLD] ?: false
        val originMode = prefs[Keys.ORIGIN_MODE]
            ?.let { runCatching { LocalOriginMode.valueOf(it) }.getOrNull() }
            ?: if (legacyHello) LocalOriginMode.HELLO_WORLD else LocalOriginMode.LOCAL_URL
        val encryptedToken = prefs[Keys.CF_TOKEN_ENC].orEmpty()
        val encryptedProxyPassword = prefs[Keys.PROXY_PASSWORD_ENC].orEmpty()

        TunnelSettings(
            mode = mode,
            localTargetUrl = prefs[Keys.LOCAL_TARGET_URL] ?: TunnelSettings.DEFAULT_LOCAL_TARGET_URL,
            originMode = originMode,
            sharedUri = prefs[Keys.SHARED_URI].orEmpty(),
            sharedDisplayName = prefs[Keys.SHARED_DISPLAY_NAME].orEmpty(),
            sharedIsDirectory = prefs[Keys.SHARED_IS_DIRECTORY] ?: false,
            proxyAuthEnabled = prefs[Keys.PROXY_AUTH_ENABLED] ?: false,
            proxyUsername = prefs[Keys.PROXY_USERNAME]?.ifBlank { TunnelSettings.DEFAULT_PROXY_USERNAME }
                ?: TunnelSettings.DEFAULT_PROXY_USERNAME,
            proxyPassword = TokenCipher.decrypt(encryptedProxyPassword),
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
        originMode: LocalOriginMode,
        protocol: TunnelProtocol,
        proxyAuthEnabled: Boolean = false,
        proxyUsername: String = TunnelSettings.DEFAULT_PROXY_USERNAME,
        proxyPassword: String = "",
    ) {
        dataStore.edit { prefs ->
            prefs[Keys.LOCAL_TARGET_URL] = localTargetUrl.trim().ifEmpty { TunnelSettings.DEFAULT_LOCAL_TARGET_URL }
            prefs[Keys.ORIGIN_MODE] = originMode.name
            prefs[Keys.USE_HELLO_WORLD] = originMode == LocalOriginMode.HELLO_WORLD
            prefs[Keys.PROTOCOL] = protocol.name
            prefs[Keys.PROXY_AUTH_ENABLED] = proxyAuthEnabled
            prefs[Keys.PROXY_USERNAME] = proxyUsername.trim().ifEmpty { TunnelSettings.DEFAULT_PROXY_USERNAME }
            prefs[Keys.PROXY_PASSWORD_ENC] = if (proxyPassword.isNotBlank()) {
                TokenCipher.encrypt(proxyPassword)
            } else {
                ""
            }
        }
    }

    suspend fun updateSharedTarget(
        uri: String,
        displayName: String,
        isDirectory: Boolean,
        activateShareMode: Boolean = true,
    ) {
        dataStore.edit { prefs ->
            prefs[Keys.SHARED_URI] = uri
            prefs[Keys.SHARED_DISPLAY_NAME] = displayName
            prefs[Keys.SHARED_IS_DIRECTORY] = isDirectory
            if (activateShareMode && uri.isNotBlank()) {
                prefs[Keys.ORIGIN_MODE] = LocalOriginMode.FILE_SHARE.name
                prefs[Keys.USE_HELLO_WORLD] = false
            }
        }
    }

    private companion object {
        const val DATA_STORE_NAME = "flaregate_prefs"
    }
}
