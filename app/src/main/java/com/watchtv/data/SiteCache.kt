package com.watchtv.data

import org.json.JSONArray
import java.io.File
import java.security.MessageDigest

// Two bounded snapshots in cacheDir, never exported by settings transfer.
internal class SiteCache(private val dir: File) {
    private val channels = dir.resolve("site-channels")
    private val cards = dir.resolve("site-cards")
    val size get() = channels.length() + cards.length()
    fun clear() = synchronized(lock) { channels.delete(); cards.delete() }

    fun channels(site: ViewerApi, now: Long): Pair<Long, List<LiveChannel>>? =
        read(channels, site, now, 24 * HOUR)?.let { (timestamp, rows) ->
            timestamp to ChannelCodec.decode(rows)
        }

    fun saveChannels(site: ViewerApi, list: List<LiveChannel>) =
        write(channels, site, ChannelCodec.encode(list))

    fun cards(site: ViewerApi): List<Movie> =
        read(cards, site, System.currentTimeMillis(), 14 * 24 * HOUR)?.second?.let(EcoParser::movies).orEmpty()

    fun saveCards(site: ViewerApi, list: List<Movie>) {
        write(cards, site, JSONArray(list.take(500).map {
            RecordCodec.encodeMovie(it.copy(description = "", actor = "", director = ""))
        }))
    }

    private fun key(site: ViewerApi, file: File): ByteArray {
        val session = site.session()
        val viewer = site.viewer?.id ?: site.config.viewerId.takeIf { it > 0 } ?: -1L
        require(viewer < 0 || session.isNotBlank())
        return MessageDigest.getInstance("SHA-256").digest(
            "local-cache-v1|${if (file == channels) "channels-v2" else file.name}|${site.config.origin}|$viewer|$session".toByteArray())
    }

    private fun read(file: File, site: ViewerApi, now: Long, ttl: Long) = runCatching {
        val (timestamp, bytes) = synchronized(lock) {
            file.inputStream().use {
                val time = file.lastModified()
                require(now - time in 0 until ttl && file.length() in 28L..(LIMIT + 28L))
                time to it.readBytes()
            }
        }
        timestamp to JSONArray(String(SyncCrypto.open(bytes, key(site, file)), Charsets.UTF_8))
    }.getOrNull()

    private fun write(file: File, site: ViewerApi, rows: JSONArray) {
        runCatching {
            val bytes = rows.toString().toByteArray()
            if (bytes.size > LIMIT) { synchronized(lock) { file.delete() }; return }
            val encrypted = SyncCrypto.seal(bytes, key(site, file))
            synchronized(lock) {
                val tmp = dir.resolve(file.name + ".tmp")
                try {
                    tmp.writeBytes(encrypted)
                    if (!tmp.renameTo(file)) {
                        // Some filesystems do not allow replacing an existing destination.
                        file.delete()
                        check(tmp.renameTo(file))
                    }
                } finally { tmp.delete() }
            }
        }
    }

    companion object {
        private val lock = Any()
        private const val HOUR = 3_600_000L
        private const val LIMIT = 4 * 1024 * 1024
    }
}

// Use only matching records from the active site, without starting speculative play requests.
internal fun Movie.withDetailFallback(other: Movie?): Movie {
    if (other == null || other.id != id || name == "影片已下架" || other.name == "影片已下架") return this
    return withCardDetails(other).copy(description = description.ifBlank { other.description },
        director = director.ifBlank { other.director }, actor = actor.ifBlank { other.actor })
}

// Session-only: never keep playable links or use an old catalogue to start playback.
internal class DetailPreviews {
    private val entries = LinkedHashMap<String, PlayInfo>()
    fun clear() = entries.clear()

    fun remember(info: PlayInfo) {
        val id = info.movie.id
        entries.remove(id)
        if (info.lines.sumOf { it.episodes.size } > 4096) return
        entries[id] = info.copy(url = "", lines = info.lines.map { line ->
            line.copy(episodes = line.episodes.map { it.copy(url = "") })
        })
        if (entries.size > 12) entries.remove(entries.keys.first())
    }

    fun preview(card: Movie, history: WatchRecord?): PlayInfo {
        val cached = entries[card.id]
        val local = cached?.movie ?: history?.movie?.takeIf { it.id == card.id }
        val movie = card.withDetailFallback(local)
        val lines = cached?.lines.orEmpty()
        val resume = history?.takeIf { record -> record.movie.id == card.id &&
            lines.any { it.id == record.lineId && record.episode in it.episodes.indices } }
        return PlayInfo(movie, lines, resume?.lineId ?: cached?.lineId.orEmpty(), resume?.episode ?: cached?.episode ?: 0, "")
    }
}

// The account list owns membership and ordering. It often only contains name and poster.
internal fun Movie.withCardDetails(local: Movie?): Movie {
    if (local == null || id != local.id || name == "影片已下架") return this
    return copy(picture = picture.ifBlank { local.picture }, backdrop = backdrop.ifBlank { local.backdrop },
        remarks = remarks.ifBlank { local.remarks }, category = category.ifBlank { local.category },
        year = year.ifBlank { local.year }, score = score.ifBlank { local.score },
        subTitle = subTitle.ifBlank { local.subTitle }, episodeCount = episodeCount ?: local.episodeCount,
        completed = completed ?: local.completed, area = area.ifBlank { local.area })
}
