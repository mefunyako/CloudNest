package com.cloudnest.app.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.cloudnest.app.data.DriveFile
import com.cloudnest.app.data.DrivePage
import com.cloudnest.app.errorMessage
import kotlinx.coroutines.CancellationException

/** One directory or search query. Only the latest refresh may replace the listing. */
internal class Pages<K>(
    private val key: (DriveFile) -> K,
    private val stopOnRepeatedPage: Boolean = false,
) {
    var files by mutableStateOf(emptyList<DriveFile>())
        private set
    var loading by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var more by mutableStateOf(true)
        private set

    private val seen = hashSetOf<K>()
    private var nextPage = 1
    private var generation = 0

    suspend fun load(reset: Boolean = false, fetch: suspend (Int) -> DrivePage) {
        if (reset) {
            // Keep the visible rows on failure, but retry page one even after reaching the end.
            nextPage = 1
            generation++
        } else if (loading || (!more && nextPage != 1)) return

        val request = generation
        val page = nextPage
        loading = true
        error = null
        try {
            val result = fetch(page)
            if (request != generation) return
            if (page == 1) seen.clear()
            val added = result.files.filter { seen.add(key(it)) }
            if (page == 1) files = added
            else if (added.isNotEmpty()) files = files + added
            nextPage = page + 1
            more = result.more && (!stopOnRepeatedPage || page == 1 || added.isNotEmpty())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (request == generation) error = errorMessage(e)
        } finally {
            if (request == generation) loading = false
        }
    }
}
