package desu.inugram

import android.content.Intent
import desu.inugram.helpers.security.ParanoiaHelper
import desu.inugram.helpers.security.PasscodeHelper
import desu.inugram.ui.BookmarksManagerActivity
import desu.inugram.ui.settings.AdditionalSettingsActivity
import desu.inugram.ui.settings.AiEditorSettingsActivity
import desu.inugram.ui.settings.AiSettingsActivity
import desu.inugram.ui.settings.AiSummarySettingsActivity
import desu.inugram.ui.settings.AiVoiceSettingsActivity
import desu.inugram.ui.settings.AntiDeletionSettingsActivity
import desu.inugram.ui.settings.BackupSettingsActivity
import desu.inugram.ui.settings.CacheManagementSettingsActivity
import desu.inugram.ui.settings.CameraSoundSettingsActivity
import desu.inugram.ui.settings.Schemas
import desu.inugram.ui.settings.ChatHeaderSettingsActivity
import desu.inugram.ui.settings.ChatMenuOrderActivity
import desu.inugram.ui.settings.DebugSettingsActivity
import desu.inugram.ui.settings.DialogsMenuOrderActivity
import desu.inugram.ui.settings.FeedExcludedChannelsSettingsActivity
import desu.inugram.ui.settings.GhostModeSettingsActivity
import desu.inugram.ui.settings.InuSettingsActivity
import desu.inugram.ui.settings.IosStyleSettingsActivity
import desu.inugram.ui.settings.Material3SettingsActivity
import desu.inugram.ui.settings.MessageDesignSettingsActivity
import desu.inugram.ui.settings.MessageMenuOrderActivity
import desu.inugram.ui.settings.DrawerMenuOrderActivity
import desu.inugram.ui.settings.PillStackSettingsActivity
import desu.inugram.ui.settings.ParanoiaActivity
import desu.inugram.ui.settings.ProfileInfoMenuOrderActivity
import desu.inugram.ui.settings.ProfileSettingsMenuOrderActivity
import desu.inugram.ui.settings.RegexFilterSettingsActivity
import desu.inugram.ui.settings.SettingsPageActivity
import desu.inugram.ui.settings.TranslatorSettingsActivity
import desu.inugram.ui.settings.AutoReactionChatsActivity
import desu.inugram.ui.settings.AutoReactMembersActivity
import desu.inugram.ui.settings.PerChatThemeActivity
import desu.inugram.ui.settings.HiddenChatsActivity
import desu.inugram.ui.settings.LockedChatsActivity
import desu.inugram.ui.settings.MassDeleteActivity
import desu.inugram.ui.settings.PrayerSettingsActivity
import desu.inugram.ui.settings.QuickRepliesActivity
import desu.inugram.ui.settings.WeatherLocationActivity
import desu.inugram.ui.settings.fonts.FontStackActivity
import desu.inugram.ui.settings.fonts.FontsSettingsActivity
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.LaunchActivity
import org.telegram.ui.ProfileActivity
import java.lang.ref.WeakReference

object SearchRegistry {
    // entiny: aliases are retired slugs that still resolve to this target, so old tg://entinySettings links keep working
    data class Entry(
        val slug: String,
        val titleRes: Int = 0,
        val itemId: Int = -1,
        val aliases: List<String> = emptyList(),
        val visible: (() -> Boolean)? = null,
    )

    data class Page(
        val slug: String,
        val titleRes: Int,
        val iconRes: Int,
        val factory: () -> SettingsPageActivity,
        val entries: List<Entry> = emptyList(),
        val aliases: List<String> = emptyList(),
        val autoCollect: Boolean = true,
        val parentTitleRes: Int = 0,
    )

