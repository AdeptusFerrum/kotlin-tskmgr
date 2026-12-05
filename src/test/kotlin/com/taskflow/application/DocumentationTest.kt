package com.taskflow.application

import com.taskflow.auth.api.UserResponse
import com.taskflow.support.PostgresApiTest
import com.taskflow.support.TEST_ADMIN_LOGIN
import com.taskflow.support.TEST_ADMIN_SETTINGS
import com.taskflow.support.assertError
import com.taskflow.support.login
import com.taskflow.support.token
import com.taskflow.tasks.api.TaskResponse
import com.taskflow.tasks.api.TaskPageResponse
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.swagger.v3.oas.models.OpenAPI
import io.swagger.v3.oas.models.PathItem.HttpMethod
import io.swagger.v3.oas.models.security.SecurityScheme
import io.swagger.v3.parser.OpenAPIV3Parser
import io.swagger.v3.parser.core.models.ParseOptions
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import io.swagger.v3.core.util.Json as SwaggerJson

class DocumentationTest : PostgresApiTest() {
    @Test
    fun `OpenAPI is public valid and covers every application endpoint`() = apiTest {
        val response = client.get("/openapi.yaml")
        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals(ContentType.Application.Yaml, response.contentType()?.withoutParameters())
        val api = parseSpecification(response.bodyAsText())
        assertEquals("3.0.3", api.openapi)
        assertEquals("TaskFlow API", api.info.title)
        assertEquals(listOf("/"), api.servers.map { it.url })
        val expected = mapOf(
            "/" to setOf(HttpMethod.GET),
            "/app" to setOf(HttpMethod.GET),
            "/health/live" to setOf(HttpMethod.GET),
            "/health/ready" to setOf(HttpMethod.GET),
            "/auth/register" to setOf(HttpMethod.POST),
            "/auth/login" to setOf(HttpMethod.POST),
            "/auth/refresh" to setOf(HttpMethod.POST),
            "/auth/logout" to setOf(HttpMethod.POST),
            "/auth/me" to setOf(HttpMethod.GET),
            "/tasks" to setOf(HttpMethod.GET, HttpMethod.POST),
            "/tasks/{id}" to setOf(HttpMethod.GET, HttpMethod.PUT, HttpMethod.DELETE),
            "/tasks/{id}/comments" to setOf(HttpMethod.GET, HttpMethod.POST),
            "/tasks/{id}/checklist" to setOf(HttpMethod.GET, HttpMethod.POST),
            "/tasks/{id}/checklist/{itemId}" to setOf(HttpMethod.PATCH),
            "/tasks/{id}/dependencies" to setOf(HttpMethod.GET, HttpMethod.POST),
            "/tasks/{id}/dependencies/{dependsOnId}" to setOf(HttpMethod.DELETE),
            "/tasks/{id}/attachments" to setOf(HttpMethod.GET, HttpMethod.POST),
            "/tasks/{id}/attachments/{attachmentId}/download" to setOf(HttpMethod.GET),
            "/tasks/{id}/attachments/{attachmentId}" to setOf(HttpMethod.DELETE),
            "/workspaces" to setOf(HttpMethod.GET, HttpMethod.POST),
            "/workspaces/{workspaceId}/projects" to setOf(HttpMethod.GET, HttpMethod.POST),
            "/workspaces/{workspaceId}/projects/{projectId}" to setOf(HttpMethod.PATCH),
            "/workspaces/{workspaceId}/projects/{projectId}/archive" to setOf(HttpMethod.PATCH),
            "/workspaces/{workspaceId}/members" to setOf(HttpMethod.GET, HttpMethod.POST),
            "/workspaces/{workspaceId}/members/{memberId}" to setOf(HttpMethod.DELETE),
            "/workspaces/{workspaceId}/invitations" to setOf(HttpMethod.GET, HttpMethod.POST),
            "/workspaces/{workspaceId}/invitations/{invitationId}" to setOf(HttpMethod.DELETE),
            "/invitations/accept" to setOf(HttpMethod.POST),
            "/analytics/me" to setOf(HttpMethod.GET),
            "/calendar" to setOf(HttpMethod.GET),
            "/audit" to setOf(HttpMethod.GET),
            "/search/tasks" to setOf(HttpMethod.GET),
            "/notifications" to setOf(HttpMethod.GET),
            "/notifications/read-all" to setOf(HttpMethod.POST),
            "/notifications/ws-ticket" to setOf(HttpMethod.POST),
            "/notifications/{id}/read" to setOf(HttpMethod.POST),
            "/ws/tasks" to setOf(HttpMethod.GET),
            "/docs" to setOf(HttpMethod.GET),
            "/openapi.yaml" to setOf(HttpMethod.GET),
        )
        assertEquals(expected, api.paths.mapValues { (_, path) -> path.readOperationsMap().keys })
        val operations = api.paths.values.flatMap { it.readOperations() }
        assertEquals(operations.size, operations.map { it.operationId }.toSet().size)
        assertTrue(operations.all { !it.summary.isNullOrBlank() && !it.responses.isNullOrEmpty() })
    }

