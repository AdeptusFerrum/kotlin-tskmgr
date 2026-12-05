package com.taskflow.workspaces.api

import com.taskflow.auth.api.authenticatedUser
import com.taskflow.common.domain.ValidationException
import com.taskflow.workspaces.data.PostgresWorkspaceRepository
import com.taskflow.workspaces.service.WorkspaceInvitationService
import com.taskflow.search.ElasticsearchTaskSearch
import io.ktor.http.HttpStatusCode
import io.ktor.server.auth.authenticate
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.patch
import io.ktor.server.routing.route

fun Route.workspaceRoutes(repository: PostgresWorkspaceRepository, invitations: WorkspaceInvitationService, search: ElasticsearchTaskSearch, auth: String) {
    authenticate(auth) {
        route("/invitations") {
            post("/accept") {
                val request = call.receive<AcceptInvitationRequest>()
                call.respond(invitations.accept(call.authenticatedUser().id, request.token))
            }
        }
        route("/workspaces") {
            get { call.respond(repository.list(call.authenticatedUser().id)) }
            post {
                val request=call.receive<CreateWorkspaceRequest>()
                call.respond(HttpStatusCode.Created,repository.create(call.authenticatedUser().id,request.name))
            }
            get("/{workspaceId}/projects") {
                val id=positiveId(call.parameters["workspaceId"])
                call.respond(repository.projects(call.authenticatedUser().id,id))
            }
            post("/{workspaceId}/projects") {
                val id=positiveId(call.parameters["workspaceId"]);val request=call.receive<CreateProjectRequest>()
                call.respond(HttpStatusCode.Created,repository.createProject(call.authenticatedUser().id,id,request.name,request.description))
            }
            patch("/{workspaceId}/projects/{projectId}") {
                val workspaceId=positiveId(call.parameters["workspaceId"]);val projectId=positiveId(call.parameters["projectId"])
                val request=call.receive<UpdateProjectRequest>()
                call.respond(repository.updateProject(call.authenticatedUser().id,workspaceId,projectId,request.name,request.description))
            }
            patch("/{workspaceId}/projects/{projectId}/archive") {
                val workspaceId=positiveId(call.parameters["workspaceId"]);val projectId=positiveId(call.parameters["projectId"])
                val request=call.receive<ArchiveProjectRequest>()
                val project = repository.archiveProject(call.authenticatedUser().id,workspaceId,projectId,request.archived)
                search.markReindexRequired()
                call.respond(project)
            }
            get("/{workspaceId}/members") {
                call.respond(repository.members(call.authenticatedUser().id,positiveId(call.parameters["workspaceId"])))
            }
            get("/{workspaceId}/invitations") {
                call.respond(invitations.list(call.authenticatedUser().id, positiveId(call.parameters["workspaceId"])))
            }
            post("/{workspaceId}/invitations") {
                val request = call.receive<CreateInvitationRequest>()
                call.respond(HttpStatusCode.Created, invitations.create(call.authenticatedUser().id, positiveId(call.parameters["workspaceId"]), request.memberRole))
            }
            delete("/{workspaceId}/invitations/{invitationId}") {
                val removed = invitations.revoke(call.authenticatedUser().id, positiveId(call.parameters["workspaceId"]), positiveId(call.parameters["invitationId"]))
                if (!removed) throw ValidationException("Invitation was not found or is no longer active")
                call.respond(HttpStatusCode.NoContent)
            }
            post("/{workspaceId}/members") {
                val request=call.receive<AddWorkspaceMemberRequest>()
                call.respond(HttpStatusCode.Created,repository.addMember(call.authenticatedUser().id,positiveId(call.parameters["workspaceId"]),request.login,request.memberRole))
            }
            delete("/{workspaceId}/members/{memberId}") {
                repository.removeMember(call.authenticatedUser().id,positiveId(call.parameters["workspaceId"]),positiveId(call.parameters["memberId"]))
                call.respond(HttpStatusCode.NoContent)
            }
        }
    }
}

private fun positiveId(raw:String?):Long=raw?.toLongOrNull()?.takeIf{it>0}?:throw ValidationException("id must be a positive integer")
