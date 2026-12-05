package com.taskflow.workspaces.domain

import kotlinx.serialization.Serializable

@Serializable
data class WorkspaceInvitation(
    val id: Long,
    val workspaceId: Long,
    val memberRole: String,
    val createdAt: String,
    val expiresAt: String,
)

@Serializable
data class CreatedWorkspaceInvitation(
    val invitation: WorkspaceInvitation,
    /** Raw token is returned once and is never persisted. */
    val token: String,
)
