package dev.thathunky.meteora

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.HiltAndroidApp
import dagger.hilt.components.SingletonComponent
import dev.thathunky.meteora.stream.StreamProbe
import dev.thathunky.meteora.stream.StreamResolver
import dev.thathunky.meteora.ytm.YtmAuthProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import coil3.request.crossfade
import okhttp3.OkHttpClient

@HiltAndroidApp
class MeteoraApp : Application(), coil3.SingletonImageLoader.Factory {

    /**
     * Covers: a short fade-in, and a log line when one fails (tag `Artwork`: the host and the
     * error's kind, never the whole URL), since a failed image is otherwise silent.
     */
    override fun newImageLoader(context: coil3.PlatformContext): coil3.ImageLoader =
        coil3.ImageLoader.Builder(context)
            .crossfade(200)
            .eventListener(object : coil3.EventListener() {
                override fun onError(request: coil3.request.ImageRequest, result: coil3.request.ErrorResult) {
                    val host = runCatching { android.net.Uri.parse(request.data.toString()).host }.getOrNull()
                    android.util.Log.w("Artwork", "failed from $host: ${result.throwable.javaClass.simpleName} ${result.throwable.message?.take(60)?.substringBefore("http")}")
                }
            })
            .build()

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface ProbeDeps {
        fun okHttp(): OkHttpClient
        fun auth(): YtmAuthProvider
        fun resolver(): StreamResolver
        fun ytm(): dev.thathunky.meteora.ytm.YtmClient
        fun premium(): dev.thathunky.meteora.ytm.PremiumCheck
    }

    @javax.inject.Inject lateinit var reports: dev.thathunky.meteora.report.Reports

    override fun onCreate() {
        super.onCreate()
        reports.start()
        if (BuildConfig.DEBUG) registerProbe()
    }

    /** Debug builds only: lets adb run [StreamProbe] (see its doc for the command). */
    private fun registerProbe() {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val videoId = intent.getStringExtra("v") ?: return
                val deps = EntryPointAccessors.fromApplication(this@MeteoraApp, ProbeDeps::class.java)
                CoroutineScope(Dispatchers.IO).launch { StreamProbe(deps.okHttp(), deps.auth(), deps.resolver().webMusic).run(videoId) }
            }
        }
        ContextCompat.registerReceiver(this, receiver, IntentFilter("dev.thathunky.meteora.PROBE"), ContextCompat.RECEIVER_EXPORTED)
        // adb shell am broadcast -a dev.thathunky.meteora.PROBE_LIKES -p dev.thathunky.meteora [--es v <videoId>] [--es list <playlistId>]
        val likes = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val deps = EntryPointAccessors.fromApplication(this@MeteoraApp, ProbeDeps::class.java)
                val v = intent.getStringExtra("v")
                val list = intent.getStringExtra("list")
                CoroutineScope(Dispatchers.IO).launch {
                    // --es menus home | --es menus <videoId>: what the item menus offer.
                    val menus = intent.getStringExtra("menus")
                    // --es video <videoId>: how the queue pairs songs with their videos.
                    val video = intent.getStringExtra("video")
                    // --es shape <browseId>: what a page is built of.
                    val shape = intent.getStringExtra("shape")
                    // --es tree 1: browses the session's library as a car does, and logs how much is in it.
                    if (intent.hasExtra("tree")) {
                        withContext(Dispatchers.Main) {
                            val token = androidx.media3.session.SessionToken(context, android.content.ComponentName(context, dev.thathunky.meteora.playback.MeteoraSessionService::class.java))
                            val browser = androidx.media3.session.MediaBrowser.Builder(context.applicationContext, token).buildAsync().await()
                            val root = browser.getLibraryRoot(null).await().value
                            android.util.Log.i("LikeProbe", "tree root ${root?.mediaId}")
                            root?.let { browser.getChildren(it.mediaId, 0, 50, null).await().value }.orEmpty().forEach { f ->
                                val inside = browser.getChildren(f.mediaId, 0, 200, null).await().value.orEmpty()
                                android.util.Log.i("LikeProbe", "tree ${f.mediaId}: ${inside.size}, playable ${inside.count { it.mediaMetadata.isPlayable == true }}, first is ${inside.firstOrNull()?.mediaId?.substringBefore('/')}")
                            }
                            browser.release()
                        }
                        return@launch
                    }
                    if (shape != null) dev.thathunky.meteora.ytm.LikeProbe.shape(deps.ytm(), shape)
                    else if (video != null) dev.thathunky.meteora.ytm.LikeProbe.video(deps.ytm(), video)
                    else if (menus != null) dev.thathunky.meteora.ytm.LikeProbe.menus(deps.ytm(), menus.takeIf { it != "home" })
                    else dev.thathunky.meteora.ytm.LikeProbe.run(deps.ytm(), v, list)
                }
            }
        }
        ContextCompat.registerReceiver(this, likes, IntentFilter("dev.thathunky.meteora.PROBE_LIKES"), ContextCompat.RECEIVER_EXPORTED)
        // adb shell am broadcast -a dev.thathunky.meteora.PROBE_PREMIUM -p dev.thathunky.meteora ; adb logcat -s PremiumCheck
        val premium = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val deps = EntryPointAccessors.fromApplication(this@MeteoraApp, ProbeDeps::class.java)
                CoroutineScope(Dispatchers.IO).launch { deps.premium().probe() }
            }
        }
        ContextCompat.registerReceiver(this, premium, IntentFilter("dev.thathunky.meteora.PROBE_PREMIUM"), ContextCompat.RECEIVER_EXPORTED)
        // adb shell am broadcast -a dev.thathunky.meteora.CRASH -p dev.thathunky.meteora: a crash, to test its report.
        val crash = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = throw IllegalStateException("SECRET message that must not be reported")
        }
        ContextCompat.registerReceiver(this, crash, IntentFilter("dev.thathunky.meteora.CRASH"), ContextCompat.RECEIVER_EXPORTED)
    }
}
