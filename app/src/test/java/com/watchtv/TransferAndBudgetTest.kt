package com.watchtv

import com.watchtv.data.Release
import com.watchtv.data.transferUpdate
import kotlinx.coroutines.runBlocking
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import java.security.MessageDigest

class TransferAndBudgetTest {
    @Test fun isolatedSlowFramesDoNotForceReduction() {
        val budget = FrameBudget()
        repeat(60) { assertFalse(budget.sample(24, 10)) }
        repeat(60) { assertFalse(budget.sample(14, 10)) }
        repeat(119) { assertFalse(budget.sample(24, 10)) }
        assertTrue(budget.sample(24, 10))
        assertFalse(budget.sample(24, 10))
    }

    @Test fun resumeAndFullResponsesAreVerified() = runBlocking {
        val bytes = "abcdef"
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray()).joinToString("") { "%02x".format(it) }
        val release = Release("2.0.0", 2000000, "", "https://example.org/update", 6, hash)
        for (code in listOf(200, 206, 416, 999)) {
            val part = kotlin.io.path.createTempFile().toFile()
            try {
                part.writeText("abc")
                val requests = mutableListOf<String?>()
                val client = OkHttpClient.Builder().addInterceptor { chain ->
                    requests.add(chain.request().header("Range"))
                    val status = if (requests.size > 1) 200 else if (code == 999) 206 else code
                    Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(status)
                        .header("Content-Range", if (code == 999) "bytes 2-5/6" else "bytes 3-5/6")
                        .message("test").body((if (status == 206) "def" else bytes).toResponseBody()).build()
                }.build()
                transferUpdate(client, release, part, {}, {})
                assertEquals(bytes, part.readText())
                assertEquals(if (code == 416 || code == 999) listOf("bytes=3-", null) else listOf("bytes=3-"), requests)
                part.writeText("badapk")
                try {
                    transferUpdate(client, release, part, {}, {})
                    fail("bad digest")
                } catch (_: IllegalStateException) { }
            } finally { part.delete() }
        }
    }
}