    private val pages: List<Page> by lazy {
        listOf(
            AdditionalSettingsActivity.PAGE,
            desu.inugram.ui.spoof.DeviceSpoofSettingsActivity.PAGE,
            CacheManagementSettingsActivity.PAGE,
            InuSettingsActivity.PAGE,
            Schemas.APPEARANCE.page,
            ChatHeaderSettingsActivity.PAGE,
            IosStyleSettingsActivity.PAGE,
            Material3SettingsActivity.PAGE,
            MessageDesignSettingsActivity.PAGE,
            DrawerMenuOrderActivity.PAGE,
            FontsSettingsActivity.PAGE,
            FontStackActivity.PAGE,
            Schemas.DIALOGS.page,
            Schemas.BOTTOM_TABS.page,
            Schemas.CHATS.page,
            Schemas.CHATS_INPUT.page,
            Schemas.FORWARD_PRO.page,
            Schemas.CHATS_NAV.page,
            Schemas.CHATS_LOOK.page,
            Schemas.CHATS_LINKS.page,
            Schemas.CHATS_SAFETY.page,
            Schemas.MEDIA.page,
            Schemas.PRIVACY.page,
            Schemas.CHAT_HELPERS.page,
            Schemas.PRIVACY_LOCKS.page,
            desu.inugram.ui.settings.ToolsSchema.TOOLS.page,
            desu.inugram.ui.settings.ToolsSchema.LOCKS.page,
            desu.inugram.ui.settings.ToolsSchema.PRIVACY_PLUS.page,
            desu.inugram.ui.settings.ToolsSchema.PRODUCTIVITY.page,
            desu.inugram.ui.settings.ToolsSchema.ISLAMIC.page,
            desu.inugram.ui.settings.ToolsSchema.ADMIN.page,
            desu.inugram.ui.settings.ToolsSchema.INTERFACE.page,
            desu.inugram.ui.settings.ToolsSchema.NOTIFY.page,
            Schemas.RESTRICTED.page,
            Schemas.NETWORK.page,
            Schemas.PROXY.page,
            Schemas.NEW_UPSTREAM.page,
            Schemas.PROFILE.page,
            Schemas.HOME.page,
            Schemas.SYSTEM.page,
            CameraSoundSettingsActivity.PAGE,
            AiSettingsActivity.PAGE,
            AiVoiceSettingsActivity.PAGE,
            AiEditorSettingsActivity.PAGE,
            AiSummarySettingsActivity.PAGE,
            Schemas.SLOP.page,
            Schemas.ANNOYANCES.page,
            GhostModeSettingsActivity.PAGE,
            PillStackSettingsActivity.PAGE,
            BookmarksManagerActivity.PAGE,
            WeatherLocationActivity.PAGE,
            PrayerSettingsActivity.PAGE,
            LockedChatsActivity.PAGE,
            HiddenChatsActivity.PAGE,
            AutoReactionChatsActivity.PAGE,
            AutoReactMembersActivity.PAGE,
            PerChatThemeActivity.PAGE,
            MassDeleteActivity.PAGE,
            QuickRepliesActivity.PAGE,
            AntiDeletionSettingsActivity.PAGE,
            RegexFilterSettingsActivity.PAGE,
            TranslatorSettingsActivity.PAGE,
            ParanoiaActivity.PAGE,
            DialogsMenuOrderActivity.PAGE,
            FeedExcludedChannelsSettingsActivity.PAGE,
            ChatMenuOrderActivity.PAGE,
            MessageMenuOrderActivity.PAGE,
            ProfileInfoMenuOrderActivity.PAGE,
            ProfileSettingsMenuOrderActivity.PAGE,
            BackupSettingsActivity.PAGE,
        )
    }

    private data class Target(val page: Page, val entry: Entry?)

    private val targetBySlug: Map<String, Target> by lazy {
        buildMap {
            for (page in pages) {
                fun add(slug: String, target: Target) {
                    // entiny: a duplicate keeps the first page and is logged; throwing here took the whole settings screen down after merges
                    if (slug.isBlank()) { org.telegram.messenger.FileLog.e("SearchRegistry: empty slug for '${page.slug}'"); return }
                    if (containsKey(slug)) { org.telegram.messenger.FileLog.e("SearchRegistry: duplicate slug '$slug' in '${page.slug}'"); return }
                    put(slug, target)
                }
                add(page.slug, Target(page, null))
                for (alias in page.aliases) add(alias, Target(page, null))
                for (entry in page.entries) {
                    add(entry.slug, Target(page, entry))
                    for (alias in entry.aliases) add(alias, Target(page, entry))
                }
            }
        }
    }

