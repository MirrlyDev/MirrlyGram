package org.telegram.messenger.mirrly.media;

import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMetadataRetriever;
import android.media.MediaMuxer;
import android.os.Build;
import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.exifinterface.media.ExifInterface;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.Utilities;
import org.telegram.messenger.mirrly.MirrlyConfig;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Privacy-first media metadata sanitizer supporting lossless JPEG/PNG/WebP segment stripping,
 * selective EXIF wiping, clean MP4/MOV remuxing without location/device atoms, and filename scrubbing.
 */
public final class MirrlyMediaSanitizer {

    private static final int IO_BUFFER_SIZE = 32 * 1024;
    private static final int MUXER_BUFFER_SIZE = 512 * 1024;

    private static final String[] GPS_TAGS = {
            ExifInterface.TAG_GPS_LATITUDE,
            ExifInterface.TAG_GPS_LATITUDE_REF,
            ExifInterface.TAG_GPS_LONGITUDE,
            ExifInterface.TAG_GPS_LONGITUDE_REF,
            ExifInterface.TAG_GPS_ALTITUDE,
            ExifInterface.TAG_GPS_ALTITUDE_REF,
            ExifInterface.TAG_GPS_TIMESTAMP,
            ExifInterface.TAG_GPS_DATESTAMP,
            ExifInterface.TAG_GPS_PROCESSING_METHOD,
            ExifInterface.TAG_GPS_AREA_INFORMATION,
            ExifInterface.TAG_GPS_DOP,
            ExifInterface.TAG_GPS_MEASURE_MODE,
            ExifInterface.TAG_GPS_SPEED_REF,
            ExifInterface.TAG_GPS_SPEED,
            ExifInterface.TAG_GPS_TRACK_REF,
            ExifInterface.TAG_GPS_TRACK,
            ExifInterface.TAG_GPS_IMG_DIRECTION_REF,
            ExifInterface.TAG_GPS_IMG_DIRECTION,
            ExifInterface.TAG_GPS_MAP_DATUM,
            ExifInterface.TAG_GPS_DEST_LATITUDE_REF,
            ExifInterface.TAG_GPS_DEST_LATITUDE,
            ExifInterface.TAG_GPS_DEST_LONGITUDE_REF,
            ExifInterface.TAG_GPS_DEST_LONGITUDE,
            ExifInterface.TAG_GPS_DEST_BEARING_REF,
            ExifInterface.TAG_GPS_DEST_BEARING,
            ExifInterface.TAG_GPS_DEST_DISTANCE_REF,
            ExifInterface.TAG_GPS_DEST_DISTANCE,
            ExifInterface.TAG_GPS_STATUS,
            ExifInterface.TAG_GPS_DIFFERENTIAL
    };

    private static final String[] DEVICE_AND_METADATA_TAGS = {
            ExifInterface.TAG_MAKE,
            ExifInterface.TAG_MODEL,
            ExifInterface.TAG_SOFTWARE,
            ExifInterface.TAG_ARTIST,
            ExifInterface.TAG_COPYRIGHT,
            ExifInterface.TAG_IMAGE_DESCRIPTION,
            ExifInterface.TAG_USER_COMMENT,
            ExifInterface.TAG_MAKER_NOTE,
            ExifInterface.TAG_CAMERA_OWNER_NAME,
            ExifInterface.TAG_BODY_SERIAL_NUMBER,
            ExifInterface.TAG_LENS_MAKE,
            ExifInterface.TAG_LENS_MODEL,
            ExifInterface.TAG_LENS_SERIAL_NUMBER,
            ExifInterface.TAG_LENS_SPECIFICATION,
            ExifInterface.TAG_DEVICE_SETTING_DESCRIPTION,
            ExifInterface.TAG_SPECTRAL_SENSITIVITY
    };

    private static final String[] TIMESTAMP_AND_ID_TAGS = {
            ExifInterface.TAG_DATETIME,
            ExifInterface.TAG_DATETIME_ORIGINAL,
            ExifInterface.TAG_DATETIME_DIGITIZED,
            ExifInterface.TAG_SUBSEC_TIME,
            ExifInterface.TAG_SUBSEC_TIME_ORIGINAL,
            ExifInterface.TAG_SUBSEC_TIME_DIGITIZED,
            ExifInterface.TAG_OFFSET_TIME,
            ExifInterface.TAG_OFFSET_TIME_ORIGINAL,
            ExifInterface.TAG_OFFSET_TIME_DIGITIZED,
            ExifInterface.TAG_IMAGE_UNIQUE_ID
    };

