package com.taskflow.application

/** Database schema creation is handled by Flyway in DatabaseConnection.open(). */
@Deprecated("Flyway migrations are executed automatically when the database connection opens")
fun initializeDatabaseSchema() = Unit
