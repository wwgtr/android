package desu.inugram.ui.settings

import android.content.Context
import android.view.View
import android.widget.EditText
import desu.inugram.SearchRegistry
import desu.inugram.helpers.InuUtils
import desu.inugram.helpers.SafeModeHelper
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.ActionBarMenuItem
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter
import org.telegram.ui.ProfileActivity
import java.util.Locale

class InuSettingsActivity : SettingsPageActivity() {
    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuSettings)

    private var searchAdapter: ProfileActivity.SearchAdapter? = null
    private var isSearchOpen = false
    private var safeModeBanner: WarningBanner? = null

    override fun createView(context: Context): View {
        safeModeBanner = null
        return super.createView(context).also {
            listView.overScrollMode = View.OVER_SCROLL_NEVER
            listView.isVerticalScrollBarEnabled = false

            val sAdapter = object : ProfileActivity.SearchAdapter(this, context) {
                override fun notifyDataSetChanged() {
                    if (isSearchOpen) {
                        listView.adapter.update(true)
                    }
                }
            }
            searchAdapter = sAdapter
            val menu = simpleActionBar.createMenu()
            val searchItem = menu.addItem(0, R.drawable.outline_header_search)
                .setIsSearchField(true)
            searchItem.setSearchFieldHint(LocaleController.getString(R.string.Search))
            searchItem.setActionBarMenuItemSearchListener(object : ActionBarMenuItem.ActionBarMenuItemSearchListener() {
                override fun onSearchExpand() {
                    isSearchOpen = true
                    sAdapter.search("")
                    listView.adapter.update(false)
                }

                override fun onSearchCollapse() {
                    isSearchOpen = false
                    sAdapter.search(null)
                    listView.adapter.update(false)
                }

                override fun onTextChanged(searchField: EditText) {
                    // entiny: lowercase query to match SearchAdapter lowercased entry titles
                    sAdapter.search(searchField.text.toString().lowercase(Locale.getDefault()))
                }
            })
        }
    }

    private fun createHeaderView(): View {
        val context = context ?: return View(org.telegram.messenger.ApplicationLoader.applicationContext)
        return InuSettingsHeader(context)
    }

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter?) {
        if (isSearchOpen) {
            searchAdapter?.fillItems(items)
            return
        }

        SafeModeHelper.getNotice()?.let { notice ->
            val banner = safeModeBanner ?: SafeModeHelper.createBanner(this).also { safeModeBanner = it }
            banner.setText(notice)
            items.add(UItem.asCustomShadow(SAFE_MODE_BANNER, banner))
        }
        items.add(UItem.asCustomShadow(createHeaderView()))
        items.add(UItem.asShadow(null))

        val whatsNewTitle = LocaleController.getString(R.string.InuWhatsNew)
        items.add(mkSubPageButton(BUTTON_WHATS_NEW, R.drawable.entiny_sparkles, SettingsBadge.title(whatsNewTitle, isNew = NewFeatureBadges.active)))
        items.add(UItem.asShadow(null))

        // entiny: categories grouped by kind under headers instead of one long list
        items.add(UItem.asHeader(LocaleController.getString(R.string.InuMainGroupLook)))
        items.add(mkSubPageButton(CAT_APPEARANCE, R.drawable.entiny_appearance, LocaleController.getString(R.string.InuCategoryAppearance)))
        items.add(mkSubPageButton(CAT_HOME, R.drawable.entiny_home, LocaleController.getString(R.string.InuHomeAndChatList)))
        items.add(mkSubPageButton(CAT_LIQUID_GLASS, R.drawable.entiny_ios_settings, LocaleController.getString(R.string.InuLiquidGlassPage)))
        items.add(UItem.asShadow(null))

        items.add(UItem.asHeader(LocaleController.getString(R.string.InuMainGroupChats)))
        items.add(mkSubPageButton(CAT_CHATS, R.drawable.entiny_message_menu, LocaleController.getString(R.string.InuChatsAndMessages)))
        items.add(mkSubPageButton(CAT_MEDIA, R.drawable.entiny_phone, LocaleController.getString(R.string.InuMediaAndCalls)))
        items.add(mkSubPageButton(CAT_PROFILE_ACCOUNTS, R.drawable.entiny_profile_accounts, LocaleController.getString(R.string.InuProfileAndAccounts)))
        items.add(UItem.asShadow(null))

        items.add(UItem.asHeader(LocaleController.getString(R.string.InuMainGroupPrivacy)))
        items.add(mkSubPageButton(CAT_PRIVACY, R.drawable.entiny_privacy, LocaleController.getString(R.string.InuPrivacyAndFreedom)))
        items.add(mkSubPageButton(CAT_LOCKS, R.drawable.msg_secret, LocaleController.getString(R.string.InuToolsLocks)))
        items.add(mkSubPageButton(CAT_PRIVACY_PLUS, R.drawable.msg_permissions, LocaleController.getString(R.string.InuPrivacyPlus)))
        items.add(mkSubPageButton(CAT_DISABLED, R.drawable.entiny_ghost, LocaleController.getString(R.string.InuDisabledHub)))
        items.add(mkSubPageButton(CAT_RESTRICTED, R.drawable.entiny_ghost, LocaleController.getString(R.string.InuRestrictedFeatures)))
        items.add(UItem.asShadow(null))

        items.add(UItem.asHeader(LocaleController.getString(R.string.InuMainGroupTools)))
        items.add(mkSubPageButton(CAT_TOOLS, R.drawable.msg_customize, LocaleController.getString(R.string.InuExtraTools)))
        items.add(mkSubPageButton(CAT_ISLAMIC, R.drawable.msg_calendar2, LocaleController.getString(R.string.InuToolsIslamic)))
        items.add(mkSubPageButton(BUTTON_AI, R.drawable.entiny_ai_translation, LocaleController.getString(R.string.InuAiAndTranslator)))
        items.add(mkSubPageButton(CAT_SLOP, R.drawable.entiny_ai_slop, LocaleController.getString(R.string.InuSlopFeatures)))
        items.add(mkSubPageButton(CAT_ANNOYANCES, R.drawable.entiny_hide_clutter, LocaleController.getString(R.string.InuAnnoyances)))
        items.add(UItem.asShadow(null))

        items.add(UItem.asHeader(LocaleController.getString(R.string.InuMainGroupConnection)))
        items.add(mkSubPageButton(CAT_NETWORK, R.drawable.entiny_network_notifications, LocaleController.getString(R.string.InuNetworkAndNotifications)))
        items.add(mkSubPageButton(CAT_PROXY, R.drawable.entiny_proxy, LocaleController.getString(R.string.InuWarpHeader)))
        items.add(mkSubPageButton(CAT_NOTIFY_STYLE, R.drawable.msg_notifications, LocaleController.getString(R.string.InuNotifyStyle)))
        items.add(UItem.asShadow(null))

        items.add(UItem.asHeader(LocaleController.getString(R.string.InuMainGroupSystem)))
        items.add(mkSubPageButton(CAT_FAVORITES, R.drawable.msg_fave, LocaleController.getString(R.string.InuFavoriteSettings)))
        items.add(mkSubPageButton(CAT_SYSTEM, R.drawable.entiny_app_controls, LocaleController.getString(R.string.InuRootSystem)))
        // #if PLUGINS
        items.add(mkSubPageButton(BUTTON_PLUGINS, R.drawable.entiny_plugins, SettingsBadge.title(LocaleController.getString(R.string.InuPlugins), experimental = true)))
        // #endif
        items.add(mkSubPageButton(CAT_ABOUT, R.drawable.entiny_about, LocaleController.getString(R.string.InuAbout)))
        items.add(UItem.asShadow(null))
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        if (item.instanceOf(org.telegram.ui.Cells.SettingsSearchCell.Factory::class.java)) {
            val result = item.`object` as? ProfileActivity.SearchAdapter.SearchResult
            if (result != null) {
                result.open(parentLayout)
                searchAdapter?.addRecent(result)
            }
            return
        }
        val ctx = context ?: return
        when (item.id) {
            CAT_APPEARANCE -> presentFragment(SchemaPageActivity(Schemas.APPEARANCE))
            CAT_HOME -> presentFragment(SchemaPageActivity(Schemas.HOME))
            CAT_CHATS -> presentFragment(SchemaPageActivity(Schemas.CHATS))
            CAT_MEDIA -> presentFragment(SchemaPageActivity(Schemas.MEDIA))
            BUTTON_AI -> presentFragment(AiSettingsActivity())
            CAT_PROFILE_ACCOUNTS -> presentFragment(SchemaPageActivity(Schemas.PROFILE))
            CAT_PRIVACY -> presentFragment(SchemaPageActivity(Schemas.PRIVACY))
            CAT_TOOLS -> presentFragment(SchemaPageActivity(ToolsSchema.TOOLS))
            CAT_RESTRICTED -> presentFragment(SchemaPageActivity(Schemas.RESTRICTED))
            CAT_DISABLED -> presentFragment(SchemaPageActivity(Schemas.disabledPage()))
            CAT_NETWORK -> presentFragment(SchemaPageActivity(Schemas.NETWORK))
            CAT_SLOP -> presentFragment(SchemaPageActivity(Schemas.SLOP))
            CAT_ANNOYANCES -> presentFragment(SchemaPageActivity(Schemas.ANNOYANCES))
            CAT_SYSTEM -> presentFragment(SchemaPageActivity(Schemas.SYSTEM))
            CAT_LOCKS -> presentFragment(SchemaPageActivity(ToolsSchema.LOCKS))
            CAT_PRIVACY_PLUS -> presentFragment(SchemaPageActivity(ToolsSchema.PRIVACY_PLUS))
            CAT_ISLAMIC -> presentFragment(SchemaPageActivity(ToolsSchema.ISLAMIC))
            CAT_PROXY -> presentFragment(SchemaPageActivity(Schemas.PROXY))
            CAT_NOTIFY_STYLE -> presentFragment(SchemaPageActivity(ToolsSchema.NOTIFY))
            CAT_FAVORITES -> presentFragment(desu.inugram.ui.tools.FavoriteSettingsActivity())
            CAT_LIQUID_GLASS -> presentFragment(LiquidGlassActivity())
            BUTTON_WHATS_NEW -> presentFragment(WhatsNewActivity())
            CAT_ABOUT -> presentFragment(AdditionalSettingsActivity())
            // #if PLUGINS
            BUTTON_PLUGINS -> presentFragment(PluginsActivity())
            // #endif
        }
    }

    companion object {
        private val SAFE_MODE_BANNER = InuUtils.generateId()
        private val CAT_APPEARANCE = InuUtils.generateId()
        private val CAT_LIQUID_GLASS = InuUtils.generateId()
        private val CAT_CHATS = InuUtils.generateId()
        private val CAT_MEDIA = InuUtils.generateId()
        private val BUTTON_AI = InuUtils.generateId()
        private val CAT_PROFILE_ACCOUNTS = InuUtils.generateId()
        private val CAT_PRIVACY = InuUtils.generateId()
        private val CAT_TOOLS = InuUtils.generateId()
        private val CAT_SLOP = InuUtils.generateId()
        private val CAT_ANNOYANCES = InuUtils.generateId()
        private val CAT_RESTRICTED = InuUtils.generateId()
        private val CAT_DISABLED = InuUtils.generateId()
        private val CAT_NETWORK = InuUtils.generateId()
        private val CAT_HOME = InuUtils.generateId()
        private val CAT_SYSTEM = InuUtils.generateId()
        private val BUTTON_PLUGINS = InuUtils.generateId()
        private val CAT_ABOUT = InuUtils.generateId()
        private val CAT_LOCKS = InuUtils.generateId()
        private val CAT_PRIVACY_PLUS = InuUtils.generateId()
        private val CAT_ISLAMIC = InuUtils.generateId()
        private val CAT_PROXY = InuUtils.generateId()
        private val CAT_FAVORITES = InuUtils.generateId()
        private val CAT_NOTIFY_STYLE = InuUtils.generateId()
        private val BUTTON_WHATS_NEW = InuUtils.generateId()

        @JvmField
        val PAGE = SearchRegistry.Page(
            slug = "root",
            titleRes = R.string.InuSettings,
            iconRes = R.drawable.icon_settings_inu,
            factory = ::InuSettingsActivity,
            entries = listOf(
                SearchRegistry.Entry("ai-settings-open", R.string.InuAiAndTranslator, BUTTON_AI),
                SearchRegistry.Entry("plugins-open", R.string.InuPlugins, BUTTON_PLUGINS),
                SearchRegistry.Entry("whats-new", R.string.InuWhatsNew, BUTTON_WHATS_NEW),
            ),
        )
    }
}