    private MirrlyMediaSanitizer() {
    }

    public static String buildSanitizedFileName(@Nullable String prefix, @Nullable String extension) {
        String safePrefix = TextUtils.isEmpty(prefix) ? "media" : prefix;
        String token = Long.toHexString(Utilities.fastRandom.nextLong() & 0xFFFFFFFFL);
        String ext = extension == null ? "" : extension.trim().toLowerCase(Locale.ROOT);
        if (ext.startsWith(".")) {
            ext = ext.substring(1);
        }
        return ext.isEmpty() ? (safePrefix + "_" + token) : (safePrefix + "_" + token + "." + ext);
    }

    public static boolean sanitizeImage(@NonNull String sourcePath, @NonNull String destinationPath) throws IOException {
        return sanitizeFile(sourcePath, destinationPath, MirrlyConfig.getCleanMediaMask(), null);
    }

    public static boolean removeGeolocation(@NonNull String sourcePath, @NonNull String destinationPath) throws IOException {
        return sanitizeImage(sourcePath, destinationPath);
    }

    public static boolean sanitizeFile(
            @NonNull String sourcePath,
            @NonNull String destinationPath,
            int rulesMask,
            @Nullable String mimeType
    ) throws IOException {
        File sourceFile = new File(sourcePath);
        if (!sourceFile.exists() || !sourceFile.isFile() || sourceFile.length() <= 0) {
            return false;
        }
        int effectiveMask = rulesMask & MirrlyConfig.CLEAN_META_ALL;
        if (effectiveMask == 0) {
            return false;
        }

        File destinationFile = new File(destinationPath);
        FileKind kind = detectKind(sourceFile, mimeType);
        boolean modified = false;
        try {
            if (kind == FileKind.JPEG) {
                modified = sanitizeJpeg(sourceFile, destinationFile, effectiveMask);
            } else if (kind == FileKind.PNG) {
                modified = sanitizePng(sourceFile, destinationFile, effectiveMask);
            } else if (kind == FileKind.WEBP) {
                modified = sanitizeWebp(sourceFile, destinationFile, effectiveMask);
            } else if (kind == FileKind.MP4) {
                if ((effectiveMask & MirrlyConfig.CLEAN_META_VIDEO) != 0) {
                    modified = sanitizeMp4Remux(sourceFile, destinationFile);
                }
            } else {
                modified = sanitizeGenericExif(sourceFile, destinationFile, effectiveMask);
            }
        } catch (Throwable e) {
            FileLog.e(e);
            modified = false;
        }

        if (modified && destinationFile.exists() && destinationFile.length() > 0) {
            MirrlyConfig.recordMediaSanitized();
            return true;
        }
        if (destinationFile.exists()) {
            destinationFile.delete();
        }
        return false;
    }

    private enum FileKind {
        JPEG,
        PNG,
        WEBP,
        MP4,
        OTHER
    }

    private static FileKind detectKind(File file, @Nullable String mimeType) {
        byte[] header = new byte[12];
        int read = 0;
        try (InputStream is = new FileInputStream(file)) {
            while (read < header.length) {
                int r = is.read(header, read, header.length - read);
                if (r < 0) {
                    break;
                }
                read += r;
            }
        } catch (Throwable ignore) {
        }
        if (read >= 3 && (header[0] & 0xFF) == 0xFF && (header[1] & 0xFF) == 0xD8 && (header[2] & 0xFF) == 0xFF) {
            return FileKind.JPEG;
        }
        if (read >= 8
                && (header[0] & 0xFF) == 0x89 && header[1] == 'P' && header[2] == 'N' && header[3] == 'G'
                && header[4] == 0x0D && header[5] == 0x0A && header[6] == 0x1A && header[7] == 0x0A) {
            return FileKind.PNG;
        }
        if (read >= 12
                && header[0] == 'R' && header[1] == 'I' && header[2] == 'F' && header[3] == 'F'
                && header[8] == 'W' && header[9] == 'E' && header[10] == 'B' && header[11] == 'P') {
            return FileKind.WEBP;
        }
        if (read >= 8 && header[4] == 'f' && header[5] == 't' && header[6] == 'y' && header[7] == 'p') {
            return FileKind.MP4;
        }
        String lowerName = file.getName().toLowerCase(Locale.ROOT);
        String lowerMime = mimeType != null ? mimeType.toLowerCase(Locale.ROOT) : "";
        if (lowerMime.contains("mp4") || lowerMime.contains("quicktime") || lowerName.endsWith(".mp4") || lowerName.endsWith(".mov") || lowerName.endsWith(".m4v")) {
            return FileKind.MP4;
        }
        if (lowerMime.contains("jpeg") || lowerName.endsWith(".jpg") || lowerName.endsWith(".jpeg")) {
            return FileKind.JPEG;
        }
        if (lowerMime.contains("png") || lowerName.endsWith(".png")) {
            return FileKind.PNG;
        }
        if (lowerMime.contains("webp") || lowerName.endsWith(".webp")) {
            return FileKind.WEBP;
        }
        return FileKind.OTHER;
    }

