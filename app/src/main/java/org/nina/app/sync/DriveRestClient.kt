package org.nina.app.sync

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.UUID
import kotlinx.serialization.json.*

internal class DriveHttpException(val status: Int, val retryable: Boolean) : IOException("Drive HTTP $status")

/** HTTPS only, bounded responses, no token logging and no automatic redirects carrying authorization. */
internal class DriveRestClient(private val token: String, private val checkActive: () -> Unit) {
    data class File(val id: String, val mimeType: String, val properties: Map<String, String>)
    private val json = Json { ignoreUnknownKeys = true }

    /** Used transiently for Google's required revoke Account; no account details are persisted. */
    fun accountName(): String = response(request("GET", "$BASE/about?fields=user(emailAddress)"))
        .getValue("user").jsonObject.getValue("emailAddress").jsonPrimitive.content.also {
            require(it.isNotBlank() && it.length <= 512) { "Missing Drive account identity" }
        }

    fun folders(): List<File> = list("mimeType = 'application/vnd.google-apps.folder' and ${marker("kind", "folder")}")
    fun chunks(folder: String): List<File> = list("'${quote(folder)}' in parents and ${marker("kind", "chunk")}")
    fun chunk(folder: String, chunkId: String): File? = list("'${quote(folder)}' in parents and ${marker("chunkId", chunkId)}").firstOrNull()

    fun createFolder(): String = response(request("POST", "$BASE/files?fields=id", json.encodeToString(JsonObject.serializer(), buildJsonObject {
        put("name", "Nina Reading Data"); put("mimeType", "application/vnd.google-apps.folder")
        put("appProperties", properties("folder"))
    }).toByteArray(Charsets.UTF_8), "application/json; charset=UTF-8")).getValue("id").jsonPrimitive.content

    fun upload(folder: String, bytes: ByteArray, chunk: DriveChunkCodec.Chunk, deviceId: String): String {
        val boundary = "nina_${UUID.randomUUID()}"
        val metadata = buildJsonObject {
            put("name", "operations-${chunk.chunkId}.json"); put("mimeType", "application/json")
            put("parents", JsonArray(listOf(JsonPrimitive(folder))))
            put("appProperties", properties("chunk", chunk.chunkId, if (chunk.operations.all { it.entity == org.nina.core.SyncEntity.ANNOTATION }) "annotations" else "reading", deviceId))
        }
        val body = ByteArrayOutputStream().apply {
            write("--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n$metadata\r\n".toByteArray(Charsets.UTF_8))
            write("--$boundary\r\nContent-Type: application/json\r\n\r\n".toByteArray(Charsets.UTF_8))
            write(bytes); write("\r\n--$boundary--\r\n".toByteArray(Charsets.UTF_8))
        }.toByteArray()
        return response(request("POST", "https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart&fields=id", body,
            "multipart/related; boundary=$boundary")).getValue("id").jsonPrimitive.content
    }

    fun download(id: String): ByteArray = request("GET", "$BASE/files/${encode(id)}?alt=media", limit = DriveChunkCodec.MAX_BYTES)

    private fun list(query: String): List<File> {
        val output = mutableListOf<File>(); var page: String? = null
        val visited = mutableSetOf<String>()
        do {
            val url = "$BASE/files?spaces=drive&pageSize=1000&fields=nextPageToken,files(id,mimeType,appProperties)&q=${encode("trashed = false and ${marker("app", "org.nina.app")} and ($query)")}" + (page?.let { "&pageToken=${encode(it)}" } ?: "")
            val data = response(request("GET", url))
            data["files"]?.jsonArray?.forEach { item ->
                val obj = item.jsonObject
                output += File(obj.getValue("id").jsonPrimitive.content, obj["mimeType"]?.jsonPrimitive?.content ?: "",
                    obj["appProperties"]?.jsonObject?.mapValues { it.value.jsonPrimitive.content } ?: emptyMap())
            }
            require(output.size <= 10_000) { "Too many Drive sync files" }
            page = data["nextPageToken"]?.jsonPrimitive?.contentOrNull
            require(page == null || visited.add(page)) { "Repeated Drive pagination token" }
        } while (page != null)
        return output.sortedBy { it.id }
    }

    private fun request(method: String, url: String, body: ByteArray? = null, contentType: String? = null, limit: Int = 4 * 1024 * 1024): ByteArray {
        checkActive()
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = method; connection.connectTimeout = 20_000; connection.readTimeout = 30_000
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("Authorization", "Bearer $token")
            if (body != null) {
                connection.doOutput = true; connection.setRequestProperty("Content-Type", contentType)
                connection.setFixedLengthStreamingMode(body.size); connection.outputStream.use { it.write(body) }
            }
            val status = connection.responseCode
            if (status !in 200..299) throw DriveHttpException(status, status == 429 || status in 500..599 || status == 403)
            require(connection.contentLengthLong <= limit || connection.contentLengthLong < 0) { "Drive response exceeds the size limit" }
            return connection.inputStream.use { stream ->
                val output = ByteArrayOutputStream(); val buffer = ByteArray(8192)
                while (true) {
                    checkActive(); val count = stream.read(buffer); if (count < 0) break
                    require(output.size() + count <= limit) { "Drive response exceeds the size limit" }; output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
        } finally { connection.disconnect() }
    }

    private fun response(bytes: ByteArray) = json.parseToJsonElement(bytes.toString(Charsets.UTF_8)).jsonObject
    private fun properties(kind: String, chunkId: String? = null, category: String? = null, deviceId: String? = null) = buildJsonObject {
        put("app", "org.nina.app"); put("kind", kind); put("schema", "1")
        chunkId?.let { put("chunkId", it) }; category?.let { put("category", it) }; deviceId?.let { put("deviceId", it.take(100)) }
    }
    private fun marker(key: String, value: String) = "appProperties has { key='${quote(key)}' and value='${quote(value)}' }"
    private fun quote(value: String) = value.replace("\\", "\\\\").replace("'", "\\'")
    private fun encode(value: String) = URLEncoder.encode(value, "UTF-8")
    companion object { const val BASE = "https://www.googleapis.com/drive/v3" }
}
