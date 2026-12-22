package com.cloudnest.app.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.cloudnest.app.data.DriveFile

internal data class AudioQueue(
    val account: String,
    val file: DriveFile,
    val files: List<DriveFile> = listOf(file),
    val removed: Set<String> = emptySet(),
    val shuffledOrder: List<DriveFile>? = null,
    val minimized: Boolean = false,
    val loading: Boolean = true,
    val error: String? = null,
) {
    val entries get() = files.filterNot { it.path in removed }

    fun adjacent(next: Boolean): DriveFile? {
        val order = shuffledOrder ?: files
        val index = order.indexOfFirst { it.path == file.path }
        val candidates = if (next) order.drop(index + 1) else order.take(index.coerceAtLeast(0)).asReversed()
        return candidates.firstOrNull { it.path !in removed }
    }

    fun shuffle(files: List<DriveFile> = this.files): List<DriveFile> =
        listOf(file) + files.filterNot { it.path == file.path }.shuffled()
}

// The media service and both activities use the same process and main thread.
internal object AudioPlayback {
    var queue by mutableStateOf<AudioQueue?>(null)
        private set
    var service: PlaybackService? = null

    fun publish(queue: AudioQueue?) {
        this.queue = queue
    }
}
