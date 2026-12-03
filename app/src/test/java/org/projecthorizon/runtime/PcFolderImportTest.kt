package org.projecthorizon.runtime

import android.app.Application
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract.Document
import com.droiddeck.launcher.files.HorizonStorage
import java.io.File
import java.util.concurrent.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class PcFolderImportTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val tree = Uri.parse("content://horizon.test.documents/tree/root")

    @Test fun repeatedImportPreservesExistingFiles() {
        installProvider("play.exe")
        val folder = PcFolderImport.importTree(context, tree) {}
        assertEquals("original", File(folder, "play.exe").readText())
        assertEquals("original", File(folder, "data/levels.dat").readText())
        File(folder, "play.exe").writeText("local copy")
        assertEquals(folder, PcFolderImport.importTree(context, tree) {})
        assertEquals("local copy", File(folder, "play.exe").readText())
    }

    @Test fun unsafeNamesAndCancellationLeaveNoPartialImport() {
        installProvider("../outside.exe")
        assertThrows(IllegalStateException::class.java) { PcFolderImport.importTree(context, tree) {} }
        assertTrue(importDirectory().list().orEmpty().isEmpty())
        installProvider("play.exe")
        var checks = 0
        assertThrows(CancellationException::class.java) {
            PcFolderImport.importTree(context, tree) {
                if (++checks == 4) throw CancellationException()
            }
        }
        assertTrue(importDirectory().list().orEmpty().isEmpty())
    }

    private fun importDirectory() = File(HorizonStorage.workspace(context), "Imported Windows Games")

    private fun installProvider(exeName: String) {
        val original = File(context.cacheDir, "source").apply { writeText("original") }
        val provider = object : android.content.ContentProvider() {
            override fun onCreate() = true
            override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
                selectionArgs: Array<out String>?, sortOrder: String?) =
                android.database.MatrixCursor(requireNotNull(projection)).apply {
                    when (uri.pathSegments.takeLast(2)) {
                        listOf("document", "root") -> addRow(arrayOf("root", "Sample", Document.MIME_TYPE_DIR))
                        listOf("root", "children") -> {
                            addRow(arrayOf("exe", exeName, "application/octet-stream"))
                            addRow(arrayOf("data", "data", Document.MIME_TYPE_DIR))
                        }
                        listOf("data", "children") -> addRow(arrayOf("levels", "levels.dat", "application/octet-stream"))
                    }
                }
            override fun openFile(uri: Uri, mode: String) = android.os.ParcelFileDescriptor.open(
                original, android.os.ParcelFileDescriptor.MODE_READ_ONLY,
            )
            override fun getType(uri: Uri): String? = null
            override fun insert(uri: Uri, values: android.content.ContentValues?): Uri? = null
            override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
            override fun update(uri: Uri, values: android.content.ContentValues?, selection: String?,
                selectionArgs: Array<out String>?): Int = 0
        }
        val authority = requireNotNull(tree.authority)
        provider.attachInfo(context, android.content.pm.ProviderInfo().apply {
            this.authority = authority
            exported = true
        })
        ShadowContentResolver.registerProviderInternal(authority, provider)
    }
}
