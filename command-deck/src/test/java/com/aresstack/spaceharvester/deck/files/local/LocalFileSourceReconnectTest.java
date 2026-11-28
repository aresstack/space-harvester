package com.aresstack.spaceharvester.deck.files.local;

import com.aresstack.spaceharvester.deck.files.FileAccessException;
import com.aresstack.spaceharvester.deck.files.FileEntry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Getrenntes Netzlaufwerk: Ohne Wiederherstellen meldet der Dateibrowser „Ordner nicht gefunden.“ (der Fehler aus dem
 * Bericht); nach {@code reconnect} ist der Ordner lesbar. {@code list} selbst verbindet nie (läuft auch auf der
 * Oberfläche, Übersicht des Chats).
 */
class LocalFileSourceReconnectTest {

    @TempDir
    Path root;

    @Test
    void withoutReconnectAMissingDriveIsNotFound() {
        LocalFileSource source = new LocalFileSource(FileSystems.getDefault(), root, () -> List.of());

        assertThatThrownBy(() -> source.list(root.resolve("laufwerk").toString()))
                .isInstanceOf(FileAccessException.class).hasMessage("Ordner nicht gefunden.");
    }

    @Test
    void aRestoredDriveIsListedRightAway() throws Exception {
        Path drive = root.resolve("laufwerk");
        LocalFileSource source = new LocalFileSource(FileSystems.getDefault(), root, () -> List.of(), location -> {
            // so wie „net use“: danach gibt es den Ordner
            try {
                Files.createDirectories(drive);
                Files.writeString(drive.resolve("liesmich.txt"), "da");
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return DriveReconnect.Outcome.restored();
        });

        assertThatThrownBy(() -> source.list(drive.toString())).hasMessage("Ordner nicht gefunden.");
        source.reconnect(drive.toString());
        List<FileEntry> entries = source.list(drive.toString());

        assertThat(entries).extracting(FileEntry::name).containsExactly("liesmich.txt");
    }

    @Test
    void aFailedReconnectShowsItsReason() {
        LocalFileSource source = new LocalFileSource(FileSystems.getDefault(), root, () -> List.of(),
                location -> DriveReconnect.Outcome.failed("Netzlaufwerk X: ließ sich nicht wiederherstellen."));

        assertThatThrownBy(() -> source.reconnect(root.resolve("laufwerk").toString()))
                .hasMessage("Netzlaufwerk X: ließ sich nicht wiederherstellen.");
    }

    @Test
    void anExistingFolderNeverTriggersReconnect() throws Exception {
        LocalFileSource source = new LocalFileSource(FileSystems.getDefault(), root, () -> List.of(), location -> {
            throw new AssertionError("kein Wiederherstellen für vorhandene Ordner");
        });

        source.reconnect(root.toString());
        assertThat(source.list(root.toString())).isEmpty();
    }
}
