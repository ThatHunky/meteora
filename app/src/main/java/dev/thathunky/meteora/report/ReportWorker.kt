package dev.thathunky.meteora.report

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import dev.thathunky.meteora.BuildConfig
import java.io.IOException
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.ConnectionSpec
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

enum class Sent { Done, Never, Later }

/** What the server's answer means for a report. Only "this report is wrong" gives it up. */
fun sentFor(code: Int): Sent = when (code) {
    in 200..299 -> Sent.Done
    400, 413, 422 -> Sent.Never
    else -> Sent.Later
}

/** Sends the reports that wait, and only those of a kind still switched on. */
class ReportWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Deps {
        fun reports(): Reports
        fun okHttp(): OkHttpClient
    }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val deps = EntryPointAccessors.fromApplication(applicationContext, Deps::class.java)
        val reports = deps.reports()
        if (reports.usage.value) reports.files.closeBefore(reports.today())
        val http = deps.okHttp().newBuilder()
            // Plain HTTP only for a test address of a debug build.
            .connectionSpecs(if (BuildConfig.DEBUG) listOf(ConnectionSpec.MODERN_TLS, ConnectionSpec.CLEARTEXT) else listOf(ConnectionSpec.MODERN_TLS))
            .connectTimeout(15, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS)
            .followRedirects(false)
            .build()
        for (file in reports.files.waiting()) {
            if (!(if ("-day-" in file.name) reports.usage.value else reports.crashes.value)) continue
            val body = runCatching { file.readText() }.getOrNull() ?: continue
            val request = Request.Builder().url(BuildConfig.REPORT_URL).header("User-Agent", "Meteora").post(body.toRequestBody(JSON)).build()
            val sent = try {
                http.newCall(request).execute().use { sentFor(it.code) }
            } catch (e: IOException) {
                Log.i(TAG, "report not sent: ${e.javaClass.simpleName}")
                Sent.Later
            }
            Log.i(TAG, "report: $sent")
            // The next start of the app tries again too, so this need not go on for ever.
            if (sent == Sent.Later) return@withContext if (runAttemptCount < MOST_TRIES) Result.retry() else Result.success()
            file.delete()
        }
        Result.success()
    }

    companion object {
        private const val TAG = "Reports"
        private const val MOST_TRIES = 5
        private val JSON = "application/json".toMediaType()

        fun now(context: Context) = enqueue(context, "reports-now", ExistingWorkPolicy.KEEP, Duration.ZERO)

        /** So a phone that never opens the app again still reports its last day; spread out, not all at midnight. */
        fun afterMidnight(context: Context) = enqueue(
            context, "reports-day", ExistingWorkPolicy.REPLACE,
            Duration.between(LocalDateTime.now(), LocalDate.now().plusDays(1).atStartOfDay()).plusMinutes(Random.nextLong(5, 180)),
        )

        private fun enqueue(context: Context, name: String, policy: ExistingWorkPolicy, wait: Duration) {
            val work = OneTimeWorkRequestBuilder<ReportWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setInitialDelay(wait)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(name, policy, work)
        }
    }
}
