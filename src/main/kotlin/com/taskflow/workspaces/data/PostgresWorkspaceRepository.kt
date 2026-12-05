package com.taskflow.workspaces.data

import com.taskflow.common.domain.ValidationException
import com.taskflow.auth.domain.ForbiddenException
import com.taskflow.workspaces.domain.Project
import com.taskflow.workspaces.domain.Workspace
import com.taskflow.workspaces.domain.WorkspaceMember
import com.taskflow.workspaces.domain.WorkspaceInvitation
import java.time.Instant
import java.sql.Timestamp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.sql.Connection
import javax.sql.DataSource

class PostgresWorkspaceRepository(private val dataSource: DataSource) {
    suspend fun list(userId: Long): List<Workspace> = query { connection ->
        connection.prepareStatement(
            "SELECT w.id, w.name, w.owner_id, wm.member_role FROM workspaces w JOIN workspace_members wm ON wm.workspace_id=w.id WHERE wm.user_id=? ORDER BY w.id"
        ).use { ps ->
            ps.setLong(1, userId)
            ps.executeQuery().use { rs -> buildList { while (rs.next()) add(Workspace(rs.getLong(1), rs.getString(2), rs.getLong(3), rs.getString(4))) } }
        }
    }

    suspend fun create(userId: Long, name: String): Workspace = tx { c ->
        val normalized = name.trim()
        validateName(normalized, "workspace name")
        val id = c.prepareStatement("INSERT INTO workspaces(name, owner_id) VALUES (?, ?) RETURNING id").use { ps ->
            ps.setString(1, normalized); ps.setLong(2, userId)
            ps.executeQuery().use { rs -> rs.next(); rs.getLong(1) }
        }
        c.prepareStatement("INSERT INTO workspace_members(workspace_id,user_id,member_role) VALUES (?,?,'OWNER')").use { ps ->
            ps.setLong(1,id); ps.setLong(2,userId); ps.executeUpdate()
        }
        c.prepareStatement("INSERT INTO projects(workspace_id,name,description,created_by) VALUES (?, 'General', 'Default project', ?)").use { ps ->
            ps.setLong(1,id); ps.setLong(2,userId); ps.executeUpdate()
        }
        c.prepareStatement("INSERT INTO audit_logs(workspace_id,actor_id,entity_type,entity_id,action,changes) VALUES (?,?, 'WORKSPACE', ?, 'CREATED', jsonb_build_object('name', ?))").use { ps -> ps.setLong(1,id); ps.setLong(2,userId); ps.setLong(3,id); ps.setString(4,normalized); ps.executeUpdate() }
        Workspace(id, normalized, userId, "OWNER")
    }

    suspend fun projects(userId: Long, workspaceId: Long): List<Project> = query { c ->
        requireMembership(c, userId, workspaceId)
        c.prepareStatement("SELECT id,workspace_id,name,description,archived FROM projects WHERE workspace_id=? ORDER BY id").use { ps ->
            ps.setLong(1,workspaceId)
            ps.executeQuery().use { rs -> buildList { while (rs.next()) add(Project(rs.getLong(1),rs.getLong(2),rs.getString(3),rs.getString(4),rs.getBoolean(5))) } }
        }
    }

    suspend fun createProject(userId: Long, workspaceId: Long, name: String, description: String): Project = tx { c ->
        requireManager(c,userId,workspaceId)
        val n=name.trim(); val d=description.trim(); validateName(n,"project name")
        if (d.length > 1000) throw ValidationException("project description must be at most 1000 characters")
        c.prepareStatement("INSERT INTO projects(workspace_id,name,description,created_by) VALUES (?,?,?,?) RETURNING id").use { ps ->
            ps.setLong(1,workspaceId); ps.setString(2,n); ps.setString(3,d); ps.setLong(4,userId)
            ps.executeQuery().use { rs -> rs.next(); Project(rs.getLong(1),workspaceId,n,d,false) }
        }.also { project ->
            c.prepareStatement("INSERT INTO audit_logs(workspace_id,actor_id,entity_type,entity_id,action,changes) VALUES (?,?, 'PROJECT', ?, 'CREATED', jsonb_build_object('name', ?))").use { ps -> ps.setLong(1,workspaceId); ps.setLong(2,userId); ps.setLong(3,project.id); ps.setString(4,n); ps.executeUpdate() }
        }
    }

