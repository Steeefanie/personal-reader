@file:OptIn(org.readium.r2.shared.ExperimentalReadiumApi::class, org.readium.r2.shared.InternalReadiumApi::class)

package top.steeefanie.leafreader.reader

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PointF
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import com.github.barteksc.pdfviewer.PDFView
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.readium.adapter.pdfium.navigator.*
import org.readium.r2.navigator.pdf.*
import org.readium.r2.navigator.input.TapEvent
import org.readium.r2.navigator.preferences.Fit
import org.readium.r2.navigator.util.SingleFragmentFactory
import org.readium.r2.navigator.util.createFragmentFactory
import java.io.File

/**
 * Use Readium's PDFium settings and document parser, with a strictly zero-based navigator.
 * In Readium 3.1.2, the stock document fragment reports a one-based page to a zero-based
 * navigator. Keeping this boundary explicit prevents both skipped pages and restore drift.
 */
class EinkPdfEngineProvider(
    private val file: File,
    private val loaded: (PDFView) -> Unit,
    private val failed: (Throwable) -> Unit,
    private val edgeTurn: (Boolean) -> Boolean,
) : PdfEngineProvider<PdfiumSettings, PdfiumPreferences, PdfiumPreferencesEditor> by PdfiumEngineProvider() {
    override fun createDocumentFragmentFactory(input: PdfDocumentFragmentInput<PdfiumSettings>): SingleFragmentFactory<*> =
        createFragmentFactory { EinkPdfDocumentFragment(file, input, loaded, failed, edgeTurn) }
}

class EinkPdfDocumentFragment(
    private val file: File,
    private val input: PdfDocumentFragmentInput<PdfiumSettings>,
    private val loaded: (PDFView) -> Unit,
    private val failed: (Throwable) -> Unit,
    private val edgeTurn: (Boolean) -> Boolean,
) : PdfDocumentFragment<PdfiumSettings>() {
    private var pdf: PDFView? = null
    private val current = MutableStateFlow(input.pageIndex)
    override val pageIndex: StateFlow<Int> = current.asStateFlow()
    private var settings = input.settings

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View =
        EdgeTurnPdfView(inflater.context, edgeTurn).also { pdf = it }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        load(current.value)
    }
    private fun load(index: Int) {
        val view = pdf ?: return
        view.recycle()
        view.fromFile(file).defaultPage(index.coerceAtLeast(0))
            .enableSwipe(false).swipeHorizontal(true).pageSnap(false).pageFling(false)
            .autoSpacing(false).spacing(0).fitEachPage(true).enableDoubletap(true)
            .onLoad {
                if (settings.fit == Fit.WIDTH) view.fitToWidth(index)
                loaded(view)
            }
            .onPageChange { page, _ -> current.value = page }
            .onTap { event -> input.inputListener?.onTap(TapEvent(PointF(event.x, event.y))) ?: false }
            .onError(failed)
            .load()
    }
    override fun goToPageIndex(index: Int, animated: Boolean): Boolean {
        val view = pdf ?: return false
        if (index !in 0 until view.pageCount) return false
        view.jumpTo(index, false)
        return true
    }
    override fun applySettings(settings: PdfiumSettings) {
        if (this.settings == settings) return
        this.settings = settings
        load(current.value)
    }
    override fun onDestroyView() {
        pdf?.recycle(); pdf = null
        super.onDestroyView()
    }
}

/** Claim only completed edge taps. The original detector sees all pinch and drag events. */
@SuppressLint("ViewConstructor") // Created by the fragment with its navigation callback, never inflated.
private class EdgeTurnPdfView(context: Context, private val turn: (Boolean) -> Boolean) : PDFView(context, null) {
    private val slop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private var downX = 0f
    private var downY = 0f
    private var edge: Boolean? = null

    override fun zoomCenteredTo(zoom: Float, pivot: PointF) {
        val returningToFit = isZooming && zoom == minZoom
        super.zoomCenteredTo(zoom, pivot)
        // Zooming out after a horizontal pan can leave two partial pages in the viewport.
        if (returningToFit && currentPage in 0 until pageCount) jumpTo(currentPage, false)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                edge = if (zoom <= 1.01f) pdfTurnEdge(downX, width) else null
            }
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> edge = null
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                val dx = event.x - downX
                val dy = event.y - downY
                if (dx * dx + dy * dy > slop * slop) edge = null
                if (event.actionMasked == MotionEvent.ACTION_UP) {
                    val forward = edge
                    edge = null
                    if (forward != null && forward == pdfTurnEdge(event.x, width) &&
                        event.eventTime - event.downTime < ViewConfiguration.getLongPressTimeout() &&
                        zoom <= 1.01f && currentPage in 0 until pageCount &&
                        getLinks(currentPage).isEmpty() && turn(forward)) {
                        // Disarm the delayed single-tap callback, otherwise one tap can turn twice.
                        val cancel = MotionEvent.obtain(event)
                        try {
                            cancel.action = MotionEvent.ACTION_CANCEL
                            super.dispatchTouchEvent(cancel)
                        } finally {
                            cancel.recycle()
                        }
                        return true
                    }
                }
            }
        }
        return super.dispatchTouchEvent(event)
    }
}

internal fun pdfTurnEdge(x: Float, width: Int): Boolean? = when {
    width <= 0 || x < 0f || x >= width -> null
    x < width * .28f -> false
    x > width * .72f -> true
    else -> null
}
