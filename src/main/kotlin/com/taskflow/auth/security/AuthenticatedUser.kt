package com.taskflow.auth.security

import com.taskflow.auth.domain.UserRole
import java.time.Instant

/** Built from the database for each authenticated request, not from client-supplied role claims. */
data class AuthenticatedUser(val id: Long, val login: String, val role: UserRole, val expiresAt: Instant)
