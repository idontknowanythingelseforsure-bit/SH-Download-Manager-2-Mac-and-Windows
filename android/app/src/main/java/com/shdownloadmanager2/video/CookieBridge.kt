package com.shdownloadmanager2.video

import android.content.Context
import android.webkit.CookieManager
import java.io.File

object CookieBridge {

    fun exportCookiesFile(context: Context, url: String): File? {
        return runCatching {
            val cm = CookieManager.getInstance()
            val origins = linkedSetOf(
                url to hostCookieDomain(url),
                "https://www.instagram.com/" to ".instagram.com",
                "https://www.facebook.com/" to ".facebook.com",
                "https://m.facebook.com/" to ".facebook.com",
                "https://www.youtube.com/" to ".youtube.com",
                "https://m.youtube.com/" to ".youtube.com"
            )

            val entries = linkedMapOf<Pair<String, String>, String>()
            for ((originUrl, cookieDomain) in origins) {
                val raw = cm.getCookie(originUrl).orEmpty()
                if (raw.isBlank()) continue
                for (part in raw.split(";")) {
                    val eq = part.indexOf('=')
                    if (eq <= 0) continue
                    val name = part.substring(0, eq).trim()
                    val value = part.substring(eq + 1).trim()
                    if (name.isNotEmpty() && value.isNotEmpty()) {
                        entries[cookieDomain to name] = value
                    }
                }
            }

            if (entries.isEmpty()) return null

            val outFile = File(context.cacheDir, "webview_cookies.txt")
            val sb = StringBuilder("# Netscape HTTP Cookie File\n")
            for ((key, value) in entries) {
                val (domain, name) = key
                sb.append(domain)
                    .append("\tTRUE\t/\tTRUE\t2147483647\t")
                    .append(name)
                    .append('\t')
                    .append(value)
                    .append('\n')
            }
            outFile.writeText(sb.toString())
            outFile
        }.getOrNull()
    }

    private fun hostCookieDomain(url: String): String {
        val host = runCatching { android.net.Uri.parse(url).host.orEmpty() }.getOrDefault("")
        val clean = host.removePrefix("www.").removePrefix("m.")
        return if (clean.isNotBlank()) ".$clean" else ".example.com"
    }
}