    private static boolean sanitizeJpeg(File sourceFile, File destinationFile, int mask) throws IOException {
        boolean fullExifClean = (mask & MirrlyConfig.CLEAN_META_XMP_THUMB) != 0
                && (mask & MirrlyConfig.CLEAN_META_GPS) != 0
                && (mask & MirrlyConfig.CLEAN_META_DEVICE) != 0
                && (mask & MirrlyConfig.CLEAN_META_TIMESTAMPS) != 0;
        if (fullExifClean) {
            String orientation = null;
            try {
                ExifInterface srcExif = new ExifInterface(sourceFile.getAbsolutePath());
                orientation = srcExif.getAttribute(ExifInterface.TAG_ORIENTATION);
            } catch (Throwable ignore) {
            }
            if (stripJpegSegmentsLossless(sourceFile, destinationFile, true)) {
                if (!TextUtils.isEmpty(orientation) && !"1".equals(orientation) && !"0".equals(orientation)) {
                    try {
                        ExifInterface dstExif = new ExifInterface(destinationFile.getAbsolutePath());
                        dstExif.setAttribute(ExifInterface.TAG_ORIENTATION, orientation);
                        dstExif.saveAttributes();
                    } catch (Throwable e) {
                        FileLog.e(e);
                    }
                }
                return true;
            }
        }
        return sanitizeGenericExif(sourceFile, destinationFile, mask);
    }

    private static boolean stripJpegSegmentsLossless(File sourceFile, File destinationFile, boolean stripApp1) {
        boolean removedAny = false;
        File tempStrip = new File(destinationFile.getAbsolutePath() + ".strip");
        try (BufferedInputStream in = new BufferedInputStream(new FileInputStream(sourceFile), IO_BUFFER_SIZE);
             BufferedOutputStream out = new BufferedOutputStream(new FileOutputStream(tempStrip), IO_BUFFER_SIZE)) {
            int b0 = in.read();
            int b1 = in.read();
            if (b0 != 0xFF || b1 != 0xD8) {
                return false;
            }
            out.write(0xFF);
            out.write(0xD8);

            byte[] copyBuf = new byte[IO_BUFFER_SIZE];
            while (true) {
                int prefix = in.read();
                if (prefix == -1) {
                    break;
                }
                if (prefix != 0xFF) {
                    return false;
                }
                int marker = in.read();
                while (marker == 0xFF) {
                    marker = in.read();
                }
                if (marker == -1) {
                    break;
                }
                if (marker == 0xDA || marker == 0xD9) {
                    out.write(0xFF);
                    out.write(marker);
                    int r;
                    while ((r = in.read(copyBuf)) != -1) {
                        out.write(copyBuf, 0, r);
                    }
                    break;
                }
                if (marker == 0x00 || marker == 0x01 || (marker >= 0xD0 && marker <= 0xD8)) {
                    out.write(0xFF);
                    out.write(marker);
                    continue;
                }
                int lenHi = in.read();
                int lenLo = in.read();
                if (lenHi < 0 || lenLo < 0) {
                    return false;
                }
                int segLen = (lenHi << 8) | lenLo;
                if (segLen < 2) {
                    return false;
                }
                int payloadLen = segLen - 2;
                boolean drop = marker == 0xFE // COM
                        || marker == 0xED     // APP13 IPTC / Photoshop
                        || marker == 0xEC     // APP12 PictureInfo
                        || (stripApp1 && marker == 0xE1); // APP1 EXIF + thumbnail + XMP
                if (drop) {
                    if (!skipFully(in, payloadLen)) {
                        return false;
                    }
                    removedAny = true;
                } else {
                    out.write(0xFF);
                    out.write(marker);
                    out.write(lenHi);
                    out.write(lenLo);
                    if (!copyFixedBytes(in, out, payloadLen, copyBuf)) {
                        return false;
                    }
                }
            }
            out.flush();
        } catch (Throwable e) {
            FileLog.e(e);
            tempStrip.delete();
            return false;
        }
        if (removedAny && tempStrip.length() > 0) {
            if (destinationFile.exists()) {
                destinationFile.delete();
            }
            if (tempStrip.renameTo(destinationFile)) {
                return true;
            }
        }
        tempStrip.delete();
        return false;
    }

