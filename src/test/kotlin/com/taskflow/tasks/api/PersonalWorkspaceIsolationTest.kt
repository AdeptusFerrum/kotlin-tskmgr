package com.taskflow.tasks.api

import com.taskflow.auth.api.TokenResponse
import com.taskflow.support.PostgresApiTest
import com.taskflow.support.login
import com.taskflow.support.register
import com.taskflow.tasks.domain.TaskAnalytics
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.delete
import io.ktor.http.contentType
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PersonalWorkspaceIsolationTest : PostgresApiTest() {
    @Test
    fun `private workspaces isolate tasks and personal analytics follows assignee`() = apiTest {
        assertEquals(HttpStatusCode.Created, client.register("alice").status)
        assertEquals(HttpStatusCode.Created, client.register("bob").status)
        val aliceToken = client.login("alice").let { assertEquals(HttpStatusCode.OK, it.status); it.tokenValue() }
        val bobToken = client.login("bob").let { assertEquals(HttpStatusCode.OK, it.status); it.tokenValue() }

        val created = client.post("/tasks") {
            bearerAuth(aliceToken)
            contentType(ContentType.Application.Json)
            setBody("""{"title":"Alice personal task"}""")
        }
        assertEquals(HttpStatusCode.Created, created.status, created.bodyAsText())
        val aliceTask = Json.decodeFromString<TaskResponse>(created.bodyAsText())

        // A separate account cannot enumerate or open another user's private task.
        val bobInitialPage = client.get("/tasks?scope=all") { bearerAuth(bobToken) }
        assertEquals(HttpStatusCode.OK, bobInitialPage.status)
        assertTrue(Json.decodeFromString<TaskPageResponse>(bobInitialPage.bodyAsText()).items.isEmpty())
        assertEquals(HttpStatusCode.NotFound, client.get("/tasks/${aliceTask.id}") { bearerAuth(bobToken) }.status)
        assertEquals(0, analytics(client.get("/analytics/me") { bearerAuth(bobToken) }.bodyAsText()).total)
        assertEquals(1, analytics(client.get("/analytics/me") { bearerAuth(aliceToken) }.bodyAsText()).total)

        // Workspace membership grants access to the shared project, but not personal ownership.
        val added = client.post("/workspaces/${aliceTask.workspaceId}/members") {
            bearerAuth(aliceToken)
            contentType(ContentType.Application.Json)
            setBody("""{"login":"bob","memberRole":"MEMBER"}""")
        }
        assertEquals(HttpStatusCode.Created, added.status, added.bodyAsText())
        val bobAll = client.get("/tasks?workspaceId=${aliceTask.workspaceId}&scope=all") { bearerAuth(bobToken) }
        assertEquals(listOf(aliceTask.id), Json.decodeFromString<TaskPageResponse>(bobAll.bodyAsText()).items.map { it.id })
        val bobMineBeforeAssignment = client.get("/tasks?workspaceId=${aliceTask.workspaceId}&scope=mine") { bearerAuth(bobToken) }
        assertTrue(Json.decodeFromString<TaskPageResponse>(bobMineBeforeAssignment.bodyAsText()).items.isEmpty())

        val update = client.put("/tasks/${aliceTask.id}") {
            bearerAuth(aliceToken)
            contentType(ContentType.Application.Json)
            setBody("""{"title":"Alice personal task","description":"","status":"TODO","priority":"NORMAL","assigneeId":${Json.decodeFromString<com.taskflow.workspaces.domain.WorkspaceMember>(added.bodyAsText()).userId},"labels":[]}""")
        }
        assertEquals(HttpStatusCode.OK, update.status, update.bodyAsText())

        val bobMineAfterAssignment = client.get("/tasks?workspaceId=${aliceTask.workspaceId}&scope=mine") { bearerAuth(bobToken) }
        assertEquals(listOf(aliceTask.id), Json.decodeFromString<TaskPageResponse>(bobMineAfterAssignment.bodyAsText()).items.map { it.id })
        assertEquals(1, analytics(client.get("/analytics/me") { bearerAuth(bobToken) }.bodyAsText()).total)
        assertEquals(0, analytics(client.get("/analytics/me") { bearerAuth(aliceToken) }.bodyAsText()).total)

        // Assignment notifications are workspace-scoped and disappear when membership is revoked.
        assertTrue(client.get("/notifications") { bearerAuth(bobToken) }.bodyAsText().contains("TASK_ASSIGNED"))
        assertEquals(HttpStatusCode.NoContent,
            client.delete("/workspaces/${aliceTask.workspaceId}/members/${Json.decodeFromString<com.taskflow.workspaces.domain.WorkspaceMember>(added.bodyAsText()).userId}") { bearerAuth(aliceToken) }.status)
        val notificationsAfterRemoval = client.get("/notifications") { bearerAuth(bobToken) }
        assertEquals(HttpStatusCode.OK, notificationsAfterRemoval.status)
        assertTrue(!notificationsAfterRemoval.bodyAsText().contains("TASK_ASSIGNED"))
        assertEquals(HttpStatusCode.NotFound, client.get("/tasks/${aliceTask.id}") { bearerAuth(bobToken) }.status)
    }

    private fun analytics(json: String): TaskAnalytics = Json.decodeFromString(json)
    private suspend fun io.ktor.client.statement.HttpResponse.tokenValue(): String =
        Json.decodeFromString<TokenResponse>(bodyAsText()).accessToken
}
