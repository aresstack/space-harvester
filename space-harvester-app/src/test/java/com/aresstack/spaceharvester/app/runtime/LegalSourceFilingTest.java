package com.aresstack.spaceharvester.app.runtime;

import com.aresstack.spaceharvester.source.LocalFilesSourceAdapter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Ablage einer Kopie in der Rechtsquellen-Ablage (Paket 4b2), mit erfundenen Dateien. */
class LegalSourceFilingTest {

    @TempDir
    Path folder;

    @Test
    void aCopyNeverOverwritesAndKnowsItsPage() throws IOException {
        LegalSourceFiling.Target target = new LegalSourceFiling.Target("rechtsquellen", "Rechtsquellen", folder);
        byte[] first = "erste".getBytes(StandardCharsets.UTF_8);
        byte[] second = "zweite".getBytes(StandardCharsets.UTF_8);

        LegalSourceFiling.Filed one = LegalSourceFiling.file(target, "../genehmigung-erfunden.pdf", first);
        LegalSourceFiling.Filed two = LegalSourceFiling.file(target, "genehmigung-erfunden.pdf", second);

        assertThat(one.file()).isEqualTo(folder.resolve("genehmigung-erfunden.pdf"));
        assertThat(two.file()).isEqualTo(folder.resolve("genehmigung-erfunden (2).pdf"));
        assertThat(Files.readAllBytes(one.file())).isEqualTo(first);
        assertThat(two.pageId()).isEqualTo(LocalFilesSourceAdapter.folderPageId(Path.of("genehmigung-erfunden (2).pdf")));
    }

    @Test
    void withoutFolderNothingIsWritten() {
        LegalSourceFiling.Target target = new LegalSourceFiling.Target("q", "", folder.resolve("fehlt"));
        assertThatThrownBy(() -> LegalSourceFiling.file(target, "a.pdf", new byte[0])).isInstanceOf(IOException.class);
        assertThat(LegalSourceFiling.safeName("a:b?.pdf")).isEqualTo("a_b_.pdf");
        assertThat(LegalSourceFiling.target(null)).isEmpty();
    }
}