    suspend fun updateProject(userId: Long, workspaceId: Long, projectId: Long, name: String, description: String): Project = tx { c ->
        requireManager(c, userId, workspaceId)
        val normalizedName = name.trim()
        val normalizedDescription = description.trim()
        validateName(normalizedName, "project name")
        if (normalizedDescription.length > 1000) throw ValidationException("project description must be at most 1000 characters")
        val updated = c.prepareStatement(
            "UPDATE projects SET name=?,description=?,updated_at=NOW() WHERE id=? AND workspace_id=? RETURNING archived"
        ).use { ps ->
            ps.setString(1, normalizedName); ps.setString(2, normalizedDescription); ps.setLong(3, projectId); ps.setLong(4, workspaceId)
            ps.executeQuery().use { rs -> if (rs.next()) rs.getBoolean(1) else null }
        } ?: throw ValidationException("Project was not found")
        c.prepareStatement("INSERT INTO audit_logs(workspace_id,actor_id,entity_type,entity_id,action,changes) VALUES (?,?, 'PROJECT', ?, 'UPDATED', jsonb_build_object('name', ?, 'description', ?))").use { ps ->
            ps.setLong(1, workspaceId); ps.setLong(2, userId); ps.setLong(3, projectId); ps.setString(4, normalizedName); ps.setString(5, normalizedDescription); ps.executeUpdate()
        }
        Project(projectId, workspaceId, normalizedName, normalizedDescription, updated)
    }

    suspend fun archiveProject(userId: Long, workspaceId: Long, projectId: Long, archived: Boolean): Project = tx { c ->
        requireManager(c, userId, workspaceId)
        val current = c.prepareStatement("SELECT name,description,archived FROM projects WHERE id=? AND workspace_id=? FOR UPDATE").use { ps ->
            ps.setLong(1, projectId); ps.setLong(2, workspaceId)
            ps.executeQuery().use { rs -> if (rs.next()) Triple(rs.getString(1), rs.getString(2), rs.getBoolean(3)) else null }
        } ?: throw ValidationException("Project was not found")
        if (current.third != archived) {
            if (archived) {
                val activeCount = c.prepareStatement("SELECT COUNT(*) FROM projects WHERE workspace_id=? AND archived=FALSE").use { ps ->
                    ps.setLong(1, workspaceId); ps.executeQuery().use { rs -> rs.next(); rs.getLong(1) }
                }
                if (activeCount <= 1) throw ValidationException("A workspace must keep at least one active project")
            }
            c.prepareStatement("UPDATE projects SET archived=?,updated_at=NOW() WHERE id=? AND workspace_id=?").use { ps ->
                ps.setBoolean(1, archived); ps.setLong(2, projectId); ps.setLong(3, workspaceId); ps.executeUpdate()
            }
            c.prepareStatement("INSERT INTO audit_logs(workspace_id,actor_id,entity_type,entity_id,action,changes) VALUES (?,?, 'PROJECT', ?, ?, jsonb_build_object('archived', ?))").use { ps ->
                ps.setLong(1, workspaceId); ps.setLong(2, userId); ps.setLong(3, projectId); ps.setString(4, if (archived) "ARCHIVED" else "RESTORED"); ps.setBoolean(5, archived); ps.executeUpdate()
            }
        }
        Project(projectId, workspaceId, current.first, current.second, archived)
    }

    suspend fun members(userId: Long, workspaceId: Long): List<WorkspaceMember> = query { c ->
        requireMembership(c,userId,workspaceId)
        c.prepareStatement("SELECT u.id,u.login,wm.member_role FROM workspace_members wm JOIN users u ON u.id=wm.user_id WHERE wm.workspace_id=? ORDER BY wm.joined_at").use { ps ->
            ps.setLong(1,workspaceId)
            ps.executeQuery().use { rs -> buildList { while(rs.next()) add(WorkspaceMember(rs.getLong(1),rs.getString(2),rs.getString(3))) } }
        }
    }

