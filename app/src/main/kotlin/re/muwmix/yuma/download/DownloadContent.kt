package re.muwmix.yuma.download

import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.ContentMetadataMutations

private const val IDENTITY = "yuma.content"
private const val EXPECTED = "yuma.length"

internal data class DownloadContent(val identity: String, val length: Long? = null) {
    fun matches(previous: String?, knownLength: Long): Boolean =
        identity == previous && (knownLength <= 0 || length == null || length <= 0 || length == knownLength)

    fun verify(cache: Cache, key: String) {
        val metadata = cache.getContentMetadata(key)
        val previous = metadata.get(IDENTITY, "")
        val actual = metadata.get(ContentMetadata.KEY_CONTENT_LENGTH, -1L)
        val expected = metadata.get(EXPECTED, -1L)
        if (cache.getCachedSpans(key).isNotEmpty() &&
            (!matches(previous, actual) || !matches(previous, expected))
        ) throw DownloadContentChangedException()

        val change = ContentMetadataMutations().set(IDENTITY, identity)
        if (length != null && length > 0) change.set(EXPECTED, length)
        else if (previous != identity) change.remove(EXPECTED)
        cache.applyContentMetadataMutations(key, change)
    }
}

internal fun Cache.resetDownload(key: String) {
    removeResource(key)
    applyContentMetadataMutations(
        key,
        ContentMetadataMutations().remove(IDENTITY).remove(EXPECTED)
            .remove(ContentMetadata.KEY_CONTENT_LENGTH).remove(ContentMetadata.KEY_REDIRECTED_URI),
    )
}
