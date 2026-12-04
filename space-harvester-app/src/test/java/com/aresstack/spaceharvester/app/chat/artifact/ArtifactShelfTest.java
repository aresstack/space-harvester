package com.aresstack.spaceharvester.app.chat.artifact;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Die Ordnung des Benutzers über den Artefakten (ADR 0053 §5): flach im Speicher, als Baum in der Seitenleiste. */
class ArtifactShelfTest {

    @TempDir
    Path owner;

    private static String shape(List<ArtifactShelf.Node> level) {
        StringBuilder text = new StringBuilder();
        for (ArtifactShelf.Node node : level) {
            if (!text.isEmpty()) {
                text.append(' ');
            }
            text.append(node instanceof ArtifactShelf.Folder folder ? "[" + folder.name() + "]" : node.id());
            if (!node.children().isEmpty()) {
                text.append('(').append(shape(node.children())).append(')');
            }
        }
        return text.toString();
    }

    @Test
    void withoutAnEntryEveryArtifactStandsOnTopNewestFirstAndNothingIsWritten() {
        assertThat(shape(ArtifactShelf.tree(owner, List.of("D3", "G1", "D1")))).isEqualTo("D3 G1 D1");
        assertThat(Files.exists(owner.resolve(ArtifactShelf.FILE))).isFalse();
    }

    @Test
    void foldersHoldArtifactsAndADocumentHoldsItsAttachments() {
        List<String> live = List.of("D2", "G1", "D1");
        String folder = ArtifactShelf.createFolder(owner, live, null, "Projekt");
        assertThat(ArtifactShelf.isFolder(folder)).isTrue();
        assertThat(ArtifactShelf.move(owner, live, Set.of("D1", "D2"), List.of("D1"), folder, -1)).isTrue();
        assertThat(ArtifactShelf.move(owner, live, Set.of("D1", "D2"), List.of("G1"), "D1", -1)).isTrue();
        assertThat(shape(ArtifactShelf.tree(owner, live))).isEqualTo("D2 [Projekt](D1(G1))");
        assertThat(ArtifactShelf.attachments(owner, "D1", id -> true)).containsExactly("G1");

        // Ein neues Artefakt des Chats erscheint oben, ohne dass die Ordnung geschrieben wird.
        assertThat(shape(ArtifactShelf.tree(owner, List.of("D9", "D2", "G1", "D1"))))
                .isEqualTo("D9 D2 [Projekt](D1(G1))");
    }

    @Test
    void noFolderUnderAnArtifactNothingIntoItselfAndOnlyDocumentsHoldAttachments() {
        List<String> live = List.of("D1", "G1", "G2");
        String folder = ArtifactShelf.createFolder(owner, live, null, "A");
        String inner = ArtifactShelf.createFolder(owner, live, folder, "B");
        assertThat(ArtifactShelf.move(owner, live, Set.of("D1"), List.of(folder), "D1", -1)).isFalse();
        assertThat(ArtifactShelf.move(owner, live, Set.of("D1"), List.of(folder), inner, -1)).isFalse();
        assertThat(ArtifactShelf.move(owner, live, Set.of("D1"), List.of("G2"), "G1", -1)).as("Grafik trägt nichts")
                .isFalse();
        assertThat(ArtifactShelf.createFolder(owner, live, "D1", "C")).as("kein Ordner unter einem Dokument").isNull();
    }

    @Test
    void removingAFolderOrAnArtifactLetsItsContentMoveUpOneLevel() {
        List<String> live = List.of("D1", "G1", "G2");
        String folder = ArtifactShelf.createFolder(owner, live, null, "A");
        ArtifactShelf.move(owner, live, Set.of("D1"), List.of("D1"), folder, -1);
        ArtifactShelf.move(owner, live, Set.of("D1"), List.of("G1", "G2"), "D1", -1);
        assertThat(shape(ArtifactShelf.tree(owner, live))).isEqualTo("[A](D1(G1 G2))");

        // Das Dokument ist gelöscht: seine Anhänge stehen an seiner Stelle.
        assertThat(shape(ArtifactShelf.tree(owner, List.of("G1", "G2")))).isEqualTo("[A](G1 G2)");

        ArtifactShelf.remove(owner, live, folder);
        assertThat(shape(ArtifactShelf.tree(owner, live))).isEqualTo("D1(G1 G2)");
    }

    @Test
    void theInsertMarkCountsBeforeTakingOut() {
        List<String> live = List.of("D1", "D2", "D3");
        ArtifactShelf.move(owner, live, Set.of(), List.of("D1"), null, 3);
        assertThat(shape(ArtifactShelf.tree(owner, live))).isEqualTo("D2 D3 D1");
        ArtifactShelf.move(owner, live, Set.of(), List.of("D1"), null, 0);
        assertThat(shape(ArtifactShelf.tree(owner, live))).isEqualTo("D1 D2 D3");
    }

    @Test
    void artifactsMovingToAnotherProjectTakeTheirEntriesButNoFolders(@TempDir Path other) {
        List<String> live = List.of("D1", "G1", "D2");
        String folder = ArtifactShelf.createFolder(owner, live, null, "A");
        ArtifactShelf.move(owner, live, Set.of("D1"), List.of("D1"), folder, -1);
        ArtifactShelf.move(owner, live, Set.of("D1"), List.of("G1"), "D1", -1);

        ArtifactShelf.moved(owner, other, Map.of("D1", "D7", "G1", "G4"));

        assertThat(shape(ArtifactShelf.tree(owner, List.of("D2")))).isEqualTo("D2 [A]");
        assertThat(shape(ArtifactShelf.tree(other, List.of("D7", "G4")))).isEqualTo("D7(G4)");
    }
}
