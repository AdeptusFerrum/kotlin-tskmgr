package com.taskflow.notifications.api

import com.auth0.jwt.JWT
import com.auth0.jwt.algorithms.Algorithm
import com.taskflow.auth.api.UserResponse
import com.taskflow.support.ApiTestContext
import com.taskflow.support.PostgresApiTest
import com.taskflow.support.TEST_ADMIN_LOGIN
import com.taskflow.support.TEST_ADMIN_SETTINGS
import com.taskflow.support.TEST_JWT_AUDIENCE
import com.taskflow.support.TEST_JWT_ISSUER
import com.taskflow.support.TEST_JWT_SECRET
import com.taskflow.support.assertError
import com.taskflow.support.login
import com.taskflow.support.register
import com.taskflow.support.token
import com.taskflow.tasks.api.TaskPageResponse
import com.taskflow.tasks.api.TaskResponse
import com.taskflow.workspaces.domain.Workspace
import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import io.ktor.websocket.send
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class NotificationRoutesTest : PostgresApiTest() {
    @Test
    fun `notification list returns a typed serializable response`() = apiTest {
        client.register()
        val accessToken = client.login().token().accessToken

        val response = client.get("/notifications") { bearerAuth(accessToken) }
        assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())

        val payload = Json.decodeFromString<NotificationListResponse>(response.bodyAsText())
        assertTrue(payload.items.isEmpty())
        assertEquals(0L, payload.unreadCount)
    }

    @Test
    fun `websocket requires a short lived one use ticket instead of a bearer token in the URL`() = apiTest {
        val user = Json.decodeFromString<UserResponse>(client.register().bodyAsText())
        val validToken = client.login().token().accessToken
        val invalidPaths = listOf(
            "/ws/tasks",
            "/ws/tasks?ticket=garbage",
            "/ws/tasks?ticket=$validToken",
            "/ws/tasks?ticket=${signedToken(user.id, Instant.now().minusSeconds(60))}",
        )
        for (path in invalidPaths) {
            val session = webSocketClient.webSocketSession(path)
            val reason = assertNotNull(withTimeout(5_000) { session.closeReason.await() })
            assertEquals(CloseReason.Codes.VIOLATED_POLICY.code, reason.code)
            session.cancel()
        }

        val ticket = client.post("/notifications/ws-ticket") { bearerAuth(validToken) }
            .bodyAsText().let { Json.parseToJsonElement(it).jsonObject.getValue("ticket").jsonPrimitive.content }
        val firstUse = webSocketClient.webSocketSession("/ws/tasks?ticket=$ticket")
        assertEquals(TaskNotification("READY"), firstUse.nextNotification())
        firstUse.close()
        val replay = webSocketClient.webSocketSession("/ws/tasks?ticket=$ticket")
        val replayReason = assertNotNull(withTimeout(5_000) { replay.closeReason.await() })
        assertEquals(CloseReason.Codes.VIOLATED_POLICY.code, replayReason.code)
        replay.cancel()
    }

    @Test
    fun `workspace members receive each committed task change`() = apiTest(settings = TEST_ADMIN_SETTINGS) {
        client.register()
        val userToken = client.login().token().accessToken
        val adminToken = client.login(TEST_ADMIN_LOGIN).token().accessToken

        // The admin account is deliberately added to the user's workspace; unrelated private
        // workspaces must not receive events from one another.
        val seedTask = client.createTask(userToken)
        val workspaces = Json.decodeFromString<List<Workspace>>(
            client.get("/workspaces") { bearerAuth(userToken) }.bodyAsText(),
        )
        assertTrue(workspaces.any { it.id == seedTask.workspaceId })
        val added = client.post("/workspaces/${seedTask.workspaceId}/members") {
            bearerAuth(userToken)
            contentType(ContentType.Application.Json)
            setBody("""{"login":"$TEST_ADMIN_LOGIN","memberRole":"MEMBER"}""")
        }
        assertEquals(HttpStatusCode.Created, added.status, added.bodyAsText())

        withNotifications(userToken, adminToken) { sessions ->
            val task = client.createTask(userToken)
            sessions.forEach { it.expectChange("TASK_CREATED", task.id) }
            assertEquals(task, Json.decodeFromString<TaskResponse>(client.get("/tasks/${task.id}") { bearerAuth(userToken) }.bodyAsText()))
            val updated = client.put("/tasks/${task.id}") {
                bearerAuth(userToken)
                contentType(ContentType.Application.Json)
                setBody("""{"title":"Updated","description":"","status":"DONE"}""")
            }
            assertEquals(HttpStatusCode.OK, updated.status)
            sessions.forEach { it.expectChange("TASK_UPDATED", task.id) }
            assertEquals("DONE", Json.decodeFromString<TaskResponse>(client.get("/tasks/${task.id}") { bearerAuth(userToken) }.bodyAsText()).status)
            assertEquals(HttpStatusCode.NoContent, client.delete("/tasks/${task.id}") { bearerAuth(adminToken) }.status)
            sessions.forEach { it.expectChange("TASK_DELETED", task.id) }
            client.get("/tasks/${task.id}") { bearerAuth(userToken) }.assertError(HttpStatusCode.NotFound, "TASK_NOT_FOUND")
        }
    }

    @Test
    fun `failed writes and reads do not produce notifications`() = apiTest {
        client.register("alice")
        client.register("bob")
        val aliceToken = client.login("alice").token().accessToken
        val bobToken = client.login("bob").token().accessToken
        val task = client.createTask(aliceToken)
        val added = client.post("/workspaces/${task.workspaceId}/members") {
            bearerAuth(aliceToken)
            contentType(ContentType.Application.Json)
            setBody("""{"login":"bob","memberRole":"MEMBER"}""")
        }
        assertEquals(HttpStatusCode.Created, added.status, added.bodyAsText())

        withNotifications(aliceToken) { (session) ->
            // Reads are authenticated and scoped, but they do not create events.
            assertEquals(HttpStatusCode.OK, client.get("/tasks") { bearerAuth(aliceToken) }.status)
            assertEquals(HttpStatusCode.OK, client.get("/tasks/${task.id}") { bearerAuth(aliceToken) }.status)
            client.post("/tasks").assertError(HttpStatusCode.Unauthorized, "UNAUTHORIZED")
            client.post("/tasks") {
                bearerAuth(aliceToken); contentType(ContentType.Application.Json); setBody("""{"title":" "}""")
            }.assertError(HttpStatusCode.BadRequest, "VALIDATION_ERROR")
            client.put("/tasks/${task.id}") {
                bearerAuth(aliceToken); contentType(ContentType.Application.Json); setBody("{")
            }.assertError(HttpStatusCode.BadRequest, "INVALID_REQUEST")
            client.put("/tasks/999") {
                bearerAuth(aliceToken); contentType(ContentType.Application.Json)
                setBody("""{"title":"Missing","description":"","status":"TODO"}""")
            }.assertError(HttpStatusCode.NotFound, "TASK_NOT_FOUND")
            // A workspace member cannot delete a task created by another member.
            client.delete("/tasks/${task.id}") { bearerAuth(bobToken) }.assertError(HttpStatusCode.Forbidden, "FORBIDDEN")
            client.delete("/tasks/999") { bearerAuth(aliceToken) }.assertError(HttpStatusCode.NotFound, "TASK_NOT_FOUND")
            // The owner can delete their own task; this is the next and only successful event.
            assertEquals(HttpStatusCode.NoContent, client.delete("/tasks/${task.id}") { bearerAuth(aliceToken) }.status)
            session.expectChange("TASK_DELETED", task.id)
        }
    }

    @Test
    fun `disconnect and reconnect do not replay history or interrupt another client`() = apiTest {
        client.register()
        val token = client.login().token().accessToken
        withNotifications(token, token) { (first, second) ->
            val task = client.createTask(token)
            first.expectChange("TASK_CREATED", task.id)
            second.expectChange("TASK_CREATED", task.id)
            first.close()
            withTimeout(5_000) { first.closeReason.await() }
            val whileDisconnected = client.createTask(token)
            second.expectChange("TASK_CREATED", whileDisconnected.id)
            withNotifications(token) { (reconnected) ->
                val next = client.createTask(token)
                second.expectChange("TASK_CREATED", next.id)
                reconnected.expectChange("TASK_CREATED", next.id)
            }
        }
    }

    @Test
    fun `concurrent creates reach every subscriber exactly once`() = apiTest {
        client.register()
        val token = client.login().token().accessToken
        withNotifications(token, token) { sessions ->
            val tasks = coroutineScope { (1..12).map { async { client.createTask(token) } }.awaitAll() }
            val first = List(tasks.size) { sessions[0].nextNotification() }
            val second = List(tasks.size) { sessions[1].nextNotification() }
            assertEquals(first, second)
            assertTrue(first.all { it.type == "TASK_CREATED" })
            assertEquals(tasks.map { it.id }.toSet(), first.map { it.taskId }.toSet())
        }
    }

    @Test
    fun `client messages cannot change tasks or broadcast forged events`() = apiTest {
        client.register()
        val token = client.login().token().accessToken
        withNotifications(token, token) { (sender, observer) ->
            sender.send("""{"type":"TASK_DELETED","taskId":1}""")
            assertEquals(CloseReason.Codes.VIOLATED_POLICY.code, withTimeout(5_000) { sender.closeReason.await() }?.code)
            val page = client.get("/tasks") { bearerAuth(token) }
            assertTrue(Json.decodeFromString<TaskPageResponse>(page.bodyAsText()).items.isEmpty())
            val task = client.createTask(token)
            observer.expectChange("TASK_CREATED", task.id)
        }
    }

    @Test
    fun `connection closes when its access token expires even without task changes`() = apiTest {
        val user = Json.decodeFromString<UserResponse>(client.register().bodyAsText())
        val token = signedToken(user.id, Instant.now().plusSeconds(3))
        withNotifications(token) { (session) ->
            val reason = assertNotNull(withTimeout(6_000) { session.closeReason.await() })
            assertEquals(CloseReason.Codes.VIOLATED_POLICY.code, reason.code)
        }
    }

    @Test
    fun `removed workspace member stops receiving future task notifications`() = apiTest {
        client.register("alice")
        val member = Json.decodeFromString<UserResponse>(client.register("bob").bodyAsText())
        val ownerToken = client.login("alice").token().accessToken
        val memberToken = client.login("bob").token().accessToken
        val seedTask = client.createTask(ownerToken)
        val added = client.post("/workspaces/${seedTask.workspaceId}/members") {
            bearerAuth(ownerToken)
            contentType(ContentType.Application.Json)
            setBody("""{"login":"bob","memberRole":"MEMBER"}""")
        }
        assertEquals(HttpStatusCode.Created, added.status, added.bodyAsText())

        withNotifications(memberToken) { (session) ->
            val removed = client.delete("/workspaces/${seedTask.workspaceId}/members/${member.id}") { bearerAuth(ownerToken) }
            assertEquals(HttpStatusCode.NoContent, removed.status)
            client.createTask(ownerToken)
            assertTrue(withTimeoutOrNull(250) { session.incoming.receive() } == null)
        }
    }

    private suspend fun ApiTestContext.withNotifications(
        vararg tokens: String,
        block: suspend (List<DefaultClientWebSocketSession>) -> Unit,
    ) {
        val sessions = mutableListOf<DefaultClientWebSocketSession>()
        try {
            for (token in tokens) {
                val ticketResponse = client.post("/notifications/ws-ticket") { bearerAuth(token) }
                assertEquals(HttpStatusCode.OK, ticketResponse.status, ticketResponse.bodyAsText())
                val ticket = Json.parseToJsonElement(ticketResponse.bodyAsText()).jsonObject
                    .getValue("ticket").jsonPrimitive.content
                val session = webSocketClient.webSocketSession("/ws/tasks?ticket=$ticket")
                sessions.add(session)
                assertEquals(TaskNotification("READY"), session.nextNotification())
            }
            block(sessions)
        } finally {
            sessions.forEach { it.close(); it.cancel() }
        }
    }

    private suspend fun DefaultClientWebSocketSession.nextNotification(): TaskNotification {
        val frame = assertIs<Frame.Text>(withTimeout(5_000) { incoming.receive() })
        val json = Json.parseToJsonElement(frame.readText()).jsonObject
        assertEquals(if (json.size == 1) setOf("type") else setOf("type", "taskId"), json.keys)
        return Json.decodeFromString(frame.readText())
    }

    private suspend fun DefaultClientWebSocketSession.expectChange(type: String, id: Long) {
        assertEquals(TaskNotification(type, id), nextNotification())
    }

    private suspend fun HttpClient.createTask(token: String): TaskResponse {
        val response = post("/tasks") {
            bearerAuth(token)
            contentType(ContentType.Application.Json)
            setBody("""{"title":"Notification test"}""")
        }
        assertEquals(HttpStatusCode.Created, response.status, response.bodyAsText())
        return Json.decodeFromString(response.bodyAsText())
    }

    private fun signedToken(
        userId: Long,
        expiresAt: Instant = Instant.now().plusSeconds(3600),
        secret: String = TEST_JWT_SECRET,
        issuer: String = TEST_JWT_ISSUER,
        audience: String = TEST_JWT_AUDIENCE,
    ): String = JWT.create().withIssuer(issuer).withAudience(audience)
        .withClaim("userId", userId.toString()).withExpiresAt(expiresAt).sign(Algorithm.HMAC256(secret))
}
