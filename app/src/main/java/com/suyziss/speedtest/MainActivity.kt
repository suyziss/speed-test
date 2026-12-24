package com.suyziss.speedtest

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin

private val Background = Color(0xFF000000)
private val Surface = Color(0xFF101014)
private val Accent = Color(0xFF17C99B)
private val AccentBlue = Color(0xFF12B8D2)
private val TextPrimary = Color(0xFFF4F4F7)
private val TextSecondary = Color(0xFF858592)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = android.graphics.Color.BLACK
        window.navigationBarColor = android.graphics.Color.BLACK
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = false
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightNavigationBars = false

        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Accent,
                    secondary = AccentBlue,
                    background = Background,
                    surface = Surface,
                    onPrimary = Background,
                    onBackground = TextPrimary,
                    onSurface = TextPrimary
                )
            ) {
                SuyzissSpeedTestApp()
            }
        }
    }
}

@Composable
private fun SuyzissSpeedTestApp() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var selectedTab by remember { mutableIntStateOf(0) }
    var stage by remember { mutableStateOf(TestStage.IDLE) }
    var currentSpeed by remember { mutableFloatStateOf(0f) }
    var download by remember { mutableFloatStateOf(0f) }
    var upload by remember { mutableFloatStateOf(0f) }
    var ping by remember { mutableIntStateOf(0) }
    var jitter by remember { mutableIntStateOf(0) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    val history = remember { mutableStateListOf<SpeedTestResult>() }
    val networkName = remember { connectionLabel(context) }
    val running = stage == TestStage.PING || stage == TestStage.DOWNLOAD || stage == TestStage.UPLOAD

    fun startTest() {
        if (running) return
        errorMessage = null
        download = 0f
        upload = 0f
        ping = 0
        jitter = 0
        currentSpeed = 0f
        selectedTab = 0
        stage = TestStage.PING
        scope.launch {
            try {
                val result = SpeedTestEngine.run { update ->
                    stage = update.stage
                    currentSpeed = update.currentSpeed
                    download = update.download
                    upload = if (update.stage == TestStage.UPLOAD && update.upload <= 0f) {
                        update.currentSpeed
                    } else {
                        update.upload
                    }
                    ping = update.ping
                    jitter = update.jitter
                }
                history.add(0, result)
                while (history.size > 12) history.removeAt(history.lastIndex)
            } catch (error: Exception) {
                stage = TestStage.ERROR
                errorMessage = error.message ?: "Не удалось выполнить тест"
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Background)
            .statusBarsPadding()
    ) {
        Header(onMenu = { selectedTab = 3 }, isRunning = running)

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when (selectedTab) {
                0 -> SpeedScreen(
                    stage = stage,
                    currentSpeed = currentSpeed,
                    download = download,
                    upload = upload,
                    ping = ping,
                    jitter = jitter,
                    networkName = networkName,
                    errorMessage = errorMessage,
                    onStart = ::startTest
                )
                1 -> HistoryScreen(history = history)
                2 -> NetworkScreen(networkName = networkName)
                else -> SettingsScreen()
            }
        }

        BottomNavigation(
            selected = selectedTab,
            onSelect = { selectedTab = it }
        )
    }
}

@Composable
private fun Header(onMenu: () -> Unit, isRunning: Boolean) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 22.dp, end = 14.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Rounded.Speed, contentDescription = null, tint = TextSecondary, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(8.dp))
        Text(
            "SPEEDTEST",
            color = TextSecondary,
            fontSize = 21.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.7.sp
        )
        Spacer(Modifier.weight(1f))
        IconButton(onClick = onMenu, enabled = !isRunning) {
            Icon(Icons.Rounded.Menu, contentDescription = "Открыть настройки", tint = TextPrimary, modifier = Modifier.size(27.dp))
        }
    }
}

