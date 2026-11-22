package com.imluckii.watchparty

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import coil3.SingletonImageLoader
import coil3.decode.DataSource
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import com.imluckii.watchparty.images.PosterImageLoader
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PosterImagesTest {
    @Test fun realMetahubImageUsesNetworkThenMemoryAndDiskWithoutRefetch(): Unit = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as WatchPartyApplication
        assertSame(app.imageLoader, SingletonImageLoader.get(app))
        val requests = AtomicInteger()
        val client = app.client.newBuilder().addNetworkInterceptor { chain ->
            requests.incrementAndGet()
            chain.proceed(chain.request())
        }.build()
        val directory = File(app.cacheDir, "poster-test-${UUID.randomUUID()}")
        val loader = PosterImageLoader.create(app, client, directory)
        try {
            val request = ImageRequest.Builder(app)
                .data("https://images.metahub.space/poster/medium/tt33764258/img")
                .size(360, 540)
                .build()
            val first = loader.execute(request)
            assertTrue("Direct metahub load failed: $first", first is SuccessResult)
            first as SuccessResult
            assertEquals(DataSource.NETWORK, first.dataSource)
            assertTrue(first.image.width > 0 && first.image.height > 0)
            val count = requests.get()
            assertTrue(count > 0)

            val second = loader.execute(request) as SuccessResult
            assertEquals(DataSource.MEMORY_CACHE, second.dataSource)
            assertEquals("Memory hit fetched the poster again", count, requests.get())

            loader.memoryCache!!.clear()
            val third = loader.execute(request) as SuccessResult
            assertEquals(DataSource.DISK, third.dataSource)
            assertEquals("Disk hit fetched the poster again", count, requests.get())
            Log.i("WatchPartyPosterTest", "METAHUB_CACHE network=$count memory=${second.dataSource} disk=${third.dataSource} size=${first.image.width}x${first.image.height}")
        } finally {
            loader.shutdown()
            directory.deleteRecursively()
        }
    }
}