    fun verifySlugs() {
        targetBySlug
    }

    private val slugByItemId: Map<Int, String> by lazy {
        buildMap {
            for (page in pages) for (entry in page.entries) {
                if (entry.itemId != -1) putIfAbsent(entry.itemId, entry.slug)
            }
        }
    }

    // entiny: collected (auto-discovered) targets, populated lazily during settings search
    private val collectedTargets: MutableMap<String, Target> = mutableMapOf()
    private val collectedItemIdToSlug: MutableMap<Int, String> = mutableMapOf()

    fun deepLinkForItemId(itemId: Int): String? =
        (slugByItemId[itemId] ?: collectedItemIdToSlug[itemId])?.let { linkFor(it) }

    private fun settingsHost(): String {
        val name = desu.inugram.helpers.identity.DevIdentity.updatesChannel()
        return if (name.isEmpty()) "settings" else name + "Settings"
    }

    private fun linkFor(slug: String): String {
        val host = settingsHost()
        return if (InuConfig.SETTINGS_WEB_LINKS.value) "https://t.me/$host/$slug" else "tg://$host/$slug"
    }

    private val builtResults = ArrayList<WeakReference<ProfileActivity.SearchAdapter.SearchResult>>()

    // entiny: open settings screens keep their search results, so rewrite the links when the toggle changes
    fun refreshLinks() {
        for (ref in builtResults) {
            val result = ref.get() ?: continue
            result.link = linkFor(result.link.substringAfterLast('/'))
        }
    }

    @JvmStatic
    fun extendSearchArray(
        stock: Array<ProfileActivity.SearchAdapter.SearchResult>,
        f: BaseFragment,
    ): Array<ProfileActivity.SearchAdapter.SearchResult> {
        if (ParanoiaHelper.shouldHideSettings()) return stock
        val extra = ArrayList<ProfileActivity.SearchAdapter.SearchResult>()
        for (page in pages) {
            val pageTitle = LocaleController.getString(page.titleRes)
            val parent = "${LocaleController.getString(R.string.InuSettings)} → $pageTitle"
            extra.add(
                ProfileActivity.SearchAdapter.SearchResult(
                    guidFor(page.slug),
                    pageTitle,
                    LocaleController.getString(R.string.InuSettings),
                    page.iconRes,
                ) { f.presentFragment(page.factory()) }.withLink(linkFor(page.slug))
            )
            for (entry in page.entries) {
                if (entry.visible?.invoke() == false) continue
                extra.add(
                    ProfileActivity.SearchAdapter.SearchResult(
                        guidFor(entry.slug),
                        LocaleController.getString(entry.titleRes),
                        parent,
                        page.iconRes,
                    ) {
                        f.presentFragment(page.factory().withHighlight(entry.itemId))
                    }.withLink(linkFor(entry.slug))
                )
            }
            if (page.autoCollect) {
                val collected = try {
                    page.factory().collectSearchEntries()
                } catch (t: Throwable) {
                    emptyList<UItem>()
                }
                val seenIds = page.entries.mapTo(HashSet()) { it.itemId }
                for (item in collected) {
                    val id = item.id
                    if (id <= 0 || id in seenIds) continue
                    val text = item.text?.toString()?.trim().orEmpty()
                    if (text.isEmpty()) continue
                    val slug = "${page.slug}--$id"
                    if (targetBySlug.containsKey(slug)) continue
                    seenIds.add(id)
                    val synthetic = Entry(slug, itemId = id)
                    collectedTargets[slug] = Target(page, synthetic)
                    collectedItemIdToSlug[id] = slug
                    extra.add(
                        ProfileActivity.SearchAdapter.SearchResult(
                            guidFor(slug),
                            text,
                            parent,
                            page.iconRes,
                        ) {
                            f.presentFragment(page.factory().withHighlight(id))
                        }.withLink(linkFor(slug))
                    )
                }
            }
        }
        builtResults.removeAll { it.get() == null }
        extra.mapTo(builtResults) { WeakReference(it) }
        return stock + extra.toTypedArray()
    }

