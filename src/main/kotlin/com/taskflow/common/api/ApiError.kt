package com.taskflow.common.api

import kotlinx.serialization.Serializable

@Serializable
data class ApiError(val code: String, val message: String)
