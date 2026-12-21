/*

 This is the source code of exteraGram for Android.

 We do not and cannot prevent the use of our code,
 but be respectful and credit the original author.

 Copyright @exteraGram, 2022-2026

 Licensed under the GNU GPL v. 3 or later, with the additional terms
 in ADDITIONAL_TERMS.md at the root of the repository.

*/

package com.exteragram.messenger.plugins.catalog.ui

import android.content.DialogInterface
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.exteragram.messenger.plugins.catalog.GitPluginRepository
import com.exteragram.messenger.plugins.catalog.PluginCatalogController
import com.exteragram.messenger.plugins.catalog.PluginRepositoryLinks
import com.exteragram.messenger.plugins.catalog.db.PluginRepositoryEntity
import com.exteragram.messenger.utils.ui.AddButtonDrawable
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.ChatObject
import org.telegram.messenger.LocaleController
import org.telegram.messenger.LocaleController.getString
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R
import org.telegram.messenger.browser.Browser
import org.telegram.tgnet.TLRPC
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.SimpleActionBarMenu
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.ChatActivity
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.FlickerLoadingView
import org.telegram.ui.Components.ItemOptions
import org.telegram.ui.Components.LayoutHelper
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter
import org.telegram.ui.DialogsActivity
import org.telegram.ui.MirrlyBaseSettingsFragment
import org.telegram.ui.MirrlyUiKit

class PluginRepositoriesActivity : MirrlyBaseSettingsFragment(), NotificationCenter.NotificationCenterDelegate {
    private var addDrawable: AddButtonDrawable? = null
    private var repositories: List<PluginRepositoryEntity> = emptyList()
    private var loaded = false
    private val syncRequested = HashSet<Long>()

    private val controller: PluginCatalogController
        get() = PluginCatalogController.getInstance(currentAccount)

    override fun getScreenTitle(): CharSequence = getString(R.string.PluginCatalog)

    override fun shouldForceActionBarTitle(): Boolean = false

    override fun setupMenu(menu: SimpleActionBarMenu) {
        menu.addItem(MENU_ADD_ID, R.drawable.msg_add)
    }

    override fun onMenuItemClick(id: Int) {
        if (id == MENU_ADD_ID) {
            val anchor: View = simpleActionBar?.menu ?: return
            showAddOptions(anchor, useListScrim = false)
        }
    }

    override fun onFragmentCreate(): Boolean {
        notificationCenter.addObserver(this, NotificationCenter.pluginCatalogUpdated)
        controller.refreshFolderRepositories(false)
        reloadRepositories()
        return super.onFragmentCreate()
    }

    override fun onFragmentDestroy() {
        notificationCenter.removeObserver(this, NotificationCenter.pluginCatalogUpdated)
        super.onFragmentDestroy()
    }

    override fun didReceivedNotification(id: Int, account: Int, vararg args: Any?) {
        if (id == NotificationCenter.pluginCatalogUpdated) {
            val repositoryId = args.getOrNull(0) as? Long ?: return
            if (repositoryId == PluginCatalogController.ALL_REPOSITORIES) {
                reloadRepositories()
            } else if (repositories.any { it.repositoryId == repositoryId }) {
                updateList()
            }
        }
    }

    private fun reloadRepositories() {
        controller.loadRepositories { result ->
            repositories = result
            loaded = true
            for (repository in result) {
                if (syncRequested.add(repository.repositoryId)) {
                    controller.syncRepository(
                        repository.repositoryId,
                        force = false,
                        loadMetadata = false
                    )
                }
            }
            updateList()
        }
    }

    private fun updateList() {
        if (fragmentView != null) {
            listView.adapter.update(true)
            refreshHeroSubtitles(buildHeroSubtitles(), true)
        }
    }

