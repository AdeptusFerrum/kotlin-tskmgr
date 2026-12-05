package com.taskflow.infrastructure.database

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import org.flywaydb.core.Flyway
import javax.sql.DataSource

class DatabaseConnection private constructor(
    val dataSource: HikariDataSource,
) : AutoCloseable {
    fun isHealthy(): Boolean = try {
        dataSource.connection.use { it.isValid(2) }
    } catch (_: Exception) {
        false
    }

    override fun close() = dataSource.close()

    companion object {
        fun open(settings: DatabaseSettings): DatabaseConnection {
            val dataSource = HikariDataSource(HikariConfig().apply {
                jdbcUrl = settings.url
                username = settings.user
                password = settings.password
                driverClassName = "org.postgresql.Driver"
                maximumPoolSize = settings.poolSize
                minimumIdle = 1
                connectionTimeout = 5_000
                validationTimeout = 2_000
                addDataSourceProperty("connectTimeout", "5")
                addDataSourceProperty("socketTimeout", "30")
                poolName = "TaskFlow-Hikari"
            })
            try {
                // Database structure is versioned. Flyway runs before any repository is created.
                Flyway.configure()
                    .dataSource(dataSource)
                    .locations("classpath:db/migration")
                    // The original coursework version created users/tasks before Flyway existed.
                    // Baseline those non-empty schemas at version 0 so V1/V2 can adopt the data.
                    .baselineOnMigrate(true)
                    .baselineVersion("0")
                    .validateMigrationNaming(true)
                    .load()
                    .migrate()
                return DatabaseConnection(dataSource)
            } catch (cause: Exception) {
                dataSource.close()
                throw IllegalStateException("Database initialization failed. Check PostgreSQL and Flyway migrations.", cause)
            }
        }
    }
}
