package com.mihomo.tproxy.core

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL
import java.security.MessageDigest

/** Checks GitHub releases for a newer mihomo core and downloads it. */
object CoreUpdater {

    data class Release(
        val version: String,
        val url: String,
        val size: Long,
        val sha256: String = ""
    )

    private val GEO_URLS = mapOf(
        "geoip.metadb" to listOf(
            "https://github.com/MetaCubeX/meta-rules-dat/releases/download/latest/geoip.metadb",
            "https://fastly.jsdelivr.net/gh/MetaCubeX/meta-rules-dat@release/geoip.metadb",
            "https://gh-proxy.com/https://github.com/MetaCubeX/meta-rules-dat/releases/download/latest/geoip.metadb"
        ),
        "geosite.dat" to listOf(
            "https://github.com/MetaCubeX/meta-rules-dat/releases/download/latest/geosite.dat",
            "https://fastly.jsdelivr.net/gh/MetaCubeX/meta-rules-dat@release/geosite.dat",
            "https://gh-proxy.com/https://github.com/MetaCubeX/meta-rules-dat/releases/download/latest/geosite.dat"
        )
    )

    private fun open(url: String, useProxy: Boolean, timeout: Int, proxyPort: Int = 7890): HttpURLConnection {
        val u = URL(url)
        val c = (if (useProxy)
            u.openConnection(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", proxyPort)))
        else u.openConnection()) as HttpURLConnection
        c.connectTimeout = timeout
        c.readTimeout = timeout
        c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", "MihomoTProxy/1.0")
        return c
    }

    data class AppRelease(val tag: String, val notes: String, val apkUrl: String)

    /** Reads the tag from the /releases/latest redirect (works even when the API is rate-limited). */
    fun tagFromRedirect(repo: String, useProxy: Boolean, proxyPort: Int = 7890): String? {
        for (base in listOf("https://github.com/", "https://gh-proxy.com/https://github.com/")) {
            val url = base + repo + "/releases/latest"
            val loc = runCatching {
                val c = open(url, useProxy, 12000, proxyPort)
                try {
                    c.instanceFollowRedirects = false
                    c.responseCode
                    c.getHeaderField("Location")
                } finally { c.disconnect() }
            }.getOrNull() ?: continue
            if (!loc.isNullOrBlank()) {
                val tag = loc.substringAfterLast("/")
                if (tag.startsWith("v")) return tag
            }
        }
        return null
    }

    /** Latest release of an arbitrary repo, including notes and the APK asset link. */
    fun latestRelease(repo: String, useProxy: Boolean, proxyPort: Int = 7890): AppRelease? {
        val apis = listOf(
            "https://api.github.com/repos/" + repo + "/releases/latest",
            "https://gh-proxy.com/https://api.github.com/repos/" + repo + "/releases/latest"
        )
        for (api in apis) {
            val body = runCatching {
                val c = open(api, useProxy, 12000, proxyPort)
                try {
                    if (c.responseCode !in 200..299) null else c.inputStream.bufferedReader().readText()
                } finally { c.disconnect() }
            }.getOrNull() ?: continue
            val j = runCatching { JSONObject(body) }.getOrNull() ?: continue
            val tag = j.optString("tag_name")
            if (tag.isBlank()) continue
            val notes = j.optString("body", "")
            var apk = ""
            val assets = j.optJSONArray("assets")
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val a = assets.optJSONObject(i) ?: continue
                    val name = a.optString("name")
                    if (name.endsWith(".apk", true)) { apk = a.optString("browser_download_url"); break }
                }
            }
            return AppRelease(tag, notes, apk)
        }
        return null
    }

    /** Latest release tag of an arbitrary repo (used by the app's own update check). */
    fun latestTag(repo: String, useProxy: Boolean, proxyPort: Int = 7890): String? {
        val apis = listOf(
            "https://api.github.com/repos/" + repo + "/releases/latest",
            "https://gh-proxy.com/https://api.github.com/repos/" + repo + "/releases/latest"
        )
        for (api in apis) {
            val body = runCatching {
                val c = open(api, useProxy, 12000, proxyPort)
                try {
                    if (c.responseCode !in 200..299) null else c.inputStream.bufferedReader().readText()
                } finally { c.disconnect() }
            }.getOrNull() ?: continue
            val tag = runCatching { JSONObject(body).optString("tag_name") }.getOrNull()
            if (!tag.isNullOrBlank()) return tag
        }
        return null
    }

    fun check(useProxy: Boolean, proxyPort: Int = 7890): Release? {
        val apis = listOf(
            "https://api.github.com/repos/MetaCubeX/mihomo/releases/latest",
            "https://gh-proxy.com/https://api.github.com/repos/MetaCubeX/mihomo/releases/latest"
        )
        for (api in apis) {
            val body = runCatching {
                val c = open(api, useProxy, 12000, proxyPort)
                try {
                    if (c.responseCode !in 200..299) null else c.inputStream.bufferedReader().readText()
                } finally { c.disconnect() }
            }.getOrNull() ?: continue
            val j = runCatching { JSONObject(body) }.getOrNull() ?: continue
            val tag = j.optString("tag_name")
            val assets = j.optJSONArray("assets") ?: continue
            for (i in 0 until assets.length()) {
                val a = assets.optJSONObject(i) ?: continue
                val name = a.optString("name")
                if (name.startsWith("mihomo-android-arm64-v8-") && name.endsWith(".gz")) {
                    val digest = a.optString("digest", "")
                        .substringAfter("sha256:", "")
                        .trim()
                        .lowercase()
                        .takeIf { it.matches(Regex("[0-9a-f]{64}")) }
                        .orEmpty()
                    return Release(tag, a.optString("browser_download_url"), a.optLong("size", 0), digest)
                }
            }
        }
        return null
    }

    /** Downloads the complete .gz asset into memory, falling back to a mirror prefix. */
    fun download(
        url: String,
        useProxy: Boolean,
        expectedSize: Long = 0L,
        proxyPort: Int = 7890,
        expectedSha256: String = "",
        onProgress: (Int) -> Unit
    ): ByteArray? {
        val out = ByteArrayOutputStream()
        val ok = downloadInto(
            url = url,
            useProxy = useProxy,
            expectedSize = expectedSize,
            proxyPort = proxyPort,
            expectedSha256 = expectedSha256,
            onProgress = onProgress
        ) {
            out.reset()
            out
        }
        return if (ok && out.size() > 0) out.toByteArray() else null
    }

    /** Streams the complete .gz asset directly to [dest] to avoid large heap allocations. */
    fun downloadToFile(
        url: String,
        dest: File,
        useProxy: Boolean,
        expectedSize: Long = 0L,
        proxyPort: Int = 7890,
        expectedSha256: String = "",
        onProgress: (Int) -> Unit
    ): Boolean {
        dest.parentFile?.mkdirs()
        val ok = downloadInto(
            url = url,
            useProxy = useProxy,
            expectedSize = expectedSize,
            proxyPort = proxyPort,
            expectedSha256 = expectedSha256,
            onProgress = onProgress
        ) {
            dest.delete()
            dest.outputStream()
        }
        if (!ok) dest.delete()
        return ok && dest.length() > 0L
    }

    /** Downloads geoip.metadb or geosite.dat with mirror fallback and binary integrity sanity checks. */
    fun downloadGeoAsset(
        fileName: String,
        dest: File,
        useProxy: Boolean,
        proxyPort: Int = 7890,
        onProgress: (Int) -> Unit
    ): Boolean {
        val urls = GEO_URLS[fileName] ?: return false
        dest.parentFile?.mkdirs()
        val attempts = buildList {
            if (useProxy) {
                urls.forEach { add(it to true) }
            }
            urls.forEach { add(it to false) }
        }
        for ((candidate, viaProxy) in attempts) {
            val ok = runCatching {
                val c = open(candidate, viaProxy, 15000, proxyPort)
                c.readTimeout = 35000
                try {
                    if (c.responseCode !in 200..299) return@runCatching false
                    val total = c.contentLengthLong
                    if (total in 0L..999_999L) return@runCatching false
                    dest.delete()
                    dest.outputStream().use { out ->
                        c.inputStream.use { input ->
                            val buf = ByteArray(64 * 1024)
                            var sum = 0L
                            while (true) {
                                val read = input.read(buf)
                                if (read < 0) break
                                if (read == 0) continue
                                if (sum == 0L) {
                                    val head = String(buf, 0, minOf(read, 64), Charsets.UTF_8).trimStart()
                                    if (head.startsWith("<")) {
                                        throw java.io.IOException("返回了 HTML 页面")
                                    }
                                }
                                sum += read
                                if (total > 0L && sum > total) {
                                    throw java.io.IOException("响应字节数超过声明大小")
                                }
                                out.write(buf, 0, read)
                                if (total > 0L) onProgress((sum * 100 / total).toInt().coerceIn(0, 100))
                            }
                            if (sum < 1_000_000L || (total > 0L && sum != total)) {
                                throw java.io.IOException("文件不完整")
                            }
                        }
                    }
                    true
                } finally {
                    c.disconnect()
                }
            }.getOrDefault(false)
            if (ok && dest.length() >= 1_000_000L) return true
            dest.delete()
        }
        return false
    }

    private fun downloadInto(
        url: String,
        useProxy: Boolean,
        expectedSize: Long,
        proxyPort: Int = 7890,
        expectedSha256: String = "",
        onProgress: (Int) -> Unit,
        openTarget: () -> OutputStream
    ): Boolean {
        val wantedSha = expectedSha256.trim().lowercase()
        val candidates = listOf(url, "https://gh-proxy.com/" + url)
        for (candidate in candidates) {
            val ok = runCatching {
                val c = open(candidate, useProxy, 20000, proxyPort)
                c.readTimeout = 30000
                try {
                    if (c.responseCode !in 200..299) return@runCatching false
                    val total = c.contentLengthLong
                    if (total == 0L || (expectedSize > 0L && total >= 0L && total != expectedSize)) {
                        return@runCatching false
                    }
                    val digest = if (wantedSha.isNotEmpty()) MessageDigest.getInstance("SHA-256") else null
                    openTarget().use { out ->
                        c.inputStream.use { input ->
                            val buf = ByteArray(64 * 1024)
                            var sum = 0L
                            while (true) {
                                val read = input.read(buf)
                                if (read < 0) break
                                if (read == 0) continue
                                sum += read
                                if ((total > 0L && sum > total) ||
                                    (expectedSize > 0L && sum > expectedSize)) {
                                    throw IOException("响应字节数超过声明大小")
                                }
                                out.write(buf, 0, read)
                                digest?.update(buf, 0, read)
                                if (total > 0L) onProgress((sum * 100 / total).toInt().coerceIn(0, 100))
                            }
                            if (sum <= 0L || (total > 0L && sum != total) ||
                                (expectedSize > 0L && sum != expectedSize)) {
                                throw IOException("下载不完整")
                            }
                        }
                    }
                    if (digest != null) {
                        val actual = digest.digest().joinToString("") { "%02x".format(it) }
                        if (actual != wantedSha) throw IOException("SHA-256 校验失败")
                    }
                    true
                } finally { c.disconnect() }
            }.getOrDefault(false)
            if (ok) return true
        }
        return false
    }

    fun isNewer(latest: String, current: String): Boolean {
        fun parts(v: String) = v.removePrefix("v").split(".", "-").mapNotNull { it.toIntOrNull() }
        val a = parts(latest)
        val b = parts(current)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }
}
