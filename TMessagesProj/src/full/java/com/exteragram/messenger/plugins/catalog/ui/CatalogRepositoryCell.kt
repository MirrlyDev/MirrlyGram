/*

 This is the source code of exteraGram for Android.

 We do not and cannot prevent the use of our code,
 but be respectful and credit the original author.

 Copyright @exteraGram, 2022-2026

 Licensed under the GNU GPL v. 3 or later, with the additional terms
 in ADDITIONAL_TERMS.md at the root of the repository.

*/

package com.exteragram.messenger.plugins.catalog.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.recyclerview.widget.RecyclerView
import com.exteragram.messenger.badges.BadgesController
import com.exteragram.messenger.plugins.catalog.db.PluginRepositoryEntity
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.Emoji
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessagesController
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R
import org.telegram.tgnet.TLRPC
import org.telegram.ui.ActionBar.SimpleTextView
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.AnimatedEmojiDrawable
import org.telegram.ui.Components.AvatarDrawable
import org.telegram.ui.Components.BackupImageView
import org.telegram.ui.Components.IconBackgroundColors
import org.telegram.ui.Components.LayoutHelper
import org.telegram.ui.Components.RecyclerListView
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter
import org.telegram.ui.Components.UniversalRecyclerView
import org.telegram.ui.SettingsActivity

