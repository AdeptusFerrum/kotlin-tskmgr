package com.taskflow.auth.api

import com.taskflow.auth.security.JwtTokenService
import com.taskflow.auth.security.RefreshTokenService
import com.taskflow.auth.security.RefreshTokenSettings
import com.taskflow.auth.service.AuthService
import com.taskflow.auth.domain.UserRepository
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.auth.authenticate
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import java.time.Duration
import java.time.Instant

private const val REFRESH_COOKIE = "taskflow_refresh"

fun Route.authRoutes(
    service: AuthService,
    tokens: JwtTokenService,
    refreshTokens: RefreshTokenService,
    refreshSettings: RefreshTokenSettings,
    users: UserRepository,
    authenticationProvider: String,
) {
    route("/auth") {
        post("/register") {
            val request = call.receive<RegisterRequest>()
            val user = service.register(request.login, request.password)
            call.response.headers.append(HttpHeaders.CacheControl, "no-store")
            call.respond(HttpStatusCode.Created, UserResponse(user.id, user.login, user.role.name))
        }
        post("/login") {
            val request = call.receive<LoginRequest>()
            val user = service.login(request.login, request.password)
            val refresh = refreshTokens.issue(user.id)
            call.setRefreshCookie(refresh.raw, refresh.expiresAt, refreshSettings.cookieSecure)
            call.response.headers.append(HttpHeaders.CacheControl, "no-store")
            call.respond(TokenResponse(tokens.issue(user.id), tokens.expiresInSeconds))
        }
        post("/refresh") {
            val rotated = refreshTokens.rotate(call.request.cookies[REFRESH_COOKIE])
                ?: run { call.clearRefreshCookie(refreshSettings.cookieSecure); call.respond(HttpStatusCode.Unauthorized, mapOf("code" to "REFRESH_EXPIRED", "message" to "Session expired. Sign in again.")); return@post }
            val user = users.findById(rotated.userId)
            if (user == null) {
                refreshTokens.revoke(rotated.issued.raw)
                call.clearRefreshCookie(refreshSettings.cookieSecure)
                call.respond(HttpStatusCode.Unauthorized, mapOf("code" to "USER_NOT_FOUND", "message" to "Account no longer exists"))
                return@post
            }
            call.setRefreshCookie(rotated.issued.raw, rotated.issued.expiresAt, refreshSettings.cookieSecure)
            call.response.headers.append(HttpHeaders.CacheControl, "no-store")
            call.respond(TokenResponse(tokens.issue(user.id), tokens.expiresInSeconds))
        }
        post("/logout") {
            refreshTokens.revoke(call.request.cookies[REFRESH_COOKIE])
            call.clearRefreshCookie(refreshSettings.cookieSecure)
            call.response.headers.append(HttpHeaders.CacheControl, "no-store")
            call.respond(HttpStatusCode.NoContent)
        }
        authenticate(authenticationProvider) {
            get("/me") {
                val user = call.authenticatedUser()
                call.response.headers.append(HttpHeaders.CacheControl, "no-store")
                call.respond(UserResponse(user.id, user.login, user.role.name))
            }
        }
    }
}

private fun ApplicationCall.setRefreshCookie(raw: String, expiresAt: Instant, secure: Boolean) {
    val maxAge = Duration.between(Instant.now(), expiresAt).seconds.coerceAtLeast(0)
    val securePart = if (secure) "; Secure" else ""
    response.headers.append(HttpHeaders.SetCookie, "$REFRESH_COOKIE=$raw; Path=/auth; Max-Age=$maxAge; HttpOnly; SameSite=Lax$securePart")
}

private fun ApplicationCall.clearRefreshCookie(secure: Boolean) {
    val securePart = if (secure) "; Secure" else ""
    response.headers.append(HttpHeaders.SetCookie, "$REFRESH_COOKIE=; Path=/auth; Max-Age=0; HttpOnly; SameSite=Lax$securePart")
}
