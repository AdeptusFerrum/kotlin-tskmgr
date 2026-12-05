package com.taskflow.notifications.jobs

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.slf4j.LoggerFactory
import javax.sql.DataSource

/** Creates at most one reminder per recipient/task/due-date, even if the job is retried. */
class DueDateReminderJob(private val dataSource: DataSource) {
    private val log = LoggerFactory.getLogger(javaClass)

    suspend fun dispatch(): Int = withContext(Dispatchers.IO) {
        dataSource.connection.use { connection ->
            val inserted = connection.prepareStatement(
                """INSERT INTO notifications(workspace_id,user_id,type,title,body,link,dedupe_key)
                   SELECT p.workspace_id,
                          COALESCE(t.assignee_id,t.created_by),
                          'TASK_DUE_SOON',
                          'Task deadline is approaching',
                          t.title,
                          '/app?task=' || t.id,
                          'due:' || t.id || ':' || t.due_date
                   FROM tasks t
                   JOIN projects p ON p.id=t.project_id
                   JOIN workspace_members recipient ON recipient.workspace_id=p.workspace_id
                        AND recipient.user_id=COALESCE(t.assignee_id,t.created_by)
                   WHERE p.archived=FALSE
                     AND t.status <> 'DONE'
                     AND t.due_date BETWEEN CURRENT_DATE AND CURRENT_DATE + 1
                     AND COALESCE(t.assignee_id,t.created_by) IS NOT NULL
                   ON CONFLICT (user_id,dedupe_key) WHERE dedupe_key IS NOT NULL DO NOTHING""".trimIndent()
            ).use { it.executeUpdate() }
            if (inserted > 0) log.info("Created {} upcoming-deadline notifications", inserted)
            inserted
        }
    }
}
