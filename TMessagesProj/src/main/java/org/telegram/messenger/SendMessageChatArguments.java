package org.telegram.messenger;

import org.telegram.tgnet.TLRPC;

public class SendMessageChatArguments {
    public static final SendMessageChatArguments EMPTY = new SendMessageChatArguments.Builder().build();

    public final long welcomeMessageChatId;
    public final String quickReplyShortcut;
    public final int quickReplyShortcutId;
    public final TLRPC.ReplyMarkup replyMarkup;
    public final boolean noForwards;
    public final String dispatchId;

    private SendMessageChatArguments(Builder builder) {
        this.welcomeMessageChatId = builder.welcomeMessageChatId;
        this.quickReplyShortcut = builder.quickReplyShortcut;
        this.quickReplyShortcutId = builder.quickReplyShortcutId;
        this.replyMarkup = builder.replyMarkup;
        this.noForwards = builder.noForwards;
        this.dispatchId = builder.dispatchId;
    }

    public static class Builder {
        private long welcomeMessageChatId;
        private String quickReplyShortcut;
        private int quickReplyShortcutId;
        private TLRPC.ReplyMarkup replyMarkup;
        private boolean noForwards;
        private String dispatchId;

        public Builder setWelcomeMessageChatId(long welcomeMessageChatId) {
            this.welcomeMessageChatId = welcomeMessageChatId;
            return this;
        }

        public Builder setQuickReplyShortcut(String quickReplyShortcut, int quickReplyShortcutId) {
            this.quickReplyShortcut = quickReplyShortcut;
            this.quickReplyShortcutId = quickReplyShortcutId;
            return this;
        }

        public Builder setReplyMarkup(TLRPC.ReplyMarkup replyMarkup) {
            this.replyMarkup = replyMarkup;
            return this;
        }

        public Builder setNoForwards(boolean noForwards) {
            this.noForwards = noForwards;
            return this;
        }

        public Builder setDispatchId(String dispatchId) {
            this.dispatchId = dispatchId;
            return this;
        }

        public SendMessageChatArguments build() {
            return new SendMessageChatArguments(this);
        }
    }
}