    @Test
    fun `specification documents authentication and roles and matches request DTOs`() = apiTest {
        val api = parseSpecification(client.get("/openapi.yaml").bodyAsText())
        val bearer = api.components.securitySchemes.getValue("bearerAuth")
        assertEquals(SecurityScheme.Type.HTTP, bearer.type)
        assertEquals("bearer", bearer.scheme)
        assertEquals("JWT", bearer.bearerFormat)
        val cookie = api.components.securitySchemes.getValue("cookieAuth")
        assertEquals(SecurityScheme.Type.APIKEY, cookie.type)
        assertEquals(SecurityScheme.In.COOKIE, cookie.`in`)
        assertEquals("taskflow_refresh", cookie.name)
        for ((path, item) in api.paths) {
            for ((method, operation) in item.readOperationsMap()) {
                val security = operation.security ?: api.security
                val expectedScheme = when {
                    path in setOf("/auth/refresh", "/auth/logout") -> "cookieAuth"
                    path in setOf("/auth/me", "/tasks", "/tasks/{id}", "/workspaces", "/invitations/accept", "/analytics/me", "/calendar", "/audit", "/search/tasks", "/notifications") ||
                        path.startsWith("/tasks/") || path.startsWith("/workspaces/") || path.startsWith("/notifications/") -> "bearerAuth"
                    else -> null
                }
                assertEquals(expectedScheme, security?.singleOrNull()?.keys?.singleOrNull(), "$method $path")
                if (expectedScheme == "bearerAuth") assertTrue(operation.responses.containsKey("401"))
            }
        }
        val schemas = api.components.schemas
        assertEquals(setOf("name", "status", "docs"), schemas.getValue("ApiInfo").required.toSet())
        assertEquals(setOf("items", "limit", "offset", "hasMore"), schemas.getValue("TaskPageResponse").required.toSet())
        assertEquals(listOf("title"), schemas.getValue("CreateTaskRequest").required)
        assertEquals(setOf("title", "description", "status"), schemas.getValue("UpdateTaskRequest").required.toSet())
        for (name in listOf("CreateTaskRequest", "UpdateTaskRequest", "Credentials")) {
            assertEquals(false, schemas.getValue(name).additionalProperties)
        }
        assertEquals(setOf("id", "login", "role"), schemas.getValue("UserResponse").properties.keys)
        assertEquals(setOf("id", "login", "role"), schemas.getValue("UserResponse").required.toSet())
        assertEquals(listOf("USER", "ADMIN"), schemas.getValue("UserRole").enum)
        assertEquals(true, schemas.getValue("Credentials").properties.getValue("password").writeOnly)
        assertEquals(listOf("TODO", "IN_PROGRESS", "DONE"), schemas.getValue("TaskStatus").enum)
        assertTrue(api.paths.getValue("/tasks/{id}").delete.responses.getValue("204").content.isNullOrEmpty())
        assertTrue(api.paths.getValue("/tasks/{id}").delete.responses.containsKey("403"))
        assertEquals(setOf("101", "401", "500"), api.paths.getValue("/ws/tasks").get.responses.keys)
        assertEquals(setOf("type"), schemas.getValue("TaskNotification").required.toSet())
        assertEquals(listOf("READY", "TASK_CREATED", "TASK_UPDATED", "TASK_DELETED", "TASK_COMMENTED"),
            schemas.getValue("TaskNotification").properties.getValue("type").enum)
    }

