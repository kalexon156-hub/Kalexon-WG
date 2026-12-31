package com.example.awgwarp

import java.security.SecureRandom

/**
 * Пресеты обфускации. ВАЖНО: WARP-сервер Cloudflare — обычный WireGuard,
 * поэтому типы заголовков и паддинг всегда остаются стандартными
 * (S1–S4 = 0, H1–H4 = 1,2,3,4), как в конфигах warp-generation.
 * Обфускация — только junk-пакетами (Jc/Jmin/Jmax) и special-junk (I1/I2),
 * которые сервер игнорирует, а DPI видит мусор.
 */
enum class AwgPreset { WARPGEN, RANDOM_JUNK }

/** Magic-заголовки AWG 3.x (special-junk пакеты I1/I2). */
enum class MagicHeaders { OFF, BLOB_A, BLOB_B }

/** Опции генерации (как на warp-generation-config.github.io). */
data class GenOptions(
    val endpoint: String,            // host:port, напр. "162.159.192.5:2408"
    val dns: List<String>,          // ["1.1.1.1"] / ["8.8.8.8"] / ...
    val mtu: Int?,                   // null — не писать строку MTU
    val ipv6: Boolean,               // маршрутизировать ::/0
    val keepalive: Int?,             // null — выключено
    val preset: AwgPreset,
    val magic: MagicHeaders,
    val excludeLan: Boolean,
    val excludedServices: Set<String>
)

/** Сборка текста AWG-конфига. */
object AwgConfig {

    /** Приватные/служебные сети для исключения LAN (как на сайте-генераторе). */
    private val LAN = listOf(
        "10.0.0.0/8", "127.0.0.0/8", "169.254.0.0/16",
        "172.16.0.0/12", "192.168.0.0/16", "0.0.0.0/8", "240.0.0.0/4"
    )

    /** IPv6 кусками — так делает warp-generation, чтобы не было «чистого» ::/0. */
    private val IPV6_CHUNKS = listOf(
        "::/1", "8000::/2", "c000::/3", "e000::/4", "f000::/5",
        "f800::/6", "fe00::/9", "fec0::/10", "ff00::/8"
    )

    /**
     * @param amnezia false — чистый WireGuard-конфиг (без обфускации),
     *                для экспорта в другие клиенты.
     */
    fun build(acc: WarpAccount, opts: GenOptions, amnezia: Boolean): String {
        val sb = StringBuilder()
        sb.append("[Interface]\n")
        sb.append("PrivateKey = ${acc.privateKeyB64}\n")
        if (opts.ipv6) {
            sb.append("Address = ${acc.addressV4}/32, ${acc.addressV6}/128\n")
        } else {
            sb.append("Address = ${acc.addressV4}/32\n")
        }
        sb.append("DNS = ${opts.dns.joinToString(", ")}\n")
        opts.mtu?.let { sb.append("MTU = $it\n") }

        if (amnezia) {
            // Обязательные для WARP стандартные значения: без паддинга и
            // со стандартными типами заголовков (иначе сервер не отвечает).
            sb.append("S1 = 0\n")
            sb.append("S2 = 0\n")
            sb.append("S3 = 0\n")
            sb.append("S4 = 0\n")

            when (opts.preset) {
                AwgPreset.WARPGEN -> {
                    // Junk-пакеты как на warp-generation-config.github.io
                    sb.append("Jc = 6\n")
                    sb.append("Jmin = 10\n")
                    sb.append("Jmax = 50\n")
                }
                AwgPreset.RANDOM_JUNK -> {
                    // Случайные junk-пакеты в безопасных пределах
                    val r = SecureRandom()
                    val jc = 3 + r.nextInt(6)        // 3..8
                    val jmin = 10 + r.nextInt(41)   // 10..50
                    val jmax = jmin + 20 + r.nextInt(31) // jmin+20..jmin+50
                    sb.append("Jc = $jc\n")
                    sb.append("Jmin = $jmin\n")
                    sb.append("Jmax = $jmax\n")
                }
            }

            // Стандартные типы заголовков — WARP отвечает именно ими
            sb.append("H1 = 1\n")
            sb.append("H2 = 2\n")
            sb.append("H3 = 3\n")
            sb.append("H4 = 4\n")

            when (opts.magic) {
                MagicHeaders.BLOB_A ->
                    sb.append("I1 = <b 0x${ServiceIps.i1BlobA}>\n")
                MagicHeaders.BLOB_B -> {
                    sb.append("I1 = <b 0x${ServiceIps.i1BlobB}>\n")
                    sb.append("I2 = <b 0x${ServiceIps.i2Blob}>\n")
                }
                MagicHeaders.OFF -> {}
            }
        }

        sb.append("\n[Peer]\n")
        sb.append("PublicKey = ${acc.serverPublicKeyB64}\n")

        // AllowedIPs: всё, кроме исключений (LAN/сервисы)
        val excludedV4 = buildList {
            if (opts.excludeLan) addAll(LAN)
            opts.excludedServices.forEach { id ->
                ServiceIps.services[id]?.let { addAll(splitV4(it)) }
            }
        }
        val allowed = IpMath.complementAsCidrs(excludedV4)
        sb.append("AllowedIPs = ${allowed.joinToString(", ")}")
        if (opts.ipv6) sb.append(", ${IPV6_CHUNKS.joinToString(", ")}")
        sb.append("\n")

        sb.append("Endpoint = ${opts.endpoint}\n")
        opts.keepalive?.let { sb.append("PersistentKeepalive = $it\n") }
        return sb.toString()
    }

    /** Из списка CIDR берём только IPv4 (сервисные списки содержат только IPv4). */
    private fun splitV4(cidrs: String): List<String> =
        cidrs.split(',').map { it.trim() }.filter { it.isNotEmpty() }

    /**
     * Случайный числовой эндпоинт Cloudflare WARP (как warp-generation):
     * числовой префикс + случайный хост + случайный порт.
     * Домен engage.cloudflareclient.com сознательно не используется —
     * в РФ его DNS часто блокируется.
     */
    fun randomEndpoint(r: SecureRandom = SecureRandom()): String {
        val prefixes = ServiceIps.warpPrefixes.filter { it != "engage.cloudflareclient.com" }
        val prefix = prefixes[r.nextInt(prefixes.size)]
        val port = ServiceIps.warpPorts[r.nextInt(ServiceIps.warpPorts.size)]
        return "$prefix${r.nextInt(10) + 1}:$port"
    }
}
