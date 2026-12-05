package com.taskflow.common.domain

class ValidationException(override val message: String) : RuntimeException(message)
