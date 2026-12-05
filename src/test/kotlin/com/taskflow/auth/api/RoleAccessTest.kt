package com.taskflow.auth.api

import com.auth0.jwt.JWT
import com.auth0.jwt.algorithms.Algorithm
import com.taskflow.auth.domain.UserRole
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
import com.taskflow.tasks.api.TaskResponse
import io.ktor.client.HttpClient
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals

class RoleAccessTest : PostgresApiTest() {
    @Test
    fun `me requires JWT and returns the current public user data for both roles`() = apiTest(settings = TEST_ADMIN_SETTINGS) {
        client.get("/auth/me").assertError(HttpStatusCode.Unauthorized, "UNAUTHORIZED")
        client.get("/auth/me") { bearerAuth("invalid") }.assertError(HttpStatusCode.Unauthorized, "UNAUTHORIZED")
        client.register()
        for ((login, role) in listOf("student" to "USER", TEST_ADMIN_LOGIN to "ADMIN")) {
            val token = client.login(login).token().accessToken
            val response = client.get("/auth/me") { bearerAuth(token) }
            assertEquals(HttpStatusCode.OK, response.status)
            assertEquals("no-store", response.headers[HttpHeaders.CacheControl])
            assertEquals(setOf("id", "login", "role"), Json.parseToJsonElement(response.bodyAsText()).jsonObject.keys)
            val user = Json.decodeFromString<UserResponse>(response.bodyAsText())
            assertEquals(login, user.login)
            assertEquals(role, user.role)
        }
    }

    @Test
    fun `workspace owner can create update and delete own task while another member cannot`() = apiTest {
        client.register("alice")
        client.register("bob")
        val aliceToken = client.login("alice").token().accessToken
        val bobToken = client.login("bob").token().accessToken
        val task = client.createTask(aliceToken)
        val invited = client.post("/workspaces/${task.workspaceId}/members") {
            bearerAuth(aliceToken)
            contentType(ContentType.Application.Json)
            setBody("""{"login":"bob","memberRole":"MEMBER"}""")
        }
        assertEquals(HttpStatusCode.Created, invited.status, invited.bodyAsText())

        val path = "/tasks/${task.id}"
        val updated = client.put(path) {
            bearerAuth(aliceToken)
            contentType(ContentType.Application.Json)
            setBody("""{"title":"Updated by owner","description":"","status":"DONE"}""")
        }
        assertEquals(HttpStatusCode.OK, updated.status)
        client.delete(path).assertError(HttpStatusCode.Unauthorized, "UNAUTHORIZED")
        client.delete(path) { bearerAuth(bobToken) }.assertError(HttpStatusCode.Forbidden, "FORBIDDEN")
        assertEquals(updated.bodyAsText(), client.get(path) { bearerAuth(aliceToken) }.bodyAsText())
        assertEquals(HttpStatusCode.NoContent, client.delete(path) { bearerAuth(aliceToken) }.status)
        client.get(path) { bearerAuth(aliceToken) }.assertError(HttpStatusCode.NotFound, "TASK_NOT_FOUND")
    }

    @Test
    fun `membership permission is checked after authentication and task visibility`() = apiTest {
        client.register("alice")
        client.register("bob")
        val aliceToken = client.login("alice").token().accessToken
        val bobToken = client.login("bob").token().accessToken
        val task = client.createTask(aliceToken)
        client.post("/workspaces/${task.workspaceId}/members") {
            bearerAuth(aliceToken)
            contentType(ContentType.Application.Json)
            setBody("""{"login":"bob","memberRole":"MEMBER"}""")
        }.also { assertEquals(HttpStatusCode.Created, it.status) }

        client.delete("/tasks/invalid").assertError(HttpStatusCode.Unauthorized, "UNAUTHORIZED")
        client.delete("/tasks/invalid") { bearerAuth(bobToken) }.assertError(HttpStatusCode.BadRequest, "VALIDATION_ERROR")
        client.delete("/tasks/${task.id}") { bearerAuth(bobToken) }.assertError(HttpStatusCode.Forbidden, "FORBIDDEN")
    }

