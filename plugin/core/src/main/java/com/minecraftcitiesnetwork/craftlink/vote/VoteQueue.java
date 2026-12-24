package com.minecraftcitiesnetwork.craftlink.vote;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * The votes the forum doesn't have yet, oldest first, and the file that keeps them through a restart. Safe from
 * any thread: every method but {@link #close()} only changes the list in memory, and the file is read and written on
 * a thread of its own, one task at a time. Reading or writing that fails is tried again there until it works. Nothing
 * is written before the file has been read, so votes from before a restart are never lost to newer ones.
 */
public final class VoteQueue {

    static final int LIMIT = 10_000;
    static final Duration MAX_AGE = Duration.ofDays(30);
    private static final long CLOSE_LIMIT_SECONDS = 10;

    private final Path file;
    private final ScheduledExecutorService writer;
    private final Duration retry;
    private final Clock clock;
    private final Logger logger;

    // The rest is guarded by this object's lock, which is never held while the file is used.
    private Map<UUID, PendingVote> votes = new LinkedHashMap<>();
    private @Nullable Instant lastReceived;
    // Whether the list differs from the file, and whether the writer is about to look.
    private boolean unsaved;
    private boolean syncQueued;
    // Votes were dropped because the list was full, and it hasn't emptied since.
    private boolean full;

    // The rest is only used on the writer thread. Whether the file's votes are in the list, so that it may be replaced.
    private boolean loaded;
    private boolean retryQueued;
    // Each is logged once, until it works again.
    private boolean readFailed;
    private boolean writeFailed;

    /**
     * @param writer from {@link #writer()}; this stops it when it closes
     * @param retry how long to wait after the file couldn't be read or written
     */
    VoteQueue(@NotNull Path file, @NotNull ScheduledExecutorService writer, @NotNull Duration retry, @NotNull Clock clock, @NotNull Logger logger) {
        this.file = file;
        this.writer = writer;
        this.retry = retry;
        this.clock = clock;
        this.logger = logger;
        writer.execute(this::sync);
    }

    /** The queue kept in this file. The votes in it join the list a moment later, since they are read on another thread. */
    public static @NotNull VoteQueue open(@NotNull Path file, @NotNull Clock clock, @NotNull Logger logger) {
        return new VoteQueue(file, writer(), Duration.ofMinutes(1), clock, logger);
    }

    static @NotNull ScheduledExecutorService writer() {
        ScheduledThreadPoolExecutor writer = new ScheduledThreadPoolExecutor(1,
                Thread.ofPlatform().name("CraftLink votes").daemon(true).factory());
        // Closing drops the next try, and still runs what is due now.
        writer.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
        return writer;
    }

    /**
     * Adds a vote received now, unless no player can have the name or the site is blank.
     *
     * @param typedName as typed on the vote site
     */
    public void add(@Nullable String typedName, @Nullable String site) {
        Optional<String> name = VoteText.name(typedName);
        Optional<String> siteName = VoteText.site(site);
        if (name.isEmpty() || siteName.isEmpty()) {
            return;
        }
        // Whole seconds, as the file and the forum keep them.
        Instant now = this.clock.instant().truncatedTo(ChronoUnit.SECONDS);
        PendingVote vote = new PendingVote(UUID.randomUUID(), name.get(), siteName.get(), now, null, null);
        synchronized (this) {
            this.votes.put(vote.id(), vote);
            this.lastReceived = now;
            dropPastLimit();
            changed();
        }
    }

    synchronized @NotNull List<PendingVote> waiting() {
        return List.copyOf(this.votes.values());
    }

    synchronized int size() {
        return this.votes.size();
    }

    /** When the last vote came, also when the forum has it already, or null when none ever did. */
    synchronized @Nullable Instant lastReceived() {
        return this.lastReceived;
    }

    /** Keeps whose vote it is, so the name is looked up only once. */
    synchronized void found(@NotNull UUID id, @NotNull UUID player, @NotNull String name) {
        if (this.votes.computeIfPresent(id, (key, vote) -> vote.by(player, name)) != null) {
            changed();
        }
    }

    synchronized void remove(@NotNull Collection<UUID> ids) {
        boolean removed = false;
        for (UUID id : ids) {
            removed |= this.votes.remove(id) != null;
        }
        if (this.votes.size() <= LIMIT / 2) {
            this.full = false;
        }
        if (removed) {
            changed();
        }
    }

    /** Drops the votes that are too old. */
    synchronized void tidy() {
        Instant oldest = this.clock.instant().minus(MAX_AGE);
        int before = this.votes.size();
        this.votes.values().removeIf(vote -> vote.votedAt().isBefore(oldest));
        int dropped = before - this.votes.size();
        if (dropped > 0) {
            this.logger.warning("Votes dropped because the forum hasn't taken them in " + MAX_AGE.toDays() + " days: " + dropped + ".");
            changed();
        }
    }

    /** Saves what isn't in the file yet, and waits for it up to {@value #CLOSE_LIMIT_SECONDS} seconds. */
    public void close() {
        synchronized (this) {
            if (this.unsaved) {
                queueSync();
            }
        }
        this.writer.shutdown();
        try {
            if (!this.writer.awaitTermination(CLOSE_LIMIT_SECONDS, TimeUnit.SECONDS)) {
                this.writer.shutdownNow();
                this.logger.severe("Saving the waiting votes took too long, so the last ones may be lost.");
            }
        } catch (InterruptedException ex) {
            this.writer.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    private void dropPastLimit() {
        Iterator<PendingVote> oldest = this.votes.values().iterator();
        while (this.votes.size() > LIMIT) {
            oldest.next();
            oldest.remove();
            if (!this.full) {
                this.full = true;
                this.logger.warning("Over " + LIMIT + " votes are waiting for the forum, so the oldest are dropped.");
            }
        }
    }

    private void changed() {
        this.unsaved = true;
        queueSync();
    }

    /** One write takes everything that changed before it starts, so a burst of votes costs few. */
    private void queueSync() {
        if (this.syncQueued) {
            return;
        }
        try {
            this.writer.execute(this::sync);
            this.syncQueued = true;
        } catch (RejectedExecutionException closed) {
            // Closed already: the server is stopping.
            this.logger.fine("Not saving votes: CraftLink is stopping.");
        }
    }

    // On the writer thread

    /** Brings the list and the file together: reads the file once, then writes what has changed. */
    private void sync() {
        synchronized (this) {
            this.syncQueued = false;
        }
        if (!(this.loaded || load()) || !save()) {
            tryLater();
        }
    }

    private void tryLater() {
        if (this.retryQueued) {
            return;
        }
        try {
            this.writer.schedule(() -> {
                this.retryQueued = false;
                sync();
            }, this.retry.toMillis(), TimeUnit.MILLISECONDS);
            this.retryQueued = true;
        } catch (RejectedExecutionException closed) {
            // This was the last try.
            this.logger.fine("Not trying again to save votes: CraftLink is stopping.");
        }
    }

    /** Returns whether the file is out of the way: read, or damaged and renamed. */
    private boolean load() {
        VoteFile.Contents saved;
        try {
            saved = readOrSetAside();
        } catch (IOException ex) {
            if (!this.readFailed) {
                this.readFailed = true;
                this.logger.log(Level.SEVERE, "Could not read " + this.file.getFileName() + ", the file with waiting votes. Trying "
                        + "again until it works. Votes received until then are lost if the server stops before the forum has them.", ex);
            }
            return false;
        }
        synchronized (this) {
            Map<UUID, PendingVote> all = new LinkedHashMap<>();
            saved.votes().forEach(vote -> all.put(vote.id(), vote));
            // Received before the file was read, so they are newer.
            all.putAll(this.votes);
            this.votes = all;
            if (this.lastReceived == null) {
                this.lastReceived = saved.lastReceived();
            }
            dropPastLimit();
        }
        this.loaded = true;
        return true;
    }

    private @NotNull VoteFile.Contents readOrSetAside() throws IOException {
        try {
            return VoteFile.read(this.file);
        } catch (VoteFile.DamagedException damaged) {
            Path kept = VoteFile.setAside(this.file, this.clock.instant());
            this.logger.log(Level.SEVERE, "The file with waiting votes is damaged, so CraftLink starts a new one. The old one is now "
                    + kept.getFileName() + ".", damaged);
            return new VoteFile.Contents(List.of(), null);
        }
    }

    /** Returns whether the file now holds what the list held. */
    private boolean save() {
        VoteFile.Contents contents;
        synchronized (this) {
            if (!this.unsaved) {
                return true;
            }
            this.unsaved = false;
            contents = new VoteFile.Contents(List.copyOf(this.votes.values()), this.lastReceived);
        }
        try {
            VoteFile.write(this.file, contents);
            this.writeFailed = false;
            return true;
        } catch (IOException ex) {
            synchronized (this) {
                this.unsaved = true;
            }
            if (!this.writeFailed) {
                this.writeFailed = true;
                this.logger.log(Level.SEVERE, "Could not save the waiting votes. Trying again until it works.", ex);
            }
            return false;
        }
    }
}
