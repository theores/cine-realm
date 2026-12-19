package com.watchtv.data

import java.io.FilterInputStream
import java.io.InputStream

internal class LimitedInputStream(input: InputStream, private val maximum: Long) : FilterInputStream(input) {
    private var total = 0L
    private fun count(size: Int): Int { if (size > 0) { total += size; require(total <= maximum) { "响应超过大小限制" } }; return size }
    override fun read(): Int = super.read().also { if (it >= 0) count(1) }
    override fun read(buffer: ByteArray, offset: Int, length: Int) = count(`in`.read(buffer, offset, length))
}
