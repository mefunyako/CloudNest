package com.cloudnest.app.transfer

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import java.util.UUID

internal class TransferSlots(downloads: Int, uploads: Int) {
    data class Task(val id: String, val upload: Boolean, val destination: Pair<String, String>? = null)
    data class State(val downloads: Int, val uploads: Int, val running: Map<UUID, Task> = emptyMap())

    private val slots = MutableStateFlow(State(downloads, uploads))
    val state = slots.asStateFlow()

    fun setLimit(upload: Boolean, count: Int) = slots.update {
        if (upload) it.copy(uploads = count) else it.copy(downloads = count)
    }

    suspend fun <T> run(workId: UUID, task: Task, block: suspend () -> T): T {
        try {
            slots.first { current ->
                val limit = if (task.upload) current.uploads else current.downloads
                val active = current.running.values
                val conflict = active.any { it.id == task.id || (task.destination != null && it.destination == task.destination) }
                !conflict && active.count { it.upload == task.upload } < limit &&
                    slots.compareAndSet(current, current.copy(running = current.running + (workId to task)))
            }
            return block()
        } finally {
            slots.update { it.copy(running = it.running - workId) }
        }
    }
}
