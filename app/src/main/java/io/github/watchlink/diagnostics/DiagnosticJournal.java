package io.github.watchlink.diagnostics;

import android.content.Context;
import android.util.AtomicFile;
import android.util.Log;
import io.github.watchlink.BuildConfig;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Each participant writes only its own no-backup directory. Hook callbacks only enqueue allowlisted metadata. */
public final class DiagnosticJournal {
    private static final ExecutorService IO = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "WatchLink-Diagnostics");
        thread.setDaemon(true);
        return thread;
    });
    private static volatile DiagnosticJournal current;

    /**
     * Events recorded before a Context is available are held here instead of being dropped.
     * A host process can fail before it ever obtains a Context (notably when the Application has
     * not been created yet), and losing those events is exactly what makes such failures
     * undiagnosable — the host section exports empty with no trace of what happened.
     */
    private static final ArrayDeque<String> PRE_INSTALL = new ArrayDeque<>();

    private final AtomicFile file;
    private final ArrayDeque<String> pending = new ArrayDeque<>();
    private boolean scheduled;

    private DiagnosticJournal(Context app) {
        file = new AtomicFile(new File(app.getNoBackupFilesDir(), BuildConfig.APPLICATION_ID + "-diagnostics-v1.txt"));
    }

    public static synchronized void install(Context app) {
        if (current != null || app == null) return;
        try {
            current = new DiagnosticJournal(app);
            // Replay anything captured before the host produced a usable Context.
            synchronized (PRE_INSTALL) {
                while (!PRE_INSTALL.isEmpty()) current.offer(PRE_INSTALL.removeFirst());
            }
        } catch (RuntimeException unavailable) { Log.w("WatchLink", "DIAGNOSTIC_STORAGE_UNAVAILABLE"); }
    }

    /**
     * Installs the journal as early as the host process allows.
     *
     * <p>Two locations are possible and the choice matters:</p>
     * <ol>
     *   <li>Host Application exists — use it, so the file lands in <em>that host's</em> no-backup
     *       directory and is returned over the authenticated diagnostics broadcast.</li>
     *   <li>Only the system context is available (the normal case inside {@code onPackageReady},
     *       which runs before the host Application is created) — write into the <em>module's own</em>
     *       data directory instead. The owner reads that file directly, so a host that dies before
     *       ever reaching {@code installReminder} still leaves evidence behind.</li>
     * </ol>
     *
     * <p>Without case 2 an early-failing host records into an in-memory buffer that is only flushed
     * by the very code that never ran, making the failure permanently invisible.</p>
     */
    public static void installEarly() {
        if (current != null) return;
        try {
            Class<?> activityThread = Class.forName("android.app.ActivityThread");
            Object app = activityThread.getMethod("currentApplication").invoke(null);
            if (app instanceof Context host && host.getApplicationContext() != null) {
                install(host.getApplicationContext());
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            /* Buffered until a real host Context arrives. */
        }
    }

    public static void record(String message) {
        String event = DiagnosticEvents.event(message);
        if (event == null) return;
        String row = System.currentTimeMillis() + " " + event;
        DiagnosticJournal store = current;
        if (store == null) {
            synchronized (PRE_INSTALL) {
                if (PRE_INSTALL.size() == DiagnosticEvents.LIMIT) PRE_INSTALL.removeFirst();
                PRE_INSTALL.addLast(row);
            }
            return;
        }
        store.offer(row);
    }

    private void offer(String row) {
        synchronized (pending) {
            DiagnosticEvents.append(pending, row);
            if (scheduled) return;
            scheduled = true;
        }
        IO.execute(() -> {
            synchronized (pending) { scheduled = false; }
            try { flush(); }
            catch (IOException | RuntimeException unavailable) { Log.w("WatchLink", "DIAGNOSTIC_STORAGE_UNAVAILABLE"); }
        });
    }

    static String snapshot() throws IOException {
        DiagnosticJournal store = current;
        if (store == null) throw new IOException("No diagnostic journal");
        return store.flush();
    }

    /**
     * Reads the owner-side early journals, if any were written. Hosts cannot write into the
     * module's data directory (different UID), so this normally returns empty; it is retained so a
     * future same-UID writer does not need a format change.
     */
    public static String readOwnerEarlyJournals(Context owner) {
        File dir = new File(owner.getNoBackupFilesDir().getParentFile(), "files");
        File[] files = dir.listFiles((d, name) -> name.startsWith(BuildConfig.APPLICATION_ID + "-diagnostics-v1-early"));
        if (files == null) return "";
        StringBuilder out = new StringBuilder();
        for (File file : files) {
            try {
                if (file.length() <= 0 || file.length() > DiagnosticEvents.MAX_TEXT) continue;
                String text = new String(java.nio.file.Files.readAllBytes(file.toPath()),
                        StandardCharsets.UTF_8);
                if (!text.isBlank()) out.append("\n[").append(file.getName()).append("]\n").append(text);
            } catch (IOException | RuntimeException unreadable) {
                /* Skip an unreadable or partially written early journal. */
            }
        }
        return out.toString();
    }

    static void onWorker(Runnable task) { IO.execute(task); }

    private synchronized String flush() throws IOException {
        ArrayDeque<String> rows;
        try (java.io.FileInputStream input = file.openRead()) {
            long length = input.getChannel().size();
            if (length <= DiagnosticEvents.MAX_TEXT) {
                byte[] bytes = new byte[(int) length];
                new java.io.DataInputStream(input).readFully(bytes);
                rows = DiagnosticEvents.read(new String(bytes, StandardCharsets.UTF_8));
            } else rows = new ArrayDeque<>();
        } catch (java.io.FileNotFoundException absent) {
            rows = new ArrayDeque<>();
        }
        ArrayDeque<String> batch;
        synchronized (pending) {
            if (pending.isEmpty()) return String.join("\n", rows);
            batch = new ArrayDeque<>(pending);
            pending.clear();
        }
        for (String row : batch) DiagnosticEvents.append(rows, row);
        String text = String.join("\n", rows);
        FileOutputStream out = null;
        try {
            out = file.startWrite();
            out.write(text.getBytes(StandardCharsets.UTF_8));
            file.finishWrite(out);
        } catch (IOException | RuntimeException failed) {
            file.failWrite(out);
            synchronized (pending) {
                for (String row : pending) DiagnosticEvents.append(batch, row);
                pending.clear();
                pending.addAll(batch);
            }
            throw failed;
        }
        return text;
    }
}
