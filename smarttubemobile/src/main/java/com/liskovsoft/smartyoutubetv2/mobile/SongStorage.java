package com.liskovsoft.smartyoutubetv2.mobile;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import android.util.Log;

import androidx.annotation.RequiresApi;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * Dónde quedan las canciones: Música/RepMe/Artista/Álbum/Canción. Desde Android 10 es la carpeta pública (MediaStore,
 * sin permisos); antes exigiría permiso, así que es el mismo árbol dentro de la carpeta privada.
 */
final class SongStorage {
    private static final String TAG = "SongStorage";
    private static final String ROOT = "RepMe";
    private static final int MAX_COPIES = 99;

    private SongStorage() {
    }

    static File privateDir(Context context) {
        File dir = context.getExternalFilesDir(Environment.DIRECTORY_MUSIC);
        return dir != null ? dir : context.getFilesDir();
    }

    /**
     * Copia el audio completo a su sitio, sin pisar nada, y devuelve su uri. No borra el original. Si falla no
     * queda nada a medias.
     */
    static String save(Context context, File source, String[] folders, String title, String extension) throws IOException {
        StringBuilder path = new StringBuilder(ROOT);
        for (String folder : folders) {
            path.append('/').append(folder);
        }
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                ? saveShared(context, source, path.toString(), title, extension)
                : savePrivate(context, source, path.toString(), title, extension);
    }

