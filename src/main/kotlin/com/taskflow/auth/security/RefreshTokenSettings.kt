package com.taskflow.auth.security

import io.ktor.server.config.ApplicationConfig

data class RefreshTokenSettings(val lifetimeDays: Long, val cookieSecure: Boolean) {
    init { require(lifetimeDays in 1..90) { "REFRESH_TOKEN_DAYS must be between 1 and 90" } }
    companion object {
        fun from(config: ApplicationConfig) = RefreshTokenSettings(
            lifetimeDays = config.property("jwt.refreshDays").getString().toLongOrNull() ?: error("jwt.refreshDays must be an integer"),
            cookieSecure = config.property("jwt.cookieSecure").getString().toBooleanStrictOrNull() ?: error("jwt.cookieSecure must be true or false"),
        )
    }
}