    @JvmStatic
    fun tryHandleDeepLink(activity: LaunchActivity, intent: Intent?): Boolean {
        if (ParanoiaHelper.shouldHideSettings()) return false
        val uri = intent?.data ?: return false
        val web = uri.scheme == "https" || uri.scheme == "http"
        if (!web && uri.scheme != "tg") return false
        // entiny: match host and legacy {inu,entiny} segments case-insensitively while preserving trailing slug
        val segs = when {
            web -> {
                if (uri.host != "t.me" && uri.host != "telegram.me") return false
                val path = uri.pathSegments
                val first = path.firstOrNull()
                if (!first.equals(settingsHost(), ignoreCase = true) && !first.equals("entinySettings", ignoreCase = true) && !first.equals("settings", ignoreCase = true)) return false
                // entiny: a bare number is a post of the settings channel, leave it to telegram
                path.drop(1).takeIf { it.lastOrNull()?.all(Char::isDigit) == false } ?: return false
            }

            uri.host.equals(settingsHost(), ignoreCase = true) || uri.host.equals("entinySettings", ignoreCase = true) || uri.host.equals("settings", ignoreCase = true) -> uri.pathSegments
            uri.host == null -> uri.schemeSpecificPart?.removePrefix("//")?.let { ssp ->
                when {
                    ssp.startsWith(settingsHost() + "/", ignoreCase = true) -> ssp.substring(settingsHost().length + 1).split('/')
                    ssp.startsWith("entinySettings/", ignoreCase = true) -> ssp.substring("entinySettings/".length).split('/')
                    ssp.startsWith("settings/", ignoreCase = true) -> ssp.substring("settings/".length).split('/')
                    else -> null
                }
            } ?: return false

            else -> return false
        }
        when (segs.size) {
            1 -> {}
            2 -> if (!segs[0].equals("inu", ignoreCase = true) && !segs[0].equals("entiny", ignoreCase = true)) return false
            else -> return false
        }
        val target = targetBySlug[segs.last()] ?: collectedTargets[segs.last()]
        // entiny: the passcode link is refused while the app is locked, stock keeps it and replays it after unlock
        if (target == null && segs.last() == PasscodeHelper.getSettingsKey()) return false
        if (target == null || target.entry?.visible?.invoke() == false) {
            BulletinFactory.global().createSimpleBulletin(R.raw.info, LocaleController.getString(R.string.InuSettingNotFound)).show()
            return true
        }
        val fragment = target.page.factory()
        target.entry?.let { fragment.withHighlight(it.itemId) }
        activity.actionBarLayout.presentFragment(fragment)
        return true
    }

    // entiny: the favourites page lists settings by slug and opens them the same way a settings link does
    fun favouriteCandidates(): List<Pair<String, Int>> = targetBySlug.entries
        .filter { (_, t) -> (t.entry?.titleRes ?: t.page.titleRes) != 0 }
        .map { (slug, t) -> slug to (t.entry?.titleRes ?: t.page.titleRes) }
        .distinctBy { it.first }

    fun titleFor(slug: String): Int = (targetBySlug[slug] ?: collectedTargets[slug])?.let { it.entry?.titleRes ?: it.page.titleRes } ?: 0

    fun open(fragment: org.telegram.ui.ActionBar.BaseFragment, slug: String): Boolean {
        val target = targetBySlug[slug] ?: collectedTargets[slug] ?: return false
        if (target.entry?.visible?.invoke() == false) return false
        val page = target.page.factory()
        target.entry?.let { page.withHighlight(it.itemId) }
        fragment.presentFragment(page)
        return true
    }

    // entiny: set high bit to avoid collision with stock guid range (<1000)
    private fun guidFor(slug: String): Int = 0x10000000 or (slug.hashCode() and 0x00FFFFFF)
}
