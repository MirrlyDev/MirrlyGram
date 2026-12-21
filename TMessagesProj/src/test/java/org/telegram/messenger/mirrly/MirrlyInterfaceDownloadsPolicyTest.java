package org.telegram.messenger.mirrly;

import org.junit.Assert;
import org.junit.Test;

public class MirrlyInterfaceDownloadsPolicyTest {

    @Test
    public void naturalVisibilityDoesNotLatchForcedIdleButtonOnDisable() {
        boolean naturalWhenForcedIdle = MirrlyInterfaceConfig.computeNaturalDownloadsItemVisible(
                false, false, true, false, true
        );
        Assert.assertFalse(naturalWhenForcedIdle);

        boolean naturalOnLiveForceReset = MirrlyInterfaceConfig.computeNaturalDownloadsItemVisible(
                false, false, true, true, false
        );
        Assert.assertFalse(naturalOnLiveForceReset);

        boolean naturalWhenActiveDownload = MirrlyInterfaceConfig.computeNaturalDownloadsItemVisible(
                false, true, false, true, false
        );
        Assert.assertTrue(naturalWhenActiveDownload);

        boolean naturalWhenUnviewed = MirrlyInterfaceConfig.computeNaturalDownloadsItemVisible(
                true, false, false, true, true
        );
        Assert.assertTrue(naturalWhenUnviewed);
    }

    @Test
    public void forcedDownloadsOnlyAppliesOnRootMainDialogsHeader() {
        Assert.assertTrue(MirrlyInterfaceConfig.shouldShowDownloadsItem(false, true, true));
        Assert.assertFalse(MirrlyInterfaceConfig.shouldShowDownloadsItem(false, true, false));
        Assert.assertFalse(MirrlyInterfaceConfig.shouldShowDownloadsItem(false, false, true));
        Assert.assertTrue(MirrlyInterfaceConfig.shouldShowDownloadsItem(true, false, false));
    }
}
