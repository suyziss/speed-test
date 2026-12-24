package com.suyziss.speedtest

import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.abs

enum class TestStage {
    IDLE, PING, DOWNLOAD, UPLOAD, COMPLETE, ERROR
}

data class SpeedUpdate(
    val stage: TestStage,
    val currentSpeed: Float = 0f,
    val download: Float = 0f,
    val upload: Float = 0f,
    val ping: Int = 0,
    val jitter: Int = 0
)

data class SpeedTestResult(
    val downloadMbps: Float,
    val uploadMbps: Float,
    val pingMs: Int,
    val jitterMs: Int,
    val timestamp: Long = System.currentTimeMillis()
)

/**
 * Measurements use the public LibreSpeed demo backend. The app does not upload
 * test history or device identifiers to a separate telemetry endpoint.
 */
object SpeedTestEngine {
    private const val BASE_URL = "https://librespeed.org/backend/"
    private const val DOWNLOAD_CHUNK_MB = 8
    private const val DOWNLOAD_REQUESTS = 3
    private const val UPLOAD_BYTES = 3 * 1024 * 1024
    private const val IO_TIMEOUT_MS = 20_000

    suspend fun run(onUpdate: (SpeedUpdate) -> Unit): SpeedTestResult {
        suspend fun publish(update: SpeedUpdate) {
            withContext(Dispatchers.Main.immediate) { onUpdate(update) }
        }

        return withContext(Dispatchers.IO) {
            publish(SpeedUpdate(TestStage.PING))

            val pingSamples = mutableListOf<Long>()
            repeat(5) {
                val started = SystemClock.elapsedRealtime()
                val connection = openConnection("empty.php?cache=" + System.nanoTime(), "GET")
                try {
                    val code = connection.responseCode
                    if (code !in 200..299) throw IOException("Ping endpoint returned HTTP " + code)
                    connection.inputStream.use { input -> while (input.read() != -1) Unit }
                    pingSamples += (SystemClock.elapsedRealtime() - started).coerceAtLeast(1)
                } finally {
                    connection.disconnect()
                }
            }

            if (pingSamples.isEmpty()) throw IOException("No ping samples received")
            val ping = pingSamples.average().toInt()
            val jitter = if (pingSamples.size > 1) {
                pingSamples.zipWithNext { a, b -> abs(a - b).toDouble() }.average().toInt()
            } else 0
            publish(SpeedUpdate(TestStage.DOWNLOAD, ping = ping, jitter = jitter))

            val buffer = ByteArray(64 * 1024)
            var downloaded = 0L
            var downloadMbps = 0f
            val downloadStarted = SystemClock.elapsedRealtimeNanos()
            var lastPublished = downloadStarted
            var requestIndex = 0

            while (requestIndex < DOWNLOAD_REQUESTS) {
                val elapsedBefore = (SystemClock.elapsedRealtimeNanos() - downloadStarted) / 1_000_000
                if (elapsedBefore >= 6_500) break

                val connection = openConnection(
                    "garbage.php?ckSize=" + DOWNLOAD_CHUNK_MB + "&cache=" + System.nanoTime(),
                    "GET"
                )
                try {
                    val code = connection.responseCode
                    if (code !in 200..299) throw IOException("Download endpoint returned HTTP " + code)
                    connection.inputStream.use { input ->
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            downloaded += count
                            val now = SystemClock.elapsedRealtimeNanos()
                            val elapsed = ((now - downloadStarted).coerceAtLeast(1L)) / 1_000_000_000.0
                            downloadMbps = ((downloaded * 8.0) / elapsed / 1_000_000.0).toFloat()
                            if (now - lastPublished >= 180_000_000L) {
                                publish(
                                    SpeedUpdate(
                                        stage = TestStage.DOWNLOAD,
                                        currentSpeed = downloadMbps,
                                        download = downloadMbps,
                                        ping = ping,
                                        jitter = jitter
                                    )
                                )
                                lastPublished = now
                            }
                            if (elapsed >= 6.5) break
                        }
                    }
                } finally {
                    connection.disconnect()
                }
                requestIndex += 1
            }

            val downloadElapsed = ((SystemClock.elapsedRealtimeNanos() - downloadStarted)
                .coerceAtLeast(1L)) / 1_000_000_000.0
            downloadMbps = ((downloaded * 8.0) / downloadElapsed / 1_000_000.0).toFloat()
            if (downloaded == 0L) throw IOException("Download test returned no data")

            publish(
                SpeedUpdate(
                    stage = TestStage.UPLOAD,
                    download = downloadMbps,
                    ping = ping,
                    jitter = jitter
                )
            )

            val payload = ByteArray(UPLOAD_BYTES)
            java.util.Random().nextBytes(payload)
            val uploadConnection = openConnection("empty.php?cache=" + System.nanoTime(), "POST")
            uploadConnection.doOutput = true
            uploadConnection.setRequestProperty("Content-Type", "application/octet-stream")
            uploadConnection.setFixedLengthStreamingMode(payload.size)

            val uploadStarted = SystemClock.elapsedRealtimeNanos()
            var written = 0
            var lastUploadPublish = uploadStarted
            try {
                uploadConnection.outputStream.use { output ->
                    val chunkSize = 64 * 1024
                    while (written < payload.size) {
                        val next = minOf(chunkSize, payload.size - written)
                        output.write(payload, written, next)
                        written += next
                        val now = SystemClock.elapsedRealtimeNanos()
                        val elapsed = ((now - uploadStarted).coerceAtLeast(1L)) / 1_000_000_000.0
                        val current = ((written * 8.0) / elapsed / 1_000_000.0).toFloat()
                        if (now - lastUploadPublish >= 180_000_000L) {
                            publish(
                                SpeedUpdate(
                                    stage = TestStage.UPLOAD,
                                    currentSpeed = current,
                                    download = downloadMbps,
                                    ping = ping,
                                    jitter = jitter
                                )
                            )
                            lastUploadPublish = now
                        }
                    }
                }
                val code = uploadConnection.responseCode
                if (code !in 200..299) throw IOException("Upload endpoint returned HTTP " + code)
                uploadConnection.inputStream.use { it.readBytes() }
            } finally {
                uploadConnection.disconnect()
            }

            val uploadElapsed = ((SystemClock.elapsedRealtimeNanos() - uploadStarted)
                .coerceAtLeast(1L)) / 1_000_000_000.0
            val uploadMbps = ((written * 8.0) / uploadElapsed / 1_000_000.0).toFloat()
            publish(
                SpeedUpdate(
                    stage = TestStage.COMPLETE,
                    currentSpeed = downloadMbps,
                    download = downloadMbps,
                    upload = uploadMbps,
                    ping = ping,
                    jitter = jitter
                )
            )

            SpeedTestResult(downloadMbps, uploadMbps, ping, jitter)
        }
    }

    private fun openConnection(path: String, method: String): HttpURLConnection {
        return (URL(BASE_URL + path).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = IO_TIMEOUT_MS
            readTimeout = IO_TIMEOUT_MS
            useCaches = false
            setRequestProperty("Cache-Control", "no-cache, no-store")
            setRequestProperty("Pragma", "no-cache")
            setRequestProperty("User-Agent", "SuyzissSpeedTest/0.1 Android")
        }
    }
}
