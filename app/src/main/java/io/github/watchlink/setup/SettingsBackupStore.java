package io.github.watchlink.setup;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import androidx.annotation.NonNull;
import io.github.watchlink.BuildConfig;
import io.github.watchlink.diagnostics.DiagnosticJournal;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * Writes a settings backup into the shared Downloads folder and applies an imported configuration
 * through the same LSPosed RemotePreferences group the hosts read.
 *
 * <p>On Android 10+ the file is inserted through {@link MediaStore} so it lands in Downloads with no
 * storage permission and stays visible to file managers after the app is uninstalled. Older devices
 * fall back to the app-specific external directory, which needs no permission either but is removed
 * on uninstall.</p>
 *
 * <p>Applying goes through the framework's {@link SharedPreferences} rather than a private store so
 * the change takes effect exactly like a UI toggle: hosts observe it through their existing
 * preference listener, with no restart and no second source of truth.</p>
 */
public final class SettingsBackupStore {
    private static final String DIR = "settings-backup";
    private static final String MIME_JSON = "application/json";
    private static final String FALLBACK_SUBDIR = "HyperWatchLink";
    /** MediaStore keeps every export forever; cap the visible clutter at a sane number per day. */
    private static final String FILE_PREFIX = "HyperWatchLink-settings-";

    /** Where a finished backup ended up, so the UI can tell the user precisely. */
    public record Saved(Uri uri, String displayPath) {}

    /**
     * Writes a backup into Downloads and returns its location. Throws when the insert fails, so the
     * caller never reports success for a file the user cannot find.
     *
     * <p>An empty map is rejected rather than written: a backup with no settings looks successful
     * but restores nothing, which is worse than a clear error.</p>
     */
    public static Saved write(Context context, @NonNull Map<String, ?> values) throws IOException {
        if (!SettingsBackup.hasExportableValue(values)) {
            throw new IOException("没有可导出的配置，请确认 LSPosed 已连接");
        }
        String json = SettingsBackup.encode(values, BuildConfig.VERSION_NAME);
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        String name = FILE_PREFIX + timestamp() + ".json";
        Saved saved = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                ? writeToDownloads(context, name, bytes)
                : writeToExternalDir(context, name, bytes);
        DiagnosticJournal.record("SETTINGS_BACKUP_EXPORTED");
        return saved;
    }

    /** Android 10+: MediaStore insert, no permission, survives uninstall. */
    private static Saved writeToDownloads(Context context, String name, byte[] bytes) throws IOException {
        ContentResolver resolver = context.getContentResolver();
        ContentValues meta = new ContentValues();
        meta.put(MediaStore.Downloads.DISPLAY_NAME, name);
        meta.put(MediaStore.Downloads.MIME_TYPE, MIME_JSON);
        meta.put(MediaStore.Downloads.RELATIVE_PATH,
                Environment.DIRECTORY_DOWNLOADS + "/" + FALLBACK_SUBDIR);
        meta.put(MediaStore.Downloads.IS_PENDING, 1);

        Uri target = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, meta);
        if (target == null) throw new IOException("无法在下载目录创建文件");
        try (OutputStream out = resolver.openOutputStream(target)) {
            if (out == null) throw new IOException("无法写入下载目录");
            out.write(bytes);
        } catch (IOException | RuntimeException failed) {
            // A half-written pending row would be invisible to the user but still occupy space.
            try { resolver.delete(target, null, null); } catch (RuntimeException ignored) { }
            throw failed instanceof IOException io ? io : new IOException(failed);
        }
        // Clearing IS_PENDING publishes the file; until then file managers cannot see it.
        ContentValues publish = new ContentValues();
        publish.put(MediaStore.Downloads.IS_PENDING, 0);
        try {
            resolver.update(target, publish, null, null);
        } catch (RuntimeException failed) {
            try { resolver.delete(target, null, null); } catch (RuntimeException ignored) { }
            throw new IOException("无法完成下载目录写入", failed);
        }
        return new Saved(target, "Download/" + FALLBACK_SUBDIR + "/" + name);
    }

    /** Pre-Q fallback: app-specific external dir, writable without any storage permission. */
    private static Saved writeToExternalDir(Context context, String name, byte[] bytes) throws IOException {
        File base = context.getExternalFilesDir(null);
        File dir = new File(base != null ? base : context.getFilesDir(), DIR);
        if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) {
            throw new IOException("无法创建备份目录");
        }
        prune(dir);
        File file = new File(dir, name);
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(bytes);
        } catch (IOException failed) {
            file.delete();
            throw failed;
        }
        return new Saved(Uri.fromFile(file), file.getAbsolutePath());
    }

    /**
     * Applies decoded values. Returns how many keys were written, or -1 when the framework is
     * unavailable. A single commit keeps the hosts from observing a half-applied configuration.
     */
    public static int apply(SharedPreferences prefs, Map<String, Object> values) {
        if (prefs == null || values.isEmpty()) return -1;
        SharedPreferences.Editor editor = prefs.edit();
        for (Map.Entry<String, Object> entry : values.entrySet()) {
            Object value = entry.getValue();
            if (value instanceof Boolean flag) editor.putBoolean(entry.getKey(), flag);
            else if (value instanceof Integer number) editor.putInt(entry.getKey(), number);
            else if (value instanceof String text) editor.putString(entry.getKey(), text);
        }
        editor.putLong(WatchLinkPrefs.KEY_UPDATED_AT, System.currentTimeMillis());
        if (!editor.commit()) return -1;
        DiagnosticJournal.record("SETTINGS_BACKUP_IMPORTED");
        return values.size();
    }

    private static void prune(File dir) {
        File[] files = dir.listFiles();
        if (files == null) return;
        long cutoff = System.currentTimeMillis() - 7L * 24 * 60 * 60 * 1000;
        for (File old : files) {
            if (old.getName().startsWith(FILE_PREFIX) && old.lastModified() < cutoff) {
                old.delete();
            }
        }
    }

    private static String timestamp() {
        return new java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US)
                .format(new java.util.Date());
    }

    private SettingsBackupStore() {}
}
