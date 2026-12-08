package desu.inugram.helpers.media

import org.json.JSONArray
import org.json.JSONObject
import org.telegram.messenger.FileLoader
import org.telegram.messenger.FileLog
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlin.math.roundToLong

// entiny: telegram takes a .tgs only as gzipped lottie with "tgs":1, 512x512, 60 fps, at most 3 s and 64 kb, without images, text, masks, effects, 3d, expressions or time remap; files that miss this arrive as "x-bad-tgsticker" documents or are refused by the stickers bot, so they are repaired before sending where that is possible
object TgsFixer {
    const val SIZE = 512
    const val FPS = 60.0
    const val MAX_FRAMES = 180.0
    const val MAX_BYTES = 64 * 1024

    class Result(val file: File?, val fixes: List<String>, val problems: List<String>, val changed: Boolean)

    fun isTgs(path: String?, mime: String?): Boolean =
        path?.lowercase()?.endsWith(".tgs") == true || mime == "application/x-tgsticker"

    @JvmStatic
    fun fix(source: File): Result {
        val fixes = ArrayList<String>()
        val problems = ArrayList<String>()
        val raw = try {
            source.readBytes()
        } catch (e: Throwable) {
            return Result(null, fixes, listOf("read"), false)
        }
        val gzipped = raw.size > 2 && raw[0] == 0x1f.toByte() && raw[1] == 0x8b.toByte()
        val text = try {
            if (gzipped) GZIPInputStream(raw.inputStream()).use { it.readBytes() }.toString(Charsets.UTF_8) else raw.toString(Charsets.UTF_8)
        } catch (e: Throwable) {
            return Result(null, fixes, listOf("gzip"), false)
        }
        if (!gzipped) fixes.add("gzip")
        val root = try {
            JSONObject(text.trim().removePrefix("﻿"))
        } catch (e: Throwable) {
            return Result(null, fixes, listOf("json"), false)
        }
        if (!root.has("layers")) return Result(null, fixes, listOf("json"), false)

        if (root.optInt("tgs", 0) != 1) {
            root.put("tgs", 1)
            fixes.add("tgs")
        }

        val fr = root.optDouble("fr", FPS)
        if (fr > 0 && kotlin.math.abs(fr - FPS) > 0.01) {
            scaleTime(root, FPS / fr)
            root.put("fr", 60)
            fixes.add("fps")
        }

        val ip = root.optDouble("ip", 0.0)
        val op = root.optDouble("op", ip + MAX_FRAMES)
        if (op - ip > MAX_FRAMES) {
            root.put("op", ip + MAX_FRAMES)
            fixes.add("duration")
        }

        val w = root.optDouble("w", SIZE.toDouble())
        val h = root.optDouble("h", SIZE.toDouble())
        if (w.toInt() != SIZE || h.toInt() != SIZE) {
            resize(root, w, h)
            fixes.add("size")
        }

        clean(root, fixes, problems)
        if (problems.isNotEmpty()) return Result(null, fixes.distinct(), problems.distinct(), false)

        var bytes: ByteArray? = null
        for (decimals in intArrayOf(-1, 3, 2, 1)) {
            val json = if (decimals < 0) root.toString() else round(root, decimals).toString()
            val gz = gzip(json.toByteArray(Charsets.UTF_8))
            if (gz.size <= MAX_BYTES) {
                bytes = gz
                if (decimals >= 0) fixes.add("bytes")
                break
            }
        }
        if (bytes == null) return Result(null, fixes.distinct(), listOf("bytes"), false)
        if (fixes.isEmpty() && gzipped) return Result(source, emptyList(), emptyList(), false)
        return try {
            val dir = File(FileLoader.getDirectory(FileLoader.MEDIA_DIR_CACHE), "inu_tgs_" + System.nanoTime()).apply { mkdirs() }
            val name = source.name.let { if (it.lowercase().endsWith(".tgs")) it else "$it.tgs" }
            val out = File(dir, name)
            out.writeBytes(bytes)
            Result(out, fixes.distinct(), emptyList(), true)
        } catch (e: Throwable) {
            FileLog.e(e)
            Result(null, fixes, listOf("write"), false)
        }
    }