    private fun buildHeroSubtitles(): Array<CharSequence> {
        val totalPlugins = repositories.sumOf { it.pluginsCount }
        val repoCountText = LocaleController.formatPluralString("PluginCatalogPlugins", totalPlugins)
        return arrayOf(repoCountText)
    }

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter) {
        val folderRepositories = repositories.filter {
            it.source == PluginRepositoryEntity.SOURCE_FOLDER && (it.syncedAt == 0L || it.pluginsCount > 0)
        }.sortedByDescending { it.pluginsCount }
        val userRepositories = repositories
            .filter { it.source == PluginRepositoryEntity.SOURCE_USER }
            .sortedByDescending { it.pluginsCount }

        items.add(
            MirrlyUiKit.HeroCardView.Factory.of(
                ID_HERO,
                MirrlyUiKit.HeroSpec(
                    MirrlyUiKit.HeroSpec.MODE_LOTTIE,
                    R.raw.utyan_private,
                    false,
                    getScreenTitle(),
                    buildHeroSubtitles(),
                    getScreenTitle()
                )
            )
        )

        if (folderRepositories.isNotEmpty() || !loaded || controller.isResolvingFolder()) {
            items.add(UItem.asHeader(getString(R.string.PluginCatalogVerified)))
            if (folderRepositories.isEmpty()) {
                for (i in 0 until 3) {
                    items.add(UItem.asFlicker(FLICKER_ID_START + i, FlickerLoadingView.USERS_TYPE))
                }
            } else {
                folderRepositories.forEach { items.add(CatalogRepositoryCell.Factory.of(it, getSubtitle(it))) }
            }
            items.add(UItem.asShadow())
        }

        items.add(UItem.asHeader(getString(R.string.PluginCatalogYourRepositories)))
        userRepositories.forEach { items.add(CatalogRepositoryCell.Factory.of(it, getSubtitle(it))) }
        items.add(UItem.asButton(ADD_REPOSITORY_ID, getAddDrawable(), getString(R.string.PluginCatalogAddRepository)).accent())
        items.add(UItem.asShadow(AndroidUtilities.replaceTags(getString(R.string.PluginCatalogRepositoriesInfo))))
    }

    private fun getSubtitle(repository: PluginRepositoryEntity): CharSequence = when {
        repository.syncedAt != 0L -> LocaleController.formatPluralString("PluginCatalogPlugins", repository.pluginsCount)
        controller.isSyncing(repository.repositoryId) -> getString(R.string.PluginCatalogUpdating)
        else -> getString(R.string.PluginCatalogNotLoaded)
    }

    private fun getAddDrawable(): AddButtonDrawable {
        val drawable = addDrawable ?: AddButtonDrawable(context).also {
            it.translateX = dp(4f).toFloat()
            addDrawable = it
        }
        drawable.updateColors(resourceProvider)
        return drawable
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        if (item.id == ADD_REPOSITORY_ID) {
            showAddOptions(view, useListScrim = true)
            return
        }
        val repository = item.`object` as? PluginRepositoryEntity ?: return
        presentFragment(PluginCatalogActivity(repository.repositoryId))
    }

    override fun onLongClick(item: UItem, view: View, position: Int, x: Float, y: Float): Boolean {
        val repository = item.`object` as? PluginRepositoryEntity ?: return false
        ItemOptions.makeOptions(this, view).apply {
            val url = repository.url
            if (url == null) {
                add(R.drawable.msg_channel, getString(R.string.OpenChannel2)) {
                    presentFragment(ChatActivity.of(-repository.repositoryId))
                }
            } else {
                GitPluginRepository.getWebUrl(url, repository.homepage)?.let { webUrl ->
                    add(R.drawable.msg_openin, getString(R.string.PluginCatalogOpenRepository)) {
                        Browser.openUrl(parentActivity, webUrl)
                    }
                }
            }
            val username = messagesController.getChat(repository.repositoryId)?.let { ChatObject.getPublicUsername(it) } ?: repository.username
            val link = PluginRepositoryLinks.build(repository, username)
            if (link != null) {
                add(R.drawable.msg_share, getString(R.string.ShareLink)) { shareRepositoryLink(link) }
                add(R.drawable.msg_copy, getString(R.string.CopyLink)) {
                    if (AndroidUtilities.addToClipboard(link)) {
                        BulletinFactory.of(this@PluginRepositoriesActivity).createCopyBulletin(getString(R.string.LinkCopied)).show()
                    }
                }
            }
            if (repository.source == PluginRepositoryEntity.SOURCE_USER) {
                add(R.drawable.msg_delete, getString(R.string.PluginCatalogRemoveRepository), true) {
                    removeRepository(repository)
                }
            }
            setScrimViewBackground(listView.getClipBackground(view))
            setGravity(if (LocaleController.isRTL) Gravity.LEFT else Gravity.RIGHT)
            setBlur(true)
            show()
        }
        return true
    }

    private fun shareRepositoryLink(link: String) {
        MirrlyUiKit.showShareLinkAlert(
            this,
            link,
            R.string.PluginRepositoryLinkToSavedMessages,
            R.string.PluginRepositoryLinkToUser,
            R.string.PluginRepositoryLinkToChats
        )
    }

    private fun showAddOptions(anchor: View, useListScrim: Boolean) {
        ItemOptions.makeOptions(this, anchor).apply {
            add(R.drawable.msg_channel, getString(R.string.ChooseChannel)) { openChannelPicker() }
            add(R.drawable.msg_link2, getString(R.string.PluginCatalogEnterLink)) {
                showLinkSheet(getString(R.string.PluginCatalogEnterLink), getString(R.string.PluginCatalogLinkHint)) { input ->
                    parseUsername(input)?.also(::resolveAndAdd)
                }
            }
            add(R.drawable.mirrly_about_source, getString(R.string.PluginCatalogGitRepository)) {
                showLinkSheet(getString(R.string.PluginCatalogGitRepository), getString(R.string.PluginCatalogGitLinkHint)) { input ->
                    GitPluginRepository.normalizeUrl(input)?.also(::addGitRepository)
                }
            }
            if (useListScrim) {
                setScrimViewBackground(listView.getClipBackground(anchor))
            }
            setGravity(if (LocaleController.isRTL) Gravity.LEFT else Gravity.RIGHT)
            setBlur(true)
            show()
        }
    }

    private fun openChannelPicker() {
        val args = Bundle().apply {
            putBoolean("onlySelect", true)
            putBoolean("checkCanWrite", false)
            putBoolean("searchGlobalChannels", true)
            putInt("dialogsType", DialogsActivity.DIALOGS_TYPE_CHANNELS_ONLY)
        }
        val fragment = DialogsActivity(args)
        fragment.setDelegate { dialogsFragment, dids, _, _, _, _, _, _ ->
            val chat: TLRPC.Chat? = dids.firstOrNull()?.let { messagesController.getChat(-it.dialogId) }
            dialogsFragment.finishFragment()
            if (chat != null) {
                addRepository(chat)
            }
            true
        }
        presentFragment(fragment)
    }

    private fun showLinkSheet(subtitle: String, hint: String, onSubmit: (String?) -> String?) {
        val context = parentActivity ?: return
        val scaffold = MirrlyUiKit.createSheetScaffold(
            context,
            resourceProvider,
            R.drawable.msg_link2,
            getString(R.string.PluginCatalogAddRepository),
            subtitle,
            true
        )
        val inputCard = FrameLayout(context).apply {
            setPadding(dp(14f), dp(4f), dp(14f), dp(4f))
            background = MirrlyUiKit.createTintedSurfaceDrawable(
                14,
                Theme.getColor(Theme.key_windowBackgroundGray, resourceProvider),
                Theme.multAlpha(Theme.getColor(Theme.key_divider, resourceProvider), 0.55f),
                resourceProvider,
                false
            )
        }
        val editText = MirrlyUiKit.createSheetInput(context, resourceProvider, hint, null, 256, true)
        inputCard.addView(editText, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 42f))
        scaffold.body.addView(inputCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 18f, 4f, 18f, 14f))

        val submitBtn = MirrlyUiKit.createFlickerButton(context, resourceProvider, true).apply {
            setText(getString(R.string.Add), false)
        }
        val submitAction = {
            if (onSubmit(editText.text?.toString()) == null) {
                AndroidUtilities.shakeView(inputCard)
            } else {
                scaffold.sheet.dismiss()
            }
        }
        submitBtn.setOnClickListener { submitAction() }
        editText.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                submitAction()
                true
            } else {
                false
            }
        }
        scaffold.body.addView(submitBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48, 18f, 0f, 18f, 0f))

        val infoText = TextView(context).apply {
            text = AndroidUtilities.replaceTags(getString(R.string.PluginCatalogRepositoriesInfo))
            textSize = 12.5f
            setTextColor(Theme.getColor(Theme.key_dialogTextGray3, resourceProvider))
            gravity = if (LocaleController.isRTL) Gravity.RIGHT else Gravity.LEFT
            setPadding(dp(20f), dp(12f), dp(20f), 0)
        }
        scaffold.body.addView(infoText, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT))

        scaffold.sheet.setOnDismissListener(DialogInterface.OnDismissListener { AndroidUtilities.hideKeyboard(editText) })
        scaffold.sheet.setOnShowListener {
            editText.requestFocus()
            AndroidUtilities.showKeyboard(editText)
        }
        showDialog(scaffold.sheet)
    }

    private fun resolveAndAdd(username: String) {
        val context = parentActivity ?: return
        val progressDialog = AlertDialog(context, AlertDialog.ALERT_TYPE_SPINNER)
        progressDialog.showDelayed(300)
        messagesController.userNameResolver.resolve(username) { peerId: Long? ->
            progressDialog.dismiss()
            if (fragmentView == null) {
                return@resolve
            }
            val chat = if (peerId != null && peerId < 0) messagesController.getChat(-peerId) else null
            if (chat == null || !ChatObject.isChannel(chat)) {
                BulletinFactory.of(this).createSimpleBulletin(R.raw.error, getString(R.string.PluginCatalogChannelNotFound)).show()
            } else {
                addRepository(chat)
            }
        }
    }

    private fun removeRepository(repository: PluginRepositoryEntity) {
        val chat = messagesController.getChat(repository.repositoryId)
        controller.removeRepository(repository.repositoryId)
        val title = chat?.title ?: repository.title ?: repository.username ?: ""
        val text = LocaleController.formatString(R.string.PluginCatalogRepositoryRemoved, title)
        val bulletinFactory = BulletinFactory.of(this)
        val url = repository.url
        val bulletin = if (url != null) {
            bulletinFactory.createSimpleBulletin(R.raw.ic_delete, text, getString(R.string.Undo)) {
                PluginRepositoryLinks.addGit(this, url) { added -> syncRequested.add(added.repositoryId) }
            }
        } else if (chat != null) {
            bulletinFactory.createSimpleBulletin(R.raw.ic_delete, text, getString(R.string.Undo)) {
                controller.addRepository(chat) { added ->
                    if (added) {
                        syncRequested.add(chat.id)
                        controller.syncRepository(chat.id, force = true, loadMetadata = false)
                    }
                }
            }
        } else {
            bulletinFactory.createSimpleBulletin(R.raw.ic_delete, text)
        }
        bulletin.show()
    }

    private fun addGitRepository(url: String) {
        PluginRepositoryLinks.addGit(this, url) { repository ->
            syncRequested.add(repository.repositoryId)
            BulletinFactory.of(this).createSimpleBulletin(
                R.raw.contact_check,
                LocaleController.formatString(R.string.PluginCatalogRepositoryAdded, repository.title ?: url),
            ).show()
        }
    }

    private fun addRepository(chat: TLRPC.Chat) {
        controller.addRepository(chat) { added ->
            if (fragmentView == null) {
                return@addRepository
            }
            if (added) {
                syncRequested.add(chat.id)
                controller.syncRepository(chat.id, force = true, loadMetadata = false)
                BulletinFactory.of(this).createSimpleBulletin(
                    R.raw.contact_check,
                    LocaleController.formatString(R.string.PluginCatalogRepositoryAdded, chat.title),
                ).show()
            } else {
                BulletinFactory.of(this).createSimpleBulletin(R.raw.error, getString(R.string.PluginCatalogRepositoryExists)).show()
            }
        }
    }

    private fun parseUsername(input: String?): String? {
        var value = input?.trim() ?: return null
        value = value.removePrefix("https://").removePrefix("http://")
        for (host in listOf("t.me/", "telegram.me/", "telegram.dog/")) {
            if (value.startsWith(host, ignoreCase = true)) {
                value = value.substring(host.length)
                break
            }
        }
        value = value.removePrefix("@").substringBefore('/').substringBefore('?')
        return value.takeIf { USERNAME_PATTERN.matches(it) }
    }

    companion object {
        private const val ID_HERO = 1
        private const val MENU_ADD_ID = 10
        private const val ADD_REPOSITORY_ID = 20
        private const val FLICKER_ID_START = 100
        private val USERNAME_PATTERN = Regex("^[a-zA-Z][a-zA-Z0-9_]{3,31}$")
    }
}
