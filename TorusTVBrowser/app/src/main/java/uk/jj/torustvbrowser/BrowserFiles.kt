// SPDX-License-Identifier: GPL-3.0-only
// Torus TV Browser – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torustvbrowser

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Process
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView
import java.io.File
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicReference

internal class BrowserFiles(private val activity: MainActivity) {
    private class Upload(
        val view: WebView,
        val document: BrowserTab.UploadDocument,
        val callback: ValueCallback<Array<Uri>>
    )

    private enum class Phase { WRITING, CANCELLED, PUBLISHING, FINISHED }

    private class WriteJob {
        private val phase = AtomicReference(Phase.WRITING)
        @Volatile var worker: Thread? = null

        fun checkActive() {
            check(phase.get() == Phase.WRITING && !Thread.currentThread().isInterrupted) { "File operation cancelled." }
        }

        fun cancel() {
            if (phase.compareAndSet(Phase.WRITING, Phase.CANCELLED)) worker?.interrupt()
        }

        fun publish() {
            check(phase.compareAndSet(Phase.WRITING, Phase.PUBLISHING)) { "File operation cancelled." }
        }

        fun finish() { phase.set(Phase.FINISHED) }
    }

    private var saveRequest: DownloadRequest? = null
    private var picker: Upload? = null
    private var readOperation: Future<*>? = null
    private var writer: WriteJob? = null
    private var session = 0L
    private var pendingMode = 0
    private var pendingCode = 0
    private var requestCounter = 500
    private var afterWrite: (() -> Unit)? = null

    private val hasPending get() = pendingMode != 0 || readOperation != null || writer != null

    private fun launch(intent: Intent, mode: Int): Boolean {
        if (hasPending) {
            activity.message("Finish the current file action first.")
            return false
        }
        pendingMode = mode
        requestCounter = if (requestCounter == 30000) 501 else requestCounter + 1
        pendingCode = requestCounter
        return try {
            activity.startActivityForResult(intent, pendingCode)
            true
        } catch (_: ActivityNotFoundException) {
            pendingMode = 0
            pendingCode = 0
            activity.message("This device has no compatible document picker.")
            false
        } catch (_: SecurityException) {
            pendingMode = 0
            pendingCode = 0
            activity.message("Android could not open this document picker.")
            false
        }
    }

