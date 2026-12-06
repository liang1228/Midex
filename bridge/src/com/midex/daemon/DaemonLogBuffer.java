package com.midex.daemon;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Locale;

/**
 * Bounded in-memory ring buffer teeing standalone daemon stdout/stderr for in-app diagnostics.
 * Pure Java 11 and JVM unit-testable.
 */
public final class DaemonLogBuffer {
    public static final int DEFAULT_MAX_LINES = 400;
    public static final int DEFAULT_MAX_BYTES = 128 * 1024;
    private static final int MAX_SINGLE_LINE_CHARS = 1024;

    private static final DaemonLogBuffer GLOBAL = new DaemonLogBuffer(DEFAULT_MAX_LINES, DEFAULT_MAX_BYTES);
    private static volatile boolean sInstalled;

    private final int maxLines;
    private final int maxBytes;
    private final ArrayDeque<String> lines = new ArrayDeque<>();
    private final SimpleDateFormat timeFormat = new SimpleDateFormat("HH:mm:ss.SSS", Locale.US);
    private int totalBytes;

    public DaemonLogBuffer(int maxLines, int maxBytes) {
        this.maxLines = Math.max(16, maxLines);
        this.maxBytes = Math.max(4096, maxBytes);
    }

    public static DaemonLogBuffer global() {
        return GLOBAL;
    }

    /**
     * Tees System.out and System.err into the global ring buffer while preserving the underlying
     * streams (e.g. redirection to /data/local/tmp/midex.log). Only invoke in standalone daemon.
     */
    public static synchronized void installSystemStreamTee() {
        if (sInstalled) return;
        sInstalled = true;
        PrintStream origOut = System.out;
        PrintStream origErr = System.err;
        System.setOut(new PrintStream(new TeeOutputStream(origOut, GLOBAL, "I"), true, StandardCharsets.UTF_8));
        System.setErr(new PrintStream(new TeeOutputStream(origErr, GLOBAL, "E"), true, StandardCharsets.UTF_8));
    }

    public synchronized void appendLine(String level, String line) {
        if (line == null) return;
        String trimmed = line.replace("\r", "");
        if (trimmed.isEmpty()) return;
        if (trimmed.length() > MAX_SINGLE_LINE_CHARS) {
            trimmed = trimmed.substring(0, MAX_SINGLE_LINE_CHARS) + "...";
        }
        String ts = timeFormat.format(new Date());
        String formatted = ts + " [" + (level == null ? "I" : level) + "] " + trimmed;
        int entryBytes = formatted.getBytes(StandardCharsets.UTF_8).length + 1;
        lines.addLast(formatted);
        totalBytes += entryBytes;
        while (lines.size() > maxLines || (totalBytes > maxBytes && lines.size() > 1)) {
            String evicted = lines.pollFirst();
            if (evicted != null) {
                totalBytes -= evicted.getBytes(StandardCharsets.UTF_8).length + 1;
            }
        }
    }

    public synchronized int size() {
        return lines.size();
    }

    public synchronized String snapshotText(int requestedMaxLines) {
        int limit = requestedMaxLines <= 0 ? maxLines : Math.min(requestedMaxLines, maxLines);
        if (lines.isEmpty()) return "";
        int skip = Math.max(0, lines.size() - limit);
        StringBuilder sb = new StringBuilder();
        int idx = 0;
        for (String line : lines) {
            if (idx++ < skip) continue;
            if (sb.length() > 0) sb.append('\n');
            sb.append(line);
        }
        return sb.toString();
    }

    public synchronized void clear() {
        lines.clear();
        totalBytes = 0;
    }

    /**
     * Reads the trailing UTF-8 text from the first readable log file, capped at {@code maxBytes}.
     */
    public static String readTailFromFiles(int maxBytes, String... paths) {
        if (paths == null || maxBytes <= 0) return "";
        for (String path : paths) {
            if (path == null || path.isEmpty()) continue;
            File file = new File(path);
            if (!file.isFile() || !file.canRead() || file.length() <= 0L) continue;
            try (RandomAccessFile raf = new RandomAccessFile(file, "r")) {
                long len = raf.length();
                long start = Math.max(0L, len - maxBytes);
                int toRead = (int) (len - start);
                byte[] buf = new byte[toRead];
                raf.seek(start);
                raf.readFully(buf);
                String text = new String(buf, StandardCharsets.UTF_8);
                if (start > 0L) {
                    int nl = text.indexOf('\n');
                    if (nl >= 0 && nl + 1 < text.length()) {
                        text = text.substring(nl + 1);
                    }
                }
                if (!text.trim().isEmpty()) return text;
            } catch (IOException ignored) {
            }
        }
        return "";
    }

    private static final class TeeOutputStream extends OutputStream {
        private final PrintStream delegate;
        private final DaemonLogBuffer buffer;
        private final String level;
        private final ByteArrayOutputStream lineBuf = new ByteArrayOutputStream(256);

        TeeOutputStream(PrintStream delegate, DaemonLogBuffer buffer, String level) {
            this.delegate = delegate;
            this.buffer = buffer;
            this.level = level;
        }

        @Override
        public synchronized void write(int b) {
            delegate.write(b);
            if (b == '\n') {
                flushLine();
            } else if (lineBuf.size() < MAX_SINGLE_LINE_CHARS * 2) {
                lineBuf.write(b);
            }
        }

        @Override
        public synchronized void write(byte[] b, int off, int len) {
            delegate.write(b, off, len);
            for (int i = off; i < off + len; i++) {
                byte ch = b[i];
                if (ch == '\n') {
                    flushLine();
                } else if (lineBuf.size() < MAX_SINGLE_LINE_CHARS * 2) {
                    lineBuf.write(ch);
                }
            }
        }

        @Override
        public synchronized void flush() {
            delegate.flush();
        }

        private void flushLine() {
            if (lineBuf.size() == 0) return;
            String line = new String(lineBuf.toByteArray(), StandardCharsets.UTF_8);
            lineBuf.reset();
            buffer.appendLine(level, line);
        }
    }
}
