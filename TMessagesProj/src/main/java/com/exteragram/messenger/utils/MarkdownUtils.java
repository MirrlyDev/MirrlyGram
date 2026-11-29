package com.exteragram.messenger.utils;

import android.text.TextUtils;
import org.telegram.tgnet.tl.TL_iv;

import java.util.List;

public final class MarkdownUtils {
    private static TL_iv.RichText plain(String text) {
        TL_iv.textPlain plain = new TL_iv.textPlain();
        plain.text = text;
        return plain;
    }

    public static void appendPreformattedBlocks(List<TL_iv.PageBlock> blocks, String text, String language, int maxTextLength) {
        final int blockLength = Math.max(1, maxTextLength);
        if (TextUtils.isEmpty(text)) {
            final TL_iv.pageBlockPreformatted block = new TL_iv.pageBlockPreformatted();
            block.text = plain("");
            block.language = language == null ? "" : language;
            blocks.add(block);
            return;
        }
        int start = 0;
        while (start < text.length()) {
            int end = Math.min(text.length(), start + blockLength);
            if (end < text.length()) {
                final int newline = text.lastIndexOf('\n', end - 1);
                if (newline > start) {
                    end = newline + 1;
                }
            }
            final TL_iv.pageBlockPreformatted block = new TL_iv.pageBlockPreformatted();
            block.text = plain(text.substring(start, end));
            block.language = language == null ? "" : language;
            blocks.add(block);
            start = end;
        }
    }
}
