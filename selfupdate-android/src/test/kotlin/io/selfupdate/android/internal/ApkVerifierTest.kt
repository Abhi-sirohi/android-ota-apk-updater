package io.selfupdate.android.internal

import io.selfupdate.core.UpdateErrorCode
import io.selfupdate.core.UpdateException
import io.selfupdate.core.UpdateInfo
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ApkVerifierTest {
    @get:Rule val folder = TemporaryFolder()
    private lateinit var file: File
    private val installed = facts(code = 1)
    private val info = release(2).build()

    @Before fun createFile() {
        file = folder.newFile().apply { writeText("apk") }
    }

    private fun check(apk: PackageFacts?, info: UpdateInfo = this.info, installed: PackageFacts = this.installed, checksum: Boolean = true) =
        ApkVerifier(FakeInspector(installed, apk), checksum).verify(file, info)

    private fun failure(block: () -> Unit) = assertThrows(UpdateException::class.java) { block() }.error.code

    @Test fun `accepts the described release`() = check(facts())

    @Test fun `compares the SHA-256`() {
        check(facts(), info.toBuilder().setSha256(sha256("apk".toByteArray()).uppercase()).build())
        val wrong = info.toBuilder().setSha256("0".repeat(64)).build()
        assertEquals(UpdateErrorCode.CHECKSUM_MISMATCH, failure { check(facts(), wrong) })
        check(facts(), wrong, checksum = false)
    }

    @Test fun `computes a known digest`() {
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", sha256("abc".toByteArray()))
        assertEquals(sha256("apk".toByteArray()), sha256(file))
    }

    @Test fun `rejects unreadable, foreign and unexpected packages`() {
        assertEquals(UpdateErrorCode.INVALID_APK, failure { check(null) })
        assertEquals(UpdateErrorCode.APP_ID_MISMATCH, failure { check(facts(name = "com.other")) })
        assertEquals(UpdateErrorCode.VERSION_MISMATCH, failure { check(facts(code = 3)) })
    }

    @Test fun `follows Android's signer rules`() {
        assertEquals(UpdateErrorCode.SIGNATURE_MISMATCH, failure { check(facts(signers = setOf("b"))) })
        // Key rotation: the new certificate's lineage contains the installed one.
        check(facts(signers = setOf("b"), history = setOf("a", "b")))
        // The reverse is a rollback to an old key.
        val rotated = facts(code = 1, signers = setOf("b"), history = setOf("a", "b"))
        assertEquals(UpdateErrorCode.SIGNATURE_MISMATCH, failure { check(facts(), installed = rotated) })
        // Multiple signers must match exactly.
        val two = facts(code = 1, signers = setOf("a", "b"))
        check(facts(signers = setOf("b", "a")), installed = two)
        assertEquals(UpdateErrorCode.SIGNATURE_MISMATCH, failure { check(facts(), installed = two) })
        assertEquals(UpdateErrorCode.SIGNATURE_MISMATCH, failure { check(facts(signers = setOf("a", "b"))) })
    }

    @Test fun `stage replaces old files and rejects a wrong size`() {
        val stage = ApkStage(folder.newFolder())
        stage.write("old".byteInputStream(), release(1).build())
        stage.write("new".byteInputStream(), info)
        assertFalse(stage.file(release(1).build()).exists())
        assertEquals("new", stage.file(info).readText())
        val sized = info.toBuilder().setFileSize(99).build()
        assertEquals(UpdateErrorCode.DOWNLOAD_FAILED, failure { stage.write("new".byteInputStream(), sized) })
        assertFalse(stage.file(info).exists())
    }
}
