package com.taskflow.search

import io.ktor.server.config.ApplicationConfig

data class SearchSettings(val url:String,val enabled:Boolean) {
    init { require(url.startsWith("http://") || url.startsWith("https://")) { "search.elasticsearchUrl must be an HTTP URL" } }
    companion object { fun from(config:ApplicationConfig)=SearchSettings(config.property("search.elasticsearchUrl").getString(),config.property("search.enabled").getString().toBooleanStrictOrNull() ?: error("search.enabled must be true or false")) }
}
