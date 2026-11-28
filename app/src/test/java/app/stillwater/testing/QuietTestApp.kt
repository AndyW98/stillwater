package app.stillwater.testing

import androidx.work.testing.WorkManagerTestInitHelper
import app.stillwater.StillwaterApp

/**
 * Application for Robolectric tests that use the real [app.stillwater.AppContainer]:
 * installs the synchronous test WorkManager before anything can touch WorkManager, and starts
 * no background work (peer manager, resumes, folder scans, peer-view cache sweep, scheduled
 * jobs, yt-dlp warm-up), so nothing races the test on the databases or the cache.
 */
open class QuietTestApp : StillwaterApp() {
    override fun onCreate() {
        WorkManagerTestInitHelper.initializeTestWorkManager(this)
        super.onCreate()
    }

    override fun startBackgroundWork() = Unit
}
