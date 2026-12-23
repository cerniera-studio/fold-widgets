package com.fergusonconsultancy.foldwidgets

import android.os.Handler
import android.os.Looper
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.Future

/**
 * Work a settings page starts and may not live to see finished (23 Dec 2026): two shared threads, not
 * a new one each time, and an answer that is dropped once the page has gone, so a slow network can't
 * keep a closed page in memory. [work] must hold only the application's context; [done] may touch the
 * page, on the main thread, and is never called after [cancel].
 */
class Jobs {
    private class Job<T>(@Volatile var done: ((Result<T>) -> Unit)?) { @Volatile var future: Future<*>? = null }
    private val live = ConcurrentHashMap.newKeySet<Job<*>>()

    fun <T> run(work: () -> T, done: (Result<T>) -> Unit = {}) {
        val job = Job(done)
        live += job
        job.future = pool.submit {
            val r = runCatching(work).onFailure { android.util.Log.w("FoldWidgets", "job", it) }
            main.post { if (live.remove(job)) job.done?.invoke(r) }
        }
    }

    /** The page is going: nothing of it is held or called back from here on. */
    fun cancel() { live.forEach { it.done = null; it.future?.cancel(true) }; live.clear() }

    private companion object {
        val pool = Executors.newFixedThreadPool(2) { r -> Thread(r, "settings").apply { isDaemon = true } }
        val main = Handler(Looper.getMainLooper())
    }
}
