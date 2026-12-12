package com.wojiukk.jmcomic

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.util.Base64
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.FormBody
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class ComicResult(
    val id: String,
    val title: String,
    val author: String,
    val coverUrl: String
)

data class BrowseSection(
    val title: String,
    val comics: List<ComicResult>
)

data class Chapter(
    val id: String,
    val title: String,
    val sort: Int
)

data class ComicDetails(
    val id: String,
    val title: String,
    val authors: List<String>,
    val tags: List<String>,
    val chapters: List<Chapter>
)

data class ChapterPage(
    val url: String,
    val filename: String
)

data class ChapterContent(
    val comicId: String,
    val comicTitle: String,
    val chapterId: String,
    val chapterTitle: String,
    val scrambleId: Int,
    val pages: List<ChapterPage>
)

class JmApi(private val sessionStore: SessionStore) {
    private val apiBase = API_BASE.toHttpUrl()
    private val imageBase = IMAGE_BASE.toHttpUrl()
    private val cookieJar = PersistentCookieJar(sessionStore)
    private val client = OkHttpClient.Builder()
        .cookieJar(cookieJar)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .callTimeout(45, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()
    private val imageClient = client.newBuilder()
        .addInterceptor { chain ->
            chain.proceed(
                chain.request().newBuilder()
                    .header("Referer", "https://comic18j-susu.com/")
                    .header(
                        "User-Agent",
                        "Mozilla/5.0 (Linux; Android 7.1.2; Mobile) AppleWebKit/537.36 Chrome/120.0 Mobile Safari/537.36"
                    )
                    .build()
            )
        }
        .build()

    suspend fun login(username: String, password: String): LoginSession {
        require(username.isNotBlank()) { "请输入账号" }
        require(password.isNotBlank()) { "请输入密码" }
        val (timestamp, body) = execute { ts ->
            Request.Builder()
                .url(apiBase.newBuilder().addPathSegment("login").build())
                .headers(apiHeaders(ts, "18comicAPP", includeVersion = true, includeAuth = false))
                .post(
                    FormBody.Builder()
                        .add("username", username)
                        .add("password", password)
                        .build()
                )
                .build()
        }
        val data = parseEnvelope(body, timestamp)
        val token = data.optString("jwttoken")
        if (token.isBlank()) throw IOException("登录成功响应中没有会话 token")
        val session = LoginSession(data.optString("username", username), token, cookieJar.snapshot())
        sessionStore.save(session)
        return session
    }

    suspend fun search(keyword: String): List<ComicResult> {
        val data = apiGet(
            "search/",
            listOf(
                "search_query" to keyword,
                "page" to "1",
                "o" to "mr",
                "search_type" to "site",
                "lang" to "CN"
            )
        )
        val content = data.optJSONArray("content") ?: JSONArray()
        return parseComicList(content)
    }

    suspend fun browse(): List<BrowseSection> {
        val sections = apiGetArray(
            "promote/",
            listOf("page" to "0", "lang" to "CN")
        )
        return (0 until sections.length()).mapNotNull { index ->
            val section = sections.optJSONObject(index) ?: return@mapNotNull null
            val comics = parseComicList(section.optJSONArray("content") ?: JSONArray())
            if (comics.isEmpty()) return@mapNotNull null
            BrowseSection(
                title = section.optString("title").ifBlank { "推荐" },
                comics = comics
            )
        }
    }

    suspend fun details(comicId: String): ComicDetails {
        val data = apiGet(
            "album/",
            listOf("lang" to "CN", "comicName" to "", "id" to comicId)
        )
        val authors = stringList(data.opt("author"))
        val tags = stringList(data.opt("tags"))
        val series = data.optJSONArray("series") ?: JSONArray()
        val chapters = if (series.length() == 0) {
            listOf(Chapter(comicId, "第1话", 0))
        } else {
            (0 until series.length()).mapNotNull { index ->
                val item = series.optJSONObject(index) ?: return@mapNotNull null
                val id = item.optString("id")
                if (id.isBlank()) return@mapNotNull null
                Chapter(
                    id = id,
                    title = item.optString("name").ifBlank { "第${index + 1}话" },
                    sort = item.optString("sort").toIntOrNull() ?: index
                )
            }
        }
        return ComicDetails(
            id = data.optString("id", comicId),
            title = data.optString("name", "JM$comicId"),
            authors = authors,
            tags = tags,
            chapters = chapters
        )
    }

    suspend fun chapter(comicId: String, comicTitle: String, chapter: Chapter): ChapterContent {
        val data = apiGet(
            "comic_read/",
            listOf("lang" to "CN", "id" to chapter.id)
        )
        val pagesJson = data.optJSONArray("images") ?: JSONArray()
        val pages = (0 until pagesJson.length()).mapNotNull { index ->
            val item = pagesJson.optJSONObject(index) ?: return@mapNotNull null
            val source = item.optString("image")
            val imageUrl = source.toHttpUrlOrNull()
            val filename = imageUrl?.pathSegments?.lastOrNull()
                ?: Regex("""/media/photos/${Regex.escape(chapter.id)}/([^?/"']+)""")
                    .find(source)?.groupValues?.getOrNull(1)
            if (filename.isNullOrBlank()) return@mapNotNull null
            val page = item.optString("page").toIntOrNull() ?: index
            page to ChapterPage(
                url = imageBase.newBuilder()
                    .addPathSegments("media/photos/${chapter.id}/$filename")
                    .build()
                    .toString(),
                filename = filename
            )
        }.sortedBy { it.first }.map { it.second }
        if (pages.isEmpty()) throw IOException("章节没有可用图片地址")

        var scrambleId = data.optString("scramble_id").toIntOrNull() ?: 0
        if (scrambleId == 0) {
            val templateData = rawContentGet(
                "chapter_view_template/",
                listOf(
                    "id" to chapter.id,
                    "mode" to "vertical",
                    "page" to "0",
                    "app_img_shunt" to "NaN"
                )
            )
            scrambleId = Regex("""var scramble_id = (\d+)""")
                .find(templateData)?.groupValues?.get(1)?.toIntOrNull()
                ?: throw IOException("章节响应中缺少图片分割参数")
        }

        return ChapterContent(
            comicId = comicId,
            comicTitle = comicTitle,
            chapterId = chapter.id,
            chapterTitle = chapter.title,
            scrambleId = scrambleId,
            pages = pages
        )
    }

    suspend fun downloadImage(url: String): ByteArray = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(url)
            .header("Referer", "https://comic18j-susu.com/")
            .header(
                "User-Agent",
                "Mozilla/5.0 (Linux; Android 7.1.2; Mobile) AppleWebKit/537.36 Chrome/120.0 Mobile Safari/537.36"
            )
            .header("Accept", "image/avif,image/webp,image/apng,image/*,*/*;q=0.8")
            .build()
        executeBytes(request)
    }

