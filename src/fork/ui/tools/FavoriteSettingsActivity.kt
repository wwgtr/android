package desu.inugram.ui.tools

import android.view.View
import desu.inugram.InuConfig
import desu.inugram.SearchRegistry
import desu.inugram.ui.settings.SettingsPageActivity
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter

// entiny: settings the user opens often, pinned on one page; long press removes one
class FavoriteSettingsActivity : SettingsPageActivity() {
    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuFavoriteSettings)

    private fun slugs(): List<String> = InuConfig.SETTINGS_FAVORITES.value.sorted()

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter?) {
        val list = slugs()
        if (list.isEmpty()) {
            items.add(UItem.asShadow(LocaleController.getString(R.string.InuFavoriteSettingsEmpty)))
        } else {
            list.forEachIndexed { i, slug ->
                val title = SearchRegistry.titleFor(slug)
                items.add(UItem.asButton(ROW_BASE + i, R.drawable.msg_fave, if (title != 0) LocaleController.getString(title) else slug))
            }
            items.add(UItem.asShadow(LocaleController.getString(R.string.InuFavoriteSettingsInfo)))
        }
        items.add(UItem.asButton(ROW_ADD, R.drawable.msg_add, LocaleController.getString(R.string.InuFavoriteSettingsAdd)))
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        if (item.id == ROW_ADD) {
            add()
            return
        }
        val slug = slugs().getOrNull(item.id - ROW_BASE) ?: return
        SearchRegistry.open(this, slug)
    }

    override fun onLongClick(item: UItem, view: View, position: Int, x: Float, y: Float): Boolean {
        val slug = slugs().getOrNull(item.id - ROW_BASE) ?: return false
        InuConfig.SETTINGS_FAVORITES.value = InuConfig.SETTINGS_FAVORITES.value - slug
        listView?.adapter?.update(true)
        return true
    }

    private fun add() {
        desu.inugram.ui.showInputDialog(this, LocaleController.getString(R.string.InuFavoriteSettingsAdd), LocaleController.getString(R.string.InuFavoriteSettingsSearch)) { query ->
            val q = query.trim().lowercase()
            val matches = SearchRegistry.favouriteCandidates()
                .map { it.first to LocaleController.getString(it.second) }
                .filter { q.isEmpty() || it.second.lowercase().contains(q) }
                .distinctBy { it.second }
                .take(40)
            val ctx = parentActivity ?: return@showInputDialog true
            AlertDialog.Builder(ctx, resourceProvider)
                .setTitle(LocaleController.getString(R.string.InuFavoriteSettingsAdd))
                .setItems(matches.map { it.second as CharSequence }.toTypedArray()) { _, which ->
                    InuConfig.SETTINGS_FAVORITES.value = InuConfig.SETTINGS_FAVORITES.value + matches[which].first
                    listView?.adapter?.update(true)
                }
                .show()
            true
        }
    }

    companion object {
        private const val ROW_BASE = 39000
        private const val ROW_ADD = 38999
    }
}
