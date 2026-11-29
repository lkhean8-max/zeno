package com.zeno.vpn.data.local

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.zeno.vpn.data.model.AppSettings
import com.zeno.vpn.data.model.RemoteAccountSession
import com.zeno.vpn.data.model.RemoteEntitlementHistoryItem
import com.zeno.vpn.data.model.RemoteNotificationItem
import com.zeno.vpn.data.model.RemoteSubscriptionStatus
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

    fun getBackendBaseUrl(): String =
        prefs.getString(KEY_BACKEND_URL, DEFAULT_BACKEND_URL) ?: DEFAULT_BACKEND_URL

    fun saveBackendBaseUrl(url: String) {
        val cleaned = url.trim().ifBlank { DEFAULT_BACKEND_URL }
        prefs.edit().putString(KEY_BACKEND_URL, cleaned).apply()
    }

    fun getRemoteSession(): RemoteAccountSession? {
        val json = prefs.getString(KEY_REMOTE_SESSION, null) ?: return null
        return try {
            gson.fromJson(json, RemoteAccountSession::class.java)
        } catch (_: Exception) {
            null
        }
    }

    fun saveRemoteSession(session: RemoteAccountSession?) {
        if (session == null) {
            prefs.edit().remove(KEY_REMOTE_SESSION).apply()
        } else {
            prefs.edit().putString(KEY_REMOTE_SESSION, gson.toJson(session)).apply()
        }
    }

    fun getRemoteSubscription(): RemoteSubscriptionStatus {
        val json = prefs.getString(KEY_REMOTE_SUB, null) ?: return RemoteSubscriptionStatus()
        return try {
            gson.fromJson(json, RemoteSubscriptionStatus::class.java) ?: RemoteSubscriptionStatus()
        } catch (_: Exception) {
            RemoteSubscriptionStatus()
        }
    }

    fun saveRemoteSubscription(sub: RemoteSubscriptionStatus) {
        prefs.edit().putString(KEY_REMOTE_SUB, gson.toJson(sub)).apply()
    }

    fun getRemoteHistory(): List<RemoteEntitlementHistoryItem> {
        val json = prefs.getString(KEY_REMOTE_HISTORY, null) ?: return emptyList()
        return try {
            val type = object : TypeToken<List<RemoteEntitlementHistoryItem>>() {}.type
            gson.fromJson(json, type) ?: emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveRemoteHistory(items: List<RemoteEntitlementHistoryItem>) {
        prefs.edit().putString(KEY_REMOTE_HISTORY, gson.toJson(items)).apply()
    }

    fun getRemoteNotifications(): List<RemoteNotificationItem> {
        val json = prefs.getString(KEY_REMOTE_NOTIFS, null) ?: return emptyList()
        return try {
            val type = object : TypeToken<List<RemoteNotificationItem>>() {}.type
            gson.fromJson(json, type) ?: emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveRemoteNotifications(items: List<RemoteNotificationItem>) {
        prefs.edit().putString(KEY_REMOTE_NOTIFS, gson.toJson(items)).apply()
    }

    companion object {
        const val DEFAULT_BACKEND_URL = "http://127.0.0.1:8080"
        const val REMOTE_SUBSCRIPTION_TAG = "zeno_remote_account"

        private const val KEY_SERVERS = "servers_json"
        private const val KEY_SELECTED_SERVER_ID = "selected_server_id"
        private const val KEY_SUBSCRIPTIONS = "subscriptions_json"
        private const val KEY_SETTINGS = "app_settings_json"
        private const val KEY_BACKEND_URL = "backend_base_url"
        private const val KEY_REMOTE_SESSION = "remote_account_session_json"
        private const val KEY_REMOTE_SUB = "remote_subscription_status_json"
        private const val KEY_REMOTE_HISTORY = "remote_subscription_history_json"
        private const val KEY_REMOTE_NOTIFS = "remote_notifications_json"
    }
}
