package com.taskflow.notifications.service

import com.taskflow.tasks.domain.TaskChange
import com.taskflow.tasks.domain.TaskChangePublisher
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlin.coroutines.cancellation.CancellationException

/** Per-user bounded queues: a subscriber never receives another workspace member's task identifiers. */
class TaskNotificationHub(private val bufferCapacity:Int=64):TaskChangePublisher,AutoCloseable {
    private val subscribers=mutableMapOf<Long,MutableSet<Channel<TaskChange>>>()
    private var closed=false
    init { require(bufferCapacity>0) }
    @Synchronized fun subscribe(userId:Long):Subscription {
        check(!closed){"Notification hub is closed"}
        val channel=Channel<TaskChange>(bufferCapacity)
        subscribers.getOrPut(userId){mutableSetOf()}.add(channel)
        return Subscription(channel){unsubscribe(userId,channel)}
    }
    @Synchronized override fun publish(change:TaskChange) {
        change.userIds.forEach { userId ->
            val channels=subscribers[userId] ?: return@forEach
            val iterator=channels.iterator()
            while(iterator.hasNext()) { val channel=iterator.next();if(channel.trySend(change).isFailure){iterator.remove();channel.cancel(SlowSubscriberException())} }
            if(channels.isEmpty())subscribers.remove(userId)
        }
    }
    @Synchronized private fun unsubscribe(userId:Long,channel:Channel<TaskChange>) {
        subscribers[userId]?.let { it.remove(channel);if(it.isEmpty())subscribers.remove(userId) };channel.cancel()
    }
    @Synchronized override fun close(){closed=true;subscribers.values.flatten().forEach{it.close()};subscribers.clear()}
    class Subscription internal constructor(val events:ReceiveChannel<TaskChange>,private val unsubscribe:()->Unit):AutoCloseable {override fun close()=unsubscribe()}
}
class SlowSubscriberException:CancellationException("Notification queue is full")
