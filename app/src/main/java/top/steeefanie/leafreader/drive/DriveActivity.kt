package top.steeefanie.leafreader.drive

import android.content.Intent
import android.os.Bundle
import android.os.Parcelable
import android.view.View
import android.widget.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.*
import top.steeefanie.leafreader.ReaderApplication
import top.steeefanie.leafreader.reader.ReaderActivity
import top.steeefanie.leafreader.ui.*
import top.steeefanie.leafreader.BuildConfig

class DriveActivity : PaperActivity() {
    private val app get() = application as ReaderApplication
    private lateinit var account: TextView
    private lateinit var state: TextView
    private lateinit var directory: androidx.recyclerview.widget.RecyclerView
    private lateinit var path: TextView
    private val parents = mutableListOf<Pair<String, String>>()
    private var operation: Job? = null
    private var displayedOwner: String? = null
    private var restoredDirectoryState:Parcelable?=null
    private fun stateName(value: String) = when (value) {
        "connected" -> "已授权"; "revoked" -> "已撤销"; "unbound" -> "已解绑"; else -> "需要重新绑定"
    }


    private lateinit var directoryAdapter:DirectoryAdapter
    private var unbound:View?=null
    private var phoneUnbound:ScrollingHeaderAdapter?=null
    private lateinit var breadcrumb:LinearLayout
    private val owner = MutableStateFlow<String?>(null)
    private var connectionId: String? = null
    private var visibleEntries = emptyList<RemoteEntry>()
    private var offlineHashes = emptySet<String>()
    private lateinit var batchButton: View
    private lateinit var queueButton: Button
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        savedInstanceState?.let { saved ->
            val ids=saved.getStringArrayList("directoryIds").orEmpty()
            val names=saved.getStringArrayList("directoryNames").orEmpty()
            if(ids.size==names.size)parents.addAll(ids.zip(names))
            displayedOwner=saved.getString("directoryOwner")
            @Suppress("DEPRECATION")
            restoredDirectoryState=saved.getParcelable("directoryScroll")
        }
        val root=column()
        val pageHeading=if(BuildConfig.PHONE_EDITION)column().apply { allowGlassOverflow() } else root
        val nativeActions=listOf(
            iconButton(Glyph.SYNC,"同步并刷新"){task{app.drive.synchronize();app.drive.uploadPending();refreshDirectory()}},
            iconButton(Glyph.SETTINGS,"连接与账号",::connectionSettings)
        )
        val fixedControls=if(BuildConfig.PHONE_EDITION)row().apply {
            allowGlassOverflow()
            gravity=android.view.Gravity.END or android.view.Gravity.CENTER_VERTICAL
            addView(toolbarActions(nativeActions))
        } else null
        pageHeading.addView(pageHeader("云盘",actions=if(BuildConfig.PHONE_EDITION)emptyList() else nativeActions).apply{
            if(BuildConfig.PHONE_EDITION){
                setPaddingRelative(0,paddingTop,dp(114),paddingBottom)
                minimumHeight=dp(84)
            }
        })
        val headingPadding=if(BuildConfig.PHONE_EDITION)0 else 20
        account=label("",PaperText.DETAIL).apply{pad(headingPadding,8);setTextColor(context.palette.secondary)}
        pageHeading.addView(account)
        state=label("",PaperText.DETAIL).apply{pad(headingPadding,8);setTextColor(context.palette.secondary)}
        pageHeading.addView(state)
        path=label("我的书库",PaperText.BODY).apply{maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.MIDDLE}
        breadcrumb=row().apply{pad(if(BuildConfig.PHONE_EDITION)0 else 8,4)
            addView(iconButton(Glyph.BACK,"返回上级目录"){if(parents.size>1)navigateDirectory()})
            addView(path,LinearLayout.LayoutParams(0,-2,1f))
        }
        batchButton = iconButton(Glyph.DOWNLOAD, "批量下载") { chooseDownloads() }.apply { isEnabled = false }
        breadcrumb.addView(batchButton)
        pageHeading.addView(breadcrumb)
        queueButton = button("下载队列") { showDownloads() }.apply { visibility = View.GONE }
        pageHeading.addView(queueButton)
        if (!BuildConfig.PHONE_EDITION) pageHeading.addView(rule())
        val stage=android.widget.FrameLayout(this)
        val connectPrompt=column().apply{
            if(BuildConfig.PHONE_EDITION)allowGlassOverflow()
            gravity=android.view.Gravity.CENTER;pad(28,24)
            addView(emptyState("把书库带在身边","连接你的私人云盘，\n选择书籍下载后，即可离线阅读。",Glyph.CLOUD))
            addView(button("连接云盘",true){connectionSettings()},LinearLayout.LayoutParams(dp(240),-2).apply{
                gravity=android.view.Gravity.CENTER_HORIZONTAL
            })
        }
        directoryAdapter=DirectoryAdapter(select={entry,offline->
            if(entry.kind=="directory") navigateDirectory(entry)
            else if(offline && entry.ownerKey==app.repository.owner.value) startActivity(Intent(this,ReaderActivity::class.java).putExtra("bookHash",entry.hash).putExtra("ownerKey",entry.ownerKey))
            else enqueue(listOf(entry))
        }, menu=::bookMenu, cancel=::cancelDownload)
        directory=androidx.recyclerview.widget.RecyclerView(this).apply{
            val configuration = resources.configuration
            val compact = if (BuildConfig.PHONE_EDITION) configuration.screenWidthDp < 600
                else isNarrowTallWindow(configuration.screenWidthDp, configuration.screenHeightDp)
            val columns = if (compact) 1 else 2
            layoutManager=androidx.recyclerview.widget.GridLayoutManager(this@DriveActivity, columns).apply {
                if(BuildConfig.PHONE_EDITION)spanSizeLookup=object:androidx.recyclerview.widget.GridLayoutManager.SpanSizeLookup(){
                    override fun getSpanSize(position:Int)=if(position==0 || position>directoryAdapter.itemCount) columns else 1
                }
            }
            adapter=if(BuildConfig.PHONE_EDITION){
                val prompt=ScrollingHeaderAdapter(connectPrompt)
                phoneUnbound=prompt
                androidx.recyclerview.widget.ConcatAdapter(ScrollingHeaderAdapter(pageHeading),directoryAdapter,prompt)
            } else directoryAdapter
            itemAnimator=null
            val gutter=dp(if(BuildConfig.PHONE_EDITION)PhoneTuning.horizontalInset else 8)
            setPadding(gutter,0,gutter,dp(20));clipToPadding=false
        }
        stage.addView(directory,android.widget.FrameLayout.LayoutParams(-1,-1))
        if(BuildConfig.PHONE_EDITION)installTabbedRoot(root,stage,"云盘",directory,fixedControls=fixedControls)
        else {
            val scroll=ScrollView(this).apply{isFillViewport=true;addView(connectPrompt)}
            unbound=scroll
            stage.addView(scroll,android.widget.FrameLayout.LayoutParams(-1,-1))
            installTabbedRoot(root,stage,"云盘",directory,scroll)
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { app.drive.status.collect { state.text = if (it == "未连接云盘") "本地书籍不受连接状态影响" else it } }
                launch { app.drive.downloads.collect { renderRows() } }
                launch { observeOfflineBooks() }
            }
        }
    }
    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun observeOfflineBooks() {
        owner.flatMapLatest { key ->
            if (key == null) flowOf(emptyList())
            else app.repository.dao.observeOwnedBooks(key)
        }.collect { books ->
            offlineHashes = books.mapTo(hashSetOf()) { it.hash }
            renderRows()
        }
    }

    override fun onSaveInstanceState(outState:Bundle) {
        outState.putStringArrayList("directoryIds",ArrayList(parents.map { it.first }))
        outState.putStringArrayList("directoryNames",ArrayList(parents.map { it.second }))
        outState.putString("directoryOwner",displayedOwner)
        outState.putParcelable("directoryScroll",restoredDirectoryState ?: directory.layoutManager?.onSaveInstanceState())
        super.onSaveInstanceState(outState)
    }
    private fun connectionSettings() {
        startActivity(Intent(this,DriveConnectionActivity::class.java))
    }
    override fun onResume() {
        super.onResume()
        lifecycleScope.launch { showConnection() }
    }
    private suspend fun showConnection(){
        val connection=app.drive.connection()
        account.text=if(connection==null)"尚未连接" else "${connection.userName} · ${connection.deviceName} · ${stateName(connection.status)}"
        connectionId = connection?.id
        owner.value = connection?.ownerKey
        val connected=connection!=null
        if(BuildConfig.PHONE_EDITION)phoneUnbound?.isVisible=!connected
        else {
            unbound?.visibility=if(connected)View.GONE else View.VISIBLE
            directory.visibility=if(connected)View.VISIBLE else View.GONE
        }
        breadcrumb.visibility=if(connected)View.VISIBLE else View.GONE
        if(displayedOwner!=connection?.ownerKey || (connection!=null && parents.firstOrNull()?.first!=connection.rootId)){
            displayedOwner=connection?.ownerKey;parents.clear();restoredDirectoryState=null
            visibleEntries = emptyList()
            offlineHashes = emptySet()
            if(connection!=null)parents+=connection.rootId to "我的书库"
        }
        if(connection!=null)render(app.drive.cachedDirectory(parents.last().first))
        else renderRows()
    }
    private fun navigateDirectory(child: RemoteEntry? = null) = task {
        val current = parents.lastOrNull() ?: return@task
        val account = displayedOwner ?: return@task
        if (child != null && (child.ownerKey != account || child.parentId != current.first)) return@task
        val target = child?.id ?: parents.getOrNull(parents.lastIndex - 1)?.first ?: return@task
        val cached = app.drive.cachedDirectory(target)
        if (account != displayedOwner || current != parents.lastOrNull()) return@task
        // Commit the path with its cached rows, even if the subsequent refresh fails offline.
        if (child == null) parents.removeAt(parents.lastIndex) else parents += child.id to child.name
        render(cached)
        refreshDirectory()
    }
    private suspend fun refreshDirectory(){
        val parent = parents.lastOrNull()?.first
        val result=withContext(Dispatchers.IO){app.drive.refreshDirectory(parent)}
        if(parents.isEmpty())parents+=result.parentId to "我的书库"
        render(result.entries)
    }
    private fun render(entries: List<RemoteEntry>) {
        path.text = parents.joinToString(" / ") { it.second }
        visibleEntries = entries.filter { it.ownerKey == owner.value && it.name != ".reader" &&
            !it.name.endsWith(".json", true) && !it.format.equals("json", true) }
        renderRows()
        if (visibleEntries.isEmpty()) state.text = "当前目录暂无书籍，点刷新获取最新内容"
    }

    private fun currentDownloads(): Map<String, BookDownload> {
        val id = connectionId ?: return emptyMap()
        return app.drive.downloads.value.filter { (key, download) ->
            key == app.drive.downloadKey(id, key.fileId) && download.entry.ownerKey == owner.value
        }.mapKeys { it.key.fileId }
    }

    private fun renderRows() {
        val downloads = currentDownloads()
        val activeCount = downloads.values.count { it.phase != DownloadPhase.FAILED }
        val queueVisibility = if (downloads.isEmpty()) View.GONE else View.VISIBLE
        val queueLabel = if (activeCount == 0) "下载记录" else "下载队列 · ${activeCount} 项"
        if (queueButton.visibility != queueVisibility) queueButton.visibility = queueVisibility
        if (queueButton.text != queueLabel) queueButton.text = queueLabel
        batchButton.isEnabled = visibleEntries.any { canDownload(it, downloads) }
        directoryAdapter.submitList(visibleEntries.map { entry ->
            DirectoryItem(entry, entry.kind == "file" && entry.hash in offlineHashes, downloads[entry.id])
        }) {
            restoredDirectoryState?.takeIf { directoryAdapter.itemCount > 0 }?.let { saved ->
                directory.layoutManager?.onRestoreInstanceState(saved)
                restoredDirectoryState = null
            }
        }
    }

    private fun canDownload(entry: RemoteEntry, downloads: Map<String, BookDownload>): Boolean =
        entry.kind == "file" && entry.format.ifBlank { entry.name.substringAfterLast('.', "") }.lowercase() in setOf("epub", "pdf") &&
            entry.hash !in offlineHashes && downloads[entry.id]?.phase.let { it == null || it == DownloadPhase.FAILED }

    private fun chooseDownloads() {
        val downloads = currentDownloads()
        val candidates = visibleEntries.filter { canDownload(it, downloads) }
        if (candidates.isEmpty()) return
        val options = ListView(this).apply {
            pad(12, 4)
            choiceMode = ListView.CHOICE_MODE_MULTIPLE
            if (BuildConfig.PHONE_EDITION) divider = null
            adapter = ArrayAdapter(this@DriveActivity, android.R.layout.simple_list_item_multiple_choice,
                candidates.map { it.name })
        }
        val panel = PaperPanel.Builder(this).setTitle("批量下载").setView(options)
            .setPositiveButton("加入下载") { _, _ ->
                enqueue(candidates.filterIndexed { index, _ -> options.isItemChecked(index) })
            }
            .setNegativeButton("取消", null).show()
        val confirm = panel.getButton(android.content.DialogInterface.BUTTON_POSITIVE)
        confirm.isEnabled = false
        options.setOnItemClickListener { _, _, _, _ -> confirm.isEnabled = options.checkedItemCount > 0 }
    }

    private fun showDownloads() {
        val adapter = DirectoryAdapter(
            select = { entry, offline -> if (!offline) enqueue(listOf(entry)) },
            menu = { _, _ -> },
            cancel = ::cancelDownload,
        )
        val rows = androidx.recyclerview.widget.RecyclerView(this).apply {
            layoutManager = androidx.recyclerview.widget.LinearLayoutManager(this@DriveActivity)
            itemAnimator = null
            this.adapter = adapter
        }
        val panel = PaperPanel.Builder(this).setTitle("下载队列").setView(rows)
            .setNegativeButton("关闭", null).show()
        val observer = lifecycleScope.launch {
            app.drive.downloads.collect {
                val items = currentDownloads().values.map { DirectoryItem(it.entry, it.entry.hash in offlineHashes, it) }
                if (items.isEmpty()) panel.dismiss() else adapter.submitList(items)
            }
        }
        panel.setOnDismissListener { observer.cancel() }
    }

    private fun cancelDownload(entry: RemoteEntry) {
        val id = connectionId ?: return
        app.drive.cancelDownload(app.drive.downloadKey(id, entry.id))
    }
    private fun bookMenu(entry:RemoteEntry,offline:Boolean) {
        if(entry.kind!="file" || currentDownloads()[entry.id]?.phase.let { it != null && it != DownloadPhase.FAILED })return
        if(entry.ownerKey!=app.repository.owner.value){message("账号已切换，请刷新目录");return}
        PaperPanel.Builder(this).setTitle(entry.name).alignItemsEnd().setItems(
            if(offline)arrayOf(BookRemoval.LOCAL,BookRemoval.CLOUD_ONLY,BookRemoval.CLOUD) else arrayOf(BookRemoval.DELETE)){_,index->
            val local={task{app.repository.book(entry.hash,entry.ownerKey)?.let { app.repository.remove(it,entry.ownerKey) }}}
            when{
                !offline->BookRemoval.confirmCloud(this,entry.name){task{app.drive.deleteBook(entry.hash,entry.ownerKey,entry)}}
                index==0->BookRemoval.confirmLocal(this,entry.name,local)
                index==1->BookRemoval.confirmCloudOnly(this,entry.name){task{app.drive.deleteBook(entry.hash,entry.ownerKey,entry,keepLocal=true)}}
                else->BookRemoval.confirmCloud(this,entry.name){task{app.drive.deleteBook(entry.hash,entry.ownerKey,entry)}}
            }
        }.setNegativeButton("关闭",null).show()
    }
    private fun enqueue(entries: List<RemoteEntry>) {
        if (entries.isEmpty()) return
        lifecycleScope.launch {
            try {
                app.drive.enqueueDownloads(entries.filter { it.hash !in offlineHashes }, app.engine::validate)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                message(safeError(failure))
            }
        }
    }
    private fun task(action: suspend () -> Unit) {
        if (operation?.isActive == true) { message("正在处理，请稍候"); return }
        operation = lifecycleScope.launch {
            try { action(); showConnection() }
            catch (cancel: CancellationException) { throw cancel }
            catch (e: Exception) { state.text = safeError(e); message(safeError(e)) }
        }
    }
    private fun safeError(e: Exception): String = when (e) {
        is DriveException -> if (e.status == 404 && app.repository.owner.value == "local") "云盘尚未提供阅读器接口，或地址不正确" else e.message.orEmpty()
        is IllegalArgumentException, is IllegalStateException -> e.message ?: "云盘响应校验失败"
        else -> "连接失败，请检查网络和接口状态；本地数据与同步队列已保留"
    }

}


