package io.selfupdate.android.internal

import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class UpdateStoreTest {
    @get:Rule val folder = TemporaryFolder()

    /** Re-initializing the SDK opens the file again while the previous engine may still be saving. */
    @Test fun `opening the file does not lose a write in progress`() {
        val file = File(folder.root, "state")
        val writer = UpdateStore(file)
        writer.ignoredVersion = 0
        val writing = AtomicBoolean(true)
        val reader = thread { while (writing.get()) UpdateStore(file).ignoredVersion }
        try {
            for (version in 1L..500L) {
                writer.ignoredVersion = version
                assertEquals(version, UpdateStore(file).ignoredVersion)
            }
        } finally {
            writing.set(false)
            reader.join()
        }
    }
}