    private static boolean sanitizePng(File sourceFile, File destinationFile, int mask) {
        if ((mask & (MirrlyConfig.CLEAN_META_GPS | MirrlyConfig.CLEAN_META_DEVICE
                | MirrlyConfig.CLEAN_META_TIMESTAMPS | MirrlyConfig.CLEAN_META_XMP_THUMB)) == 0) {
            return false;
        }
        boolean removedAny = false;
        File tempStrip = new File(destinationFile.getAbsolutePath() + ".strip");
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(sourceFile), IO_BUFFER_SIZE));
             BufferedOutputStream out = new BufferedOutputStream(new FileOutputStream(tempStrip), IO_BUFFER_SIZE)) {
            byte[] sig = new byte[8];
            in.readFully(sig);
            out.write(sig);
            byte[] lenType = new byte[8];
            byte[] buf = new byte[IO_BUFFER_SIZE];
            while (true) {
                int r = readFullyCount(in, lenType);
                if (r == 0) {
                    break;
                }
                if (r < 8) {
                    return false;
                }
                int chunkLen = ((lenType[0] & 0xFF) << 24)
                        | ((lenType[1] & 0xFF) << 16)
                        | ((lenType[2] & 0xFF) << 8)
                        | (lenType[3] & 0xFF);
                if (chunkLen < 0) {
                    return false;
                }
                String type = new String(lenType, 4, 4, "US-ASCII");
                boolean drop = "eXIf".equals(type)
                        || "tEXt".equals(type)
                        || "zTXt".equals(type)
                        || "iTXt".equals(type)
                        || ("tIME".equals(type) && (mask & MirrlyConfig.CLEAN_META_TIMESTAMPS) != 0);
                long totalWithCrc = (long) chunkLen + 4L;
                if (drop) {
                    if (!skipFully(in, totalWithCrc)) {
                        return false;
                    }
                    removedAny = true;
                } else {
                    out.write(lenType);
                    if (!copyFixedBytes(in, out, totalWithCrc, buf)) {
                        return false;
                    }
                }
                if ("IEND".equals(type)) {
                    break;
                }
            }
            out.flush();
        } catch (Throwable e) {
            FileLog.e(e);
            tempStrip.delete();
            return false;
        }
        if (removedAny && tempStrip.length() > 0) {
            if (destinationFile.exists()) {
                destinationFile.delete();
            }
            if (tempStrip.renameTo(destinationFile)) {
                return true;
            }
        }
        tempStrip.delete();
        return false;
    }

    private static boolean sanitizeWebp(File sourceFile, File destinationFile, int mask) {
        if ((mask & (MirrlyConfig.CLEAN_META_GPS | MirrlyConfig.CLEAN_META_DEVICE
                | MirrlyConfig.CLEAN_META_TIMESTAMPS | MirrlyConfig.CLEAN_META_XMP_THUMB)) == 0) {
            return false;
        }
        boolean removedAny = false;
        File tempStrip = new File(destinationFile.getAbsolutePath() + ".strip");
        long writtenBytes = 12L;
        try (BufferedInputStream in = new BufferedInputStream(new FileInputStream(sourceFile), IO_BUFFER_SIZE);
             BufferedOutputStream out = new BufferedOutputStream(new FileOutputStream(tempStrip), IO_BUFFER_SIZE)) {
            byte[] riffHeader = new byte[12];
            if (readFullyCount(in, riffHeader) < 12) {
                return false;
            }
            out.write(riffHeader);

            byte[] chunkHeader = new byte[8];
            byte[] buf = new byte[IO_BUFFER_SIZE];
            while (true) {
                int hdrRead = readFullyCount(in, chunkHeader);
                if (hdrRead == 0) {
                    break;
                }
                if (hdrRead < 8) {
                    return false;
                }
                String fourCc = new String(chunkHeader, 0, 4, "US-ASCII");
                long chunkSize = (chunkHeader[4] & 0xFFL)
                        | ((chunkHeader[5] & 0xFFL) << 8)
                        | ((chunkHeader[6] & 0xFFL) << 16)
                        | ((chunkHeader[7] & 0xFFL) << 24);
                long paddedSize = chunkSize + (chunkSize & 1L);
                if ("EXIF".equals(fourCc) || "XMP ".equals(fourCc)) {
                    if (!skipFully(in, paddedSize)) {
                        return false;
                    }
                    removedAny = true;
                } else if ("VP8X".equals(fourCc) && paddedSize >= 4 && paddedSize <= 64) {
                    byte[] vp8x = new byte[(int) paddedSize];
                    if (readFullyCount(in, vp8x) < paddedSize) {
                        return false;
                    }
                    vp8x[0] = (byte) (vp8x[0] & ~(0x08 | 0x04));
                    out.write(chunkHeader);
                    out.write(vp8x);
                    writtenBytes += 8L + paddedSize;
                } else {
                    out.write(chunkHeader);
                    if (!copyFixedBytes(in, out, paddedSize, buf)) {
                        return false;
                    }
                    writtenBytes += 8L + paddedSize;
                }
            }
            out.flush();
        } catch (Throwable e) {
            FileLog.e(e);
            tempStrip.delete();
            return false;
        }
        if (removedAny && tempStrip.length() >= 12) {
            try (RandomAccessFile raf = new RandomAccessFile(tempStrip, "rw")) {
                long riffPayload = Math.max(4L, writtenBytes - 8L);
                raf.seek(4L);
                raf.write((int) (riffPayload & 0xFF));
                raf.write((int) ((riffPayload >>> 8) & 0xFF));
                raf.write((int) ((riffPayload >>> 16) & 0xFF));
                raf.write((int) ((riffPayload >>> 24) & 0xFF));
            } catch (Throwable e) {
                FileLog.e(e);
                tempStrip.delete();
                return false;
            }
            if (destinationFile.exists()) {
                destinationFile.delete();
            }
            if (tempStrip.renameTo(destinationFile)) {
                return true;
            }
        }
        tempStrip.delete();
        return false;
    }

    private static boolean sanitizeMp4Remux(File sourceFile, File destinationFile) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.JELLY_BEAN_MR2) {
            return false;
        }
        MediaExtractor extractor = null;
        MediaMuxer muxer = null;
        File tempFile = new File(destinationFile.getAbsolutePath() + ".remux.mp4");
        try {
            int rotation = 0;
            MediaMetadataRetriever mmr = new MediaMetadataRetriever();
            try {
                mmr.setDataSource(sourceFile.getAbsolutePath());
                String rot = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION);
                if (!TextUtils.isEmpty(rot)) {
                    rotation = Integer.parseInt(rot.trim());
                }
            } catch (Throwable ignore) {
            } finally {
                try {
                    mmr.release();
                } catch (Throwable ignore) {
                }
            }

            extractor = new MediaExtractor();
            extractor.setDataSource(sourceFile.getAbsolutePath());
            int trackCount = extractor.getTrackCount();
            if (trackCount <= 0) {
                return false;
            }

            muxer = new MediaMuxer(tempFile.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            if (rotation != 0) {
                muxer.setOrientationHint(rotation);
            }

            int[] trackMap = new int[trackCount];
            Arrays.fill(trackMap, -1);
            int addedTracks = 0;
            int maxBufSize = MUXER_BUFFER_SIZE;
            for (int i = 0; i < trackCount; i++) {
                MediaFormat format = extractor.getTrackFormat(i);
                String mime = format.getString(MediaFormat.KEY_MIME);
                if (mime != null && (mime.startsWith("video/") || mime.startsWith("audio/"))) {
                    if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                        maxBufSize = Math.max(maxBufSize, format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE));
                    }
                    int muxIdx = muxer.addTrack(format);
                    trackMap[i] = muxIdx;
                    extractor.selectTrack(i);
                    addedTracks++;
                }
            }
            if (addedTracks == 0) {
                return false;
            }

            muxer.start();
            ByteBuffer buffer = ByteBuffer.allocate(Math.min(4 * 1024 * 1024, maxBufSize));
            MediaCodec.BufferInfo bufferInfo = new MediaCodec.BufferInfo();
            while (true) {
                int sampleSize = extractor.readSampleData(buffer, 0);
                if (sampleSize < 0) {
                    break;
                }
                int trackIndex = extractor.getSampleTrackIndex();
                if (trackIndex >= 0 && trackIndex < trackMap.length && trackMap[trackIndex] >= 0) {
                    bufferInfo.offset = 0;
                    bufferInfo.size = sampleSize;
                    bufferInfo.presentationTimeUs = extractor.getSampleTime();
                    bufferInfo.flags = extractor.getSampleFlags();
                    muxer.writeSampleData(trackMap[trackIndex], buffer, bufferInfo);
                }
                extractor.advance();
            }
            muxer.stop();
            muxer.release();
            muxer = null;

            if (tempFile.exists() && tempFile.length() > 0) {
                if (destinationFile.exists()) {
                    destinationFile.delete();
                }
                if (tempFile.renameTo(destinationFile)) {
                    return true;
                }
            }
        } catch (Throwable e) {
            FileLog.e(e);
        } finally {
            if (muxer != null) {
                try {
                    muxer.release();
                } catch (Throwable ignore) {
                }
            }
            if (extractor != null) {
                try {
                    extractor.release();
                } catch (Throwable ignore) {
                }
            }
            if (tempFile.exists()) {
                tempFile.delete();
            }
        }
        return false;
    }

    private static boolean sanitizeGenericExif(File sourceFile, File destinationFile, int mask) throws IOException {
        if (!AndroidUtilities.copyFile(sourceFile, destinationFile)) {
            if (destinationFile.exists()) {
                destinationFile.delete();
            }
            throw new IOException("Failed to copy media to " + destinationFile.getAbsolutePath());
        }
        try {
            ExifInterface exif = new ExifInterface(destinationFile.getAbsolutePath());
            String orientation = exif.getAttribute(ExifInterface.TAG_ORIENTATION);

            List<String> tagsToRemove = new ArrayList<>();
            if ((mask & MirrlyConfig.CLEAN_META_GPS) != 0) {
                tagsToRemove.addAll(Arrays.asList(GPS_TAGS));
            }
            if ((mask & MirrlyConfig.CLEAN_META_DEVICE) != 0) {
                tagsToRemove.addAll(Arrays.asList(DEVICE_AND_METADATA_TAGS));
            }
            if ((mask & MirrlyConfig.CLEAN_META_TIMESTAMPS) != 0) {
                tagsToRemove.addAll(Arrays.asList(TIMESTAMP_AND_ID_TAGS));
            }
            if ((mask & MirrlyConfig.CLEAN_META_XMP_THUMB) != 0) {
                tagsToRemove.add(ExifInterface.TAG_XMP);
            }

            boolean metadataChanged = false;
            for (String tag : tagsToRemove) {
                if (exif.getAttribute(tag) != null) {
                    try {
                        exif.setAttribute(tag, null);
                        metadataChanged = true;
                    } catch (Throwable ignore) {
                    }
                }
            }

            if (orientation != null && metadataChanged) {
                exif.setAttribute(ExifInterface.TAG_ORIENTATION, orientation);
            }

            if (metadataChanged) {
                exif.saveAttributes();
                return true;
            }
        } catch (Throwable e) {
            FileLog.e(e);
        }
        destinationFile.delete();
        return false;
    }

    private static int readFullyCount(InputStream in, byte[] dst) throws IOException {
        int off = 0;
        while (off < dst.length) {
            int r = in.read(dst, off, dst.length - off);
            if (r < 0) {
                break;
            }
            off += r;
        }
        return off;
    }

    private static boolean skipFully(InputStream in, long count) throws IOException {
        long remaining = count;
        byte[] discard = null;
        while (remaining > 0) {
            long skipped = in.skip(remaining);
            if (skipped > 0) {
                remaining -= skipped;
            } else {
                if (discard == null) {
                    discard = new byte[4096];
                }
                int r = in.read(discard, 0, (int) Math.min(discard.length, remaining));
                if (r < 0) {
                    return false;
                }
                remaining -= r;
            }
        }
        return true;
    }

    private static boolean copyFixedBytes(InputStream in, BufferedOutputStream out, long count, byte[] buf) throws IOException {
        long remaining = count;
        while (remaining > 0) {
            int toRead = (int) Math.min(buf.length, remaining);
            int r = in.read(buf, 0, toRead);
            if (r < 0) {
                return false;
            }
            out.write(buf, 0, r);
            remaining -= r;
        }
        return true;
    }
}
