package ai.scriptum.ocr.core.crash

import ai.scriptum.ocr.BuildConfig
import android.content.Context
import android.os.Build
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Local crash reporting: uncaught exceptions are written to files/crash/ (no third-party SDK, no
 * credentials). Users can review and share the reports from Settings > Diagnostics.
 * To forward reports to a service such as Firebase Crashlytics or Sentry, add its SDK and call it
 * from [record].
 */
object CrashReporter {
    private lateinit var dir: File

    fun install(context: Context) {
        dir = File(context.filesDir, "crash").apply { mkdirs() }
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching { record(throwable, "Uncaught on ${thread.name}") }
            previous?.uncaughtException(thread, throwable)
        }
    }

    fun record(throwable: Throwable, context: String = "Handled") {
        if (!::dir.isInitialized) return
        val sw = StringWriter()
        throwable.printStackTrace(PrintWriter(sw))
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        File(dir, "crash_$stamp.txt").writeText(
            buildString {
                appendLine("Scriptum ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) ${BuildConfig.FLAVOR}/${BuildConfig.BUILD_TYPE}")
                appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
                appendLine("Context: $context")
                appendLine()
                append(sw.toString())
            },
        )
        dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(20)?.forEach { it.delete() }
    }

    fun reports(): List<File> = if (::dir.isInitialized) dir.listFiles()?.sortedByDescending { it.lastModified() } ?: emptyList() else emptyList()
    fun clear() { reports().forEach { it.delete() } }
}
