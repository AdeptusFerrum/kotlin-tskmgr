package com.taskflow.tasks.api

import com.taskflow.auth.api.authenticatedUser
import com.taskflow.auth.domain.UserRole
import com.taskflow.common.domain.ValidationException
import com.taskflow.tasks.domain.TaskPriority
import com.taskflow.tasks.domain.TaskStatus
import com.taskflow.tasks.service.TaskService
import io.ktor.http.ContentDisposition
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.PartData
import io.ktor.http.content.forEachPart
import io.ktor.server.application.log
import io.ktor.server.auth.authenticate
import io.ktor.server.request.receive
import io.ktor.server.request.receiveMultipart
import io.ktor.server.response.respond
import io.ktor.server.response.respondFile
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.patch
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import io.ktor.utils.io.readAvailable
import io.ktor.server.routing.route
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID

fun Route.taskRoutes(service:TaskService,authenticationProvider:String,uploadDirectory:Path) {
    authenticate(authenticationProvider) {
        route("/tasks") {
            get {
                val user=call.authenticatedUser()
                val workspaceId=parseOptionalId(call.request.queryParameters["workspaceId"],"workspaceId")
                val projectId=parseOptionalId(call.request.queryParameters["projectId"],"projectId")
                val scope=call.request.queryParameters["scope"] ?: "mine"
                if(scope !in setOf("mine","all"))throw ValidationException("scope must be mine or all")
                call.respond(service.list(user.id,workspaceId,projectId,scope=="mine",parseStatus(call.request.queryParameters["status"]),parsePriority(call.request.queryParameters["priority"]),call.request.queryParameters["q"],call.request.queryParameters["from"],call.request.queryParameters["to"],parseInt(call.request.queryParameters["limit"],"limit",20),parseLong(call.request.queryParameters["offset"],"offset",0)).toResponse())
            }
            get("/{id}") { call.respond(service.get(call.authenticatedUser().id,positiveId(call.parameters["id"])).toResponse()) }
            post {
                val user=call.authenticatedUser();val request=call.receive<CreateTaskRequest>()
                val task=service.create(user.id,request.projectId,request.title,request.description,parseStatus(request.status)?:TaskStatus.TODO,parsePriority(request.priority)?:TaskPriority.NORMAL,request.startDate,request.dueDate,request.assigneeId,request.parentTaskId,request.estimateMinutes,request.labels)
                call.response.headers.append(HttpHeaders.Location,"/tasks/${task.id}")
                call.respond(HttpStatusCode.Created,task.toResponse())
            }
            put("/{id}") {
                val request=call.receive<UpdateTaskRequest>()
                call.respond(service.update(call.authenticatedUser().id,positiveId(call.parameters["id"]),request.title,request.description,parseStatus(request.status)?:TaskStatus.TODO,parsePriority(request.priority)?:TaskPriority.NORMAL,request.startDate,request.dueDate,request.assigneeId,request.parentTaskId,request.estimateMinutes,request.labels).toResponse())
            }
            delete("/{id}") {
                val user = call.authenticatedUser()
                val storedFiles = service.delete(user.id, positiveId(call.parameters["id"]), user.role == UserRole.ADMIN)
                storedFiles.forEach { storedName ->
                    val file = uploadDirectory.resolve(storedName).normalize()
                    if (file.startsWith(uploadDirectory.normalize())) {
                        try { Files.deleteIfExists(file) }
                        catch (cause: Exception) { call.application.log.warn("Could not remove attachment file after task deletion", cause) }
                    }
                }
                call.respond(HttpStatusCode.NoContent)
            }

            get("/{id}/comments") { call.respond(service.comments(call.authenticatedUser().id,positiveId(call.parameters["id"]))) }
            post("/{id}/comments") { val request=call.receive<CreateCommentRequest>();call.respond(HttpStatusCode.Created,service.addComment(call.authenticatedUser().id,positiveId(call.parameters["id"]),request.content)) }

            get("/{id}/checklist") { call.respond(service.checklist(call.authenticatedUser().id,positiveId(call.parameters["id"]))) }
            post("/{id}/checklist") { val request=call.receive<CreateChecklistRequest>();call.respond(HttpStatusCode.Created,service.addChecklist(call.authenticatedUser().id,positiveId(call.parameters["id"]),request.text)) }
            patch("/{id}/checklist/{itemId}") { val request=call.receive<UpdateChecklistRequest>();call.respond(service.updateChecklist(call.authenticatedUser().id,positiveId(call.parameters["id"]),positiveId(call.parameters["itemId"]),request.done)) }

            get("/{id}/dependencies") { call.respond(service.dependencies(call.authenticatedUser().id,positiveId(call.parameters["id"]))) }
            post("/{id}/dependencies") { val request=call.receive<CreateDependencyRequest>();call.respond(HttpStatusCode.Created,mapOf("created" to service.addDependency(call.authenticatedUser().id,positiveId(call.parameters["id"]),request.dependsOnTaskId))) }
            delete("/{id}/dependencies/{dependsOnId}") { call.respond(mapOf("deleted" to service.removeDependency(call.authenticatedUser().id,positiveId(call.parameters["id"]),positiveId(call.parameters["dependsOnId"])))) }

            get("/{id}/attachments") { call.respond(service.attachments(call.authenticatedUser().id,positiveId(call.parameters["id"]))) }
            post("/{id}/attachments") {
                val user=call.authenticatedUser();val taskId=positiveId(call.parameters["id"])
                val maxUploadBytes = 10 * 1024 * 1024
                val multipart=call.receiveMultipart(formFieldLimit=maxUploadBytes.toLong())
                var uploaded:ByteArray?=null;var originalName="attachment";var contentType="application/octet-stream"
                multipart.forEachPart { part ->
                    try {
                        if(part is PartData.FileItem) {
                            if(uploaded!=null)throw ValidationException("Upload exactly one file at a time")
                            originalName=(part.originalFileName?:"attachment").substringAfterLast('/').substringAfterLast('\\').filterNot { it.isISOControl() }.take(255).ifBlank { "attachment" }
                            contentType=part.contentType?.toString()?:"application/octet-stream"
                            val output = ByteArrayOutputStream()
                            val buffer = ByteArray(8 * 1024)
                            val channel = part.provider()
                            while (true) {
                                val count = channel.readAvailable(buffer, 0, buffer.size)
                                if (count == -1) break
                                if (count == 0) continue
                                if (output.size() + count > maxUploadBytes) {
                                    throw ValidationException("Attachment must not exceed 10 MB")
                                }
                                output.write(buffer, 0, count)
                            }
                            uploaded=output.toByteArray()
                        }
                    } finally {
                        part.release()
                    }
                }
                val bytes=uploaded?:throw ValidationException("Multipart file field is required")
                if(bytes.isEmpty()||bytes.size>10*1024*1024)throw ValidationException("Attachment must be between 1 byte and 10 MB")
                Files.createDirectories(uploadDirectory)
                val ext=originalName.substringAfterLast('.',"").lowercase().takeIf{it.matches(Regex("[a-z0-9]{1,10}"))}?.let{".$it"}?:""
                val stored=UUID.randomUUID().toString()+ext
                Files.write(uploadDirectory.resolve(stored),bytes)
                try { call.respond(HttpStatusCode.Created,service.addAttachment(user.id,taskId,originalName,stored,contentType,bytes.size.toLong())) }
                catch(t:Throwable){Files.deleteIfExists(uploadDirectory.resolve(stored));throw t}
            }
            get("/{id}/attachments/{attachmentId}/download") {
                val user=call.authenticatedUser();val taskId=positiveId(call.parameters["id"])
                val attachment=service.findAttachment(user.id,taskId,positiveId(call.parameters["attachmentId"])) ?: throw ValidationException("Attachment was not found")
                val file=uploadDirectory.resolve(attachment.second).normalize()
                if(!file.startsWith(uploadDirectory.normalize())||!Files.isRegularFile(file))throw ValidationException("Attachment file is missing")
                call.response.headers.append(HttpHeaders.ContentDisposition,ContentDisposition.Attachment.withParameter(ContentDisposition.Parameters.FileName,attachment.first.originalName).toString())
                call.respondFile(file.toFile())
            }
            delete("/{id}/attachments/{attachmentId}") {
                val stored=service.deleteAttachment(call.authenticatedUser().id,positiveId(call.parameters["id"]),positiveId(call.parameters["attachmentId"])) ?: throw ValidationException("Attachment was not found")
                Files.deleteIfExists(uploadDirectory.resolve(stored));call.respond(HttpStatusCode.NoContent)
            }
        }
    }
}

private fun positiveId(raw:String?):Long=raw?.toLongOrNull()?.takeIf{it>0}?:throw ValidationException("id must be a positive integer")
private fun parseOptionalId(raw:String?,name:String):Long?=raw?.let{it.toLongOrNull()?.takeIf{v->v>0}?:throw ValidationException("$name must be a positive integer")}
private fun parseStatus(raw:String?):TaskStatus?=raw?.let{TaskStatus.entries.find{status->status.name==it}?:throw ValidationException("status must be TODO, IN_PROGRESS or DONE")}
private fun parsePriority(raw:String?):TaskPriority?=raw?.let{TaskPriority.entries.find{priority->priority.name==it}?:throw ValidationException("priority must be LOW, NORMAL, HIGH or URGENT")}
private fun parseInt(raw:String?,name:String,default:Int)=raw?.toIntOrNull()?:if(raw==null)default else throw ValidationException("$name must be an integer")
private fun parseLong(raw:String?,name:String,default:Long)=raw?.toLongOrNull()?:if(raw==null)default else throw ValidationException("$name must be an integer")
