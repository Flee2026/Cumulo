package cumulo.ui

import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class ImportStagingTest {
    private fun withStore(block: (ImportStaging, File) -> Unit) {
        val root = Files.createTempDirectory("cumulo-import-test").toFile()
        try { block(ImportStaging(File(root, "import-staging"), 16), root) }
        finally { root.deleteRecursively() }
    }

    @Test fun completedCopySurvivesRecreationAndOnlyActiveCopyIsRetained() = withStore { store, root ->
        val active = store.stage(ByteArrayInputStream("document".toByteArray()))
        val orphan = store.stage(ByteArrayInputStream("old".toByteArray()))
        val recreated = ImportStaging(File(root, "import-staging"), 16)
        recreated.cleanOrphans(active)
        assertEquals("document", active.readText())
        assertFalse(orphan.exists())
        recreated.remove(active)
        assertFalse(active.exists())
    }

    @Test fun oversizedAndInterruptedCopiesLeaveNoPendingFile() = withStore { store, root ->
        assertTrue(runCatching { store.stage(ByteArrayInputStream(ByteArray(17))) }.isFailure)
        val broken = object : InputStream() { override fun read(): Int = throw IOException("revoked") }
        assertTrue(runCatching { store.stage(broken) }.isFailure)
        assertTrue(File(root, "import-staging").listFiles().orEmpty().isEmpty())
    }

    @Test fun exactLimitIsAcceptedAndExternalSourceCannotBeDeleted() = withStore { store, root ->
        val external = File(root, "source.import").apply { writeText("source") }
        val staged = store.stage(ByteArrayInputStream(ByteArray(16)))
        assertEquals(16L, staged.length())
        store.remove(external)
        assertTrue(external.exists())
    }

    @Test fun cancellationDuringCopyCannotLeaveAnUnclaimedCompletedFile() = withStore { store, root ->
        runBlocking {
            val copying = CountDownLatch(1)
            val release = CountDownLatch(1)
            var delivered = false
            val input = object : ByteArrayInputStream("document".toByteArray()) {
                override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                    val count = super.read(buffer, offset, length)
                    if (count < 0) {
                        copying.countDown()
                        check(release.await(5, TimeUnit.SECONDS))
                    }
                    return count
                }
            }
            val job = launch(Dispatchers.Default) { stageImport(store, { input }) { delivered = true } }
            assertTrue(copying.await(5, TimeUnit.SECONDS))
            job.cancel()
            release.countDown()
            job.cancelAndJoin()
            assertFalse(delivered)
            assertTrue(File(root, "import-staging").listFiles().orEmpty().isEmpty())
        }
    }
}
