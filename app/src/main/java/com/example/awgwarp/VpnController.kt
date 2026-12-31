package com.example.awgwarp

import android.content.Context
import android.util.Log
import org.amnezia.awg.backend.BackendException
import org.amnezia.awg.backend.GoBackend
import org.amnezia.awg.backend.Statistics
import org.amnezia.awg.backend.Tunnel
import org.amnezia.awg.config.Config
import java.io.ByteArrayInputStream
import java.util.concurrent.Executors

/**
 * Управление туннелем через GoBackend AmneziaWG —
 * тот же движок, что в официальном клиенте AmneziaWG.
 */
object VpnController {

    private const val TAG = "KalexonWG"

    /** Реализация Tunnel из туннельного модуля. */
    class KtTunnel(private val tunnelName: String) : Tunnel {
        @Volatile
        var state: Tunnel.State = Tunnel.State.DOWN
        var onStateChangeCb: ((Tunnel.State) -> Unit)? = null

        override fun getName(): String = tunnelName
        override fun onStateChange(newState: Tunnel.State) {
            state = newState
            Log.i(TAG, "Tunnel $tunnelName -> $newState")
            onStateChangeCb?.invoke(newState)
        }
    }

    private var backend: GoBackend? = null
    private var activeTunnel: KtTunnel? = null
    private val executor = Executors.newSingleThreadExecutor()

    fun backend(ctx: Context): GoBackend =
        backend ?: GoBackend(ctx.applicationContext).also { backend = it }

    /** Поднять туннель с данным конфигом. Блокирующий — вызывать не из UI-потока. */
    @Throws(Exception::class)
    fun up(ctx: Context, name: String, configText: String, cb: (Tunnel.State) -> Unit) {
        val b = backend(ctx)
        val tunnel = KtTunnel(name)
        tunnel.onStateChangeCb = cb
        val config = Config.parse(ByteArrayInputStream(configText.toByteArray(Charsets.UTF_8)))
        b.setState(tunnel, Tunnel.State.UP, config)
        activeTunnel = tunnel
    }

    /** Остановить активный туннель. Блокирующий — вызывать не из UI-потока. */
    @Throws(Exception::class)
    fun down(ctx: Context) {
        val t = activeTunnel ?: return
        backend(ctx).setState(t, Tunnel.State.DOWN, null)
        activeTunnel = null
    }

    fun isActive(name: String?): Boolean = activeTunnel?.name == name && activeTunnel?.state == Tunnel.State.UP

    fun activeName(): String? = activeTunnel?.name

    /** Статистика активного туннеля или null. */
    fun stats(): Statistics? = activeTunnel?.let { backend?.getStatistics(it) }

    fun lastHandshake(): Long = activeTunnel?.let { backend?.getLastHandshake(it) } ?: 0L

    /** Человекочитаемое объяснение ошибки туннеля. */
    fun describeError(e: Exception): String = if (e is BackendException) {
        when (e.reason) {
            BackendException.Reason.VPN_NOT_AUTHORIZED ->
                "Разрешение VPN не получено. Нажми переключатель ещё раз и разреши подключение."
            BackendException.Reason.TUN_CREATION_ERROR ->
                "Не удалось создать туннель. Возможно, конфликт с другим VPN-приложением."
            BackendException.Reason.DNS_RESOLUTION_FAILURE ->
                "Не удалось разрешить адрес сервера. Проверь интернет или смени эндпоинт."
            BackendException.Reason.GO_ACTIVATION_ERROR_CODE ->
                "AmneziaWG-движок не смог подключиться (${e.format.joinToString()}). " +
                    "Попробуй другой порт, пресет или magic-заголовки."
            BackendException.Reason.UNABLE_TO_START_VPN ->
                "Не удалось запустить VPN-службу."
            else -> "Ошибка туннеля: ${e.reason}"
        }
    } else {
        e.message ?: "Неизвестная ошибка"
    }
}
