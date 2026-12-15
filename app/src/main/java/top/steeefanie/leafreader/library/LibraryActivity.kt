package top.steeefanie.leafreader.library

import android.content.Intent
import android.os.Bundle
import android.text.*
import android.view.*
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import top.steeefanie.leafreader.ui.PaperPanel as AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import top.steeefanie.leafreader.BuildConfig
import top.steeefanie.leafreader.R
import androidx.core.content.edit
import androidx.core.graphics.drawable.toDrawable
import androidx.core.view.isVisible
import top.steeefanie.leafreader.ReaderApplication
import top.steeefanie.leafreader.reader.ReaderActivity
import top.steeefanie.leafreader.storage.*
import top.steeefanie.leafreader.ui.*

class LibraryActivity:PaperActivity() {
    private val app get()=application as ReaderApplication
    private var snapshot=LibrarySnapshot("local",emptyList())
    private var query=""
    private val searching = MutableStateFlow(false)
    private var busy=false
    private lateinit var status:TextView
    private lateinit var adapter:BooksAdapter
    private lateinit var header:HeaderAdapter
    private var phoneBookCount:TextView?=null
    private lateinit var empty:EmptyAdapter
    private lateinit var list:RecyclerView
    private var shown=emptyList<LibraryItem>()
    private var sort=0
    private var grid=true
    private var widthDp = 0
    private var heightDp = 0
    private val narrowTall get() = isNarrowTallWindow(widthDp, heightDp)
    private val compactRows get() = BuildConfig.PHONE_EDITION || narrowTall
    private fun columns() = when {
        !grid -> if (if (BuildConfig.PHONE_EDITION) widthDp < 600 else narrowTall) 1 else 2
        BuildConfig.PHONE_EDITION -> PhoneTuning.gridColumns ?: (widthDp / 116).coerceIn(if (widthDp < 320) 2 else 3, 6)
        narrowTall -> 3
        else -> 4
    }
    private var coverJob:Job?=null
    private var coverKey=""
    private var phoneSortPopup:PopupWindow?=null
    private val bookStartPosition get() = if (BuildConfig.PHONE_EDITION) 2 else 1
    private val importer = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) runTask {
            var imported = 0; var duplicate = 0
            val failures = mutableListOf<String>()
            uris.forEachIndexed { index, uri ->
                status.text = getString(R.string.library_import_progress, index + 1, uris.size)
                try { if (app.repository.importBook(uri, app.engine::validate)) imported++ else duplicate++ }
                catch (cancel: CancellationException) { throw cancel }
                catch (e: Exception) { failures += "第 ${index + 1} 个文件：${e.message}" }
            }
            AlertDialog.Builder(this).setTitle("导入完成")
                .setMessage("新增 $imported 本，重复 $duplicate 本，失败 ${failures.size} 本。\n${failures.take(8).joinToString("\n")}")
                .setPositiveButton("确定", null).show()
        }
    }

    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        sort=getSharedPreferences("library-ui",0).getInt("sort",0)
        grid=getSharedPreferences("library-ui",0).getString("layout","grid")!="list"
        widthDp = resources.configuration.screenWidthDp
        heightDp = resources.configuration.screenHeightDp
        val root=column()
        val pageHeading=if(BuildConfig.PHONE_EDITION)column() else root
        val fixedControls=if(BuildConfig.PHONE_EDITION)column().apply { allowGlassOverflow() } else null
        val searchSpacer=if(fixedControls!=null)gap(56).apply{visibility=View.GONE} else null
        val title=label("书库",if(BuildConfig.PHONE_EDITION)PhoneTuning.titleSize else PaperText.PAGE_TITLE).strong()
        val input=EditText(this).apply {
            applyInputColors()
            hint="搜索书名或作者";textSize=PaperText.BODY;isSingleLine=true;minHeight=dp(48);pad(10,6)
            background=if(BuildConfig.PHONE_EDITION)null
                else paperBackground(android.graphics.Color.WHITE,android.graphics.Color.GRAY)
            addTextChangedListener(object:TextWatcher {
                override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){}
                override fun afterTextChanged(s:Editable?){}
                override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){
                    query=s.toString().trim()
                    searching.value=query.isNotBlank()
                    refresh()
                }
            })
        }
        // Reserve the title, toolbar insets, search margins and three icon slots before fitting the hint.
        val separateSearch = !BuildConfig.PHONE_EDITION && dp(widthDp) <
            dp(2 * Paper.CONTENT_INSET + 24 + 4 + 3 * 48) + title.paint.measureText(title.text.toString()) +
            input.paddingLeft + input.paint.measureText(input.hint.toString()) + input.paddingRight
        val hiddenSearch=if(BuildConfig.PHONE_EDITION || separateSearch)View.GONE else View.INVISIBLE
        val search=row().apply {
            visibility=hiddenSearch
            if(BuildConfig.PHONE_EDITION) { allowGlassOverflow(); pad(0,4) }
            else if(separateSearch)pad(Paper.CONTENT_INSET)
        }
        fun closeSearch(){
            input.setText("");search.visibility=hiddenSearch;input.clearFocus()
            searchSpacer?.visibility=View.GONE
            (getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).hideSoftInputFromWindow(input.windowToken,0)
        }
        search.addView(if(fixedControls!=null) phoneGlassControl(input) else input,
            LinearLayout.LayoutParams(0,if(BuildConfig.PHONE_EDITION)dp(48) else -2,1f))
        search.addView(if (fixedControls!=null) phonePanelButton("关闭搜索") { closeSearch() }
            else iconButton(Glyph.CLOSE,"关闭搜索"){closeSearch()})
        val searchButton = iconButton(Glyph.SEARCH, "搜索书籍") {
            if (search.isVisible) closeSearch()
            else {
                search.visibility=View.VISIBLE;input.requestFocus()
                searchSpacer?.visibility=View.VISIBLE
                input.post {
                    list.scrollToPosition(0)
                    if (BuildConfig.PHONE_EDITION) {
                        (getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager)
                            .showSoftInput(input,android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
                    }
                }
            }
        }
        val importButton = iconButton(Glyph.PLUS, "导入书籍") {
            if(!busy)importer.launch(arrayOf("application/epub+zip","application/pdf","application/octet-stream"))
        }
        pageHeading.addView(row().apply {
            pad(20,12);minimumHeight=dp(Paper.PAGE_HEADER_HEIGHT)
            if(BuildConfig.PHONE_EDITION){
                setPaddingRelative(dp(5),dp(16),dp(119),dp(12))
                minimumHeight=dp(84)
            }
            if(BuildConfig.PHONE_EDITION || separateSearch)addView(title,LinearLayout.LayoutParams(0,-2,1f))
            else {
                addView(title)
                addView(search,LinearLayout.LayoutParams(0,-2,1f).apply{leftMargin=dp(24);rightMargin=dp(4)})
            }
            if(fixedControls!=null) fixedControls.addView(row().apply {
                allowGlassOverflow()
                gravity=Gravity.END or Gravity.CENTER_VERTICAL
                addView(toolbarActions(listOf(searchButton,importButton), elastic = true))
            })
            else {addView(searchButton);addView(importButton)}
        })
        if(separateSearch)pageHeading.addView(search,LinearLayout.LayoutParams(-1,-2))
        if(fixedControls!=null && searchSpacer!=null) {
            fixedControls.addView(gap(12))
            fixedControls.addView(search)
            fixedControls.addView(buildPhoneViewControls())
            pageHeading.addView(searchSpacer)
        }
        status=label("",PaperText.DETAIL).apply{pad(if(BuildConfig.PHONE_EDITION)5 else 20,8);visibility=View.GONE}
        pageHeading.addView(status)
        adapter=BooksAdapter(app,lifecycleScope,grid,compactRows,::open,::menu)
        header=HeaderAdapter{buildHeader()};empty=EmptyAdapter(this)
        list=RecyclerView(this).apply {
            if (BuildConfig.BUILD_TYPE == "preview") {
                id = R.id.preview_scroll
                this@LibraryActivity.adapter.stateRestorationPolicy =
                    RecyclerView.Adapter.StateRestorationPolicy.PREVENT_WHEN_EMPTY
            }
            layoutManager=GridLayoutManager(this@LibraryActivity,columns()).apply {
                spanSizeLookup=object:GridLayoutManager.SpanSizeLookup(){
                    override fun getSpanSize(position:Int)=
                        if(position < bookStartPosition || position >= bookStartPosition + this@LibraryActivity.adapter.itemCount)
                            spanCount else 1
                }
            }
            adapter=if(BuildConfig.PHONE_EDITION)
                ConcatAdapter(ScrollingHeaderAdapter(pageHeading),header,this@LibraryActivity.adapter,empty)
            else ConcatAdapter(header,this@LibraryActivity.adapter,empty)
            itemAnimator=null;clipToPadding=false
            val inset=if(BuildConfig.PHONE_EDITION)dp(PhoneTuning.horizontalInset)-dp(5) else dp(8)
            setPadding(inset,0,inset,dp(16))
            addOnScrollListener(object:RecyclerView.OnScrollListener(){override fun onScrolled(view:RecyclerView,dx:Int,dy:Int){scheduleMetadata()}})
        }
        installTabbedRoot(root,list,"书库",list,fixedControls=fixedControls)
        savedInstanceState?.getString("previewQuery")?.takeIf { it.isNotBlank() }?.let {
            search.visibility = View.VISIBLE
            searchSpacer?.visibility = View.VISIBLE
            input.setText(it)
        }
        root.addOnLayoutChangeListener { view, _, _, _, _, _, _, _, _ ->
            val bars = androidx.core.view.ViewCompat.getRootWindowInsets(view)?.getInsetsIgnoringVisibility(
                androidx.core.view.WindowInsetsCompat.Type.systemBars() or
                    androidx.core.view.WindowInsetsCompat.Type.displayCutout(),
            )
            val density = resources.displayMetrics.density
            val width = ((view.width - (bars?.left ?: 0) - (bars?.right ?: 0)) / density).toInt()
            val height = ((view.height - (bars?.top ?: 0) - (bars?.bottom ?: 0)) / density).toInt()
            if (width > 0 && height > 0 && (width != widthDp || height != heightDp)) {
                widthDp = width
                heightDp = height
                list.post { applyLibraryLayout() }
            }
        }
        lifecycleScope.launch { repeatOnLifecycle(Lifecycle.State.STARTED) {
            val library = app.presentation.library.stateIn(this, SharingStarted.Eagerly, null).filterNotNull()
            launch(Dispatchers.Default) { indexMissingAuthors(library) }
            library.collect { value ->
                if (value.owner == app.repository.owner.value) { snapshot = value; refresh() }
            }
        } }
    }
    private suspend fun indexMissingAuthors(library: Flow<LibrarySnapshot>) {
        // A changed query reuses the same scan. Failed books get one attempt per search.
        combine(searching, app.repository.owner) { active, owner -> owner.takeIf { active } }
            .collectLatest { owner ->
                if (owner == null) return@collectLatest
                val attempted = hashSetOf<String>()
                library.collect { value ->
                    if (value.owner != owner) return@collect
                    for (item in value.items) {
                        if (item.metadata != null || !attempted.add(item.book.hash)) continue
                        currentCoroutineContext().ensureActive()
                        app.presentation.ensureAuthor(item.book)
                    }
                }
            }
    }
    override fun onSaveInstanceState(outState: Bundle) {
        if (BuildConfig.BUILD_TYPE == "preview") outState.putString("previewQuery", query)
        super.onSaveInstanceState(outState)
    }
    override fun onStart(){super.onStart();coverKey=""}
    override fun onStop(){phoneSortPopup?.dismiss();coverJob?.cancel();super.onStop()}
    private fun refresh(){
        if(!::adapter.isInitialized)return
        val matches=snapshot.items.filter{it.book.title.contains(query,true) || it.metadata?.author?.contains(query,true)==true}
        shown=when(sort){1->matches.sortedBy{it.book.title.lowercase()};2->matches.sortedByDescending{it.book.importedAt};else->matches.sortedByDescending{it.book.lastRead}.let{rows->rows.sortedWith(compareByDescending<LibraryItem>{it.book.lastRead}.thenByDescending{it.book.importedAt})}}
        adapter.submitList(shown)
        if (BuildConfig.PHONE_EDITION) phoneBookCount?.text = bookCountLabel()
        else header.notifyItemChanged(0)
        empty.show=shown.isEmpty()
        empty.search=query.isNotBlank();list.post{scheduleMetadata()}
    }
    private fun bookCountLabel() = "${if(query.isBlank())"全部书籍" else "搜索结果"} · ${shown.size} 本"
    private fun buildHeader():View=column().apply {
        if(BuildConfig.PHONE_EDITION)setBackgroundColor(android.graphics.Color.TRANSPARENT)
        addView(row().apply {
            pad(if(BuildConfig.PHONE_EDITION)5 else 12,6)
            if(BuildConfig.PHONE_EDITION){
                minimumHeight=dp(56)
                setPaddingRelative(dp(5),paddingTop,dp(177),paddingBottom)
            }
            addView(label(bookCountLabel(),PaperText.BODY).strong().apply{
                gravity=Gravity.CENTER_VERTICAL
                setLineSpacing(0f,1f)
                if(BuildConfig.PHONE_EDITION) {
                    phoneBookCount=this
                    maxLines=1
                    ellipsize=TextUtils.TruncateAt.END
                    androidx.core.widget.TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(
                        this, 12, 18, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
                }
            },LinearLayout.LayoutParams(0,-2,1f).apply{gravity=Gravity.CENTER_VERTICAL})
            if(!BuildConfig.PHONE_EDITION) {
                fun viewChoice(glyph:Glyph,title:String,useGrid:Boolean) = addView(iconButton(glyph,title){setLayout(useGrid)}.apply {
                    isSelected=grid==useGrid
                    setImageDrawable(PaperIcon(glyph,filled=isSelected))
                })
                viewChoice(Glyph.GRID,"宫格视图",true)
                viewChoice(Glyph.LIST,"列表视图",false)
                addView(iconButton(Glyph.SORT,"书籍排序"){sortMenu()})
            }
        })
    }

    private fun buildPhoneViewControls(): View = row().apply {
        clipChildren = false
        clipToPadding = false
        gravity=Gravity.END or Gravity.CENTER_VERTICAL
        setPadding(0,dp(6),0,dp(6))
        val viewSwitcher=PhoneSelectionBar(context,4,if(grid)0 else 1) { setLayout(it==0) }.apply {
            listOf(Glyph.GRID to "宫格视图",Glyph.LIST to "列表视图").forEach { (glyph,title) ->
                addOption(FrameLayout(context).apply {
                    contentDescription=title
                    background=context.phoneRipple()
                    addView(ImageView(context).apply {
                        importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
                        setImageDrawable(PaperIcon(glyph, palette.ink, filled = false))
                    },FrameLayout.LayoutParams(dp(20),dp(20),Gravity.CENTER))
                })
            }
        }
        val viewGlass = LiquidGlassLayout(context).apply {
            addView(viewSwitcher, FrameLayout.LayoutParams(-1,-1))
        }
        addView(viewGlass,LinearLayout.LayoutParams(dp(112),dp(48)))
        val sortButton=iconButton(Glyph.SORT,"书籍排序"){}.apply {
            minimumWidth=dp(48);minimumHeight=dp(48)
            setPadding(dp(12),dp(12),dp(12),dp(12))
            setOnClickListener { sortMenu(it) }
        }
        val sortGlass = context.phoneGlassControl(sortButton, elastic = true, pull = true)
        viewGlass.neighbor = sortGlass
        viewGlass.ownsBridge = true
        sortGlass.neighbor = viewGlass
        addView(sortGlass,LinearLayout.LayoutParams(dp(48),dp(48)).apply{
            marginStart=dp(8)
        })
    }

    private fun setLayout(useGrid:Boolean){
        if(grid==useGrid)return
        grid = useGrid
        getSharedPreferences("library-ui", 0).edit { putString("layout", if (grid) "grid" else "list") }
        applyLibraryLayout()
    }

    private fun applyLibraryLayout() {
        val manager = list.layoutManager as GridLayoutManager
        val spans = columns()
        if (manager.spanCount == spans && adapter.grid == grid && adapter.compactRows == compactRows) return
        val first = manager.findFirstVisibleItemPosition().coerceAtLeast(0)
        val offset = manager.findViewByPosition(first)?.top?.minus(list.paddingTop) ?: 0
        manager.spanCount = spans
        adapter.updateLayout(grid, compactRows)
        if(!BuildConfig.PHONE_EDITION)header.notifyItemChanged(0)
        manager.scrollToPositionWithOffset(first, offset)
        coverKey="";list.post{scheduleMetadata()}
    }
    private fun sortMenu(anchor:View?=null){
        val options=arrayOf("最近阅读","书名","最近导入")
        fun select(index:Int){
            sort = index
            getSharedPreferences("library-ui", 0).edit { putInt("sort", index) }
            refresh()
            list.scrollToPosition(0)
        }
        if(anchor!=null) {
            if (phoneSortPopup?.isShowing == true) return
            val surface = LiquidGlassLayout(this, cornerDp = 28, material = GlassMaterial.MENU).apply {
                source = this@LibraryActivity.findViewById(R.id.phone_backdrop)
                isClickable = true
            }
            val gap = dp(6)
            val topRoom = anchor.height + gap + dp(6)
            val sideRoom = dp(32)
            val popupRoot = FrameLayout(this).apply {
                clipChildren = false
                clipToPadding = false
                addView(surface, FrameLayout.LayoutParams(dp(168), -2).apply {
                    setMargins(sideRoom, topRoom, sideRoom, dp(32))
                })
            }
            val anchorGlass = anchor.parent as? LiquidGlassLayout ?: anchor
            val reveal = GlassReveal(surface, anchorGlass)
            lateinit var choices: PhoneSelectionBar
            val popup = object : PopupWindow(popupRoot, dp(168) + 2 * sideRoom, WindowManager.LayoutParams.WRAP_CONTENT, true) {
                private var closing = false
                private var chosen: Int? = null

                fun choose(index: Int) {
                    if (closing || !isShowing) return
                    chosen = index
                    dismiss()
                }

                override fun dismiss() {
                    if (closing || !isShowing) return
                    closing = true
                    choices.blockSelection()
                    if (this@LibraryActivity.isFinishing || !anchor.isShown ||
                        !lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) {
                        dismissNow()
                    } else reveal.close(::dismissNow)
                }

                private fun dismissNow() {
                    val index = chosen.also { chosen = null }
                    reveal.dispose()
                    super.dismiss()
                    if (index != null && index != sort && !this@LibraryActivity.isFinishing) select(index)
                }
            }.apply {
                setBackgroundDrawable(android.graphics.Color.TRANSPARENT.toDrawable())
                isOutsideTouchable = true
                animationStyle = 0
            }
            choices = PhoneSelectionBar(this, 4, sort, vertical = true, commitCurrent = true) { index ->
                popup.choose(index)
            }.apply {
                options.forEach { title ->
                    addOption(label(title, PaperText.DETAIL).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        setTextColor(palette.ink)
                        pad(16)
                    })
                }
            }
            surface.addView(choices, FrameLayout.LayoutParams(-1, -2))
            popupRoot.setOnClickListener { popup.dismiss() }
            phoneSortPopup=popup
            popup.setOnDismissListener { if (phoneSortPopup === popup) phoneSortPopup=null }
            popup.showAsDropDown(anchor,dp(20),gap - topRoom,Gravity.END)
            reveal.open()
            return
        }
        AlertDialog.Builder(this).setTitle("书籍排序").setSingleChoiceItems(options,sort){dialog,index->
            select(index);dialog.dismiss()
        }.setNegativeButton("取消",null).show()
    }
    private fun scheduleMetadata(){
        if(!::list.isInitialized)return
        val first=((list.layoutManager as LinearLayoutManager).findFirstVisibleItemPosition()-bookStartPosition).coerceAtLeast(0)
        val batch=shown.drop(first).take(16)
        val key=snapshot.owner+batch.joinToString{it.book.hash}
        if(key==coverKey)return
        coverKey=key;coverJob?.cancel()
        coverJob=lifecycleScope.launch{batch.forEach{app.presentation.ensure(it.book)}}
    }
    private fun open(item:LibraryItem){if(!busy)startActivity(Intent(this,ReaderActivity::class.java).putExtra("bookHash",item.book.hash).putExtra("ownerKey",snapshot.owner))}
    private fun menu(item:LibraryItem){
        if(busy)return
        val owner=snapshot.owner
        lifecycleScope.launch {
            try {
                val connection=app.drive.connection()
                if(owner!=snapshot.owner || owner!=app.repository.owner.value)return@launch
                val connected=connection!=null && connection.ownerKey==owner && connection.status=="connected"
                val book=item.book
                val retry = if (connected) app.drive.pendingBookDeletion(owner, book.hash) else null
                val removeLocal={runTask{app.repository.remove(book,owner)}}
                val actions:List<Pair<String,()->Unit>> = when {
                    !connected -> listOf(BookRemoval.DELETE to {BookRemoval.confirmDelete(this@LibraryActivity,book.title,removeLocal)})
                    retry != null -> listOf(
                        BookRemoval.LOCAL to { BookRemoval.confirmLocal(this@LibraryActivity, book.title, removeLocal) },
                        "重试上次云端删除" to {
                            val confirmRetry = { runTask { app.drive.deleteBook(book.hash, owner, expectedRetry = retry) } }
                            if (retry.keepLocal) BookRemoval.confirmCloudOnly(this@LibraryActivity, book.title, confirmRetry)
                            else BookRemoval.confirmCloud(this@LibraryActivity, book.title, confirmRetry)
                        },
                    )
                    item.cloud==CloudMark.SYNCED -> listOf(
                        BookRemoval.LOCAL to {BookRemoval.confirmLocal(this@LibraryActivity,book.title,removeLocal)},
                        BookRemoval.CLOUD_ONLY to {BookRemoval.confirmCloudOnly(this@LibraryActivity,book.title){runTask{app.drive.deleteBook(book.hash,owner,keepLocal=true)}}},
                        BookRemoval.CLOUD to {BookRemoval.confirmCloud(this@LibraryActivity,book.title){runTask{app.drive.deleteBook(book.hash,owner)}}})
                    item.cloud==CloudMark.PENDING -> listOf(
                        BookRemoval.KEEP_LOCAL to {lifecycleScope.launch{app.drive.setLocalOnly(owner,book.hash,true)};Unit},
                        BookRemoval.DELETE to {BookRemoval.confirmDelete(this@LibraryActivity,book.title,removeLocal)})
                    else -> listOf(
                        BookRemoval.UPLOAD to {lifecycleScope.launch{app.drive.setLocalOnly(owner,book.hash,false);message("将在云盘页点刷新时上传")};Unit},
                        BookRemoval.DELETE to {BookRemoval.confirmDelete(this@LibraryActivity,book.title,removeLocal)})
                }
                AlertDialog.Builder(this@LibraryActivity).setTitle(book.title).alignItemsEnd().setItems(actions.map{it.first}.toTypedArray()){_,index->
                    actions[index].second()
                }.setNegativeButton("关闭",null).show()
            }catch(cancel:CancellationException){throw cancel}catch(e:Exception){message(e.message ?: "无法打开书籍菜单")}
        }
    }
    private fun runTask(block:suspend()->Unit){
        if(busy)return;busy=true;status.visibility=View.VISIBLE;status.text="正在处理…"
        lifecycleScope.launch{try{block()}catch(cancel:CancellationException){throw cancel}catch(e:Exception){message(e.message ?: "操作失败")}finally{busy=false;status.visibility=View.GONE;refresh()}}
    }
}

