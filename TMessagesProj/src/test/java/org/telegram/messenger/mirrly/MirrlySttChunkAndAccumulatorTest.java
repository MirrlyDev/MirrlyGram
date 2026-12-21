package org.telegram.messenger.mirrly;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class MirrlySttChunkAndAccumulatorTest {

    private static final int SAMPLE_RATE = 16_000;
    private static final long BYTES_PER_SEC = SAMPLE_RATE * 2L;

    @Rule
    public final TemporaryFolder tempDir = new TemporaryFolder();

    @Test
    public void threeThirdsPartialResetWithoutSegmentResultsPreservesAllText() {
        MirrlySttTranscriptAccumulator acc = new MirrlySttTranscriptAccumulator();
        acc.beginNewSession();

        // First third streams via onPartialResults
        assertTrue(acc.onPartial("привет слушай"));
        assertTrue(acc.onPartial("привет слушай я вчера ходил в магазин за деталями"));
        assertEquals("привет слушай я вчера ходил в магазин за деталями", acc.getCurrentDisplayText());

        // SpeechRecognizer resets partial buffer for second third
        assertTrue(acc.onPartial("потом поехал"));
        assertTrue(acc.onPartial("потом поехал в офис и созвонился с командой разработки"));
        assertEquals(
                "привет слушай я вчера ходил в магазин за деталями потом поехал в офис и созвонился с командой разработки",
                acc.getCurrentDisplayText()
        );

        // SpeechRecognizer resets partial buffer for final third
        assertTrue(acc.onPartial("и только вечером"));
        assertTrue(acc.onPartial("и только вечером вернулся домой"));
        acc.onFinalResult("и только вечером вернулся домой");
        assertTrue(acc.commitSessionToGlobal());

        assertEquals(
                "привет слушай я вчера ходил в магазин за деталями потом поехал в офис и созвонился с командой разработки и только вечером вернулся домой",
                acc.getFinalText()
        );
    }

    @Test
    public void minorPartialRefinementUpdatesInPlaceWithoutDuplicating() {
        MirrlySttTranscriptAccumulator acc = new MirrlySttTranscriptAccumulator();
        acc.beginNewSession();

        acc.onPartial("превед мир");
        acc.onPartial("Привет, мир!");
        acc.onPartial("Привет, мир! Как дела?");
        acc.onFinalResult("Привет, мир! Как дела?");
        acc.commitSessionToGlobal();

        assertEquals("Привет, мир! Как дела?", acc.getFinalText());

        MirrlySttTranscriptAccumulator acc2 = new MirrlySttTranscriptAccumulator();
        acc2.beginNewSession();
        acc2.onPartial("давай встретимся завтра в пять");
        acc2.onPartial("Давай встретимся завтра в 17:00.");
        acc2.onFinalResult("Давай встретимся завтра в 17:00.");
        acc2.commitSessionToGlobal();

        assertEquals("Давай встретимся завтра в 17:00.", acc2.getFinalText());
    }

    @Test
    public void slidingWindowPartialRolloverPreservesDroppedPrefixAndDedupesOverlap() {
        MirrlySttTranscriptAccumulator acc = new MirrlySttTranscriptAccumulator();
        acc.beginNewSession();

        acc.onPartial("я вчера ходил в магазин и купил там краску для стен");
        acc.onPartial("краску для стен потом заехал к другу и забрал инструменты");
        acc.onFinalResult("краску для стен потом заехал к другу и забрал инструменты");
        acc.commitSessionToGlobal();

        assertEquals(
                "я вчера ходил в магазин и купил там краску для стен потом заехал к другу и забрал инструменты",
                acc.getFinalText()
        );
    }

    @Test
    public void segmentedSessionAccumulatesSegmentsAndPendingPartialOnClose() {
        MirrlySttTranscriptAccumulator acc = new MirrlySttTranscriptAccumulator();
        acc.beginNewSession();

        acc.onPartial("первый");
        acc.onPartial("первый сегмент текста");
        acc.onSegmentResult("Первый сегмент текста.");

        acc.onPartial("второй сегмент");
        acc.onSegmentResult("Второй сегмент.");

        // Simulate session ending right after partial without a final onSegmentResult
        acc.onPartial("третий сегмент досказал в конце");
        assertTrue(acc.commitSessionToGlobal());

        assertEquals(
                "Первый сегмент текста. Второй сегмент. третий сегмент досказал в конце",
                acc.getFinalText()
        );
    }

    @Test
    public void multiChunkNineMinuteAccumulationHandlesSilenceChunkAndBoundaryEcho() {
        MirrlySttTranscriptAccumulator acc = new MirrlySttTranscriptAccumulator();
        for (int i = 1; i <= 12; i++) {
            acc.beginNewSession();
            if (i == 4) {
                // Silent chunk yields nothing
                assertFalse(acc.commitSessionToGlobal());
                continue;
            }
            if (i == 5) {
                // Simulate 2-word overlap echo across chunk boundary
                acc.onFinalResult("фрагмент номер три продолжение пятого куска");
            } else {
                acc.onFinalResult("фрагмент номер " + (i == 3 ? "три" : String.valueOf(i)));
            }
            assertTrue(acc.commitSessionToGlobal());
        }

        String result = acc.getFinalText();
        assertTrue(result.startsWith("фрагмент номер 1 фрагмент номер 2 фрагмент номер три продолжение пятого куска"));
        assertTrue(result.endsWith("фрагмент номер 11 фрагмент номер 12"));
        assertFalse(result.contains("номер три фрагмент номер три"));
    }

    @Test
    public void shortAudioStaysSingleChunk() throws IOException {
        File pcm = tempDir.newFile("short40s.pcm");
        writeSyntheticPcm(pcm, 40, new int[0], 0);

        List<MirrlyPcmChunker.PcmChunk> chunks = MirrlyPcmChunker.planChunks(
                pcm, SAMPLE_RATE, 50_000L, 28_000L, 48_000L, 8_000L
        );
        assertEquals(1, chunks.size());
        assertEquals(0L, chunks.get(0).offsetBytes);
        assertEquals(40L * BYTES_PER_SEC, chunks.get(0).lengthBytes);
    }

    @Test
    public void sixtySecondRoundVideoSplitsInsidePauseWindow() throws IOException {
        File pcm = tempDir.newFile("round60s.pcm");
        // 60s loud tone with a 1s silence pause starting at second 35
        writeSyntheticPcm(pcm, 60, new int[]{35}, 1);

        List<MirrlyPcmChunker.PcmChunk> chunks = MirrlyPcmChunker.planChunks(
                pcm, SAMPLE_RATE, 50_000L, 28_000L, 48_000L, 8_000L
        );
        assertEquals(2, chunks.size());
        assertContiguousAndAligned(chunks, 60L * BYTES_PER_SEC);

        long splitOffset = chunks.get(1).offsetBytes;
        assertTrue("Split should occur within [35s..36s] pause, was " + (splitOffset / (double) BYTES_PER_SEC) + "s",
                splitOffset >= 35L * BYTES_PER_SEC && splitOffset <= 36L * BYTES_PER_SEC);
    }

    @Test
    public void nineMinuteVoiceNoteChunksContiguouslyAtPauses() throws IOException {
        File pcm = tempDir.newFile("voice9min.pcm");
        int[] pauseStarts = new int[14];
        for (int i = 0; i < pauseStarts.length; i++) {
            pauseStarts[i] = 36 * (i + 1);
        }
        writeSyntheticPcm(pcm, 540, pauseStarts, 1);

        List<MirrlyPcmChunker.PcmChunk> chunks = MirrlyPcmChunker.planChunks(
                pcm, SAMPLE_RATE, 50_000L, 28_000L, 48_000L, 8_000L
        );
        assertTrue("Expected at least 11 chunks for 9 min audio, got " + chunks.size(), chunks.size() >= 11);
        assertContiguousAndAligned(chunks, 540L * BYTES_PER_SEC);

        long maxChunkBytes = 50L * BYTES_PER_SEC;
        for (MirrlyPcmChunker.PcmChunk chunk : chunks) {
            assertTrue("Chunk length exceeded 50s: " + chunk.lengthBytes, chunk.lengthBytes <= maxChunkBytes);
        }
    }

    @Test
    public void continuousSpeechWithoutPausesRespectsMaxChunkLimit() throws IOException {
        File pcm = tempDir.newFile("continuous120s.pcm");
        writeSyntheticPcm(pcm, 120, new int[0], 0);

        List<MirrlyPcmChunker.PcmChunk> chunks = MirrlyPcmChunker.planChunks(
                pcm, SAMPLE_RATE, 50_000L, 28_000L, 48_000L, 8_000L
        );
        assertTrue(chunks.size() >= 3);
        assertContiguousAndAligned(chunks, 120L * BYTES_PER_SEC);
        for (MirrlyPcmChunker.PcmChunk chunk : chunks) {
            assertTrue(chunk.lengthBytes <= 50L * BYTES_PER_SEC);
        }
    }

    private static void assertContiguousAndAligned(List<MirrlyPcmChunker.PcmChunk> chunks, long expectedTotalBytes) {
        long cursor = 0L;
        for (MirrlyPcmChunker.PcmChunk chunk : chunks) {
            assertEquals(0L, chunk.offsetBytes % 2L);
            assertEquals(0L, chunk.lengthBytes % 2L);
            assertTrue(chunk.lengthBytes > 0L);
            assertEquals(cursor, chunk.offsetBytes);
            cursor += chunk.lengthBytes;
        }
        assertEquals(expectedTotalBytes, cursor);
    }

    private static void writeSyntheticPcm(File dst, int totalSeconds, int[] pauseStartSec, int pauseDurationSec) throws IOException {
        byte[] loudSec = new byte[(int) BYTES_PER_SEC];
        byte[] quietSec = new byte[(int) BYTES_PER_SEC];
        for (int s = 0; s < SAMPLE_RATE; s++) {
            short amp = (short) ((s % 32 < 16) ? 9000 : -9000);
            loudSec[s * 2] = (byte) (amp & 0xFF);
            loudSec[s * 2 + 1] = (byte) ((amp >> 8) & 0xFF);
        }
        try (BufferedOutputStream out = new BufferedOutputStream(new FileOutputStream(dst), 32_768)) {
            for (int sec = 0; sec < totalSeconds; sec++) {
                boolean isQuiet = false;
                for (int ps : pauseStartSec) {
                    if (sec >= ps && sec < ps + pauseDurationSec) {
                        isQuiet = true;
                        break;
                    }
                }
                out.write(isQuiet ? quietSec : loudSec);
            }
            out.flush();
        }
    }
}