@Composable
private fun SpeedScreen(
    stage: TestStage,
    currentSpeed: Float,
    download: Float,
    upload: Float,
    ping: Int,
    jitter: Int,
    networkName: String,
    errorMessage: String?,
    onStart: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (stage != TestStage.IDLE) {
            MetricPanels(download = download, upload = upload, ping = ping, jitter = jitter)
        }

        Spacer(Modifier.weight(1f))

        when (stage) {
            TestStage.IDLE -> StartButton(onClick = onStart)
            TestStage.ERROR -> ErrorPanel(
                message = errorMessage ?: "Ошибка соединения",
                onRetry = onStart
            )
            else -> {
                val shownSpeed = if (stage == TestStage.COMPLETE) download else currentSpeed
                Gauge(
                    value = shownSpeed,
                    isUpload = stage == TestStage.UPLOAD,
                    modifier = Modifier.size(292.dp)
                )
                Text(
                    text = stageLabel(stage),
                    color = Accent,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(top = 9.dp)
                )
                if (stage == TestStage.COMPLETE) {
                    TextButton(onClick = onStart, modifier = Modifier.padding(top = 4.dp)) {
                        Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Повторить тест")
                    }
                }
            }
        }

        Spacer(Modifier.weight(1f))

        Text(
            text = if (stage == TestStage.ERROR) "Проверь подключение и повтори попытку"
            else "Вы подключены к Интернету",
            color = if (stage == TestStage.ERROR) TextSecondary else Accent.copy(alpha = 0.9f),
            fontSize = 14.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(bottom = 14.dp)
        )
        Box(Modifier.fillMaxWidth().padding(horizontal = 2.dp)) {
            ConnectionCard(networkName = networkName)
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun StartButton(onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(236.dp)
            .border(width = 2.dp, color = Accent, shape = CircleShape)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            "Начать",
            color = TextPrimary,
            fontSize = 34.sp,
            fontWeight = FontWeight.Normal
        )
    }
}

@Composable
private fun MetricPanels(download: Float, upload: Float, ping: Int, jitter: Int) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        MetricPanel(
            modifier = Modifier.weight(1f),
            title = "Скачать",
            icon = Icons.Rounded.Download,
            value = if (download > 0f) formatSpeed(download) else "—",
            tint = AccentBlue
        )
        MetricPanel(
            modifier = Modifier.weight(1f),
            title = "Отдача",
            icon = Icons.Rounded.Upload,
            value = if (upload > 0f) formatSpeed(upload) else "—",
            tint = Accent
        )
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 6.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        SmallMetric(label = "Ping", value = if (ping > 0) "$ping мс" else "—")
        SmallMetric(label = "Jitter", value = if (jitter > 0) "$jitter мс" else "—")
    }
}

@Composable
private fun MetricPanel(
    modifier: Modifier,
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    value: String,
    tint: Color
) {
    Column(
        modifier = modifier
            .height(96.dp)
            .border(1.dp, Color(0xFF777783), RoundedCornerShape(18.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(17.dp))
            Spacer(Modifier.width(5.dp))
            Text(title, fontSize = 15.sp, color = TextPrimary, fontWeight = FontWeight.SemiBold)
        }
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
            Text(value, fontSize = 25.sp, color = TextPrimary, fontWeight = FontWeight.Light)
            Spacer(Modifier.width(5.dp))
            Text("Mbps", fontSize = 11.sp, color = TextSecondary, modifier = Modifier.padding(bottom = 4.dp))
        }
    }
}

@Composable
private fun SmallMetric(label: String, value: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = TextSecondary, fontSize = 13.sp)
        Spacer(Modifier.width(7.dp))
        Text(value, color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    }
}


private fun speedToFraction(value: Float): Float {
    if (value <= 0f) return 0f
    val anchors = arrayOf(
        0f to 0f,
        10f to 0.13f,
        50f to 0.28f,
        100f to 0.41f,
        250f to 0.58f,
        500f to 0.75f,
        750f to 0.88f,
        1000f to 1f
    )
    if (value >= anchors.last().first) return 1f

    for (index in 0 until anchors.lastIndex) {
        val (startValue, startFraction) = anchors[index]
        val (endValue, endFraction) = anchors[index + 1]
        if (value <= endValue) {
            val localFraction = (value - startValue) / (endValue - startValue)
            return startFraction + (endFraction - startFraction) * localFraction
        }
    }
    return 1f
}

