package com.mrspidy32.flaregate.server

import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Generates self-contained Material-inspired responsive HTML5 Web UIs for File Share and HTTP Proxy modes.
 */
object ShareWebUiRenderer {

    fun htmlEscape(text: String): String = buildString(text.length) {
        for (ch in text) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&#39;")
                else -> append(ch)
            }
        }
    }

    fun urlEncode(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8.name())

    fun formatBytes(bytes: Long): String {
        if (bytes < 0L) return "Unknown size"
        if (bytes < 1024L) return "$bytes B"
        val units = arrayOf("KB", "MB", "GB", "TB")
        var value = bytes.toDouble()
        var idx = -1
        while (value >= 1024.0 && idx < units.lastIndex) {
            value /= 1024.0
            idx++
        }
        return if (value >= 100.0) {
            "%.0f %s".format(Locale.US, value, units[idx])
        } else {
            "%.1f %s".format(Locale.US, value, units[idx])
        }
    }

    fun renderDirectoryPage(
        rootName: String,
        currentDir: String,
        entries: List<SharedEntry>,
    ): String {
        val cleanDir = sanitizeRelativePath(currentDir).orEmpty()
        val breadcrumbs = buildBreadcrumbs(rootName, cleanDir)
        val fileCount = entries.count { !it.isDirectory }
        val folderCount = entries.count { it.isDirectory }
        val totalSize = entries.filter { !it.isDirectory && it.sizeBytes > 0 }.sumOf { it.sizeBytes }
        val zipHref = "/zip?dir=${urlEncode(cleanDir)}"

        val rows = buildString {
            if (cleanDir.isNotEmpty()) {
                val parent = cleanDir.substringBeforeLast('/', "")
                val parentHref = if (parent.isEmpty()) "/" else "/?dir=${urlEncode(parent)}"
                append(
                    """
                    <a class="row back-row" href="$parentHref">
                      <span class="badge dir">↩</span>
                      <span class="meta"><span class="name">.. (Parent folder)</span><span class="sub">Go up one level</span></span>
                    </a>
                    """.trimIndent(),
                )
            }
            for (entry in entries) {
                val nameEsc = htmlEscape(entry.name)
                val encodedPath = urlEncode(entry.relativePath)
                if (entry.isDirectory) {
                    append(
                        """
                        <div class="row" data-name="${htmlEscape(entry.name.lowercase())}">
                          <a class="row-link" href="/?dir=$encodedPath">
                            <span class="badge dir">📁</span>
                            <span class="meta">
                              <span class="name">$nameEsc</span>
                              <span class="sub">Folder</span>
                            </span>
                          </a>
                          <div class="actions">
                            <a class="btn ghost" href="/zip?dir=$encodedPath">ZIP</a>
                          </div>
                        </div>
                        """.trimIndent(),
                    )
                } else {
                    val isPreviewable = isBrowserPreviewable(entry.mimeType)
                    val dateLabel = formatModified(entry.lastModifiedEpochMs)
                    val icon = iconForMime(entry.mimeType, entry.name)
                    append(
                        """
                        <div class="row" data-name="${htmlEscape(entry.name.lowercase())}">
                          <a class="row-link" href="${if (isPreviewable) "/raw?path=$encodedPath" else "/raw?path=$encodedPath&download=1"}">
                            <span class="badge file">$icon</span>
                            <span class="meta">
                              <span class="name">$nameEsc</span>
                              <span class="sub">${formatBytes(entry.sizeBytes)} • ${htmlEscape(entry.mimeType.substringBefore(';'))}${if (dateLabel.isNotEmpty()) " • $dateLabel" else ""}</span>
                            </span>
                          </a>
                          <div class="actions">
                            ${if (isPreviewable) """<a class="btn ghost" href="/raw?path=$encodedPath" target="_blank" rel="noopener">Preview</a>""" else ""}
                            <a class="btn primary" href="/raw?path=$encodedPath&download=1">Download</a>
                          </div>
                        </div>
                        """.trimIndent(),
                    )
                }
            }
        }

        return """
            <!doctype html>
            <html lang="en">
            <head>
              <meta charset="utf-8" />
              <meta name="viewport" content="width=device-width,initial-scale=1" />
              <title>${htmlEscape(rootName)} — FlareGate Share</title>
              <style>$BASE_CSS</style>
            </head>
            <body>
              <div class="wrap">
                <header class="hero">
                  <div>
                    <span class="pill">FlareGate File Share</span>
                    <h1>${htmlEscape(rootName)}</h1>
                    <nav class="crumbs">$breadcrumbs</nav>
                  </div>
                  <div class="hero-actions">
                    <span class="stat">$folderCount folders • $fileCount files • ${formatBytes(totalSize)}</span>
                    <a class="btn primary" href="$zipHref">Download All (.zip)</a>
                  </div>
                </header>
                <div class="toolbar">
                  <input id="filter" type="search" placeholder="Filter files & folders…" autocomplete="off" />
                </div>
                <section class="list" id="entries">
                  ${if (entries.isEmpty() && cleanDir.isEmpty()) """<div class="empty">This folder is empty.</div>""" else rows}
                </section>
              </div>
              <script>
                const input = document.getElementById('filter');
                if (input) {
                  input.addEventListener('input', () => {
                    const q = input.value.trim().toLowerCase();
                    document.querySelectorAll('#entries .row[data-name]').forEach(el => {
                      el.style.display = !q || el.dataset.name.includes(q) ? '' : 'none';
                    });
                  });
                }
              </script>
            </body>
            </html>
        """.trimIndent()
    }

    fun renderSingleFilePage(entry: SharedEntry): String {
        val nameEsc = htmlEscape(entry.name)
        val mimeBase = htmlEscape(entry.mimeType.substringBefore(';'))
        val encodedPath = urlEncode(entry.name)
        val rawUrl = "/raw?path=$encodedPath"
        val downloadUrl = "/raw?path=$encodedPath&download=1"
        val previewHtml = when {
            entry.mimeType.startsWith("image/") -> """<div class="preview"><img src="$rawUrl" alt="$nameEsc" /></div>"""
            entry.mimeType.startsWith("video/") -> """<div class="preview"><video controls src="$rawUrl"></video></div>"""
            entry.mimeType.startsWith("audio/") -> """<div class="preview"><audio controls src="$rawUrl"></audio></div>"""
            entry.mimeType == "application/pdf" || entry.mimeType.startsWith("text/") ->
                """<div class="preview"><iframe src="$rawUrl" title="$nameEsc"></iframe></div>"""
            else -> ""
        }

        return """
            <!doctype html>
            <html lang="en">
            <head>
              <meta charset="utf-8" />
              <meta name="viewport" content="width=device-width,initial-scale=1" />
              <title>$nameEsc — FlareGate Share</title>
              <style>$BASE_CSS</style>
            </head>
            <body>
              <div class="wrap narrow">
                <div class="card single-card">
                  <span class="pill">FlareGate File Share</span>
                  <div class="single-head">
                    <span class="badge file lg">${iconForMime(entry.mimeType, entry.name)}</span>
                    <div>
                      <h1>$nameEsc</h1>
                      <p class="sub">${formatBytes(entry.sizeBytes)} • $mimeBase</p>
                    </div>
                  </div>
                  $previewHtml
                  <div class="single-actions">
                    <a class="btn primary big" href="$downloadUrl">Download File</a>
                    ${if (previewHtml.isNotEmpty()) """<a class="btn ghost big" href="$rawUrl" target="_blank" rel="noopener">Open Raw</a>""" else ""}
                  </div>
                </div>
              </div>
            </body>
            </html>
        """.trimIndent()
    }

    fun renderProxyDashboardPage(authRequired: Boolean, keyParamHint: String = ""): String {
        val keySuffix = if (keyParamHint.isNotBlank()) "&key=${urlEncode(keyParamHint)}" else ""
        return """
            <!doctype html>
            <html lang="en">
            <head>
              <meta charset="utf-8" />
              <meta name="viewport" content="width=device-width,initial-scale=1" />
              <title>FlareGate HTTP Proxy Gateway</title>
              <style>$BASE_CSS</style>
            </head>
            <body>
              <div class="wrap narrow">
                <div class="card single-card">
                  <span class="pill">FlareGate HTTP Proxy</span>
                  <h1>Phone Network HTTP Proxy</h1>
                  <p class="sub">
                    Route HTTP requests or connect a local SOCKS/HTTP proxy client over WebSocket (<code>/_ws_tunnel</code>) through this Android device.
                    ${if (authRequired) " Authentication is enabled on this proxy." else ""}
                  </p>
                  <form class="proxy-form" action="/proxy" method="get">
                    <input type="url" name="url" placeholder="https://api.ipify.org?format=json" required />
                    ${if (keyParamHint.isNotBlank()) """<input type="hidden" name="key" value="${htmlEscape(keyParamHint)}" />""" else ""}
                    <button class="btn primary" type="submit">Fetch via Phone</button>
                  </form>
                  <div class="code-box">
                    <div class="code-title">HTTP Request Gateway</div>
                    <code>curl "https://&lt;your-tunnel-host&gt;/proxy?url=https://ifconfig.me$keySuffix"</code>
                  </div>
                  <div class="code-box">
                    <div class="code-title">Full HTTP + HTTPS CONNECT Proxy Bridge (127.0.0.1:8888)</div>
                    <p class="sub">Cloudflare public edge blocks bare <code>HTTP CONNECT</code>, so download the zero-dependency Python 3 WebSocket relay script to turn any app's HTTP proxy setting into a full tunnel:</p>
                    <a class="btn ghost" href="/bridge.py${if (keyParamHint.isNotBlank()) "?key=${urlEncode(keyParamHint)}" else ""}">Download bridge.py</a>
                  </div>
                </div>
              </div>
            </body>
            </html>
        """.trimIndent()
    }

    private fun buildBreadcrumbs(rootName: String, cleanDir: String): String {
        val parts = if (cleanDir.isEmpty()) emptyList() else cleanDir.split('/')
        return buildString {
            append("""<a href="/">${htmlEscape(rootName)}</a>""")
            var acc = ""
            for (part in parts) {
                acc = if (acc.isEmpty()) part else "$acc/$part"
                append(""" <span>/</span> <a href="/?dir=${urlEncode(acc)}">${htmlEscape(part)}</a>""")
            }
        }
    }

    private fun isBrowserPreviewable(mimeType: String): Boolean =
        mimeType.startsWith("image/") ||
            mimeType.startsWith("video/") ||
            mimeType.startsWith("audio/") ||
            mimeType.startsWith("text/") ||
            mimeType == "application/pdf" ||
            mimeType == "application/json"

    private fun iconForMime(mime: String, name: String): String = when {
        mime.startsWith("image/") -> "🖼️"
        mime.startsWith("video/") -> "🎬"
        mime.startsWith("audio/") -> "🎵"
        name.endsWith(".apk", ignoreCase = true) -> "📦"
        mime.contains("zip") || name.endsWith(".tar", true) || name.endsWith(".gz", true) -> "🗜️"
        mime == "application/pdf" -> "📄"
        else -> "📎"
    }

    private fun formatModified(epochMs: Long): String {
        if (epochMs <= 0L) return ""
        return SimpleDateFormat("MMM d, HH:mm", Locale.US).format(Date(epochMs))
    }

    private val BASE_CSS = """
        :root {
          --bg: #0f1014; --surface: #181a20; --surface-hi: #21242d;
          --fg: #f3f4f8; --muted: #a0a6b5; --accent: #f38020; --accent-fg: #140c04;
          --border: #2a2e39;
        }
        * { box-sizing: border-box; }
        body {
          margin: 0; font-family: system-ui, -apple-system, Segoe UI, Roboto, sans-serif;
          background: var(--bg); color: var(--fg); line-height: 1.45;
        }
        a { color: inherit; text-decoration: none; }
        .wrap { max-width: 920px; margin: 0 auto; padding: 24px 16px 48px; }
        .wrap.narrow { max-width: 680px; }
        .hero, .card {
          background: var(--surface); border: 1px solid var(--border);
          border-radius: 24px; padding: 20px; margin-bottom: 16px;
        }
        .hero { display: flex; flex-wrap: wrap; justify-content: space-between; align-items: center; gap: 16px; }
        .hero h1, .single-card h1 { margin: 8px 0 6px; font-size: 1.35rem; word-break: break-word; }
        .pill {
          display: inline-block; padding: 4px 11px; border-radius: 999px; font-size: 0.78rem;
          font-weight: 600; background: rgba(243, 128, 32, .18); color: #ffb36c;
        }
        .crumbs { color: var(--muted); font-size: 0.9rem; display: flex; flex-wrap: wrap; gap: 6px; }
        .crumbs a:hover { color: var(--fg); text-decoration: underline; }
        .hero-actions { display: flex; flex-direction: column; align-items: flex-end; gap: 8px; }
        .stat { color: var(--muted); font-size: 0.85rem; }
        .toolbar { margin-bottom: 14px; }
        .toolbar input, .proxy-form input {
          width: 100%; padding: 12px 14px; border-radius: 14px; border: 1px solid var(--border);
          background: var(--surface); color: var(--fg); font-size: 0.95rem;
        }
        .list {
          background: var(--surface); border: 1px solid var(--border); border-radius: 20px; overflow: hidden;
        }
        .row {
          display: flex; align-items: center; justify-content: space-between; gap: 12px;
          padding: 12px 16px; border-bottom: 1px solid var(--border);
        }
        .row:last-child { border-bottom: none; }
        .row:hover { background: var(--surface-hi); }
        .row-link { display: flex; align-items: center; gap: 12px; flex: 1; min-width: 0; }
        .back-row { display: flex; align-items: center; gap: 12px; }
        .badge {
          width: 40px; height: 40px; border-radius: 12px; display: grid; place-items: center;
          font-size: 1.15rem; flex-shrink: 0; background: var(--surface-hi);
        }
        .badge.lg { width: 52px; height: 52px; font-size: 1.5rem; }
        .badge.dir { background: rgba(243, 128, 32, .14); }
        .meta { display: flex; flex-direction: column; min-width: 0; }
        .name { font-weight: 600; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
        .sub { color: var(--muted); font-size: 0.82rem; }
        .actions { display: flex; gap: 8px; flex-shrink: 0; }
        .btn {
          display: inline-flex; align-items: center; justify-content: center; gap: 6px;
          padding: 8px 14px; border-radius: 12px; font-size: 0.86rem; font-weight: 600;
          border: 1px solid transparent; cursor: pointer;
        }
        .btn.big { padding: 12px 18px; font-size: 0.95rem; }
        .btn.primary { background: var(--accent); color: var(--accent-fg); }
        .btn.ghost { background: var(--surface-hi); border-color: var(--border); color: var(--fg); }
        .empty { padding: 40px 20px; text-align: center; color: var(--muted); }
        .single-head { display: flex; align-items: center; gap: 14px; margin: 14px 0; }
        .single-actions { display: flex; flex-wrap: wrap; gap: 10px; margin-top: 16px; }
        .preview { margin: 14px 0; border-radius: 16px; overflow: hidden; border: 1px solid var(--border); background: #090a0d; }
        .preview img, .preview video { display: block; width: 100%; max-height: 460px; object-fit: contain; }
        .preview audio { width: 100%; display: block; padding: 12px; }
        .preview iframe { width: 100%; height: 420px; border: 0; background: #fff; }
        .proxy-form { display: flex; gap: 10px; margin: 16px 0; }
        .proxy-form input { flex: 1; }
        .code-box { background: #101218; border: 1px solid var(--border); border-radius: 14px; padding: 12px 14px; margin-top: 12px; }
        .code-title { font-size: 0.82rem; font-weight: 600; color: #ffb36c; margin-bottom: 6px; }
        code { font-family: ui-monospace, SFMono-Regular, Menlo, monospace; font-size: 0.82rem; word-break: break-all; }
        @media (max-width: 600px) {
          .hero-actions { align-items: flex-start; width: 100%; }
          .row { flex-direction: column; align-items: flex-start; }
          .actions { width: 100%; }
          .proxy-form { flex-direction: column; }
        }
    """.trimIndent()
}
