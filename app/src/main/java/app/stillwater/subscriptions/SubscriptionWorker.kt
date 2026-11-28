package app.stillwater.subscriptions

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.stillwater.StillwaterApp
import java.util.concurrent.TimeUnit

/** Checks all subscriptions every few hours (respecting Wi-Fi-only). */
class SubscriptionWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        (applicationContext as StillwaterApp).container.subscriptions.checkAll()
        return Result.success()
    }

    companion object {
        private const val UNIQUE = "subscriptions"

        /** (Re)schedules the periodic check; call when the Wi-Fi-only setting changes. */
        fun schedule(context: Context, wifiOnly: Boolean) {
            val req = PeriodicWorkRequestBuilder<SubscriptionWorker>(6, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(UNIQUE, ExistingPeriodicWorkPolicy.UPDATE, req)
        }
    }
}
