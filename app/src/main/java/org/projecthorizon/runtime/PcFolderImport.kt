package org.projecthorizon.runtime

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import com.droiddeck.launcher.files.FileOps
import com.droiddeck.launcher.files.HorizonStorage
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest

internal object PcFolderImport {
    private const val RECEIPT = ".horizon-import-sha256"
    private val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE)
    private data class Entry(val id: String, val name: String, val type: String)

    fun importTree(context: Context, tree: Uri, checkCancelled: () -> Unit): File {
        require(tree.scheme == ContentResolver.SCHEME_CONTENT && DocumentsContract.isTreeUri(tree))
        val workspace = HorizonStorage.workspace(context).canonicalFile
        check(workspace == File(context.filesDir.canonicalFile, "workspace"))
        val destinationRoot = File(workspace, "Imported Windows Games")
        check(destinationRoot.canonicalFile == destinationRoot)
        check(destinationRoot.isDirectory || destinationRoot.mkdirs())

        val rootId = DocumentsContract.getTreeDocumentId(tree)
        val resolver = context.contentResolver
        val document = DocumentsContract.buildDocumentUriUsingTree(tree, rootId)
        val root = entries(resolver, document).singleOrNull() ?: throw IOException("Missing selected folder")
        check(root.type == Document.MIME_TYPE_DIR)
        val key = MessageDigest.getInstance("SHA-256").digest(tree.normalizeScheme().toString().toByteArray())
            .joinToString("") { "%02x".format(it) }
        val label = if (safeName(root.name)) root.name.trimEnd('.', ' ').take(60) else "Windows Game"
        val destination = File(destinationRoot, "${label.ifEmpty { "Windows Game" }}-${key.take(12)}")
        check(destination.canonicalFile == destination)
        if (destination.exists()) {
            val receipt = File(destination, RECEIPT)
            check(destination.isDirectory && receipt.canonicalFile == receipt && receipt.length() == key.length.toLong() &&
                receipt.readText() == key) { "Import destination already contains different files" }
            return destination
        }

        val stage = Files.createTempDirectory(destinationRoot.toPath(), ".import-").toFile()
        try {
            copyTree(resolver, tree, rootId, stage, mutableSetOf(rootId), checkCancelled)
            checkCancelled()
            File(stage, RECEIPT).writeText(key)
            Files.move(stage.toPath(), destination.toPath())
            return destination
        } finally {
            if (stage.exists()) FileOps.delete(stage)
        }
    }

    internal fun safeName(name: String): Boolean = name.isNotEmpty() && name != "." && name != ".." &&
        !name.equals(RECEIPT, ignoreCase = true) && name.none { it < ' ' || it in "/\\:*?\"<>|" }

    private fun entries(resolver: ContentResolver, uri: Uri): List<Entry> =
        resolver.query(uri, columns, null, null, null)?.use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(Entry(cursor.getString(0), cursor.getString(1), cursor.getString(2)))
            }
        } ?: throw IOException("Documents provider did not return the selected files")

    private fun copyTree(
        resolver: ContentResolver, tree: Uri, id: String, destination: File, ancestors: MutableSet<String>,
        checkCancelled: () -> Unit,
    ) {
        check(ancestors.size <= 64) { "Selected folder nesting is too deep" }
        checkCancelled()
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, id)
        for (entry in entries(resolver, children)) {
            checkCancelled()
            check(safeName(entry.name)) { "Invalid document name" }
            val output = File(destination, entry.name)
            check(!output.exists()) { "Duplicate document name" }
            if (entry.type == Document.MIME_TYPE_DIR) {
                check(ancestors.add(entry.id) && output.mkdir()) { "Cyclic folder or inaccessible destination" }
                copyTree(resolver, tree, entry.id, output, ancestors, checkCancelled)
                ancestors.remove(entry.id)
            } else {
                val inputUri = DocumentsContract.buildDocumentUriUsingTree(tree, entry.id)
                val input = resolver.openInputStream(inputUri) ?: throw IOException("Cannot read a selected document")
                input.use { source ->
                    output.outputStream().buffered().use { target ->
                        val buffer = ByteArray(128 * 1024)
                        while (true) {
                            checkCancelled()
                            val count = source.read(buffer)
                            if (count == -1) break
                            target.write(buffer, 0, count)
                        }
                    }
                }
            }
        }
    }
}
