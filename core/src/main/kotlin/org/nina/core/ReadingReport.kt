package org.nina.core

import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale

object ReadingReport {
    fun html(
        snapshot: Snapshot,
        generatedAtEpochMillis: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault(),
        uiFont: ByteArray? = null,
        uiFontLicense: String? = null,
    ): String {
        val sessions = snapshot.sessions.groupBy { it.id }.values.map { it.maxBy { session -> session.endedAt } }
            .filter { it.activeMillis > 0 }
        val books = snapshot.books.associateBy { it.id }
        val total = sumMillis(sessions.map { it.activeMillis })
        val activeDays = sessions.map { Instant.ofEpochMilli(it.startedAt).atZone(zoneId).toLocalDate() }.distinct().size
        val generated = Instant.ofEpochMilli(generatedAtEpochMillis).atZone(zoneId)
        val deviceNames = sessions.map { it.deviceId }.distinct().mapIndexed { index, id -> id to "מכשיר ${index + 1}" }.toMap()
        val periods = linkedMapOf("day" to "יום", "week" to "שבוע", "month" to "חודש", "year" to "שנה")
        val dateFormat = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm", Locale.ROOT)
        val body = buildString {
            append("<header class=\"report-header\"><div class=\"header-copy\"><span class=\"brand-mark\" aria-hidden=\"true\">נ</span><div><h1>סטטיסטיקות קריאה</h1><div class=\"report-meta\">")
            append("<span class=\"meta-item\">הופק <time datetime=\"").append(htmlEscape(generated.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME))).append("\" dir=\"ltr\">")
                .append(htmlEscape(generated.format(dateFormat))).append("</time></span>")
            append("<span class=\"meta-item\">אזור זמן <bdi>").append(htmlEscape(zoneId.id)).append("</bdi></span></div></div></div>")
            append("<div class=\"report-actions\"><button type=\"button\" class=\"print-button\" id=\"print-report\">הדפסה</button></div></header>")
            append("<section class=\"metrics\" aria-label=\"סיכום קריאה\">")
            metric("שעות קריאה פעילות", hours(total), primary = true)
            metric("מפגשי קריאה", sessions.size.toString())
            metric("ימים פעילים", activeDays.toString())
            metric("ספרים שהתחילו", (snapshot.books.filter { it.status != ReadingStatus.NOT_STARTED || it.startedAt != null }.map { it.id } + sessions.map { it.bookId }).distinct().size.toString())
            metric("ספרים שהסתיימו", snapshot.books.count { it.status == ReadingStatus.FINISHED }.toString())
            append("</section><div class=\"report-grid\"><article class=\"card period-card\" aria-labelledby=\"period-title\"><div class=\"card-header\"><h2 class=\"card-title\" id=\"period-title\">קריאה לפי תקופה</h2>")
            append("<div class=\"segmented-control\" role=\"tablist\" aria-label=\"חלוקה לתקופות\">")
            periods.forEach { (key, label) ->
                append("<button type=\"button\" class=\"period-tab\" id=\"tab-$key\" role=\"tab\" data-period-button=\"$key\" aria-controls=\"period-$key\" aria-selected=\"${key == "day"}\" tabindex=\"${if (key == "day") 0 else -1}\">")
                    .append(label).append("</button>")
            }
            append("</div></div>")
            periods.forEach { (period, label) ->
                val grouped = sessions.groupBy { session ->
                    val date = Instant.ofEpochMilli(session.startedAt).atZone(zoneId).toLocalDate()
                    when (period) {
                        "week" -> date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).toString()
                        "month" -> "%04d-%02d".format(Locale.ROOT, date.year, date.monthValue)
                        "year" -> date.year.toString()
                        else -> date.toString()
                    }
                }.toSortedMap().map { (name, list) -> Row(name, sumMillis(list.map { it.activeMillis }), list.size) }
                append("<section class=\"period-panel\" id=\"period-$period\" data-period=\"$period\" role=\"tabpanel\" aria-labelledby=\"tab-$period\" tabindex=\"0\"")
                if (period != "day") append(" hidden")
                append('>').append("<h3 class=\"sr-only\">קריאה לפי $label</h3>")
                append(chart(grouped.takeLast(20), "שעות קריאה לפי $label"))
                append(table(grouped, "קריאה לפי $label", "תקופה")).append("</section>")
            }
            append("<p class=\"footnote\">מפגש משויך לתאריך תחילתו. זמן פעיל אינו כולל זמן רקע או חוסר פעילות</p></article>")
            val byBook = sessions.groupBy { it.bookId }.map { (id, list) -> Row(books[id]?.title ?: "ספר שהוסר", sumMillis(list.map { it.activeMillis }), list.size) }
                .sortedByDescending { it.millis }
            append("<article class=\"card book-card\" aria-labelledby=\"book-title\"><div class=\"card-header\"><h2 class=\"card-title\" id=\"book-title\">קריאה לפי ספר</h2></div>")
            append(chart(byBook.take(20), "שעות קריאה לפי ספר"))
            append(table(byBook, "זמן ומפגשים לפי ספר", "ספר")).append("</article></div>")
            append("<section class=\"grouping-grid\" aria-label=\"חלוקות נוספות\">")
            fun grouped(label: String, keys: (Book?) -> List<String>) {
                val groups = linkedMapOf<String, MutableList<ReadingSession>>()
                sessions.forEach { session -> keys(books[session.bookId]).distinct().forEach { key -> groups.getOrPut(key) { mutableListOf() }.add(session) } }
                val rows = groups.map { (key, list) -> Row(key, sumMillis(list.map { it.activeMillis }), list.size) }.sortedByDescending { it.millis }
                append("<details class=\"grouping-card\"><summary>").append(label).append("</summary>").append(table(rows, label, label)).append("</details>")
            }
            grouped("מחברים") { listOf(it?.author?.ifBlank { "ללא מחבר" } ?: "ללא מחבר") }
            grouped("מדפים") { it?.shelves?.ifEmpty { listOf("ללא מדף") } ?: listOf("ללא מדף") }
            grouped("תגיות") { it?.tags?.ifEmpty { listOf("ללא תגיות") } ?: listOf("ללא תגיות") }
            grouped("פורמטים") { listOf(it?.format?.name ?: "לא ידוע") }
            append("</section><article class=\"card session-card\" aria-labelledby=\"session-title\"><div class=\"card-header\"><h2 class=\"card-title\" id=\"session-title\">מפגשי קריאה</h2></div>")
            append("<div class=\"table-scroll\" role=\"region\" aria-label=\"מפגשי קריאה\" tabindex=\"0\"><table class=\"data-table\"><caption>מפגשי קריאה</caption><thead><tr>")
            listOf("תאריך ושעה", "ספר", "מכשיר", "שעות פעילות", "התקדמות").forEach { append("<th scope=\"col\">").append(it).append("</th>") }
            append("</tr></thead><tbody>")
            sessions.sortedByDescending { it.startedAt }.forEach { session ->
                append("<tr data-session-id=\"").append(htmlEscape(session.id)).append("\"><td class=\"date-cell\"><time datetime=\"")
                    .append(htmlEscape(Instant.ofEpochMilli(session.startedAt).atZone(zoneId).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME))).append("\">")
                    .append(htmlEscape(Instant.ofEpochMilli(session.startedAt).atZone(zoneId).format(dateFormat))).append("</time></td>")
                append("<td class=\"book-cell\"><bdi>").append(htmlEscape(books[session.bookId]?.title ?: "ספר שהוסר")).append("</bdi></td>")
                append("<td><span class=\"device-badge\" title=\"").append(htmlEscape(session.deviceId)).append("\">").append(htmlEscape(deviceNames.getValue(session.deviceId))).append("</span></td>")
                append("<td class=\"numeric\">").append(hours(session.activeMillis)).append("</td><td class=\"numeric\">")
                    .append("%.1f%% → %.1f%%".format(Locale.ROOT, session.startProgress * 100, session.endProgress * 100)).append("</td></tr>")
            }
            if (sessions.isEmpty()) append("<tr><td colspan=\"5\">אין מפגשי קריאה</td></tr>")
            append("</tbody></table></div></article>")
            append("<p class=\"footnote\">פרטי מחבר, תגיות ומדפים משקפים את מועד הייצוא. ספר המשויך לכמה תגיות נכלל בכל אחת מהן</p>")
        }
        val script = """<script>
(function(){
  var tabs=Array.prototype.slice.call(document.querySelectorAll('[data-period-button]'));
  var panels=document.querySelectorAll('[data-period]');
  function select(tab,focus){
    tabs.forEach(function(item){var active=item===tab;item.setAttribute('aria-selected',String(active));item.tabIndex=active?0:-1;});
    Array.prototype.forEach.call(panels,function(panel){panel.hidden=panel.dataset.period!==tab.dataset.periodButton;});
    if(focus)tab.focus();
  }
  tabs.forEach(function(tab,index){
    tab.addEventListener('click',function(){select(tab,false);});
    tab.addEventListener('keydown',function(event){
      var next;
      if(event.key==='ArrowLeft')next=(index+1)%tabs.length;
      else if(event.key==='ArrowRight')next=(index+tabs.length-1)%tabs.length;
      else if(event.key==='Home')next=0;
      else if(event.key==='End')next=tabs.length-1;
      else return;
      event.preventDefault();select(tabs[next],true);
    });
  });
  document.getElementById('print-report').addEventListener('click',function(){window.print();});
})();
</script>"""
        return readingReportDocument("נינה: סטטיסטיקות קריאה", body, script, uiFont, uiFontLicense)
    }

    private data class Row(val name: String, val millis: Long, val count: Int)
    private fun hours(millis: Long) = "%.2f".format(Locale.ROOT, millis / 3_600_000.0)
    private fun StringBuilder.metric(label: String, value: String, primary: Boolean = false) {
        append("<div class=\"metric${if (primary) " metric-primary" else ""}\"><strong class=\"metric-value\" dir=\"ltr\">")
            .append(htmlEscape(value)).append("</strong><span class=\"metric-label\">").append(label).append("</span></div>")
    }
    private fun table(rows: List<Row>, caption: String, firstColumn: String): String = buildString {
        append("<div class=\"table-scroll\" role=\"region\" aria-label=\"").append(htmlEscape(caption)).append("\" tabindex=\"0\"><table class=\"data-table\"><caption>")
            .append(htmlEscape(caption)).append("</caption><thead><tr><th scope=\"col\">").append(htmlEscape(firstColumn))
            .append("</th><th scope=\"col\" class=\"numeric\">שעות פעילות</th><th scope=\"col\" class=\"numeric\">מפגשים</th></tr></thead><tbody>")
        rows.forEach { append("<tr><td><bdi>").append(htmlEscape(it.name)).append("</bdi></td><td class=\"numeric\">").append(hours(it.millis)).append("</td><td class=\"numeric\">").append(it.count).append("</td></tr>") }
        if (rows.isEmpty()) append("<tr><td colspan=\"3\">אין מפגשי קריאה בתקופה זו</td></tr>")
        append("</tbody></table></div>")
    }
    private fun chart(rows: List<Row>, label: String): String = buildString {
        if (rows.isEmpty()) { append("<div class=\"empty-state\">אין מפגשי קריאה בתקופה זו</div>"); return@buildString }
        val max = rows.maxOf { it.millis }.coerceAtLeast(1)
        append("<div class=\"chart\" aria-label=\"").append(htmlEscape(label)).append("\">")
        rows.forEach { row ->
            val width = (row.millis.toDouble() / max * 500).toInt().coerceAtLeast(1)
            append("<div class=\"chart-row\"><div class=\"chart-label\"><bdi>").append(htmlEscape(row.name)).append("</bdi></div>")
            append("<div class=\"bar-track\"><svg role=\"img\" aria-label=\"").append(htmlEscape("${row.name}: ${hours(row.millis)} שעות"))
                .append("\" viewBox=\"0 0 500 9\" preserveAspectRatio=\"none\"><title>").append(htmlEscape("${row.name}: ${hours(row.millis)} שעות"))
                .append("</title><rect width=\"500\" height=\"9\" rx=\"4.5\"/><rect x=\"").append(500 - width).append("\" width=\"").append(width).append("\" height=\"9\" rx=\"4.5\"/></svg></div>")
            append("<div class=\"chart-value\"><span class=\"sr-only\">שעות: </span>").append(hours(row.millis)).append("</div></div>")
        }
        append("</div>")
    }
}
