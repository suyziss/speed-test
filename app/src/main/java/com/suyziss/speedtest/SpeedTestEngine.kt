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

private data class TestServer(
    val name: String,
    val baseUrl: String,
    val pingPath: String,
    val downloadPath: String,
    val uploadPath: String
)

/**
 * Uses publicly listed LibreSpeed test points and falls back automatically
 * when a point is unavailable. No test history or device identifier is sent
 * to a separate telemetry endpoint.
 */
object SpeedTestEngine {
    private val TEST_SERVERS = listOf(
        TestServer(
            name = "Bangalore",
            baseUrl = "https://in1.backend.librespeed.org/",
            pingPath = "empty.php",
            downloadPath = "garbage.php",
            uploadPath = "empty.php"
        ),
        TestServer(
            name = "Tokyo",
            baseUrl = "https://librespeed.a573.net/",
            pingPath = "backend/empty.php",
            downloadPath = "backend/garbage.php",
            uploadPath = "backend/empty.php"
        ),
        TestServer(
            name = "Singapore",
            baseUrl = "https://speedtest.dsgroupmedia.com/",
            pingPath = "backend/empty.php",
            downloadPath = "backend/garbage.php",
            uploadPath = "backend/empty.php"
        )
    )

    private const val DOWNLOAD_CHUNK_MB = 8
    private const val DOWNLOAD_REQUESTS = 3
    private const val UPLOAD_BYTES = 3 * 1024 * 1024
    private const val IO_TIMEOUT_MS = 15_000

    suspend fun run(onUpdate: (SpeedUpdate) -> Unit): SpeedTestResult {
        suspend fun publish(update: SpeedUpdate) {
            withContext(Dispatchers.Main.immediate) { onUpdate(update) }
        }

        return withContext(Dispatchers.IO) {
            publish(SpeedUpdate(TestStage.PING))

            var selectedServer: TestServer? = null
            var pingSamples = emptyList<Long>()
            val serverErrors = mutableListOf<String>()

            for (server in TEST_SERVERS) {
                try {
                    val samples = measurePing(server)
                    selectedServer = server
                    pingSamples = samples
                    break
                } catch (error: Exception) {
                    serverErrors += "${server.name}: ${error.message ?: "connection failed"}"
                }
            }

            val server = selectedServer ?: throw IOException(
                "Не удалось подключиться к тестовым серверам. " +
                    serverErrors.joinToString(" | ")
            )

            val sortedPings = pingSamples.sorted()
            val ping = sortedPings[sortedPings.size / 2].toInt()
            val jitterSamples = pingSamples.zipWithNext { a, b -> abs(a - b) }
                .sorted()
            val jitter = if (jitterSamples.isNotEmpty()) {
                jitterSamples[jitterSamples.size / 2].toInt()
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
                    server,
                    server.downloadPath + "?ckSize=" + DOWNLOAD_CHUNK_MB + "&cache=" + System.nanoTime(),
                    "GET"
                )
                try {
                    val code = connection.responseCode
                    if (code !in 200..299) {
                        throw IOException("${server.name}: download HTTP $code")
                    }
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
            if (downloaded == 0L) throw IOException("${server.name}: download returned no data")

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
            val uploadConnection = openConnection(
                server,
                server.uploadPath + "?cache=" + System.nanoTime(),
                "POST"
            )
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
                if (code !in 200..299) throw IOException("${server.name}: upload HTTP $code")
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

    private fun measurePing(server: TestServer): List<Long> {
        fun requestLatency(): Long {
            val started = SystemClock.elapsedRealtime()
            val connection = openConnection(
                server,
                server.pingPath + "?cache=" + System.nanoTime(),
                "GET"
            )
            try {
                val code = connection.responseCode
                if (code !in 200..299) throw IOException("ping HTTP $code")
                // LibreSpeed empty.php is header-only. Do not drain an unnecessary response body.
                connection.inputStream.close()
                return (SystemClock.elapsedRealtime() - started).coerceAtLeast(1)
            } finally {
                connection.disconnect()
            }
        }

        // Warm up DNS/TLS and the route; exclude this first request from the result.
        requestLatency()
        return List(5) { requestLatency() }
    }

    private fun openConnection(server: TestServer, path: String, method: String): HttpURLConnection {
        return (URL(server.baseUrl + path).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = IO_TIMEOUT_MS
            readTimeout = IO_TIMEOUT_MS
            useCaches = false
            setRequestProperty("Cache-Control", "no-cache, no-store")
            setRequestProperty("Pragma", "no-cache")
            setRequestProperty("User-Agent", "SuyzissSpeedTest/0.2 Android")
        }
    }
}
