package top.steeefanie.leafreader.ui

import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp
import java.util.concurrent.ConcurrentHashMap

/** Reader-owned paths in 24-point view boxes. No external font, glyph catalog or bitmap required. */
object ReaderIcons {
    private val shapes = mapOf(
        "book" to "M12,18.5 C9.5,16.5 6.5,16.5 3,17 L3,5 C6.5,4.5 9.5,5 12,7 C14.5,5 17.5,4.5 21,5 L21,17 C17.5,16.5 14.5,16.5 12,18.5 Z M12,7 L12,18.5",
        "cloud" to "M6,18 C0,18 1,10 6,10 C6,2 18,2 18,10 C24,10 24,18 18,18 Z",
        "settings" to "M4,6 L20,6 M4,12 L20,12 M4,18 L20,18 M8,3 L8,9 M16,9 L16,15 M10,15 L10,21",
        "plus" to "M12,4 L12,20 M4,12 L20,12",
        "minus" to "M4,12 L20,12",
        "up" to "M5,15 L12,8 L19,15",
        "down" to "M5,9 L12,16 L19,9",
        "grid" to "M5,5 L10,5 L10,10 L5,10 Z M14,5 L19,5 L19,10 L14,10 Z M5,14 L10,14 L10,19 L5,19 Z M14,14 L19,14 L19,19 L14,19 Z",
        "list" to "M5,5 L10,5 L10,10 L5,10 Z M14,6 L19,6 M14,9 L19,9 M5,14 L10,14 L10,19 L5,19 Z M14,15 L19,15 M14,18 L19,18",
        "search" to "M16.5,10 A6.5,6.5 0,1 1,3.5 10 A6.5,6.5 0,1 1,16.5 10 M15,15 L21,21",
        "next" to "M9,6 L15,12 L9,18",
        "sync" to "M20,9 C17,1 5,3 4,10 M4,5 L4,10 L9,10 M4,15 C7,23 19,21 20,14 M15,14 L20,14 L20,19",
        "folder" to "M3,6 L10,6 L12,8 L21,8 L21,20 L3,20 Z M3,11 L21,11",
        "download" to "M12,3 L12,16 M7,11 L12,16 L17,11 M4,18 L4,21 L20,21 L20,18",
        "check" to "M4,12 L9,17 L20,6",
        "bookmark" to "M6,3 L18,3 L18,21 L12,17 L6,21 Z",
        "type" to "M2.5,19 L7.5,5 L12.5,19 M4.2,14.5 L10.8,14.5 M15.5,11.2 C15.8,9.6 17,9 18.5,9 C20.2,9 21.2,9.8 21.2,11.8 L21.2,19 M21.2,13.8 C19.2,13.8 15,14.2 15,16.7 C15,18.2 16.2,19 17.8,19 C19.3,19 20.5,18.3 21.2,17.3",
        "fit_width" to "M3,5 V19 M21,5 V19 M6,12 H18 M9,9 L6,12 L9,15 M15,9 L18,12 L15,15",
        "fit_page" to "M6,3 H18 V21 H6 Z M9,8 H15 M9,12 H15 M9,16 H13",
        "close" to "M6,6 L18,18 M18,6 L6,18",
        "toc" to "M3 5h1 M3 12h1 M3 19h1 M8 5h13 M8 12h13 M8 19h13",
        "back" to "M15.6 3.8L7.4 12l8.2 8.2",
        "gear" to "M12 8.4a3.6 3.6 0 1 1 0 7.2a3.6 3.6 0 1 1 0 -7.2 M10 2h4l.7 2.7 2 .9 2.5 -1.1 2 3.5 -2 2v3.5l2 2 -2 3.6 -2.6 -1 -2 .9 -.6 3h-4l-.7 -3 -2 -.9 -2.5 1 -2 -3.6 2 -2V10l-2 -2 2 -3.5 2.5 1.1 2 -.9z",
        "trash" to "M3.5 6H20.5 M9 6V3h6v3 M5.5 6l1 15h11l1-15 M10 10v7 M14 10v7",
        "info" to "M12 2.5a9.5 9.5 0 1 1 0 19a9.5 9.5 0 1 1 0 -19 M12 7v.6 M10.6 11H12v6 M10.3 17h3.4",
        "lock" to "M7.5 10V7a4.5 4.5 0 0 1 9 0v3 M5 10H19V21H5Z M12 14v3",
        "enter" to "M20 5v7H4 M10 6l-6 6 6 6",
        "clock" to "M12 2.5a9.5 9.5 0 1 0 0 19a9.5 9.5 0 1 0 0 -19 M12 6v6l4 2",
        "circle" to "M12 2.8a9.2 9.2 0 1 0 0 18.4a9.2 9.2 0 1 0 0 -18.4",
        "person" to "M12 3a4 4 0 1 1 0 8a4 4 0 1 1 0 -8 M4 21v-1a8 6 0 0 1 16 0v1Z",
        "display" to "M3 4h18v13H3z M12 17v3 M8 20h8",
        "touch" to "M9 14V4a1.7 1.7 0 0 1 3.4 0v7l2-1 2 1 1 1 2 1v4l-2 4h-8l-5-7a1.6 1.6 0 0 1 2.2-2Z",
        "page" to "M6 3h8l4 4v14H6Z M14 3v5h4 M9 12h6 M9 16h5",
        "moon" to "M20.9 14a9.2 9.2 0 1 1-11-11 9 9 0 0 0 11 11Z",
        "sun" to "M12 7.3a4.7 4.7 0 1 0 0 9.4a4.7 4.7 0 1 0 0-9.4 M12 2v2 M12 20v2 M2 12h2 M20 12h2 M5 5l1.5 1.5 M17.5 17.5l1.5 1.5 M5 19l1.5-1.5 M17.5 6.5L19 5",
        "upload" to "M12 16V3 M7 8l5-5 5 5 M4 16v5h16v-5",
        "progress" to "M12 2v4 M12 18v4 M2 12h4 M18 12h4 M5 5l3 3 M16 16l3 3 M5 19l3-3 M16 8l3-3",
        "more" to "M4.4 12h.4 M11.8 12h.4 M19.2 12h.4",
        "sort" to "M4,6 L20,6 M4,12 L15,12 M4,18 L10,18",
        "chevrons" to "M7 9l5-5 5 5 M7 15l5 5 5-5",
        "copy" to "M8 8h12v13H8z M5 16H3V3h12v2",
        "dots" to "M4 5h16v14H4z M7 9h10 M7 13h7"
    )
    private val vectors = ConcurrentHashMap<String, ImageVector>()
    fun resolve(name: String): ImageVector = vectors.getOrPut(name) {
        val k = name.removeSuffix(".fill")
        val id = when {
            k in shapes -> k
            k.startsWith("checkmark") -> "check"
            k.startsWith("xmark") -> "close"
            k.startsWith("chevron.up.chevron.down") -> "chevrons"
            k.startsWith("chevron.backward") || k.startsWith("chevron.left") || k.startsWith("arrow.backward") -> "back"
            k.startsWith("chevron.right") || k.startsWith("chevron.forward") -> "next"
            k.startsWith("chevron.up") -> "up"
            k.startsWith("chevron.down") -> "down"
            k.startsWith("plus") -> "plus"
            k.startsWith("minus") -> "minus"
            k.startsWith("trash") -> "trash"
            k.startsWith("ellipsis") -> "more"
            k.startsWith("arrow.down") -> "download"
            k.startsWith("arrow.clockwise") -> "sync"
            k.startsWith("arrow.uturn") -> "enter"
            k.startsWith("info") -> "info"
            k.startsWith("doc.on") -> "copy"
            k.startsWith("magnifyingglass") -> "search"
            k.startsWith("gear") -> "gear"
            k.startsWith("icloud") -> "cloud"
            k.startsWith("book") || k.startsWith("house") -> "book"
            k.startsWith("person") -> "person"
            k.startsWith("progress") -> "progress"
            else -> "dots"
        }
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
            addPath(PathParser().parsePathString(shapes.getValue(id)).toNodes(),
                fill = if (name.endsWith(".fill") && id in setOf("bookmark","book","cloud","person")) SolidColor(Color.Black) else null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = when (id) {
                    "more" -> 3.5f
                    "back" -> 2.35f
                    "sort" -> 1.65f
                    else -> 1.79f
                },
                strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round)
        }.build()
    }
}
