package com.taskflow.tasks.domain

enum class TaskChangeType { CREATED, UPDATED, DELETED, COMMENTED }
data class TaskChange(val type: TaskChangeType,val taskId:Long,val userIds:Set<Long>)
fun interface TaskChangePublisher { fun publish(change:TaskChange) }