    fun imageLoaderClient(): OkHttpClient = imageClient

    fun clearSession() {
        cookieJar.clear()
        sessionStore.clear()
    }

    private suspend fun apiGet(path: String, query: List<Pair<String, String>>): JSONObject {
        val (timestamp, body) = execute { ts ->
            Request.Builder()
                .url(buildUrl(path, query))
                .headers(apiHeaders(ts, "18comicAPP", includeVersion = true))
                .build()
        }
        return parseEnvelope(body, timestamp)
    }

    private suspend fun apiGetArray(path: String, query: List<Pair<String, String>>): JSONArray {
        val (timestamp, body) = execute { ts ->
            Request.Builder()
                .url(buildUrl(path, query))
                .headers(apiHeaders(ts, "18comicAPP", includeVersion = true))
                .build()
        }
        val decoded = parseEnvelopeData(body, timestamp)
        return try {
            JSONArray(decoded)
        } catch (error: Exception) {
            throw IOException("服务器响应内容不是有效 JSON 数组", error)
        }
    }

    private suspend fun rawContentGet(
        path: String,
        query: List<Pair<String, String>>
    ): String {
        val (_, body) = execute { ts ->
            Request.Builder()
                .url(buildUrl(path, query))
                .headers(
                    apiHeaders(
                        ts,
                        "18comicAPPContent",
                        includeVersion = false,
                        includeAuth = false
                    )
                )
                .build()
        }
        return body
    }

    private fun buildUrl(path: String, query: List<Pair<String, String>>): HttpUrl {
        val builder = apiBase.newBuilder().addPathSegments(path)
        query.forEach { (key, value) -> builder.addQueryParameter(key, value) }
        return builder.build()
    }

    private fun apiHeaders(
        timestamp: Long,
        secret: String,
        includeVersion: Boolean,
        includeAuth: Boolean = true
    ): Headers {
        val builder = Headers.Builder()
            .add("tokenparam", "$timestamp,2.1.14")
            .add("token", md5("$timestamp$secret"))
        if (includeVersion) {
            builder.add("version", "v1.3.8")
            builder.add("Accept", "application/json")
        } else {
            builder.add(
                "User-Agent",
                "Mozilla/5.0 (Linux; Android 7.1.2; Mobile) AppleWebKit/537.36 Chrome/120.0 Mobile Safari/537.36"
            )
        }
        if (includeAuth) {
            sessionStore.load().token.takeIf(String::isNotBlank)?.let {
                builder.add("authorization", "Bearer $it")
            }
        }
        return builder.build()
    }

