package com.taskflow.auth.api

import com.taskflow.auth.domain.ForbiddenException
import com.taskflow.auth.domain.UserRole
import com.taskflow.auth.security.AuthenticatedUser
import io.ktor.server.application.ApplicationCall
import io.ktor.server.auth.principal

fun ApplicationCall.authenticatedUser(): AuthenticatedUser =
    checkNotNull(principal<AuthenticatedUser>()) { "This route must be inside authenticate" }

fun ApplicationCall.requireAdmin() {
    if (authenticatedUser().role != UserRole.ADMIN) throw ForbiddenException()
}