private data class DirectoryItem(val entry:RemoteEntry,val offline:Boolean,val download:BookDownload?=null)
private class DirectoryAdapter(val select:(RemoteEntry,Boolean)->Unit,val menu:(RemoteEntry,Boolean)->Unit,val cancel:(RemoteEntry)->Unit):androidx.recyclerview.widget.ListAdapter<DirectoryItem,DirectoryAdapter.Holder>(object:androidx.recyclerview.widget.DiffUtil.ItemCallback<DirectoryItem>(){
    override fun areItemsTheSame(a:DirectoryItem,b:DirectoryItem)=a.entry.ownerKey==b.entry.ownerKey && a.entry.id==b.entry.id
    override fun areContentsTheSame(a:DirectoryItem,b:DirectoryItem)=a==b
}){
    class Holder(val root:LinearLayout,val icon:ImageView,val title:TextView,val detail:TextView,val status:TextView,val action:ImageButton):androidx.recyclerview.widget.RecyclerView.ViewHolder(root)
    override fun onCreateViewHolder(parent:android.view.ViewGroup,type:Int):Holder{
        val c=parent.context
        val root=c.column().apply { if (!BuildConfig.PHONE_EDITION) pad(8,0) }
        val row=c.row().apply{
            pad(12,10);minimumHeight=c.dp(80);isFocusable=true;gravity=android.view.Gravity.BOTTOM
            background=if(BuildConfig.PHONE_EDITION)c.phoneRipple(c.palette.card,PhoneTuning.cardRadius(24)) else c.touchBackground()
        }
        val icon=ImageView(c);row.addView(icon,LinearLayout.LayoutParams(c.dp(26),c.dp(30)).apply{rightMargin=c.dp(12)})
        val title=c.label("",PaperText.BODY).apply{maxLines=2;ellipsize=android.text.TextUtils.TruncateAt.END}
        val detail=c.label("",PaperText.DETAIL).apply{maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.END;setTextColor(context.palette.secondary);setPadding(0,c.dp(6),0,0)}
        val status=c.label("",PaperText.DETAIL).apply{maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.END;setTextColor(context.palette.secondary);setPadding(0,c.dp(4),0,0)}
        row.addView(c.column().apply{addView(title);addView(detail);addView(status)},LinearLayout.LayoutParams(0,-2,1f))
        val action=c.iconButton(Glyph.NEXT,"打开"){}
        row.addView(action,LinearLayout.LayoutParams(c.dp(48),c.dp(48)))
        root.addView(row)
        if (BuildConfig.PHONE_EDITION) root.addView(c.gap(8))
        else root.addView(c.rule(Paper.CONTENT_INSET-8))
        return Holder(root,icon,title,detail,status,action)
    }
    override fun onBindViewHolder(holder:Holder,position:Int){
        val item=getItem(position);val entry=item.entry;val folder=entry.kind=="directory"
        holder.icon.setImageDrawable(PaperIcon(if(folder)Glyph.FOLDER else Glyph.BOOK,
            if(BuildConfig.PHONE_EDITION)holder.icon.context.palette.accent else Paper.INK))
        holder.title.maxLines=if(folder)2 else 1
        holder.title.text=if(folder)entry.name else entry.name.replace(Regex("(?i)\\.(epub|pdf)$"),"")
        val size=if(entry.size>=1024*1024)String.format(java.util.Locale.ROOT,"%.1f MB",entry.size/1048576.0) else "${entry.size/1024} KB"
        val format=entry.format.ifBlank { entry.name.substringAfterLast('.',"") }.uppercase(java.util.Locale.ROOT)
        holder.detail.text=if(folder)"文件夹" else "${format.ifBlank { "文件" }} · $size"
        holder.status.visibility=if(folder)View.GONE else View.VISIBLE
        val download = item.download
        holder.status.text = when (download?.phase) {
            DownloadPhase.QUEUED -> if (download.ahead == 0) "排队中" else "排队中 · 前方还有 ${download.ahead} 本"
            DownloadPhase.ACTIVE -> if (download.bytes == 0L) "正在下载…" else
                "正在下载 · ${formatBytes(download.bytes)} / ${formatBytes(download.total)}"
            DownloadPhase.CANCELLING -> "正在取消…"
            DownloadPhase.FAILED -> if (item.offline) "已下载" else "下载失败 · 点击重试"
            null -> if (item.offline) "已下载" else "未下载"
        }
        val cancellable = download?.phase == DownloadPhase.QUEUED || download?.phase == DownloadPhase.ACTIVE
        val blocked = cancellable || download?.phase == DownloadPhase.CANCELLING
        val glyph = when {
            folder -> Glyph.NEXT
            blocked -> Glyph.CLOSE
            item.offline -> Glyph.CHECK
            download?.phase == DownloadPhase.FAILED -> Glyph.SYNC
            else -> Glyph.DOWNLOAD
        }
        holder.action.isEnabled = download?.phase != DownloadPhase.CANCELLING
        holder.action.setImageDrawable(PaperIcon(glyph, holder.action.context.palette.ink))
        holder.action.contentDescription = when {
            folder -> "打开 ${entry.name}"
            blocked -> "取消下载 ${entry.name}"
            item.offline -> "阅读 ${entry.name}"
            else -> "下载 ${entry.name}"
        }
        val row = holder.root.getChildAt(0)
        row.setOnLongClickListener { if (folder || blocked) false else { menu(entry, item.offline); true } }
        row.setOnClickListener { if (!blocked) select(entry, item.offline) }
        holder.action.setOnClickListener {
            if (cancellable) cancel(entry) else if (!blocked) select(entry, item.offline)
        }
    }

    private fun formatBytes(bytes: Long): String =
        if (bytes >= 1024 * 1024) String.format(java.util.Locale.ROOT, "%.1f MB", bytes / 1048576.0)
        else "${bytes / 1024} KB"
}
