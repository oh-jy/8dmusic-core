package j5i.spatial8d

import java.util.concurrent.Executors
import java.util.concurrent.ThreadFactory
import java.util.concurrent.atomic.AtomicInteger

internal object AppExecutors {
    private val threadIds = AtomicInteger()
    private val factory = ThreadFactory { runnable ->
        Thread(runnable, "8d-io-${threadIds.incrementAndGet()}").apply { isDaemon = true }
    }
    val io = Executors.newFixedThreadPool(8, factory)
}
