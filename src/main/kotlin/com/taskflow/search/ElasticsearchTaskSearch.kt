package com.taskflow.search

import com.taskflow.tasks.domain.Task
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.slf4j.LoggerFactory
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

class ElasticsearchTaskSearch(private val baseUrl:String,private val enabled:Boolean) {
    private val log=LoggerFactory.getLogger(javaClass)
    private val client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build()
    private val index="taskflow-tasks"
    @Volatile private var available=false
    @Volatile private var fullReindexRequired=true
    @Volatile private var lastInitAttemptMillis=0L
    private val indexMutex=Mutex()

    suspend fun initialize(force: Boolean = false) {
        if(!enabled)return
        val now = System.currentTimeMillis()
        if (!force && now - lastInitAttemptMillis < 30_000) return
        lastInitAttemptMillis = now
        withContext(Dispatchers.IO) {
            try {
                val exists=request("HEAD","/$index",null)
                if(exists.statusCode()==404) {
                    val mapping="""{"mappings":{"properties":{"id":{"type":"long"},"workspaceId":{"type":"long"},"projectId":{"type":"long"},"createdBy":{"type":"long"},"assigneeId":{"type":"long"},"title":{"type":"text"},"description":{"type":"text"},"status":{"type":"keyword"},"priority":{"type":"keyword"},"startDate":{"type":"date","format":"strict_date||epoch_millis"},"dueDate":{"type":"date","format":"strict_date||epoch_millis"},"updatedAt":{"type":"date"}}}}"""
                    val created=request("PUT","/$index",mapping)
                    check(created.statusCode() in 200..299) { "Elasticsearch index creation failed: ${created.statusCode()}" }
                } else check(exists.statusCode() in 200..299) { "Elasticsearch is not healthy" }
                available=true
                log.info("Elasticsearch task index is ready")
            } catch(t:Throwable) { available=false;log.warn("Elasticsearch unavailable; task search will use PostgreSQL until it recovers: {}",t.message) }
        }
    }

    suspend fun index(task:Task) {
        if(!enabled)return
        indexMutex.withLock {
            withContext(Dispatchers.IO) {
                try {
                    val response=request("PUT","/$index/_doc/${task.id}?refresh=wait_for",document(task).toString())
                    available=response.statusCode() in 200..299
                    if(!available) {
                        fullReindexRequired=true
                        log.warn("Elasticsearch did not index task {} (HTTP {})",task.id,response.statusCode())
                    }
                } catch(t:Throwable){available=false;fullReindexRequired=true;log.warn("Task {} was saved in PostgreSQL but indexing failed: {}",task.id,t.message)}
            }
        }
    }

    suspend fun delete(taskId:Long) {
        if(!enabled)return
        indexMutex.withLock {
            withContext(Dispatchers.IO) {
                try {
                    val response=request("DELETE","/$index/_doc/$taskId?refresh=wait_for",null)
                    if(response.statusCode() !in listOf(200,404)){available=false;fullReindexRequired=true}
                } catch(t:Throwable){available=false;fullReindexRequired=true;log.warn("Could not remove task {} from Elasticsearch: {}",taskId,t.message)}
            }
        }
    }

    /** Rebuilds the whole index after startup or an outage so stale/missed documents cannot hide tasks. */
    suspend fun rebuild(tasks:List<Task>):Boolean {
        if(!enabled)return false
        return indexMutex.withLock {
            if(!available) initialize()
            if(!available)return@withLock false
            withContext(Dispatchers.IO) {
                try {
                    val deleted=request("POST","/$index/_delete_by_query?refresh=true", """{"query":{"match_all":{}}}""")
                    check(deleted.statusCode() in 200..299) { "Elasticsearch index cleanup failed: ${deleted.statusCode()}" }
                    for(task in tasks) {
                        val indexed=request("PUT","/$index/_doc/${task.id}?refresh=false",document(task).toString())
                        check(indexed.statusCode() in 200..299) { "Elasticsearch reindex failed for task ${task.id}: ${indexed.statusCode()}" }
                    }
                    val refreshed=request("POST","/$index/_refresh",null)
                    check(refreshed.statusCode() in 200..299) { "Elasticsearch refresh failed: ${refreshed.statusCode()}" }
                    fullReindexRequired=false
                    available=true
                    log.info("Rebuilt Elasticsearch index with {} tasks",tasks.size)
                    true
                } catch(t:Throwable) {
                    available=false
                    fullReindexRequired=true
                    log.warn("Elasticsearch reindex failed; task search will use PostgreSQL: {}",t.message)
                    false
                }
            }
        }
    }

    fun needsReindex():Boolean=enabled&&fullReindexRequired

    /** Project archive/restore changes which documents should be searchable. */
    fun markReindexRequired() {
        if (enabled) fullReindexRequired = true
    }

    suspend fun search(workspaceId:Long,projectId:Long?,query:String,limit:Int=100):List<Long>? {
        if(!enabled)return null
        if (!available) initialize()
        if (!available || fullReindexRequired) return null
        return withContext(Dispatchers.IO) {
            try {
                val filters=buildList { add("""{"term":{"workspaceId":$workspaceId}}""");if(projectId!=null)add("""{"term":{"projectId":$projectId}}""") }
                val body="""{"size":${limit.coerceIn(1,100)},"_source":["id"],"query":{"bool":{"must":[{"multi_match":{"query":${JsonPrimitive(query)} ,"fields":["title^3","description"],"type":"best_fields","operator":"and"}}],"filter":[${filters.joinToString(",")}]}}}"""
                val response=request("POST","/$index/_search",body)
                if(response.statusCode() !in 200..299){available=false;fullReindexRequired=true;return@withContext null}
                val root=Json.parseToJsonElement(response.body()).jsonObject
                val hits=root["hits"]?.jsonObject?.get("hits")?.jsonArray ?: return@withContext emptyList()
                hits.mapNotNull { it.jsonObject["_source"]?.jsonObject?.get("id")?.jsonPrimitive?.longOrNull }
            } catch(t:Throwable){available=false;fullReindexRequired=true;log.warn("Elasticsearch search failed; falling back to PostgreSQL: {}",t.message);null}
        }
    }

    fun isAvailable():Boolean=available

    private fun document(task:Task)=buildJsonObject {
        put("id",task.id);put("workspaceId",task.workspaceId);put("projectId",task.projectId);put("createdBy",task.createdBy)
        if(task.assigneeId==null)put("assigneeId",JsonNull)else put("assigneeId",task.assigneeId)
        put("title",task.title);put("description",task.description);put("status",task.status.name);put("priority",task.priority.name)
        if(task.startDate==null)put("startDate",JsonNull)else put("startDate",task.startDate)
        if(task.dueDate==null)put("dueDate",JsonNull)else put("dueDate",task.dueDate)
        put("updatedAt",task.updatedAt)
    }

    private fun request(method:String,path:String,body:String?):HttpResponse<String> {
        val builder=HttpRequest.newBuilder(URI.create(baseUrl.trimEnd('/')+path)).timeout(Duration.ofSeconds(4)).header("Accept","application/json")
        if(body!=null)builder.header("Content-Type","application/json")
        val publisher=if(body==null)HttpRequest.BodyPublishers.noBody() else HttpRequest.BodyPublishers.ofString(body)
        return client.send(builder.method(method,publisher).build(),HttpResponse.BodyHandlers.ofString())
    }
}
