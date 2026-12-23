package io.selfupdate.core

import io.selfupdate.core.internal.UpdateStateMachine
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PolicyAndModelTest {
    private fun release(code: Long, mandatory: Boolean = false, min: Long? = null) = UpdateInfo.Builder()
        .setVersionCode(code).setVersionName("0.0.1").setDownloadUrl("https://example.com/a.apk")
        .setMandatory(mandatory).setMinSupportedVersion(min).build()

    @Test fun `compares version codes only`() {
        assertTrue(UpdatePolicy.isUpdateAvailable(14, release(15)))
        assertFalse(UpdatePolicy.isUpdateAvailable(15, release(15)))
        assertFalse(UpdatePolicy.isUpdateAvailable(16, release(15)))
        assertTrue(UpdatePolicy.isUpdateAvailable(Int.MAX_VALUE.toLong(), release(Int.MAX_VALUE + 1L)))
        assertThrows(IllegalArgumentException::class.java) { UpdatePolicy.isUpdateAvailable(-1, release(15)) }
    }

    @Test fun `mandatory flag and minimum version make an update compulsory`() {
        assertFalse(UpdatePolicy.isMandatory(14, release(15)))
        assertTrue(UpdatePolicy.isMandatory(14, release(15, mandatory = true)))
        assertTrue(UpdatePolicy.isMandatory(9, release(15, min = 10)))
        assertFalse(UpdatePolicy.isMandatory(10, release(15, min = 10)))
        assertFalse("not newer", UpdatePolicy.isMandatory(15, release(15, mandatory = true, min = 99)))
    }

    @Test fun `evaluate exposes the effective mandatory flag`() {
        val result = UpdatePolicy.evaluate(9, release(15, min = 10)) as UpdateResult.Available
        assertTrue(result.updateInfo.isMandatory)
        assertEquals(UpdateResult.UpToDate, UpdatePolicy.evaluate(15, release(15)))
    }

    @Test fun `progress is a bounded percentage`() {
        assertEquals(-1, UpdateState.percentOf(10, -1))
        assertEquals(0, UpdateState.percentOf(0, 10))
        assertEquals(33, UpdateState.percentOf(1, 3))
        assertEquals(100, UpdateState.percentOf(11, 10))
        assertEquals(50, UpdateState.percentOf(Long.MAX_VALUE / 2, Long.MAX_VALUE))
    }

    @Test fun `backoff doubles up to the maximum`() {
        val policy = RetryPolicy(10, 1_000, 5_000)
        assertEquals(listOf(1_000L, 2_000L, 4_000L, 5_000L), (1..4).map(policy::delayAfterAttempt))
        assertEquals(5_000L, policy.delayAfterAttempt(1_000))
        assertThrows(IllegalArgumentException::class.java) { RetryPolicy(0) }
    }

    @Test fun `configuration validates the URL`() {
        fun build(url: String, http: Boolean = false) =
            SelfUpdateConfig.Builder().setUpdateUrl(url).setAllowInsecureHttp(http).build()
        build("https://example.com/latest")
        build("http://10.0.2.2:8000/latest", http = true)
        for (url in listOf("", "http://example.com", "file:///x", "content://x/y", "/latest", "https://u:p@example.com")) {
            assertThrows(url, IllegalArgumentException::class.java) { build(url) }
        }
    }

    @Test fun `secrets never appear in messages or toString`() {
        val config = SelfUpdateConfig.Builder().setUpdateUrl("https://example.com/?token=s3cret")
            .addHeader("Authorization", "Bearer s3cret").build()
        assertFalse(config.toString().contains("s3cret"))
        val error = assertThrows(IllegalArgumentException::class.java) {
            SelfUpdateConfig.Builder().setUpdateUrl("https://example.com").addHeader("X", "s3cret\n").build()
        }
        assertFalse(error.toString().contains("s3cret"))
        assertFalse(release(1).toBuilder().setDownloadUrl("https://e.com/?sig=s3cret").build().toString().contains("s3cret"))
    }

    @Test fun `requiring a checksum enables verification`() {
        val config = SelfUpdateConfig.Builder().setUpdateUrl("https://example.com")
            .setRequireChecksum(true).setVerifyChecksum(false).build()
        assertTrue(config.isVerifyChecksum)
    }

    @Test fun `state machine rejects impossible transitions`() {
        val machine = UpdateStateMachine()
        val info = release(15)
        assertFalse(machine.transitionTo(UpdateState.Installing(info)))
        assertTrue(machine.transitionTo(UpdateState.Checking))
        assertFalse(machine.transitionTo(UpdateState.Checking))
        assertTrue(machine.transitionTo(UpdateState.UpdateAvailable(info)))
        assertFalse(machine.transitionTo(UpdateState.Verifying(info)))
        assertTrue(machine.transitionTo(UpdateState.DownloadQueued(info)))
        assertTrue(machine.transitionTo(UpdateState.Downloading(info, 1, 2)))
        assertFalse(machine.transitionTo(UpdateState.ReadyToInstall(info)))
        assertTrue(machine.transitionTo(UpdateState.Verifying(info)))
        assertTrue(machine.transitionTo(UpdateState.ReadyToInstall(info)))
        assertEquals(UpdateState.Type.READY_TO_INSTALL, machine.state.value.type)
    }

    @Test fun `only one of many concurrent transitions wins`() {
        repeat(50) {
            val machine = UpdateStateMachine()
            val start = CountDownLatch(1)
            val wins = AtomicInteger()
            val threads = List(8) {
                thread {
                    start.await()
                    if (machine.transitionTo(UpdateState.Checking)) wins.incrementAndGet()
                }
            }
            start.countDown()
            threads.forEach(Thread::join)
            assertEquals(1, wins.get())
        }
    }
}
