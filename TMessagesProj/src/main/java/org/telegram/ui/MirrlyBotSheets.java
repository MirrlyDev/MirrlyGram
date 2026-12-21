package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.animation.OvershootInterpolator;
import android.view.inputmethod.EditorInfo;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.BotWebViewVibrationEffect;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.MessagesStorage;
import org.telegram.messenger.R;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.Utilities;
import org.telegram.messenger.mirrly.MirrlyBotSessionHelper;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.Vector;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.BottomSheet;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.TextInfoPrivacyCell;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.CubicBezierInterpolator;
import org.telegram.ui.Components.EditTextBoldCursor;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.OutlineTextContainerView;
import org.telegram.ui.Components.RLottieImageView;
import org.telegram.ui.Components.ScaleStateListAnimator;
import org.telegram.ui.Stories.recorder.ButtonWithCounterView;

/**
 * Native Telegram / MirrlyGram bottom sheets for bot session workflows.
 */
public final class MirrlyBotSheets {

    private MirrlyBotSheets() {
    }

    public static void showOpenChatByTargetSheet(BaseFragment fragment) {
        if (fragment == null || fragment.getParentActivity() == null) {
            return;
        }
        Context context = fragment.getParentActivity();
        Theme.ResourcesProvider resourcesProvider = fragment.getResourceProvider();
        int currentAccount = fragment.getCurrentAccount();

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(0, dp(6), 0, dp(12));

        // Compact Lottie badge + title + clipboard paste action
        LinearLayout headerRow = new LinearLayout(context);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);
        headerRow.setPadding(dp(16), dp(6), dp(16), dp(4));

        RLottieImageView lottieIcon = new RLottieImageView(context);
        lottieIcon.setAnimation(R.raw.utyan_private, 42, 42);
        lottieIcon.setAutoRepeat(false);
        ScaleStateListAnimator.apply(lottieIcon, 0.04f, 1.3f);
        lottieIcon.setOnClickListener(v -> {
            AndroidUtilities.vibrateCursor(v);
            lottieIcon.playAnimation();
            if (SharedConfig.animationsEnabled()) {
                v.animate().scaleX(1.12f).scaleY(1.12f).setDuration(90)
                        .withEndAction(() -> v.animate().scaleX(1f).scaleY(1f)
                                .setDuration(240)
                                .setInterpolator(new OvershootInterpolator(2.2f))
                                .start())
                        .start();
            }
        });
        if (SharedConfig.animationsEnabled()) {
            lottieIcon.playAnimation();
        }
        headerRow.addView(lottieIcon, LayoutHelper.createLinear(42, 42, 0, 0, 10, 0));

