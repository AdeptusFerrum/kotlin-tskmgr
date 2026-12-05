package com.taskflow.notifications.api

import com.taskflow.tasks.domain.TaskChange
import kotlinx.serialization.Serializable

@Serializable data class TaskNotification(val type:String,val taskId:Long?=null)
fun TaskChange.toNotification()=TaskNotification("TASK_${type.name}",taskId)
