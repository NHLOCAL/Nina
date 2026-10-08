package org.nina.core

import java.time.ZoneId
import java.time.Instant
import java.time.DayOfWeek
import java.time.temporal.TemporalAdjusters
import java.time.format.DateTimeFormatter
import java.util.Locale

object ReadingReport {
    fun html(snapshot: Snapshot, generatedAtEpochMillis: Long = System.currentTimeMillis(), zoneId: ZoneId = ZoneId.systemDefault()): String {
        val sessions = snapshot.sessions.groupBy { it.id }.values.map { group -> group.maxBy { it.endedAt } }.filter { it.activeMillis > 0 }
        val books = snapshot.books.associateBy { it.id }
        val total = sumMillis(sessions.map { it.activeMillis })
        val activeDays = sessions.map { Instant.ofEpochMilli(it.startedAt).atZone(zoneId).toLocalDate() }.distinct().size
        val generated = Instant.ofEpochMilli(generatedAtEpochMillis).atZone(zoneId).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)
        val body = buildString {
            append("<h1>דוח הקריאה של נינה</h1><p>הופק: <time>").append(htmlEscape(generated)).append("</time> | אזור זמן: ")
            append(htmlEscape(zoneId.id)).append("</p><p class=\"muted\">זהו דוח שנשמר במועד ההפקה. כל התוכן פועל בקובץ המקומי ללא רשת</p>")
            append("<div class=\"metrics\">")
            metric("שעות קריאה", hours(total)); metric("מפגשים", sessions.size.toString()); metric("ימים פעילים", activeDays.toString())
            metric("ספרים שהתחילו", (snapshot.books.filter { it.status != ReadingStatus.NOT_STARTED || it.startedAt != null }.map { it.id } + sessions.map { it.bookId }).distinct().size.toString())
            metric("ספרים שהסתיימו", snapshot.books.count { it.status == ReadingStatus.FINISHED }.toString())
            append("</div><h2>קריאה לפי תקופה</h2><label for=\"period\">בחרו חלוקה </label><select id=\"period\">")
            val labels = linkedMapOf("day" to "יום", "week" to "שבוע", "month" to "חודש", "year" to "שנה")
            labels.forEach { (key, label) -> append("<option value=\"").append(key).append("\">").append(label).append("</option>") }
            append("</select><p class=\"muted\">מפגש משויך לתאריך תחילתו באזור הזמן המוצג. משך הקריאה הפעיל אינו כולל זמן רקע או חוסר פעילות</p>")
            labels.forEach { (period, label) ->
                val grouped = sessions.groupBy { session ->
                    val date = Instant.ofEpochMilli(session.startedAt).atZone(zoneId).toLocalDate()
                    when (period) {
                        "week" -> date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).toString()
                        "month" -> "%04d-%02d".format(Locale.ROOT, date.year, date.monthValue)
                        "year" -> date.year.toString()
                        else -> date.toString()
                    }
                }.toSortedMap().map { (name, list) -> Row(name, sumMillis(list.map { it.activeMillis }), list.size) }
                append("<section data-period=\"").append(period).append('"')
                if (period != "day") append(" hidden")
                append('>').append(chart(grouped.takeLast(20), "שעות קריאה לפי $label"))
                append(table(grouped, "קריאה לפי $label")).append("</section>")
            }
            val byBook = sessions.groupBy { it.bookId }.map { (id, list) -> Row(books[id]?.title ?: "ספר שהוסר ($id)", sumMillis(list.map { it.activeMillis }), list.size) }
                .sortedByDescending { it.millis }
            append("<h2>ספרים</h2>").append(chart(byBook.take(20), "שעות קריאה לפי ספר"))
            append(table(byBook, "זמן ומפגשים לפי ספר"))
            fun grouped(label: String, keys: (Book?) -> List<String>) {
                val groups = linkedMapOf<String, MutableList<ReadingSession>>()
                sessions.forEach { session -> keys(books[session.bookId]).distinct().forEach { key -> groups.getOrPut(key) { mutableListOf() }.add(session) } }
                val rows = groups.map { (key, list) -> Row(key, sumMillis(list.map { it.activeMillis }), list.size) }.sortedByDescending { it.millis }
                append("<details><summary>").append(label).append("</summary>").append(table(rows, label)).append("</details>")
            }
            grouped("מחברים") { listOf(it?.author?.ifBlank { "ללא מחבר" } ?: "ללא מחבר") }
            grouped("מדפים") { it?.shelves?.ifEmpty { listOf("ללא מדף") } ?: listOf("ללא מדף") }
            grouped("תגיות") { it?.tags?.ifEmpty { listOf("ללא תגיות") } ?: listOf("ללא תגיות") }
            grouped("פורמטים") { listOf(it?.format?.name ?: "לא ידוע") }
            append("<h2>מפגשי קריאה</h2><table><thead><tr><th>תאריך מקומי</th><th>ספר</th><th>מכשיר</th><th>שעות פעילות</th><th>התקדמות</th></tr></thead><tbody>")
            sessions.sortedByDescending { it.startedAt }.forEach { session ->
                append("<tr><td>").append(htmlEscape(Instant.ofEpochMilli(session.startedAt).atZone(zoneId).format(DateTimeFormatter.ISO_LOCAL_DATE_TIME)))
                append("</td><td>").append(htmlEscape(books[session.bookId]?.title ?: session.bookId)).append("</td><td>").append(htmlEscape(session.deviceId))
                append("</td><td>").append(hours(session.activeMillis)).append("</td><td dir=\"ltr\">")
                append("%.1f%% → %.1f%%".format(Locale.ROOT, session.startProgress * 100, session.endProgress * 100)).append("</td></tr>")
            }
            append("</tbody></table><p class=\"muted\">מחבר, תגיות ומדפים משקפים את פרטי הספר במועד הייצוא. ספר שמשויך לכמה תגיות נכלל בכל תגית</p>")
        }
        val script = """<script>document.getElementById('period').addEventListener('change',function(){document.querySelectorAll('[data-period]').forEach(function(section){section.hidden=section.dataset.period!==document.getElementById('period').value;});});</script>"""
        return htmlDocument("דוח הקריאה של נינה", body, script)
    }

    private data class Row(val name: String, val millis: Long, val count: Int)
    private fun hours(millis: Long) = "%.2f".format(Locale.ROOT, millis / 3_600_000.0)
    private fun StringBuilder.metric(label: String, value: String) { append("<div class=\"metric\"><strong>").append(htmlEscape(value)).append("</strong>").append(label).append("</div>") }
    private fun table(rows: List<Row>, caption: String): String = buildString {
        append("<table><caption>").append(htmlEscape(caption)).append("</caption><thead><tr><th>שם או תקופה</th><th>שעות פעילות</th><th>מפגשים</th></tr></thead><tbody>")
        rows.forEach { append("<tr><td>").append(htmlEscape(it.name)).append("</td><td>").append(hours(it.millis)).append("</td><td>").append(it.count).append("</td></tr>") }
        if (rows.isEmpty()) append("<tr><td colspan=\"3\">עדיין אין מפגשי קריאה בתקופה זו</td></tr>")
        append("</tbody></table>")
    }
    private fun chart(rows: List<Row>, label: String): String {
        if (rows.isEmpty()) return ""
        val max = rows.maxOf { it.millis }.coerceAtLeast(1)
        return buildString {
            append("<svg role=\"img\" aria-label=\"").append(htmlEscape(label)).append("\" viewBox=\"0 0 900 ").append(rows.size * 38 + 10).append("\"><title>").append(htmlEscape(label)).append("</title>")
            rows.forEachIndexed { index, row ->
                val y = index * 38 + 5
                val width = (row.millis.toDouble() / max * 500).toInt().coerceAtLeast(1)
                append("<rect x=\"120\" y=\"").append(y).append("\" width=\"").append(width).append("\" height=\"24\" fill=\"#555\"><title>")
                append(htmlEscape(row.name)).append(": ").append(hours(row.millis)).append(" שעות</title></rect>")
                append("<text x=\"105\" y=\"").append(y + 18).append("\" text-anchor=\"end\" font-size=\"16\">").append(hours(row.millis)).append("</text>")
                append("<text x=\"875\" y=\"").append(y + 18).append("\" text-anchor=\"end\" direction=\"rtl\" font-size=\"16\">")
                append(htmlEscape(row.name.take(28))).append("</text>")
            }
            append("</svg>")
        }
    }
}
