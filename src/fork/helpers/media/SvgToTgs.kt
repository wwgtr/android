package desu.inugram.helpers.media

import android.graphics.Bitmap
import android.util.Xml
import desu.inugram.InuConfig
import org.telegram.messenger.ImageLoader
import org.telegram.messenger.SvgHelper
import org.telegram.tgnet.TLRPC
import org.json.JSONArray
import org.json.JSONObject
import org.telegram.messenger.FileLoader
import org.telegram.messenger.FileLog
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.StringReader
import java.util.Locale
import java.util.zip.GZIPOutputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

// entiny: an svg picture becomes a real telegram animated sticker file: 512x512 lottie at 60 fps, gzipped under 64 kb, ready for the stickers bot
object SvgToTgs {
    private const val CANVAS = 512.0
    private const val PADDING = 8.0
    private const val FRAMES = 60
    private const val MAX_BYTES = 64 * 1024

    class Node(val name: String, val attrs: Map<String, String>, val children: MutableList<Node> = ArrayList(), var text: String = "")

    private class Style(
        val fill: DoubleArray?, val fillOpacity: Double, val stroke: DoubleArray?, val strokeOpacity: Double,
        val strokeWidth: Double, val opacity: Double, val evenOdd: Boolean, val visible: Boolean,
    )

    private class Shape(val subpaths: List<Sub>, val style: Style, val scale: Double)

    private class Sub(val sx: Double, val sy: Double, val segs: MutableList<DoubleArray>, var closed: Boolean)

    // ---- entry points

    private const val STICKERS_BOT = 429000L

    // entiny: an svg sent to the stickers bot is turned into a .tgs on its way out, and in every other chat too when the "all chats" switch is on; an svg that cannot become a valid sticker still goes as the original file
    @JvmStatic
    fun onSend(path: String?, mime: String?, dialogId: Long): String? {
        if (path != null && TgsFixer.isTgs(path, mime)) {
            // entiny: a .tgs that telegram would mark as a bad sticker is repaired on its way out; if it cannot be repaired it goes as it is
            return try {
                TgsFixer.fix(File(path)).takeIf { it.changed }?.file?.absolutePath
            } catch (e: Throwable) {
                FileLog.e(e)
                null
            }
        }
        if (path == null || !InuConfig.SVG_TO_TGS.value) return null
        if (dialogId != STICKERS_BOT && !InuConfig.SVG_TO_TGS_EVERYWHERE.value) return null
        val isSvg = path.lowercase(Locale.US).endsWith(".svg") || mime?.contains("svg") == true
        if (!isSvg) return null
        return try {
            val text = File(path).readText()
            if (!text.contains("<svg", ignoreCase = true)) return null
            convert(text)?.absolutePath
        } catch (e: Throwable) {
            FileLog.e(e)
            null
        }
    }

    fun isSvgMessage(message: org.telegram.messenger.MessageObject?): Boolean {
        val doc = message?.document ?: return false
        val name = org.telegram.messenger.FileLoader.getDocumentFileName(doc)?.lowercase(Locale.US) ?: ""
        return name.endsWith(".svg") || doc.mime_type?.contains("svg") == true
    }

    fun sendFromMessage(fragment: org.telegram.ui.ChatActivity, message: org.telegram.messenger.MessageObject) {
        MediaFetch.ensure(fragment, message) { source ->
            Thread {
                val file = runCatching { convert(File(source).readText()) }.onFailure { FileLog.e(it) }.getOrNull()
                org.telegram.messenger.AndroidUtilities.runOnUIThread {
                    if (file == null) {
                        org.telegram.ui.Components.BulletinFactory.of(fragment).createErrorBulletin(org.telegram.messenger.LocaleController.getString(org.telegram.messenger.R.string.InuSvgToTgsFailed)).show()
                        return@runOnUIThread
                    }
                    org.telegram.messenger.SendMessagesHelper.prepareSendingDocument(
                        fragment.accountInstance, file.absolutePath, file.absolutePath, null, null, "application/x-tgsticker", fragment.dialogId,
                        null, fragment.threadMessage, null, null, null, true, 0, null, fragment.messageChatSendParams, false,
                    )
                }
            }.start()
        }
    }

    fun convert(svg: String): File? {
        val bytes = build(svg) ?: return null
        val dir = File(FileLoader.getDirectory(FileLoader.MEDIA_DIR_CACHE), "inu_tgs_" + System.nanoTime()).apply { mkdirs() }
        val out = File(dir, "sticker.tgs")
        out.writeBytes(bytes)
        runCatching { File(dir, "source.svg").writeText(svg) }
        return out
    }

