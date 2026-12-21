package org.telegram.messenger.mirrly;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Monotonically accumulates voice transcription text across both intra-session segment rollovers
 * (including SpeechRecognizer engines that reset onPartialResults without emitting onSegmentResults)
 * and multi-chunk PCM recognition sessions.
 */
final class MirrlySttTranscriptAccumulator {

    private static final int MIN_RESET_WORDS = 3;
    private static final int MIN_RESET_CHARS = 15;
    private static final int MIN_TWO_WORD_RESET_CHARS = 12;
    private static final int MAX_BOUNDARY_DEDUP_WORDS = 12;

    private final StringBuilder globalCommitted = new StringBuilder();
    private final StringBuilder sessionCommitted = new StringBuilder();
    private String activePartial = "";

    synchronized void beginNewSession() {
        sessionCommitted.setLength(0);
        activePartial = "";
    }

    /**
     * Incorporates an incremental hypothesis from {@code onPartialResults}.
     * Detects when the underlying SpeechRecognizer drops earlier words and restarts from a new
     * utterance or sliding window, preserving the dropped prefix instead of overwriting it.
     *
     * @return true if the displayed text changed
     */
    synchronized boolean onPartial(@Nullable String rawPartial) {
        String latest = normalizeSpaces(rawPartial);
        if (latest.isEmpty()) {
            return false;
        }
        String previousCombined = getCurrentDisplayText();
        String prev = activePartial;
        if (!prev.isEmpty()) {
            List<Token> prevTokens = tokenize(prev);
            List<Token> nextTokens = tokenize(latest);
            if (!prevTokens.isEmpty() && !nextTokens.isEmpty()) {
                int droppedLeading = detectSlidingWindowDroppedPrefix(prevTokens, nextTokens);
                if (droppedLeading >= 2) {
                    String droppedText = sliceBeforeToken(prev, prevTokens.get(droppedLeading).startIndex);
                    appendWithinSession(droppedText, false);
                } else if (isHardUtteranceReset(prev, prevTokens, latest, nextTokens)) {
                    appendWithinSession(prev, false);
                }
            }
        }
        activePartial = latest;
        return !previousCombined.equals(getCurrentDisplayText());
    }

    /**
     * Incorporates a finalized segment from {@code onSegmentResults}.
     */
    synchronized void onSegmentResult(@Nullable String rawSegment) {
        String segment = normalizeSpaces(rawSegment);
        activePartial = "";
        if (segment.isEmpty()) {
            return;
        }
        appendWithinSession(segment, true);
    }

    /**
     * Incorporates the terminal result from {@code onResults}.
     */
    synchronized void onFinalResult(@Nullable String rawFinal) {
        String text = normalizeSpaces(rawFinal);
        if (text.isEmpty()) {
            return;
        }
        activePartial = "";
        appendWithinSession(text, true);
    }

    /**
     * Flushes the current session (including any remaining partial text if no terminal segment arrived)
     * into {@link #globalCommitted}.
     *
     * @return true if non-empty text from this session was added
     */
    synchronized boolean commitSessionToGlobal() {
        if (!activePartial.isEmpty()) {
            appendWithinSession(activePartial, false);
            activePartial = "";
        }
        String sessionText = normalizeSpaces(sessionCommitted.toString());
        sessionCommitted.setLength(0);
        if (sessionText.isEmpty()) {
            return false;
        }
        appendAcrossChunks(globalCommitted, sessionText);
        return true;
    }

    synchronized boolean hasCurrentSessionText() {
        return sessionCommitted.length() > 0 || !activePartial.isEmpty();
    }

    @NonNull
    synchronized String getCurrentSessionText() {
        StringBuilder sb = new StringBuilder();
        if (sessionCommitted.length() > 0) {
            sb.append(sessionCommitted);
        }
        if (!activePartial.isEmpty()) {
            appendWithNormalizedOverlap(sb, activePartial, 1);
        }
        return sb.toString().trim();
    }

