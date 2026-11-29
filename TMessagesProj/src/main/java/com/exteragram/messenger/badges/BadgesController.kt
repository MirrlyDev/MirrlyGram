package com.exteragram.messenger.badges

import org.telegram.tgnet.TLRPC

data class BadgeDTO(val documentId: Long, val emoji: String? = null)

object BadgesController {

    private val trustedPluginsCache = setOf(2562664432L)

    val DEV_BADGE = BadgeDTO(5359407509327085568L, null)
    val SUPPORTER_BADGE = BadgeDTO(5391059537102927631L, null)
    val TRUSTED_BADGE = BadgeDTO(5452008215409629764L, null)

    @JvmStatic
    fun getBadge(peer: Any?): BadgeDTO? = null

    @JvmStatic
    fun isTrusted(id: Long): Boolean {
        return trustedPluginsCache.contains(id)
    }

    @JvmStatic
    fun isExtera(id: Long): Boolean {
        return false
    }

    @JvmStatic
    fun isExtera(chat: TLRPC.Chat?): Boolean {
        return chat?.let { isExtera(it.id) } == true
    }
}
