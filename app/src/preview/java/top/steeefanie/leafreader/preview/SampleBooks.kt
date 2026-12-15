package top.steeefanie.leafreader.preview

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.net.Uri
import android.util.Log
import java.io.File
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.sin
import kotlinx.coroutines.CancellationException
import top.steeefanie.leafreader.ReaderApplication

private data class Sample(val title: String, val subtitle: String, val paper: Int, val ink: Int, val accent: Int)

private val samples = listOf(
    Sample("风过群山", "WIND IN THE HILLS", 0xE4EBDD, 0x175340, 0xF08352),
    Sample("海岸线", "THE COAST", 0x143F63, 0xDAEFF9, 0xF8CB8A),
    Sample("日光档案", "SUNLIGHT", 0xF4AC52, 0x542D23, 0xFBF1D4),
    Sample("建筑散步", "URBAN WALKS", 0xDDD7CA, 0x262A31, 0xE55234),
    Sample("深夜电台", "AFTER HOURS", 0x292C4F, 0xF0DCC3, 0xAA9DFF),
    Sample("花的时间", "IN BLOOM", 0xF6CCCF, 0x723449, 0xEA555A),
    Sample("云的地图", "CLOUD ATLAS", 0xB3D4E6, 0x223F61, 0xFAF4E7),
    Sample("森林来信", "LETTERS FROM THE WOODS", 0x264735, 0xE6E9BC, 0xB9CF6B),
    Sample("旷野", "OPEN LAND", 0xDC6641, 0xFFF0CF, 0x693438),
    Sample("小城四季", "FOUR SEASONS", 0xEFDFBD, 0x394D59, 0x769FAA),
    Sample("湖畔手记", "BY THE LAKE", 0xA0CAC0, 0x164A4C, 0xFDF1DC),
    Sample("月亮以北", "NORTH OF THE MOON", 0x332F42, 0xFAE7BA, 0xE49266),
)

internal suspend fun ReaderApplication.seedPreviewLibrary() {
    val prefs = getSharedPreferences("studio", 0)
    if (prefs.getBoolean("seeded", false)) return
    val file = File(cacheDir, "reader-preview.epub")
    try {
        for (index in samples.indices.reversed()) {
            writeBook(file, samples[index], index)
            repository.importBook(Uri.fromFile(file), engine::validate, "local")
        }
        prefs.edit().putBoolean("seeded", true).apply()
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (error: Exception) {
        Log.e("ReaderPreview", "无法生成预览书库", error)
    } finally {
        file.delete()
    }
}

private fun writeBook(file: File, book: Sample, index: Int) {
    ZipOutputStream(file.outputStream().buffered()).use { zip ->
        fun entry(name: String) = ZipEntry(name).apply { time = 946684800000L }
        fun text(name: String, value: String) {
            val data = value.toByteArray()
            zip.putNextEntry(entry(name).apply {
                if (name == "mimetype") {
                    method = ZipEntry.STORED
                    size = data.size.toLong()
                    crc = CRC32().apply { update(data) }.value
                }
            })
            zip.write(data)
            zip.closeEntry()
        }
        text("mimetype", "application/epub+zip")
        text("META-INF/container.xml", """
            <container xmlns="urn:oasis:names:tc:opendocument:xmlns:container" version="1.0">
              <rootfiles><rootfile full-path="book.opf" media-type="application/oebps-package+xml"/></rootfiles>
            </container>""".trimIndent())
        text("book.opf", """
            <package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="id">
              <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                <dc:identifier id="id">urn:reader:sample:$index</dc:identifier>
                <dc:title>${book.title}</dc:title><dc:language>zh-CN</dc:language>
                <dc:creator>图书 · 预览文集</dc:creator><meta property="dcterms:modified">2026-01-01T00:00:00Z</meta>
              </metadata>
              <manifest>
                <item id="cover" href="cover.png" media-type="image/png" properties="cover-image"/>
                <item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>
                <item id="body" href="body.xhtml" media-type="application/xhtml+xml"/>
              </manifest><spine><itemref idref="body"/></spine>
            </package>""".trimIndent())
        val html = """<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops"><head><title>${book.title}</title></head><body>"""
        text("nav.xhtml", """$html<nav epub:type="toc"><ol><li><a href="body.xhtml">${book.title}</a></li></ol></nav></body></html>""")
        val paragraphs = """
            <p>早上六点，我推开窗，看见远处的山脊正慢慢浮现在一层薄雾里。两只鸟先后飞过屋顶，瓦片上的雨水还在往下滴。</p>
            <p>下楼时，面包店刚开门。店主把一把蓝色的椅子搬到树下，坐下来读昨天的报纸。我买了两个面包，沿着石阶一直走到河边。</p>
            <p>桥上很安静。一辆旧自行车靠在栏杆上，前面的竹篮里装着一束黄花。河水从两座桥墩之间穿过去，把天光揉成细碎的银片。</p>
            <p>我在这里住了七天，第一次发现河对岸有条窄路。小路绕过那排高高的白杨，向山谷深处拐了个弯。地图上没有标出它的名字。</p>
            <p>那天我没带相机，只在随身的本子上画了一张草图。许多年后，翻到纸页卷起的这一角，我依然记得风吹过树梢的声音。</p>
        """.trimIndent()
        text("body.xhtml", "$html<h1>${book.title}</h1>${paragraphs.repeat(4)}</body></html>")
        zip.putNextEntry(entry("cover.png"))
        val cover = cover(book, index)
        try { check(cover.compress(Bitmap.CompressFormat.PNG, 100, zip)) } finally { cover.recycle() }
        zip.closeEntry()
    }
}

private fun cover(book: Sample, index: Int): Bitmap {
    val bitmap = Bitmap.createBitmap(320, 480, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    fun color(rgb: Int) { paint.color = rgb or 0xff000000.toInt() }
    canvas.drawColor(book.paper or 0xff000000.toInt())
    color(book.ink)
    paint.textSize = 14f
    canvas.drawText(book.subtitle, 28f, 44f, paint)
    paint.typeface = Typeface.create("serif", Typeface.BOLD)
    paint.textSize = 51f
    canvas.drawText(book.title, 24f, 116f, paint)
    color(book.accent)
    canvas.drawCircle(if (index % 2 == 0) 231f else 94f, 245f, 64f, paint)
    color(book.ink)
    when (index % 4) {
        0, 1 -> repeat(20) { line ->
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = if (index % 4 == 0) 6f else 2.5f
            val path = Path()
            for (x in 0..320 step 4) {
                val y = 275f + 11f * line + (sin(x / 62.0 + line * .08 + index) * 39 + sin(x / 29.0) * 9).toFloat()
                if (x == 0) path.moveTo(0f, y) else path.lineTo(x.toFloat(), y)
            }
            canvas.drawPath(path, paint)
        }
        2 -> {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 4f
            repeat(16) { canvas.drawCircle(126f, 362f, 26f + 10f * it, paint) }
        }
        else -> repeat(8) {
            val left = -10f + it * 44f
            canvas.drawRect(left, 402f - it * 30f, left + 32f, 480f, paint)
        }
    }
    return bitmap
}
