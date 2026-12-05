package desu.inugram.ui.tools

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.os.Bundle
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.View
import desu.inugram.helpers.InuPrefs
import desu.inugram.ui.settings.SettingsPageActivity
import desu.inugram.ui.showInputDialog
import org.json.JSONObject
import org.telegram.messenger.AccountInstance
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.FileLoader
import org.telegram.messenger.FileLog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.messenger.SendMessagesHelper
import org.telegram.messenger.UserConfig
import org.telegram.messenger.UserObject
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter
import org.telegram.ui.DialogsActivity
import java.io.File
import java.io.FileOutputStream

private fun pickChats(fragment: BaseFragment, onPicked: (Long) -> Unit) {
    val args = Bundle().apply {
        putBoolean("onlySelect", true)
        putInt("dialogsType", DialogsActivity.DIALOGS_TYPE_FORWARD)
        putBoolean("canSelectTopics", false)
    }
    val picker = DialogsActivity(args)
    picker.setDelegate { activity, dids, _, _, _, _, _, _ ->
        for (key in dids) onPicked(key.dialogId)
        activity.finishFragment()
        true
    }
    fragment.presentFragment(picker)
}

// entiny: a shared khatma: each of the 30 parts gets a name and a done mark; the status is sent to a chat as text so everyone can see who reads what
class KhatmaActivity : SettingsPageActivity() {
    private val prefs by lazy { InuPrefs.of("inugram_khatma") }

    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuKhatma)

    private fun state(): JSONObject = runCatching { JSONObject(prefs.getString("state", "{}")!!) }.getOrDefault(JSONObject())
    private fun save(o: JSONObject) = prefs.edit().putString("state", o.toString()).apply()

    private fun statusText(): String {
        val o = state()
        val done = (1..30).count { o.optJSONObject(it.toString())?.optBoolean("done") == true }
        val sb = StringBuilder()
        sb.append("📖 ").append(LocaleController.getString(R.string.InuKhatma)).append(" (").append(done).append("/30)\n\n")
        for (i in 1..30) {
            val part = o.optJSONObject(i.toString())
            val who = part?.optString("who")?.takeIf { it.isNotEmpty() }
            val mark = if (part?.optBoolean("done") == true) "✅" else if (who != null) "⏳" else "⬜"
            sb.append(mark).append(' ').append(LocaleController.formatString(R.string.InuKhatmaPart, i))
            if (who != null) sb.append(" — ").append(who)
            sb.append('\n')
        }
        return sb.toString().trim()
    }

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter?) {
        val o = state()
        items.add(UItem.asButton(ROW_SEND, R.drawable.msg_share, LocaleController.getString(R.string.InuKhatmaSend)))
        items.add(UItem.asButton(ROW_RESET, R.drawable.msg_clear, LocaleController.getString(R.string.InuKhatmaReset)))
        items.add(UItem.asShadow(LocaleController.getString(R.string.InuKhatmaInfo)))
        for (i in 1..30) {
            val part = o.optJSONObject(i.toString())
            val who = part?.optString("who").orEmpty()
            val mark = if (part?.optBoolean("done") == true) "✅ " else if (who.isNotEmpty()) "⏳ " else ""
            items.add(UItem.asButton(ROW_BASE + i, mark + LocaleController.formatString(R.string.InuKhatmaPart, i), who))
        }
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        when (item.id) {
            ROW_SEND -> pickChats(this) { dialogId ->
                SendMessagesHelper.getInstance(currentAccount).sendMessage(SendMessagesHelper.SendMessageParams.of(statusText(), dialogId))
            }
            ROW_RESET -> {
                save(JSONObject())
                listView?.adapter?.update(true)
            }
            else -> {
                val i = item.id - ROW_BASE
                if (i !in 1..30) return
                val ctx = parentActivity ?: return
                val options = arrayOf<CharSequence>(
                    LocaleController.getString(R.string.InuKhatmaMine),
                    LocaleController.getString(R.string.InuKhatmaAssign),
                    LocaleController.getString(R.string.InuKhatmaDone),
                    LocaleController.getString(R.string.InuKhatmaFree),
                )
                AlertDialog.Builder(ctx, resourceProvider)
                    .setTitle(LocaleController.formatString(R.string.InuKhatmaPart, i))
                    .setItems(options) { _, which ->
                        val o = state()
                        val part = o.optJSONObject(i.toString()) ?: JSONObject()
                        when (which) {
                            0 -> part.put("who", UserConfig.getInstance(currentAccount).currentUser?.let { UserObject.getFirstName(it) } ?: "")
                            1 -> {
                                showInputDialog(this, LocaleController.getString(R.string.InuKhatmaAssign), null, part.optString("who")) { name ->
                                    val p = state()
                                    p.put(i.toString(), (p.optJSONObject(i.toString()) ?: JSONObject()).put("who", name.trim()))
                                    save(p)
                                    listView?.adapter?.update(true)
                                    true
                                }
                                return@setItems
                            }
                            2 -> part.put("done", !part.optBoolean("done"))
                            else -> { part.remove("who"); part.remove("done") }
                        }
                        o.put(i.toString(), part)
                        save(o)
                        listView?.adapter?.update(true)
                    }.show()
            }
        }
    }

    companion object {
        private const val ROW_SEND = 46001
        private const val ROW_RESET = 46002
        private const val ROW_BASE = 46100
    }
}

