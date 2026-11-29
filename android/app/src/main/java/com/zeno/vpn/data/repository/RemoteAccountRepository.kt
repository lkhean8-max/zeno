package com.zeno.vpn.data.repository

import android.os.Build
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.zeno.vpn.data.model.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

class RemoteAccountRepository {
    private val gson = Gson()
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    private fun normalizeBaseUrl(raw: String): String {
        val trimmed = raw.trim().trimEnd('/')
        return if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            trimmed
        } else {
            "https://$trimmed"
        }
    }

    suspend fun registerAccount(baseUrl: String, desiredUsername: String): Result<RemoteAccountSession> =
        withContext(Dispatchers.IO) {
            runCatching {
                val url = "${normalizeBaseUrl(baseUrl)}/api/client/register"
                val payload = JsonObject().apply {
                    addProperty("username", desiredUsername.trim())
                    addProperty("deviceLabel", "${Build.MANUFACTURER} ${Build.MODEL}".trim())
                }
                val request = Request.Builder()
                    .url(url)
                    .post(gson.toJson(payload).toRequestBody(jsonMediaType))
                    .build()

                client.newCall(request).execute().use { response ->
                    val bodyStr = response.body?.string().orEmpty()
                    val json = parseJsonObject(bodyStr)
                    if (!response.isSuccessful) {
                        throw IllegalStateException(json.get("error")?.asString ?: "Registration failed (${response.code})")
                    }
                    val profile = json.getAsJsonObject("profile")
                    RemoteAccountSession(
                        clientToken = json.get("clientToken").asString,
                        recoveryKey = json.get("recoveryKey").asString,
                        username = profile.get("username").asString,
                        accountCode = profile.get("accountCode").asString,
                        createdAt = profile.get("createdAt")?.asLong ?: System.currentTimeMillis()
                    )
                }
            }
        }

    suspend fun recoverAccount(
        baseUrl: String,
        accountCode: String,
        recoveryKey: String
    ): Result<RemoteAccountSession> = withContext(Dispatchers.IO) {
        runCatching {
            val url = "${normalizeBaseUrl(baseUrl)}/api/client/recover"
            val payload = JsonObject().apply {
                addProperty("accountCode", accountCode.trim().uppercase())
                addProperty("recoveryKey", recoveryKey.trim())
                addProperty("deviceLabel", "${Build.MANUFACTURER} ${Build.MODEL}".trim())
            }
            val request = Request.Builder()
                .url(url)
                .post(gson.toJson(payload).toRequestBody(jsonMediaType))
                .build()

            client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string().orEmpty()
                val json = parseJsonObject(bodyStr)
                if (!response.isSuccessful) {
                    throw IllegalStateException(json.get("error")?.asString ?: "Recovery failed (${response.code})")
                }
                val profile = json.getAsJsonObject("profile")
                RemoteAccountSession(
                    clientToken = json.get("clientToken").asString,
                    recoveryKey = json.get("recoveryKey").asString,
                    username = profile.get("username").asString,
                    accountCode = profile.get("accountCode").asString,
                    createdAt = profile.get("createdAt")?.asLong ?: System.currentTimeMillis()
                )
            }
        }
    }

    suspend fun syncFullAccount(baseUrl: String, session: RemoteAccountSession): Result<RemoteSyncBundle> =
        withContext(Dispatchers.IO) {
            runCatching {
                val base = normalizeBaseUrl(baseUrl)
                val authHeader = "Bearer ${session.clientToken}"

                // 1. Fetch profile, active subscription & history
                val meReq = Request.Builder()
                    .url("$base/api/client/me")
                    .header("Authorization", authHeader)
                    .get()
                    .build()

                val meJson = client.newCall(meReq).execute().use { res ->
                    val str = res.body?.string().orEmpty()
                    val obj = parseJsonObject(str)
                    if (!res.isSuccessful) {
                        throw IllegalStateException(obj.get("error")?.asString ?: "Sync failed (${res.code})")
                    }
                    obj
                }

                val profileObj = meJson.getAsJsonObject("profile")
                val updatedSession = session.copy(
                    username = profileObj.get("username")?.asString ?: session.username,
                    accountCode = profileObj.get("accountCode")?.asString ?: session.accountCode,
                    recoveryKey = profileObj.get("recoveryKey")?.asString ?: session.recoveryKey
                )

                val subObj = meJson.getAsJsonObject("subscription")
                val subscription = RemoteSubscriptionStatus(
                    hasActiveSubscription = subObj.get("hasActiveSubscription")?.asBoolean ?: false,
                    entitlementId = subObj.get("entitlementId")?.takeIf { !it.isJsonNull }?.asLong,
                    planId = subObj.get("planId")?.takeIf { !it.isJsonNull }?.asLong,
                    planName = subObj.get("planName")?.takeIf { !it.isJsonNull }?.asString ?: "",
                    planDescription = subObj.get("planDescription")?.takeIf { !it.isJsonNull }?.asString ?: "",
                    status = subObj.get("status")?.asString ?: "none",
                    startsAt = subObj.get("startsAt")?.takeIf { !it.isJsonNull }?.asLong,
                    expiresAt = subObj.get("expiresAt")?.takeIf { !it.isJsonNull }?.asLong,
                    grantReason = subObj.get("grantReason")?.takeIf { !it.isJsonNull }?.asString ?: ""
                )

                val historyArr = meJson.getAsJsonArray("history")
                val history = historyArr?.map { el ->
                    val item = el.asJsonObject
                    RemoteEntitlementHistoryItem(
                        id = item.get("id").asLong,
                        status = item.get("status")?.asString ?: "expired",
                        startsAt = item.get("starts_at")?.asLong ?: 0L,
                        expiresAt = item.get("expires_at")?.asLong ?: 0L,
                        planName = item.get("plan_name")?.takeIf { !it.isJsonNull }?.asString ?: "ZENO Pass",
                        grantReason = item.get("grant_reason")?.takeIf { !it.isJsonNull }?.asString ?: "",
                        revokedReason = item.get("revoked_reason")?.takeIf { !it.isJsonNull }?.asString ?: ""
                    )
                } ?: emptyList()

                // 2. Fetch assigned server configurations
                val cfgReq = Request.Builder()
                    .url("$base/api/client/configs")
                    .header("Authorization", authHeader)
                    .get()
                    .build()

                val configs = client.newCall(cfgReq).execute().use { res ->
                    val obj = parseJsonObject(res.body?.string().orEmpty())
                    if (!res.isSuccessful) emptyList()
                    else {
                        obj.getAsJsonArray("configs")?.map { el ->
                            val c = el.asJsonObject
                            RemoteConfigNode(
                                id = c.get("id").asLong,
                                name = c.get("name")?.asString ?: "ZENO Server",
                                protocol = c.get("protocol")?.asString ?: "VLESS",
                                uri = c.get("uri").asString,
                                countryCode = c.get("countryCode")?.takeIf { !it.isJsonNull }?.asString ?: "UN",
                                groupName = c.get("groupName")?.takeIf { !it.isJsonNull }?.asString ?: ""
                            )
                        } ?: emptyList()
                    }
                }

                // 3. Fetch notifications
                val notifReq = Request.Builder()
                    .url("$base/api/client/notifications")
                    .header("Authorization", authHeader)
                    .get()
                    .build()

                val notifications = client.newCall(notifReq).execute().use { res ->
                    val obj = parseJsonObject(res.body?.string().orEmpty())
                    if (!res.isSuccessful) emptyList()
                    else {
                        obj.getAsJsonArray("notifications")?.map { el ->
                            val n = el.asJsonObject
                            RemoteNotificationItem(
                                id = n.get("id").asLong,
                                type = n.get("type")?.asString ?: "info",
                                title = n.get("title")?.asString ?: "",
                                message = n.get("message")?.asString ?: "",
                                isRead = n.get("isRead")?.asBoolean ?: false,
                                createdAt = n.get("createdAt")?.asLong ?: 0L
                            )
                        } ?: emptyList()
                    }
                }

                RemoteSyncBundle(
                    session = updatedSession,
                    subscription = subscription,
                    history = history,
                    notifications = notifications,
                    configs = configs
                )
            }
        }

    suspend fun markNotificationRead(baseUrl: String, clientToken: String, notificationId: Long) =
        withContext(Dispatchers.IO) {
            runCatching {
                val req = Request.Builder()
                    .url("${normalizeBaseUrl(baseUrl)}/api/client/notifications/$notificationId/read")
                    .header("Authorization", "Bearer $clientToken")
                    .post("{}".toRequestBody(jsonMediaType))
                    .build()
                client.newCall(req).execute().close()
            }
        }

    suspend fun markAllNotificationsRead(baseUrl: String, clientToken: String) =
        withContext(Dispatchers.IO) {
            runCatching {
                val req = Request.Builder()
                    .url("${normalizeBaseUrl(baseUrl)}/api/client/notifications/read-all")
                    .header("Authorization", "Bearer $clientToken")
                    .post("{}".toRequestBody(jsonMediaType))
                    .build()
                client.newCall(req).execute().close()
            }
        }

    private fun parseJsonObject(raw: String): JsonObject {
        return try {
            JsonParser.parseString(raw).asJsonObject
        } catch (_: Exception) {
            JsonObject()
        }
    }
}
