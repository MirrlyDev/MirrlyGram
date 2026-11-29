package com.exteragram.messenger.utils.network;

import org.telegram.messenger.AccountInstance;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.TLRPC;

import java.util.concurrent.atomic.AtomicBoolean;

public class RemoteUtils {
    public static void searchMessages(int account, int limit, String query, TLRPC.MessagesFilter filter, Utilities.Callback2<TLRPC.messages_Messages, TLRPC.TL_error> callback, int timeout) {
        AccountInstance accountInstance = AccountInstance.getInstance(account);

        TLRPC.TL_messages_search req = new TLRPC.TL_messages_search();
        req.q = query;
        req.offset_id = 0;
        req.limit = limit;
        req.filter = filter;
        req.peer = new TLRPC.TL_inputPeerEmpty();

        AtomicBoolean completed = new AtomicBoolean(false);

        int reqId = accountInstance.getConnectionsManager().sendRequest(req, (response, error) -> {
            if (completed.compareAndSet(false, true)) {
                if (response instanceof TLRPC.messages_Messages) {
                    callback.run((TLRPC.messages_Messages) response, null);
                } else {
                    callback.run(null, error);
                }
            }
        });

        if (timeout > 0) {
            AndroidUtilities.runOnUIThread(() -> {
                if (completed.compareAndSet(false, true)) {
                    accountInstance.getConnectionsManager().cancelRequest(reqId, true);
                    TLRPC.TL_error err = new TLRPC.TL_error();
                    err.text = "TIMEOUT";
                    callback.run(null, err);
                }
            }, timeout);
        }
    }
}
