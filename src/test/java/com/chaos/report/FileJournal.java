package com.chaos.report;

import com.fasterxml.jackson.databind.SerializationFeature;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;

/** build/chaos/&lt;runId&gt;/journal.jsonl 에 한 줄씩 덧붙이는 저널. */
public final class FileJournal implements Journal {

    private final Path file;

    public FileJournal(Path file) {
        this.file = file;
    }

    @Override
    public synchronized void append(JournalEntry entry) {
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, CellStore.MAPPER.writer().without(SerializationFeature.INDENT_OUTPUT)
                    .writeValueAsString(entry) + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static List<JournalEntry> read(Path file) {
        List<JournalEntry> out = new ArrayList<>();
        if (!Files.exists(file)) {
            return out;
        }
        try {
            for (String line : Files.readAllLines(file)) {
                if (!line.isBlank()) {
                    out.add(CellStore.MAPPER.readValue(line, JournalEntry.class));
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out;
    }
}