    suspend fun addMember(actorId: Long, workspaceId: Long, login: String, memberRole: String): WorkspaceMember = tx { c ->
        requireManager(c,actorId,workspaceId)
        val role = memberRole.uppercase()
        if (role !in setOf("MANAGER","MEMBER","VIEWER")) throw ValidationException("memberRole must be MANAGER, MEMBER or VIEWER")
        val user = c.prepareStatement("SELECT id,login FROM users WHERE login=?").use { ps ->
            ps.setString(1,login.trim().lowercase()); ps.executeQuery().use { rs -> if(rs.next()) rs.getLong(1) to rs.getString(2) else null }
        } ?: throw ValidationException("User with this login does not exist")
        val ownerId = c.prepareStatement("SELECT owner_id FROM workspaces WHERE id=?").use { ps ->
            ps.setLong(1,workspaceId); ps.executeQuery().use { rs -> if(rs.next()) rs.getLong(1) else null }
        } ?: throw ValidationException("Workspace does not exist")
        if (user.first == ownerId) throw ValidationException("Workspace owner role cannot be changed")
        c.prepareStatement("INSERT INTO workspace_members(workspace_id,user_id,member_role) VALUES (?,?,?) ON CONFLICT(workspace_id,user_id) DO UPDATE SET member_role=EXCLUDED.member_role").use { ps ->
            ps.setLong(1,workspaceId); ps.setLong(2,user.first); ps.setString(3,role); ps.executeUpdate()
        }
        c.prepareStatement("INSERT INTO audit_logs(workspace_id,actor_id,entity_type,entity_id,action,changes) VALUES (?,?, 'MEMBERSHIP', ?, 'UPSERTED', jsonb_build_object('userId', ?, 'role', ?))").use { ps -> ps.setLong(1,workspaceId); ps.setLong(2,actorId); ps.setLong(3,user.first); ps.setLong(4,user.first); ps.setString(5,role); ps.executeUpdate() }
        WorkspaceMember(user.first,user.second,role)
    }

    suspend fun removeMember(actorId: Long, workspaceId: Long, memberId: Long) = tx { c ->
        requireManager(c,actorId,workspaceId)
        val ownerId = c.prepareStatement("SELECT owner_id FROM workspaces WHERE id=?").use { ps -> ps.setLong(1,workspaceId); ps.executeQuery().use { rs -> if(rs.next()) rs.getLong(1) else null } }
            ?: throw ValidationException("Workspace does not exist")
        if (memberId == ownerId) throw ValidationException("Workspace owner cannot be removed")
        // Preserve task history, but clear assignments so a removed member cannot remain the
        // active assignee. Workspace membership, not task authorship, controls shared visibility.
        c.prepareStatement("UPDATE tasks SET assignee_id=NULL, updated_at=NOW() WHERE assignee_id=? AND project_id IN (SELECT id FROM projects WHERE workspace_id=?) RETURNING id").use { ps ->
            ps.setLong(1,memberId); ps.setLong(2,workspaceId)
            ps.executeQuery().use { rs ->
                while (rs.next()) {
                    c.prepareStatement("""INSERT INTO audit_logs(workspace_id,actor_id,entity_type,entity_id,action,changes)
                        VALUES (?,?, 'TASK', ?, 'UNASSIGNED_AFTER_MEMBER_REMOVAL', jsonb_build_object('previousAssigneeId', ?))""".trimIndent()).use { audit ->
                        audit.setLong(1,workspaceId); audit.setLong(2,actorId); audit.setLong(3,rs.getLong(1)); audit.setLong(4,memberId); audit.executeUpdate()
                    }
                }
            }
        }
        // Notifications can contain task titles and links; remove them when access is revoked.
        c.prepareStatement("DELETE FROM notifications WHERE workspace_id=? AND user_id=?").use { ps ->
            ps.setLong(1, workspaceId); ps.setLong(2, memberId); ps.executeUpdate()
        }
        c.prepareStatement("DELETE FROM workspace_members WHERE workspace_id=? AND user_id=?").use { ps ->
            ps.setLong(1,workspaceId); ps.setLong(2,memberId)
            if (ps.executeUpdate()==0) throw ValidationException("Workspace member was not found")
        }
        c.prepareStatement("INSERT INTO audit_logs(workspace_id,actor_id,entity_type,entity_id,action,changes) VALUES (?,?, 'MEMBERSHIP', ?, 'REMOVED', jsonb_build_object('userId', ?))").use { ps -> ps.setLong(1,workspaceId); ps.setLong(2,actorId); ps.setLong(3,memberId); ps.setLong(4,memberId); ps.executeUpdate() }
    }