@Composable
private fun Gauge(
    value: Float,
    isUpload: Boolean,
    modifier: Modifier = Modifier
) {
    val fraction = speedToFraction(value)
    val animatedFraction by animateFloatAsState(
        targetValue = fraction,
        animationSpec = tween(durationMillis = 350),
        label = "speed-gauge"
    )

    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val side = size.minDimension
            val stroke = 18.dp.toPx()
            val radius = side / 2f - stroke
            val arcSize = Size(radius * 2f, radius * 2f)
            val topLeft = Offset(center.x - radius, center.y - radius)

            drawArc(
                color = Color(0xFF181B2B),
                startAngle = 135f,
                sweepAngle = 270f,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = stroke)
            )
            drawArc(
                brush = Brush.sweepGradient(
                    listOf(AccentBlue, Color(0xFF16C9B1), Accent, Color(0xFF263148))
                ),
                startAngle = 135f,
                sweepAngle = 270f * animatedFraction,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = stroke)
            )

            val labels = listOf(0, 10, 50, 100, 250, 500, 750, 1000)
            drawIntoCanvas { canvas ->
                val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    color = android.graphics.Color.WHITE
                    textSize = 12.sp.toPx()
                    textAlign = android.graphics.Paint.Align.CENTER
                    typeface = android.graphics.Typeface.create(
                        "sans-serif-medium",
                        android.graphics.Typeface.NORMAL
                    )
                }
                labels.forEach { label ->
                    val position = speedToFraction(label.toFloat())
                    val angle = Math.toRadians((135f + position * 270f).toDouble())
                    val labelRadius = radius - 40.dp.toPx()
                    val x = center.x + cos(angle).toFloat() * labelRadius
                    val y = center.y + sin(angle).toFloat() * labelRadius + 4.dp.toPx()
                    canvas.nativeCanvas.drawText(
                        if (label == 1000) "1k" else label.toString(),
                        x,
                        y,
                        paint
                    )
                }
            }

            val needleAngle = Math.toRadians((135f + animatedFraction * 270f).toDouble())
            val needleLength = radius * 0.67f
            val end = Offset(
                center.x + cos(needleAngle).toFloat() * needleLength,
                center.y + sin(needleAngle).toFloat() * needleLength
            )
            drawLine(
                color = Color(0xFFD6D7E0),
                start = center,
                end = end,
                strokeWidth = 5.dp.toPx()
            )
            drawCircle(color = Color(0xFF101014), radius = 7.dp.toPx(), center = center)
            drawCircle(color = Accent, radius = 3.dp.toPx(), center = center)
        }

        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 21.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = formatSpeed(value),
                color = TextPrimary,
                fontSize = 39.sp,
                fontWeight = FontWeight.Light
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    when {
                        isUpload -> Icons.Rounded.Upload
                        value > 0f -> Icons.Rounded.Download
                        else -> Icons.Rounded.Speed
                    },
                    contentDescription = if (isUpload) "Отдача" else "Скачивание",
                    tint = if (isUpload) Accent else AccentBlue,
                    modifier = Modifier.size(15.dp)
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    if (isUpload) "Отдача · Mbps" else "Скачивание · Mbps",
                    color = TextSecondary,
                    fontSize = 13.sp
                )
            }
        }
    }
}

@Composable
private fun ErrorPanel(message: String, onRetry: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(Surface)
            .padding(22.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(Icons.Rounded.SignalWifiOff, contentDescription = null, tint = TextSecondary, modifier = Modifier.size(34.dp))
        Spacer(Modifier.height(10.dp))
        Text("Не удалось выполнить тест", color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        Text(message, color = TextSecondary, fontSize = 13.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 7.dp))
        TextButton(onClick = onRetry, modifier = Modifier.padding(top = 5.dp)) {
            Icon(Icons.Rounded.Refresh, contentDescription = null)
            Spacer(Modifier.width(6.dp))
            Text("Повторить")
        }
    }
}

