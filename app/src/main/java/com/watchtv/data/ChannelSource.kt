package com.watchtv.data

import android.content.Context
import java.io.File
import java.io.RandomAccessFile
import org.json.JSONObject

internal object ChannelSource {
    // Walle's channel field is routing metadata, never a credential or proof of origin.
    fun resolve(raw: String?): String? {
        if (raw == null || raw.length > 2048 || !raw.startsWith("https://") ||
            raw.any { it !in '!'..'~' || it in "@?#\\%" }) return null
        return runCatching { ServerConfig.parse(raw).origin }.getOrNull()?.takeIf { it == raw.trimEnd('/') }
    }

    // Official single APK builds have no ZIP comment. Bound reads to the signing block.
    fun read(apk: File): String? = runCatching {
        RandomAccessFile(apk, "r").use { f ->
            fun int() = Integer.reverseBytes(f.readInt())
            fun long() = java.lang.Long.reverseBytes(f.readLong())
            f.seek(f.length() - 22)
            require(int() == 0x06054b50)
            f.skipBytes(12)
            val end = int().toLong() - 24
            f.seek(end)
            val size = long()
            require(size in 24..minOf(end + 16, 4194304L))
            require(String(ByteArray(16).also { f.readFully(it) }, Charsets.US_ASCII) == "APK Sig Block 42")
            f.seek(end + 16 - size)
            require(long() == size)
            while (f.filePointer + 12 <= end) {
                val length = long()
                require(length in 4..(end - f.filePointer))
                val next = f.filePointer + length
                if (int() == 0x71777777) {
                    require(length <= 4096)
                    val bytes = ByteArray(length.toInt() - 4)
                    f.readFully(bytes)
                    return resolve(JSONObject(String(bytes, Charsets.UTF_8)).getString("channel"))
                }
                f.seek(next)
            }
            null
        }
    }.getOrNull()

    fun install(context: Context, incoming: String?): String? {
        fun prefs(name: String) = context.getSharedPreferences(name, Context.MODE_PRIVATE)
        val binding = prefs("installation")
        val previous = binding.getString("origin", null)
        // A regular official update carries no label. Keep the installed binding.
        if (incoming == null) return previous
        val app = prefs("watchtv")
        val old = previous ?: app.getString("server", null) ?: app.getString("loginOrigin", null)
        if (old != null && old != incoming) {
            for (name in listOf("viewer_session", "watchtv-live", "watchtv-film-skip", "updates", "watchtv")) {
                check(prefs(name).edit().clear().commit())
            }
            SiteCache(context.cacheDir).clear()
            for (name in listOf("posters", "live-epg", "updates")) {
                context.cacheDir.resolve(name).deleteRecursively()
            }
        }
        if (previous != incoming) check(binding.edit().putString("origin", incoming).commit())
        return incoming
    }
}
