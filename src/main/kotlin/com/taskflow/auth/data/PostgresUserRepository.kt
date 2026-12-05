package com.taskflow.auth.data

import com.taskflow.auth.domain.User
import com.taskflow.auth.domain.UserRepository
import com.taskflow.auth.domain.UserRole
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.sql.Connection
import javax.sql.DataSource

class PostgresUserRepository(private val dataSource: DataSource) : UserRepository {
    override suspend fun findById(id: Long): User? = query {
        prepareStatement("SELECT id, login, password_hash, role FROM users WHERE id = ?").use { ps ->
            ps.setLong(1, id)
            ps.executeQuery().use { rs -> if (rs.next()) rs.toUser() else null }
        }
    }

    override suspend fun findByLogin(login: String): User? = query {
        prepareStatement("SELECT id, login, password_hash, role FROM users WHERE login = ?").use { ps ->
            ps.setString(1, login)
            ps.executeQuery().use { rs -> if (rs.next()) rs.toUser() else null }
        }
    }

    override suspend fun create(login: String, passwordHash: String, role: UserRole): User? = transaction { connection ->
        val user = connection.prepareStatement(
            "INSERT INTO users(login, password_hash, role) VALUES (?, ?, ?) ON CONFLICT(login) DO NOTHING RETURNING id, login, password_hash, role"
        ).use { ps ->
            ps.setString(1, login)
            ps.setString(2, passwordHash)
            ps.setString(3, role.name)
            ps.executeQuery().use { rs -> if (rs.next()) rs.toUser() else null }
        } ?: return@transaction null

        val workspaceId = connection.prepareStatement(
            "INSERT INTO workspaces(name, owner_id) VALUES (?, ?) RETURNING id"
        ).use { ps ->
            ps.setString(1, "${user.login}'s workspace")
            ps.setLong(2, user.id)
            ps.executeQuery().use { rs -> rs.next(); rs.getLong(1) }
        }
        connection.prepareStatement(
            "INSERT INTO workspace_members(workspace_id, user_id, member_role) VALUES (?, ?, 'OWNER')"
        ).use { ps -> ps.setLong(1, workspaceId); ps.setLong(2, user.id); ps.executeUpdate() }
        val projectId = connection.prepareStatement(
            "INSERT INTO projects(workspace_id, name, description, created_by) VALUES (?, 'Personal', 'Personal task board', ?) RETURNING id"
        ).use { ps ->
            ps.setLong(1, workspaceId); ps.setLong(2, user.id)
            ps.executeQuery().use { rs -> rs.next(); rs.getLong(1) }
        }
        // If a legacy installation had tasks but no accounts, safely adopt those orphaned rows
        // into the first newly-created personal project instead of silently losing them.
        connection.prepareStatement("UPDATE tasks SET project_id = ?, created_by = ? WHERE project_id IS NULL").use { ps ->
            ps.setLong(1, projectId); ps.setLong(2, user.id); ps.executeUpdate()
        }
        user
    }

    private suspend fun <T> query(block: Connection.() -> T): T = withContext(Dispatchers.IO) {
        dataSource.connection.use { it.block() }
    }

    private suspend fun <T> transaction(block: (Connection) -> T): T = withContext(Dispatchers.IO) {
        dataSource.connection.use { connection ->
            val previous = connection.autoCommit
            connection.autoCommit = false
            try { block(connection).also { connection.commit() } }
            catch (cause: Throwable) { connection.rollback(); throw cause }
            finally { connection.autoCommit = previous }
        }
    }

    private fun java.sql.ResultSet.toUser() = User(
        id = getLong("id"), login = getString("login"),
        passwordHash = getString("password_hash"), role = UserRole.valueOf(getString("role")),
    )
}
