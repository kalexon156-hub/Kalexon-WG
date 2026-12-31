@file:OptIn(ExperimentalMaterial3Api::class)

package com.example.awgwarp

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.VpnService
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.QrCode2
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import org.amnezia.awg.backend.Tunnel
import java.io.IOException
import java.net.UnknownHostException
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { App() }
    }
}

private val timeFormat = SimpleDateFormat("d MMMM, HH:mm", Locale.getDefault())
private fun formatTs(ts: Long): String = timeFormat.format(Date(ts))

private fun formatBytes(b: Long): String = when {
    b >= 1 shl 20 -> "%.1f МБ".format(b / 1048576.0)
    b >= 1 shl 10 -> "%.1f КБ".format(b / 1024.0)
    else -> "$b Б"
}

@Composable
fun App() {
    val ctx = LocalContext.current
    val random = remember { SecureRandom() }
    val executor = remember { Executors.newSingleThreadExecutor() }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    // --- Состояние генерации ---
    var generating by remember { mutableStateOf(false) }
    var genError by remember { mutableStateOf<String?>(null) }
    var lastRegistered by remember { mutableStateOf<WarpAccount?>(null) }

    // --- Опции генерации (как на warp-generation-config.github.io) ---
    var endpointMode by remember { mutableStateOf("cloudflare") } // cloudflare / custom
    var customEndpoint by remember { mutableStateOf("") }
    var dnsMode by remember { mutableStateOf("1.1.1.1") } // 1.1.1.1 / 8.8.8.8 / both / custom
    var customDns by remember { mutableStateOf("") }
    var mtuMode by remember { mutableStateOf("1280") } // off / 1280 / 1420
    var ipv6 by remember { mutableStateOf(true) }
    var keepaliveOn by remember { mutableStateOf(true) }
    var preset by remember { mutableStateOf(AwgPreset.WARPGEN) }
    var magic by remember { mutableStateOf(MagicHeaders.BLOB_A) }
    var excludeLan by remember { mutableStateOf(false) }
    val excludedServices = remember { mutableStateListOf<String>() }
    var showOptions by remember { mutableStateOf(false) }

    // --- Туннели ---
    var tunnels by remember { mutableStateOf(TunnelFileStore.list(ctx)) }
    var activeName by remember { mutableStateOf<String?>(null) }
    var tunnelBusy by remember { mutableStateOf<String?>(null) } // имя туннеля, к которому применяем операцию
    var tunnelError by remember { mutableStateOf<String?>(null) }
    var statsText by remember { mutableStateOf("") }
    var exportConfig by remember { mutableStateOf<String?>(null) } // текст конфига для диалога экспорта
    var qrBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var genSuccess by remember { mutableStateOf<String?>(null) }

    fun refreshTunnels() { tunnels = TunnelFileStore.list(ctx) }

    fun buildOptions(): GenOptions {
        val endpoint = when (endpointMode) {
            "custom" -> customEndpoint.trim().ifEmpty { AwgConfig.randomEndpoint(random) }
            else -> AwgConfig.randomEndpoint(random)
        }
        val dns = when (dnsMode) {
            "8.8.8.8" -> listOf("8.8.8.8")
            "both" -> listOf("1.1.1.1", "8.8.8.8")
            "custom" -> customDns.split(',', ';').map { it.trim() }
                .filter { it.isNotEmpty() }.ifEmpty { listOf("1.1.1.1") }
            else -> listOf("1.1.1.1")
        }
        val mtu = when (mtuMode) {
            "off" -> null
            "1420" -> 1420
            else -> 1280
        }
        return GenOptions(
            endpoint = endpoint,
            dns = dns,
            mtu = mtu,
            ipv6 = ipv6,
            keepalive = if (keepaliveOn) 25 else null,
            preset = preset,
            magic = magic,
            excludeLan = excludeLan,
            excludedServices = excludedServices.toSet()
        )
    }

    // --- Генерация WARP ---
    fun generate() {
        if (generating) return
        generating = true
        genError = null
        genSuccess = null
        executor.execute {
            try {
                val acc = WarpApi.register(random)
                val opts = buildOptions()
                val config = AwgConfig.build(acc, opts, amnezia = true)
                val entry = TunnelFileStore.save(ctx, config)
                mainHandler.post {
                    lastRegistered = acc
                    generating = false
                    genSuccess = "Туннель «${entry.name}» создан — включи его переключателем"
                    refreshTunnels()
                }
            } catch (e: Exception) {
                mainHandler.post {
                    generating = false
                    genError = when (e) {
                        is UnknownHostException ->
                            "Нет связи с api.cloudflareclient.com. Проверь интернет и попробуй снова."
                        is IOException ->
                            "Ошибка сети: ${e.message}. Проверь интернет и попробуй снова."
                        is ApiException -> when (e.code) {
                            429 -> "Cloudflare ограничил запросы (HTTP 429). Подожди пару минут."
                            403 -> "Cloudflare отклонил запрос (HTTP 403). Попробуй позже или смени сеть."
                            else -> e.message ?: "Ошибка API"
                        }
                        else -> "Не получилось: ${e.message}"
                    }
                }
            }
        }
    }

    // --- Включение/выключение туннеля ---

    // Реальное поднятие туннеля (разрешение VPN уже получено)
    fun doUp(entry: TunnelEntry) {
        val configText = TunnelFileStore.read(ctx, entry.fileName) ?: return
        tunnelError = null
        tunnelBusy = entry.name
        executor.execute {
            try {
                VpnController.down(ctx)
                VpnController.up(ctx, entry.name, configText) { state ->
                    mainHandler.post { activeName = if (state == Tunnel.State.UP) entry.name else null }
                }
            } catch (e: Exception) {
                mainHandler.post {
                    activeName = null
                    tunnelError = VpnController.describeError(e)
                }
            }
            mainHandler.post { tunnelBusy = null }
        }
    }

    // Запрос разрешения VPN: после успеха — включаем
    var pendingUp by remember { mutableStateOf<TunnelEntry?>(null) }
    val vpnPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val entry = pendingUp
        pendingUp = null
        if (result.resultCode == Activity.RESULT_OK && entry != null) {
            doUp(entry)
        }
    }

    // Включение (при необходимости — через запрос разрешения) или выключение
    fun toggleTunnel(entry: TunnelEntry, turnOn: Boolean) {
        if (turnOn) {
            val prepareIntent = VpnService.prepare(ctx)
            if (prepareIntent != null) {
                pendingUp = entry
                vpnPermissionLauncher.launch(prepareIntent)
            } else {
                doUp(entry)
            }
        } else {
            tunnelError = null
            tunnelBusy = entry.name
            executor.execute {
                try {
                    VpnController.down(ctx)
                } catch (e: Exception) {
                    mainHandler.post { tunnelError = VpnController.describeError(e) }
                }
                mainHandler.post { tunnelBusy = null }
            }
        }
    }

    // Статистика активного туннеля
    LaunchedEffect(activeName) {
        while (activeName != null) {
            try {
                val st = VpnController.stats()
                val hs = VpnController.lastHandshake()
                if (st != null) {
                    val hsText = if (hs > 0)
                        "рукопожатие: ${formatTs(hs)}" else "нет рукопожатия"
                    statsText = "↓ ${formatBytes(st.totalRx())}  ↑ ${formatBytes(st.totalTx())}  $hsText"
                }
            } catch (_: Exception) {
            }
            kotlinx.coroutines.delay(1000)
        }
        statsText = ""
    }

    // Сохранение конфига в файл
    val saveLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        val cfg = exportConfig
        if (uri != null && cfg != null) {
            try {
                ctx.contentResolver.openOutputStream(uri)?.use { it.write(cfg.toByteArray()) }
                Toast.makeText(ctx, "Конфиг сохранён", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(ctx, "Не удалось сохранить: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    Scaffold(topBar = { TopAppBar(title = { Text("Kalexon WG") }) }) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // --- Шапка + кнопка генерации ---
            item {
                Card {
                    Column(Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Outlined.Cloud, null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(36.dp)
                            )
                            Spacer(Modifier.size(10.dp))
                            Column {
                                Text("WARP за секунду — без регистрации",
                                    style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "Аккаунт Cloudflare создаётся анонимно, прямо на телефоне: без почты, SMS и аккаунтов.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        Button(onClick = { generate() }, enabled = !generating,
                            modifier = Modifier.fillMaxWidth()) {
                            if (generating) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp), strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                                Spacer(Modifier.size(8.dp))
                                Text("Создаём WARP…")
                            } else {
                                Text("Сгенерировать WARP")
                            }
                        }
                        genError?.let {
                            Spacer(Modifier.height(8.dp))
                            Surface(color = MaterialTheme.colorScheme.errorContainer,
                                shape = MaterialTheme.shapes.medium,
                                modifier = Modifier.fillMaxWidth()) {
                                Text(it, color = MaterialTheme.colorScheme.onErrorContainer,
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.padding(12.dp))
                            }
                        }
                        genSuccess?.let {
                            Spacer(Modifier.height(8.dp))
                            Surface(color = MaterialTheme.colorScheme.primaryContainer,
                                shape = MaterialTheme.shapes.medium,
                                modifier = Modifier.fillMaxWidth()) {
                                Text(it, color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.padding(12.dp))
                            }
                        }
                    }
                }
            }

            // --- Опции генерации ---
            item {
                Card(onClick = { showOptions = !showOptions }) {
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Settings, null,
                            tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.size(8.dp))
                        Text("Настройки генерации", style = MaterialTheme.typography.titleSmall)
                        Spacer(Modifier.weight(1f))
                        Text(if (showOptions) "скрыть" else "открыть",
                            color = MaterialTheme.colorScheme.primary,
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            if (showOptions) {
                item { OptionsPanel(
                    endpointMode = endpointMode, onEndpointMode = { endpointMode = it },
                    customEndpoint = customEndpoint, onCustomEndpoint = { customEndpoint = it },
                    dnsMode = dnsMode, onDnsMode = { dnsMode = it },
                    customDns = customDns, onCustomDns = { customDns = it },
                    mtuMode = mtuMode, onMtuMode = { mtuMode = it },
                    ipv6 = ipv6, onIpv6 = { ipv6 = it },
                    keepaliveOn = keepaliveOn, onKeepalive = { keepaliveOn = it },
                    preset = preset, onPreset = { preset = it },
                    magic = magic, onMagic = { magic = it },
                    excludeLan = excludeLan, onExcludeLan = { excludeLan = it },
                    excludedServices = excludedServices
                ) }
            }

            // --- Ошибка туннеля ---
            tunnelError?.let { err ->
                item {
                    Surface(color = MaterialTheme.colorScheme.errorContainer,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.fillMaxWidth()) {
                        Text(err, color = MaterialTheme.colorScheme.onErrorContainer,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(12.dp))
                    }
                }
            }

            // --- Список туннелей ---
            if (tunnels.isNotEmpty()) {
                item {
                    Text("Туннели (${tunnels.size})", style = MaterialTheme.typography.titleMedium)
                }
                items(tunnels, key = { it.fileName }) { entry ->
                    TunnelRow(
                        entry = entry,
                        isActive = activeName == entry.name,
                        busy = tunnelBusy == entry.name,
                        stats = if (activeName == entry.name) statsText else "",
                        onToggle = { on -> toggleTunnel(entry, turnOn = on) },
                        onDelete = {
                            val wasActive = activeName == entry.name
                            if (wasActive) {
                                executor.execute {
                                    try { VpnController.down(ctx) } catch (_: Exception) {}
                                }
                                activeName = null
                            }
                            TunnelFileStore.delete(ctx, entry.fileName)
                            refreshTunnels()
                        },
                        onExport = { exportConfig = TunnelFileStore.read(ctx, entry.fileName) }
                    )
                }
            } else {
                item {
                    Card {
                        Text(
                            "Пока нет туннелей. Нажми «Сгенерировать WARP» — конфиг создастся " +
                                    "и появится здесь, как туннель в AmneziaWG.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                }
            }

            // --- Инструкция ---
            item {
                Card {
                    Column(Modifier.padding(16.dp)) {
                        Text("Как это работает", style = MaterialTheme.typography.titleSmall)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "• Встроенный движок AmneziaWG (тот же, что в официальном клиенте) " +
                                    "поднимает VPN прямо из этого приложения — AmneziaWG ставить не нужно.\n" +
                                    "• Обфускация против DPI — только junk-пакеты (Jc/Jmin/Jmax) и " +
                                    "special-junk I1 (AWG 3.x), которые WARP-сервер игнорирует. " +
                                    "Типы заголовков (H1–H4 = 1,2,3,4) и паддинг (S1–S4 = 0) всегда " +
                                    "стандартные — иначе WARP не отвечает (нет рукопожатия).\n" +
                                    "• «Без регистрации» = аккаунт WARP создаётся автоматически и анонимно " +
                                    "через API Cloudflare; никакие аккаунты, почта или боты не нужны.\n" +
                                    "• Сервер — стандартный WARP Cloudflare; эндпоинт — случайный числовой " +
                                    "IP:порт из диапазонов Cloudflare (как warp-generation).\n" +
                                    "• Не подключается? Сгенерируй новый туннель (новый IP:порт), " +
                                    "попробуй I1 «выкл»/«вкл», выключи IPv6 или поставь MTU 1280.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }

            item {
                Text(
                    "Движок AmneziaWG — Apache-2.0 (github.com/amnezia-vpn/amneziawg-android). " +
                            "Конфиг содержит приватный ключ — не передавай его посторонним.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }

    // --- Диалог экспорта ---
    exportConfig?.let { cfg ->
        AlertDialog(
            onDismissRequest = { exportConfig = null },
            title = { Text("Экспорт конфига") },
            text = {
                Column {
                    Surface(color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.fillMaxWidth()) {
                        SelectionContainer {
                            Text(cfg, fontFamily = FontFamily.Monospace,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.fillMaxWidth().padding(8.dp))
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.horizontalScroll(rememberScrollState())) {
                        OutlinedButton(onClick = {
                            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("warp", cfg))
                            Toast.makeText(ctx, "Скопировано", Toast.LENGTH_SHORT).show()
                        }) { Icon(Icons.Outlined.ContentCopy, null, Modifier.size(16.dp)); Text("Копировать") }
                        OutlinedButton(onClick = {
                            saveLauncher.launch("kalexon-wg-${System.currentTimeMillis()}.conf")
                        }) { Icon(Icons.Outlined.SaveAlt, null, Modifier.size(16.dp)); Text("Файл") }
                        OutlinedButton(onClick = {
                            val send = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"; putExtra(Intent.EXTRA_TEXT, cfg)
                            }
                            ctx.startActivity(Intent.createChooser(send, "Поделиться"))
                        }) { Icon(Icons.Outlined.Share, null, Modifier.size(16.dp)); Text("Поделиться") }
                        OutlinedButton(onClick = { qrBitmap = makeQr(cfg) }) {
                            Icon(Icons.Outlined.QrCode2, null, Modifier.size(16.dp)); Text("QR")
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { exportConfig = null }) { Text("Закрыть") } }
        )
    }

    // --- Диалог QR ---
    qrBitmap?.let { bmp ->
        AlertDialog(
            onDismissRequest = { qrBitmap = null },
            title = { Text("QR-код конфига") },
            text = {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Image(bitmap = bmp.asImageBitmap(), contentDescription = "QR",
                        modifier = Modifier.fillMaxWidth().padding(4.dp))
                    Text("Для импорта в AmneziaWG на другом устройстве",
                        style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = { TextButton(onClick = { qrBitmap = null }) { Text("Закрыть") } }
        )
    }
}

/** Строка туннеля, как в AmneziaWG: переключатель, статистика, экспорт, удаление. */
@Composable
private fun TunnelRow(
    entry: TunnelEntry,
    isActive: Boolean,
    busy: Boolean,
    stats: String,
    onToggle: (Boolean) -> Unit,
    onDelete: () -> Unit,
    onExport: () -> Unit
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(entry.name, style = MaterialTheme.typography.titleSmall)
                    Text("создан ${formatTs(entry.createdAt)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (isActive && stats.isNotEmpty()) {
                        Text(stats, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary)
                    }
                }
                if (busy) {
                    CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.size(12.dp))
                }
                Switch(checked = isActive, onCheckedChange = onToggle, enabled = !busy)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.horizontalScroll(rememberScrollState())) {
                TextButton(onClick = onExport) {
                    Icon(Icons.Outlined.Info, null, Modifier.size(16.dp))
                    Spacer(Modifier.size(4.dp)); Text("Конфиг / экспорт")
                }
                IconButton(onClick = onDelete) {
                    Icon(Icons.Default.Delete, "Удалить",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

/** Панель настроек генерации. */
@Composable
private fun OptionsPanel(
    endpointMode: String, onEndpointMode: (String) -> Unit,
    customEndpoint: String, onCustomEndpoint: (String) -> Unit,
    dnsMode: String, onDnsMode: (String) -> Unit,
    customDns: String, onCustomDns: (String) -> Unit,
    mtuMode: String, onMtuMode: (String) -> Unit,
    ipv6: Boolean, onIpv6: (Boolean) -> Unit,
    keepaliveOn: Boolean, onKeepalive: (Boolean) -> Unit,
    preset: AwgPreset, onPreset: (AwgPreset) -> Unit,
    magic: MagicHeaders, onMagic: (MagicHeaders) -> Unit,
    excludeLan: Boolean, onExcludeLan: (Boolean) -> Unit,
    excludedServices: SnapshotStateList<String>
) {
    Card {
        Column(Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {

            Text("Эндпоинт", style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = endpointMode == "cloudflare",
                    onClick = { onEndpointMode("cloudflare") },
                    label = { Text("Cloudflare: случайный IP:порт") })
                FilterChip(selected = endpointMode == "custom",
                    onClick = { onEndpointMode("custom") },
                    label = { Text("Свой") })
            }
            if (endpointMode == "custom") {
                OutlinedTextField(value = customEndpoint, onValueChange = onCustomEndpoint,
                    label = { Text("host:port, напр. 162.159.192.5:2408") },
                    singleLine = true, modifier = Modifier.fillMaxWidth())
            }

            Text("DNS", style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.horizontalScroll(rememberScrollState())) {
                FilterChip(selected = dnsMode == "1.1.1.1", onClick = { onDnsMode("1.1.1.1") },
                    label = { Text("1.1.1.1") })
                FilterChip(selected = dnsMode == "8.8.8.8", onClick = { onDnsMode("8.8.8.8") },
                    label = { Text("8.8.8.8") })
                FilterChip(selected = dnsMode == "both", onClick = { onDnsMode("both") },
                    label = { Text("1.1.1.1 + 8.8.8.8") })
                FilterChip(selected = dnsMode == "custom", onClick = { onDnsMode("custom") },
                    label = { Text("Свой") })
            }
            if (dnsMode == "custom") {
                OutlinedTextField(value = customDns, onValueChange = onCustomDns,
                    label = { Text("DNS-серверы через запятую") },
                    singleLine = true, modifier = Modifier.fillMaxWidth())
            }

            Text("MTU", style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = mtuMode == "off", onClick = { onMtuMode("off") },
                    label = { Text("Авто") })
                FilterChip(selected = mtuMode == "1280", onClick = { onMtuMode("1280") },
                    label = { Text("1280") })
                FilterChip(selected = mtuMode == "1420", onClick = { onMtuMode("1420") },
                    label = { Text("1420") })
            }

            Text("Обфускация AWG (junk-пакеты)", style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.horizontalScroll(rememberScrollState())) {
                FilterChip(selected = preset == AwgPreset.WARPGEN,
                    onClick = { onPreset(AwgPreset.WARPGEN) },
                    label = { Text("как warp-generation") })
                FilterChip(selected = preset == AwgPreset.RANDOM_JUNK,
                    onClick = { onPreset(AwgPreset.RANDOM_JUNK) },
                    label = { Text("случайные junk") })
            }

            Text("Special-junk I1/I2 (AWG 3.x)", style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.horizontalScroll(rememberScrollState())) {
                FilterChip(selected = magic == MagicHeaders.BLOB_A,
                    onClick = { onMagic(MagicHeaders.BLOB_A) },
                    label = { Text("I1 (как на сайте)") })
                FilterChip(selected = magic == MagicHeaders.BLOB_B,
                    onClick = { onMagic(MagicHeaders.BLOB_B) }, label = { Text("I1+I2 (SIP)") })
                FilterChip(selected = magic == MagicHeaders.OFF,
                    onClick = { onMagic(MagicHeaders.OFF) }, label = { Text("выкл") })
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("IPv6 (::/0)", style = MaterialTheme.typography.bodyMedium)
                }
                Switch(checked = ipv6, onCheckedChange = onIpv6)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("PersistentKeepalive 25", style = MaterialTheme.typography.bodyMedium)
                }
                Switch(checked = keepaliveOn, onCheckedChange = onKeepalive)
            }

            Text("Раздельное туннелирование (исключить из VPN)",
                style = MaterialTheme.typography.titleSmall)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = excludeLan, onCheckedChange = onExcludeLan)
                Spacer(Modifier.size(4.dp))
                Text("Локальная сеть (LAN)", style = MaterialTheme.typography.bodyMedium)
            }
            val services = listOf(
                "telegram" to "Telegram", "youtube" to "YouTube", "discord" to "Discord",
                "whatsapp" to "WhatsApp", "instagram" to "Instagram", "facebook" to "Facebook",
                "viber" to "Viber", "twitter" to "Twitter/X"
            )
            FlowChips(
                items = services,
                selected = excludedServices,
                onToggle = { id ->
                    if (id in excludedServices) excludedServices.remove(id)
                    else excludedServices.add(id)
                }
            )
        }
    }
}

/** Простая «сетка» чипов с переносом строк. */
@Composable
private fun FlowChips(
    items: List<Pair<String, String>>,
    selected: SnapshotStateList<String>,
    onToggle: (String) -> Unit
) {
    var i = 0
    while (i < items.size) {
        val rowItems = items.subList(i, minOf(i + 4, items.size))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for ((id, label) in rowItems) {
                FilterChip(selected = id in selected, onClick = { onToggle(id) },
                    label = { Text(label, style = MaterialTheme.typography.labelSmall) })
            }
        }
        i += 4
    }
}

/** Генерация QR-кода (zxing). */
private fun makeQr(text: String, size: Int = 640): Bitmap {
    val hints = mapOf(
        EncodeHintType.MARGIN to 1,
        EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M
    )
    val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, hints)
    val pixels = IntArray(size * size)
    for (y in 0 until size) for (x in 0 until size) {
        pixels[y * size + x] =
            if (matrix.get(x, y)) android.graphics.Color.BLACK else android.graphics.Color.WHITE
    }
    return Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).apply {
        setPixels(pixels, 0, size, 0, 0, size, size)
    }
}
