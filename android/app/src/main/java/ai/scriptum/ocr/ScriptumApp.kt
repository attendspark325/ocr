package ai.scriptum.ocr

import ai.scriptum.ocr.core.crash.CrashReporter
import ai.scriptum.ocr.work.SyncWorker
import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import androidx.work.WorkManager
import dagger.hilt.android.HiltAndroidApp
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import okhttp3.OkHttpClient
import org.opencv.android.OpenCVLoader
import javax.inject.Inject

@HiltAndroidApp
class ScriptumApp : Application(), Configuration.Provider, SingletonImageLoader.Factory {
    @Inject lateinit var workerFactory: HiltWorkerFactory
    @Inject lateinit var okHttp: OkHttpClient

    /** Coil uses the authenticated OkHttp client so protected page images load with the session token. */
    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .components { add(OkHttpNetworkFetcherFactory(callFactory = { okHttp })) }
            .crossfade(true)
            .build()

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .setMinimumLoggingLevel(if (BuildConfig.DEBUG) android.util.Log.INFO else android.util.Log.ERROR)
            .build()

    override fun onCreate() {
        super.onCreate()
        CrashReporter.install(this)
        if (!OpenCVLoader.initLocal()) {
            CrashReporter.record(IllegalStateException("OpenCV native library failed to load"), "startup")
        }
        SyncWorker.schedulePeriodic(WorkManager.getInstance(this))
    }
}
