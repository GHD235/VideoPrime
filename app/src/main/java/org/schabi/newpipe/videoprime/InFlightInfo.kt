package org.schabi.newpipe.videoprime

import java.util.concurrent.CancellationException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * PulsePlay: one reading of a video at a time. On the TV the video under the remote's focus is
 * read in advance; pressing OK while that reading was still going started a second one of the
 * same video in parallel (twice the requests and work on a weak processor, and the video took
 * longer to open). Now the second one waits for the first and gets its result.
 *
 * The callers already run on background threads (they block on the network anyway). If the
 * reading they waited for was cancelled (the advance reading stops when the home screen goes),
 * they do their own; also if it failed or takes more than 12 s (a reading the user asked for
 * never ends with the error or the wait of the one in advance).
 */
object InFlightInfo {
    private val running = ConcurrentHashMap<String, FutureTask<Any>>()

    /** What reads it (from Java it may throw the extractor's checked exceptions). */
    fun interface Loader<T : Any> {
        @Throws(Exception::class)
        fun load(): T
    }

    @JvmStatic
    @Throws(Exception::class)
    fun <T : Any> load(key: String, loader: Loader<T>): T {
        val mine = FutureTask<Any> { loader.load() }
        val other = running.putIfAbsent(key, mine)
        if (other == null) {
            try {
                mine.run()
                return unwrap(mine)
            } finally {
                running.remove(key, mine)
            }
        }
        val result = try {
            other.get(WAIT_SECONDS, TimeUnit.SECONDS)
        } catch (e: InterruptedException) {
            // this waiter was told to stop: it does not read the video itself
            Thread.currentThread().interrupt()
            throw e
        } catch (e: TimeoutException) {
            // the other reading is stuck (a slow or dead connection): read it here
            null
        } catch (e: CancellationException) {
            null
        } catch (e: ExecutionException) {
            // the other reading failed (or was cancelled): this one was asked for by the user,
            // so it gets its own try instead of showing someone else's error (a failure of the
            // reading in advance on the TV made a video not open until it was tried again)
            null
        }
        @Suppress("UNCHECKED_CAST")
        return (result as T?) ?: loader.load()
    }

    /** How long a reading waits for the same one already going before doing its own. */
    private const val WAIT_SECONDS = 12L

    @Suppress("UNCHECKED_CAST")
    private fun <T> unwrap(task: FutureTask<Any>): T = try {
        task.get() as T
    } catch (e: ExecutionException) {
        throw (e.cause as? Exception) ?: e
    }
}
