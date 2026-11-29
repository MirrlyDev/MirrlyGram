package com.exteragram.messenger.utils.chats;

import android.text.TextUtils;
import org.telegram.messenger.FileLoader;
import org.telegram.messenger.MessageObject;

import java.io.File;

public class ChatUtils {
    private static volatile ChatUtils instance;

    public static ChatUtils getInstance() {
        if (instance == null) {
            synchronized (ChatUtils.class) {
                if (instance == null) {
                    instance = new ChatUtils();
                }
            }
        }
        return instance;
    }

    private static boolean fileExists(String path) {
        return !TextUtils.isEmpty(path) && new File(path).exists();
    }

    public String getPathToMessage(MessageObject messageObject) {
        if (messageObject == null) {
            return null;
        }

        var fileLoader = FileLoader.getInstance(messageObject.currentAccount);
        String path;

        if (messageObject.messageOwner != null && !TextUtils.isEmpty(messageObject.messageOwner.attachPath)) {
            path = messageObject.messageOwner.attachPath;
            if (fileExists(path)) {
                return path;
            }
        }

        if (messageObject.messageOwner != null) {
            path = fileLoader.getPathToMessage(messageObject.messageOwner).toString();
            if (fileExists(path)) {
                return path;
            }
        }

        if (messageObject.getDocument() != null) {
            path = fileLoader.getPathToAttach(messageObject.getDocument(), false).toString();
            if (fileExists(path)) {
                return path;
            }

            path = fileLoader.getPathToAttach(messageObject.getDocument(), true).toString();
            if (fileExists(path)) {
                return path;
            }
        }

        return null;
    }
}
