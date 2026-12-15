package com.mrspidy32.flaregate.server

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import java.io.File
import java.io.InputStream
import java.net.URLConnection

data class SharedEntry(
    val name: String,
    val relativePath: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val mimeType: String,
    val lastModifiedEpochMs: Long,
)

/**
 * Abstraction over a picked SAF document/tree or local directory for streaming HTTP file sharing.
 */
interface ShareContentProvider {
    val rootName: String
    val isDirectory: Boolean

    fun listChildren(relativeDirPath: String): List<SharedEntry>
    fun resolveEntry(relativePath: String): SharedEntry?
    fun openInputStream(relativePath: String): InputStream?
}

/**
 * Normalizes a relative path and prevents path traversal outside the shared root.
 */
internal fun sanitizeRelativePath(raw: String): String? {
    val trimmed = raw.trim().trim('/')
    if (trimmed.isEmpty()) return ""
    val normalizedSegments = mutableListOf<String>()
    for (segment in trimmed.split('/')) {
        if (segment.isEmpty() || segment == ".") continue
        if (segment == ".." || segment.contains('\\') || segment.contains('\u0000')) {
            return null
        }
        normalizedSegments += segment
    }
    return normalizedSegments.joinToString("/")
}

internal fun guessMimeType(name: String, reportedMime: String?): String {
    if (!reportedMime.isNullOrBlank() &&
        reportedMime != DocumentsContract.Document.MIME_TYPE_DIR &&
        reportedMime != "application/octet-stream"
    ) {
        return reportedMime
    }
    val ext = name.substringAfterLast('.', "").lowercase()
    if (ext.isNotEmpty()) {
        MimeTypeMap.getSingleton()?.getMimeTypeFromExtension(ext)?.let { return it }
        URLConnection.guessContentTypeFromName(name)?.let { return it }
        when (ext) {
            "apk" -> return "application/vnd.android.package-archive"
            "md", "log", "yml", "yaml", "toml", "json" -> return "text/plain; charset=utf-8"
            "webp" -> return "image/webp"
            "svg" -> return "image/svg+xml"
            "mp4", "mkv", "webm" -> return "video/$ext"
            "mp3", "wav", "ogg", "m4a" -> return "audio/$ext"
        }
    }
    return "application/octet-stream"
}