    suspend fun createInvitation(
        actorId: Long,
        workspaceId: Long,
        memberRole: String,
        tokenHash: String,
        expiresAt: Instant,
    ): WorkspaceInvitation = tx { c ->
        requireManager(c, actorId, workspaceId)
        val created = c.prepareStatement(
            """INSERT INTO workspace_invitations(workspace_id,token_hash,member_role,created_by,expires_at)
               VALUES (?,?,?,?,?) RETURNING id,created_at,expires_at""".trimIndent()
        ).use { ps ->
            ps.setLong(1, workspaceId); ps.setString(2, tokenHash); ps.setString(3, memberRole)
            ps.setLong(4, actorId); ps.setTimestamp(5, Timestamp.from(expiresAt))
            ps.executeQuery().use { rs ->
                rs.next()
                WorkspaceInvitation(rs.getLong(1), workspaceId, memberRole,
                    rs.getTimestamp(2).toInstant().toString(), rs.getTimestamp(3).toInstant().toString())
            }
        }
        c.prepareStatement(
            """INSERT INTO audit_logs(workspace_id,actor_id,entity_type,entity_id,action,changes)
               VALUES (?,?, 'INVITATION', ?, 'CREATED', jsonb_build_object('role', ?))"""
        ).use { ps -> ps.setLong(1, workspaceId); ps.setLong(2, actorId); ps.setLong(3, created.id); ps.setString(4, memberRole); ps.executeUpdate() }
        created
    }

    suspend fun acceptInvitation(userId: Long, tokenHash: String): Workspace = tx { c ->
        val invite = c.prepareStatement(
            """SELECT i.id,i.workspace_id,i.member_role,i.expires_at,i.accepted_at,i.revoked_at,
                      w.name,w.owner_id
               FROM workspace_invitations i JOIN workspaces w ON w.id=i.workspace_id
               WHERE i.token_hash=? FOR UPDATE OF i""".trimIndent()
        ).use { ps ->
            ps.setString(1, tokenHash)
            ps.executeQuery().use { rs ->
                if (!rs.next()) null else InvitationRow(
                    id=rs.getLong(1), workspaceId=rs.getLong(2), memberRole=rs.getString(3),
                    expiresAt=rs.getTimestamp(4).toInstant(), acceptedAt=rs.getTimestamp(5)?.toInstant(),
                    revokedAt=rs.getTimestamp(6)?.toInstant(), name=rs.getString(7), ownerId=rs.getLong(8),
                )
            }
        } ?: throw ValidationException("Invitation link is invalid or expired")
        if (invite.acceptedAt != null || invite.revokedAt != null || !invite.expiresAt.isAfter(Instant.now())) {
            throw ValidationException("Invitation link is invalid, expired or already used")
        }
        val alreadyMember = c.prepareStatement(
            "SELECT 1 FROM workspace_members WHERE workspace_id=? AND user_id=?"
        ).use { ps ->
            ps.setLong(1, invite.workspaceId); ps.setLong(2, userId)
            ps.executeQuery().use { it.next() }
        }
        if (alreadyMember) throw ValidationException("You are already a member of this workspace")

        val membershipCreated = c.prepareStatement(
            "INSERT INTO workspace_members(workspace_id,user_id,member_role) VALUES (?,?,?) ON CONFLICT(workspace_id,user_id) DO NOTHING"
        ).use { ps -> ps.setLong(1, invite.workspaceId); ps.setLong(2, userId); ps.setString(3, invite.memberRole); ps.executeUpdate() }
        if (membershipCreated != 1) throw ValidationException("You are already a member of this workspace")
        c.prepareStatement(
            "UPDATE workspace_invitations SET accepted_at=NOW(),accepted_by=? WHERE id=? AND accepted_at IS NULL AND revoked_at IS NULL"
        ).use { ps -> ps.setLong(1, userId); ps.setLong(2, invite.id); if (ps.executeUpdate() != 1) throw ValidationException("Invitation link is invalid, expired or already used") }
        c.prepareStatement(
            """INSERT INTO audit_logs(workspace_id,actor_id,entity_type,entity_id,action,changes)
               VALUES (?,?, 'MEMBERSHIP', ?, 'JOINED_BY_INVITATION', jsonb_build_object('role', ?))"""
        ).use { ps -> ps.setLong(1, invite.workspaceId); ps.setLong(2, userId); ps.setLong(3, userId); ps.setString(4, invite.memberRole); ps.executeUpdate() }
        Workspace(invite.workspaceId, invite.name, invite.ownerId, invite.memberRole)
    }

