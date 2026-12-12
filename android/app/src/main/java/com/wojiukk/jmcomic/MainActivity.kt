package com.wojiukk.jmcomic

import android.content.Context
import android.graphics.Bitmap
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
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
    private lateinit var contentList: RecyclerView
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
        val session = sessionStore.load()
        val accountRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val accountButton = actionButton(
            if (session.isLoggedIn) "账号：${session.username}" else "未登录 · 点此登录"
        ) {}
        accountButton.gravity = Gravity.START or Gravity.CENTER_VERTICAL
        accountRow.addView(accountButton, LinearLayout.LayoutParams(0, dp(44), 1f))
        accountButton.setOnClickListener {
            if (session.isLoggedIn) {
                PopupMenu(this, accountButton).apply {
                    menu.add("退出登录").setOnMenuItemClickListener {
                        api.clearSession()
                        showHome()
                        true
                    }
                    show()
                }
            } else {
                loginPanel.visibility =
                    if (loginPanel.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            }
        }
        root.addView(accountRow)

        loginPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(4), dp(8), dp(4))
            visibility = View.GONE
        }
        val username = EditText(this).apply {
            hint = "JMComic 账号"
            setSingleLine(true)
            setText(session.username)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
        }
        val password = EditText(this).apply {
            hint = "密码"
            setSingleLine(true)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        loginPanel.addView(username, matchWrap())
        loginPanel.addView(password, matchWrap())
        loginPanel.addView(actionButton("登录") {
            setStatus("正在登录…")
            lifecycleScope.launch {
                try {
                    val session = api.login(username.text.toString().trim(), password.text.toString())
                    showHome()
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    setStatus(error.message ?: "登录失败")
                }
            }
        }, matchWrap())
        root.addView(loginPanel, matchWrap())

        val searchBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(4), 0, dp(4))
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
        root.addView(actionButton("打开最近缓存章节") { openRecentCache() }, compactWrap())

        status = label("")
        status.setPadding(dp(8), dp(2), dp(8), dp(2))
        status.visibility = View.GONE
        root.addView(status)

        resultAdapter = ComicResultAdapter(imageLoader) { comic -> openDetails(comic.id) }
        browseAdapter = BrowseAdapter(imageLoader) { comic -> openDetails(comic.id) }
        contentList = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = browseAdapter
            setHasFixedSize(false)
        }
        root.addView(contentList, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            0,
            1f
        ))
        setContentView(root)
        loadBrowse()
    }

    private lateinit var loginPanel: LinearLayout
    private lateinit var browseAdapter: BrowseAdapter

    private fun loadBrowse() {
        setStatus("正在加载推荐…")
        lifecycleScope.launch {
            try {
                val sections = api.browse()
                browseAdapter.submit(sections)
                setStatus(if (sections.isEmpty()) "暂无推荐内容" else "")
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                setStatus(error.message ?: "推荐内容加载失败")
            }
        }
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
        contentList.adapter = resultAdapter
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
        status.visibility = View.GONE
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
        val toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        toolbar.addView(actionButton("‹ 返回") {
            currentDetails?.let(::showDetails) ?: showHome()
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)))
        val chapterLabel = TextView(this).apply {
            text = "${content.comicTitle} · ${content.chapterTitle}"
            textSize = 14f
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), 0, dp(6), 0)
        }
        toolbar.addView(chapterLabel, LinearLayout.LayoutParams(0, dp(44), 1f))
        val more = actionButton("⋮") {}
        more.minWidth = dp(44)
        toolbar.addView(more, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)))
        root.addView(toolbar)

        status = label("")
        status.visibility = View.GONE
        root.addView(status)

        readerAdapter = ReaderAdapter(
            imageLoader = imageLoader,
            onRetry = { position -> readerAdapter.reload(position) },
            onImageClick = { view -> showReaderMenu(view, content, pages, cached) }
        )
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
        more.setOnClickListener { showReaderMenu(more, content, pages, cached) }
    }

    private fun showReaderMenu(
        anchor: View,
        content: ChapterContent,
        pages: List<ReaderPage>,
        cached: Boolean
    ) {
        val chapters = currentDetails?.chapters.orEmpty()
        val canChangeChapter = currentChapterIndex in chapters.indices
        PopupMenu(this, anchor).apply {
            menu.add("上一页").setOnMenuItemClickListener {
                scrollPage(-1)
                true
            }
            menu.add("下一页").setOnMenuItemClickListener {
                scrollPage(1)
                true
            }
            menu.add("上一章").apply {
                isEnabled = canChangeChapter && currentChapterIndex > 0
                setOnMenuItemClickListener {
                    openAdjacentChapter(-1)
                    true
                }
            }
            menu.add("下一章").apply {
                isEnabled = canChangeChapter && currentChapterIndex < chapters.lastIndex
                setOnMenuItemClickListener {
                    openAdjacentChapter(1)
                    true
                }
            }
            menu.add(if (cached) "本章已缓存" else "缓存本章").apply {
                isEnabled = !cached
                setOnMenuItemClickListener {
                    cacheChapter(content)
                    true
                }
            }
            menu.add("重新加载本章").setOnMenuItemClickListener {
                val chapter = currentDetails?.chapters?.getOrNull(currentChapterIndex)
                if (chapter != null) openChapter(chapter) else openCached(content, pages)
                true
            }
            show()
        }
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
        if (::status.isInitialized) {
            status.text = message
            status.visibility = if (message.isBlank()) View.GONE else View.VISIBLE
        }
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

    private fun compactWrap(): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            dp(40)
        )

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private data class ReaderPage(val url: String? = null, val file: File? = null, val filename: String)

    private class ComicResultAdapter(
        private val imageLoader: ImageLoader,
        private val onClick: (ComicResult) -> Unit
    ) : RecyclerView.Adapter<ComicResultAdapter.Holder>() {
        private var items = emptyList<ComicResult>()

        fun submit(values: List<ComicResult>) {
            items = values
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val context = parent.context
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(context.dp(8), context.dp(6), context.dp(8), context.dp(6))
            }
            val cover = ImageView(context).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = android.graphics.drawable.ColorDrawable(0xffeeeeee.toInt())
                layoutParams = LinearLayout.LayoutParams(context.dp(88), context.dp(124))
            }
            val details = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(context.dp(12), 0, context.dp(8), 0)
            }
            val title = TextView(context).apply {
                textSize = 16f
                maxLines = 3
                ellipsize = android.text.TextUtils.TruncateAt.END
                setTextColor(0xff202124.toInt())
            }
            val author = TextView(context).apply {
                textSize = 13f
                maxLines = 2
                setTextColor(0xff666666.toInt())
                setPadding(0, context.dp(6), 0, 0)
            }
            details.addView(title)
            details.addView(author)
            row.addView(cover)
            row.addView(details, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
            return Holder(row, cover, title, author)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val item = items[position]
            holder.title.text = item.title
            holder.author.text = "JM${item.id} · ${item.author.ifBlank { "作者未知" }}"
            bindCover(imageLoader, holder.cover, item)
            holder.itemView.setOnClickListener { onClick(item) }
        }

        override fun getItemCount(): Int = items.size
        class Holder(
            view: View,
            val cover: ImageView,
            val title: TextView,
            val author: TextView
        ) : RecyclerView.ViewHolder(view)
    }

    private class BrowseAdapter(
        private val imageLoader: ImageLoader,
        private val onClick: (ComicResult) -> Unit
    ) : RecyclerView.Adapter<BrowseAdapter.Holder>() {
        private var items = emptyList<BrowseSection>()

        fun submit(values: List<BrowseSection>) {
            items = values
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val context = parent.context
            val column = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, context.dp(6), 0, context.dp(8))
            }
            val heading = TextView(context).apply {
                textSize = 17f
                setTextColor(0xff202124.toInt())
                setPadding(context.dp(8), context.dp(8), context.dp(8), context.dp(6))
            }
            val list = RecyclerView(context).apply {
                layoutManager = LinearLayoutManager(context, RecyclerView.HORIZONTAL, false)
                overScrollMode = View.OVER_SCROLL_NEVER
            }
            column.addView(heading)
            column.addView(list, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                context.dp(208)
            ))
            return Holder(column, heading, list)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val section = items[position]
            holder.heading.text = section.title
            val adapter = (holder.list.adapter as? ComicCardAdapter)
                ?: ComicCardAdapter(imageLoader, onClick).also { holder.list.adapter = it }
            adapter.submit(section.comics)
        }

        override fun getItemCount(): Int = items.size

        class Holder(view: View, val heading: TextView, val list: RecyclerView) :
            RecyclerView.ViewHolder(view)
    }

    private class ComicCardAdapter(
        private val imageLoader: ImageLoader,
        private val onClick: (ComicResult) -> Unit
    ) : RecyclerView.Adapter<ComicCardAdapter.Holder>() {
        private var items = emptyList<ComicResult>()

        fun submit(values: List<ComicResult>) {
            items = values
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val context = parent.context
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(context.dp(4), 0, context.dp(4), 0)
                layoutParams = RecyclerView.LayoutParams(context.dp(116), ViewGroup.LayoutParams.MATCH_PARENT)
            }
            val cover = ImageView(context).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = android.graphics.drawable.ColorDrawable(0xffeeeeee.toInt())
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    context.dp(150)
                )
            }
            val title = TextView(context).apply {
                textSize = 12f
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
                setTextColor(0xff303030.toInt())
                setPadding(0, context.dp(4), 0, 0)
            }
            card.addView(cover)
            card.addView(title)
            return Holder(card, cover, title)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val comic = items[position]
            holder.title.text = comic.title
            bindCover(imageLoader, holder.cover, comic)
            holder.itemView.setOnClickListener { onClick(comic) }
        }

        override fun getItemCount(): Int = items.size
        class Holder(view: View, val cover: ImageView, val title: TextView) :
            RecyclerView.ViewHolder(view)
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
        private val onRetry: (Int) -> Unit,
        private val onImageClick: (View) -> Unit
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
            holder.image.setOnClickListener { onImageClick(it) }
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

    private fun bindCover(imageLoader: ImageLoader, image: ImageView, comic: ComicResult) {
        image.setImageDrawable(null)
        image.contentDescription = comic.title
        imageLoader.enqueue(
            ImageRequest.Builder(image.context)
                .data(comic.coverUrl)
                .size(240, 320)
                .crossfade(true)
                .target(image)
                .build()
        )
    }

    private fun Context.dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()
