package com.taskflow.workspaces.service

import com.taskflow.common.domain.ValidationException
import com.taskflow.workspaces.data.PostgresWorkspaceRepository
import com.taskflow.workspaces.domain.CreatedWorkspaceInvitation
import com.taskflow.workspaces.domain.Workspace
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.Base64

class WorkspaceInvitationService(private val repository: PostgresWorkspaceRepository) {
    private val random = SecureRandom()

    suspend fun create(actorId: Long, workspaceId: Long, role: String): CreatedWorkspaceInvitation {
        val normalizedRole = role.trim().uppercase()
        if (normalizedRole !in ALLOWED_ROLES) {
            throw ValidationException("memberRole must be MANAGER, MEMBER or VIEWER")
        }
        val rawToken = ByteArray(TOKEN_BYTES).also(random::nextBytes)
            .let { Base64.getUrlEncoder().withoutPadding().encodeToString(it) }
        val expiresAt = Instant.now().plus(INVITATION_LIFETIME_DAYS, ChronoUnit.DAYS)
        val invitation = repository.createInvitation(
            actorId = actorId,
            workspaceId = workspaceId,
            memberRole = normalizedRole,
            tokenHash = sha256(rawToken),
            expiresAt = expiresAt,
        )
        return CreatedWorkspaceInvitation(invitation, rawToken)
    }

    suspend fun accept(userId: Long, rawToken: String): Workspace {
        if (rawToken.length !in 40..100 || !TOKEN_PATTERN.matches(rawToken)) {
            throw ValidationException("Invitation link is invalid or expired")
        }
        return repository.acceptInvitation(userId, sha256(rawToken))
    }

    suspend fun list(actorId: Long, workspaceId: Long) = repository.activeInvitations(actorId, workspaceId)

    suspend fun revoke(actorId: Long, workspaceId: Long, invitationId: Long) =
        repository.revokeInvitation(actorId, workspaceId, invitationId)

    private fun sha256(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

    private companion object {
        const val TOKEN_BYTES = 32
        const val INVITATION_LIFETIME_DAYS = 7L
        val TOKEN_PATTERN = Regex("[A-Za-z0-9_-]+")
        val ALLOWED_ROLES = setOf("MANAGER", "MEMBER", "VIEWER")
    }
}