    suspend fun activeInvitations(actorId: Long, workspaceId: Long): List<WorkspaceInvitation> = query { c ->
        requireManager(c, actorId, workspaceId)
        c.prepareStatement(
            """SELECT id,workspace_id,member_role,created_at,expires_at FROM workspace_invitations
               WHERE workspace_id=? AND accepted_at IS NULL AND revoked_at IS NULL AND expires_at>NOW()
               ORDER BY created_at DESC""".trimIndent()
        ).use { ps ->
            ps.setLong(1, workspaceId)
            ps.executeQuery().use { rs -> buildList {
                while (rs.next()) add(WorkspaceInvitation(rs.getLong(1), rs.getLong(2), rs.getString(3),
                    rs.getTimestamp(4).toInstant().toString(), rs.getTimestamp(5).toInstant().toString()))
            } }
        }
    }

    suspend fun revokeInvitation(actorId: Long, workspaceId: Long, invitationId: Long): Boolean = tx { c ->
        requireManager(c, actorId, workspaceId)
        val revoked = c.prepareStatement(
            "UPDATE workspace_invitations SET revoked_at=NOW() WHERE id=? AND workspace_id=? AND accepted_at IS NULL AND revoked_at IS NULL AND expires_at>NOW()"
        ).use { ps -> ps.setLong(1, invitationId); ps.setLong(2, workspaceId); ps.executeUpdate() > 0 }
        if (revoked) {
            c.prepareStatement(
                """INSERT INTO audit_logs(workspace_id,actor_id,entity_type,entity_id,action)
                   VALUES (?,?, 'INVITATION', ?, 'REVOKED')"""
            ).use { ps -> ps.setLong(1, workspaceId); ps.setLong(2, actorId); ps.setLong(3, invitationId); ps.executeUpdate() }
        }
        revoked
    }

    private data class InvitationRow(
        val id: Long, val workspaceId: Long, val memberRole: String, val expiresAt: Instant,
        val acceptedAt: Instant?, val revokedAt: Instant?, val name: String, val ownerId: Long,
    )

    suspend fun memberRole(userId: Long, workspaceId: Long): String? = query { c ->
        c.prepareStatement("SELECT member_role FROM workspace_members WHERE workspace_id=? AND user_id=?").use { ps ->
            ps.setLong(1,workspaceId); ps.setLong(2,userId); ps.executeQuery().use { rs -> if(rs.next()) rs.getString(1) else null }
        }
    }

    suspend fun canAccessProject(userId: Long, projectId: Long): Boolean = query { c ->
        c.prepareStatement("SELECT 1 FROM projects p JOIN workspace_members wm ON wm.workspace_id=p.workspace_id WHERE p.id=? AND wm.user_id=? AND p.archived=false").use { ps ->
            ps.setLong(1,projectId); ps.setLong(2,userId); ps.executeQuery().use { it.next() }
        }
    }

    suspend fun defaultProjectId(userId: Long): Long? = query { c ->
        c.prepareStatement("SELECT p.id FROM projects p JOIN workspace_members wm ON wm.workspace_id=p.workspace_id WHERE wm.user_id=? AND p.archived=false ORDER BY p.id LIMIT 1").use { ps ->
            ps.setLong(1,userId); ps.executeQuery().use { rs -> if(rs.next()) rs.getLong(1) else null }
        }
    }

    private fun requireMembership(c: Connection,userId:Long,workspaceId:Long) {
        c.prepareStatement("SELECT 1 FROM workspace_members WHERE workspace_id=? AND user_id=?").use { ps ->
            ps.setLong(1,workspaceId); ps.setLong(2,userId); ps.executeQuery().use { if(!it.next()) throw ValidationException("Workspace was not found or access is denied") }
        }
    }
    private fun requireManager(c: Connection,userId:Long,workspaceId:Long) {
        c.prepareStatement("SELECT member_role FROM workspace_members WHERE workspace_id=? AND user_id=?").use { ps ->
            ps.setLong(1,workspaceId); ps.setLong(2,userId); ps.executeQuery().use { rs ->
                val role=if(rs.next()) rs.getString(1) else null
                if(role !in setOf("OWNER","MANAGER")) throw ForbiddenException()
            }
        }
    }
    private fun validateName(name:String,field:String) { if(name.isBlank() || name.length>120) throw ValidationException("$field must contain 1 to 120 characters") }
    private suspend fun <T> query(block:(Connection)->T):T = withContext(Dispatchers.IO) { dataSource.connection.use(block) }
    private suspend fun <T> tx(block:(Connection)->T):T = withContext(Dispatchers.IO) {
        dataSource.connection.use { c -> val auto=c.autoCommit; c.autoCommit=false; try { block(c).also { c.commit() } } catch(t:Throwable){c.rollback();throw t} finally {c.autoCommit=auto} }
    }
}