    private static String savePrivate(Context context, File source, String path, String title, String extension)
            throws IOException {
        File dir = new File(privateDir(context), path);
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw new IOException("sin carpeta");
        }
        File target = new File(dir, fileName(title, 1, extension));
        for (int n = 2; target.exists() && n <= MAX_COPIES; n++) {
            target = new File(dir, fileName(title, n, extension));
        }
        if (target.exists()) {
            throw new IOException("demasiados nombres repetidos");
        }
        boolean done = false;
        try (OutputStream out = new FileOutputStream(target)) {
            copy(source, out);
            done = true;
        } finally {
            if (!done || target.length() != source.length()) {
                target.delete();
            }
        }
        if (!target.isFile()) {
            throw new IOException("copia incompleta");
        }
        return Uri.fromFile(target).toString();
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private static String saveShared(Context context, File source, String path, String title, String extension)
            throws IOException {
        // MediaStore no admite audio/webm en Música (ni .webm, que toma por video). WebM es Matroska: se guarda tal
        // cual como .mka, que sí es audio
        boolean webm = ".webm".equals(extension);
        if (webm) {
            extension = ".mka";
        }
        String relative = Environment.DIRECTORY_MUSIC + "/" + path + "/";
        File folder = new File(Environment.getExternalStorageDirectory(), relative);
        int n = 1;
        while (n < MAX_COPIES && new File(folder, fileName(title, n, extension)).exists()) {
            n++;
        }

        ContentResolver resolver = context.getContentResolver();
        ContentValues values = new ContentValues();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, fileName(title, n, extension));
        values.put(MediaStore.MediaColumns.MIME_TYPE, webm ? "audio/x-matroska" : "audio/mp4");
        values.put(MediaStore.MediaColumns.RELATIVE_PATH, relative);
        values.put(MediaStore.MediaColumns.IS_PENDING, 1);
        Uri uri = null;
        boolean done = false;
        try {
            uri = resolver.insert(collection(), values);
            if (uri == null) {
                throw new IOException("MediaStore no creó el archivo");
            }
            try (OutputStream out = resolver.openOutputStream(uri)) {
                if (out == null) {
                    throw new IOException("MediaStore no abrió el archivo");
                }
                copy(source, out);
            }
            if (size(context, uri.toString()) != source.length()) {
                throw new IOException("copia incompleta");
            }
            values.clear();
            values.put(MediaStore.MediaColumns.IS_PENDING, 0);
            if (resolver.update(uri, values, null, null) != 1) {
                throw new IOException("MediaStore no publicó el archivo");
            }
            number(resolver, uri, title, n, extension);
            done = true;
            return uri.toString();
        } catch (RuntimeException e) { // MediaStore responde con IllegalArgumentException, IllegalStateException…
            throw new IOException(e.getClass().getSimpleName());
        } finally {
            if (!done && uri != null) {
                resolver.delete(uri, null, null);
            }
        }
    }

    /**
     * Los archivos de otras apps no se pueden consultar: si el nombre ya era de uno, MediaStore publica como
     * «Título (1)». Se cambia al siguiente número libre; si no se puede, queda el que puso, que tampoco pisa nada.
     */
    @RequiresApi(Build.VERSION_CODES.Q)
    private static void number(ContentResolver resolver, Uri uri, String title, int n, String extension) {
        try {
            for (int tries = 0; tries < 5 && !fileName(title, n, extension).equals(displayName(resolver, uri)); tries++) {
                ContentValues values = new ContentValues();
                values.put(MediaStore.MediaColumns.DISPLAY_NAME, fileName(title, ++n, extension));
                resolver.update(uri, values, null, null);
            }
        } catch (RuntimeException e) {
            Log.d(TAG, "Quedó con el nombre de MediaStore: " + e.getClass().getSimpleName());
        }
    }

    private static String displayName(ContentResolver resolver, Uri uri) {
        try (Cursor cursor = resolver.query(uri, new String[]{MediaStore.MediaColumns.DISPLAY_NAME}, null, null, null)) {
            return cursor != null && cursor.moveToFirst() ? cursor.getString(0) : null;
        }
    }

    /** Borra las copias propias que quedaron a medias por una app cerrada mientras guardaba. */
    static void deletePending(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return;
        }
        ContentResolver resolver = context.getContentResolver();
        String where = MediaStore.MediaColumns.IS_PENDING + "=1 AND " + MediaStore.MediaColumns.OWNER_PACKAGE_NAME
                + "=? AND " + MediaStore.MediaColumns.RELATIVE_PATH + " LIKE ?";
        String[] args = {context.getPackageName(), Environment.DIRECTORY_MUSIC + "/" + ROOT + "/%"};
        try (Cursor cursor = resolver.query(MediaStore.setIncludePending(collection()),
                new String[]{MediaStore.MediaColumns._ID}, where, args, null)) {
            while (cursor != null && cursor.moveToNext()) {
                resolver.delete(Uri.withAppendedPath(collection(), cursor.getString(0)), null, null);
            }
        } catch (RuntimeException e) {
            Log.d(TAG, "No se pudieron limpiar las copias a medias: " + e.getClass().getSimpleName());
        }
    }

    /** Tamaño del archivo, o -1 si ya no está. Barato: una consulta, sin leer contenido. */
    static long size(Context context, String uriString) {
        Uri uri = Uri.parse(uriString);
        if ("file".equals(uri.getScheme())) {
            File file = new File(uri.getPath());
            return file.isFile() ? file.length() : -1;
        }
        try (ParcelFileDescriptor file = context.getContentResolver().openFileDescriptor(uri, "r")) {
            return file != null ? file.getStatSize() : -1;
        } catch (IOException | RuntimeException e) {
            return -1;
        }
    }

    /** Borra solo ese archivo; false si sigue ahí. */
    static boolean delete(Context context, String uriString) {
        Uri uri = Uri.parse(uriString);
        if ("file".equals(uri.getScheme())) {
            File file = new File(uri.getPath());
            return file.delete() || !file.exists();
        }
        try {
            return context.getContentResolver().delete(uri, null, null) > 0 || size(context, uriString) < 0;
        } catch (RuntimeException e) { // SecurityException: tras reinstalar, el archivo ya no es de la app
            Log.d(TAG, "No se pudo borrar: " + e.getClass().getSimpleName());
            return false;
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private static Uri collection() {
        return MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
    }

    private static String fileName(String title, int n, String extension) {
        return n == 1 ? title + extension : title + " (" + n + ")" + extension;
    }

    private static void copy(File source, OutputStream out) throws IOException {
        try (InputStream in = new FileInputStream(source)) {
            byte[] buffer = new byte[64 * 1024];
            for (int read; (read = in.read(buffer)) >= 0; ) {
                out.write(buffer, 0, read);
            }
        }
    }
}
