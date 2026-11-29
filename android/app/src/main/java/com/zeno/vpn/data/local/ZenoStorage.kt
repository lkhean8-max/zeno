package com.zeno.vpn.data.local

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.zeno.vpn.data.model.AppSettings
import com.zeno.vpn.data.model.ServerProfile
import com.zeno.vpn.data.model.SubscriptionItem

class ZenoStorage(context: Context) {
    private val gson = Gson()

    private val prefs: SharedPreferences = try {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context,
            "zeno_secure_vault",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    } catch (_: Exception) {
        context.getSharedPreferences("zeno_fallback_prefs", Context.MODE_PRIVATE)
    }

    fun getServers(): List<ServerProfile> {
        val json = prefs.getString(KEY_SERVERS, null) ?: return emptyList()
        return try {
            val type = object : TypeToken<List<ServerProfile>>() {}.type
            gson.fromJson(json, type) ?: emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveServers(servers: List<ServerProfile>) {
        prefs.edit().putString(KEY_SERVERS, gson.toJson(servers)).apply()
    }

    fun getSelectedServerId(): String? = prefs.getString(KEY_SELECTED_SERVER_ID, null)

    fun saveSelectedServerId(id: String?) {
        prefs.edit().putString(KEY_SELECTED_SERVER_ID, id).apply()
    }

    fun getSubscriptions(): List<SubscriptionItem> {
        val json = prefs.getString(KEY_SUBSCRIPTIONS, null) ?: return emptyList()
        return try {
            val type = object : TypeToken<List<SubscriptionItem>>() {}.type
            gson.fromJson(json, type) ?: emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveSubscriptions(items: List<SubscriptionItem>) {
        prefs.edit().putString(KEY_SUBSCRIPTIONS, gson.toJson(items)).apply()
    }

    fun getSettings(): AppSettings {
        val json = prefs.getString(KEY_SETTINGS, null) ?: return AppSettings()
        return try {
            gson.fromJson(json, AppSettings::class.java) ?: AppSettings()
        } catch (_: Exception) {
            AppSettings()
        }
    }

    fun saveSettings(settings: AppSettings) {
        prefs.edit().putString(KEY_SETTINGS, gson.toJson(settings)).apply()
    }

    companion object {
        private const val KEY_SERVERS = "servers_json"
        private const val KEY_SELECTED_SERVER_ID = "selected_server_id"
        private const val KEY_SUBSCRIPTIONS = "subscriptions_json"
        private const val KEY_SETTINGS = "app_settings_json"
    }
}
