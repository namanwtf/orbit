package org.orbitmaps.app.nav

import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * The on-disk parts of the model store that are plain Kotlin (nav/NeuralVoiceStore): readiness from
 * files on disk and the unpack path-safety check. Download and unpack need a device.
 */
class NeuralVoiceStoreTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun store(root: File) = NeuralVoiceStore(root, OkHttpClient())

    @Test
    fun installedOnlyWhenTheRequiredFilesAreOnDisk() {
        val root = tmp.newFolder("voices")
        val s = store(root)
        val model = NeuralVoiceModel.EN_US
        assertFalse(s.isInstalled(model))

        val dir = s.modelDir(model).apply { mkdirs() }
        File(dir, model.modelFile).writeText("weights")
        // Only the weights: still not ready (tokens missing).
        assertFalse(s.isInstalled(model))
        File(dir, model.tokensFile).writeText("tokens")
        assertTrue(s.isInstalled(model))

        // Deleting frees the directory and makes it not-installed again.
        s.delete(model)
        assertFalse(s.isInstalled(model))
    }

    @Test
    fun unpackRejectsPathsThatEscapeTheModelDirectory() {
        val dir = tmp.newFolder("model")
        // A normal entry resolves inside the directory.
        val ok = NeuralVoiceStore.safeChildPath(dir, "espeak-ng-data/en_dict")
        assertTrue(ok!!.path.startsWith(dir.canonicalPath))
        // A directory entry is fine.
        assertTrue(NeuralVoiceStore.safeChildPath(dir, "sub/")!!.path.startsWith(dir.canonicalPath))
        // Zip-slip attempts (climbing out with "..") are rejected.
        assertNull(NeuralVoiceStore.safeChildPath(dir, "../evil"))
        assertNull(NeuralVoiceStore.safeChildPath(dir, "a/../../evil"))
        // An absolute-looking entry is resolved back inside the directory, not out of it.
        assertTrue(NeuralVoiceStore.safeChildPath(dir, "/etc/passwd")!!.path.startsWith(dir.canonicalPath))
    }

    @Test
    fun humanSizes() {
        assertEquals("900 B", NeuralVoiceStore.formatSize(900))
        assertEquals("2.0 MB", NeuralVoiceStore.formatSize(2_000_000))
        assertEquals("1.50 GB", NeuralVoiceStore.formatSize(1_500_000_000))
    }
}