/** Solid = in the cloud, outline = waiting for the next manual upload. Reuses the bottom-bar cloud. */
private const val CLOUD_ICON=18

/**
 * Single-line bookshelf text view that enforces a uniform line box height regardless of script
 * (preventing Roboto vs NotoSansCJK height differences) and aligns both CJK and Latin glyph runs
 * along the exact vertical centerline (中线对齐) of the view.
 */
private class CenterLineTextView(context: android.content.Context) : androidx.appcompat.widget.AppCompatTextView(context) {
    private val boundsRect=android.graphics.Rect()
    init {
        setTextColor(context.palette.ink);includeFontPadding=false
        maxLines=1;ellipsize=TextUtils.TruncateAt.END
    }
    override fun getBaseline():Int=-1
    override fun onMeasure(widthMeasureSpec:Int,heightMeasureSpec:Int) {
        super.onMeasure(widthMeasureSpec,heightMeasureSpec)
        val contentHeight=kotlin.math.ceil(paint.textSize*1.42f).toInt()
        val fixedHeight=(paddingTop+paddingBottom+contentHeight).coerceAtLeast(suggestedMinimumHeight)
        setMeasuredDimension(measuredWidth,resolveSize(fixedHeight,heightMeasureSpec))
    }
    override fun onDraw(canvas:android.graphics.Canvas) {
        val raw=text?.toString().orEmpty()
        if(raw.isEmpty())return
        val p=paint
        p.color=currentTextColor;p.drawableState=drawableState
        val avail=(width-paddingLeft-paddingRight).toFloat().coerceAtLeast(0f)
        if(avail<=0f)return
        val shown=TextUtils.ellipsize(raw,p,avail,TextUtils.TruncateAt.END).toString()
        if(shown.isEmpty())return
        val centerY=paddingTop+(height-paddingTop-paddingBottom)*0.5f
        p.getTextBounds("中",0,1,boundsRect)
        val cjkMid=(boundsRect.top+boundsRect.bottom)*0.5f
        p.getTextBounds("H",0,1,boundsRect)
        val capMid=(boundsRect.top+boundsRect.bottom)*0.5f
        p.getTextBounds("x",0,1,boundsRect)
        val xMid=(boundsRect.top+boundsRect.bottom)*0.5f
        var x=paddingLeft.toFloat()
        var i=0;val n=shown.length
        while(i<n) {
            val isCjk=shown[i].code>=0x2E80
            var j=i+1
            while(j<n && (shown[j].code>=0x2E80)==isCjk)j++
            val baseline=if(isCjk) {
                centerY-cjkMid
            } else {
                val hasTall=(i until j).any { idx ->
                    val ch=shown[idx]
                    ch in 'A'..'Z' || ch in '0'..'9' || ch=='b' || ch=='d' || ch=='f' || ch=='h' || ch=='k' || ch=='l' || ch=='t'
                }
                val hasLower=(i until j).any { idx -> shown[idx] in 'a'..'z' }
                centerY-when {
                    hasTall -> capMid
                    hasLower -> xMid
                    else -> cjkMid
                }
            }
            canvas.drawText(shown,i,j,x,baseline,p)
            x+=p.measureText(shown,i,j)
            i=j
        }
    }
}