class AndroidSafShareProvider(
    context: Context,
    private val rootUri: Uri,
    override val rootName: String,
    override val isDirectory: Boolean,
) : ShareContentProvider {

    private val resolver = context.applicationContext.contentResolver

    override fun listChildren(relativeDirPath: String): List<SharedEntry> {
        if (!isDirectory) return emptyList()
        val clean = sanitizeRelativePath(relativeDirPath) ?: return emptyList()
        val parentDocId = resolveDocumentId(clean) ?: return emptyList()
        return queryChildrenByDocId(parentDocId, clean)
            .sortedWith(compareByDescending<SharedEntry> { it.isDirectory }.thenBy { it.name.lowercase() })
    }

    override fun resolveEntry(relativePath: String): SharedEntry? {
        val clean = sanitizeRelativePath(relativePath) ?: return null
        if (!isDirectory) {
            if (clean.isNotEmpty() && clean != rootName) return null
            val meta = querySingleDocumentMetadata(rootUri) ?: return SharedEntry(
                name = rootName,
                relativePath = "",
                isDirectory = false,
                sizeBytes = -1L,
                mimeType = guessMimeType(rootName, resolver.getType(rootUri)),
                lastModifiedEpochMs = 0L,
            )
            return SharedEntry(
                name = meta.name.ifBlank { rootName },
                relativePath = "",
                isDirectory = false,
                sizeBytes = meta.sizeBytes,
                mimeType = guessMimeType(meta.name.ifBlank { rootName }, meta.mimeType),
                lastModifiedEpochMs = meta.lastModifiedEpochMs,
            )
        }

        if (clean.isEmpty()) {
            return SharedEntry(
                name = rootName,
                relativePath = "",
                isDirectory = true,
                sizeBytes = 0L,
                mimeType = DocumentsContract.Document.MIME_TYPE_DIR,
                lastModifiedEpochMs = 0L,
            )
        }
        val parentPath = clean.substringBeforeLast('/', "")
        val targetName = clean.substringAfterLast('/')
        return listChildren(parentPath).firstOrNull { it.name == targetName }
    }

    override fun openInputStream(relativePath: String): InputStream? {
        val clean = sanitizeRelativePath(relativePath) ?: return null
        if (!isDirectory) {
            if (clean.isNotEmpty() && clean != rootName) return null
            return runCatching { resolver.openInputStream(rootUri) }.getOrNull()
        }
        val docId = resolveDocumentId(clean) ?: return null
        val docUri = DocumentsContract.buildDocumentUriUsingTree(rootUri, docId)
        return runCatching { resolver.openInputStream(docUri) }.getOrNull()
    }

    private fun resolveDocumentId(cleanRelativePath: String): String? {
        var currentDocId = DocumentsContract.getTreeDocumentId(rootUri)
        if (cleanRelativePath.isEmpty()) return currentDocId
        var accumulated = ""
        for (segment in cleanRelativePath.split('/')) {
            val child = queryChildrenByDocId(currentDocId, accumulated)
                .firstOrNull { it.entry.name == segment }
                ?: return null
            currentDocId = child.docId
            accumulated = if (accumulated.isEmpty()) segment else "$accumulated/$segment"
        }
        return currentDocId
    }

    private fun queryChildrenByDocId(parentDocId: String, prefixPath: String): List<SafNode> {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(rootUri, parentDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        )
        val result = mutableListOf<SafNode>()
        runCatching {
            resolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                val sizeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                val modIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)

                while (cursor.moveToNext()) {
                    val docId = if (idIdx >= 0) cursor.getString(idIdx) else null
                    val name = if (nameIdx >= 0) cursor.getString(nameIdx) else null
                    if (docId.isNullOrBlank() || name.isNullOrBlank()) continue
                    val rawMime = if (mimeIdx >= 0) cursor.getString(mimeIdx) else null
                    val isDir = rawMime == DocumentsContract.Document.MIME_TYPE_DIR
                    val size = if (!isDir && sizeIdx >= 0 && !cursor.isNull(sizeIdx)) cursor.getLong(sizeIdx) else 0L
                    val modified = if (modIdx >= 0 && !cursor.isNull(modIdx)) cursor.getLong(modIdx) else 0L
                    val rel = if (prefixPath.isEmpty()) name else "$prefixPath/$name"
                    result += SafNode(
                        docId = docId,
                        entry = SharedEntry(
                            name = name,
                            relativePath = rel,
                            isDirectory = isDir,
                            sizeBytes = size,
                            mimeType = if (isDir) DocumentsContract.Document.MIME_TYPE_DIR else guessMimeType(name, rawMime),
                            lastModifiedEpochMs = modified,
                        ),
                    )
                }
            }
        }
        return result
    }

    private fun List<SafNode>.sortedWith(comparator: Comparator<SharedEntry>): List<SharedEntry> =
        map { it.entry }.sortedWith(comparator)

    private fun querySingleDocumentMetadata(uri: Uri): DocMeta? {
        return runCatching {
            resolver.query(uri, null, null, null, null)?.use { cursor ->
                if (!cursor.moveToFirst()) return null
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                val modIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                DocMeta(
                    name = if (nameIdx >= 0) cursor.getString(nameIdx).orEmpty() else "",
                    sizeBytes = if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) cursor.getLong(sizeIdx) else -1L,
                    mimeType = if (mimeIdx >= 0) cursor.getString(mimeIdx) else resolver.getType(uri),
                    lastModifiedEpochMs = if (modIdx >= 0 && !cursor.isNull(modIdx)) cursor.getLong(modIdx) else 0L,
                )
            }
        }.getOrNull()
    }

    private data class SafNode(val docId: String, val entry: SharedEntry)
    private data class DocMeta(
        val name: String,
        val sizeBytes: Long,
        val mimeType: String?,
        val lastModifiedEpochMs: Long,
    )

    companion object {
        fun readPickerMetadata(context: Context, uri: Uri, isTreeUri: Boolean): Pair<String, Boolean> {
            val resolver = context.applicationContext.contentResolver
            if (isTreeUri) {
                val docUri = DocumentsContract.buildDocumentUriUsingTree(
                    uri,
                    DocumentsContract.getTreeDocumentId(uri),
                )
                val name = runCatching {
                    resolver.query(
                        docUri,
                        arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                        null,
                        null,
                        null,
                    )?.use { c ->
                        if (c.moveToFirst()) c.getString(0) else null
                    }
                }.getOrNull()
                return (name?.ifBlank { null } ?: uri.lastPathSegment ?: "Shared Folder") to true
            }

            val name = runCatching {
                resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(0) else null
                }
            }.getOrNull()
            return (name?.ifBlank { null } ?: uri.lastPathSegment ?: "Shared File") to false
        }
    }
}

