package com.taskflow.auth.api

import com.auth0.jwt.JWT
import com.auth0.jwt.JWTCreator
import com.auth0.jwt.algorithms.Algorithm
import com.taskflow.support.PostgresApiTest
import com.taskflow.support.TEST_JWT_AUDIENCE
import com.taskflow.support.TEST_JWT_ISSUER
import com.taskflow.support.TEST_JWT_SECRET
import com.taskflow.support.assertError
import com.taskflow.support.login
import com.taskflow.support.register
import com.taskflow.support.token
import com.taskflow.tasks.api.TaskResponse
import com.taskflow.tasks.api.TaskPageResponse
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
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class JwtAuthenticationTest : PostgresApiTest() {
    @Test
    fun `all task reads and writes require Bearer authentication and leave data unchanged on failure`() = apiTest {
        client.register()
        val token = client.login().token().accessToken
        val task = client.createTask(token)
        for (header in listOf(null, "", "Basic abc", "Bearer garbage", "Bearer")) {
            client.assertWritesRejected(task.id, header)
        }
        client.get("/tasks/${task.id}").assertError(HttpStatusCode.Unauthorized, "UNAUTHORIZED")
        client.get("/tasks").assertError(HttpStatusCode.Unauthorized, "UNAUTHORIZED")
        assertEquals(task, Json.decodeFromString<TaskResponse>(client.get("/tasks/${task.id}") { bearerAuth(token) }.bodyAsText()))
        assertEquals(listOf(task), Json.decodeFromString<TaskPageResponse>(client.get("/tasks") { bearerAuth(token) }.bodyAsText()).items)
    }

    @Test
    fun `task reads are private and reject missing or invalid Bearer tokens`() = apiTest {
        client.register()
        val token = client.login().token().accessToken
        val task = client.createTask(token)
        for (path in listOf("/tasks", "/tasks/${task.id}")) {
            client.get(path).assertError(HttpStatusCode.Unauthorized, "UNAUTHORIZED")
            client.get(path) { bearerAuth("invalid") }.assertError(HttpStatusCode.Unauthorized, "UNAUTHORIZED")
            assertEquals(HttpStatusCode.OK, client.get(path) { bearerAuth(token) }.status)
        }
    }

    @Test
    fun `workspace owner can create update and delete own task with a USER token`() = apiTest {
        client.register()
        val token = client.login().token().accessToken
        val task = client.createTask(token)
        val updated = client.put("/tasks/${task.id}") {
            bearerAuth(token)
            contentType(ContentType.Application.Json)
            setBody("""{"title":"Updated","description":"","status":"DONE"}""")
        }
        assertEquals(HttpStatusCode.OK, updated.status)
        assertEquals("DONE", Json.decodeFromString<TaskResponse>(updated.bodyAsText()).status)
        assertEquals(HttpStatusCode.NoContent, client.delete("/tasks/${task.id}") { bearerAuth(token) }.status)
    }

    @Test
    fun `wrong signature algorithm issuer audience and expired tokens are rejected`() = apiTest {
        client.register()
        val task = client.createTask(client.login().token().accessToken)
        val tokens = listOf(
            signedToken(algorithm = Algorithm.HMAC256("another-secret-at-least-32-bytes-long")),
            signedToken(algorithm = Algorithm.HMAC384(TEST_JWT_SECRET)),
            signedToken(algorithm = Algorithm.none()),
            signedToken { withIssuer("another-api") },
            signedToken { withAudience("another-client") },
            signedToken { withExpiresAt(Instant.now().minusSeconds(60)) },
            signedToken { withNotBefore(Instant.now().plusSeconds(3600)) },
            signedToken { withIssuedAt(Instant.now().plusSeconds(3600)) },
            signedToken().dropLast(8) + "tampered",
        )
        val validToken = client.login().token().accessToken
        for (token in tokens) client.assertWritesRejected(task.id, "Bearer $token")
        assertEquals(task, Json.decodeFromString<TaskResponse>(client.get("/tasks/${task.id}") { bearerAuth(validToken) }.bodyAsText()))
    }

    @Test
    fun `missing or invalid expiry and user id claims cannot authorize writes`() = apiTest {
        client.register()
        val task = client.createTask(client.login().token().accessToken)
        val algorithm = Algorithm.HMAC256(TEST_JWT_SECRET)
        val tokens = listOf(
            JWT.create().withIssuer(TEST_JWT_ISSUER).withAudience(TEST_JWT_AUDIENCE)
                .withClaim("userId", "1").sign(algorithm),
            JWT.create().withIssuer(TEST_JWT_ISSUER).withAudience(TEST_JWT_AUDIENCE)
                .withExpiresAt(Instant.now().plusSeconds(3600)).sign(algorithm),
            signedToken { withNullClaim("exp") },
            signedToken { withClaim("exp", "never") },
            signedToken { withNullClaim("userId") },
            signedToken { withClaim("userId", true) },
            signedToken { withClaim("userId", 1.5) },
            signedToken { withClaim("userId", 1L) },
        ) + listOf("", "abc", "0", "-1", "999", "9223372036854775808").map { id ->
            signedToken { withClaim("userId", id) }
        }
        for (token in tokens) client.assertWritesRejected(task.id, "Bearer $token")
    }

    @Test
    fun `token stops working if its user no longer exists`() = apiTest {
        client.register()
        val token = client.login().token().accessToken
        val task = client.createTask(token)
        withConnection { connection -> connection.createStatement().use { it.executeUpdate("DELETE FROM workspaces"); it.executeUpdate("DELETE FROM users") } }
        client.assertWritesRejected(task.id, "Bearer $token")
        client.get("/tasks/${task.id}").assertError(HttpStatusCode.Unauthorized, "UNAUTHORIZED")
    }

    @Test
    fun `authentication runs before validating task ids and bodies`() = apiTest {
        client.post("/tasks") {
            contentType(ContentType.Application.Json)
            setBody("{")
        }.assertError(HttpStatusCode.Unauthorized, "UNAUTHORIZED")
        client.put("/tasks/invalid").assertError(HttpStatusCode.Unauthorized, "UNAUTHORIZED")
        client.delete("/tasks/invalid").assertError(HttpStatusCode.Unauthorized, "UNAUTHORIZED")
    }

    private suspend fun HttpClient.createTask(token: String): TaskResponse {
        val response = post("/tasks") {
            bearerAuth(token)
            contentType(ContentType.Application.Json)
            setBody("""{"title":"Protected task"}""")
        }
        assertEquals(HttpStatusCode.Created, response.status)
        return Json.decodeFromString(response.bodyAsText())
    }

    private suspend fun HttpClient.assertWritesRejected(id: Long, authorization: String?) {
        val responses = listOf(
            post("/tasks") {
                authorization?.let { header(HttpHeaders.Authorization, it) }
                contentType(ContentType.Application.Json)
                setBody("""{"title":"Unauthorized creation"}""")
            },
            put("/tasks/$id") {
                authorization?.let { header(HttpHeaders.Authorization, it) }
                contentType(ContentType.Application.Json)
                setBody("""{"title":"Unauthorized update","description":"","status":"DONE"}""")
            },
            delete("/tasks/$id") { authorization?.let { header(HttpHeaders.Authorization, it) } },
        )
        for (response in responses) {
            response.assertError(HttpStatusCode.Unauthorized, "UNAUTHORIZED")
            assertTrue(response.headers[HttpHeaders.WWWAuthenticate]?.startsWith("Bearer ") == true)
        }
    }

    private fun signedToken(
        algorithm: Algorithm = Algorithm.HMAC256(TEST_JWT_SECRET),
        configure: JWTCreator.Builder.() -> Unit = {},
    ): String = JWT.create()
        .withIssuer(TEST_JWT_ISSUER)
        .withAudience(TEST_JWT_AUDIENCE)
        .withExpiresAt(Instant.now().plusSeconds(3600))
        .withClaim("userId", "1")
        .apply(configure)
        .sign(algorithm)
}