private class HeaderAdapter(val create:()->View):RecyclerView.Adapter<HeaderAdapter.Holder>() {
    class Holder(val root:LinearLayout):RecyclerView.ViewHolder(root)
    override fun getItemCount()=1
    override fun onCreateViewHolder(parent:ViewGroup,type:Int)=Holder(parent.context.column().apply {
        if(BuildConfig.PHONE_EDITION)setBackgroundColor(android.graphics.Color.TRANSPARENT)
        layoutParams=RecyclerView.LayoutParams(-1,-2)
    })
    override fun onBindViewHolder(holder:Holder,position:Int){holder.root.removeAllViews();holder.root.addView(create(),LinearLayout.LayoutParams(-1,-2))}
}
private class EmptyAdapter(val context:android.content.Context):RecyclerView.Adapter<HeaderAdapter.Holder>() {
    var search=false
    var show=true
        set(value){if(field!=value){field=value;if(value)notifyItemInserted(0)else notifyItemRemoved(0)}else if(value)notifyItemChanged(0)}
    override fun getItemCount()=if(show)1 else 0
    override fun onCreateViewHolder(parent:ViewGroup,type:Int)=HeaderAdapter.Holder(context.column().apply {
        layoutParams=RecyclerView.LayoutParams(-1,-2);minimumHeight=context.dp(280);gravity=Gravity.CENTER
        if(BuildConfig.PHONE_EDITION) {
            background=context.paperBackground(context.palette.card,radius=PhoneTuning.cardRadius(24))
            (layoutParams as RecyclerView.LayoutParams).setMargins(context.dp(5),context.dp(10),context.dp(5),0)
        }
    })
    override fun onBindViewHolder(holder:HeaderAdapter.Holder,position:Int){
        holder.root.removeAllViews()
        holder.root.addView(context.emptyState(if(search)"没有找到书籍" else "从一本书开始",if(search)"换一个书名或作者试试。" else "点击右上角 ＋ 导入 EPUB 或 PDF").apply {
            if(BuildConfig.PHONE_EDITION)setBackgroundColor(android.graphics.Color.TRANSPARENT)
        },LinearLayout.LayoutParams(-1,-2))
    }
}
private class CoverFrame(context:android.content.Context):FrameLayout(context) {
    override fun onMeasure(widthMeasureSpec:Int,heightMeasureSpec:Int){
        val width=View.MeasureSpec.getSize(widthMeasureSpec)
        super.onMeasure(widthMeasureSpec,View.MeasureSpec.makeMeasureSpec(kotlin.math.round(width * if (BuildConfig.PHONE_EDITION) 1.414f else 1.45f).toInt(),View.MeasureSpec.EXACTLY))
    }
}
private class BooksAdapter(val app:ReaderApplication,val scope:CoroutineScope,var grid:Boolean,var compactRows:Boolean,val open:(LibraryItem)->Unit,val menu:(LibraryItem)->Unit):androidx.recyclerview.widget.ListAdapter<LibraryItem,BooksAdapter.Holder>(object:DiffUtil.ItemCallback<LibraryItem>() {
    override fun areItemsTheSame(a:LibraryItem,b:LibraryItem)=a.book.hash==b.book.hash
    override fun areContentsTheSame(a:LibraryItem,b:LibraryItem)=a==b
}) {
    class Holder(val root:LinearLayout,val cover:CoverView,val title:TextView,val author:TextView?,val progress:TextView?,val more:ImageButton?,val cloud:ImageView):RecyclerView.ViewHolder(root)
    private val rowType get() = if (grid) 0 else if (compactRows) 2 else 1
    override fun getItemViewType(position:Int) = rowType

    fun updateLayout(useGrid: Boolean, compact: Boolean) {
        val previous = rowType
        grid = useGrid
        compactRows = compact
        // Span-only changes need remeasurement, not a reload of covers and titles.
        if (previous != rowType && itemCount > 0) notifyItemRangeChanged(0, itemCount)
    }
    override fun onCreateViewHolder(parent:ViewGroup,type:Int):Holder {
        val c=parent.context
        val root=c.column().apply{
            layoutParams=RecyclerView.LayoutParams(-1,-2).apply {
                if(BuildConfig.PHONE_EDITION)setMargins(c.dp(5),c.dp(4),c.dp(5),c.dp(5))
            }
            if(BuildConfig.PHONE_EDITION) pad(0,4)
            else if(type==2) setPadding(c.dp(8),c.dp(10),c.dp(8),0)
            else pad(12,12)
            background=when {
                BuildConfig.PHONE_EDITION -> c.phoneRipple(radius=PhoneTuning.cardRadius(12))
                else -> c.touchBackground()
            }
            isFocusable=true
        }
        val cover=CoverView(c).apply {
            val radius = PhoneTuning.coverRadius
            if (radius > 0) {
                background = c.paperBackground(c.palette.page, radius = radius)
                clipToOutline = true
            }
        }
        val titleSize = if (BuildConfig.PHONE_EDITION) (if (type == 0) 15f else 17f)
            else if (type == 0) PaperText.BODY else PaperText.ITEM_TITLE
        val detailSize = if (BuildConfig.PHONE_EDITION) 14f else PaperText.DETAIL
        val title = CenterLineTextView(c).apply { textSize = titleSize }.strong()
        val author = if (type == 0) null else CenterLineTextView(c).apply {
            textSize = detailSize
            setTextColor(context.palette.secondary)
            setPadding(0, c.dp(if (type == 2) 2 else 6), 0, 0)
        }
        val progress=if(type==0)null else c.label("",detailSize).apply{maxLines=2;ellipsize=TextUtils.TruncateAt.END;setTextColor(context.palette.secondary)}
        val more=if(type==0)null else c.iconButton(Glyph.MORE,"书籍操作"){}
        val cloudSize=c.dp(CLOUD_ICON)
        val cloud=ImageView(c).apply{scaleType=ImageView.ScaleType.FIT_CENTER;visibility=View.GONE}
        if(type==0){
            root.addView(CoverFrame(c).apply{addView(cover,FrameLayout.LayoutParams(-1,-1))},LinearLayout.LayoutParams(-1,-2))
            root.addView(c.gap(10))
            root.addView(c.row().apply{
                isBaselineAligned=false;gravity=Gravity.CENTER_VERTICAL
                addView(title,LinearLayout.LayoutParams(0,-2,1f).apply{gravity=Gravity.CENTER_VERTICAL})
                addView(cloud,LinearLayout.LayoutParams(cloudSize,cloudSize).apply{leftMargin=c.dp(6);gravity=Gravity.CENTER_VERTICAL})
            },LinearLayout.LayoutParams(-1,-2))
        } else if (type == 2) {
            root.addView(c.row().apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(cover, LinearLayout.LayoutParams(c.dp(52), c.dp(74)).apply { marginEnd = c.dp(12) })
                addView(c.column().apply {
                    addView(title, LinearLayout.LayoutParams(-1, -2))
                    addView(checkNotNull(author), LinearLayout.LayoutParams(-1, -2))
                    addView(c.row().apply {
                        gravity = Gravity.CENTER_VERTICAL
                        addView(checkNotNull(progress), LinearLayout.LayoutParams(-2, -2).apply { weight = 1f })
                        addView(cloud, LinearLayout.LayoutParams(cloudSize, cloudSize).apply { marginStart = c.dp(4) })
                    }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = c.dp(3) })
                }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(checkNotNull(more))
            }, LinearLayout.LayoutParams(-1, -2))
            if (!BuildConfig.PHONE_EDITION) {
                root.addView(c.gap(10))
                root.addView(c.rule(0))
            }
        } else {
            val content=c.row().apply{gravity=Gravity.TOP}
            val halfWidth = (parent.width.takeIf { it > 0 } ?: c.resources.displayMetrics.widthPixels) / 2
            val gutter = c.dp(14)
            val textRoom = halfWidth - (parent.paddingLeft + parent.paddingRight) / 2 - root.paddingLeft - root.paddingRight - gutter
            val actionsWidth = cloudSize + checkNotNull(more).minimumWidth
            val width = minOf(c.dp(88), (halfWidth * .36f).toInt(), (textRoom - actionsWidth).coerceAtLeast(c.dp(24)))
            val coverHeight=kotlin.math.round(width * 1.45f).toInt()
            content.addView(cover,LinearLayout.LayoutParams(width,coverHeight).apply{rightMargin=gutter})
            content.addView(c.column().apply{
                minimumHeight = coverHeight
                addView(title,LinearLayout.LayoutParams(-1,-2));addView(checkNotNull(author),LinearLayout.LayoutParams(-1,-2));addView(c.gap(10));addView(checkNotNull(progress),LinearLayout.LayoutParams(-1,-2))
                // Keep the mark below the progress even when large text pushes the actions past the cover.
                addView(c.row().apply {
                    gravity = Gravity.BOTTOM
                    addView(cloud, LinearLayout.LayoutParams(cloudSize, cloudSize))
                    addView(Space(c), LinearLayout.LayoutParams(0, 1, 1f))
                    addView(more)
                }, LinearLayout.LayoutParams(-1, -2, 1f))
            },LinearLayout.LayoutParams(0,-2,1f))
            root.addView(content,LinearLayout.LayoutParams(-1,-2))
            root.addView(c.rule(Paper.CONTENT_INSET-12),LinearLayout.LayoutParams(-1,c.dp(1)).apply{topMargin=c.dp(12)})
        }
        return Holder(root,cover,title,author,progress,more,cloud)
    }
    override fun onBindViewHolder(holder:Holder,position:Int){
        val item=getItem(position)
        holder.cover.bind(item,app,scope);holder.title.text=item.book.title
        holder.author?.apply { text=item.metadata?.author.orEmpty();visibility=if(text.isBlank())View.GONE else View.VISIBLE }
        holder.progress?.text = holder.root.context.getString(
            R.string.library_book_progress, item.book.format.uppercase(), item.progressLabel
        )
        holder.cloud.apply {
            visibility=if(item.cloud==CloudMark.NONE)View.GONE else View.VISIBLE
            if(item.cloud!=CloudMark.NONE)setImageDrawable(NavigationIcon(Glyph.CLOUD,item.cloud==CloudMark.SYNCED).apply { setTint(holder.root.context.palette.ink) })
            contentDescription=when(item.cloud){CloudMark.SYNCED->"已同步至云端";CloudMark.PENDING->"等待上传至云端";else->null}
        }
        holder.root.contentDescription="阅读 ${item.book.title}";holder.root.setOnClickListener{open(item)}
        holder.more?.apply { contentDescription="${item.book.title}，更多操作";setOnClickListener{menu(item)} }
        holder.root.setOnLongClickListener{menu(item);true}
    }
    override fun onViewRecycled(holder:Holder){holder.cover.release();super.onViewRecycled(holder)}
}
