package com.animeorganizer.update

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.animeorganizer.AnimeOrganizerApp

/** Revisa (y si hay, instala) actualizaciones en segundo plano. */
class UpdateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val updater = (applicationContext as AnimeOrganizerApp).updater
        val manual = inputData.getBoolean(MANUAL, false)
        if (!manual && !updater.state.value.auto) return Result.success()
        return if (updater.run(manual)) Result.success() else if (runAttemptCount < 5) Result.retry() else Result.success()
    }

    companion object {
        const val MANUAL = "manual"
    }
}
