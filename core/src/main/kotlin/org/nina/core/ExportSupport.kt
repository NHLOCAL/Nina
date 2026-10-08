package org.nina.core

internal fun htmlEscape(value: String): String = buildString(value.length) {
    value.forEach { character -> append(when (character) {
        '&' -> "&amp;"
        '<' -> "&lt;"
        '>' -> "&gt;"
        '"' -> "&quot;"
        '\'' -> "&#39;"
        else -> character.toString()
    }) }
}

internal fun htmlDocument(title: String, body: String, scripts: String = ""): String = """
<!doctype html>
<html lang="he" dir="rtl"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; img-src data:; base-uri 'none'; form-action 'none'">
<title>${htmlEscape(title)}</title><style>
body{font-family:Arial,sans-serif;max-width:1100px;margin:2rem auto;padding:0 1rem;background:white;color:#111;line-height:1.7}
h1,h2,h3{line-height:1.3}table{border-collapse:collapse;width:100%;margin:1rem 0}th,td{border-bottom:1px solid #999;padding:.6rem;text-align:start}
th{background:#eee}caption{text-align:start;font-weight:bold}.metrics{display:flex;gap:1rem;flex-wrap:wrap}.metric{border:1px solid #555;padding:1rem;min-width:8rem}
.metric strong{display:block;font-size:1.4rem}blockquote{border-inline-start:3px solid #777;margin-inline-start:0;padding-inline-start:1rem;white-space:pre-wrap}
.note{white-space:pre-wrap;overflow-wrap:anywhere}.locator{font-family:monospace;direction:ltr;unicode-bidi:plaintext;overflow-wrap:anywhere}
svg{max-width:100%;height:auto}select{font:inherit;padding:.4rem;border:1px solid #555;background:white;color:#111}
details{margin:1rem 0}summary{cursor:pointer;font-size:1.2rem;font-weight:bold}.muted{color:#444}[hidden]{display:none!important}
@media print{body{margin:0;max-width:none}select{display:none}[data-period]{display:block!important}details::details-content{display:block}}
</style></head><body>$body$scripts</body></html>
""".trimIndent()

internal fun sumMillis(values: Iterable<Long>): Long = values.fold(0L) { total, value ->
    val nonnegative = value.coerceAtLeast(0)
    if (nonnegative > Long.MAX_VALUE - total) Long.MAX_VALUE else total + nonnegative
}
