package com.taskflow.application

import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.http.content.staticResources
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.application
import io.ktor.server.routing.get

/** Serves the compiled single-page web client from the same origin as the API. */
fun Route.frontendRoutes() {
    val classLoader = application.javaClass.classLoader
    get("/app") {
        val indexHtml = classLoader.getResource("web/index.html")?.readText()
        if (indexHtml == null) {
            call.respondText(
                """<!doctype html><html lang="en"><meta charset="utf-8"><title>TaskFlow UI is not built</title><body style="font:16px system-ui;max-width:680px;margin:12vh auto;padding:24px;color:#243047"><h1>TaskFlow backend is running</h1><p>The web interface has not been built yet.</p><p>Open the <code>frontend</code> folder and run <code>npm install</code>, then <code>npm run dev</code> to start the interface, or <code>npm run build</code> to package it into Ktor.</p></body></html>""",
                ContentType.Text.Html,
                HttpStatusCode.ServiceUnavailable,
            )
        } else {
            call.respondText(indexHtml, ContentType.Text.Html)
        }
    }
    staticResources("/app/assets", "web/assets")
}
