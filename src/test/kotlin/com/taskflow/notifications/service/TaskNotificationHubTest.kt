package com.taskflow.notifications.service

import com.taskflow.tasks.domain.TaskChange
import com.taskflow.tasks.domain.TaskChangeType
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class TaskNotificationHubTest {
    @Test
    fun `subscribers receive only authorized users task changes in publication order without replay`() = runBlocking {
        TaskNotificationHub().use { hub ->
            // No subscriber is connected yet, so this event must not be replayed later.
            hub.publish(TaskChange(TaskChangeType.CREATED, 1, setOf(1L, 2L)))
            hub.subscribe(1).use { first ->
                hub.subscribe(2).use { second ->
                    hub.subscribe(3).use { unrelated ->
                        val changes = listOf(
                            TaskChange(TaskChangeType.UPDATED, 1, setOf(1L, 2L)),
                            TaskChange(TaskChangeType.DELETED, 1, setOf(1L, 2L)),
                        )
                        changes.forEach(hub::publish)
                        for (change in changes) {
                            assertEquals(change, first.events.receive())
                            assertEquals(change, second.events.receive())
                        }
                        assertTrue(first.events.tryReceive().isFailure)
                        assertTrue(unrelated.events.tryReceive().isFailure)
                    }
                }
            }
        }
    }

    @Test
    fun `disconnect removes the queue without affecting another subscriber`() = runBlocking {
        TaskNotificationHub().use { hub ->
            val disconnected = hub.subscribe(1)
            hub.subscribe(1).use { active ->
                disconnected.close()
                disconnected.close()
                val change = TaskChange(TaskChangeType.CREATED, 1, setOf(1L))
                hub.publish(change)
                assertTrue(disconnected.events.receiveCatching().isClosed)
                assertEquals(change, active.events.receive())
            }
        }
    }

    @Test
    fun `slow subscriber is removed while an active subscriber keeps receiving`() = runBlocking {
        TaskNotificationHub(bufferCapacity = 1).use { hub ->
            hub.subscribe(1).use { slow ->
                hub.subscribe(1).use { active ->
                    for (id in 1L..3L) {
                        val change = TaskChange(TaskChangeType.CREATED, id, setOf(1L))
                        hub.publish(change)
                        assertEquals(change, active.events.receive())
                    }
                    assertFailsWith<SlowSubscriberException> { slow.events.receive() }
                }
            }
        }
    }

    @Test
    fun `shutdown completes subscriptions and publishing without subscribers is harmless`() = runBlocking {
        val hub = TaskNotificationHub()
        val subscription = hub.subscribe(1)
        hub.close()
        assertFailsWith<IllegalStateException> { hub.subscribe(1) }
        assertTrue(subscription.events.receiveCatching().isClosed)
        hub.publish(TaskChange(TaskChangeType.CREATED, 1, setOf(1L)))
        subscription.close()
    }
}
