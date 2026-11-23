package com.villamediana.novelo.social

import android.content.Context
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.room.InvalidationTracker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.villamediana.novelo.NoveloApplication
import com.villamediana.novelo.data.NoveloDatabase
import com.villamediana.novelo.server.NoveloServer
import com.villamediana.novelo.server.ServerException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.util.concurrent.TimeUnit

/**
 * Keeps friends and what is shared in step (1.84): while the app is on the screen it waits on the server
 * for news (a friend came, something shared changed) and looks at once; a change here to something
 * shared goes up in a moment; with the app closed, every 15 minutes. Nothing runs for someone who has
 * no friend and no invite open.
 */
class SocialSync(
    private val context: Context,
    private val db: NoveloDatabase,
    private val server: NoveloServer?,
    private val shares: Shares,
    private val scope: CoroutineScope,
) {
    private var loop: Job? = null
    private var soon: Job? = null
    private var watching = false

    private suspend fun inUse(): Boolean = db.social().friends().isNotEmpty() || db.social().invites().isNotEmpty() || db.social().shared().isNotEmpty()

    /** Starts (the app opened, or the first invite made/accepted). */
    fun watch() {
        if (server?.available != true) return
        scope.launch {
            if (!inUse()) return@launch
            schedule(context)
            shares.publish()
            if (watching) {
                live()
                return@launch
            }
            watching = true
            db.invalidationTracker.addObserver(object : InvalidationTracker.Observer(arrayOf("entries")) {
                override fun onInvalidated(tables: Set<String>) = changedHere()
            })
            launchOnMain {
                ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
                    override fun onStart(owner: LifecycleOwner) = live()
                    override fun onStop(owner: LifecycleOwner) {
                        loop?.cancel()
                        loop = null
                    }
                })
                if (ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) live()
            }
        }
    }

    private fun launchOnMain(block: () -> Unit) {
        scope.launch(kotlinx.coroutines.Dispatchers.Main) { block() }
    }

    /** Something changed in the library: what is shared goes in step (several changes, one go). */
    private fun changedHere() {
        soon?.cancel()
        soon = scope.launch {
            delay(500)
            for (row in db.social().shared()) {
                runCatching { shares.settle(row.doc) }
                runCatching { shares.push(row.doc) }
            }
        }
    }

    /** Now (a friend just accepted, something was shared): a look at once. */
    fun now() {
        scope.launch {
            runCatching { shares.sync() }
            watch()
        }
    }

    private fun live() {
        if (loop?.isActive == true) return
        loop = scope.launch {
            var failures = 0
            var seq = -1L
            runCatching { shares.sync() }
            while (isActive) {
                try {
                    val s = server ?: return@launch
                    val r = s.parse(s.call("GET", "/v1/social", query = "?since=$seq&wait=25"))
                    val next = r["seq"]?.jsonPrimitive?.longOrNull ?: seq
                    if (next != seq && seq != -1L) shares.sync()
                    seq = next
                    failures = 0
                } catch (e: ServerException) {
                    failures++
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    failures++
                }
                if (failures > 0) delay((5_000L * failures).coerceAtMost(60_000))
            }
        }
    }

    companion object {
        private const val PERIODIC = "novelo-friends"
        private const val NOW = "novelo-friends-now"

        fun schedule(context: Context) {
            val net = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                PERIODIC,
                ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<SocialWorker>(15, TimeUnit.MINUTES).setConstraints(net).build(),
            )
        }

        /** What changed offline goes up as soon as there is a network (even with the app closed). */
        fun soon(context: Context) {
            val net = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
            WorkManager.getInstance(context).enqueueUniqueWork(NOW, ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<SocialWorker>().setConstraints(net).build())
        }
    }
}

class SocialWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val graph = NoveloApplication.graph
        return try {
            graph.shares.sync()
            Result.success()
        } catch (e: Exception) {
            Result.retry()
        }
    }
}
