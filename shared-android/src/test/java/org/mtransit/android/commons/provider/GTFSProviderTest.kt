package org.mtransit.android.commons.provider

import android.content.Context
import android.content.res.Resources
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.mock
import org.mockito.kotlin.spy
import org.mockito.kotlin.whenever
import org.mtransit.android.commons.provider.gtfs.GTFSProviderDbHelper
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

private const val TIMEOUT_SECONDS = 5L
private const val JOIN_TIMEOUT_MS = 5000L
private const val INIT_DELAY_MS = 50L

class GTFSProviderTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        val resources = mock<Resources>()
        whenever(resources.getInteger(any())).thenReturn(1)
        context = mock<Context>()
        whenever(context.applicationContext).thenReturn(context)
        whenever(context.resources).thenReturn(resources)
        whenever(context.databaseList()).thenReturn(emptyArray())
        GTFSProvider.onCurrentNextDataChange(context)
    }

    @After
    fun tearDown() {
        GTFSProvider.onCurrentNextDataChange(context)
    }

    @Test
    fun `getDBHelper concurrent initial requests publish single shared helper`() {
        val createdCount = AtomicInteger(0)
        val provider = spy(GTFSProvider())
        doAnswer { invocation ->
            val ctx = invocation.getArgument<Context>(0)
            createdCount.incrementAndGet()
            Thread.sleep(INIT_DELAY_MS)
            GTFSProviderDbHelper(ctx)
        }.whenever(provider).getNewDbHelper(any())

        val readyLatch = CountDownLatch(2)
        val startLatch = CountDownLatch(1)
        val helper1 = AtomicReference<GTFSProviderDbHelper>()
        val helper2 = AtomicReference<GTFSProviderDbHelper>()
        val error = AtomicReference<Throwable>()

        val t1 = startThread(error) {
            readyLatch.countDown()
            assertTrue(startLatch.await(TIMEOUT_SECONDS, TimeUnit.SECONDS))
            helper1.set(provider.getDBHelper(context))
        }
        val t2 = startThread(error) {
            readyLatch.countDown()
            assertTrue(startLatch.await(TIMEOUT_SECONDS, TimeUnit.SECONDS))
            helper2.set(provider.getDBHelper(context))
        }

        assertTrue(readyLatch.await(TIMEOUT_SECONDS, TimeUnit.SECONDS))
        startLatch.countDown()
        t1.join(JOIN_TIMEOUT_MS)
        t2.join(JOIN_TIMEOUT_MS)

        assertFalse(t1.isAlive)
        assertFalse(t2.isAlive)
        assertNull(error.get())
        assertNotNull(helper1.get())
        assertSame(helper1.get(), helper2.get())
        assertEquals(1, createdCount.get())
    }

    @Test
    fun `onCurrentNextDataChange detaches helper before closing and allows next helper creation`() {
        val closeCalled = AtomicBoolean(false)
        val createSecondHelper = AtomicBoolean(false)
        val nextHelperFromOtherThread = AtomicReference<GTFSProviderDbHelper>()
        val error = AtomicReference<Throwable>()

        val provider = spy(GTFSProvider())
        doAnswer { invocation ->
            val ctx = invocation.getArgument<Context>(0)
            if (createSecondHelper.get()) {
                GTFSProviderDbHelper(ctx)
            } else {
                object : GTFSProviderDbHelper(ctx) {
                    @Synchronized
                    override fun close() {
                        closeCalled.set(true)
                        val otherThread = startThread(error) {
                            nextHelperFromOtherThread.set(provider.getDBHelper(ctx))
                        }
                        otherThread.join(JOIN_TIMEOUT_MS)
                        assertFalse(otherThread.isAlive)
                        super.close()
                    }
                }
            }
        }.whenever(provider).getNewDbHelper(any())

        val firstHelper = provider.getDBHelper(context)
        createSecondHelper.set(true)

        GTFSProvider.onCurrentNextDataChange(context)

        assertNull(error.get())
        assertTrue(closeCalled.get())
        assertNotNull(nextHelperFromOtherThread.get())
        assertNotSame(firstHelper, nextHelperFromOtherThread.get())
    }

    private fun startThread(
        error: AtomicReference<Throwable>,
        block: () -> Unit,
    ): Thread = Thread { block() }.apply {
        setUncaughtExceptionHandler { _, t -> error.compareAndSet(null, t) }
        start()
    }
}
