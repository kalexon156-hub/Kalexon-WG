package com.example.awgwarp

import android.content.Context
import java.io.File

/** Одна запись списка туннелей. */
data class TunnelEntry(
    val name: String,     // имя туннеля (требования AmneziaWG: [a-zA-Z0-9_=+.-]{1,15})
    val fileName: String, // имя файла .conf в filesDir/tunnels
    val createdAt: Long
)

/**
 * Хранение туннелей как .conf-файлов в приватном каталоге приложения
 * (filesDir/tunnels) — так же, как их хранит клиент AmneziaWG.
 */
object TunnelFileStore {

    private fun dir(ctx: Context): File =
        File(ctx.filesDir, "tunnels").apply { mkdirs() }

    /** Имя туннеля из имени файла (без .conf). */
    private fun nameOf(file: File): String =
        file.name.removeSuffix(".conf")

    fun list(ctx: Context): List<TunnelEntry> =
        dir(ctx).listFiles { f -> f.extension == "conf" }
            ?.sortedByDescending { it.lastModified() }
            ?.map { TunnelEntry(nameOf(it), it.name, it.lastModified()) }
            ?: emptyList()

    /** Сохраняет конфиг, возвращает имя туннеля. */
    fun save(ctx: Context, config: String, desiredName: String? = null): TunnelEntry {
        val d = dir(ctx)
        var name = (desiredName ?: "warp")
            .filter { it.isLetterOrDigit() || it in "_.+-=" }
            .take(15)
            .ifEmpty { "warp" }

        // Уникальность имени
        var candidate = name
        var i = 2
        while (File(d, "$candidate.conf").exists()) {
            val suffix = i.toString()
            candidate = name.take(15 - suffix.length) + suffix
            if (candidate == name) name = "warp"
            i++
        }
        val file = File(d, "$candidate.conf")
        file.writeText(config)
        return TunnelEntry(candidate, file.name, file.lastModified())
    }

    fun read(ctx: Context, fileName: String): String? {
        val f = File(dir(ctx), fileName)
        return if (f.exists()) f.readText() else null
    }

    fun delete(ctx: Context, fileName: String): Boolean =
        File(dir(ctx), fileName).delete()
}