    @NonNull
    synchronized String getCurrentDisplayText() {
        StringBuilder sb = new StringBuilder();
        if (globalCommitted.length() > 0) {
            sb.append(globalCommitted);
        }
        String sessionText = getCurrentSessionText();
        if (!sessionText.isEmpty()) {
            appendAcrossChunks(sb, sessionText);
        }
        return sb.toString().trim();
    }

    @NonNull
    synchronized String getFinalText() {
        return getCurrentDisplayText();
    }

    private void appendWithinSession(@NonNull String incoming, boolean preferIncomingOnExactTailReplace) {
        String existing = sessionCommitted.toString();
        if (existing.isEmpty()) {
            sessionCommitted.append(incoming);
            return;
        }
        List<Token> existingTokens = tokenize(existing);
        List<Token> incomingTokens = tokenize(incoming);
        if (incomingTokens.isEmpty()) {
            return;
        }
        if (existingTokens.isEmpty()) {
            sessionCommitted.setLength(0);
            sessionCommitted.append(incoming);
            return;
        }

        // Handle cumulative recognizers that send the entire session text on segment/final callbacks
        if (incomingTokens.size() >= existingTokens.size() && startsWithTokens(incomingTokens, existingTokens)) {
            if (preferIncomingOnExactTailReplace) {
                sessionCommitted.setLength(0);
                sessionCommitted.append(incoming);
            } else {
                int tailIdx = existingTokens.size() < incomingTokens.size()
                        ? incomingTokens.get(existingTokens.size()).startIndex
                        : incoming.length();
                String extra = incoming.substring(tailIdx).trim();
                if (!extra.isEmpty()) {
                    sessionCommitted.append(' ').append(extra);
                }
            }
            return;
        }

        // If incoming repeats a trailing phrase that was already auto-committed from partials
        int tailOverlap = findSuffixPrefixOverlap(existingTokens, incomingTokens, 1);
        if (tailOverlap > 0) {
            if (preferIncomingOnExactTailReplace && tailOverlap >= 2) {
                int cutPos = existingTokens.get(existingTokens.size() - tailOverlap).startIndex;
                String keptPrefix = existing.substring(0, cutPos).trim();
                sessionCommitted.setLength(0);
                if (!keptPrefix.isEmpty()) {
                    sessionCommitted.append(keptPrefix).append(' ');
                }
                sessionCommitted.append(incoming);
                return;
            }
            if (tailOverlap < incomingTokens.size()) {
                String remainder = incoming.substring(incomingTokens.get(tailOverlap).startIndex).trim();
                if (!remainder.isEmpty()) {
                    sessionCommitted.append(' ').append(remainder);
                }
            }
            return;
        }

        sessionCommitted.append(' ').append(incoming);
    }

    private static void appendAcrossChunks(@NonNull StringBuilder target, @NonNull String addition) {
        appendWithNormalizedOverlap(target, addition, 2);
    }

    private static void appendWithNormalizedOverlap(
            @NonNull StringBuilder target,
            @NonNull String addition,
            int minOverlapWords
    ) {
        if (addition.isEmpty()) {
            return;
        }
        if (target.length() == 0) {
            target.append(addition);
            return;
        }
        String existing = target.toString();
        List<Token> existingTokens = tokenize(existing);
        List<Token> additionTokens = tokenize(addition);
        if (existingTokens.isEmpty() || additionTokens.isEmpty()) {
            target.append(' ').append(addition);
            return;
        }
        if (additionTokens.size() >= existingTokens.size() && startsWithTokens(additionTokens, existingTokens)) {
            if (additionTokens.size() == existingTokens.size()) {
                return;
            }
            String extra = addition.substring(additionTokens.get(existingTokens.size()).startIndex).trim();
            if (!extra.isEmpty()) {
                target.append(' ').append(extra);
            }
            return;
        }
        int overlap = findSuffixPrefixOverlap(existingTokens, additionTokens, minOverlapWords);
        if (overlap >= additionTokens.size()) {
            return;
        }
        String toAppend = overlap > 0
                ? addition.substring(additionTokens.get(overlap).startIndex).trim()
                : addition;
        if (!toAppend.isEmpty()) {
            target.append(' ').append(toAppend);
        }
    }

