package org.mtransit.android.commons.provider.gtfs

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Resources
import android.database.sqlite.SQLiteDatabase
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.spy
import org.mockito.kotlin.whenever
import org.mtransit.android.commons.R
import org.mtransit.android.commons.provider.GTFSProvider
import org.mtransit.commons.CommonsApp
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

private const val TIMEOUT_SECONDS = 5L
private const val JOIN_TIMEOUT_MS = 5000L
private const val BLOCKED_WAIT_MS = 150L
private const val POLL_INTERVAL_MS = 10L

class GTFSProviderDbHelperTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        GTFSCurrentNextProvider.resetForTesting()
        val resources = mock<Resources>()
        whenever(resources.getInteger(any())).thenReturn(1)
        context = mock<Context>()
        whenever(context.resources).thenReturn(resources)
    }

    @Test
    fun `same helper deployment completes before concurrent openers proceed`() {
        val deployCount = AtomicInteger(0)
        val deployCompleted = AtomicBoolean(false)
        val deployStarted = CountDownLatch(1)
        val allowDeployFinish = CountDownLatch(1)
        val openFinishedLatch = CountDownLatch(2)
        val error = AtomicReference<Throwable>()

        val helper = object : GTFSProviderDbHelper(context) {
            override fun deployStaticDb(): Boolean {
                deployCount.incrementAndGet()
                deployStarted.countDown()
                assertTrue(allowDeployFinish.await(TIMEOUT_SECONDS, TimeUnit.SECONDS))
                deployCompleted.set(true)
                return true
            }
        }

        helper.use { dbHelper ->
            val deployer = startThread(error) {
                dbHelper.readableDatabase
            }
            assertTrue(deployStarted.await(TIMEOUT_SECONDS, TimeUnit.SECONDS))

            val writerOpener = startOpenerThread(error, openFinishedLatch) {
                dbHelper.writableDatabase
                assertTrue(deployCompleted.get())
            }
            val readerOpener = startOpenerThread(error, openFinishedLatch) {
                dbHelper.readableDatabase
                assertTrue(deployCompleted.get())
            }

            assertFalse(openFinishedLatch.await(BLOCKED_WAIT_MS, TimeUnit.MILLISECONDS))
            assertFalse(deployCompleted.get())

            allowDeployFinish.countDown()

            deployer.join(JOIN_TIMEOUT_MS)
            writerOpener.join(JOIN_TIMEOUT_MS)
            readerOpener.join(JOIN_TIMEOUT_MS)

            assertFalse(deployer.isAlive)
            assertFalse(writerOpener.isAlive)
            assertFalse(readerOpener.isAlive)
            assertNull(error.get())
            assertTrue(deployCompleted.get())
            assertEquals(1, deployCount.get())
        }
    }

    @Test
    fun `cross helper close other helper during deployment does not deadlock`() {
        val deploymentLock = Any()
        val h1EnteredDeployment = CountDownLatch(1)
        val h2WaitingForDeployment = CountDownLatch(1)
        val h2Closed = AtomicBoolean(false)
        val h2OpenException = AtomicReference<GTFSProviderDbHelper.RetiredDbHelperException>()
        val error = AtomicReference<Throwable>()

        val h2 = object : GTFSProviderDbHelper(context) {
            override fun deployStaticDb(): Boolean {
                assertTrue(h1EnteredDeployment.await(TIMEOUT_SECONDS, TimeUnit.SECONDS))
                h2WaitingForDeployment.countDown()
                val h2EnteredDeploymentLock = AtomicBoolean(false)
                synchronized(deploymentLock) {
                    h2EnteredDeploymentLock.set(true)
                }
                assertTrue(h2EnteredDeploymentLock.get())
                return true
            }

            @Synchronized
            override fun close() {
                h2Closed.set(true)
                super.close()
            }
        }

        val h1 = object : GTFSProviderDbHelper(context) {
            override fun deployStaticDb(): Boolean {
                synchronized(deploymentLock) {
                    h1EnteredDeployment.countDown()
                    assertTrue(h2WaitingForDeployment.await(TIMEOUT_SECONDS, TimeUnit.SECONDS))
                    h2.close()
                }
                return true
            }

            @Synchronized
            override fun close() {
                super.close()
            }
        }

        h2.use { secondHelper ->
            h1.use { firstHelper ->
                val threadA = startThread(error) {
                    firstHelper.readableDatabase
                }
                val threadB = startThread(error) {
                    try {
                        secondHelper.readableDatabase
                    } catch (e: GTFSProviderDbHelper.RetiredDbHelperException) {
                        h2OpenException.set(e)
                    }
                }

                threadA.join(JOIN_TIMEOUT_MS)
                threadB.join(JOIN_TIMEOUT_MS)

                assertFalse(threadA.isAlive)
                assertFalse(threadB.isAlive)
                assertNull(error.get())
                assertTrue(h2Closed.get())
                assertNotNull(h2OpenException.get())
            }
        }
    }

    @Test
    fun `reset invalidation during deployment prevents retired helper from publishing or opening`() {
        val deployCount = AtomicInteger(0)
        val deployStarted = CountDownLatch(1)
        val allowDeployFinish = CountDownLatch(1)
        val published = AtomicBoolean(false)
        val openException = AtomicReference<GTFSProviderDbHelper.RetiredDbHelperException>()
        val error = AtomicReference<Throwable>()

        val helper = object : GTFSProviderDbHelper(context) {
            override fun deployStaticDb(): Boolean {
                deployCount.incrementAndGet()
                deployStarted.countDown()
                assertTrue(allowDeployFinish.await(TIMEOUT_SECONDS, TimeUnit.SECONDS))
                return GTFSStaticDb.publishTargetDbIfValid({ !isRetired }) {
                    published.set(true)
                }
            }
        }

        val threadA = startThread(error) {
            try {
                helper.readableDatabase
            } catch (e: GTFSProviderDbHelper.RetiredDbHelperException) {
                openException.set(e)
            }
        }
        assertTrue(deployStarted.await(TIMEOUT_SECONDS, TimeUnit.SECONDS))

        GTFSStaticDb.invalidateForReset(helper, true)
        helper.close()
        allowDeployFinish.countDown()

        threadA.join(JOIN_TIMEOUT_MS)
        assertFalse(threadA.isAlive)
        assertNull(error.get())
        assertFalse(published.get())
        assertNotNull(openException.get())
        assertThrows(GTFSProviderDbHelper.RetiredDbHelperException::class.java) { helper.readableDatabase }
        assertThrows(GTFSProviderDbHelper.RetiredDbHelperException::class.java) { helper.writableDatabase }
        assertThrows(GTFSProviderDbHelper.RetiredDbHelperException::class.java) { helper.isStaticDbDeployed }
        assertEquals(1, deployCount.get())
    }

    @Test
    fun `retired helper refuses to open after deployment already completed`() {
        val deployCount = AtomicInteger(0)
        val helper = object : GTFSProviderDbHelper(context) {
            override fun deployStaticDb(): Boolean {
                deployCount.incrementAndGet()
                return true
            }
        }

        helper.use { dbHelper ->
            assertTrue(dbHelper.isStaticDbDeployed)
            GTFSStaticDb.invalidateForReset(dbHelper, true)
            assertThrows(GTFSProviderDbHelper.RetiredDbHelperException::class.java) { dbHelper.readableDatabase }
            assertThrows(GTFSProviderDbHelper.RetiredDbHelperException::class.java) { dbHelper.writableDatabase }
            assertThrows(GTFSProviderDbHelper.RetiredDbHelperException::class.java) { dbHelper.isStaticDbDeployed }
            assertEquals(1, deployCount.get())
        }
    }

    @Test
    fun `isStaticDbDeployed retains false when deployment fails`() {
        val deployCount = AtomicInteger(0)
        val helper = object : GTFSProviderDbHelper(context) {
            override fun deployStaticDb(): Boolean {
                deployCount.incrementAndGet()
                return false
            }
        }

        helper.use { dbHelper ->
            assertFalse(dbHelper.isStaticDbDeployed)
            assertFalse(dbHelper.isStaticDbDeployed)
            assertEquals(1, deployCount.get())
        }
    }

    @Test
    fun `isStaticDbDeployed retains true when deployment succeeds`() {
        val deployCount = AtomicInteger(0)
        val helper = object : GTFSProviderDbHelper(context) {
            override fun deployStaticDb(): Boolean {
                deployCount.incrementAndGet()
                return true
            }
        }

        helper.use { dbHelper ->
            assertTrue(dbHelper.isStaticDbDeployed)
            assertTrue(dbHelper.isStaticDbDeployed)
            assertEquals(1, deployCount.get())
        }
    }

    @Test
    fun `legacy initialization during concurrent current-to-next reset does not deadlock`() {
        val initStarted = CountDownLatch(1)
        val allowInitContinue = CountDownLatch(1)
        val deleteStarted = CountDownLatch(1)
        val initFinished = AtomicBoolean(false)
        val createSecondHelper = AtomicBoolean(false)
        val routeFiles = AtomicReference<IntArray>()
        val readDbResult = AtomicReference<SQLiteDatabase>()
        val error = AtomicReference<Throwable>()
        val editor = mock<SharedPreferences.Editor>()
        whenever(editor.putString(any(), any())).thenReturn(editor)
        val prefs = mock<SharedPreferences>()
        whenever(prefs.getString(any(), any())).thenReturn("current")
        whenever(prefs.edit()).thenReturn(editor)
        val resources = mock<Resources>()
        whenever(resources.getInteger(any())).thenReturn(1)
        whenever(resources.getString(any())).thenReturn("org.mtransit.test.authority")
        val resetContext = mock<Context>()
        whenever(resetContext.applicationContext).thenReturn(resetContext)
        whenever(resetContext.packageName).thenReturn("org.mtransit.test")
        whenever(resetContext.resources).thenReturn(resources)
        whenever(resetContext.getSharedPreferences(any(), any())).thenReturn(prefs)
        whenever(resetContext.databaseList()).thenReturn(arrayOf(GTFSProviderDbHelper.DB_NAME))
        doAnswer {
            assertTrue(initFinished.get())
            deleteStarted.countDown()
            true
        }.whenever(resetContext).deleteDatabase(GTFSProviderDbHelper.DB_NAME)
        val previousIsAndroid = CommonsApp.isAndroid
        try {
            val expectedNextDb = mock<SQLiteDatabase>()
            lateinit var firstHelper: GTFSProviderDbHelper
            val provider = spy(GTFSProvider())
            doReturn(resetContext).whenever(provider).requireContextCompat()
            doAnswer { invocation ->
                val ctx = invocation.getArgument<Context>(0)
                if (createSecondHelper.get()) {
                    object : GTFSProviderDbHelper(ctx) {
                        override fun deployStaticDb(): Boolean = true
                        override fun getReadableDatabase(): SQLiteDatabase = expectedNextDb
                    }
                } else {
                    firstHelper = object : GTFSProviderDbHelper(ctx) {
                        override fun deployStaticDb(): Boolean = false
                        override fun resolveCurrentNextDataForInit(): Boolean = false
                        override fun openReadableDatabaseLocked(): SQLiteDatabase {
                            initStarted.countDown()
                            assertTrue(allowInitContinue.await(TIMEOUT_SECONDS, TimeUnit.SECONDS))
                            routeFiles.set(getRouteFiles())
                            initFinished.set(true)
                            return mock()
                        }
                    }
                    firstHelper
                }
            }.whenever(provider).getNewDbHelper(any())
            val readerThread = startThread(error) { readDbResult.set(provider.readDB) }
            assertTrue(initStarted.await(TIMEOUT_SECONDS, TimeUnit.SECONDS))
            createSecondHelper.set(true)
            val resetThread = startThread(error) { GTFSProvider.onCurrentNextDataChange(resetContext) }
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_SECONDS)
            while (!firstHelper.isRetired && System.nanoTime() < deadline) Thread.sleep(POLL_INTERVAL_MS)
            assertTrue(firstHelper.isRetired)
            assertFalse(deleteStarted.await(BLOCKED_WAIT_MS, TimeUnit.MILLISECONDS))
            assertTrue(resetThread.isAlive)
            allowInitContinue.countDown()
            resetThread.join(JOIN_TIMEOUT_MS)
            readerThread.join(JOIN_TIMEOUT_MS)
            assertFalse(resetThread.isAlive)
            assertFalse(readerThread.isAlive)
            assertNull(error.get())
            assertEquals(0L, deleteStarted.count)
            assertArrayEquals(intArrayOf(R.raw.current_gtfs_rts_routes), routeFiles.get())
            assertSame(expectedNextDb, readDbResult.get())
        } finally {
            GTFSProvider.onCurrentNextDataChange(resetContext)
            GTFSCurrentNextProvider.resetForTesting()
            CommonsApp.isAndroid = previousIsAndroid
        }
    }

    @Test
    fun `current-to-next transition resolves outside helper monitor before opening legacy database`() {
        val openedRetiredHelper = AtomicBoolean(false)
        val createSecondHelper = AtomicBoolean(false)
        val routeFiles = AtomicReference<IntArray>()
        val editor = mock<SharedPreferences.Editor>()
        whenever(editor.putString(any(), any())).thenReturn(editor)
        val prefs = mock<SharedPreferences>()
        whenever(prefs.getString(any(), any())).thenReturn("current")
        whenever(prefs.edit()).thenReturn(editor)
        val resources = mock<Resources>()
        whenever(resources.getInteger(any())).thenReturn(1)
        whenever(resources.getString(any())).thenReturn("org.mtransit.test.authority")
        val resetContext = mock<Context>()
        whenever(resetContext.applicationContext).thenReturn(resetContext)
        whenever(resetContext.packageName).thenReturn("org.mtransit.test")
        whenever(resetContext.resources).thenReturn(resources)
        whenever(resetContext.getSharedPreferences(any(), any())).thenReturn(prefs)
        whenever(resetContext.databaseList()).thenReturn(emptyArray())
        val previousIsAndroid = CommonsApp.isAndroid
        try {
            val expectedNextDb = mock<SQLiteDatabase>()
            lateinit var firstHelper: GTFSProviderDbHelper
            val provider = spy(GTFSProvider())
            doReturn(resetContext).whenever(provider).requireContextCompat()
            doAnswer { invocation ->
                val ctx = invocation.getArgument<Context>(0)
                if (createSecondHelper.get()) {
                    object : GTFSProviderDbHelper(ctx) {
                        override fun deployStaticDb(): Boolean = false
                        override fun openReadableDatabaseLocked(): SQLiteDatabase {
                            routeFiles.set(getRouteFiles())
                            return expectedNextDb
                        }
                    }
                } else {
                    createSecondHelper.set(true)
                    firstHelper = object : GTFSProviderDbHelper(ctx) {
                        override fun deployStaticDb(): Boolean = false
                        override fun openReadableDatabaseLocked(): SQLiteDatabase {
                            openedRetiredHelper.set(true)
                            return mock()
                        }
                    }
                    firstHelper
                }
            }.whenever(provider).getNewDbHelper(any())
            val result = provider.readDB
            assertFalse(openedRetiredHelper.get())
            assertTrue(firstHelper.isRetired)
            assertSame(expectedNextDb, result)
            assertArrayEquals(intArrayOf(R.raw.next_gtfs_rts_routes), routeFiles.get())
        } finally {
            GTFSProvider.onCurrentNextDataChange(resetContext)
            GTFSCurrentNextProvider.resetForTesting()
            CommonsApp.isAndroid = previousIsAndroid
        }
    }

    private fun startThread(
        error: AtomicReference<Throwable>,
        block: () -> Unit,
    ): Thread = Thread { block() }.apply {
        setUncaughtExceptionHandler { _, t -> error.compareAndSet(null, t) }
        start()
    }

    private fun startOpenerThread(
        error: AtomicReference<Throwable>,
        finishedLatch: CountDownLatch,
        block: () -> Unit,
    ): Thread = startThread(error) {
        try {
            block()
        } finally {
            finishedLatch.countDown()
        }
    }
}
