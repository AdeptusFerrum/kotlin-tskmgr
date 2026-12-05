package com.taskflow.application

import com.taskflow.support.PostgresApiTest
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals

class HealthRoutesTest : PostgresApiTest() {
    @Test
    fun `liveness and readiness endpoints report application and database status`() = apiTest {
        val live = client.get("/health/live")
        assertEquals(HttpStatusCode.OK, live.status)
        assertEquals("UP", Json.decodeFromString<Map<String, String>>(live.bodyAsText())["status"])

        val ready = client.get("/health/ready")
        assertEquals(HttpStatusCode.OK, ready.status)
        val body = Json.decodeFromString<Map<String, String>>(ready.bodyAsText())
        assertEquals("UP", body["status"])
        assertEquals("UP", body["database"])
    }
}