    private suspend fun execute(requestFactory: (Long) -> Request): Pair<Long, String> {
        var lastFailure: IOException? = null
        repeat(3) { attempt ->
            val timestamp = System.currentTimeMillis() / 1000
            try {
                val response = withContext(Dispatchers.IO) {
                    client.newCall(requestFactory(timestamp)).execute()
                }
                response.use {
                    val body = it.body?.string().orEmpty()
                    if (it.isSuccessful) return timestamp to body
                    if (it.code in 500..599 && attempt < 2) {
                        lastFailure = IOException("HTTP ${it.code}")
                    } else {
                        val detail = runCatching {
                            JSONObject(body).optString("errorMsg").ifBlank {
                                JSONObject(body).optString("message")
                            }
                        }.getOrNull().orEmpty()
                        throw HttpStatusException(
                            detail.ifBlank { "请求失败（HTTP ${it.code}）" }
                        )
                    }
                }
            } catch (error: IOException) {
                if (attempt == 2) throw error
                lastFailure = error
            }
            kotlinx.coroutines.delay(350L * (attempt + 1))
        }
        throw lastFailure ?: IOException("请求失败")
    }

    private suspend fun executeBytes(request: Request): ByteArray {
        var lastFailure: IOException? = null
        repeat(3) { attempt ->
            try {
                return withContext(Dispatchers.IO) {
                    client.newCall(request).execute().use { response ->
                        if (response.isSuccessful) {
                            response.body?.bytes() ?: throw IOException("图片响应为空")
                        } else if (response.code in 500..599) {
                            throw IOException("图片请求失败（HTTP ${response.code}）")
                        } else {
                            throw HttpStatusException("图片请求失败（HTTP ${response.code}）")
                        }
                    }
                }
            } catch (error: IOException) {
                if (attempt == 2) throw error
                lastFailure = error
                kotlinx.coroutines.delay(350L * (attempt + 1))
            }
        }
        throw lastFailure ?: IOException("图片下载失败")
    }

    private fun parseEnvelope(body: String, timestamp: Long): JSONObject {
        val decoded = parseEnvelopeData(body, timestamp)
        return try {
            JSONObject(decoded)
        } catch (error: Exception) {
            throw IOException("服务器响应内容不是有效 JSON", error)
        }
    }

    private fun parseEnvelopeData(body: String, timestamp: Long): String {
        val envelope = try {
            JSONObject(body)
        } catch (error: Exception) {
            throw IOException("服务器返回了无法识别的数据", error)
        }
        val code = envelope.optInt("code")
        if (code != 200) {
            throw IOException(
                envelope.optString("errorMsg").ifBlank {
                    envelope.optString("message").ifBlank { "JMComic API 错误（$code）" }
                }
            )
        }
        val data = envelope.opt("data")
        if (data is JSONObject || data is JSONArray) return data.toString()
        if (data !is String || data.isBlank()) throw IOException("服务器响应缺少 data")
        return try {
            if (data.trimStart().startsWith("{") || data.trimStart().startsWith("[")) {
                data
            } else {
                decryptResponse(data, timestamp)
            }
        } catch (error: Exception) {
            throw IOException("解密服务器响应失败", error)
        }
    }

    private fun parseComicList(content: JSONArray): List<ComicResult> =
        (0 until content.length()).mapNotNull { index ->
            val item = content.optJSONObject(index) ?: return@mapNotNull null
            val id = item.optString("id")
            if (id.isBlank()) return@mapNotNull null
            ComicResult(
                id = id,
                title = item.optString("name", "JM$id"),
                author = item.optString("author"),
                coverUrl = imageBase.newBuilder()
                    .addPathSegments("media/albums/${id}_3x4.jpg")
                    .build()
                    .toString()
            )
        }

