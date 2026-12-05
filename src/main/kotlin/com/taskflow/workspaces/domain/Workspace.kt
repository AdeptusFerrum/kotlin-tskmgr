package com.taskflow.workspaces.domain

import kotlinx.serialization.Serializable

@Serializable
data class Workspace(
    val id: Long,
    val name: String,
    val ownerId: Long,
    val memberRole: String,
)

@Serializable
data class Project(
    val id: Long,
    val workspaceId: Long,
    val name: String,
    val description: String,
    val archived: Boolean,
)

@Serializable
data class WorkspaceMember(
    val userId: Long,
    val login: String,
    val role: String,
)
