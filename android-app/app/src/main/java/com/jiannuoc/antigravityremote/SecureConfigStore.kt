package com.jiannuoc.antigravityremote

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

object SecureConfigStore {
    private const val PREF_NAME = "agy_secure_tunnel_prefs"
    private const val FALLBACK_PREF_NAME = "agy_tunnel_fallback_prefs"
    private const val KEY_TUNNEL_JSON = "tunnel_config_json"

    private fun openPrefs(context: Context): SharedPreferences {
        return try {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                context,
                PREF_NAME,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        } catch (_: Throwable) {
            context.getSharedPreferences(FALLBACK_PREF_NAME, Context.MODE_PRIVATE)
        }
    }

    fun loadConfig(context: Context): String? {
        val raw = openPrefs(context).getString(KEY_TUNNEL_JSON, null)?.trim()
        return if (raw.isNullOrEmpty()) null else raw
    }

    fun saveConfig(context: Context, json: String) {
        openPrefs(context).edit().putString(KEY_TUNNEL_JSON, json).commit()
    }

    fun clearConfig(context: Context) {
        openPrefs(context).edit().remove(KEY_TUNNEL_JSON).commit()
    }
}
