package com.suyziss.speedtest

import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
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

private data class ServerProbe(
    val server: TestServer,
    val pingSamples: List<Long>
) {
    val medianPing: Long
        get() = pingSamples.sorted()[pingSamples.size / 2]
}

/**
 * Native multi-stream LibreSpeed engine.
 *
 * Test points and endpoint paths follow the public LibreSpeed server list.
 * The app probes the candidate points and selects the one with the lowest
 * warmed-up HTTP latency instead of always choosing a distant fixed server.
 */
object SpeedTestEngine {
    private val TEST_SERVERS = listOf(
        TestServer(
            name = "Tehran, Iran (Fanava)",
            baseUrl = "https://speedme.ir/",
            pingPath = "backend/empty.php",
            downloadPath = "backend/garbage.php",
            uploadPath = "backend/empty.php"
        ),
        TestServer(
            name = "Tehran, Iran (Faraso)",
            baseUrl = "https://st.bardia.tech/",
            pingPath = "backend/empty.php",
            downloadPath = "backend/garbage.php",
            uploadPath = "backend/empty.php"
        ),
        TestServer(
            name = "Ghom, Iran",
            baseUrl = "https://fastme.ir/",
            pingPath = "backend/empty.php",
            downloadPath = "backend/garbage.php",
            uploadPath = "backend/empty.php"
        ),
        TestServer(
            name = "Serbia",
            baseUrl = "https://speedtest2.sox.rs/",
            pingPath = "libre/backend/empty.php",
            downloadPath = "libre/backend/garbage.php",
            uploadPath = "libre/backend/empty.php"
        ),
        TestServer(
            name = "Nuremberg, Germany",
            baseUrl = "https://de1.backend.librespeed.org/",
            pingPath = "empty.php",
            downloadPath = "garbage.php",
            uploadPath = "empty.php"
        ),
        TestServer(
            name = "Bangalore, India",
            baseUrl = "https://in1.backend.librespeed.org/",
            pingPath = "empty.php",
            downloadPath = "garbage.php",
            uploadPath = "empty.php"
        ),
        TestServer(
            name = "Tokyo, Japan",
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

    private const val IO_TIMEOUT_MS = 8_000
    private const val PING_SAMPLES = 5

    private const val DOWNLOAD_WORKERS = 6
    private const val DOWNLOAD_CHUNK_MB = 64
    private const val DOWNLOAD_DURATION_MS = 8_000L

    private const val UPLOAD_WORKERS = 4
    // LibreSpeed backend documentation recommends keeping POST requests <= 20 MB.
    private const val UPLOAD_CHUNK_MB = 16
    private const val UPLOAD_DURATION_MS = 7_000L

    suspend fun run(onUpdate: (SpeedUpdate) -> Unit): SpeedTestResult {
        suspend fun publish(update: SpeedUpdate) {
            withContext(Dispatchers.Main.immediate) { onUpdate(update) }
        }

        return withContext(Dispatchers.IO) {
            publish(SpeedUpdate(TestStage.PING))

            val probeResults = coroutineScope {
                TEST_SERVERS.map { server ->
                    async(Dispatchers.IO) {
                        runCatching {
                            ServerProbe(server, measurePing(server))
                        }
                    }
                }.awaitAll()
            }

            val availableServers = probeResults.mapNotNull { it.getOrNull() }
                .sortedBy { it.medianPing }

            val selected = availableServers.firstOrNull()
                ?: throw IOException(
                    "Не удалось найти доступный тестовый сервер. " +
                        probeResults.mapNotNull { it.exceptionOrNull()?.message }
                            .distinct().take(3).joinToString(" | ")
                )

            val server = selected.server
            val ping = selected.medianPing.toInt()
            val jitterSamples = selected.pingSamples.zipWithNext { a, b -> abs(a - b) }.sorted()
            val jitter = jitterSamples.getOrNull(jitterSamples.size / 2)?.toInt() ?: 0

            // Download: multiple independent streams keep a single TCP flow from
            // limiting measurements on fast Wi-Fi connections.
            publish(SpeedUpdate(TestStage.DOWNLOAD, ping = ping, jitter = jitter))

            val downloadBytes = AtomicLong(0L)
            val downloadStop = AtomicBoolean(false)
            val downloadStarted = SystemClock.elapsedRealtimeNanos()
            val downloadDeadline = SystemClock.elapsedRealtime() + DOWNLOAD_DURATION_MS

            coroutineScope {
                val workers = List(DOWNLOAD_WORKERS) {
                    async(Dispatchers.IO) {
                        runCatching {
                            downloadWorker(server, downloadDeadline, downloadBytes)
                        }
                    }
                }
                val progress = launch {
                    while (!downloadStop.get()) {
                        val elapsed = secondsSince(downloadStarted)
                        val speed = bytesToMbps(downloadBytes.get(), elapsed)
                        publish(
                            SpeedUpdate(
                                stage = TestStage.DOWNLOAD,
                                currentSpeed = speed,
                                download = speed,
                                ping = ping,
                                jitter = jitter
                            )
                        )
                        delay(200)
                    }
                }

                val results = workers.awaitAll()
                downloadStop.set(true)
                progress.cancel()

                if (downloadBytes.get() <= 0L) {
                    val reason = results.mapNotNull { it.exceptionOrNull()?.message }
                        .distinct().firstOrNull()
                    throw IOException(reason ?: "${server.name}: сервер не передал данные")
                }
            }

            val downloadMbps = bytesToMbps(
                downloadBytes.get(),
                secondsSince(downloadStarted)
            )

            // Upload: independent POST streams, with each request kept below the
            // documented LibreSpeed backend request-size limit.
            publish(
                SpeedUpdate(
                    stage = TestStage.UPLOAD,
                    currentSpeed = 0f,
                    download = downloadMbps,
                    ping = ping,
                    jitter = jitter
                )
            )

            val uploadPayload = ByteArray(UPLOAD_CHUNK_MB * 1024 * 1024).also {
                java.util.Random().nextBytes(it)
            }
            val uploadBytes = AtomicLong(0L)
            val uploadStop = AtomicBoolean(false)
            val uploadStarted = SystemClock.elapsedRealtimeNanos()
            val uploadDeadline = SystemClock.elapsedRealtime() + UPLOAD_DURATION_MS

            coroutineScope {
                val workers = List(UPLOAD_WORKERS) {
                    async(Dispatchers.IO) {
                        runCatching {
                            uploadWorker(server, uploadPayload, uploadDeadline, uploadBytes)
                        }
                    }
                }
                val progress = launch {
                    while (!uploadStop.get()) {
                        val speed = bytesToMbps(uploadBytes.get(), secondsSince(uploadStarted))
                        publish(
                            SpeedUpdate(
                                stage = TestStage.UPLOAD,
                                currentSpeed = speed,
                                download = downloadMbps,
                                upload = speed,
                                ping = ping,
                                jitter = jitter
                            )
                        )
                        delay(200)
                    }
                }

                val results = workers.awaitAll()
                uploadStop.set(true)
                progress.cancel()

                if (uploadBytes.get() <= 0L) {
                    val reason = results.mapNotNull { it.exceptionOrNull()?.message }
                        .distinct().firstOrNull()
                    throw IOException(reason ?: "${server.name}: сервер не принял данные отдачи")
                }
            }

            val uploadMbps = bytesToMbps(uploadBytes.get(), secondsSince(uploadStarted))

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

    private fun downloadWorker(
        server: TestServer,
        deadline: Long,
        totalBytes: AtomicLong
    ) {
        val buffer = ByteArray(64 * 1024)

        while (SystemClock.elapsedRealtime() < deadline) {
            val connection = openConnection(
                server,
                server.downloadPath + "?ckSize=$DOWNLOAD_CHUNK_MB&cache=${System.nanoTime()}",
                "GET"
            )
            try {
                val code = connection.responseCode
                if (code !in 200..299) {
                    throw IOException("${server.name}: download HTTP $code")
                }

                connection.inputStream.use { input ->
                    while (SystemClock.elapsedRealtime() < deadline) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        totalBytes.addAndGet(count.toLong())
                    }
                }
            } finally {
                connection.disconnect()
            }
        }
    }

    private fun uploadWorker(
        server: TestServer,
        payload: ByteArray,
        deadline: Long,
        totalBytes: AtomicLong
    ) {
        while (SystemClock.elapsedRealtime() < deadline) {
            val connection = openConnection(
                server,
                server.uploadPath + "?cache=${System.nanoTime()}",
                "POST"
            )
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/octet-stream")
            connection.setFixedLengthStreamingMode(payload.size)

            try {
                connection.outputStream.use { output ->
                    output.write(payload)
                    output.flush()
                }

                val code = connection.responseCode
                if (code !in 200..299) {
                    throw IOException("${server.name}: upload HTTP $code")
                }
                connection.inputStream.close()
                totalBytes.addAndGet(payload.size.toLong())
            } finally {
                connection.disconnect()
            }
        }
    }

    private fun measurePing(server: TestServer): List<Long> {
        fun requestLatency(): Long {
            val started = SystemClock.elapsedRealtimeNanos()
            val connection = openConnection(
                server,
                server.pingPath + "?cache=${System.nanoTime()}",
                "GET"
            )
            var reusable = false
            try {
                val code = connection.responseCode
                if (code !in 200..299) throw IOException("ping HTTP $code")
                // Consume the tiny empty.php response so HttpURLConnection can
                // return the keep-alive socket to its connection pool.
                connection.inputStream.use { input ->
                    while (input.read() != -1) Unit
                }
                reusable = true
                return ((SystemClock.elapsedRealtimeNanos() - started) / 1_000_000L)
                    .coerceAtLeast(1L)
            } finally {
                if (!reusable) connection.disconnect()
            }
        }

        // Warm up DNS/TLS once, then use the same endpoint for the sample set.
        requestLatency()
        return List(PING_SAMPLES) { requestLatency() }
    }

    private fun openConnection(
        server: TestServer,
        path: String,
        method: String
    ): HttpURLConnection {
        return (URL(server.baseUrl + path).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = IO_TIMEOUT_MS
            readTimeout = IO_TIMEOUT_MS
            useCaches = false
            instanceFollowRedirects = false
            setRequestProperty("Cache-Control", "no-cache, no-store")
            setRequestProperty("Pragma", "no-cache")
            setRequestProperty("Accept-Encoding", "identity")
            setRequestProperty("Connection", "keep-alive")
            setRequestProperty("User-Agent", "SuyzissSpeedTest/0.3 Android")
        }
    }

    private fun secondsSince(startNanos: Long): Double {
        return ((SystemClock.elapsedRealtimeNanos() - startNanos).coerceAtLeast(1L)) / 1_000_000_000.0
    }

    private fun bytesToMbps(bytes: Long, seconds: Double): Float {
        if (bytes <= 0L || seconds <= 0.0) return 0f
        return ((bytes.toDouble() * 8.0) / seconds / 1_000_000.0).toFloat()
    }
}