    fun save(request: DownloadRequest, inDownloads: Boolean = false) {
        if (inDownloads) {
            val uri = createPublicFile(request.name, request.mime) ?: return
            activity.message("Downloading ${request.name}")
            write(uri, "Saved in Downloads", true) { Transfers.download(request, activity.contentResolver, uri) }
        } else {
            val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).apply {
                type = request.mime
                putExtra(Intent.EXTRA_TITLE, request.name)
            }
            if (launch(intent, DOWNLOAD)) saveRequest = request
        }
    }

    private fun createPublicFile(name: String, mime: String): Uri? {
        if (hasPending) {
            activity.message("Finish the current file action first.")
            return null
        }
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, mime)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        return runCatching { activity.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) }
            .getOrNull().also { if (it == null) activity.message("Downloads storage is unavailable.") }
    }

    fun pick(view: WebView, document: BrowserTab.UploadDocument, callback: ValueCallback<Array<Uri>>, params: WebChromeClient.FileChooserParams) {
        if (params.mode == WebChromeClient.FileChooserParams.MODE_SAVE) {
            callback.onReceiveValue(null)
            return
        }
        val accepted = params.acceptTypes.flatMap { it.split(',') }
            .map(String::trim).filter { it.contains('/') }.distinct()
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).apply {
            type = accepted.singleOrNull() ?: "*/*"
            if (accepted.size > 1) putExtra(Intent.EXTRA_MIME_TYPES, accepted.toTypedArray())
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, params.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE)
        }
        if (launch(intent, UPLOAD)) picker = Upload(view, document, callback) else callback.onReceiveValue(null)
    }

    fun cancelUpload(view: WebView) {
        val request = picker?.takeIf { it.view === view } ?: return
        picker = null
        request.callback.onReceiveValue(null)
    }

    private fun acceptedDocuments(status: Int, data: Intent?): Array<Uri>? {
        if (status != Activity.RESULT_OK || data == null || data.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION == 0) return null
        val documents = WebChromeClient.FileChooserParams.parseResult(status, data)?.distinct() ?: return null
        if (documents.isEmpty() || documents.size > 64) return null
        if (!documents.all { uri ->
                uri.scheme == "content" && DocumentsContract.isDocumentUri(activity, uri) &&
                    activity.checkUriPermission(
                        uri, Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_READ_URI_PERMISSION
                    ) == PackageManager.PERMISSION_GRANTED
            }) return null
        return documents.toTypedArray()
    }

    fun importFavourites() {
        launch(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).apply { type = "*/*" }, IMPORT)
    }

    fun exportFavourites(inDownloads: Boolean = false) {
        if (inDownloads) {
            val uri = createPublicFile("torus-favourites.html", "text/html") ?: return
            writeFavourites(uri, true)
        } else {
            launch(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).apply {
                type = "text/html"
                putExtra(Intent.EXTRA_TITLE, "torus-favourites.html")
            }, EXPORT)
        }
    }

    fun result(code: Int, status: Int, data: Intent?): Boolean {
        if (code !in 501..30000) return false
        if (code != pendingCode) return true
        val mode = pendingMode
        pendingMode = 0
        pendingCode = 0
        if (mode == UPLOAD) {
            val request = picker
            picker = null
            if (request != null) {
                val live = activity.active
                val result = if (activity.isTabVisible(live) && live.view === request.view &&
                    live.uploadDocument(request.view) == request.document) acceptedDocuments(status, data) else null
                if (status == Activity.RESULT_OK && result == null) activity.message("The file selection could not be verified.")
                request.callback.onReceiveValue(result)
            }
            return true
        }
        val uri = data?.data?.takeIf { it.scheme == "content" && status == Activity.RESULT_OK }
        val request = saveRequest
        saveRequest = null
        if (uri == null) return true
        when {
            mode == IMPORT -> readFavourites(uri)
            mode == EXPORT -> writeFavourites(uri, false)
            request != null -> {
                activity.message("Downloading ${request.name}")
                write(uri, "Download complete", false) { job ->
                    val staged = File.createTempFile("torus-download-", ".part", activity.cacheDir)
                    try {
                        Transfers.download(request) { staged.outputStream() }
                        job.checkActive()
                        val output = activity.contentResolver.openOutputStream(uri, "wt") ?: error("Could not open the selected location.")
                        output.use { sink ->
                            staged.inputStream().use { source ->
                                val buffer = ByteArray(64 * 1024)
                                while (true) {
                                    job.checkActive()
                                    val size = source.read(buffer)
                                    if (size < 0) break
                                    sink.write(buffer, 0, size)
                                }
                            }
                        }
                    } finally {
                        staged.delete()
                    }
                }
            }
        }
        return true
    }

    private fun readFavourites(uri: Uri) {
        val generation = session
        val initialFavourites = activity.store.favourites()
        readOperation = activity.io.submit {
            val result = runCatching {
                val input = activity.contentResolver.openInputStream(uri) ?: error("Could not open the selected file.")
                val bytes = input.use { source ->
                    val output = java.io.ByteArrayOutputStream()
                    val buffer = ByteArray(8192)
                    while (output.size() <= BookmarkFile.MAX_BYTES) {
                        check(!Thread.currentThread().isInterrupted) { "Import cancelled." }
                        val read = source.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                    }
                    output.toByteArray()
                }
                check(bytes.size <= BookmarkFile.MAX_BYTES) { "Bookmark files can be up to 16 MB." }
                BookmarkFile.read(bytes.toString(Charsets.UTF_8), initialFavourites)
            }
            activity.runOnUiThread {
                if (generation != session) return@runOnUiThread
                readOperation = null
                result.onSuccess { bookmarks ->
                    if (activity.store.favourites() != initialFavourites) {
                        activity.message("Favourites changed. Import the file again to review how many will fit.")
                        return@onSuccess
                    }
                    val plan = bookmarks.plan(activity.store.favourites())
                    when {
                        plan.additions.isEmpty() -> activity.message(if (plan.skipped > 0)
                            "Favourites are full. No bookmarks were imported." else "No new favourites to import.")
                        plan.skipped == 0 -> commitFavourites(initialFavourites, plan, generation)
                        else -> activity.panel("Import some favourites?",
                            "There is room to add ${plan.additions.size} bookmarks. ${plan.skipped} unique bookmarks would be skipped.") {
                            action("Cancel", Symbol.CLOSE, primary = true) {}
                            action("Import ${plan.additions.size}", Symbol.CHECK) {
                                commitFavourites(initialFavourites, plan, generation)
                            }
                        }
                    }
                }.onFailure { activity.message(it.message ?: "Could not import favourites.") }
            }
        }
    }

    private fun commitFavourites(existing: List<Favourite>, plan: BookmarkFile.ImportPlan, generation: Long) {
        if (generation != session) return
        if (activity.store.favourites() != existing) {
            activity.message("Favourites changed. Import the file again to review how many will fit.")
            return
        }
        activity.store.saveFavourites(existing + plan.additions)
        activity.rebuildHome()
        activity.message("Imported ${plan.additions.size} favourites.")
    }

    private fun writeFavourites(uri: Uri, publish: Boolean) {
        val items = activity.store.favourites()
        write(uri, if (publish) "Favourites exported to Downloads" else "Favourites exported", publish) { job ->
            val bytes = BookmarkFile.export(items)
            job.checkActive()
            val output = activity.contentResolver.openOutputStream(uri, "wt") ?: error("Could not open the selected location.")
            output.use { it.write(bytes) }
        }
    }

    private fun write(uri: Uri, success: String, mediaStore: Boolean, work: (WriteJob) -> Unit) {
        val job = WriteJob()
        writer = job
        activity.io.execute {
            job.worker = Thread.currentThread()
            val failure = runCatching {
                job.checkActive()
                work(job)
                job.publish()
                if (mediaStore) {
                    val values = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
                    check(activity.contentResolver.update(uri, values, null, null) == 1) { "The file could not be published." }
                }
            }.exceptionOrNull()
            job.worker = null
            Thread.interrupted()
            val removed = failure == null || removePartial(uri)
            job.finish()
            activity.runOnUiThread {
                if (writer === job) {
                    writer = null
                    val continuation = afterWrite
                    afterWrite = null
                    val result = when {
                        failure == null -> success
                        !removed -> "Save failed. The storage provider could not remove the incomplete file."
                        else -> failure.message ?: "Could not save the file."
                    }
                    activity.message(result)
                    continuation?.invoke()
                }
            }
        }
    }

    private fun removePartial(uri: Uri): Boolean = runCatching {
        if (DocumentsContract.isDocumentUri(activity, uri)) {
            DocumentsContract.deleteDocument(activity.contentResolver, uri)
        } else activity.contentResolver.delete(uri, null, null) > 0
    }.getOrDefault(false)

    fun cancelSession(onFilesSettled: (() -> Unit)? = null) {
        session++
        val upload = picker
        picker = null
        upload?.callback?.onReceiveValue(null)
        saveRequest = null
        pendingMode = 0
        pendingCode = 0
        readOperation?.cancel(true)
        readOperation = null
        val operation = writer
        if (operation != null) {
            if (onFilesSettled != null) afterWrite = onFilesSettled
            operation.cancel()
        } else onFilesSettled?.invoke()
    }

    companion object {
        const val DOWNLOAD = 501
        const val UPLOAD = 502
        const val IMPORT = 503
        const val EXPORT = 504
    }
}
