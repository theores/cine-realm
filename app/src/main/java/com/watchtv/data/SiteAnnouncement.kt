package com.watchtv.data

import java.security.MessageDigest
import org.json.JSONObject

data class SiteAnnouncement(val title: String, val markdown: String, val fingerprint: String) {
    companion object {
        internal fun parse(config: JSONObject, versionName: String): SiteAnnouncement? {
            val notice = config.optJSONObject("notice") ?: return null
            if (!EcoParser.boolean(config, "state") || !EcoParser.boolean(notice, "enabled", false) ||
                !EcoParser.boolean(notice, "showInApp")) return null
            val markdown = EcoParser.text(notice, "content").trim()
            if (markdown.isEmpty()) return null
            val target = EcoParser.text(notice, "appVersion").ifBlank { EcoParser.text(notice, "version") }
            val versions = target.split(Regex("[,;\\s]+")).map { it.lowercase().removePrefix("v") }.filter(String::isNotEmpty)
            val current = versionName.lowercase().removePrefix("v")
            if (versions.isNotEmpty() && versions.none { it == "*" || it == "all" || it == current }) return null
            val title = EcoParser.text(notice, "title").trim().ifBlank { "站点公告" }
            val payload = org.json.JSONArray(listOf(EcoParser.text(notice, "id"), title, markdown)).toString()
            val fingerprint = MessageDigest.getInstance("SHA-256").digest(payload.toByteArray()).joinToString("") { "%02x".format(it) }
            return SiteAnnouncement(title, markdown, fingerprint)
        }
    }
}
