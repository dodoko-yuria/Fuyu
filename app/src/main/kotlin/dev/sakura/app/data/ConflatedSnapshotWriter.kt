package dev.sakura.app.data

import dev.sakura.plugin.AppLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Coalesces writes; export can await the latest snapshot. Failed writes remain dirty. */
internal class ConflatedSnapshotWriter<T : Any>(
    scope: CoroutineScope,
    private val snapshot: () -> T,
    private val write: (T) -> Unit,
) {
    private val requests = Channel<Unit>(Channel.CONFLATED)
    private val lock = Mutex()
    private var saved = snapshot()
    private val writeMonitor = Any()

    init {
        synchronized(RepositorySnapshot.monitor) {
            RepositorySnapshot.writers.add(java.lang.ref.WeakReference(this))
        }
        scope.launch {
            for (request in requests) {
                var interval = 1_000L
                while (true) {
                    try {
                        flush()
                        break
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        AppLog.e("storage", "Cannot save repository snapshot", e)
                        delay(interval)
                        interval = (interval * 2).coerceAtMost(60_000L)
                    }
                }
            }
        }
    }

    suspend fun flush() = withContext(Dispatchers.IO) {
        lock.withLock {
            flushNow()
        }
    }

    internal fun capture(): () -> Unit {
        val current = snapshot() // Caller holds the short repository-state monitor.
        return { saveSnapshot { current } }
    }

    internal fun flushNow() = saveSnapshot { synchronized(RepositorySnapshot.monitor) { snapshot() } }

    private fun saveSnapshot(value: () -> T) = RepositorySnapshot.writing {
        synchronized(writeMonitor) {
            val current = value()
            if (current != saved) {
                write(current)
                saved = current
            }
        }
    }

    fun request() { requests.trySend(Unit) }
}