    // entiny: frame numbers live in ip, op and st of layers and in t of every keyframe; all of them move together when the frame rate changes
    private fun scaleTime(node: Any?, k: Double) {
        when (node) {
            is JSONObject -> {
                for (key in arrayOf("ip", "op", "st")) {
                    if (node.has(key)) node.optDouble(key, Double.NaN).takeIf { !it.isNaN() }?.let { node.put(key, it * k) }
                }
                if (node.has("t") && (node.has("s") || node.has("e") || node.has("h") || node.has("i"))) {
                    node.optDouble("t", Double.NaN).takeIf { !it.isNaN() }?.let { node.put("t", it * k) }
                }
                val keys = node.keys()
                while (keys.hasNext()) scaleTime(node.opt(keys.next()), k)
            }
            is JSONArray -> for (i in 0 until node.length()) scaleTime(node.opt(i), k)
        }
    }

    // entiny: a canvas of another size is kept whole: its layers move into a precomp scaled to fit 512 and centred
    private fun resize(root: JSONObject, w: Double, h: Double) {
        val scale = minOf(SIZE / w, SIZE / h) * 100.0
        val assets = root.optJSONArray("assets") ?: JSONArray().also { root.put("assets", it) }
        val id = "inu_fit"
        assets.put(JSONObject().put("id", id).put("layers", root.optJSONArray("layers") ?: JSONArray()).put("w", w).put("h", h))
        fun static(v: Any) = JSONObject().put("a", 0).put("k", v)
        val ks = JSONObject()
            .put("o", static(100))
            .put("r", static(0))
            .put("p", static(JSONArray().put(SIZE / 2.0).put(SIZE / 2.0).put(0)))
            .put("a", static(JSONArray().put(w / 2.0).put(h / 2.0).put(0)))
            .put("s", static(JSONArray().put(scale).put(scale).put(100)))
        val layer = JSONObject()
            .put("ddd", 0).put("ind", 1).put("ty", 0).put("nm", "fit").put("refId", id)
            .put("sr", 1).put("ks", ks).put("ao", 0)
            .put("w", w).put("h", h)
            .put("ip", root.optDouble("ip", 0.0)).put("op", root.optDouble("op", MAX_FRAMES)).put("st", 0).put("bm", 0)
        root.put("layers", JSONArray().put(layer))
        root.put("w", SIZE)
        root.put("h", SIZE)
    }

    private fun clean(node: Any?, fixes: MutableList<String>, problems: MutableList<String>) {
        when (node) {
            is JSONObject -> {
                if (node.has("ty") && node.has("ks")) {
                    when (node.opt("ty")) {
                        1 -> problems.add("solid")
                        2 -> problems.add("image")
                        5 -> problems.add("text")
                    }
                    if (node.optInt("ddd", 0) != 0) { node.put("ddd", 0); fixes.add("3d") }
                    if (node.optInt("ao", 0) != 0) { node.put("ao", 0); fixes.add("orient") }
                    if (node.has("ef")) { node.remove("ef"); fixes.add("effects") }
                    if (node.has("sr") && node.optDouble("sr", 1.0) != 1.0) { node.put("sr", 1); fixes.add("stretch") }
                    if (node.has("tm")) { node.remove("tm"); fixes.add("remap") }
                    val masks = node.optJSONArray("masksProperties")
                    if (masks != null && masks.length() > 0) problems.add("masks")
                }
                when (node.optString("ty")) {
                    "sr" -> problems.add("star")
                    "mm" -> problems.add("merge")
                    "gs" -> problems.add("gradient")
                    "rp" -> problems.add("repeater")
                }
                if (node.opt("x") is String) { node.remove("x"); fixes.add("expressions") }
                if (node.optInt("ddd", 0) != 0 && !node.has("ks")) node.put("ddd", 0)
                val keys = ArrayList<String>()
                val it = node.keys()
                while (it.hasNext()) keys.add(it.next())
                for (key in keys) clean(node.opt(key), fixes, problems)
            }
            is JSONArray -> for (i in 0 until node.length()) clean(node.opt(i), fixes, problems)
        }
    }

    private fun round(node: Any?, decimals: Int): Any? {
        val f = Math.pow(10.0, decimals.toDouble())
        return when (node) {
            is JSONObject -> JSONObject().also { out ->
                val keys = node.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    out.put(k, round(node.opt(k), decimals))
                }
            }
            is JSONArray -> JSONArray().also { out -> for (i in 0 until node.length()) out.put(round(node.opt(i), decimals)) }
            is Double -> (node * f).roundToLong() / f
            is Float -> (node * f).roundToLong() / f
            else -> node
        }
    }

    private fun gzip(data: ByteArray): ByteArray {
        val bos = ByteArrayOutputStream()
        object : GZIPOutputStream(bos) {
            init { def.setLevel(java.util.zip.Deflater.BEST_COMPRESSION) }
        }.use { it.write(data) }
        return bos.toByteArray()
    }
}
