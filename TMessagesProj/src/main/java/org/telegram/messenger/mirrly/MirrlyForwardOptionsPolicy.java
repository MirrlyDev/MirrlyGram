package org.telegram.messenger.mirrly;

/**
 * Normalizes forwarding flags (hide author / drop_author and hide media caption / drop_media_captions)
 * and decides when forwarding should stay in the chat list instead of navigating into a single chat.
 */
public final class MirrlyForwardOptionsPolicy {

    private MirrlyForwardOptionsPolicy() {
    }

    public static final class ForwardFlags {
        public final boolean hideAuthor;
        public final boolean hideCaption;

        public ForwardFlags(boolean hideAuthor, boolean hideCaption) {
            this.hideAuthor = hideAuthor;
            this.hideCaption = hideCaption;
        }
    }

    public static ForwardFlags normalize(boolean hideAuthor, boolean hideCaption) {
        if (hideCaption) {
            return new ForwardFlags(true, true);
        }
        return new ForwardFlags(hideAuthor, false);
    }

    public static ForwardFlags toggleHideAuthor(boolean currentHideAuthor, boolean currentHideCaption) {
        boolean nextAuthor = !currentHideAuthor;
        boolean nextCaption = nextAuthor && currentHideCaption;
        return normalize(nextAuthor, nextCaption);
    }

    public static ForwardFlags toggleHideCaption(boolean currentHideAuthor, boolean currentHideCaption) {
        boolean nextCaption = !currentHideCaption;
        boolean nextAuthor = nextCaption || currentHideAuthor;
        return normalize(nextAuthor, nextCaption);
    }

    public static boolean shouldStayInDialogList(
            int selectedCount,
            boolean multiSelectMode,
            boolean optionsOverridden,
            boolean isQuote,
            boolean hasComment,
            int scheduleDate,
            boolean notify
    ) {
        if (isQuote) {
            return false;
        }
        return selectedCount > 1
                || multiSelectMode
                || optionsOverridden
                || hasComment
                || scheduleDate != 0
                || !notify;
    }

    /**
     * Blocks container peers (forum groups and Telegram Communities) from being added
     * directly as message recipients inside selection pickers.
     */
    public static boolean isContainerSelectionBlocked(
            boolean onlySelect,
            boolean isForum,
            boolean isCommunity,
            boolean allowContainerSelection
    ) {
        if (!onlySelect) {
            return false;
        }
        if (isForum) {
            return true;
        }
        return isCommunity && !allowContainerSelection;
    }

    public static boolean isCommunityForwardTargetBlocked(boolean isCommunity) {
        return isCommunity;
    }
}
