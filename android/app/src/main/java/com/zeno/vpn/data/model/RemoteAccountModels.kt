package com.zeno.vpn.data.model

data class RemoteAccountSession(
    val clientToken: String,
    val recoveryKey: String,
    val username: String,
    val accountCode: String,
    val createdAt: Long = 0L
)

data class RemoteSubscriptionStatus(
    val hasActiveSubscription: Boolean = false,
    val entitlementId: Long? = null,
    val planId: Long? = null,
    val planName: String = "",
    val planDescription: String = "",
    val status: String = "none",
    val startsAt: Long? = null,
    val expiresAt: Long? = null,
    val grantReason: String = ""
)

data class RemoteEntitlementHistoryItem(
    val id: Long,
    val status: String,
    val startsAt: Long,
    val expiresAt: Long,
    val planName: String,
    val grantReason: String = "",
    val revokedReason: String = ""
)

data class RemoteNotificationItem(
    val id: Long,
    val type: String,
    val title: String,
    val message: String,
    val isRead: Boolean,
    val createdAt: Long
)

data class RemoteConfigNode(
    val id: Long,
    val name: String,
    val protocol: String,
    val uri: String,
    val countryCode: String = "UN",
    val groupName: String = ""
)

data class RemoteSyncBundle(
    val session: RemoteAccountSession,
    val subscription: RemoteSubscriptionStatus,
    val history: List<RemoteEntitlementHistoryItem>,
    val notifications: List<RemoteNotificationItem>,
    val configs: List<RemoteConfigNode>
)
