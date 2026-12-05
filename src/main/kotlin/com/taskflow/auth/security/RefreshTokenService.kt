package com.taskflow.auth.security

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import java.sql.Timestamp
import java.util.Base64
import java.util.UUID
import javax.sql.DataSource

class RefreshTokenService(
    private val dataSource: DataSource,
    private val lifetimeDays: Long,
) {
    private val random = SecureRandom()
    init { require(lifetimeDays in 1..90) { "REFRESH_TOKEN_DAYS must be between 1 and 90" } }

    data class Issued(val raw: String, val expiresAt: Instant)
    data class Rotated(val userId: Long, val issued: Issued)

    suspend fun issue(userId: Long): Issued = withContext(Dispatchers.IO) {
        val raw = newRawToken()
        val expires = Instant.now().plusSeconds(lifetimeDays * 86_400)
        dataSource.connection.use { c ->
            c.prepareStatement("DELETE FROM refresh_tokens WHERE expires_at < NOW() - INTERVAL '30 days' OR revoked_at < NOW() - INTERVAL '30 days'").use { it.executeUpdate() }
            c.prepareStatement("INSERT INTO refresh_tokens(token_hash,family_id,user_id,expires_at) VALUES (?,?,?,?)").use { ps ->
                ps.setString(1, hash(raw)); ps.setObject(2, UUID.randomUUID()); ps.setLong(3,userId); ps.setTimestamp(4, Timestamp.from(expires))
                ps.executeUpdate()
            }
        }
        Issued(raw,expires)
    }

    /** Rotates exactly once. Reuse of an already-revoked token revokes its entire token family. */
    suspend fun rotate(raw: String?): Rotated? {
        if (raw.isNullOrBlank() || raw.length > 200) return null
        return withContext(Dispatchers.IO) {
            dataSource.connection.use { c ->
                val oldAutoCommit=c.autoCommit; c.autoCommit=false
                try {
                    val old = c.prepareStatement("SELECT user_id,family_id,expires_at,revoked_at FROM refresh_tokens WHERE token_hash=? FOR UPDATE").use { ps ->
                        ps.setString(1,hash(raw)); ps.executeQuery().use { rs ->
                            if(rs.next()) TokenRow(rs.getLong(1),rs.getObject(2,UUID::class.java),rs.getTimestamp(3).toInstant(),rs.getTimestamp(4)?.toInstant()) else null
                        }
                    }
                    if (old == null) { c.commit(); return@withContext null }
                    if (old.revokedAt != null || !old.expiresAt.isAfter(Instant.now())) {
                        // A replay indicates possible token theft. Invalidate all devices/sessions in this family.
                        c.prepareStatement("UPDATE refresh_tokens SET revoked_at=COALESCE(revoked_at,NOW()) WHERE family_id=?").use { ps -> ps.setObject(1,old.familyId); ps.executeUpdate() }
                        c.commit(); return@withContext null
                    }
                    val nextRaw=newRawToken(); val nextHash=hash(nextRaw); val nextExpires=Instant.now().plusSeconds(lifetimeDays*86_400)
                    c.prepareStatement("UPDATE refresh_tokens SET revoked_at=NOW(), replaced_by_hash=? WHERE token_hash=? AND revoked_at IS NULL").use { ps ->
                        ps.setString(1,nextHash); ps.setString(2,hash(raw))
                        if(ps.executeUpdate()!=1) { c.rollback(); return@withContext null }
                    }
                    c.prepareStatement("INSERT INTO refresh_tokens(token_hash,family_id,user_id,expires_at) VALUES (?,?,?,?)").use { ps ->
                        ps.setString(1,nextHash); ps.setObject(2,old.familyId); ps.setLong(3,old.userId); ps.setTimestamp(4,Timestamp.from(nextExpires)); ps.executeUpdate()
                    }
                    c.commit()
                    Rotated(old.userId,Issued(nextRaw,nextExpires))
                } catch(t:Throwable) { c.rollback(); throw t }
                finally { c.autoCommit=oldAutoCommit }
            }
        }
    }

    suspend fun revoke(raw: String?) {
        if (raw.isNullOrBlank() || raw.length > 200) return
        withContext(Dispatchers.IO) {
            dataSource.connection.use { c ->
                c.prepareStatement("UPDATE refresh_tokens SET revoked_at=COALESCE(revoked_at,NOW()) WHERE token_hash=?").use { ps ->
                    ps.setString(1,hash(raw)); ps.executeUpdate()
                }
            }
        }
    }

    private fun newRawToken(): String = ByteArray(48).also(random::nextBytes).let { Base64.getUrlEncoder().withoutPadding().encodeToString(it) }
    private fun hash(raw:String):String = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    private data class TokenRow(val userId:Long,val familyId:UUID,val expiresAt:Instant,val revokedAt:Instant?)
}
