package com.exteragram.messenger.utils.chats;

import org.telegram.messenger.MessageObject;

public final class WidePosts {
    public static void setProfileHidden(MessageObject message, boolean hidden) {}

    public static boolean isEnabledFor(MessageObject message) {
        return false;
    }

    public static void allowInPreview(MessageObject messageObject) {}

    public static boolean shouldEmbedProfileAvatar(MessageObject messageObject) {
        return false;
    }

    public static boolean hasSameEmbeddedProfileHeader(MessageObject first, MessageObject second) {
        if (first == null || second == null) return false;
        return first.getDialogId() == second.getDialogId();
    }
}