// entiny: occasion greeting cards drawn on the phone: a gradient, the greeting and the name, sent as a photo to any chat
class GreetingCardsActivity : SettingsPageActivity() {
    private class Card(val titleAr: String, val line: String, val from: Int, val to: Int)

    private val cards = listOf(
        Card("عيد فطر مبارك", "تقبّل الله طاعاتكم وكل عام وأنتم بخير", 0xFF0F766E.toInt(), 0xFF22C55E.toInt()),
        Card("عيد أضحى مبارك", "أعاده الله عليكم بالخير واليُمن والبركات", 0xFF7C2D12.toInt(), 0xFFF59E0B.toInt()),
        Card("رمضان كريم", "تقبّل الله صيامكم وقيامكم", 0xFF1E1B4B.toInt(), 0xFF7C3AED.toInt()),
        Card("جمعة مباركة", "اللهم صلّ على محمد وآل محمد", 0xFF0C4A6E.toInt(), 0xFF38BDF8.toInt()),
        Card("مولد نبوي شريف", "اللهم صلّ على محمد وآل محمد", 0xFF14532D.toInt(), 0xFF84CC16.toInt()),
        Card("عام هجري جديد", "كل عام وأنتم بخير", 0xFF312E81.toInt(), 0xFF06B6D4.toInt()),
        Card("عيد الغدير الأغر", "عيدكم مبارك", 0xFF064E3B.toInt(), 0xFF10B981.toInt()),
    )

    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuGreetingCards)

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter?) {
        cards.forEachIndexed { i, c -> items.add(UItem.asButton(ROW_BASE + i, R.drawable.msg_gallery, c.titleAr, c.line)) }
        items.add(UItem.asShadow(LocaleController.getString(R.string.InuGreetingCardsInfo)))
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        val card = cards.getOrNull(item.id - ROW_BASE) ?: return
        showInputDialog(this, LocaleController.getString(R.string.InuGreetingName), LocaleController.getString(R.string.InuGreetingNameHint)) { name ->
            val file = render(card, name.trim()) ?: run {
                BulletinFactory.of(this).createErrorBulletin(LocaleController.getString(R.string.ErrorOccurred)).show()
                return@showInputDialog true
            }
            pickChats(this) { dialogId ->
                SendMessagesHelper.prepareSendingPhoto(AccountInstance.getInstance(currentAccount), file.absolutePath, null, dialogId, null, null, null, null, null, null, null, 0, null, true, 0, 0, null)
            }
            true
        }
    }

    private fun render(card: Card, name: String): File? = try {
        val size = 1080
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = LinearGradient(0f, 0f, size.toFloat(), size.toFloat(), card.from, card.to, Shader.TileMode.CLAMP) }
        canvas.drawRect(0f, 0f, size.toFloat(), size.toFloat(), paint)
        val deco = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x22FFFFFF; style = Paint.Style.STROKE; strokeWidth = 6f }
        canvas.drawCircle(size * 0.85f, size * 0.15f, 160f, deco)
        canvas.drawCircle(size * 0.12f, size * 0.9f, 220f, deco)
        canvas.drawRoundRect(60f, 60f, size - 60f, size - 60f, 48f, 48f, deco)
        val title = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt(); textSize = 110f; typeface = AndroidUtilities.bold() }
        val body = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xE6FFFFFF.toInt(); textSize = 54f }
        fun draw(text: String, paint: TextPaint, top: Float) {
            val layout = StaticLayout(text, paint, size - 200, Layout.Alignment.ALIGN_CENTER, 1.15f, 0f, false)
            canvas.save()
            canvas.translate(100f, top)
            layout.draw(canvas)
            canvas.restore()
        }
        draw("✦", body, 250f)
        draw(card.titleAr, title, 360f)
        draw(card.line, body, 560f)
        if (name.isNotEmpty()) draw(name, title.apply { textSize = 70f }, 760f)
        val file = File(FileLoader.getDirectory(FileLoader.MEDIA_DIR_CACHE), "inu_card_" + System.currentTimeMillis() + ".jpg")
        FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        bmp.recycle()
        file
    } catch (e: Throwable) {
        FileLog.e(e)
        null
    }

    companion object {
        private const val ROW_BASE = 47000
    }
}
