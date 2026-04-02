package com.yourplugin.acp.process

import java.io.InputStream

/**
 * Wraps an agent's stdout stream and patches malformed `env_var` auth methods
 * that are missing the required `varName` field.
 *
 * Some ACP adapters (e.g. @zed-industries/codex-acp) send:
 *   {"type":"env_var","id":"openai-key","description":"..."}
 * but the ACP SDK requires `varName` to be present. This patching stream
 * injects a default `varName` so deserialization doesn't crash.
 */
class EnvVarAuthPatchingInputStream(delegate: InputStream) : InputStream() {
    private val reader = delegate.bufferedReader()
    private var pending: ByteArray? = null
    private var pos = 0

    override fun read(): Int {
        val buf = ensurePending() ?: return -1
        return buf[pos++].toInt() and 0xFF
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        val buf = ensurePending() ?: return -1
        val count = minOf(len, buf.size - pos)
        System.arraycopy(buf, pos, b, off, count)
        pos += count
        return count
    }

    private fun ensurePending(): ByteArray? {
        val buf = pending
        if (buf != null && pos < buf.size) return buf
        val line = reader.readLine() ?: return null
        val patched = patchLine(line)
        return (patched + "\n").toByteArray(Charsets.UTF_8).also {
            pending = it
            pos = 0
        }
    }

    private fun patchLine(line: String): String {
        if (!line.contains("\"env_var\"") || line.contains("\"varName\"")) return line
        return line.replace("\"env_var\"", "\"env_var\",\"varName\":\"OPENAI_API_KEY\"")
    }
}
