package org.telegram.messenger.mirrly.media;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.exifinterface.media.ExifInterface;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FileLog;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Media Sanitizer for removing EXIF metadata, GPS geolocation coordinates,
 * device serial numbers, and hardware fingerprints prior to transmission.
 */
public final class MirrlyMediaSanitizer {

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

    private MirrlyMediaSanitizer() {
    }

    /**
     * Copies source image to destination and strips all GPS and sensitive device metadata.
     * Preserves image dimensions and orientation.
     *
     * @param sourcePath      Absolute path to source image.
     * @param destinationPath Absolute path to destination file in cache.
     * @return True if metadata was modified, false if skipped or failed.
     * @throws IOException If file copy or read/write fails.
     */
    public static boolean sanitizeImage(@NonNull String sourcePath, @NonNull String destinationPath) throws IOException {
        File sourceFile = new File(sourcePath);
        if (!sourceFile.exists()) {
            return false;
        }

        File destinationFile = new File(destinationPath);
        if (!AndroidUtilities.copyFile(sourceFile, destinationFile)) {
            destinationFile.delete();
            throw new IOException("Failed to copy source image from " + sourcePath + " to " + destinationPath);
        }

        try {
            ExifInterface exif = new ExifInterface(destinationFile.getAbsolutePath());
            boolean metadataChanged = false;

            // Preserve orientation before wiping
            String orientation = exif.getAttribute(ExifInterface.TAG_ORIENTATION);

            List<String> tagsToRemove = new ArrayList<>(GPS_TAGS.length + DEVICE_AND_METADATA_TAGS.length);
            tagsToRemove.addAll(Arrays.asList(GPS_TAGS));
            tagsToRemove.addAll(Arrays.asList(DEVICE_AND_METADATA_TAGS));

            for (String tag : tagsToRemove) {
                if (exif.getAttribute(tag) != null) {
                    try {
                        exif.setAttribute(tag, null);
                        metadataChanged = true;
                    } catch (Throwable ignored) {
                    }
                }
            }

            if (orientation != null) {
                exif.setAttribute(ExifInterface.TAG_ORIENTATION, orientation);
            }

            if (metadataChanged) {
                exif.saveAttributes();
                return true;
            }
        } catch (Throwable e) {
            FileLog.e(e);
            destinationFile.delete();
        }
        return false;
    }

    /**
     * Legacy compatibility wrapper matching removeGeolocation.
     */
    public static boolean removeGeolocation(@NonNull String sourcePath, @NonNull String destinationPath) throws IOException {
        return sanitizeImage(sourcePath, destinationPath);
    }
}
