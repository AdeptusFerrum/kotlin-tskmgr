package com.taskflow.workspaces.api

import kotlinx.serialization.Serializable

@Serializable data class CreateWorkspaceRequest(val name: String)
@Serializable data class CreateProjectRequest(val name: String, val description: String = "")
@Serializable data class AddWorkspaceMemberRequest(val login: String, val memberRole: String = "MEMBER")

@kotlinx.serialization.Serializable data class UpdateProjectRequest(val name: String, val description: String = "")
@kotlinx.serialization.Serializable data class ArchiveProjectRequest(val archived: Boolean)

@kotlinx.serialization.Serializable data class CreateInvitationRequest(val memberRole: String = "MEMBER")
@kotlinx.serialization.Serializable data class AcceptInvitationRequest(val token: String)
