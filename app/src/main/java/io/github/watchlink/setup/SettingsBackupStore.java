package io.github.watchlink.setup;

import android.content.Context;
import android.content.SharedPreferences;
import androidx.annotation.NonNull;
import io.github.watchlink.BuildConfig;
import io.github.watchlink.diagnostics.DiagnosticJournal;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Map;

/**
 * Reads and writes the settings backup file, and applies an imported configuration through the
 * same LSPosed RemotePreferences group the hosts read.
 *
 * <p>Applying goes through the framework's {@link SharedPreferences} rather than a private store so
 * the change takes effect exactly like a UI toggle: hosts observe it through their existing
 * preference listener, with no restart and no second source of truth.</p>
 */
public final class SettingsBackupStore {
    private static final String DIR = "settings-backup";
    private static final long RETENTION_MS = 7L * 24 * 60 * 60 * 1000;

    /** Writes a backup and returns it; the caller shares it through the existing FileProvider. */
    public static File write(Context context, @NonNull Map<String, ?> values) throws IOException {
        String json = SettingsBackup.encode(values, BuildConfig.VERSION_NAME);
        File dir = new File(context.getCacheDir(), DIR);
        if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) {
            throw new IOException("无法创建备份目录");
        }
        prune(dir);
        File file = new File(dir, "HyperWatchLink-settings-" + timestamp() + ".json");
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(json.getBytes(StandardCharsets.UTF_8));
        } catch (IOException failed) {
            file.delete();
            throw failed;
        }
        DiagnosticJournal.record("SETTINGS_BACKUP_EXPORTED");
        return file;
    }

    /** Reads a picked file, bounded so a wrong selection cannot exhaust memory. */
    public static String read(File file) throws IOException {
        if (file == null || !file.isFile()) throw new IOException("无法读取所选文件");
        if (file.length() <= 0) throw new IOException("文件为空");
        if (file.length() > 256 * 1024) throw new IOException("文件过大");
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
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
        DiagnosticJournal.record("SETTINGS_BACKUP_IMPORTED accepted=" + values.size());
        return values.size();
    }

    private static void prune(File dir) {
        File[] files = dir.listFiles();
        if (files == null) return;
        long cutoff = System.currentTimeMillis() - RETENTION_MS;
        for (File old : files) {
            if (old.getName().startsWith("HyperWatchLink-settings-") && old.lastModified() < cutoff) {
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
