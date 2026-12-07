package mk.ry.redollars.ui.video

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import mk.ry.redollars.net.Config
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Process-wide LRU disk cache for chat video clips. Every byte the viewer streams is
 * written through to `cacheDir/video-cache`, so re-opening or replaying a clip reads
 * from disk instead of the network. SimpleCache allows only one instance per folder,
 * hence the singleton.
 */
@OptIn(UnstableApi::class)
object VideoCache {
    private const val DIR = "video-cache"
    @Volatile private var cache: SimpleCache? = null
    private val http by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    fun get(context: Context): SimpleCache = cache ?: synchronized(this) {
        cache ?: run {
            val app = context.applicationContext
            val dir = File(app.cacheDir, DIR)
            val budget = VideoDisplayPolicy.cacheBytes(app.cacheDir.usableSpace)
            SimpleCache(dir, LeastRecentlyUsedCacheEvictor(budget), StandaloneDatabaseProvider(app))
                .also { cache = it }
        }
    }

    /** Bytes currently held (for logs). */
    fun cachedBytes(context: Context): Long = runCatching { get(context).cacheSpace }.getOrDefault(0L)

    /** Cached bytes of one URL (cache key = URL). */
    fun cachedBytes(context: Context, url: String): Long = runCatching {
        get(context).getCachedSpans(url).sumOf { it.length }
    }.getOrDefault(0L)

    fun dataSourceFactory(context: Context): CacheDataSource.Factory {
        val upstream = OkHttpDataSource.Factory(http).setUserAgent(Config.BROWSER_UA)
        return CacheDataSource.Factory()
            .setCache(get(context))
            .setUpstreamDataSourceFactory(upstream)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    }
}
