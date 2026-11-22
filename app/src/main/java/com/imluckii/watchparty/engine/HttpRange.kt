package com.imluckii.watchparty.engine

/** An inclusive byte range inside a file. */
internal data class ByteRange(val start: Long, val endInclusive: Long) {
    val length: Long get() = endInclusive - start + 1
}

internal sealed class RangeRequest {
    data class Full(val size: Long) : RangeRequest()
    data class Partial(val range: ByteRange, val size: Long) : RangeRequest()
    data class Unsatisfiable(val size: Long) : RangeRequest()
    data object Malformed : RangeRequest()
}

/**
 * Parses the single-range form of `Range: bytes=…`. Media3 only sends single ranges; a
 * multi-range request is rejected rather than served incorrectly.
 */
internal object HttpRange {

    fun parse(header: String?, size: Long): RangeRequest {
        if (header.isNullOrBlank()) return RangeRequest.Full(size)
        val value = header.trim()
        if (!value.startsWith("bytes=", ignoreCase = true)) return RangeRequest.Malformed
        val spec = value.substring(6).trim()
        if (spec.isEmpty() || spec.contains(',')) return RangeRequest.Malformed
        if (size <= 0) return RangeRequest.Unsatisfiable(size)

        val dash = spec.indexOf('-')
        if (dash < 0) return RangeRequest.Malformed
        val startText = spec.substring(0, dash).trim()
        val endText = spec.substring(dash + 1).trim()

        if (startText.isEmpty()) {
            val suffix = endText.toLongOrNull() ?: return RangeRequest.Malformed
            if (suffix <= 0) return RangeRequest.Unsatisfiable(size)
            val start = (size - suffix).coerceAtLeast(0)
            return RangeRequest.Partial(ByteRange(start, size - 1), size)
        }

        val start = startText.toLongOrNull() ?: return RangeRequest.Malformed
        if (start < 0 || start >= size) return RangeRequest.Unsatisfiable(size)
        val end = if (endText.isEmpty()) {
            size - 1
        } else {
            endText.toLongOrNull() ?: return RangeRequest.Malformed
        }
        if (end < start) return RangeRequest.Malformed
        return RangeRequest.Partial(ByteRange(start, end.coerceAtMost(size - 1)), size)
    }

    fun contentRange(range: ByteRange, size: Long): String =
        "bytes ${range.start}-${range.endInclusive}/$size"

    fun unsatisfiedContentRange(size: Long): String = "bytes */$size"
}
