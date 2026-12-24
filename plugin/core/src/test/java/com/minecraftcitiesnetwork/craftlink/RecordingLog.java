package com.minecraftcitiesnetwork.craftlink;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.jetbrains.annotations.NotNull;

/** A logger whose records a test can count, also while another thread logs. */
public final class RecordingLog extends Handler {

    public final List<LogRecord> records = new CopyOnWriteArrayList<>();
    public final Logger logger;

    public RecordingLog() {
        this.logger = Logger.getAnonymousLogger();
        this.logger.setUseParentHandlers(false);
        this.logger.addHandler(this);
    }

    public long count(@NotNull Level level) {
        return this.records.stream().filter(r -> r.getLevel().equals(level)).count();
    }

    /** Every message logged so far, oldest first. */
    public @NotNull List<String> messages() {
        return this.records.stream().map(LogRecord::getMessage).toList();
    }

    public @NotNull String last() {
        return this.records.get(this.records.size() - 1).getMessage();
    }

    @Override
    public void publish(@NotNull LogRecord record) {
        this.records.add(record);
    }

    @Override
    public void flush() {
    }

    @Override
    public void close() {
    }
}