        TextView titleView = new TextView(context);
        titleView.setText(LocaleController.getString(R.string.MirrlyBotOpenChatTitle));
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 17);
        titleView.setTypeface(AndroidUtilities.bold());
        titleView.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, resourcesProvider));
        titleView.setGravity(Gravity.CENTER_VERTICAL | (LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT));
        headerRow.addView(titleView, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));

        TextView pasteChip = new TextView(context);
        pasteChip.setText(LocaleController.getString(R.string.MirrlyBotPostPasteUrl));
        pasteChip.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f);
        pasteChip.setTypeface(AndroidUtilities.bold());
        pasteChip.setTextColor(Theme.getColor(Theme.key_featuredStickers_addButton, resourcesProvider));
        pasteChip.setGravity(Gravity.CENTER);
        pasteChip.setPadding(dp(11), 0, dp(11), 0);
        pasteChip.setBackground(MirrlyUiKit.createTintedSurfaceDrawable(9, resourcesProvider, true));
        ScaleStateListAnimator.apply(pasteChip, 0.03f, 1.2f);
        headerRow.addView(pasteChip, LayoutHelper.createLinear(
                LayoutHelper.WRAP_CONTENT, 28, 8, 0, 0, 0));

        root.addView(headerRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        OutlineTextContainerView outlineField = new OutlineTextContainerView(context, resourcesProvider);
        outlineField.setText(LocaleController.getString(R.string.MirrlyBotOpenChatHint));

        EditTextBoldCursor editText = new EditTextBoldCursor(context);
        editText.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15.5f);
        editText.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, resourcesProvider));
        editText.setHintTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteHintText, resourcesProvider));
        editText.setCursorColor(Theme.getColor(Theme.key_windowBackgroundWhiteInputFieldActivated, resourcesProvider));
        editText.setCursorSize(dp(19));
        editText.setCursorWidth(1.5f);
        editText.setBackground(null);
        editText.setSingleLine(true);
        editText.setMaxLines(1);
        editText.setGravity((LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT) | Gravity.CENTER_VERTICAL);
        editText.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        editText.setImeOptions(EditorInfo.IME_ACTION_GO | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        editText.setPadding(dp(14), dp(12), dp(14), dp(12));
        editText.setOnFocusChangeListener((v, hasFocus) -> outlineField.animateSelection(hasFocus ? 1f : 0f));
        editText.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                outlineField.animateError(0f);
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });
        outlineField.attachEditText(editText);
        outlineField.addView(editText, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.TOP));
        root.addView(outlineField, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 16, 6, 16, 2));

        TextInfoPrivacyCell infoCell = new TextInfoPrivacyCell(context, resourcesProvider);
        infoCell.setBackground(null);
        infoCell.setText(LocaleController.getString(R.string.MirrlyBotOpenChatInfo));
        root.addView(infoCell, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 4, 0, 4, 2));

        ButtonWithCounterView openBtn = MirrlyUiKit.createFlickerButton(context, resourcesProvider, true);
        openBtn.setText(LocaleController.getString(R.string.MirrlyBotOpenChatAction), false);
        ScaleStateListAnimator.apply(openBtn, 0.02f, 1.3f);
        root.addView(openBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 44, 16, 4, 16, 0));

        BottomSheet sheet = MirrlyUiKit.createFrostedBottomSheet(context, true, resourcesProvider, root);

        pasteChip.setOnClickListener(v -> {
            AndroidUtilities.vibrateCursor(v);
            try {
                ClipboardManager cm = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null && cm.hasPrimaryClip()) {
                    ClipData clipData = cm.getPrimaryClip();
                    if (clipData != null && clipData.getItemCount() > 0) {
                        CharSequence txt = clipData.getItemAt(0).coerceToText(context);
                        if (txt != null && !txt.toString().trim().isEmpty()) {
                            editText.setText(txt.toString().trim());
                            editText.setSelection(editText.length());
                            outlineField.animateError(0f);
                            return;
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
            BulletinFactory.of(sheet.getContainer(), resourcesProvider)
                    .createSimpleBulletin(R.raw.info, LocaleController.getString(R.string.MirrlyBotClipboardEmpty))
                    .show();
        });

        final boolean[] resolving = new boolean[]{false};
        final int[] activeReqId = new int[]{0};

        Runnable submit = () -> {
            if (resolving[0]) {
                return;
            }
            String raw = editText.getText() != null ? editText.getText().toString() : "";
            MirrlyBotSessionHelper.ParsedPeerTarget target = MirrlyBotSessionHelper.parseTargetInput(raw);
            if (target == null) {
                outlineField.animateError(1f);
                AndroidUtilities.shakeViewSpring(outlineField, 3.5f);
                BotWebViewVibrationEffect.APP_ERROR.vibrate();
                BulletinFactory.of(sheet.getContainer(), resourcesProvider)
                        .createErrorBulletin(LocaleController.getString(R.string.MirrlyBotOpenChatInvalid))
                        .show();
                return;
            }

            BotWebViewVibrationEffect.SELECTION_CHANGE.vibrate();
            resolving[0] = true;
            openBtn.setLoading(true);
            resolveAndOpenTarget(currentAccount, fragment, sheet, outlineField, openBtn, resolving, activeReqId, target);
        };

        openBtn.setOnClickListener(v -> {
            AndroidUtilities.vibrateCursor(v);
            submit.run();
        });
        editText.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE) {
                submit.run();
                return true;
            }
            return false;
        });

        sheet.setOnDismissListener(dialog -> {
            if (activeReqId[0] != 0) {
                ConnectionsManager.getInstance(currentAccount).cancelRequest(activeReqId[0], true);
                activeReqId[0] = 0;
            }
            resolving[0] = false;
        });

        fragment.showDialog(sheet);
        editText.postDelayed(() -> {
            editText.requestFocus();
            AndroidUtilities.showKeyboard(editText);
        }, 120);
    }

    private static void resolveAndOpenTarget(
            int account,
            BaseFragment fragment,
            BottomSheet sheet,
            OutlineTextContainerView outlineField,
            ButtonWithCounterView openBtn,
            boolean[] resolving,
            int[] activeReqId,
            MirrlyBotSessionHelper.ParsedPeerTarget target
    ) {
        MessagesController mc = MessagesController.getInstance(account);
        MessagesStorage ms = MessagesStorage.getInstance(account);
        ConnectionsManager cm = ConnectionsManager.getInstance(account);

        Runnable onNotFound = () -> {
            resolving[0] = false;
            openBtn.setLoading(false);
            outlineField.animateError(1f);
            AndroidUtilities.shakeViewSpring(outlineField, 3.5f);
            BotWebViewVibrationEffect.APP_ERROR.vibrate();
            if (sheet.isShowing()) {
                BulletinFactory.of(sheet.getContainer(), fragment.getResourceProvider())
                        .createErrorBulletin(LocaleController.getString(R.string.MirrlyBotPeerNotFound))
                        .show();
            }
        };

        Utilities.Callback<TLRPC.User> openUser = user -> {
            resolving[0] = false;
            openBtn.setLoading(false);
            if (!sheet.isShowing()) {
                return;
            }
            AndroidUtilities.hideKeyboard(outlineField);
            sheet.dismiss();
            Bundle args = new Bundle();
            args.putLong("user_id", user.id);
            fragment.presentFragment(new ChatActivity(args));
        };

        Utilities.Callback<TLRPC.Chat> openChat = chat -> {
            resolving[0] = false;
            openBtn.setLoading(false);
            if (!sheet.isShowing()) {
                return;
            }
            AndroidUtilities.hideKeyboard(outlineField);
            sheet.dismiss();
            Bundle args = new Bundle();
            args.putLong("chat_id", chat.id);
            if (org.telegram.messenger.ChatObject.isForum(chat)) {
                fragment.presentFragment(org.telegram.ui.TopicsFragment.getTopicsOrChat(fragment, args));
            } else {
                fragment.presentFragment(new ChatActivity(args));
            }
        };

        switch (target.kind) {
            case USERNAME: {
                TLRPC.TL_contacts_resolveUsername req = new TLRPC.TL_contacts_resolveUsername();
                req.username = target.username;
                activeReqId[0] = cm.sendRequest(req, (response, error) -> AndroidUtilities.runOnUIThread(() -> {
                    activeReqId[0] = 0;
                    if (error != null || !(response instanceof TLRPC.TL_contacts_resolvedPeer)) {
                        onNotFound.run();
                        return;
                    }
                    TLRPC.TL_contacts_resolvedPeer res = (TLRPC.TL_contacts_resolvedPeer) response;
                    mc.putUsers(res.users, false);
                    mc.putChats(res.chats, false);
                    ms.putUsersAndChats(res.users, res.chats, false, true);
                    long peerId = MessageObject.getPeerId(res.peer);
                    if (peerId < 0) {
                        TLRPC.Chat chat = mc.getChat(-peerId);
                        if (chat != null) {
                            openChat.run(chat);
                        } else {
                            onNotFound.run();
                        }
                    } else if (peerId > 0) {
                        TLRPC.User user = mc.getUser(peerId);
                        if (user != null) {
                            openUser.run(user);
                        } else {
                            onNotFound.run();
                        }
                    } else {
                        onNotFound.run();
                    }
                }), ConnectionsManager.RequestFlagFailOnServerErrors);
                break;
            }
            case USER_OR_BOT_ID: {
                TLRPC.User cached = mc.getUser(target.entityId);
                if (cached != null) {
                    openUser.run(cached);
                    return;
                }
                ms.getStorageQueue().postRunnable(() -> {
                    TLRPC.User dbUser = ms.getUserSync(target.entityId);
                    AndroidUtilities.runOnUIThread(() -> {
                        if (dbUser != null) {
                            mc.putUser(dbUser, true);
                            openUser.run(dbUser);
                            return;
                        }
                        TLRPC.TL_users_getUsers req = new TLRPC.TL_users_getUsers();
                        TLRPC.TL_inputUser inputUser = new TLRPC.TL_inputUser();
                        inputUser.user_id = target.entityId;
                        inputUser.access_hash = 0;
                        req.id.add(inputUser);
                        activeReqId[0] = cm.sendRequest(req, (response, error) -> AndroidUtilities.runOnUIThread(() -> {
                            activeReqId[0] = 0;
                            if (error == null && response instanceof Vector) {
                                Vector vec = (Vector) response;
                                for (Object obj : vec.objects) {
                                    if (obj instanceof TLRPC.User) {
                                        TLRPC.User u = (TLRPC.User) obj;
                                        if (!(u instanceof TLRPC.TL_userEmpty) && !TextUtils.isEmpty(u.first_name)) {
                                            mc.putUser(u, false);
                                            java.util.ArrayList<TLRPC.User> list = new java.util.ArrayList<>(1);
                                            list.add(u);
                                            ms.putUsersAndChats(list, null, false, true);
                                            openUser.run(u);
                                            return;
                                        }
                                    }
                                }
                            }
                            onNotFound.run();
                        }), ConnectionsManager.RequestFlagFailOnServerErrors);
                    });
                });
                break;
            }
            case BASIC_CHAT_ID: {
                TLRPC.Chat cached = mc.getChat(target.entityId);
                if (cached != null) {
                    openChat.run(cached);
                    return;
                }
                ms.getStorageQueue().postRunnable(() -> {
                    TLRPC.Chat dbChat = ms.getChatSync(target.entityId);
                    AndroidUtilities.runOnUIThread(() -> {
                        if (dbChat != null) {
                            mc.putChat(dbChat, true);
                            openChat.run(dbChat);
                            return;
                        }
                        TLRPC.TL_messages_getChats req = new TLRPC.TL_messages_getChats();
                        req.id.add(target.entityId);
                        activeReqId[0] = cm.sendRequest(req, (response, error) -> AndroidUtilities.runOnUIThread(() -> {
                            activeReqId[0] = 0;
                            if (error == null && response instanceof TLRPC.messages_Chats) {
                                TLRPC.messages_Chats res = (TLRPC.messages_Chats) response;
                                if (!res.chats.isEmpty()) {
                                    TLRPC.Chat c = res.chats.get(0);
                                    mc.putChats(res.chats, false);
                                    ms.putUsersAndChats(null, res.chats, false, true);
                                    if (org.telegram.messenger.ChatObject.isChannelAndNotMegaGroup(c)) {
                                        org.telegram.messenger.mirrly.MirrlyBotPostStore.getInstance(account)
                                                .upsertLinkedChannel(new org.telegram.messenger.mirrly.MirrlyBotPostModels.LinkedChannelRef(
                                                        c.id, c.title, c.username, c.access_hash, System.currentTimeMillis(), false
                                                ));
                                    }
                                    openChat.run(c);
                                    return;
                                }
                            }
                            onNotFound.run();
                        }), ConnectionsManager.RequestFlagFailOnServerErrors);
                    });
                });
                break;
            }
            case CHANNEL_OR_SUPERGROUP_ID: {
                TLRPC.Chat cached = mc.getChat(target.entityId);
                if (cached != null) {
                    if (org.telegram.messenger.ChatObject.isChannelAndNotMegaGroup(cached)) {
                        org.telegram.messenger.mirrly.MirrlyBotPostStore.getInstance(account)
                                .upsertLinkedChannel(new org.telegram.messenger.mirrly.MirrlyBotPostModels.LinkedChannelRef(
                                        cached.id, cached.title, cached.username, cached.access_hash, System.currentTimeMillis(), false
                                ));
                    }
                    openChat.run(cached);
                    return;
                }
                ms.getStorageQueue().postRunnable(() -> {
                    TLRPC.Chat dbChat = ms.getChatSync(target.entityId);
                    AndroidUtilities.runOnUIThread(() -> {
                        if (dbChat != null) {
                            mc.putChat(dbChat, true);
                            if (org.telegram.messenger.ChatObject.isChannelAndNotMegaGroup(dbChat)) {
                                org.telegram.messenger.mirrly.MirrlyBotPostStore.getInstance(account)
                                        .upsertLinkedChannel(new org.telegram.messenger.mirrly.MirrlyBotPostModels.LinkedChannelRef(
                                                dbChat.id, dbChat.title, dbChat.username, dbChat.access_hash, System.currentTimeMillis(), false
                                        ));
                            }
                            openChat.run(dbChat);
                            return;
                        }
                        TLRPC.TL_channels_getChannels req = new TLRPC.TL_channels_getChannels();
                        TLRPC.TL_inputChannel inputChannel = new TLRPC.TL_inputChannel();
                        inputChannel.channel_id = target.entityId;
                        inputChannel.access_hash = 0;
                        req.id.add(inputChannel);
                        activeReqId[0] = cm.sendRequest(req, (response, error) -> AndroidUtilities.runOnUIThread(() -> {
                            activeReqId[0] = 0;
                            if (error == null && response instanceof TLRPC.messages_Chats) {
                                TLRPC.messages_Chats res = (TLRPC.messages_Chats) response;
                                if (!res.chats.isEmpty()) {
                                    TLRPC.Chat c = res.chats.get(0);
                                    mc.putChats(res.chats, false);
                                    ms.putUsersAndChats(null, res.chats, false, true);
                                    if (org.telegram.messenger.ChatObject.isChannelAndNotMegaGroup(c)) {
                                        org.telegram.messenger.mirrly.MirrlyBotPostStore.getInstance(account)
                                                .upsertLinkedChannel(new org.telegram.messenger.mirrly.MirrlyBotPostModels.LinkedChannelRef(
                                                        c.id, c.title, c.username, c.access_hash, System.currentTimeMillis(), false
                                                ));
                                    }
                                    openChat.run(c);
                                    return;
                                }
                            }
                            onNotFound.run();
                            org.telegram.ui.Components.BulletinFactory.global()
                                    .createSimpleBulletin(org.telegram.messenger.R.raw.info, org.telegram.messenger.LocaleController.getString(org.telegram.messenger.R.string.MirrlyBotPostChannelIntroGuide))
                                    .show();
                        }), ConnectionsManager.RequestFlagFailOnServerErrors);
                    });
                });
                break;
            }
        }
    }
}
