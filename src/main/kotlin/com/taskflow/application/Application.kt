package com.taskflow.application

import com.taskflow.auth.api.authRoutes
import com.taskflow.auth.data.PostgresUserRepository
import com.taskflow.auth.security.AdminBootstrapSettings
import com.taskflow.auth.security.BCryptPasswordHasher
import com.taskflow.auth.security.JwtSettings
import com.taskflow.auth.security.JwtTokenService
import com.taskflow.auth.security.RefreshTokenService
import com.taskflow.auth.security.RefreshTokenSettings
import com.taskflow.auth.service.AuthService
import com.taskflow.infrastructure.database.DatabaseConnection
import com.taskflow.infrastructure.database.DatabaseSettings
import com.taskflow.notifications.api.notificationRoutes
import com.taskflow.notifications.service.NotificationRepository
import com.taskflow.notifications.service.TaskNotificationHub
import com.taskflow.notifications.jobs.DueDateReminderJob
import com.taskflow.notifications.service.WebSocketTicketStore
import com.taskflow.search.ElasticsearchTaskSearch
import com.taskflow.search.SearchSettings
import com.taskflow.tasks.api.taskInsightsRoutes
import com.taskflow.tasks.api.taskRoutes
import com.taskflow.tasks.data.PostgresTaskRepository
import com.taskflow.tasks.service.TaskService
import com.taskflow.workspaces.api.workspaceRoutes
import com.taskflow.workspaces.data.PostgresWorkspaceRepository
import com.taskflow.workspaces.service.WorkspaceInvitationService
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.log
import io.ktor.server.application.ApplicationStopped
import io.ktor.server.application.ApplicationStopping
import io.ktor.server.response.respond
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.nio.file.Files
import java.nio.file.Path

fun Application.module() {
    val tokens=JwtTokenService(JwtSettings.from(environment.config))
    val refreshSettings=RefreshTokenSettings.from(environment.config)
    val admin=AdminBootstrapSettings.from(environment.config)
    val searchSettings=SearchSettings.from(environment.config)
    val uploadDirectory=Path.of(environment.config.property("storage.uploadDirectory").getString()).toAbsolutePath().normalize()
    Files.createDirectories(uploadDirectory)

    val connection=DatabaseConnection.open(DatabaseSettings.from(environment.config))
    try {
        configureSerialization()
        configureErrors()
        configureRequestLogging()
        configureWebSockets()

        val users=PostgresUserRepository(connection.dataSource)
        val authService=AuthService(users,BCryptPasswordHasher())
        if(admin!=null)runBlocking { authService.bootstrapAdmin(admin.login,admin.password) }

        val workspaces=PostgresWorkspaceRepository(connection.dataSource)
        val workspaceInvitations=WorkspaceInvitationService(workspaces)
        val notifications=TaskNotificationHub()
        val wsTickets=WebSocketTicketStore()
        val notificationRepository=NotificationRepository(connection.dataSource)
        val reminderScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val dueDateReminderJob = DueDateReminderJob(connection.dataSource)
        reminderScope.launch {
            while (isActive) {
                try { dueDateReminderJob.dispatch() }
                catch (cause: Exception) { log.error("Could not create due-date reminders", cause) }
                delay(60 * 60 * 1000L)
            }
        }
        val elasticsearch=ElasticsearchTaskSearch(searchSettings.url,searchSettings.enabled)
        val taskRepository = PostgresTaskRepository(connection.dataSource)
        runBlocking {
            elasticsearch.initialize(force = true)
            if (elasticsearch.isAvailable()) elasticsearch.rebuild(taskRepository.allForSearchIndex())
        }
        val taskService=TaskService(taskRepository,workspaces,notifications,elasticsearch)
        val refreshTokens=RefreshTokenService(connection.dataSource,refreshSettings.lifetimeDays)
        configureAuthentication(tokens,users)

        routing {
            get("/") { call.respond(mapOf("name" to "TaskFlow API", "version" to "3.0.0", "status" to "UP", "docs" to "/docs", "app" to "/app")) }
            get("/health/live") { call.respond(mapOf("status" to "UP")) }
            get("/health/ready") {
                if(connection.isHealthy()) call.respond(mapOf("status" to "UP","database" to "UP","search" to if(elasticsearch.isAvailable()) "UP" else "DEGRADED"))
                else call.respond(HttpStatusCode.ServiceUnavailable,mapOf("status" to "DOWN","database" to "DOWN"))
            }
            authRoutes(authService,tokens,refreshTokens,refreshSettings,users,JWT_AUTH)
            workspaceRoutes(workspaces,workspaceInvitations,elasticsearch,JWT_AUTH)
            taskRoutes(taskService,JWT_AUTH,uploadDirectory)
            taskInsightsRoutes(taskService,JWT_AUTH)
            notificationRoutes(notifications,users,notificationRepository,wsTickets,JWT_AUTH)
            documentationRoutes()
            frontendRoutes()
        }
        monitor.subscribe(ApplicationStopped) { connection.close() }
        monitor.subscribe(ApplicationStopping) {
            notifications.close()
            reminderScope.cancel()
        }
    } catch(cause:Exception) {
        connection.close()
        throw cause
    }
}
