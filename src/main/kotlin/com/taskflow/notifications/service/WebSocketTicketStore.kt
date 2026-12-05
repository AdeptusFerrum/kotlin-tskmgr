package com.taskflow.notifications.service

import java.security.SecureRandom
import java.time.Instant
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

/** Short-lived, one-use websocket tickets. A JWT is never placed in a URL or access log. */
class WebSocketTicketStore {
    data class ConsumedTicket(val userId: Long, val expiresAt: Instant)
    private data class Ticket(val userId: Long, val expiresAt: Instant)
    private val random = SecureRandom()
    private val tickets = ConcurrentHashMap<String, Ticket>()

    fun issue(userId: Long, accessTokenExpiresAt: Instant): String {
        val now = Instant.now()
        tickets.entries.removeIf { !it.value.expiresAt.isAfter(now) }
        val ticket = ByteArray(32).also(random::nextBytes).let { Base64.getUrlEncoder().withoutPadding().encodeToString(it) }
        val expiry = minOf(now.plusSeconds(30), accessTokenExpiresAt)
        tickets[ticket] = Ticket(userId, expiry)
        return ticket
    }

    fun consume(ticket: String?): ConsumedTicket? {
        if (ticket.isNullOrBlank() || ticket.length > 100) return null
        val issued = tickets.remove(ticket) ?: return null
        if (!issued.expiresAt.isAfter(Instant.now())) return null
        return ConsumedTicket(issued.userId, issued.expiresAt)
    }
}
