package com.taskflow.notifications.api

import com.taskflow.auth.api.authenticatedUser
import com.taskflow.auth.domain.UserRepository
import com.taskflow.notifications.service.NotificationRepository
import com.taskflow.notifications.service.UserNotification
import com.taskflow.notifications.service.SlowSubscriberException
import com.taskflow.notifications.service.TaskNotificationHub
import com.taskflow.notifications.service.WebSocketTicketStore
import io.ktor.http.HttpStatusCode
import io.ktor.server.auth.authenticate
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.CloseReason
import io.ktor.websocket.close
import io.ktor.websocket.send
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.Duration
import java.time.Instant

@Serializable
data class NotificationListResponse(
    val items: List<UserNotification>,
    val unreadCount: Long,
)

fun Route.notificationRoutes(
    hub: TaskNotificationHub,
    users: UserRepository,
    notifications: NotificationRepository,
    tickets: WebSocketTicketStore,
    authenticationProvider: String,
) {
    authenticate(authenticationProvider) {
        get("/notifications") {
            val user = call.authenticatedUser()
            call.respond(NotificationListResponse(
                items = notifications.list(user.id),
                unreadCount = notifications.unreadCount(user.id),
            ))
        }
        post("/notifications/read-all") {
            call.respond(mapOf("updated" to notifications.markAllRead(call.authenticatedUser().id)))
        }
        post("/notifications/ws-ticket") {
            val user = call.authenticatedUser()
            call.respond(mapOf("ticket" to tickets.issue(user.id, user.expiresAt)))
        }
        post("/notifications/{id}/read") {
            val id = call.parameters["id"]?.toLongOrNull()?.takeIf { it > 0 }
                ?: throw com.taskflow.common.domain.ValidationException("Notification id must be positive")
            if (!notifications.markRead(call.authenticatedUser().id, id)) call.respond(HttpStatusCode.NotFound)
            else call.respond(mapOf("read" to true))
        }
    }

    // Browser WebSocket API cannot set Authorization headers. It obtains a one-use ticket over
    // authenticated HTTPS/HTTP first; the ticket is short-lived and not a reusable bearer token.
    webSocket("/ws/tasks") {
        val ticket = tickets.consume(call.request.queryParameters["ticket"])
        if (ticket == null) {
            close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "A valid websocket ticket is required"))
            return@webSocket
        }
        val user = users.findById(ticket.userId)
        if (user == null) {
            close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "Account no longer exists"))
            return@webSocket
        }
        val subscription = hub.subscribe(user.id)
        try {
            send(Json.encodeToString(TaskNotification("READY")))
            val sender = launch {
                try {
                    for (change in subscription.events) {
                        withTimeout(5_000) { send(Json.encodeToString(change.toNotification())) }
                    }
                } catch (_: SlowSubscriberException) {
                    close(CloseReason(1013, "Client is too slow; reconnect and reload tasks"))
                } catch (_: TimeoutCancellationException) {
                    close(CloseReason(1013, "Client is too slow; reconnect and reload tasks"))
                }
            }
            val expiry = launch {
                delay(Duration.between(Instant.now(), ticket.expiresAt).toMillis().coerceAtLeast(0))
                close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "Reconnect to refresh websocket authorization"))
            }
            try {
                for (frame in incoming) {
                    close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "Use HTTP to change tasks"))
                    break
                }
            } finally {
                sender.cancelAndJoin()
                expiry.cancelAndJoin()
            }
        } finally {
            subscription.close()
        }
    }
}

