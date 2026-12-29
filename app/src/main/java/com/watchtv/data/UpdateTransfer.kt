package com.watchtv.data

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest

internal fun verifyDigest(file: File, release: Release) {
    check(file.isFile && file.length() == release.size)
    val sha = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(65536)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            sha.update(buffer, 0, n)
        }
    }
    check(sha.digest().joinToString("") { "%02x".format(it) } == release.hash)
}

// Partial files are keyed by the digest of this exact channel build.
internal suspend fun transferUpdate(client: OkHttpClient, release: Release, part: File,
    register: (Call) -> Unit, progress: suspend (Int) -> Unit) {
    val context = currentCoroutineContext()
    if (part.length() > release.size) check(part.delete())
    var offset = part.length()
    while (offset < release.size) {
        context.ensureActive()
        val request = Request.Builder().url(release.url).header("Accept-Encoding", "identity")
        if (offset > 0) request.header("Range", "bytes=$offset-")
        val call = client.newCall(request.build())
        register(call)
        context.ensureActive()
        call.execute().use { response ->
            val expected = "bytes $offset-${release.size - 1}/${release.size}"
            if (offset > 0 && (response.code == 416 ||
                    response.code == 206 && response.header("Content-Range") != expected)) {
                check(part.delete())
                offset = 0
                return@use
            }
            if (response.code == 200) offset = 0
            else if (response.code != 206 || response.header("Content-Range") != expected)
                throw IOException("HTTP ${response.code}")
            var percent = (offset * 100 / release.size).toInt()
            progress(percent)
            val input = requireNotNull(response.body).byteStream()
            FileOutputStream(part, offset > 0).use { output ->
                val buffer = ByteArray(65536)
                while (true) {
                    context.ensureActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (offset + count > release.size) throw IllegalStateException("Unexpected size")
                    output.write(buffer, 0, count)
                    offset += count
                    val next = (offset * 100 / release.size).toInt()
                    if (next != percent) {
                        percent = next
                        progress(next)
                    }
                }
            }
            if (offset != release.size) throw IOException("Incomplete download")
        }
    }
    context.ensureActive()
    verifyDigest(part, release)
}
