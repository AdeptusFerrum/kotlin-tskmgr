package com.taskflow.tasks.api

import com.taskflow.auth.api.authenticatedUser
import com.taskflow.common.domain.ValidationException
import com.taskflow.tasks.domain.Task
import com.taskflow.tasks.service.TaskService
import io.ktor.server.auth.authenticate
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get

fun Route.taskInsightsRoutes(service: TaskService, auth: String) {
    authenticate(auth) {
        get("/analytics/me") {
            val workspaceId = optionalPositiveId(call.request.queryParameters["workspaceId"], "workspaceId")
            call.respond(service.analytics(call.authenticatedUser().id, workspaceId))
        }
        get("/calendar") {
            val from = call.request.queryParameters["from"] ?: throw ValidationException("from is required (YYYY-MM-DD)")
            val to = call.request.queryParameters["to"] ?: throw ValidationException("to is required (YYYY-MM-DD)")
            val workspaceId = optionalPositiveId(call.request.queryParameters["workspaceId"], "workspaceId")
            call.respond(service.calendar(call.authenticatedUser().id, workspaceId, from, to).map(Task::toResponse))
        }
        get("/audit") {
            val workspaceId = optionalPositiveId(call.request.queryParameters["workspaceId"], "workspaceId")
            val limit = call.request.queryParameters["limit"]?.toIntOrNull()
                ?: if (call.request.queryParameters["limit"] == null) 50 else throw ValidationException("limit must be an integer")
            call.respond(service.audit(call.authenticatedUser().id, workspaceId, limit))
        }
        get("/search/tasks") {
            val workspaceId = optionalPositiveId(call.request.queryParameters["workspaceId"], "workspaceId")
                ?: throw ValidationException("workspaceId is required")
            val projectId = optionalPositiveId(call.request.queryParameters["projectId"], "projectId")
            val query = call.request.queryParameters["q"]?.trim()?.takeIf { it.length >= 2 }
                ?: throw ValidationException("q must contain at least 2 characters")
            call.respond(service.search(call.authenticatedUser().id, workspaceId, projectId, query).map(Task::toResponse))
        }
    }
}

private fun optionalPositiveId(raw: String?, name: String): Long? = raw?.let {
    it.toLongOrNull()?.takeIf { value -> value > 0 }
        ?: throw ValidationException("$name must be a positive integer")
}
