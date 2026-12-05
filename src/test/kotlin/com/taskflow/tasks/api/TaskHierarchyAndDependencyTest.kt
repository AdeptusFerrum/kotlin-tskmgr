package com.taskflow.tasks.api

import com.taskflow.support.ApiTestContext
import com.taskflow.support.PostgresApiTest
import com.taskflow.support.login
import com.taskflow.support.register
import com.taskflow.support.token
import io.ktor.client.request.bearerAuth
import io.ktor.http.contentType
import io.ktor.client.request.delete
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
import kotlin.test.assertNull

class TaskHierarchyAndDependencyTest : PostgresApiTest() {
    @Test
    fun `task dependency cycles are rejected`() = apiTest {
        assertEquals(HttpStatusCode.Created, client.register("cycle_user").status)
        val token = client.login("cycle_user").token().accessToken
        val first = createTask(token, "First")
        val second = createTask(token, "Second", first.projectId)

        val firstDependsOnSecond = client.post("/tasks/${first.id}/dependencies") {
            bearerAuth(token); contentType(ContentType.Application.Json)
            setBody("""{"dependsOnTaskId":${second.id}}""")
        }
        assertEquals(HttpStatusCode.Created, firstDependsOnSecond.status, firstDependsOnSecond.bodyAsText())

        val reverseDependency = client.post("/tasks/${second.id}/dependencies") {
            bearerAuth(token); contentType(ContentType.Application.Json)
            setBody("""{"dependsOnTaskId":${first.id}}""")
        }
        assertEquals(HttpStatusCode.BadRequest, reverseDependency.status, reverseDependency.bodyAsText())
    }

    @Test
    fun `parent task cycles are rejected and child survives parent deletion`() = apiTest {
        assertEquals(HttpStatusCode.Created, client.register("tree_user").status)
        val token = client.login("tree_user").token().accessToken
        val parent = createTask(token, "Parent")
        val child = createTask(token, "Child", parent.projectId, parent.id)

        val cycle = client.put("/tasks/${parent.id}") {
            bearerAuth(token); contentType(ContentType.Application.Json)
            setBody("""{"title":"Parent","description":"","status":"TODO","priority":"NORMAL","parentTaskId":${child.id},"labels":[]}""")
        }
        assertEquals(HttpStatusCode.BadRequest, cycle.status, cycle.bodyAsText())

        assertEquals(HttpStatusCode.NoContent, client.delete("/tasks/${parent.id}") { bearerAuth(token) }.status)
        val retainedChild = Json.decodeFromString<TaskResponse>(
            client.get("/tasks/${child.id}") { bearerAuth(token) }.bodyAsText()
        )
        assertNull(retainedChild.parentTaskId)
    }

    private suspend fun ApiTestContext.createTask(token: String, title: String, projectId: Long? = null, parentTaskId: Long? = null): TaskResponse {
        val project = projectId?.let { "\"projectId\":$it," }.orEmpty()
        val parent = parentTaskId?.let { "\"parentTaskId\":$it," }.orEmpty()
        val response = client.post("/tasks") {
            bearerAuth(token); contentType(ContentType.Application.Json)
            setBody("""{$project$parent"title":"$title"}""")
        }
        assertEquals(HttpStatusCode.Created, response.status, response.bodyAsText())
        return Json.decodeFromString(response.bodyAsText())
    }
}
