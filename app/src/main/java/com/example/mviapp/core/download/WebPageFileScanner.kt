package com.example.mviapp.core.download

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * 网页中的一个候选下载文件（由页面 DOM 的 `<a href>` 解析得到）。
 */
@Serializable
data class WebFileCandidate(
    val url: String,
    val name: String,
    val extension: String,
)

/** 某个后缀在页面中出现的次数（供用户勾选） */
data class ExtensionCount(
    val extension: String,
    val count: Int,
)

/** 按后缀与已下载同名过滤后的结果 */
data class WebFileFilterResult(
    val available: List<WebFileCandidate>,
    val skippedByExtension: Int,
    val skippedByDuplicate: Int,
    val extensionCounts: List<ExtensionCount>,
)

/**
 * 网页文件链接扫描与过滤。
 *
 * 只从当前页面 DOM 的 `<a href>` 中提取带后缀的 http(s) 链接，
 * 支持相对路径（依赖 `document.baseURI`）与中文文件名的百分号解码。
 * 解析与过滤逻辑均为纯 Kotlin，可直接 JVM 单测。
 */
object WebPageFileScanner {

    /**
     * 注入 WebView 的只读脚本，返回 JSON 字符串：
     * `[{"url":"...","name":"...","extension":"epub"}, ...]`
     *
     * 注意：Android `evaluateJavascript` 会对 JS 的字符串返回值再做一次 JSON 编码，
     * 因此 [parse] 会先解一层字符串再解析数组。
     */
    val EXTRACT_JS: String = """
        (function () {
          var out = [], seen = {};
          var links = document.querySelectorAll('a[href]');
          for (var i = 0; i < links.length; i++) {
            var href = links[i].getAttribute('href');
            if (!href || /^(#|javascript:|mailto:|tel:|data:)/i.test(href.trim())) continue;
            var u;
            try { u = new URL(href, document.baseURI); } catch (e) { continue; }
            if (u.protocol !== 'http:' && u.protocol !== 'https:') continue;
            var path = u.pathname;
            var slash = path.lastIndexOf('/');
            var rawName = slash >= 0 ? path.substring(slash + 1) : path;
            var name;
            try { name = decodeURIComponent(rawName); } catch (e) { name = rawName; }
            var dot = name.lastIndexOf('.');
            if (dot <= 0 || dot >= name.length - 1) continue;
            var ext = name.substring(dot + 1).toLowerCase();
            if (!/^[a-z0-9]{1,10}$/.test(ext)) continue;
            var key = u.href;
            if (seen[key]) continue;
            seen[key] = true;
            out.push({ url: u.href, name: name, extension: ext });
          }
          return JSON.stringify(out);
        })()
    """.trimIndent()

    private val json = Json { ignoreUnknownKeys = true }

    /** 解析 [EXTRACT_JS] 的回调结果，非法输入按空列表处理 */
    fun parse(evaluateResult: String?): List<WebFileCandidate> {
        if (evaluateResult.isNullOrBlank() || evaluateResult == "null") return emptyList()
        val arrayText = runCatching { json.decodeFromString<String>(evaluateResult) }
            .getOrDefault(evaluateResult)
        return runCatching { json.decodeFromString<List<WebFileCandidate>>(arrayText) }
            .getOrDefault(emptyList())
    }

    /** 统计页面中各后缀的数量：按数量降序、同数量按字母升序 */
    fun extensionCounts(candidates: List<WebFileCandidate>): List<ExtensionCount> = candidates
        .groupingBy { it.extension.lowercase() }
        .eachCount()
        .map { (extension, count) -> ExtensionCount(extension, count) }
        .sortedWith(compareByDescending<ExtensionCount> { it.count }.thenBy { it.extension })

    /**
     * 过滤候选链接：
     * 1. 只保留后缀在 [allowedExtensions] 中的文件（大小写不敏感）
     * 2. 过滤掉 [alreadyDownloadedNames] 中已下载过的同名文件
     * 3. 同一批候选内同名文件只保留一个
     */
    fun filter(
        candidates: List<WebFileCandidate>,
        allowedExtensions: Set<String>,
        alreadyDownloadedNames: Set<String>,
    ): WebFileFilterResult {
        val allowed = allowedExtensions.map { it.lowercase() }.toSet()
        val existing = alreadyDownloadedNames.map { it.lowercase() }.toSet()
        val seenNames = mutableSetOf<String>()
        val available = mutableListOf<WebFileCandidate>()
        var skippedByExtension = 0
        var skippedByDuplicate = 0

        for (candidate in candidates) {
            if (candidate.extension.lowercase() !in allowed) {
                skippedByExtension++
                continue
            }
            val nameKey = candidate.name.lowercase()
            if (nameKey in existing || !seenNames.add(nameKey)) {
                skippedByDuplicate++
                continue
            }
            available += candidate
        }
        return WebFileFilterResult(
            available = available,
            skippedByExtension = skippedByExtension,
            skippedByDuplicate = skippedByDuplicate,
            extensionCounts = extensionCounts(candidates),
        )
    }
}