    /**
     * Detects when a SpeechRecognizer drops {@code >= 2} leading words of {@code prevTokens}
     * and slides its window forward so the suffix of {@code prevTokens} becomes the prefix of {@code nextTokens}.
     */
    private static int detectSlidingWindowDroppedPrefix(@NonNull List<Token> prevTokens, @NonNull List<Token> nextTokens) {
        int prevLen = prevTokens.size();
        int nextLen = nextTokens.size();
        if (prevLen < 4 || nextLen < 2) {
            return 0;
        }
        for (int drop = 2; drop <= prevLen - 2; drop++) {
            int suffixLen = prevLen - drop;
            if (suffixLen > nextLen) {
                continue;
            }
            boolean match = true;
            for (int j = 0; j < suffixLen; j++) {
                if (!tokensMatch(prevTokens.get(drop + j).norm, nextTokens.get(j).norm)) {
                    match = false;
                    break;
                }
            }
            if (match) {
                return drop;
            }
        }
        return 0;
    }

    /**
     * Detects a hard utterance reset in {@code onPartialResults} where the engine discarded the
     * previous utterance completely and started emitting a new phrase.
     */
    private static boolean isHardUtteranceReset(
            @NonNull String prevRaw,
            @NonNull List<Token> prevTokens,
            @NonNull String nextRaw,
            @NonNull List<Token> nextTokens
    ) {
        int prevCount = prevTokens.size();
        if (prevCount < 2) {
            return false;
        }
        if (prevCount == 2 && prevRaw.length() < MIN_TWO_WORD_RESET_CHARS) {
            return false;
        }
        if (prevCount >= MIN_RESET_WORDS && prevRaw.length() < MIN_RESET_CHARS) {
            return false;
        }

        int anchorWindow = Math.min(2, prevCount);
        int nextAnchorWindow = Math.min(3, nextTokens.size());
        int leadingMatches = 0;
        for (int i = 0; i < anchorWindow; i++) {
            String pw = prevTokens.get(i).norm;
            for (int j = 0; j < nextAnchorWindow; j++) {
                if (tokensMatch(pw, nextTokens.get(j).norm)) {
                    leadingMatches++;
                    break;
                }
            }
        }
        if (leadingMatches > 0) {
            return false;
        }

        int lcs = orderedTokenMatches(prevTokens, nextTokens);
        if (prevCount == 2) {
            return lcs == 0 && charSimilarity(prevRaw, nextRaw) < 0.35;
        }
        double ratio = (double) lcs / (double) prevCount;
        return lcs == 0 || ratio < 0.25;
    }

    private static int orderedTokenMatches(@NonNull List<Token> a, @NonNull List<Token> b) {
        int m = a.size();
        int n = b.size();
        int[] prev = new int[n + 1];
        int[] curr = new int[n + 1];
        for (int i = 1; i <= m; i++) {
            String wa = a.get(i - 1).norm;
            for (int j = 1; j <= n; j++) {
                if (tokensMatch(wa, b.get(j - 1).norm)) {
                    curr[j] = prev[j - 1] + 1;
                } else {
                    curr[j] = Math.max(prev[j], curr[j - 1]);
                }
            }
            int[] tmp = prev;
            prev = curr;
            curr = tmp;
        }
        return prev[n];
    }

    private static boolean startsWithTokens(@NonNull List<Token> full, @NonNull List<Token> prefix) {
        if (full.size() < prefix.size()) {
            return false;
        }
        for (int i = 0; i < prefix.size(); i++) {
            if (!tokensMatch(full.get(i).norm, prefix.get(i).norm)) {
                return false;
            }
        }
        return true;
    }

