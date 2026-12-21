package org.mtransit.android.commons.provider

import android.content.Context
import android.content.res.Resources
import android.database.sqlite.SQLiteDatabase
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
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.spy
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.mtransit.android.commons.provider.gtfs.GTFSProviderDbHelper
import org.mtransit.android.commons.provider.gtfs.GTFSStaticDb
import org.mtransit.commons.GTFSCommons
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

private const val TIMEOUT_SECONDS = 5L
private const val JOIN_TIMEOUT_MS = 5000L
private const val INIT_DELAY_MS = 50L
private const val BLOCKED_WAIT_MS = 150L
private const val TEST_STOP_ID = 1
private const val TEST_ROUTE_ID = 42L
private const val LEGACY_RAW_RES_ID = 123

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
    fun `onCurrentNextDataChange blocks new helper and getReadDB until deleteDb completes`() {
        val closeStarted = CountDownLatch(1)
        val allowCloseFinish = CountDownLatch(1)
        val deleteStarted = CountDownLatch(1)
        val allowDeleteFinish = CountDownLatch(1)
        val secondHelperCreated = CountDownLatch(1)
        val readDbFinished = CountDownLatch(1)
        val deleteCompleted = AtomicBoolean(false)
        val createSecondHelper = AtomicBoolean(false)
        val readDbResult = AtomicReference<SQLiteDatabase>()
        val error = AtomicReference<Throwable>()

        val resources = context.resources
        val deleteContext = mock<Context>()
        whenever(deleteContext.applicationContext).thenReturn(deleteContext)
        whenever(deleteContext.resources).thenReturn(resources)
        whenever(deleteContext.databaseList()).thenReturn(arrayOf(GTFSProviderDbHelper.DB_NAME))
        doAnswer {
            deleteStarted.countDown()
            assertTrue(allowDeleteFinish.await(TIMEOUT_SECONDS, TimeUnit.SECONDS))
            deleteCompleted.set(true)
            true
        }.whenever(deleteContext).deleteDatabase(GTFSProviderDbHelper.DB_NAME)

        val expectedDb = mock<SQLiteDatabase>()
        val provider = spy(GTFSProvider())
        doReturn(deleteContext).whenever(provider).requireContextCompat()
        doAnswer { invocation ->
            val ctx = invocation.getArgument<Context>(0)
            if (createSecondHelper.get()) {
                secondHelperCreated.countDown()
                object : GTFSProviderDbHelper(ctx) {
                    override fun getReadableDatabase(): SQLiteDatabase {
                        assertTrue(deleteCompleted.get())
                        return expectedDb
                    }
                }
            } else {
                object : GTFSProviderDbHelper(ctx) {
                    @Synchronized
                    override fun close() {
                        closeStarted.countDown()
                        assertTrue(allowCloseFinish.await(TIMEOUT_SECONDS, TimeUnit.SECONDS))
                        super.close()
                    }
                }
            }
        }.whenever(provider).getNewDbHelper(any())

        val firstHelper = provider.getDBHelper(deleteContext)
        createSecondHelper.set(true)

        val resetThread = startThread(error) {
            GTFSProvider.onCurrentNextDataChange(deleteContext)
        }
        assertTrue(closeStarted.await(TIMEOUT_SECONDS, TimeUnit.SECONDS))

        val readerThread = startThread(error) {
            readDbResult.set(provider.readDB)
            readDbFinished.countDown()
        }

        assertFalse(secondHelperCreated.await(BLOCKED_WAIT_MS, TimeUnit.MILLISECONDS))
        assertEquals(1L, readDbFinished.count)

        allowCloseFinish.countDown()
        assertTrue(deleteStarted.await(TIMEOUT_SECONDS, TimeUnit.SECONDS))

        assertFalse(secondHelperCreated.await(BLOCKED_WAIT_MS, TimeUnit.MILLISECONDS))
        assertEquals(1L, readDbFinished.count)

        allowDeleteFinish.countDown()
        resetThread.join(JOIN_TIMEOUT_MS)
        readerThread.join(JOIN_TIMEOUT_MS)

        assertFalse(resetThread.isAlive)
        assertFalse(readerThread.isAlive)
        assertNull(error.get())
        assertTrue(deleteCompleted.get())
        assertEquals(0L, readDbFinished.count)
        assertSame(expectedDb, readDbResult.get())
        assertNotSame(firstHelper, provider.getDBHelper(deleteContext))
    }

    @Test
    fun `onCurrentNextDataChange serializes overlapping resets so deleteDb waits for close`() {
        val closeStarted = CountDownLatch(1)
        val allowCloseFinish = CountDownLatch(1)
        val secondResetStarted = CountDownLatch(1)
        val deleteStarted = CountDownLatch(1)
        val secondDeleteStarted = CountDownLatch(1)
        val allowSecondDeleteFinish = CountDownLatch(1)
        val helperReady = CountDownLatch(1)
        val closeCompleted = AtomicBoolean(false)
        val createSecondHelper = AtomicBoolean(false)
        val deleteCount = AtomicInteger(0)
        val events = Collections.synchronizedList(mutableListOf<String>())
        val thirdThreadHelper = AtomicReference<GTFSProviderDbHelper>()
        val error = AtomicReference<Throwable>()

        val resources = context.resources
        val deleteContext = mock<Context>()
        whenever(deleteContext.applicationContext).thenReturn(deleteContext)
        whenever(deleteContext.resources).thenReturn(resources)
        whenever(deleteContext.databaseList()).thenReturn(arrayOf(GTFSProviderDbHelper.DB_NAME))
        doAnswer {
            assertTrue(closeCompleted.get())
            val callNumber = deleteCount.incrementAndGet()
            events.add("delete-$callNumber")
            if (callNumber == 1) deleteStarted.countDown()
            if (callNumber == 2) {
                secondDeleteStarted.countDown()
                assertTrue(allowSecondDeleteFinish.await(TIMEOUT_SECONDS, TimeUnit.SECONDS))
            }
            true
        }.whenever(deleteContext).deleteDatabase(GTFSProviderDbHelper.DB_NAME)

        val provider = spy(GTFSProvider())
        doAnswer { invocation ->
            val ctx = invocation.getArgument<Context>(0)
            if (createSecondHelper.get()) {
                events.add("new-helper")
                GTFSProviderDbHelper(ctx)
            } else {
                object : GTFSProviderDbHelper(ctx) {
                    @Synchronized
                    override fun close() {
                        closeStarted.countDown()
                        assertTrue(allowCloseFinish.await(TIMEOUT_SECONDS, TimeUnit.SECONDS))
                        super.close()
                        closeCompleted.set(true)
                        events.add("close-end")
                    }
                }
            }
        }.whenever(provider).getNewDbHelper(any())

        val firstHelper = provider.getDBHelper(deleteContext)
        createSecondHelper.set(true)
        val t1 = startThread(error) { GTFSProvider.onCurrentNextDataChange(deleteContext) }
        assertTrue(closeStarted.await(TIMEOUT_SECONDS, TimeUnit.SECONDS))
        val t2 = startThread(error) {
            secondResetStarted.countDown()
            GTFSProvider.onCurrentNextDataChange(deleteContext)
        }
        assertTrue(secondResetStarted.await(TIMEOUT_SECONDS, TimeUnit.SECONDS))
        assertFalse(deleteStarted.await(BLOCKED_WAIT_MS, TimeUnit.MILLISECONDS))
        assertTrue(t2.isAlive)
        assertEquals(0, deleteCount.get())
        val t3 = startThread(error) {
            thirdThreadHelper.set(provider.getDBHelper(deleteContext))
            helperReady.countDown()
        }
        assertFalse(helperReady.await(BLOCKED_WAIT_MS, TimeUnit.MILLISECONDS))
        allowCloseFinish.countDown()
        assertTrue(secondDeleteStarted.await(TIMEOUT_SECONDS, TimeUnit.SECONDS))
        t1.join(JOIN_TIMEOUT_MS)
        assertFalse(t1.isAlive)
        assertFalse(helperReady.await(BLOCKED_WAIT_MS, TimeUnit.MILLISECONDS))
        allowSecondDeleteFinish.countDown()
        t2.join(JOIN_TIMEOUT_MS)
        t3.join(JOIN_TIMEOUT_MS)
        assertFalse(t2.isAlive)
        assertFalse(t3.isAlive)
        assertNull(error.get())
        assertEquals(listOf("close-end", "delete-1", "delete-2", "new-helper"), events)
        assertNotNull(thirdThreadHelper.get())
        assertNotSame(firstHelper, thirdThreadHelper.get())
    }

    @Test
    fun `onCurrentNextDataChange unblocks waiting callers when close throws`() {
        val closeStarted = CountDownLatch(1)
        val allowCloseFinish = CountDownLatch(1)
        val helperReady = CountDownLatch(1)
        val createSecondHelper = AtomicBoolean(false)
        val closeException = AtomicReference<Throwable>()
        val secondThreadHelper = AtomicReference<GTFSProviderDbHelper>()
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
                        closeStarted.countDown()
                        assertTrue(allowCloseFinish.await(TIMEOUT_SECONDS, TimeUnit.SECONDS))
                        error("close failed")
                    }
                }
            }
        }.whenever(provider).getNewDbHelper(any())

        val firstHelper = provider.getDBHelper(context)
        createSecondHelper.set(true)

        val t1 = startThread(error) {
            try {
                GTFSProvider.onCurrentNextDataChange(context)
            } catch (e: IllegalStateException) {
                closeException.set(e)
            }
        }
        assertTrue(closeStarted.await(TIMEOUT_SECONDS, TimeUnit.SECONDS))

        val t2 = startThread(error) {
            secondThreadHelper.set(provider.getDBHelper(context))
            helperReady.countDown()
        }
        assertFalse(helperReady.await(BLOCKED_WAIT_MS, TimeUnit.MILLISECONDS))

        allowCloseFinish.countDown()
        t1.join(JOIN_TIMEOUT_MS)
        t2.join(JOIN_TIMEOUT_MS)

        assertFalse(t1.isAlive)
        assertFalse(t2.isAlive)
        assertNull(error.get())
        assertNotNull(closeException.get())
        assertNotNull(secondThreadHelper.get())
        assertNotSame(firstHelper, secondThreadHelper.get())
    }

    @Test
    fun `getScheduleStopInputStream skips static DB and uses legacy raw resource when deployment failed`() {
        val resources = context.resources
        whenever(context.packageName).thenReturn("org.mtransit.test")
        whenever(resources.getIdentifier("legacy_stop", "raw", "org.mtransit.test")).thenReturn(LEGACY_RAW_RES_ID)
        whenever(resources.openRawResource(LEGACY_RAW_RES_ID)).thenReturn("legacy-stop".byteInputStream())

        val provider = spy(GTFSProvider())
        doReturn(context).whenever(provider).requireContextCompat()
        doAnswer { invocation ->
            object : GTFSProviderDbHelper(invocation.getArgument(0)) {
                override fun isStaticDbDeployed(): Boolean = false

                override fun getReadableDatabase(): SQLiteDatabase {
                    throw AssertionError("getReadableDatabase should not be called when static DB deployment failed")
                }
            }
        }.whenever(provider).getNewDbHelper(any())

        val result = provider.getScheduleStopInputStream(TEST_STOP_ID, "legacy_stop")
            ?.bufferedReader()
            ?.readText()

        assertEquals("legacy-stop", result)
    }

    @Test
    fun `getFrequencyRouteInputStream skips static DB and uses legacy raw resource when deployment failed`() {
        val resources = context.resources
        whenever(context.packageName).thenReturn("org.mtransit.test")
        whenever(resources.getIdentifier("legacy_freq", "raw", "org.mtransit.test")).thenReturn(LEGACY_RAW_RES_ID)
        whenever(resources.openRawResource(LEGACY_RAW_RES_ID)).thenReturn("legacy-freq".byteInputStream())

        val provider = spy(GTFSProvider())
        doReturn(context).whenever(provider).requireContextCompat()
        doAnswer { invocation ->
            object : GTFSProviderDbHelper(invocation.getArgument(0)) {
                override fun isStaticDbDeployed(): Boolean = false

                override fun getReadableDatabase(): SQLiteDatabase {
                    throw AssertionError("getReadableDatabase should not be called when static DB deployment failed")
                }
            }
        }.whenever(provider).getNewDbHelper(any())

        val result = provider.getFrequencyRouteInputStream(TEST_ROUTE_ID, "legacy_freq")
            ?.bufferedReader()
            ?.readText()

        assertEquals("legacy-freq", result)
    }

    @Test
    fun `getScheduleStopInputStream reads static DB when deployment succeeded`() {
        val db = mock<SQLiteDatabase>()
        val provider = spy(GTFSProvider())
        doReturn(context).whenever(provider).requireContextCompat()
        doAnswer { invocation ->
            object : GTFSProviderDbHelper(invocation.getArgument(0)) {
                override fun isStaticDbDeployed(): Boolean = true

                override fun getReadableDatabase(): SQLiteDatabase = db
            }
        }.whenever(provider).getNewDbHelper(any())
        doReturn("static-stop".byteInputStream()).whenever(provider).openStaticPayload(
            db,
            GTFSCommons.T_SCHEDULE_STOP,
            TEST_STOP_ID.toLong(),
        )

        val result = provider.getScheduleStopInputStream(TEST_STOP_ID, "legacy_stop")
            ?.bufferedReader()
            ?.readText()

        assertEquals("static-stop", result)
        verify(provider).openStaticPayload(db, GTFSCommons.T_SCHEDULE_STOP, TEST_STOP_ID.toLong())
    }

    @Test
    fun `getFrequencyRouteInputStream reads static DB when deployment succeeded`() {
        val db = mock<SQLiteDatabase>()
        val provider = spy(GTFSProvider())
        doReturn(context).whenever(provider).requireContextCompat()
        doAnswer { invocation ->
            object : GTFSProviderDbHelper(invocation.getArgument(0)) {
                override fun isStaticDbDeployed(): Boolean = true

                override fun getReadableDatabase(): SQLiteDatabase = db
            }
        }.whenever(provider).getNewDbHelper(any())
        doReturn("static-freq".byteInputStream()).whenever(provider).openStaticPayload(
            db,
            GTFSCommons.T_FREQUENCY_ROUTE,
            TEST_ROUTE_ID,
        )

        val result = provider.getFrequencyRouteInputStream(TEST_ROUTE_ID, "legacy_freq")
            ?.bufferedReader()
            ?.readText()

        assertEquals("static-freq", result)
        verify(provider).openStaticPayload(db, GTFSCommons.T_FREQUENCY_ROUTE, TEST_ROUTE_ID)
    }

    @Test
    fun `getReadDB retries with fresh helper when current helper is retired during deployment`() {
        val deployStarted = CountDownLatch(1)
        val allowDeployFinish = CountDownLatch(1)
        val stalePublished = AtomicBoolean(false)
        val createSecondHelper = AtomicBoolean(false)
        val readDbResult = AtomicReference<SQLiteDatabase>()
        val error = AtomicReference<Throwable>()

        val resources = context.resources
        val deleteContext = mock<Context>()
        whenever(deleteContext.applicationContext).thenReturn(deleteContext)
        whenever(deleteContext.resources).thenReturn(resources)
        whenever(deleteContext.databaseList()).thenReturn(emptyArray())

        val expectedDb = mock<SQLiteDatabase>()
        lateinit var firstHelper: GTFSProviderDbHelper
        val provider = spy(GTFSProvider())
        doReturn(deleteContext).whenever(provider).requireContextCompat()
        doAnswer { invocation ->
            val ctx = invocation.getArgument<Context>(0)
            if (createSecondHelper.get()) {
                object : GTFSProviderDbHelper(ctx) {
                    override fun deployStaticDb(): Boolean = true
                    override fun getReadableDatabase(): SQLiteDatabase = expectedDb
                }
            } else {
                firstHelper = object : GTFSProviderDbHelper(ctx) {
                    override fun deployStaticDb(): Boolean {
                        deployStarted.countDown()
                        assertTrue(allowDeployFinish.await(TIMEOUT_SECONDS, TimeUnit.SECONDS))
                        return GTFSStaticDb.publishTargetDbIfValid({ !isRetired }) {
                            stalePublished.set(true)
                        }
                    }
                }
                firstHelper
            }
        }.whenever(provider).getNewDbHelper(any())

        val readerThread = startThread(error) { readDbResult.set(provider.readDB) }
        assertTrue(deployStarted.await(TIMEOUT_SECONDS, TimeUnit.SECONDS))
        createSecondHelper.set(true)

        val resetThread = startThread(error) { GTFSProvider.onCurrentNextDataChange(deleteContext) }
        resetThread.join(JOIN_TIMEOUT_MS)
        assertFalse(resetThread.isAlive)

        allowDeployFinish.countDown()
        readerThread.join(JOIN_TIMEOUT_MS)

        assertFalse(readerThread.isAlive)
        assertNull(error.get())
        assertFalse(stalePublished.get())
        assertSame(expectedDb, readDbResult.get())
        assertTrue(firstHelper.isRetired)
    }

    private fun startThread(
        error: AtomicReference<Throwable>,
        block: () -> Unit,
    ): Thread = Thread { block() }.apply {
        setUncaughtExceptionHandler { _, t -> error.compareAndSet(null, t) }
        start()
    }
}
