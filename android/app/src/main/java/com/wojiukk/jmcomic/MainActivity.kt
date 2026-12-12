package com.wojiukk.jmcomic

import android.graphics.Bitmap
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.ImageLoader
import coil.request.ImageRequest
import coil.size.Size
import coil.transform.Transformation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException

class MainActivity : AppCompatActivity() {
    private lateinit var sessionStore: SessionStore
    private lateinit var api: JmApi
    private lateinit var imageLoader: ImageLoader
    private lateinit var root: LinearLayout
    private lateinit var status: TextView
    private lateinit var resultAdapter: ComicResultAdapter
    private lateinit var chapterAdapter: ChapterAdapter
    private lateinit var readerAdapter: ReaderAdapter
    private lateinit var readerList: RecyclerView
    private var currentDetails: ComicDetails? = null
    private var currentChapterIndex = -1

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        sessionStore = SessionStore(this)
        api = JmApi(sessionStore)
        imageLoader = ImageLoader.Builder(this)
            .okHttpClient(api.imageLoaderClient())
            .build()
        showHome()
    }

    private fun showHome() {
        currentDetails = null
        root = pageRoot()
        root.addView(title("JMComic 精简客户端"))
        root.addView(label("个人使用 · 登录后搜索、阅读并缓存章节"))

        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(8))
        }
        val username = EditText(this).apply {
            hint = "JMComic 账号"
            setSingleLine(true)
            setText(sessionStore.load().username)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
        }
        val password = EditText(this).apply {
            hint = "密码"
            setSingleLine(true)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        form.addView(username, matchWrap())
        form.addView(password, matchWrap())
        val authActions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        authActions.addView(actionButton("登录") {
            setStatus("正在登录…")
            lifecycleScope.launch {
                try {
                    val session = api.login(username.text.toString().trim(), password.text.toString())
                    setStatus("已登录：${session.username}")
                    showHome()
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    setStatus(error.message ?: "登录失败")
                }
            }
        }, weightedWrap())
        authActions.addView(actionButton("退出登录") {
            api.clearSession()
            password.text.clear()
            setStatus("已退出登录")
            showHome()
        }, weightedWrap())
        form.addView(authActions, matchWrap())
        val loggedIn = sessionStore.load().isLoggedIn
        form.addView(
            label(if (loggedIn) "登录状态：${sessionStore.load().username}" else "登录状态：未登录")
        )
        root.addView(form, matchWrap())

        val searchBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(16), dp(4), dp(16), dp(4))
        }
        val keyword = EditText(this).apply {
            hint = "漫画名称或 JM 编号"
            setSingleLine(true)
            inputType = android.text.InputType.TYPE_CLASS_TEXT
        }
        searchBox.addView(keyword, LinearLayout.LayoutParams(0, dp(52), 1f))
        searchBox.addView(actionButton("搜索") {
            val query = keyword.text.toString().trim()
            if (query.isBlank()) {
                setStatus("请输入搜索关键词")
            } else if (!sessionStore.load().isLoggedIn) {
                setStatus("请先登录 JMComic 账号")
            } else {
                search(query)
            }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(52)))
        root.addView(searchBox)
        root.addView(actionButton("打开最近缓存章节") { openRecentCache() }, matchWrap())

        status = label("")
        status.setPadding(dp(16), dp(8), dp(16), dp(8))
        root.addView(status)

        resultAdapter = ComicResultAdapter { comic -> openDetails(comic.id) }
        val results = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = resultAdapter
            setHasFixedSize(false)
        }
        root.addView(results, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            0,
            1f
        ))
        setContentView(root)
    }

    private fun search(query: String) {
        val comicId = Regex("""^(?:JM)?(\d+)$""", RegexOption.IGNORE_CASE)
            .matchEntire(query)
            ?.groupValues
            ?.getOrNull(1)
        if (comicId != null) {
            openDetails(comicId)
            return
        }
        setStatus("正在搜索…")
        resultAdapter.submit(emptyList())
        lifecycleScope.launch {
            try {
                val comics = api.search(query)
                resultAdapter.submit(comics)
                setStatus("搜索完成：${comics.size} 条结果")
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                setStatus(error.message ?: "搜索失败")
            }
        }
    }

    private fun openDetails(comicId: String) {
        setStatus("正在加载漫画详情…")
        lifecycleScope.launch {
            try {
                val details = api.details(comicId)
                currentDetails = details
                showDetails(details)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                setStatus(error.message ?: "详情加载失败")
            }
        }
    }

    private fun showDetails(details: ComicDetails) {
        root = pageRoot()
        root.addView(actionButton("返回搜索") { showHome() }, matchWrap())
        val info = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(16))
        }
        info.addView(title(details.title))
        info.addView(label("JM${details.id}"))
        info.addView(label("作者：${details.authors.joinToString().ifBlank { "未知" }}"))
        info.addView(label("标签：${details.tags.joinToString("、").ifBlank { "无" }}"))
        root.addView(ScrollView(this).apply { addView(info) }, matchWrap())
        chapterAdapter = ChapterAdapter { index ->
            currentChapterIndex = index
            openChapter(details.chapters[index])
        }
        chapterAdapter.submit(details.chapters)
        val list = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = chapterAdapter
        }
        root.addView(label("章节（${details.chapters.size}）"))
        root.addView(list, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            0,
            1f
        ))
        status = label("")
        root.addView(status)
        setContentView(root)
    }

    private fun openChapter(chapter: Chapter) {
        val details = currentDetails ?: return
        setStatus("正在加载章节…")
        lifecycleScope.launch {
            try {
                val content = api.chapter(details.id, details.title, chapter)
                val pages = content.pages.map { ReaderPage(url = it.url, filename = it.filename) }
                showReader(content, pages, cached = false)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                setStatus(error.message ?: "章节加载失败")
            }
        }
    }

    private fun showReader(content: ChapterContent, pages: List<ReaderPage>, cached: Boolean) {
        root = pageRoot()
        root.addView(actionButton("返回详情") {
            currentDetails?.let(::showDetails) ?: showHome()
        }, matchWrap())
        root.addView(title(content.comicTitle))
        root.addView(label("${content.chapterTitle} · ${pages.size} 页${if (cached) " · 离线缓存" else ""}"))

        val chapterControls = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        chapterControls.addView(actionButton("上一章") { openAdjacentChapter(-1) }, weightedWrap())
        chapterControls.addView(actionButton("下一章") { openAdjacentChapter(1) }, weightedWrap())
        root.addView(chapterControls)
        val pageControls = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        pageControls.addView(actionButton("上一页") { scrollPage(-1) }, weightedWrap())
        pageControls.addView(actionButton("下一页") { scrollPage(1) }, weightedWrap())
        root.addView(pageControls)

        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        actions.addView(
            actionButton(if (cached) "已缓存本章" else "缓存本章") {
                if (cached) setStatus("本章已保存在应用私有缓存中")
                else cacheChapter(content)
            },
            weightedWrap()
        )
        actions.addView(actionButton("重试加载") {
            val details = currentDetails
            val chapter = details?.chapters?.getOrNull(currentChapterIndex)
            if (chapter != null) openChapter(chapter) else openCached(content, pages)
        }, weightedWrap())
        root.addView(actions)
        status = label("")
        root.addView(status)

        readerAdapter = ReaderAdapter(imageLoader) { position ->
            readerAdapter.reload(position)
        }
        readerAdapter.submit(pages, content)
        readerList = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = readerAdapter
            setItemViewCacheSize(2)
        }
        root.addView(readerList, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            0,
            1f
        ))
        setContentView(root)
    }

    private fun openAdjacentChapter(delta: Int) {
        val details = currentDetails ?: return
        val next = currentChapterIndex + delta
        val chapter = details.chapters.getOrNull(next)
        if (chapter == null) {
            setStatus(if (delta < 0) "已是第一章" else "已是最后一章")
            return
        }
        currentChapterIndex = next
        openChapter(chapter)
    }

    private fun scrollPage(delta: Int) {
        if (!::readerList.isInitialized) return
        val list = readerList
        val manager = list.layoutManager as? LinearLayoutManager ?: return
        val target = (manager.findFirstVisibleItemPosition() + delta)
            .coerceIn(0, (readerAdapter.itemCount - 1).coerceAtLeast(0))
        list.smoothScrollToPosition(target)
    }

    private fun cacheChapter(content: ChapterContent) {
        setStatus("正在缓存本章图片…")
        lifecycleScope.launch {
            try {
                val pages = withContext(Dispatchers.IO) {
                    val folder = chapterCacheFolder(content)
                    if (!folder.exists() && !folder.mkdirs()) {
                        throw IOException("无法创建章节缓存目录")
                    }
                    content.pages.mapIndexed { index, page ->
                        val suffix = page.filename.substringAfterLast('.', "jpg")
                            .filter(Char::isLetterOrDigit)
                            .ifBlank { "jpg" }
                        val file = File(folder, "%05d.%s".format(index, suffix))
                        val bytes = api.downloadImage(page.url)
                        file.writeBytes(bytes)
                        ReaderPage(file = file, filename = page.filename)
                    }
                }
                writeCacheManifest(content, pages)
                showReader(content, pages, cached = true)
                setStatus("已缓存 ${pages.size} 张图片，可离线重复打开")
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                setStatus(error.message ?: "缓存章节失败")
            }
        }
    }

    private fun openRecentCache() {
        lifecycleScope.launch {
            try {
                val (content, pages) = withContext(Dispatchers.IO) { readCacheManifest() }
                currentDetails = null
                currentChapterIndex = -1
                showReader(content, pages, cached = true)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                setStatus(error.message ?: "没有可用的最近章节缓存")
            }
        }
    }

    private fun openCached(content: ChapterContent, pages: List<ReaderPage>) {
        showReader(content, pages, cached = true)
    }

    private fun chapterCacheFolder(content: ChapterContent): File =
        File(File(cacheDir, "jmcomic-chapters"), "${content.comicId}-${content.chapterId}")

    private fun writeCacheManifest(content: ChapterContent, pages: List<ReaderPage>) {
        val pageFiles = JSONArray()
        pages.forEach { pageFiles.put(JSONObject()
            .put("file", it.file?.name)
            .put("filename", it.filename)
        ) }
        val manifest = JSONObject()
            .put("comicId", content.comicId)
            .put("comicTitle", content.comicTitle)
            .put("chapterId", content.chapterId)
            .put("chapterTitle", content.chapterTitle)
            .put("scrambleId", content.scrambleId)
            .put("pages", pageFiles)
        val recent = File(cacheDir, "jmcomic-chapters/recent.json")
        recent.parentFile?.mkdirs()
        recent.writeText(manifest.toString(), Charsets.UTF_8)
    }

    private fun readCacheManifest(): Pair<ChapterContent, List<ReaderPage>> {
        val manifest = JSONObject(File(cacheDir, "jmcomic-chapters/recent.json").readText())
        val content = ChapterContent(
            comicId = manifest.getString("comicId"),
            comicTitle = manifest.getString("comicTitle"),
            chapterId = manifest.getString("chapterId"),
            chapterTitle = manifest.getString("chapterTitle"),
            scrambleId = manifest.optInt("scrambleId"),
            pages = emptyList()
        )
        val folder = chapterCacheFolder(content)
        val jsonPages = manifest.getJSONArray("pages")
        val pages = (0 until jsonPages.length()).map { index ->
            val item = jsonPages.getJSONObject(index)
            val file = File(folder, item.getString("file"))
            if (!file.isFile) throw IOException("最近章节缓存文件缺失")
            ReaderPage(file = file, filename = item.getString("filename"))
        }
        if (pages.isEmpty()) throw IOException("最近章节缓存为空")
        return content to pages
    }

    private fun setStatus(message: String) {
        if (::status.isInitialized) status.text = message
    }

    private fun pageRoot(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(android.graphics.Color.WHITE)
        setPadding(dp(12), dp(12), dp(12), dp(8))
    }

    private fun title(value: String): TextView = TextView(this).apply {
        text = value
        textSize = 21f
        setTextColor(0xff202124.toInt())
        setPadding(dp(8), dp(8), dp(8), dp(4))
    }

    private fun label(value: String): TextView = TextView(this).apply {
        text = value
        textSize = 14f
        setTextColor(0xff424242.toInt())
        setPadding(dp(8), dp(5), dp(8), dp(5))
    }

    private fun actionButton(value: String, onClick: () -> Unit): Button =
        Button(this).apply {
            text = value
            setOnClickListener { onClick() }
        }

    private fun matchWrap(): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )

    private fun weightedWrap(): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private data class ReaderPage(val url: String? = null, val file: File? = null, val filename: String)

    private class ComicResultAdapter(
        private val onClick: (ComicResult) -> Unit
    ) : RecyclerView.Adapter<ComicResultAdapter.Holder>() {
        private var items = emptyList<ComicResult>()

        fun submit(values: List<ComicResult>) {
            items = values
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val text = TextView(parent.context).apply {
                textSize = 16f
                setTextColor(0xff202124.toInt())
                setPadding(20, 20, 20, 20)
            }
            return Holder(text)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val item = items[position]
            (holder.itemView as TextView).text =
                "${item.title}\nJM${item.id} · ${item.author.ifBlank { "作者未知" }}"
            holder.itemView.setOnClickListener { onClick(item) }
        }

        override fun getItemCount(): Int = items.size
        class Holder(view: View) : RecyclerView.ViewHolder(view)
    }

    private class ChapterAdapter(
        private val onClick: (Int) -> Unit
    ) : RecyclerView.Adapter<ChapterAdapter.Holder>() {
        private var items = emptyList<Chapter>()

        fun submit(values: List<Chapter>) {
            items = values
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
            Holder(TextView(parent.context).apply {
                textSize = 15f
                gravity = Gravity.CENTER_VERTICAL
                setPadding(20, 18, 20, 18)
            })

        override fun onBindViewHolder(holder: Holder, position: Int) {
            (holder.itemView as TextView).text = items[position].title
            holder.itemView.setOnClickListener { onClick(position) }
        }

        override fun getItemCount(): Int = items.size
        class Holder(view: View) : RecyclerView.ViewHolder(view)
    }

    private class ReaderAdapter(
        private val imageLoader: ImageLoader,
        private val onRetry: (Int) -> Unit
    ) : RecyclerView.Adapter<ReaderAdapter.Holder>() {
        private var pages = emptyList<ReaderPage>()
        private var content: ChapterContent? = null

        fun submit(values: List<ReaderPage>, chapter: ChapterContent) {
            pages = values
            content = chapter
            notifyDataSetChanged()
        }

        fun reload(position: Int) {
            if (position in pages.indices) notifyItemChanged(position)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val context = parent.context
            val item = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(0, 0, 0, 8)
            }
            val image = ImageView(context).apply {
                adjustViewBounds = true
                scaleType = ImageView.ScaleType.FIT_CENTER
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            }
            val error = TextView(context).apply {
                text = "图片加载失败，点此重试"
                gravity = Gravity.CENTER
                visibility = View.GONE
                setPadding(16, 20, 16, 20)
            }
            item.addView(image)
            item.addView(error)
            return Holder(item, image, error)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val page = pages[position]
            val chapter = content ?: return
            holder.error.visibility = View.GONE
            holder.error.setOnClickListener { onRetry(position) }
            val data: Any = page.file ?: page.url ?: return
            val request = ImageRequest.Builder(holder.image.context)
                .data(data)
                .size(Size.ORIGINAL)
                .transformations(
                    JmUnscrambleTransformation(chapter.chapterId, chapter.scrambleId, page.filename)
                )
                .target(holder.image)
                .listener(onError = { _, _ ->
                    holder.error.visibility = View.VISIBLE
                })
                .build()
            imageLoader.enqueue(request)
        }

        override fun getItemCount(): Int = pages.size

        class Holder(view: View, val image: ImageView, val error: TextView) :
            RecyclerView.ViewHolder(view)
    }

    private class JmUnscrambleTransformation(
        private val episodeId: String,
        private val scrambleId: Int,
        private val filename: String
    ) : Transformation {
        override val cacheKey: String =
            "jm-scramble-$episodeId-$scrambleId-$filename"

        override suspend fun transform(input: Bitmap, size: Size): Bitmap =
            unscrambleBitmap(input, episodeId, scrambleId, filename)
    }
}
