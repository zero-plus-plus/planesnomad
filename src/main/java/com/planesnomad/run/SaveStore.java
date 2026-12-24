package com.planesnomad.run;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.Optional;

/**
 * The save files, as JSON in one folder ({@code saves/} beside the game, or
 * {@code -Dplanesnomad.saves=<folder>}):
 * <ul>
 *   <li>{@code profile.json}: the {@link Profile} (name, past runs, unlocks)</li>
 *   <li>{@code run.json}: the {@link RunState} of the run in progress, if any</li>
 * </ul>
 * Files are written to a temporary file first and then moved over the old one, so a crash
 * while saving leaves the previous save intact. A file from a newer version of the game is
 * refused rather than read wrongly.
 */
public final class SaveStore {

    static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    private final Path dir;

    /** A save file that can't be used (unreadable, damaged, or from a newer game). */
    public static final class SaveException extends Exception {
        public SaveException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    public SaveStore(Path dir) {
        this.dir = dir;
    }

    /**
     * The folder in {@code -Dplanesnomad.saves}; else, when the game runs from a test-build
     * install ({@code <install>/versions/<version>/}, replaced on every update), the install's
     * {@code saves} folder, so updates keep the saves; else {@code saves} in the current folder.
     */
    public static SaveStore fromSystemProperty() {
        String p = System.getProperty("planesnomad.saves");
        if (p != null && !p.isBlank()) {
            return new SaveStore(Paths.get(p));
        }
        return new SaveStore(defaultFolder(Paths.get("").toAbsolutePath()));
    }

    /** The saves folder for a game started in {@code workingDir} (see {@link #fromSystemProperty}). */
    static Path defaultFolder(Path workingDir) {
        Path versions = workingDir.getParent();
        if (versions != null && versions.getFileName() != null && versions.getFileName().toString().equals("versions")
            && versions.getParent() != null && Files.exists(versions.getParent().resolve("current.txt"))) {
            return versions.getParent().resolve("saves");
        }
        return workingDir.resolve("saves");
    }

    public Path folder() {
        return dir;
    }

    public Path profileFile() {
        return dir.resolve("profile.json");
    }

    public Path runFile() {
        return dir.resolve("run.json");
    }

    /** The profile, or a new empty one if there is none yet. */
    public Profile loadProfile() throws SaveException {
        Path f = profileFile();
        if (!Files.exists(f)) {
            return new Profile();
        }
        return read(f, Profile.class, Profile.VERSION).normalize();
    }

    public void saveProfile(Profile profile) throws IOException {
        write(profileFile(), GSON.toJson(profile));
    }

    public boolean hasRun() {
        return Files.exists(runFile());
    }

    /** The run in progress, as of the start of its current node; empty if there is none. */
    public Optional<RunState> loadRun() throws SaveException {
        Path f = runFile();
        if (!Files.exists(f)) {
            return Optional.empty();
        }
        return Optional.of(read(f, RunState.class, RunState.VERSION).normalize());
    }

    public void saveRun(RunState run) throws IOException {
        write(runFile(), GSON.toJson(run));
    }

    /** Removes the run in progress (it ended). */
    public void deleteRun() throws IOException {
        Files.deleteIfExists(runFile());
    }

    private static <T> T read(Path f, Class<T> type, int supported) throws SaveException {
        String text;
        try {
            text = Files.readString(f, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new SaveException("Can't read " + f + ": " + e.getMessage(), e);
        }
        try {
            JsonObject obj = JsonParser.parseString(text).getAsJsonObject();
            int version = obj.has("version") ? obj.get("version").getAsInt() : 1;
            if (version > supported) {
                throw new SaveException(f.getFileName() + " was saved by a newer version of the game (format "
                    + version + ", this version reads up to " + supported + ")", null);
            }
            // Older formats would be converted here, step by step, before reading.
            T value = GSON.fromJson(obj, type);
            if (value == null) {
                throw new SaveException(f + " is empty", null);
            }
            return value;
        } catch (JsonParseException | IllegalStateException | UnsupportedOperationException e) {
            throw new SaveException(f + " is damaged and can't be read: " + e.getMessage(), e);
        }
    }

    private void write(Path f, String json) throws IOException {
        Files.createDirectories(dir);
        Path tmp = f.resolveSibling(f.getFileName() + ".tmp");
        Files.writeString(tmp, json + System.lineSeparator(), StandardCharsets.UTF_8);
        try {
            Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
