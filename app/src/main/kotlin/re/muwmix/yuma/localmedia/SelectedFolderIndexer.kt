package re.muwmix.yuma.localmedia

import android.content.Context
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.provider.MediaStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** Return false for a partial scan. We can import visible tracks but must not prune. */
@Suppress("DEPRECATION")
internal suspend fun indexSelectedFolders(context: Context, config: LocalSongScanConfig): Boolean {
    val selected = config.sanitizedIncludedFolders
    val volumes = context.getSystemService(StorageManager::class.java).storageVolumes
    var complete = volumes.all { it.state == Environment.MEDIA_MOUNTED || it.state == Environment.MEDIA_MOUNTED_READ_ONLY }
    if (selected.isEmpty()) return complete
    val roots = if (Build.VERSION.SDK_INT >= 30) volumes.mapNotNull { it.directory }
        else listOf(Environment.getExternalStorageDirectory())
    val known = hashSetOf<String>()
    val column = MediaStore.Audio.Media.DATA
    context.contentResolver.query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, arrayOf(column), null, null, null)
        ?.use { cursor -> while (cursor.moveToNext()) cursor.getString(0)?.let(known::add) }
        ?: return false

    val excluded = config.sanitizedExcludedFolders
    val missing = linkedSetOf<String>()
    for (folder in selected) {
        var found = false
        for (root in roots) {
            val directory = File(root, folder)
            if (!directory.isDirectory || directory.canonicalFile != directory.absoluteFile) continue
            found = true
            directory.walkTopDown().onEnter { dir ->
                val path = dir.relativeTo(root).invariantSeparatorsPath
                !dir.isHidden && dir.canonicalFile == dir.absoluteFile && !File(dir, ".nomedia").exists() &&
                    excluded.none { "/$path/".contains("/$it/", ignoreCase = true) }
            }.onFail { _, _ -> complete = false }.forEach { file ->
                currentCoroutineContext().ensureActive()
                if (!file.isHidden && file.path !in known && SupportedLocalAudio.isSupported(file.name, null) &&
                    file.isFile && file.canRead() && file.canonicalFile == file.absoluteFile
                ) missing += file.path
            }
        }
        if (!found) complete = false
    }
    for (files in missing.chunked(64)) {
        val done = CompletableDeferred<Boolean>()
        val remaining = AtomicInteger(files.size)
        val success = AtomicBoolean(true)
        MediaScannerConnection.scanFile(context, files.toTypedArray(), null) { _, uri ->
            if (uri == null) success.set(false)
            if (remaining.decrementAndGet() == 0) done.complete(success.get())
        }
        if (withTimeoutOrNull(30_000) { done.await() } != true) return false
    }
    return complete
}
