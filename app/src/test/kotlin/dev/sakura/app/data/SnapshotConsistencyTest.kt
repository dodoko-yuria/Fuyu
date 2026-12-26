package dev.sakura.app.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.concurrent.CountDownLatch

class SnapshotConsistencyTest {
    @Test fun coordinatedFlushCapturesOneRepositoryState() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        var left = 0
        var right = 0
        var savedLeft = 0
        var savedRight = 0
        val first = ConflatedSnapshotWriter(scope, { left }) { savedLeft = it }
        val second = ConflatedSnapshotWriter(scope, { right }) { savedRight = it }
        val start = CountDownLatch(1)
        val producer = Thread {
            start.await()
            repeat(1000) { number ->
                synchronized(RepositorySnapshot.monitor) { left = number; right = number }
                Thread.yield()
            }
        }
        try {
            producer.start()
            start.countDown()
            repeat(100) {
                synchronized(RepositorySnapshot.monitor) {
                    first.flushNow()
                    second.flushNow()
                    assertEquals(savedLeft, savedRight)
                }
                Thread.yield()
            }
        } finally {
            producer.join()
            scope.cancel()
        }
    }
}