    private static int findSuffixPrefixOverlap(
            @NonNull List<Token> left,
            @NonNull List<Token> right,
            int minOverlapWords
    ) {
        int max = Math.min(MAX_BOUNDARY_DEDUP_WORDS, Math.min(left.size(), right.size()));
        for (int k = max; k >= minOverlapWords; k--) {
            boolean match = true;
            int leftStart = left.size() - k;
            for (int i = 0; i < k; i++) {
                if (!left.get(leftStart + i).norm.equals(right.get(i).norm)) {
                    match = false;
                    break;
                }
            }
            if (match) {
                return k;
            }
        }
        return 0;
    }

    private static boolean tokensMatch(@NonNull String a, @NonNull String b) {
        if (a.equals(b)) {
            return true;
        }
        int maxLen = Math.max(a.length(), b.length());
        int minLen = Math.min(a.length(), b.length());
        if (minLen < 3) {
            return false;
        }
        int dist = levenshtein(a, b);
        if (maxLen <= 5) {
            return dist <= 1;
        }
        return dist <= 2 || (minLen >= 4 && (a.startsWith(b.substring(0, 4)) || b.startsWith(a.substring(0, 4))));
    }

    private static double charSimilarity(@NonNull String a, @NonNull String b) {
        String na = stripNonWord(a);
        String nb = stripNonWord(b);
        int maxLen = Math.max(na.length(), nb.length());
        if (maxLen == 0) {
            return 1.0;
        }
        int dist = levenshtein(na, nb);
        return Math.max(0.0, 1.0 - ((double) dist / (double) maxLen));
    }

    private static String stripNonWord(@NonNull String s) {
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = Character.toLowerCase(s.charAt(i));
            if (Character.isLetterOrDigit(c)) {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    private static int levenshtein(@NonNull String a, @NonNull String b) {
        int n = a.length();
        int m = b.length();
        if (n == 0) return m;
        if (m == 0) return n;
        int[] prev = new int[m + 1];
        int[] curr = new int[m + 1];
        for (int j = 0; j <= m; j++) {
            prev[j] = j;
        }
        for (int i = 1; i <= n; i++) {
            curr[0] = i;
            char ca = a.charAt(i - 1);
            for (int j = 1; j <= m; j++) {
                int cost = ca == b.charAt(j - 1) ? 0 : 1;
                curr[j] = Math.min(Math.min(curr[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
            }
            int[] tmp = prev;
            prev = curr;
            curr = tmp;
        }
        return prev[m];
    }

    @NonNull
    private static String sliceBeforeToken(@NonNull String text, int tokenStartIndex) {
        if (tokenStartIndex <= 0) {
            return "";
        }
        if (tokenStartIndex >= text.length()) {
            return text.trim();
        }
        return text.substring(0, tokenStartIndex).trim();
    }

    @NonNull
    private static String normalizeSpaces(@Nullable String raw) {
        if (raw == null) {
            return "";
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(trimmed.length());
        boolean lastSpace = false;
        for (int i = 0; i < trimmed.length(); i++) {
            char c = trimmed.charAt(i);
            if (Character.isWhitespace(c)) {
                if (!lastSpace) {
                    sb.append(' ');
                    lastSpace = true;
                }
            } else {
                sb.append(c);
                lastSpace = false;
            }
        }
        return sb.toString();
    }

    private static final class Token {
        final String norm;
        final int startIndex;

        Token(String norm, int startIndex) {
            this.norm = norm;
            this.startIndex = startIndex;
        }
    }

    @NonNull
    private static List<Token> tokenize(@NonNull String text) {
        List<Token> tokens = new ArrayList<>();
        int len = text.length();
        int i = 0;
        while (i < len) {
            while (i < len && Character.isWhitespace(text.charAt(i))) {
                i++;
            }
            if (i >= len) {
                break;
            }
            int start = i;
            StringBuilder norm = new StringBuilder();
            while (i < len && !Character.isWhitespace(text.charAt(i))) {
                char c = text.charAt(i);
                if (Character.isLetterOrDigit(c)) {
                    norm.append(Character.toLowerCase(c));
                }
                i++;
            }
            if (norm.length() > 0) {
                tokens.add(new Token(norm.toString(), start));
            }
        }
        return tokens;
    }
}
