package org.nina.app

import org.nina.core.BackupException

object UserErrors {
    fun describe(error: Throwable): String {
        val raw = error.message.orEmpty()
        val lower = raw.lowercase()
        if (error is BackupException) return when {
            "content version" in lower || "content changed" in lower -> "קובץ ספר השתנה מאז הסריקה. סרקו שוב את המקור או בחרו גיבוי ללא קובצי ספרים"
            "checksum" in lower || "crc" in lower || "changed after" in lower -> "בדיקת התקינות נכשלה. הקובץ פגום או השתנה; יש לבחור עותק תקין"
            "limit" in lower || "too many" in lower || "exceeds" in lower -> "הגיבוי חורג ממגבלת הגודל. אפשר להוציא קובצי ספרים מהגיבוי או לפצל את הנתונים"
            "schema" in lower || "unsupported" in lower -> "גרסת הגיבוי או מבנה הנתונים אינם נתמכים בגרסה זו"
            else -> "מבנה הגיבוי אינו תקין. אין לשנות את הנתונים הקיימים; יש לבחור קובץ גיבוי תקין"
        }
        if (error is SecurityException) return "הרשאת הגישה אינה זמינה. בחרו שוב את הקובץ או התיקייה"
        if (error is java.nio.charset.CharacterCodingException) return "קידוד הטקסט אינו מתאים. יש לבחור קידוד אחר בתפריט הקריאה"
        if (raw.any { it in '\u0590'..'\u05ff' }) return raw
        if (error is java.io.IOException) return "לא ניתן לקרוא או לכתוב למיקום הנבחר. בדקו זמינות, הרשאה ומקום פנוי ונסו שוב"
        return "הפעולה לא הושלמה. בדקו שהקובץ תקין ושהמקור זמין, ונסו שוב"
    }
}
