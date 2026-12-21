package org.mtransit.android.commons.provider.gtfs

import android.content.Context
import android.content.res.Resources
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

private const val TIMEOUT_SECONDS = 5L
private const val JOIN_TIMEOUT_MS = 5000L
private const val BLOCKED_WAIT_MS = 150L

class GTFSProviderDbHelperTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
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
