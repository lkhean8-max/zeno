package com.zeno.vpn.data.repository

import com.zeno.vpn.data.model.ServerProfile
import com.zeno.vpn.data.model.SubscriptionItem
import com.zeno.vpn.util.ConfigParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

class SubscriptionRepository {

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    data class SyncResult(
        val updatedSubscription: SubscriptionItem,
        val parsedServers: List<ServerProfile>
    )

    suspend fun fetchAndParse(subscription: SubscriptionItem): SyncResult =
        withContext(Dispatchers.IO) {
            val trimmedUrl = subscription.url.trim()
            if (!trimmedUrl.startsWith("https://", ignoreCase = true)) {
                return@withContext SyncResult(
                    updatedSubscription = subscription.copy(
                        lastError = "Security error: Only HTTPS subscription URLs are allowed."
                    ),
                    parsedServers = emptyList()
                )
            }

            try {
                val request = Request.Builder()
                    .url(trimmedUrl)
                    .header("User-Agent", "ZenoVPN/1.0 (Android)")
                    .header("Accept", "text/plain, application/json, */*")
                    .get()
                    .build()

                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        return@withContext SyncResult(
                            updatedSubscription = subscription.copy(
                                lastError = "HTTP ${response.code}: ${response.message.ifBlank { "Server error" }}"
                            ),
                            parsedServers = emptyList()
                        )
                    }

                    val body = response.body?.string().orEmpty()
                    if (body.isBlank()) {
                        return@withContext SyncResult(
                            updatedSubscription = subscription.copy(
                                lastError = "Subscription response was empty."
                            ),
                            parsedServers = emptyList()
                        )
                    }
                    if (body.length > MAX_PAYLOAD_BYTES) {
                        return@withContext SyncResult(
                            updatedSubscription = subscription.copy(
                                lastError = "Subscription payload exceeded 2 MB safety limit."
                            ),
                            parsedServers = emptyList()
                        )
                    }

                    val parseResult = ConfigParser.parseBatch(body, subscriptionId = subscription.id)
                    if (parseResult.profiles.isEmpty()) {
                        val reason = parseResult.errors.firstOrNull() ?: "No valid proxy nodes in response."
                        return@withContext SyncResult(
                            updatedSubscription = subscription.copy(
                                lastError = reason
                            ),
                            parsedServers = emptyList()
                        )
                    }

                    SyncResult(
                        updatedSubscription = subscription.copy(
                            serverCount = parseResult.profiles.size,
                            lastUpdatedAt = System.currentTimeMillis(),
                            lastError = null
                        ),
                        parsedServers = parseResult.profiles
                    )
                }
            } catch (e: Exception) {
                SyncResult(
                    updatedSubscription = subscription.copy(
                        lastError = "Network error: ${e.message ?: "Unable to reach host"}"
                    ),
                    parsedServers = emptyList()
                )
            }
        }

    companion object {
        private const val MAX_PAYLOAD_BYTES = 2 * 1024 * 1024
    }
}
