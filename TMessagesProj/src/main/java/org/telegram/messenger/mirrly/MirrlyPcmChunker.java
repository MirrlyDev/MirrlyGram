package org.telegram.messenger.mirrly;

import androidx.annotation.NonNull;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Splits long 16-bit mono PCM streams into bounded chunks at the quietest speech pause inside
 * each target boundary window using O(1) memory via streaming window scans.
 */
final class MirrlyPcmChunker {

    private static final int BYTES_PER_SAMPLE = 2;
    private static final int FRAME_DURATION_MS = 20;
    private static final int SILENCE_WINDOW_FRAMES = 10; // 200 ms RMS smoothing window

    static final class PcmChunk {
        final long offsetBytes;
        final long lengthBytes;

        PcmChunk(long offsetBytes, long lengthBytes) {
            this.offsetBytes = offsetBytes;
            this.lengthBytes = lengthBytes;
        }
    }

    private MirrlyPcmChunker() {
    }

    @NonNull
    static List<PcmChunk> planChunks(
            @NonNull File pcmFile,
            int sampleRate,
            long maxSingleSessionMs,
            long minChunkMs,
            long maxChunkMs,
            long minTailMs
    ) {
        long fileLen = alignEven(pcmFile.length());
        if (fileLen <= 0 || sampleRate <= 0) {
            return Collections.emptyList();
        }
        long bytesPerMs = ((long) sampleRate * BYTES_PER_SAMPLE) / 1000L;
        if (bytesPerMs <= 0) {
            return Collections.singletonList(new PcmChunk(0L, fileLen));
        }

        long maxSingleBytes = alignEven(maxSingleSessionMs * bytesPerMs);
        if (fileLen <= maxSingleBytes) {
            return Collections.singletonList(new PcmChunk(0L, fileLen));
        }

        long minChunkBytes = alignEven(Math.max(5_000L, minChunkMs) * bytesPerMs);
        long maxChunkBytes = alignEven(Math.max(minChunkMs + 2_000L, maxChunkMs) * bytesPerMs);
        long minTailBytes = alignEven(Math.max(2_000L, minTailMs) * bytesPerMs);
        int frameBytes = (int) alignEven(Math.max(BYTES_PER_SAMPLE, FRAME_DURATION_MS * bytesPerMs));

        List<PcmChunk> chunks = new ArrayList<>();
        try (RandomAccessFile raf = new RandomAccessFile(pcmFile, "r")) {
            long cursor = 0L;
            while (fileLen - cursor > maxSingleBytes) {
                long remaining = fileLen - cursor;
                long searchStart = alignEven(cursor + minChunkBytes);
                long maxAllowedSplit = Math.min(cursor + maxChunkBytes, fileLen - minTailBytes);
                long searchEnd = alignEven(maxAllowedSplit);
                if (searchEnd <= searchStart) {
                    // Remaining tail fits inside one safe chunk or is too small to leave minTailBytes:
                    // split near the middle only if still above maxSingleBytes
                    if (remaining <= maxChunkBytes) {
                        break;
                    }
                    searchStart = alignEven(cursor + Math.max(BYTES_PER_SAMPLE, (remaining / 2L) - (4_000L * bytesPerMs)));
                    searchEnd = alignEven(Math.min(cursor + maxChunkBytes, fileLen - (2_000L * bytesPerMs)));
                    if (searchEnd <= searchStart) {
                        long hardSplit = alignEven(cursor + maxChunkBytes);
                        chunks.add(new PcmChunk(cursor, hardSplit - cursor));
                        cursor = hardSplit;
                        continue;
                    }
                }
                long splitOffset = findQuietestSplitOffset(raf, searchStart, searchEnd, frameBytes);
                if (splitOffset <= cursor || splitOffset >= fileLen) {
                    splitOffset = alignEven(cursor + maxChunkBytes);
                }
                chunks.add(new PcmChunk(cursor, splitOffset - cursor));
                cursor = splitOffset;
            }
            if (cursor < fileLen) {
                chunks.add(new PcmChunk(cursor, fileLen - cursor));
            }
        } catch (IOException ignored) {
            chunks.clear();
            long cursor = 0L;
            while (fileLen - cursor > maxSingleBytes) {
                long len = Math.min(maxChunkBytes, fileLen - cursor);
                chunks.add(new PcmChunk(cursor, len));
                cursor += len;
            }
            if (cursor < fileLen) {
                chunks.add(new PcmChunk(cursor, fileLen - cursor));
            }
        }
        return chunks;
    }

    private static long findQuietestSplitOffset(
            @NonNull RandomAccessFile raf,
            long searchStart,
            long searchEnd,
            int frameBytes
    ) throws IOException {
        long windowBytes = alignEven(searchEnd - searchStart);
        int frameCount = (int) (windowBytes / frameBytes);
        if (frameCount <= 1) {
            return alignEven(searchStart + (windowBytes / 2L));
        }

        double[] energies = new double[frameCount];
        byte[] buf = new byte[frameBytes];
        raf.seek(searchStart);
        for (int f = 0; f < frameCount; f++) {
            int read = readFullyUpTo(raf, buf, frameBytes);
            if (read < BYTES_PER_SAMPLE) {
                energies[f] = Double.MAX_VALUE;
                break;
            }
            energies[f] = meanSquareEnergy(buf, read);
        }

        int smoothFrames = Math.min(SILENCE_WINDOW_FRAMES, frameCount);
        double rolling = 0.0;
        for (int i = 0; i < smoothFrames; i++) {
            rolling += energies[i];
        }
        double bestEnergy = rolling;
        int bestStartFrame = 0;
        for (int i = smoothFrames; i < frameCount; i++) {
            rolling += energies[i] - energies[i - smoothFrames];
            if (rolling < bestEnergy) {
                bestEnergy = rolling;
                bestStartFrame = i - smoothFrames + 1;
            }
        }

        int midFrame = bestStartFrame + (smoothFrames / 2);
        return alignEven(searchStart + ((long) midFrame * frameBytes));
    }

    private static int readFullyUpTo(@NonNull RandomAccessFile raf, @NonNull byte[] buf, int target) throws IOException {
        int total = 0;
        while (total < target) {
            int n = raf.read(buf, total, target - total);
            if (n < 0) {
                break;
            }
            total += n;
        }
        return total;
    }

    private static double meanSquareEnergy(@NonNull byte[] pcmBytes, int len) {
        int samples = len / BYTES_PER_SAMPLE;
        if (samples <= 0) {
            return 0.0;
        }
        double sumSq = 0.0;
        for (int i = 0; i + 1 < len; i += 2) {
            short sample = (short) ((pcmBytes[i] & 0xFF) | (pcmBytes[i + 1] << 8));
            double norm = sample / 32768.0;
            sumSq += norm * norm;
        }
        return sumSq / samples;
    }

    private static long alignEven(long bytes) {
        return Math.max(0L, bytes & ~1L);
    }
}