    @Test
    fun `role in signed JWT or request headers cannot promote a member`() = apiTest {
        client.register("alice")
        client.register("bob")
        val alice = client.me(client.login("alice").token().accessToken)
        val bobToken = client.login("bob").token().accessToken
        val forgedRoleToken = JWT.create()
            .withIssuer(TEST_JWT_ISSUER).withAudience(TEST_JWT_AUDIENCE)
            .withExpiresAt(Instant.now().plusSeconds(900))
            .withClaim("userId", alice.id.toString()).withClaim("role", "ADMIN")
            .sign(Algorithm.HMAC256(TEST_JWT_SECRET))
        val bobTask = client.createTask(bobToken)
        client.post("/workspaces/${bobTask.workspaceId}/members") {
            bearerAuth(bobToken)
            contentType(ContentType.Application.Json)
            setBody("""{"login":"alice","memberRole":"MEMBER"}""")
        }.also { assertEquals(HttpStatusCode.Created, it.status) }
        client.delete("/tasks/${bobTask.id}?role=ADMIN") {
            bearerAuth(forgedRoleToken)
            header("X-Role", "ADMIN")
        }.assertError(HttpStatusCode.Forbidden, "FORBIDDEN")
        assertEquals("USER", client.me(forgedRoleToken).role)
        assertEquals(HttpStatusCode.OK, client.get("/tasks/${bobTask.id}") { bearerAuth(forgedRoleToken) }.status)
    }

    @Test
    fun `database role changes take effect with the same token inside workspace membership`() = apiTest(settings = TEST_ADMIN_SETTINGS) {
        client.register()
        val ownerToken = client.login().token().accessToken
        val adminToken = client.login(TEST_ADMIN_LOGIN).token().accessToken
        val task = client.createTask(ownerToken)
        client.post("/workspaces/${task.workspaceId}/members") {
            bearerAuth(ownerToken)
            contentType(ContentType.Application.Json)
            setBody("""{"login":"$TEST_ADMIN_LOGIN","memberRole":"MEMBER"}""")
        }.also { assertEquals(HttpStatusCode.Created, it.status) }
        val admin = client.me(adminToken)
        setRole(admin.id, "USER")
        assertEquals("USER", client.me(adminToken).role)
        client.delete("/tasks/${task.id}") { bearerAuth(adminToken) }.assertError(HttpStatusCode.Forbidden, "FORBIDDEN")
        setRole(admin.id, "ADMIN")
        assertEquals("ADMIN", client.me(adminToken).role)
        assertEquals(HttpStatusCode.NoContent, client.delete("/tasks/${task.id}") { bearerAuth(adminToken) }.status)
        withConnection { connection ->
            connection.prepareStatement("DELETE FROM workspaces WHERE owner_id = ?").use { it.setLong(1, admin.id); it.executeUpdate() }
            connection.prepareStatement("DELETE FROM users WHERE id = ?").use { it.setLong(1, admin.id); it.executeUpdate() }
        }
        client.get("/auth/me") { bearerAuth(adminToken) }.assertError(HttpStatusCode.Unauthorized, "UNAUTHORIZED")
    }

    private suspend fun HttpClient.me(token: String): UserResponse =
        Json.decodeFromString(get("/auth/me") { bearerAuth(token) }.bodyAsText())

    private suspend fun HttpClient.createTask(token: String): TaskResponse {
        val response = post("/tasks") {
            bearerAuth(token)
            contentType(ContentType.Application.Json)
            setBody("""{"title":"Role test"}""")
        }
        assertEquals(HttpStatusCode.Created, response.status, response.bodyAsText())
        return Json.decodeFromString(response.bodyAsText())
    }

    private fun setRole(id: Long, role: String) = withConnection { connection ->
        connection.prepareStatement("UPDATE users SET role = ? WHERE id = ?").use {
            it.setString(1, role)
            it.setLong(2, id)
            assertEquals(1, it.executeUpdate())
        }
    }
}
