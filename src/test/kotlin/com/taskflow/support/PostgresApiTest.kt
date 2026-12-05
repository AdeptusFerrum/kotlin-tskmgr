package com.taskflow.support

import com.taskflow.application.module
import com.taskflow.auth.api.TokenResponse
import com.taskflow.auth.domain.UserRole
import com.taskflow.infrastructure.database.DatabaseSettings
import io.ktor.client.HttpClient
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.request.bearerAuth
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.server.config.MapApplicationConfig
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import org.junit.AfterClass
import org.junit.BeforeClass
import org.testcontainers.postgresql.PostgreSQLContainer
import java.sql.Connection
import kotlin.test.assertEquals

abstract class PostgresApiTest {
    protected fun apiTest(
        resetData: Boolean = true,
        authenticated: Boolean = false,
        authenticatedRole: UserRole = UserRole.USER,
        settings: Map<String, String> = emptyMap(),
        block: suspend ApiTestContext.() -> Unit,
    ) = testApplication {
        if (resetData) resetTables()
        environment {
            config = MapApplicationConfig(
                "database.url" to postgres.jdbcUrl,
                "database.user" to postgres.username,
                "database.password" to postgres.password,
                "database.poolSize" to "3",
                "jwt.secret" to TEST_JWT_SECRET,
                "jwt.issuer" to TEST_JWT_ISSUER,
                "jwt.audience" to TEST_JWT_AUDIENCE,
                "jwt.expiresInSeconds" to "900",
                "jwt.refreshDays" to "30",
                "jwt.cookieSecure" to "false",
                "search.elasticsearchUrl" to "http://localhost:9200",
                "search.enabled" to "false",
                "storage.uploadDirectory" to System.getProperty("java.io.tmpdir") + "/taskflow-test-uploads",
            ).apply {
                if (authenticated && authenticatedRole == UserRole.ADMIN) {
                    put("admin.login", "task_tester")
                    put("admin.password", TEST_PASSWORD)
                }
                settings.forEach { (key, value) -> put(key, value) }
            }
        }
        application { module() }
        startApplication()
        val requestClient = if (authenticated) {
            if (resetData && authenticatedRole == UserRole.USER) {
                assertEquals(HttpStatusCode.Created, client.register("task_tester").status)
            }
            val response = client.login("task_tester")
            assertEquals(HttpStatusCode.OK, response.status)
            val token = Json.decodeFromString<TokenResponse>(response.bodyAsText()).accessToken
            createClient { defaultRequest { bearerAuth(token) } }
        } else {
            client
        }
        ApiTestContext(requestClient, createClient { install(WebSockets) }).block()
    }

    protected fun <T> withConnection(block: (Connection) -> T): T = postgres.createConnection("").use(block)

    protected fun databaseSettings() = DatabaseSettings(postgres.jdbcUrl, postgres.username, postgres.password, 3)

    private fun resetTables() = withConnection { connection ->
        // Reset only this test container, before startup can create an administrator.
        for (table in listOf("workspace_invitations", "task_attachments", "task_dependencies", "task_checklist_items", "task_labels", "task_comments", "notifications", "audit_logs", "refresh_tokens", "tasks", "projects", "workspace_members", "workspaces", "users")) {
            connection.metaData.getTables(null, "public", table, arrayOf("TABLE")).use { tables ->
                if (tables.next()) {
                    connection.createStatement().use { it.execute("TRUNCATE TABLE $table RESTART IDENTITY CASCADE") }
                }
            }
        }
    }

    companion object {
        private val postgres = PostgreSQLContainer("postgres:18.6-alpine")

        @BeforeClass
        @JvmStatic
        fun startDatabase() { postgres.start() }

        @AfterClass
        @JvmStatic
        fun stopDatabase() { postgres.stop() }
    }
}

class ApiTestContext(val client: HttpClient, val webSocketClient: HttpClient)
