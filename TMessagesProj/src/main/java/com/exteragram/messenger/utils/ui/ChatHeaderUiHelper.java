package com.exteragram.messenger.utils.ui;

import org.telegram.ui.Components.ChatAvatarContainer;

public class ChatHeaderUiHelper {
    public static void setupGlassAvatarContainer(ChatAvatarContainer avatarContainer) {
    }

    public static int getAvatarContainerLeftMargin(boolean inPreviewMode) {
        return inPreviewMode ? 4 : 52;
    }
}
