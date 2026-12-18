package me.stella.common.logging;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.ConsoleHandler;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

public class OphanimLogger extends Logger {

    private static final String DEFAULT_NAME = "Ophanim";
    private static final AtomicReference<OphanimLogger> SHARED = new AtomicReference<>();
    private static final DateTimeFormatter TIMESTAMP_FORMATTER =
            DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss.SSS").withZone(ZoneId.systemDefault());

    private OphanimLogger(String name, Level level) {
        super(normalizeName(name), null);
        setUseParentHandlers(false);
        setLevel(normalizeLevel(level));
        installDefaultHandler();
    }

    public static OphanimLogger create(String name) {
        return create(name, Level.INFO);
    }

    public static OphanimLogger create(String name, Level level) {
        return new OphanimLogger(name, level);
    }

    public static OphanimLogger shared() {
        return shared(DEFAULT_NAME, Level.INFO);
    }

    public static OphanimLogger shared(String name, Level level) {
        OphanimLogger current = SHARED.get();
        if (current != null) {
            return current;
        }

        OphanimLogger created = new OphanimLogger(name, level);
        if (SHARED.compareAndSet(null, created)) {
            return created;
        }

        created.shutdown();
        return SHARED.get();
    }

    public static void shutdownShared() {
        OphanimLogger logger = SHARED.getAndSet(null);
        if (logger != null) {
            logger.shutdownHandlers();
        }
    }

    public void shutdown() {
        shutdownHandlers();
        SHARED.compareAndSet(this, null);
    }

    private void installDefaultHandler() {
        for (Handler handler : getHandlers()) {
            removeHandler(handler);
        }

        ConsoleHandler handler = new ConsoleHandler();
        handler.setLevel(Level.ALL);
        handler.setFormatter(new OphanimLogFormatter());
        addHandler(handler);
    }

    /** Replaces every handler (including the default console handler) with {@code handler}. */
    public void replaceHandler(Handler handler) {
        Objects.requireNonNull(handler, "handler");
        shutdownHandlers();
        addHandler(handler);
    }

    private void shutdownHandlers() {
        for (Handler handler : getHandlers()) {
            removeHandler(handler);
            try {
                handler.flush();
            } finally {
                handler.close();
            }
        }
    }

    private static String normalizeName(String name) {
        String normalized = Objects.requireNonNullElse(name, DEFAULT_NAME).trim();
        return normalized.isEmpty() ? DEFAULT_NAME : normalized;
    }

    private static Level normalizeLevel(Level level) {
        return level == null ? Level.INFO : level;
    }

    private static final class OphanimLogFormatter extends java.util.logging.Formatter {

        @Override
        public String format(LogRecord record) {
            StringBuilder builder = new StringBuilder(128);
            builder.append('[')
                    .append(TIMESTAMP_FORMATTER.format(Instant.ofEpochMilli(record.getMillis())))
                    .append("] [")
                    .append(record.getLevel().getName())
                    .append("] [")
                    .append(record.getLoggerName() == null ? DEFAULT_NAME : record.getLoggerName())
                    .append("] ")
                    .append(formatMessage(record))
                    .append(System.lineSeparator());

            Throwable thrown = record.getThrown();
            if (thrown != null) {
                StringWriter stackTrace = new StringWriter();
                thrown.printStackTrace(new PrintWriter(stackTrace));
                builder.append(stackTrace);
            }

            return builder.toString();
        }
    }
}
