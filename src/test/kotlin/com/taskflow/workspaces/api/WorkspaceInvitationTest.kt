package com.taskflow.workspaces.api

import com.taskflow.support.PostgresApiTest
import com.taskflow.support.login
import com.taskflow.support.register
import com.taskflow.support.token
import com.taskflow.workspaces.domain.CreatedWorkspaceInvitation
import com.taskflow.workspaces.domain.Workspace
import com.taskflow.workspaces.domain.WorkspaceMember
import io.ktor.client.request.bearerAuth
import io.ktor.http.contentType
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.request.delete
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import kotlinx.serialization.json.Json
import kotlinx.serialization.encodeToString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WorkspaceInvitationTest : PostgresApiTest() {
    @Test
    fun `invitation is single use and grants only its selected workspace role`() = apiTest {
        assertEquals(HttpStatusCode.Created, client.register("alice").status)
        assertEquals(HttpStatusCode.Created, client.register("bob").status)
        val aliceToken = client.login("alice").token().accessToken
        val bobToken = client.login("bob").token().accessToken
        val aliceWorkspace = Json.decodeFromString<List<Workspace>>(
            client.get("/workspaces") { bearerAuth(aliceToken) }.bodyAsText()
        ).single()

        val createdResponse = client.post("/workspaces/${aliceWorkspace.id}/invitations") {
            bearerAuth(aliceToken)
            contentType(ContentType.Application.Json)
            setBody("""{"memberRole":"VIEWER"}""")
        }
        assertEquals(HttpStatusCode.Created, createdResponse.status, createdResponse.bodyAsText())
        val invitation = Json.decodeFromString<CreatedWorkspaceInvitation>(createdResponse.bodyAsText())
        assertTrue(invitation.token.length >= 40)
        assertEquals("VIEWER", invitation.invitation.memberRole)

        val accepted = client.post("/invitations/accept") {
            bearerAuth(bobToken)
            contentType(ContentType.Application.Json)
            setBody(Json.encodeToString(AcceptInvitationRequest(invitation.token)))
        }
        assertEquals(HttpStatusCode.OK, accepted.status, accepted.bodyAsText())
        val joined = Json.decodeFromString<Workspace>(accepted.bodyAsText())
        assertEquals(aliceWorkspace.id, joined.id)
        assertEquals("VIEWER", joined.memberRole)

        val members = Json.decodeFromString<List<WorkspaceMember>>(
            client.get("/workspaces/${aliceWorkspace.id}/members") { bearerAuth(bobToken) }.bodyAsText()
        )
        assertTrue(members.any { it.login == "bob" && it.role == "VIEWER" })

        val replay = client.post("/invitations/accept") {
            bearerAuth(bobToken)
            contentType(ContentType.Application.Json)
            setBody(Json.encodeToString(AcceptInvitationRequest(invitation.token)))
        }
        assertEquals(HttpStatusCode.BadRequest, replay.status)
        assertTrue(Json.decodeFromString<List<Workspace>>(
            client.get("/workspaces") { bearerAuth(bobToken) }.bodyAsText()
        ).any { it.id == aliceWorkspace.id })
    }

    @Test
    fun `manager can revoke an invitation before it is accepted`() = apiTest {
        assertEquals(HttpStatusCode.Created, client.register("owner_user").status)
        assertEquals(HttpStatusCode.Created, client.register("invitee").status)
        val ownerToken = client.login("owner_user").token().accessToken
        val inviteeToken = client.login("invitee").token().accessToken
        val workspace = Json.decodeFromString<List<Workspace>>(
            client.get("/workspaces") { bearerAuth(ownerToken) }.bodyAsText()
        ).single()
        val created = client.post("/workspaces/${workspace.id}/invitations") {
            bearerAuth(ownerToken); contentType(ContentType.Application.Json); setBody("{}")
        }
        assertEquals(HttpStatusCode.Created, created.status)
        val invitation = Json.decodeFromString<CreatedWorkspaceInvitation>(created.bodyAsText())

        val revoked = client.delete("/workspaces/${workspace.id}/invitations/${invitation.invitation.id}") { bearerAuth(ownerToken) }
        assertEquals(HttpStatusCode.NoContent, revoked.status)
        val accepted = client.post("/invitations/accept") {
            bearerAuth(inviteeToken); contentType(ContentType.Application.Json)
            setBody(Json.encodeToString(AcceptInvitationRequest(invitation.token)))
        }
        assertEquals(HttpStatusCode.BadRequest, accepted.status)
    }
}
