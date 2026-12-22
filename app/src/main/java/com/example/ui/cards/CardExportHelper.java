package com.example.ui.cards;

import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import androidx.core.content.FileProvider;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;

/**
 * Handles 1-click saving of rendered weather card PNGs to the Android Gallery (Pictures/Meghdoot)
 * using scoped MediaStore (zero broad storage permissions) and social media sharing via FileProvider.
 */
public final class CardExportHelper {

    private CardExportHelper() {}

    public static boolean saveBitmapToGallery(Context context, Bitmap bitmap, String baseFileName) {
        if (bitmap == null) return false;
        String safeName = baseFileName.replaceAll("[^a-zA-Z0-9_-]", "_") + "_" + System.currentTimeMillis() + ".png";

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContentValues values = new ContentValues();
            values.put(MediaStore.Images.Media.DISPLAY_NAME, safeName);
            values.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
            values.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Kaktarua");
            values.put(MediaStore.Images.Media.IS_PENDING, 1);

            Uri uri = context.getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
            if (uri == null) return false;
            try (OutputStream os = context.getContentResolver().openOutputStream(uri)) {
                if (os == null) return false;
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, os);
                values.clear();
                values.put(MediaStore.Images.Media.IS_PENDING, 0);
                context.getContentResolver().update(uri, values, null, null);
                return true;
            } catch (IOException e) {
                context.getContentResolver().delete(uri, null, null);
                return false;
            }
        } else {
            File dir = new File(context.getExternalFilesDir(Environment.DIRECTORY_PICTURES), "Kaktarua");
            if (!dir.exists() && !dir.mkdirs()) return false;
            File outFile = new File(dir, safeName);
            try (FileOutputStream fos = new FileOutputStream(outFile)) {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos);
                MediaScannerConnection.scanFile(context, new String[]{outFile.getAbsolutePath()},
                        new String[]{"image/png"}, null);
                return true;
            } catch (IOException e) {
                return false;
            }
        }
    }

    public static boolean shareBitmap(Context context, Bitmap bitmap, String baseFileName, String shareCaption) {
        if (bitmap == null) return false;
        try {
            File cacheDir = new File(context.getCacheDir(), "weather_cards");
            if (!cacheDir.exists() && !cacheDir.mkdirs()) return false;

            String safeName = baseFileName.replaceAll("[^a-zA-Z0-9_-]", "_") + ".png";
            File file = new File(cacheDir, safeName);
            try (FileOutputStream fos = new FileOutputStream(file)) {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos);
            }

            Uri contentUri = FileProvider.getUriForFile(
                    context,
                    context.getPackageName() + ".fileprovider",
                    file
            );

            Intent shareIntent = new Intent(Intent.ACTION_SEND);
            shareIntent.setType("image/png");
            shareIntent.putExtra(Intent.EXTRA_STREAM, contentUri);
            if (shareCaption != null && !shareCaption.isEmpty()) {
                shareIntent.putExtra(Intent.EXTRA_TEXT, shareCaption);
            }
            shareIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            context.startActivity(Intent.createChooser(shareIntent, "Share Weather Card"));
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}
