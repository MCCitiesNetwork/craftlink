package com.minecraftcitiesnetwork.craftlink.vote;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/** Reads and writes the file that keeps the waiting votes. Never on the server's main thread. */
final class VoteFile {

    private VoteFile() {
    }

    /**
     * @param votes oldest first
     * @param lastReceived when the last vote came, also when the forum has it already
     */
    record Contents(@NotNull List<PendingVote> votes, @Nullable Instant lastReceived) {
    }

    /** The file can be read, but isn't one that {@link #write} wrote whole. */
    static final class DamagedException extends Exception {

        DamagedException(@NotNull Throwable cause) {
            super(cause);
        }
    }

    /** What the file holds, or nothing when there is none. Fields it doesn't know are ignored. */
    static @NotNull Contents read(@NotNull Path file) throws IOException, DamagedException {
        if (Files.notExists(file)) {
            return new Contents(List.of(), null);
        }
        String text = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        try {
            JsonObject root = JsonParser.parseString(text).getAsJsonObject();
            List<PendingVote> votes = new ArrayList<>();
            for (JsonElement vote : root.getAsJsonArray("votes")) {
                votes.add(vote(vote.getAsJsonObject()));
            }
            JsonElement last = root.get("last_received");
            return new Contents(votes, last == null || last.isJsonNull() ? null : Instant.ofEpochSecond(last.getAsLong()));
        } catch (RuntimeException unreadable) {
            // Not JSON, or a field that is missing or of another type: Gson and the parsers here say so in many ways.
            throw new DamagedException(unreadable);
        }
    }

    private static @NotNull PendingVote vote(@NotNull JsonObject vote) {
        JsonElement player = vote.get("uuid");
        boolean found = player != null && !player.isJsonNull();
        return new PendingVote(UUID.fromString(vote.get("id").getAsString()), vote.get("name").getAsString(),
                vote.get("site").getAsString(), Instant.ofEpochSecond(vote.get("voted_at").getAsLong()),
                found ? UUID.fromString(player.getAsString()) : null, found ? vote.get("player_name").getAsString() : null);
    }

    /** Writes a new file and moves it into place, so that a crash leaves the old one or the new one whole. */
    static void write(@NotNull Path file, @NotNull Contents contents) throws IOException {
        JsonArray votes = new JsonArray();
        for (PendingVote vote : contents.votes()) {
            JsonObject item = new JsonObject();
            item.addProperty("id", vote.id().toString());
            item.addProperty("name", vote.typedName());
            item.addProperty("site", vote.site());
            item.addProperty("voted_at", vote.votedAt().getEpochSecond());
            if (vote.player() != null) {
                item.addProperty("uuid", vote.player().toString());
                item.addProperty("player_name", vote.playerName());
            }
            votes.add(item);
        }
        JsonObject root = new JsonObject();
        root.addProperty("last_received", contents.lastReceived() == null ? null : contents.lastReceived().getEpochSecond());
        root.add("votes", votes);

        Files.createDirectories(file.toAbsolutePath().getParent());
        Path fresh = file.resolveSibling(file.getFileName() + ".tmp");
        try (FileChannel channel = FileChannel.open(fresh, StandardOpenOption.CREATE, StandardOpenOption.WRITE,
                StandardOpenOption.TRUNCATE_EXISTING)) {
            ByteBuffer bytes = ByteBuffer.wrap(root.toString().getBytes(StandardCharsets.UTF_8));
            while (bytes.hasRemaining()) {
                channel.write(bytes);
            }
            // On the disk before the move, or a power cut could leave an empty file under the real name.
            channel.force(true);
        }
        try {
            Files.move(fresh, file, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException ex) {
            Files.move(fresh, file, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /** Moves a damaged file out of the way, beside it, never over one kept earlier. Returns where it is now. */
    static @NotNull Path setAside(@NotNull Path file, @NotNull Instant now) throws IOException {
        String name = "votes-damaged-" + now.getEpochSecond();
        Path kept = file.resolveSibling(name + ".json");
        for (int i = 2; Files.exists(kept); i++) {
            kept = file.resolveSibling(name + "-" + i + ".json");
        }
        return Files.move(file, kept);
    }
}