@SuppressLint("ViewConstructor")
class CatalogRepositoryCell(
    context: Context,
    private val currentAccount: Int,
    private val resourcesProvider: Theme.ResourcesProvider?,
) : FrameLayout(context), NotificationCenter.NotificationCenterDelegate, Theme.Colorable {

    private val avatarDrawable = AvatarDrawable()
    private val avatarView = BackupImageView(context)
    private val gitBadgeBg = SettingsActivity.SettingCell.Background().apply {
        setColor(IconBackgroundColors.BLUE_DEEP.top, IconBackgroundColors.BLUE_DEEP.bottom)
    }
    private val gitIconWrap = FrameLayout(context).apply {
        background = gitBadgeBg
        visibility = GONE
    }
    private val gitIconView = ImageView(context).apply {
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        setImageResource(R.drawable.mirrly_about_source)
        colorFilter = PorterDuffColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN)
    }
    private val titleView = SimpleTextView(context).apply {
        setTextSize(16)
        setTypeface(AndroidUtilities.bold())
        setGravity(if (LocaleController.isRTL) Gravity.RIGHT else Gravity.LEFT)
        setDrawablePadding(dp(4f))
        setEllipsizeByGradient(true)
    }
    private val subtitleView = SimpleTextView(context).apply {
        setTextSize(13)
        setGravity(if (LocaleController.isRTL) Gravity.RIGHT else Gravity.LEFT)
        setEllipsizeByGradient(true)
    }
    private val chevronView = ImageView(context).apply {
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        setImageResource(R.drawable.mirrly_chevron_down)
        rotation = if (LocaleController.isRTL) 90f else -90f
        alpha = 0.55f
    }
    private val badge = AnimatedEmojiDrawable.SwapAnimatedEmojiDrawable(titleView, dp(18f))
    private var needDivider = false
    private var boundRepoId: Long = 0L

    init {
        layoutParams = RecyclerView.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        setWillNotDraw(false)
        gitIconWrap.addView(gitIconView, LayoutHelper.createFrame(22, 22, Gravity.CENTER))

        val isRtl = LocaleController.isRTL
        val startGravity = (if (isRtl) Gravity.RIGHT else Gravity.LEFT) or Gravity.TOP
        val centerEndGravity = (if (isRtl) Gravity.LEFT else Gravity.RIGHT) or Gravity.CENTER_VERTICAL
        val padStart = H_PADDING
        val textStart = TEXT_START
        val textEnd = TEXT_END

        addView(
            avatarView,
            LayoutHelper.createFrame(
                AVATAR_SIZE,
                AVATAR_SIZE.toFloat(),
                startGravity,
                if (isRtl) 0f else padStart,
                V_PADDING,
                if (isRtl) padStart else 0f,
                0f
            )
        )
        addView(
            gitIconWrap,
            LayoutHelper.createFrame(
                AVATAR_SIZE,
                AVATAR_SIZE.toFloat(),
                startGravity,
                if (isRtl) 0f else padStart,
                V_PADDING,
                if (isRtl) padStart else 0f,
                0f
            )
        )
        addView(
            titleView,
            LayoutHelper.createFrame(
                LayoutHelper.MATCH_PARENT,
                21f,
                startGravity,
                if (isRtl) textEnd else textStart,
                V_PADDING - 1f,
                if (isRtl) textStart else textEnd,
                0f
            )
        )
        addView(
            subtitleView,
            LayoutHelper.createFrame(
                LayoutHelper.MATCH_PARENT,
                19f,
                startGravity,
                if (isRtl) textEnd else textStart,
                V_PADDING + AVATAR_SIZE - 19f,
                if (isRtl) textStart else textEnd,
                0f
            )
        )
        addView(
            chevronView,
            LayoutHelper.createFrame(
                18,
                18f,
                centerEndGravity,
                if (isRtl) padStart else 0f,
                0f,
                if (isRtl) 0f else padStart,
                0f
            )
        )
        updateColors()
    }

    fun set(repository: PluginRepositoryEntity, subtitle: CharSequence, divider: Boolean) {
        val chat = MessagesController.getInstance(currentAccount).getChat(repository.repositoryId)
        val useGitBadge = chat == null && repository.isGit
        avatarView.setRoundRadius(dp(12f))
        if (useGitBadge) {
            avatarView.visibility = GONE
            gitIconWrap.visibility = VISIBLE
        } else {
            gitIconWrap.visibility = GONE
            avatarView.visibility = VISIBLE
            if (chat != null) {
                avatarDrawable.setInfo(currentAccount, chat)
                avatarView.setForUserOrChat(chat, avatarDrawable)
            } else {
                avatarDrawable.setInfo(repository.repositoryId, repository.title, null)
                avatarView.setImageDrawable(avatarDrawable)
            }
        }

        val displayTitle = chat?.title ?: repository.title ?: repository.username ?: ""
        titleView.setText(Emoji.replaceEmoji(displayTitle, titleView.paint.fontMetricsInt, false))
        val badgeDocumentId = if (chat != null) {
            BadgesController.getBadge(chat)?.documentId
        } else {
            BadgesController.TRUSTED_BADGE.documentId.takeIf { BadgesController.isTrusted(repository.repositoryId) }
        }
        if (badgeDocumentId != null) {
            badge.set(badgeDocumentId, boundRepoId == repository.repositoryId)
            badge.color = Theme.getColor(Theme.key_chats_verifiedBackground, resourcesProvider)
            titleView.setRightDrawable(badge)
        } else {
            badge.set(null as TLRPC.Document?, false)
            titleView.setRightDrawable(null)
        }
        boundRepoId = repository.repositoryId
        subtitleView.setText(subtitle)
        needDivider = divider
        invalidate()
    }

    override fun updateColors() {
        titleView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourcesProvider))
        subtitleView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, resourcesProvider))
        chevronView.colorFilter = PorterDuffColorFilter(
            Theme.getColor(Theme.key_windowBackgroundWhiteGrayIcon, resourcesProvider),
            PorterDuff.Mode.SRC_IN
        )
        badge.color = Theme.getColor(Theme.key_chats_verifiedBackground, resourcesProvider)
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(
            MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(dp(AVATAR_SIZE + V_PADDING * 2) + if (needDivider) 1 else 0, MeasureSpec.EXACTLY)
        )
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        badge.attach()
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.emojiLoaded)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        badge.detach()
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.emojiLoaded)
    }

    override fun didReceivedNotification(id: Int, account: Int, vararg args: Any?) {
        if (id == NotificationCenter.emojiLoaded) {
            titleView.invalidate()
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (needDivider) {
            val left = if (LocaleController.isRTL) 0f else dp(TEXT_START).toFloat()
            val right = measuredWidth - if (LocaleController.isRTL) dp(TEXT_START).toFloat() else 0f
            canvas.drawLine(
                left,
                measuredHeight - 1f,
                right,
                measuredHeight - 1f,
                Theme.getThemePaint(Theme.key_paint_divider, resourcesProvider)
            )
        }
    }

    companion object {
        private const val AVATAR_SIZE = 40
        private const val H_PADDING = 16f
        private const val V_PADDING = 12f
        private const val TEXT_START = 70f
        private const val TEXT_END = 42f
    }

    class Factory : UItem.UItemFactory<CatalogRepositoryCell>() {
        override fun createView(
            context: Context,
            listView: RecyclerListView,
            currentAccount: Int,
            classGuid: Int,
            resourcesProvider: Theme.ResourcesProvider?,
        ): CatalogRepositoryCell = CatalogRepositoryCell(context, currentAccount, resourcesProvider)

        override fun bindView(
            view: View,
            item: UItem,
            divider: Boolean,
            adapter: UniversalAdapter,
            listView: UniversalRecyclerView,
        ) {
            val repository = item.`object` as? PluginRepositoryEntity ?: return
            (view as? CatalogRepositoryCell)?.set(repository, item.subtext ?: "", divider)
        }

        override fun equals(a: UItem, b: UItem): Boolean = a.id == b.id && a.viewType == b.viewType

        override fun contentsEquals(a: UItem, b: UItem): Boolean {
            val repoA = a.`object` as? PluginRepositoryEntity
            val repoB = b.`object` as? PluginRepositoryEntity
            return repoA == repoB && a.subtext?.toString() == b.subtext?.toString()
        }

        companion object {
            init {
                setup(Factory())
            }

            fun of(repository: PluginRepositoryEntity, subtitle: CharSequence): UItem =
                UItem.ofFactory(Factory::class.java).apply {
                    id = (repository.repositoryId xor (repository.repositoryId ushr 32)).toInt()
                    `object` = repository
                    subtext = subtitle
                }
        }
    }
}