    private fun decryptResponse(data: String, timestamp: Long): String {
        val encrypted = Base64.decode(data, Base64.DEFAULT)
        val key = md5("${timestamp}185Hcomic3PAPP7R").toByteArray(Charsets.UTF_8)
        val cipher = Cipher.getInstance("AES/ECB/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"))
        val plain = cipher.doFinal(encrypted)
        val padding = plain.last().toInt() and 0xff
        require(padding in 1..16 && padding <= plain.size)
        return String(plain.copyOf(plain.size - padding), Charsets.UTF_8)
    }

    private fun md5(value: String): String =
        MessageDigest.getInstance("MD5")
            .digest(value.toByteArray(Charsets.UTF_8))
            .toHexString()

    private fun stringList(value: Any?): List<String> = when (value) {
        is JSONArray -> (0 until value.length()).mapNotNull { value.optString(it).takeIf(String::isNotBlank) }
        is String -> value.split(Regex("\\s+")).filter(String::isNotBlank)
        else -> emptyList()
    }

    private class PersistentCookieJar(private val store: SessionStore) : CookieJar {
        private val cookies = LinkedHashMap<String, Cookie>().apply {
            store.load().cookies.forEach { value ->
                val json = JSONObject(value)
                val cookieBuilder = Cookie.Builder()
                    .name(json.getString("name"))
                    .value(json.getString("value"))
                    .path(json.getString("path"))
                val domain = json.getString("domain")
                if (json.optBoolean("hostOnly")) {
                    cookieBuilder.hostOnlyDomain(domain)
                } else {
                    cookieBuilder.domain(domain)
                }
                if (json.optBoolean("persistent")) {
                    cookieBuilder.expiresAt(json.getLong("expiresAt"))
                }
                if (json.optBoolean("secure")) cookieBuilder.secure()
                if (json.optBoolean("httpOnly")) cookieBuilder.httpOnly()
                val cookie = cookieBuilder.build()
                put(cookieKey(cookie), cookie)
            }
        }

        @Synchronized
        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            cookies.forEach { this.cookies[cookieKey(it)] = it }
            persist()
        }

        @Synchronized
        override fun loadForRequest(url: HttpUrl): List<Cookie> {
            val now = System.currentTimeMillis()
            val iterator = cookies.iterator()
            while (iterator.hasNext()) {
                if (iterator.next().value.expiresAt < now) iterator.remove()
            }
            return cookies.values.filter { it.matches(url) }
        }

        @Synchronized
        fun snapshot(): List<String> = cookies.values.map { cookie ->
            JSONObject()
                .put("name", cookie.name)
                .put("value", cookie.value)
                .put("domain", cookie.domain)
                .put("path", cookie.path)
                .put("expiresAt", cookie.expiresAt)
                .put("persistent", cookie.persistent)
                .put("hostOnly", cookie.hostOnly)
                .put("secure", cookie.secure)
                .put("httpOnly", cookie.httpOnly)
                .toString()
        }

        @Synchronized
        fun clear() {
            cookies.clear()
        }

        private fun persist() = store.updateCookies(snapshot())

        private fun cookieKey(cookie: Cookie): String =
            "${cookie.domain}|${cookie.path}|${cookie.name}"
    }

    private class HttpStatusException(message: String) : RuntimeException(message)

    companion object {
        const val API_BASE = "https://www.cdnbtd.cc"
        const val IMAGE_BASE = "https://cdn-msp.jmapiproxy1.cc"
    }
}

fun scrambleSegmentCount(episodeId: String, scrambleId: Int, filename: String): Int {
    val id = episodeId.toIntOrNull() ?: return 0
    if (id < scrambleId) return 0
    if (id < 268850) return 10
    val hash = MessageDigest.getInstance("MD5")
        .digest(
            "$id${filename.substringBeforeLast('.', filename)}"
                .toByteArray(Charsets.UTF_8)
        )
        .toHexString()
    val modulus = if (id > 421926) 8 else 10
    return (hash.last().code % modulus) * 2 + 2
}

private fun ByteArray.toHexString(): String =
    joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }

fun unscrambleBitmap(input: Bitmap, episodeId: String, scrambleId: Int, filename: String): Bitmap {
    val count = scrambleSegmentCount(episodeId, scrambleId, filename)
    if (count <= 1 || input.height < count) return input

    val output = Bitmap.createBitmap(input.width, input.height, Bitmap.Config.ARGB_8888)
    output.setHasAlpha(input.hasAlpha())
    val canvas = Canvas(output)
    val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    val regularHeight = input.height / count
    var destinationY = 0
    for (index in count - 1 downTo 0) {
        val top = index * regularHeight
        val bottom = if (index == count - 1) input.height else top + regularHeight
        val height = bottom - top
        canvas.drawBitmap(
            input,
            Rect(0, top, input.width, bottom),
            Rect(0, destinationY, input.width, destinationY + height),
            paint
        )
        destinationY += height
    }
    return output
}