class LocalFileShareProvider(private val root: File) : ShareContentProvider {

    override val rootName: String = root.name.ifBlank { "Shared" }
    override val isDirectory: Boolean = root.isDirectory

    override fun listChildren(relativeDirPath: String): List<SharedEntry> {
        if (!isDirectory) return emptyList()
        val targetDir = resolveSafeFile(relativeDirPath) ?: return emptyList()
        if (!targetDir.isDirectory) return emptyList()
        val prefix = sanitizeRelativePath(relativeDirPath) ?: return emptyList()
        return targetDir.listFiles().orEmpty()
            .filter { !it.name.startsWith('.') }
            .map { child ->
                val rel = if (prefix.isEmpty()) child.name else "$prefix/${child.name}"
                SharedEntry(
                    name = child.name,
                    relativePath = rel,
                    isDirectory = child.isDirectory,
                    sizeBytes = if (child.isDirectory) 0L else child.length(),
                    mimeType = if (child.isDirectory) "inode/directory" else guessMimeType(child.name, null),
                    lastModifiedEpochMs = child.lastModified(),
                )
            }
            .sortedWith(compareByDescending<SharedEntry> { it.isDirectory }.thenBy { it.name.lowercase() })
    }

    override fun resolveEntry(relativePath: String): SharedEntry? {
        val file = resolveSafeFile(relativePath) ?: return null
        if (!file.exists()) return null
        val clean = sanitizeRelativePath(relativePath) ?: return null
        return SharedEntry(
            name = file.name.ifBlank { rootName },
            relativePath = clean,
            isDirectory = file.isDirectory,
            sizeBytes = if (file.isDirectory) 0L else file.length(),
            mimeType = if (file.isDirectory) "inode/directory" else guessMimeType(file.name, null),
            lastModifiedEpochMs = file.lastModified(),
        )
    }

    override fun openInputStream(relativePath: String): InputStream? {
        val file = resolveSafeFile(relativePath) ?: return null
        if (!file.isFile) return null
        return runCatching { file.inputStream() }.getOrNull()
    }

    private fun resolveSafeFile(relativePath: String): File? {
        if (!isDirectory) {
            val clean = sanitizeRelativePath(relativePath) ?: return null
            return if (clean.isEmpty() || clean == rootName) root else null
        }
        val clean = sanitizeRelativePath(relativePath) ?: return null
        val candidate = if (clean.isEmpty()) root else File(root, clean)
        val rootCanonical = root.canonicalPath
        val candCanonical = candidate.canonicalPath
        if (candCanonical != rootCanonical && !candCanonical.startsWith("$rootCanonical${File.separator}")) {
            return null
        }
        return candidate
    }
}