    @Test
    fun `Swagger UI and all its assets are public and served locally`() = apiTest {
        for (path in listOf("/docs", "/docs/")) {
            val response = client.get(path)
            assertEquals(HttpStatusCode.OK, response.status)
            assertEquals(ContentType.Text.Html, response.contentType()?.withoutParameters())
            val html = response.bodyAsText()
            assertTrue(html.contains("id=\"swagger-ui\""))
            assertFalse(html.contains("\${swaggerUiVersion}"))
            val resources = Regex("(?:src|href)=\"([^\"]+)\"").findAll(html).map { it.groupValues[1] }.toList()
            assertEquals(4, resources.size)
            for (resource in resources) {
                assertTrue(resource.startsWith("/docs/"), resource)
                val asset = client.get(resource)
                assertEquals(HttpStatusCode.OK, asset.status, resource)
                assertTrue(asset.bodyAsText().isNotEmpty(), resource)
            }
        }
        val script = client.get("/docs/swagger-initializer.js").bodyAsText()
        assertTrue(script.contains("url: \"/openapi.yaml\""))
        assertTrue(script.contains("persistAuthorization: false"))
        assertTrue(script.contains("validatorUrl: null"))
    }

    @Test
    fun `documentation routes do not expose application configuration or arbitrary resources`() = apiTest {
        for (path in listOf("/docs/missing.js", "/docs/application.yaml", "/docs/assets/application.yaml",
            "/docs/assets/logback.xml")) {
            client.get(path).assertError(HttpStatusCode.NotFound, "ROUTE_NOT_FOUND")
        }
        client.get("/docs/%2e%2e/application.yaml").assertError(HttpStatusCode.BadRequest, "INVALID_REQUEST")
    }

    @Test
    fun `OpenAPI examples execute registration login and the complete CRUD cycle`() = apiTest(settings = TEST_ADMIN_SETTINGS) {
        val api = parseSpecification(client.get("/openapi.yaml").bodyAsText())
        fun example(name: String): String = SwaggerJson.mapper().writeValueAsString(api.components.schemas.getValue(name).example)

        val credentials = example("Credentials")
        val registration = client.post("/auth/register") {
            contentType(ContentType.Application.Json)
            setBody(credentials)
        }
        assertEquals(HttpStatusCode.Created, registration.status)
        assertEquals("student", Json.decodeFromString<UserResponse>(registration.bodyAsText()).login)
        client.post("/auth/register") {
            contentType(ContentType.Application.Json)
            setBody(credentials)
        }.assertError(HttpStatusCode.Conflict, "LOGIN_ALREADY_TAKEN")
        val login = client.post("/auth/login") {
            contentType(ContentType.Application.Json)
            setBody(credentials)
        }
        assertEquals(HttpStatusCode.OK, login.status)
        val token = login.token().accessToken
        val created = client.post("/tasks") {
            bearerAuth(token)
            contentType(ContentType.Application.Json)
            setBody(example("CreateTaskRequest"))
        }
        assertEquals(HttpStatusCode.Created, created.status)
        val task = Json.decodeFromString<TaskResponse>(created.bodyAsText())
        val location = assertNotNull(created.headers[HttpHeaders.Location])
        val taskRead = client.get(location) { bearerAuth(token) }
        assertEquals(task, Json.decodeFromString<TaskResponse>(taskRead.bodyAsText()))
        val pageResponse = client.get("/tasks?status=IN_PROGRESS&q=Ktor") { bearerAuth(token) }
        val page = Json.decodeFromString<TaskPageResponse>(pageResponse.bodyAsText())
        assertEquals(listOf(task), page.items)
        assertEquals(false, page.hasMore)
        val update = client.put(location) {
            bearerAuth(token)
            contentType(ContentType.Application.Json)
            setBody(example("UpdateTaskRequest"))
        }
        assertEquals(HttpStatusCode.OK, update.status)
        assertEquals("DONE", Json.decodeFromString<TaskResponse>(update.bodyAsText()).status)
        client.put(location) {
            bearerAuth(token)
            contentType(ContentType.Application.Json)
            setBody("""{"title":"Incomplete"}""")
        }.assertError(HttpStatusCode.BadRequest, "INVALID_REQUEST")
        client.delete(location).assertError(HttpStatusCode.Unauthorized, "UNAUTHORIZED")
        val deleted = client.delete(location) { bearerAuth(token) }
        assertEquals(HttpStatusCode.NoContent, deleted.status)
        assertEquals("", deleted.bodyAsText())
        client.get(location) { bearerAuth(token) }.assertError(HttpStatusCode.NotFound, "TASK_NOT_FOUND")
    }

    private fun parseSpecification(yaml: String): OpenAPI {
        val result = OpenAPIV3Parser().readContents(yaml, null, ParseOptions().apply { isResolve = true })
        assertTrue(result.messages.isNullOrEmpty(), result.messages.orEmpty().joinToString("\n"))
        return assertNotNull(result.openAPI)
    }
}