@Composable
private fun ConnectionCard(networkName: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp))
            .background(Color(0xFF050507))
            .border(1.dp, Color(0xFF17171D), RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp))
            .padding(horizontal = 20.dp, vertical = 17.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(46.dp)
                .border(1.5.dp, TextSecondary.copy(alpha = 0.75f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Rounded.Wifi, contentDescription = null, tint = TextSecondary, modifier = Modifier.size(23.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column {
            Text(networkName, color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Medium)
            Text(Build.MODEL, color = TextSecondary, fontSize = 13.sp)
        }
        Spacer(Modifier.weight(1f))
        Icon(Icons.Rounded.Router, contentDescription = null, tint = TextSecondary, modifier = Modifier.size(24.dp))
    }
}

@Composable
private fun HistoryScreen(history: List<SpeedTestResult>) {
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 18.dp)) {
        Text("История тестов", color = TextPrimary, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(14.dp))
        if (history.isEmpty()) {
            EmptyState("Здесь появятся результаты завершённых тестов")
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(history) { item ->
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(Surface)
                            .padding(16.dp)
                    ) {
                        Text(
                            SimpleDateFormat("dd MMM yyyy · HH:mm", Locale.getDefault()).format(Date(item.timestamp)),
                            color = TextSecondary,
                            fontSize = 12.sp
                        )
                        Spacer(Modifier.height(9.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            HistoryValue("↓", item.downloadMbps)
                            HistoryValue("↑", item.uploadMbps)
                            Column {
                                Text(item.pingMs.toString() + " ms", color = TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                                Text("Ping", color = TextSecondary, fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HistoryValue(symbol: String, value: Float) {
    Column {
        Text(symbol + " " + formatSpeed(value), color = TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        Text("Mbps", color = TextSecondary, fontSize = 11.sp)
    }
}

@Composable
private fun NetworkScreen(networkName: String) {
    Column(Modifier.fillMaxSize().padding(20.dp)) {
        Text("Сеть", color = TextPrimary, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(16.dp))
        InfoCard("Тип подключения", networkName, Icons.Rounded.Wifi)
        Spacer(Modifier.height(10.dp))
        InfoCard("Устройство", Build.MODEL, Icons.Rounded.PhoneAndroid)
        Spacer(Modifier.height(10.dp))
        InfoCard("Измерительный сервер", "LibreSpeed · Public test node", Icons.Rounded.Dns)
        Spacer(Modifier.height(10.dp))
        InfoCard("Защищённое соединение", "HTTPS", Icons.Rounded.Lock)
    }
}

@Composable
private fun SettingsScreen() {
    Column(Modifier.fillMaxSize().padding(20.dp)) {
        Text("Настройки", color = TextPrimary, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(16.dp))
        InfoCard("Интерфейс", "AMOLED · тёмная тема", Icons.Rounded.DarkMode)
        Spacer(Modifier.height(10.dp))
        InfoCard("Сервер тестирования", "LibreSpeed public endpoint", Icons.Rounded.Dns)
        Spacer(Modifier.height(10.dp))
        InfoCard("Трафик", "Около 27 МБ на один полный тест", Icons.Rounded.DataUsage)
        Spacer(Modifier.height(10.dp))
        InfoCard("Разрешения", "Интернет и состояние сети", Icons.Rounded.Security)
        Spacer(Modifier.height(18.dp))
        Text(
            "Приложение не запрашивает GPS, контакты или доступ к телефонным данным. " +
                "Для измерений передаются тестовые данные на удалённый сервер LibreSpeed.",
            color = TextSecondary,
            fontSize = 13.sp,
            lineHeight = 19.sp
        )
        Spacer(Modifier.height(20.dp))
        Text("Suyziss Speed Test 0.1.0", color = TextSecondary, fontSize = 12.sp)
    }
}

@Composable
private fun InfoCard(
    title: String,
    value: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Surface)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = Accent, modifier = Modifier.size(23.dp))
        Spacer(Modifier.width(14.dp))
        Column {
            Text(title, color = TextSecondary, fontSize = 12.sp)
            Spacer(Modifier.height(3.dp))
            Text(value, color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
private fun EmptyState(message: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(Icons.Rounded.History, contentDescription = null, tint = TextSecondary, modifier = Modifier.size(38.dp))
            Spacer(Modifier.height(10.dp))
            Text(message, color = TextSecondary, fontSize = 14.sp, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun BottomNavigation(selected: Int, onSelect: (Int) -> Unit) {
    val items = listOf(
        Triple("Скорость", Icons.Rounded.Speed, 0),
        Triple("История", Icons.Rounded.History, 1),
        Triple("Сеть", Icons.Rounded.Wifi, 2),
        Triple("Настройки", Icons.Rounded.Settings, 3)
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Background)
            .navigationBarsPadding()
            .padding(top = 7.dp, bottom = 7.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically
    ) {
        items.forEach { (label, icon, index) ->
            val active = selected == index
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clickable { onSelect(index) }
                    .padding(vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(
                    icon,
                    contentDescription = label,
                    tint = if (active) TextPrimary else TextSecondary.copy(alpha = 0.72f),
                    modifier = Modifier.size(25.dp)
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    label,
                    color = if (active) TextPrimary else TextSecondary,
                    fontSize = 10.sp,
                    fontWeight = if (active) FontWeight.Medium else FontWeight.Normal
                )
            }
        }
    }
}

private fun stageLabel(stage: TestStage): String = when (stage) {
    TestStage.PING -> "Измерение задержки…"
    TestStage.DOWNLOAD -> "Проверка скорости загрузки…"
    TestStage.UPLOAD -> "Проверка скорости отдачи…"
    TestStage.COMPLETE -> "Тест завершён"
    TestStage.ERROR -> "Ошибка измерения"
    TestStage.IDLE -> "Готово к проверке"
}

private fun formatSpeed(value: Float): String =
    String.format(Locale.US, if (value < 10f) "%.2f" else "%.1f", value).replace('.', ',')

private fun connectionLabel(context: Context): String {
    val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    val capabilities = manager.getNetworkCapabilities(manager.activeNetwork) ?: return "Нет подключения"
    return when {
        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Мобильная сеть"
        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
        else -> "Подключено"
    }
}
