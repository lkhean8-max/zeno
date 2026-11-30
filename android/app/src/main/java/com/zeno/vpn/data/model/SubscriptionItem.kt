package com.zeno.vpn.data.model

import java.util.UUID

data class SubscriptionItem(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val url: String,
    val serverCount: Int = 0,
    val lastUpdatedAt: Long? = null,
    val lastError: String? = null,
    val autoUpdate: Boolean = true,
    val isLocked: Boolean = false
)