    // entiny: telegram draws a document as an animated sticker only when it is a tgs with a thumbnail; a converted svg gets the sticker tag, its 512 size and a thumbnail rendered from the source svg, so every chat shows it as a sticker and not a file. a tgs the user sends himself is left alone, and secret chats keep stock handling
    @JvmStatic
    fun stickerize(document: TLRPC.TL_document?, path: String?, isEncrypted: Boolean): Boolean {
        if (document == null || isEncrypted || path == null || document.mime_type != "application/x-tgsticker") return false
        val dir = File(path).parentFile ?: return false
        if (!dir.name.startsWith("inu_tgs_")) return false
        return try {
            if (document.attributes.none { it is TLRPC.TL_documentAttributeSticker }) {
                document.attributes.add(TLRPC.TL_documentAttributeSticker().apply {
                    alt = ""
                    stickerset = TLRPC.TL_inputStickerSetEmpty()
                })
            }
            if (document.attributes.none { it is TLRPC.TL_documentAttributeImageSize }) {
                document.attributes.add(TLRPC.TL_documentAttributeImageSize().apply {
                    w = CANVAS.toInt()
                    h = CANVAS.toInt()
                })
            }
            if (document.thumbs.isEmpty()) {
                val source = File(dir, "source.svg")
                val rendered = if (source.exists()) {
                    runCatching { source.inputStream().use { SvgHelper.getBitmap(it, 320, 320, false) } }.getOrNull()
                } else null
                val bitmap = rendered ?: Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888)
                val thumb = ImageLoader.scaleAndSaveImage(null, bitmap, Bitmap.CompressFormat.PNG, false, 320f, 320f, 100, false, 0, 0, false)
                bitmap.recycle()
                if (thumb != null) {
                    document.thumbs.add(thumb)
                    document.flags = document.flags or 1
                }
            }
            document.thumbs.isNotEmpty()
        } catch (e: Throwable) {
            FileLog.e(e)
            false
        }
    }

    fun build(svg: String): ByteArray? {
        val root = parse(svg) ?: return null
        val shapes = ArrayList<Shape>()
        val ids = HashMap<String, Node>()
        index(root, ids)
        val css = HashMap<String, Map<String, String>>()
        collectCss(root, css)
        val viewBox = root.attrs["viewBox"]?.let { nums(it) }?.takeIf { it.size == 4 }
        val base = if (viewBox != null) translate(-viewBox[0], -viewBox[1]) else identity()
        walk(root, base, inherited(), ids, css, shapes, false, 0)
        if (shapes.isEmpty()) return null
        for (decimals in intArrayOf(2, 1, 0)) {
            val gz = gzip(lottie(shapes, decimals).toByteArray())
            if (gz.size <= MAX_BYTES) return gz
        }
        return null
    }

    // ---- xml

    private fun parse(svg: String): Node? {
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(StringReader(svg.replace(Regex("<!DOCTYPE[^>]*>"), "")))
        val stack = ArrayList<Node>()
        var root: Node? = null
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    val attrs = HashMap<String, String>()
                    for (i in 0 until parser.attributeCount) {
                        val raw = parser.getAttributeName(i)
                        attrs[if (raw.endsWith("href")) "href" else raw.substringAfter(':')] = parser.getAttributeValue(i)
                    }
                    val node = Node(parser.name.substringAfter(':'), attrs)
                    if (stack.isEmpty()) root = node else stack.last().children.add(node)
                    stack.add(node)
                }
                XmlPullParser.TEXT -> stack.lastOrNull()?.let { it.text += parser.text }
                XmlPullParser.END_TAG -> if (stack.isNotEmpty()) stack.removeAt(stack.size - 1)
            }
            event = parser.next()
        }
        return root?.takeIf { it.name == "svg" }
    }

    private fun index(node: Node, ids: MutableMap<String, Node>) {
        node.attrs["id"]?.let { ids[it] = node }
        node.children.forEach { index(it, ids) }
    }

    private fun collectCss(node: Node, out: MutableMap<String, Map<String, String>>) {
        if (node.name == "style") {
            Regex("([^{}]+)\\{([^}]*)\\}").findAll(node.text).forEach { m ->
                val props = declarations(m.groupValues[2])
                m.groupValues[1].split(',').map { it.trim() }.filter { it.isNotEmpty() }.forEach { sel -> out[sel] = (out[sel] ?: emptyMap()) + props }
            }
        }
        node.children.forEach { collectCss(it, out) }
    }

    private fun declarations(text: String): Map<String, String> =
        text.split(';').mapNotNull { d -> d.split(':', limit = 2).takeIf { it.size == 2 }?.let { it[0].trim() to it[1].trim() } }.toMap()

    // ---- style

    private fun inherited(): Map<String, String> = mapOf("fill" to "#000000")

    private fun props(node: Node, parent: Map<String, String>, css: Map<String, Map<String, String>>): Map<String, String> {
        val out = HashMap(parent)
        out.remove("opacity")
        out.remove("transform")
        css[node.name]?.let { out.putAll(it) }
        node.attrs["class"]?.split(Regex("\\s+"))?.forEach { c -> css[".$c"]?.let { out.putAll(it) } }
        node.attrs["id"]?.let { id -> css["#$id"]?.let { out.putAll(it) } }
        for (key in listOf("fill", "fill-opacity", "stroke", "stroke-opacity", "stroke-width", "opacity", "fill-rule", "display", "visibility", "stop-color", "stop-opacity", "color")) {
            node.attrs[key]?.let { out[key] = it }
        }
        node.attrs["style"]?.let { out.putAll(declarations(it)) }
        return out
    }

    private fun style(p: Map<String, String>, ids: Map<String, Node>, css: Map<String, Map<String, String>>, opacity: Double): Style {
        fun paint(value: String?): DoubleArray? {
            if (value == null) return null
            val v = value.trim()
            if (v == "none" || v == "transparent") return null
            if (v.startsWith("url(")) {
                val id = v.substringAfter("#").substringBefore(")").trim()
                return gradientColor(ids[id], ids, css)
            }
            if (v == "currentColor") return color(p["color"] ?: "#000")
            return color(v)
        }
        return Style(
            fill = paint(p["fill"]),
            fillOpacity = p["fill-opacity"]?.toDoubleOrNull() ?: 1.0,
            stroke = paint(p["stroke"]),
            strokeOpacity = p["stroke-opacity"]?.toDoubleOrNull() ?: 1.0,
            strokeWidth = p["stroke-width"]?.let { length(it) } ?: 1.0,
            opacity = opacity,
            evenOdd = p["fill-rule"] == "evenodd",
            visible = p["display"] != "none" && p["visibility"] != "hidden",
        )
    }

    private fun gradientColor(node: Node?, ids: Map<String, Node>, css: Map<String, Map<String, String>>): DoubleArray? {
        var g = node ?: return null
        var guard = 0
        while (g.children.none { it.name == "stop" } && guard++ < 5) g = g.attrs["href"]?.removePrefix("#")?.let { ids[it] } ?: break
        val stops = g.children.filter { it.name == "stop" }
        if (stops.isEmpty()) return null
        // entiny: lottie gradients are not used, the middle of the gradient is the closest single colour
        val colours = stops.mapNotNull { s -> val p = props(s, emptyMap(), css); color(p["stop-color"] ?: "#000") }
        if (colours.isEmpty()) return null
        val r = colours.sumOf { it[0] } / colours.size
        val gg = colours.sumOf { it[1] } / colours.size
        val b = colours.sumOf { it[2] } / colours.size
        return doubleArrayOf(r, gg, b)
    }

    private val NAMED = mapOf(
        "black" to 0x000000, "white" to 0xFFFFFF, "red" to 0xFF0000, "green" to 0x008000, "blue" to 0x0000FF, "yellow" to 0xFFFF00,
        "orange" to 0xFFA500, "purple" to 0x800080, "gray" to 0x808080, "grey" to 0x808080, "pink" to 0xFFC0CB, "brown" to 0xA52A2A,
        "cyan" to 0x00FFFF, "magenta" to 0xFF00FF, "lime" to 0x00FF00, "navy" to 0x000080, "gold" to 0xFFD700, "silver" to 0xC0C0C0,
        "maroon" to 0x800000, "olive" to 0x808000, "teal" to 0x008080, "aqua" to 0x00FFFF, "fuchsia" to 0xFF00FF,
    )

    private fun color(raw: String): DoubleArray? {
        val v = raw.trim().lowercase(Locale.US)
        val rgb: Int = when {
            v.startsWith("#") && v.length == 4 -> v.substring(1).map { "$it$it" }.joinToString("").toIntOrNull(16)
            v.startsWith("#") && v.length >= 7 -> v.substring(1, 7).toIntOrNull(16)
            v.startsWith("rgb") -> {
                val parts = v.substringAfter("(").substringBefore(")").split(',').map { it.trim() }
                if (parts.size < 3) null else {
                    val c = parts.take(3).map { if (it.endsWith("%")) (it.dropLast(1).toDoubleOrNull() ?: 0.0) * 2.55 else it.toDoubleOrNull() ?: 0.0 }
                    (c[0].toInt().coerceIn(0, 255) shl 16) or (c[1].toInt().coerceIn(0, 255) shl 8) or c[2].toInt().coerceIn(0, 255)
                }
            }
            else -> NAMED[v]
        } ?: return null
        return doubleArrayOf(((rgb shr 16) and 255) / 255.0, ((rgb shr 8) and 255) / 255.0, (rgb and 255) / 255.0)
    }

    private fun length(v: String): Double? = Regex("-?[\\d.]+(?:e-?\\d+)?").find(v)?.value?.toDoubleOrNull()

    // ---- tree walk

    private fun walk(node: Node, parentMatrix: DoubleArray, parentProps: Map<String, String>, ids: Map<String, Node>, css: Map<String, Map<String, String>>, out: MutableList<Shape>, inDefs: Boolean, depth: Int) {
        if (depth > 40) return
        if (node.name in setOf("defs", "symbol", "clipPath", "mask", "linearGradient", "radialGradient", "pattern", "style", "title", "desc", "metadata", "filter", "marker")) return
        val p = props(node, parentProps, css)
        if (p["display"] == "none") return
        var m = parentMatrix
        node.attrs["transform"]?.let { m = multiply(m, transform(it)) }
        val opacity = (parentProps["__opacity"]?.toDoubleOrNull() ?: 1.0) * (p["opacity"]?.toDoubleOrNull() ?: 1.0)
        val carried = HashMap(p).apply { put("__opacity", opacity.toString()) }
        when (node.name) {
            "svg", "g", "a", "switch" -> {
                if (node.name == "svg" && depth > 0) {
                    val x = node.attrs["x"]?.let { length(it) } ?: 0.0
                    val y = node.attrs["y"]?.let { length(it) } ?: 0.0
                    m = multiply(m, translate(x, y))
                }
                node.children.forEach { walk(it, m, carried, ids, css, out, inDefs, depth + 1) }
            }
            "use" -> {
                val target = node.attrs["href"]?.removePrefix("#")?.let { ids[it] } ?: return
                val x = node.attrs["x"]?.let { length(it) } ?: 0.0
                val y = node.attrs["y"]?.let { length(it) } ?: 0.0
                val mm = multiply(m, translate(x, y))
                if (target.name == "symbol") target.children.forEach { walk(it, mm, carried, ids, css, out, inDefs, depth + 1) }
                else walk(target, mm, carried, ids, css, out, inDefs, depth + 1)
            }
            else -> {
                val subs = geometry(node) ?: return
                val st = style(p, ids, css, opacity)
                if (!st.visible || (st.fill == null && st.stroke == null)) return
                val transformed = subs.map { s -> transformSub(s, m) }
                out.add(Shape(transformed, st, sqrt(abs(m[0] * m[3] - m[1] * m[2]))))
            }
        }
    }

    // ---- geometry

    private fun geometry(node: Node): List<Sub>? {
        val a = node.attrs
        fun d(key: String) = a[key]?.let { length(it) } ?: 0.0
        return when (node.name) {
            "path" -> a["d"]?.let { path(it) }
            "rect" -> {
                val x = d("x"); val y = d("y"); val w = d("width"); val h = d("height")
                if (w <= 0 || h <= 0) return null
                var rx = a["rx"]?.let { length(it) }
                var ry = a["ry"]?.let { length(it) }
                if (rx == null) rx = ry
                if (ry == null) ry = rx
                val r1 = min(rx ?: 0.0, w / 2)
                val r2 = min(ry ?: 0.0, h / 2)
                if (r1 <= 0 || r2 <= 0) listOf(poly(listOf(x, y, x + w, y, x + w, y + h, x, y + h), true))
                else path("M${x + r1},$y H${x + w - r1} A$r1,$r2 0 0 1 ${x + w},${y + r2} V${y + h - r2} A$r1,$r2 0 0 1 ${x + w - r1},${y + h} H${x + r1} A$r1,$r2 0 0 1 $x,${y + h - r2} V${y + r2} A$r1,$r2 0 0 1 ${x + r1},$y Z")
            }
            "circle" -> ellipse(d("cx"), d("cy"), d("r"), d("r"))
            "ellipse" -> ellipse(d("cx"), d("cy"), d("rx"), d("ry"))
            "line" -> listOf(poly(listOf(d("x1"), d("y1"), d("x2"), d("y2")), false))
            "polyline", "polygon" -> a["points"]?.let { nums(it) }?.takeIf { it.size >= 4 }?.let { listOf(poly(it.toList(), node.name == "polygon")) }
            else -> null
        }
    }

    private fun poly(points: List<Double>, closed: Boolean): Sub {
        val sub = Sub(points[0], points[1], ArrayList(), closed)
        var px = points[0]
        var py = points[1]
        var i = 2
        while (i + 1 < points.size) {
            val x = points[i]
            val y = points[i + 1]
            sub.segs.add(doubleArrayOf(px, py, x, y, x, y))
            px = x; py = y
            i += 2
        }
        return sub
    }

    private fun ellipse(cx: Double, cy: Double, rx: Double, ry: Double): List<Sub>? {
        if (rx <= 0 || ry <= 0) return null
        val k = 0.5522847498
        val sub = Sub(cx + rx, cy, ArrayList(), true)
        sub.segs.add(doubleArrayOf(cx + rx, cy + ry * k, cx + rx * k, cy + ry, cx, cy + ry))
        sub.segs.add(doubleArrayOf(cx - rx * k, cy + ry, cx - rx, cy + ry * k, cx - rx, cy))
        sub.segs.add(doubleArrayOf(cx - rx, cy - ry * k, cx - rx * k, cy - ry, cx, cy - ry))
        sub.segs.add(doubleArrayOf(cx + rx * k, cy - ry, cx + rx, cy - ry * k, cx + rx, cy))
        return listOf(sub)
    }

    private fun nums(text: String): DoubleArray =
        Regex("-?(?:\\d+\\.?\\d*|\\.\\d+)(?:[eE][-+]?\\d+)?").findAll(text).map { it.value.toDouble() }.toList().toDoubleArray()

    private fun path(d: String): List<Sub> {
        val tokens = Regex("[MmLlHhVvCcSsQqTtAaZz]|-?(?:\\d+\\.?\\d*|\\.\\d+)(?:[eE][-+]?\\d+)?").findAll(d).map { it.value }.toList()
        val subs = ArrayList<Sub>()
        var cur: Sub? = null
        var x = 0.0; var y = 0.0
        var sx = 0.0; var sy = 0.0
        var lcx = 0.0; var lcy = 0.0
        var lqx = 0.0; var lqy = 0.0
        var lastCmd = ' '
        var i = 0
        var cmd = ' '
        fun n(): Double = tokens[i++].toDouble()
        fun hasNum() = i < tokens.size && tokens[i][0].let { it.isDigit() || it == '-' || it == '.' }
        fun line(nx: Double, ny: Double) {
            cur?.segs?.add(doubleArrayOf(x, y, nx, ny, nx, ny)); x = nx; y = ny
        }
        while (i < tokens.size) {
            if (!hasNum()) { cmd = tokens[i][0]; i++ } else if (cmd == 'M') cmd = 'L' else if (cmd == 'm') cmd = 'l'
            val rel = cmd.isLowerCase()
            val ox = if (rel) x else 0.0
            val oy = if (rel) y else 0.0
            try {
                when (cmd.uppercaseChar()) {
                    'M' -> {
                        x = ox + n(); y = oy + n(); sx = x; sy = y
                        cur = Sub(x, y, ArrayList(), false).also { subs.add(it) }
                    }
                    'L' -> { val nx = ox + n(); val ny = oy + n(); line(nx, ny) }
                    'H' -> line(ox + n(), y)
                    'V' -> line(x, oy + n())
                    'C' -> {
                        val c = doubleArrayOf(ox + n(), oy + n(), ox + n(), oy + n(), ox + n(), oy + n())
                        cur?.segs?.add(c); lcx = c[2]; lcy = c[3]; x = c[4]; y = c[5]
                    }
                    'S' -> {
                        val r1x = if (lastCmd.uppercaseChar() in "CS") 2 * x - lcx else x
                        val r1y = if (lastCmd.uppercaseChar() in "CS") 2 * y - lcy else y
                        val c = doubleArrayOf(r1x, r1y, ox + n(), oy + n(), ox + n(), oy + n())
                        cur?.segs?.add(c); lcx = c[2]; lcy = c[3]; x = c[4]; y = c[5]
                    }
                    'Q' -> {
                        val qx = ox + n(); val qy = oy + n(); val ex = ox + n(); val ey = oy + n()
                        cur?.segs?.add(quad(x, y, qx, qy, ex, ey)); lqx = qx; lqy = qy; x = ex; y = ey
                    }
                    'T' -> {
                        val qx = if (lastCmd.uppercaseChar() in "QT") 2 * x - lqx else x
                        val qy = if (lastCmd.uppercaseChar() in "QT") 2 * y - lqy else y
                        val ex = ox + n(); val ey = oy + n()
                        cur?.segs?.add(quad(x, y, qx, qy, ex, ey)); lqx = qx; lqy = qy; x = ex; y = ey
                    }
                    'A' -> {
                        val rx = n(); val ry = n(); val rot = n(); val large = n() != 0.0; val sweep = n() != 0.0
                        val ex = ox + n(); val ey = oy + n()
                        arc(x, y, rx, ry, rot, large, sweep, ex, ey).forEach { cur?.segs?.add(it) }
                        x = ex; y = ey
                    }
                    'Z' -> {
                        cur?.let { c ->
                            if (abs(x - sx) > 1e-6 || abs(y - sy) > 1e-6) c.segs.add(doubleArrayOf(x, y, sx, sy, sx, sy))
                            c.closed = true
                        }
                        x = sx; y = sy
                        cur = Sub(x, y, ArrayList(), false).also { subs.add(it) }
                    }
                    else -> i++
                }
            } catch (_: Throwable) {
                break
            }
            lastCmd = cmd
        }
        return subs.filter { it.segs.isNotEmpty() }
    }

    private fun quad(x0: Double, y0: Double, qx: Double, qy: Double, x: Double, y: Double) = doubleArrayOf(
        x0 + 2.0 / 3 * (qx - x0), y0 + 2.0 / 3 * (qy - y0), x + 2.0 / 3 * (qx - x), y + 2.0 / 3 * (qy - y), x, y,
    )

    private fun arc(x1: Double, y1: Double, rxIn: Double, ryIn: Double, angle: Double, large: Boolean, sweep: Boolean, x2: Double, y2: Double): List<DoubleArray> {
        var rx = abs(rxIn)
        var ry = abs(ryIn)
        if (rx == 0.0 || ry == 0.0) return listOf(doubleArrayOf(x1, y1, x2, y2, x2, y2))
        val phi = angle * PI / 180
        val cp = cos(phi); val sp = sin(phi)
        val dx = (x1 - x2) / 2; val dy = (y1 - y2) / 2
        val x1p = cp * dx + sp * dy
        val y1p = -sp * dx + cp * dy
        val lambda = (x1p * x1p) / (rx * rx) + (y1p * y1p) / (ry * ry)
        if (lambda > 1) { rx *= sqrt(lambda); ry *= sqrt(lambda) }
        val sign = if (large == sweep) -1 else 1
        val num = rx * rx * ry * ry - rx * rx * y1p * y1p - ry * ry * x1p * x1p
        val den = rx * rx * y1p * y1p + ry * ry * x1p * x1p
        val coef = sign * sqrt(max(0.0, num / den))
        val cxp = coef * rx * y1p / ry
        val cyp = -coef * ry * x1p / rx
        val cx = cp * cxp - sp * cyp + (x1 + x2) / 2
        val cy = sp * cxp + cp * cyp + (y1 + y2) / 2
        fun ang(ux: Double, uy: Double, vx: Double, vy: Double): Double = atan2(ux * vy - uy * vx, ux * vx + uy * vy)
        val t1 = ang(1.0, 0.0, (x1p - cxp) / rx, (y1p - cyp) / ry)
        var dt = ang((x1p - cxp) / rx, (y1p - cyp) / ry, (-x1p - cxp) / rx, (-y1p - cyp) / ry)
        if (!sweep && dt > 0) dt -= 2 * PI else if (sweep && dt < 0) dt += 2 * PI
        val parts = ceil(abs(dt) / (PI / 2)).toInt().coerceAtLeast(1)
        val step = dt / parts
        val k = 4.0 / 3 * tan(step / 4)
        val out = ArrayList<DoubleArray>()
        var t = t1
        fun pt(a: Double): DoubleArray {
            val ex = rx * cos(a); val ey = ry * sin(a)
            return doubleArrayOf(cp * ex - sp * ey + cx, sp * ex + cp * ey + cy)
        }
        fun der(a: Double): DoubleArray {
            val ex = -rx * sin(a); val ey = ry * cos(a)
            return doubleArrayOf(cp * ex - sp * ey, sp * ex + cp * ey)
        }
        repeat(parts) {
            val a0 = t; val a1 = t + step
            val p0 = pt(a0); val p1 = pt(a1); val d0 = der(a0); val d1 = der(a1)
            out.add(doubleArrayOf(p0[0] + k * d0[0], p0[1] + k * d0[1], p1[0] - k * d1[0], p1[1] - k * d1[1], p1[0], p1[1]))
            t = a1
        }
        if (out.isNotEmpty()) { out.last()[4] = x2; out.last()[5] = y2 }
        return out
    }

    // ---- matrices

    private fun identity() = doubleArrayOf(1.0, 0.0, 0.0, 1.0, 0.0, 0.0)
    private fun translate(x: Double, y: Double) = doubleArrayOf(1.0, 0.0, 0.0, 1.0, x, y)

    private fun multiply(m: DoubleArray, n: DoubleArray) = doubleArrayOf(
        m[0] * n[0] + m[2] * n[1], m[1] * n[0] + m[3] * n[1],
        m[0] * n[2] + m[2] * n[3], m[1] * n[2] + m[3] * n[3],
        m[0] * n[4] + m[2] * n[5] + m[4], m[1] * n[4] + m[3] * n[5] + m[5],
    )

    private fun transform(text: String): DoubleArray {
        var m = identity()
        Regex("(matrix|translate|scale|rotate|skewX|skewY)\\s*\\(([^)]*)\\)").findAll(text).forEach { r ->
            val v = nums(r.groupValues[2])
            val t = when (r.groupValues[1]) {
                "matrix" -> if (v.size >= 6) v.copyOf(6) else identity()
                "translate" -> translate(v.getOrElse(0) { 0.0 }, v.getOrElse(1) { 0.0 })
                "scale" -> { val sx = v.getOrElse(0) { 1.0 }; doubleArrayOf(sx, 0.0, 0.0, v.getOrElse(1) { sx }, 0.0, 0.0) }
                "rotate" -> {
                    val a = v.getOrElse(0) { 0.0 } * PI / 180
                    val rot = doubleArrayOf(cos(a), sin(a), -sin(a), cos(a), 0.0, 0.0)
                    if (v.size >= 3) multiply(multiply(translate(v[1], v[2]), rot), translate(-v[1], -v[2])) else rot
                }
                "skewX" -> doubleArrayOf(1.0, 0.0, tan(v.getOrElse(0) { 0.0 } * PI / 180), 1.0, 0.0, 0.0)
                else -> doubleArrayOf(1.0, tan(v.getOrElse(0) { 0.0 } * PI / 180), 0.0, 1.0, 0.0, 0.0)
            }
            m = multiply(m, t)
        }
        return m
    }

    private fun transformSub(s: Sub, m: DoubleArray): Sub {
        fun tx(x: Double, y: Double) = m[0] * x + m[2] * y + m[4]
        fun ty(x: Double, y: Double) = m[1] * x + m[3] * y + m[5]
        val segs = s.segs.map { c ->
            doubleArrayOf(tx(c[0], c[1]), ty(c[0], c[1]), tx(c[2], c[3]), ty(c[2], c[3]), tx(c[4], c[5]), ty(c[4], c[5]))
        }.toMutableList()
        return Sub(tx(s.sx, s.sy), ty(s.sx, s.sy), segs, s.closed)
    }

    // ---- lottie

    private fun lottie(shapes: List<Shape>, decimals: Int): String {
        var minX = Double.MAX_VALUE; var minY = Double.MAX_VALUE; var maxX = -Double.MAX_VALUE; var maxY = -Double.MAX_VALUE
        for (sh in shapes) for (s in sh.subpaths) {
            minX = min(minX, s.sx); maxX = max(maxX, s.sx); minY = min(minY, s.sy); maxY = max(maxY, s.sy)
            for (c in s.segs) for (k in 0 until 6 step 2) {
                minX = min(minX, c[k]); maxX = max(maxX, c[k]); minY = min(minY, c[k + 1]); maxY = max(maxY, c[k + 1])
            }
        }
        val w = max(maxX - minX, 1e-6); val h = max(maxY - minY, 1e-6)
        val scale = (CANVAS - PADDING * 2) / max(w, h)
        val offX = (CANVAS - w * scale) / 2 - minX * scale
        val offY = (CANVAS - h * scale) / 2 - minY * scale
        fun r(v: Double): Double {
            val f = Math.pow(10.0, decimals.toDouble())
            return Math.round(v * f) / f
        }
        fun X(v: Double) = r(v * scale + offX)
        fun Y(v: Double) = r(v * scale + offY)
        fun pair(a: Double, b: Double) = JSONArray().put(a).put(b)

        val groups = JSONArray()
        for (sh in shapes.asReversed()) {
            val items = JSONArray()
            for (s in sh.subpaths) {
                val n = s.segs.size
                val closed = s.closed
                val count = if (closed) n else n + 1
                val vx = DoubleArray(count); val vy = DoubleArray(count)
                val ix = DoubleArray(count); val iy = DoubleArray(count)
                val ox = DoubleArray(count); val oy = DoubleArray(count)
                var px = s.sx; var py = s.sy
                for (k in 0 until n) {
                    val c = s.segs[k]
                    vx[k] = px; vy[k] = py
                    ox[k] = c[0] - px; oy[k] = c[1] - py
                    val next = if (k + 1 < count) k + 1 else 0
                    ix[next] = c[2] - c[4]; iy[next] = c[3] - c[5]
                    px = c[4]; py = c[5]
                }
                if (!closed) { vx[n] = px; vy[n] = py }
                val v = JSONArray(); val i = JSONArray(); val o = JSONArray()
                for (k in 0 until count) {
                    v.put(pair(X(vx[k]), Y(vy[k])))
                    i.put(pair(r(ix[k] * scale), r(iy[k] * scale)))
                    o.put(pair(r(ox[k] * scale), r(oy[k] * scale)))
                }
                items.put(JSONObject().put("ty", "sh").put("ks", JSONObject().put("a", 0).put("k", JSONObject().put("i", i).put("o", o).put("v", v).put("c", closed))))
            }
            val st = sh.style
            if (st.fill != null) {
                items.put(JSONObject().put("ty", "fl").put("c", JSONObject().put("a", 0).put("k", JSONArray().put(r3(st.fill[0])).put(r3(st.fill[1])).put(r3(st.fill[2])).put(1)))
                    .put("o", JSONObject().put("a", 0).put("k", r(st.fillOpacity * st.opacity * 100))).put("r", if (st.evenOdd) 2 else 1))
            }
            if (st.stroke != null && st.strokeWidth > 0) {
                items.put(JSONObject().put("ty", "st").put("c", JSONObject().put("a", 0).put("k", JSONArray().put(r3(st.stroke[0])).put(r3(st.stroke[1])).put(r3(st.stroke[2])).put(1)))
                    .put("o", JSONObject().put("a", 0).put("k", r(st.strokeOpacity * st.opacity * 100)))
                    .put("w", JSONObject().put("a", 0).put("k", r(st.strokeWidth * sh.scale * scale)))
                    .put("lc", 2).put("lj", 2))
            }
            items.put(JSONObject().put("ty", "tr")
                .put("p", JSONObject().put("a", 0).put("k", pair(0.0, 0.0)))
                .put("a", JSONObject().put("a", 0).put("k", pair(0.0, 0.0)))
                .put("s", JSONObject().put("a", 0).put("k", pair(100.0, 100.0)))
                .put("r", JSONObject().put("a", 0).put("k", 0))
                .put("o", JSONObject().put("a", 0).put("k", 100)))
            groups.put(JSONObject().put("ty", "gr").put("it", items))
        }
        val transform = JSONObject()
            .put("o", JSONObject().put("a", 0).put("k", 100))
            .put("r", JSONObject().put("a", 0).put("k", 0))
            .put("p", JSONObject().put("a", 0).put("k", JSONArray().put(0).put(0).put(0)))
            .put("a", JSONObject().put("a", 0).put("k", JSONArray().put(0).put(0).put(0)))
            .put("s", JSONObject().put("a", 0).put("k", JSONArray().put(100).put(100).put(100)))
        val layer = JSONObject().put("ddd", 0).put("ind", 1).put("ty", 4).put("nm", "svg").put("sr", 1).put("ks", transform)
            .put("ao", 0).put("shapes", groups).put("ip", 0).put("op", FRAMES).put("st", 0).put("bm", 0)
        return JSONObject().put("tgs", 1).put("v", "5.5.2").put("fr", 60).put("ip", 0).put("op", FRAMES)
            .put("w", CANVAS.toInt()).put("h", CANVAS.toInt()).put("nm", "sticker").put("ddd", 0)
            .put("assets", JSONArray()).put("layers", JSONArray().put(layer)).toString()
    }

    private fun r3(v: Double) = Math.round(v * 1000) / 1000.0

    private fun gzip(data: ByteArray): ByteArray {
        val bos = ByteArrayOutputStream()
        GZIPOutputStream(bos).use { it.write(data) }
        return bos.toByteArray()
    }
}
