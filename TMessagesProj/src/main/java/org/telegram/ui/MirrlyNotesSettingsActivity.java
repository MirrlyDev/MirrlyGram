package org.telegram.ui;

import android.view.View;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.Utilities;
import org.telegram.messenger.mirrly.MirrlyVaultStorage;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;

import java.util.ArrayList;

/**
 * Focused settings screen for local device-only notes chat.
 */
public class MirrlyNotesSettingsActivity extends MirrlyBaseSettingsFragment
        implements NotificationCenter.NotificationCenterDelegate {

    private static final int ID_HERO = 1;
    private static final int ID_OPEN_NOTES_CHAT = 10;
    private static final int ID_CLEAR_NOTES = 11;

    @Override
    public boolean onFragmentCreate() {
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.mirrlyNotesDidUpdate);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.didSetNewTheme);
        return super.onFragmentCreate();
    }

    @Override
    public void onFragmentDestroy() {
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.mirrlyNotesDidUpdate);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.didSetNewTheme);
        super.onFragmentDestroy();
    }

    @Override
    protected CharSequence getScreenTitle() {
        return LocaleController.getString(R.string.MirrlyNotesTitle);
    }

    private CharSequence[] buildHeroSubtitles(int notesCount) {
        if (notesCount > 0) {
            return new CharSequence[]{
                    LocaleController.formatPluralString("MirrlyNotesCount", notesCount),
                    LocaleController.getString(R.string.MirrlyVaultPillLocal)
            };
        }
        return new CharSequence[]{
                LocaleController.getString(R.string.MirrlyNotesHeroSubEmpty)
        };
    }

    @Override
    protected void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        int notesCount = MirrlyVaultStorage.getInstance(currentAccount).getNotesCount();

        items.add(MirrlyUiKit.HeroCardView.Factory.of(
                ID_HERO,
                new MirrlyUiKit.HeroSpec(
                        MirrlyUiKit.HeroSpec.MODE_LOTTIE,
                        R.raw.utyan_saved_messages,
                        false,
                        LocaleController.getString(R.string.MirrlyNotesTitle),
                        buildHeroSubtitles(notesCount),
                        LocaleController.getString(R.string.MirrlyVaultPillLocal)
                )
        ));

        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyVaultNotesHeader)));
        items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                ID_OPEN_NOTES_CHAT,
                R.drawable.outline_saved_24,
                LocaleController.getString(R.string.MirrlyVaultOpenNotesChat),
                notesCount > 0 ? String.valueOf(notesCount) : LocaleController.getString(R.string.MirrlyVaultCountEmpty)
        ).accent());
        items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                ID_CLEAR_NOTES,
                R.drawable.msg_delete,
                LocaleController.getString(R.string.MirrlyVaultClearNotes),
                null
        ).red());
        items.add(UItem.asShadow(LocaleController.getString(R.string.MirrlyVaultNotesHint)));
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        if (item == null) {
            return;
        }
        if (item.id == ID_OPEN_NOTES_CHAT || item.id == ID_HERO) {
            presentFragment(new MirrlyNotesChatActivity());
        } else if (item.id == ID_CLEAR_NOTES) {
            if (MirrlyVaultStorage.getInstance(currentAccount).getNotesCount() == 0) {
                BulletinFactory.of(this).createSimpleBulletin(
                        R.raw.info,
                        LocaleController.getString(R.string.MirrlyVaultClearNotesEmpty)
                ).show();
                return;
            }
            MirrlyUiKit.confirmDangerAction(
                    this,
                    getResourceProvider(),
                    LocaleController.getString(R.string.MirrlyVaultClearNotesConfirmTitle),
                    LocaleController.getString(R.string.MirrlyVaultClearNotesConfirmText),
                    LocaleController.getString(R.string.Delete),
                    () -> {
                        Utilities.globalQueue.postRunnable(() -> {
                            MirrlyVaultStorage.getInstance(currentAccount).clearDossierNotes();
                            AndroidUtilities.runOnUIThread(() -> {
                                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mirrlyNotesDidUpdate);
                                refreshList(true);
                            });
                        });
                        BulletinFactory.of(this).createSimpleBulletin(
                                R.raw.ic_delete,
                                LocaleController.getString(R.string.MirrlyVaultClearNotesDone)
                        ).show();
                    }
            );
        }
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (listView == null || listView.adapter == null) {
            return;
        }
        if (id == NotificationCenter.didSetNewTheme) {
            listView.adapter.updateWithoutNotify();
            for (int i = 0; i < listView.getChildCount(); i++) {
                View child = listView.getChildAt(i);
                if (child instanceof Theme.Colorable) {
                    ((Theme.Colorable) child).updateColors();
                }
            }
            listView.invalidate();
            return;
        }
        if (id == NotificationCenter.mirrlyNotesDidUpdate) {
            refreshList(true);
        }
    }

    private void refreshList(boolean animated) {
        int notesCount = MirrlyVaultStorage.getInstance(currentAccount).getNotesCount();
        refreshHeroSubtitles(buildHeroSubtitles(notesCount), animated);
        if (listView != null && listView.adapter != null) {
            listView.adapter.update(animated);
        }
    }
}
