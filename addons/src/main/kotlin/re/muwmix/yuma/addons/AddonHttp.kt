package re.muwmix.yuma.addons

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.resumeWithException

/** Each engine serves one export at a time. Bound retries as well as changing URLs. */
internal class FetchBudget {
    private val attempts = mutableMapOf<String, Int>()
    private var calls = 0

    @Synchronized fun reset() {
        attempts.clear()
        calls = 0
    }

    @Synchronized fun charge(key: String) {
        val count = attempts[key] ?: 0
        if (calls >= 12 || count >= 3) throw IOException("Addon fetch limit reached")
        attempts[key] = count + 1
        calls++
    }
}

internal suspend fun <T> OkHttpClient.readAddon(request: Request, read: (Response) -> T): T =
    suspendCancellableCoroutine { continuation ->
        val call = newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                continuation.resumeWithException(IOException("Addon network request failed", e))
            }

            override fun onResponse(call: Call, response: Response) {
                val result = runCatching {
                    response.use {
                        if (it.body.source().request(8L * 1024 * 1024 + 1)) throw IOException("Addon response too large")
                        read(it)
                    }
                }
                continuation.resumeWith(result)
            }
        })
    }

internal fun Throwable.addonMessage(): String =
    if (this is IOException && message?.startsWith("Addon ") == true) message.orEmpty().take(200)
    else "Addon request failed (${javaClass.simpleName})".take(200)
