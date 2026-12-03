package com.aresstack.spaceharvester.app.ui.deck;

import com.aresstack.spaceharvester.application.deadlines.AnnotatedExports;
import com.aresstack.spaceharvester.application.extraction.DocumentContent;
import com.aresstack.spaceharvester.application.extraction.DocumentRef;
import com.aresstack.spaceharvester.deck.eakte.EakteEntry;
import com.aresstack.spaceharvester.deck.eakte.EakteProfile;
import com.aresstack.spaceharvester.deck.eakte.EakteSession;
import com.aresstack.spaceharvester.deck.eakte.EakteSessions;
import com.aresstack.spaceharvester.deck.eakte.EakteState;
import com.aresstack.spaceharvester.deck.eakte.http.FakeEakteServer;
import com.aresstack.spaceharvester.deck.eakte.http.HttpEakteServer;
import com.aresstack.spaceharvester.deck.http.HttpClientFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Die E-Akte als Ablage der Dokumentanalyse, gegen den Nachbau {@link FakeEakteServer}; alle Daten erfunden. */
class EakteDocumentContentTest {

    private final ExecutorService background = Executors.newVirtualThreadPerTaskExecutor();
    private final EakteSessions sessions = new EakteSessions(
            new HttpEakteServer(HttpClientFactory.direct(), Duration.ofSeconds(10), null), background);
    private FakeEakteServer fake;

    @AfterEach
    void stop() {
        sessions.closeAll();
        if (fake != null) {
            fake.close();
        }
        background.shutdownNow();
    }

    @Test
    void readsTheShownStateOverAConnectedSession() throws Exception {
        DocumentContent content = new EakteDocumentContent(sessions);
        DocumentRef unconnected = new DocumentRef(EakteBrowser.ORIGIN, "/irgendwo.txt", "");
        assertThat(content.supports(unconnected)).as("ohne Anmeldung").isFalse();

        EakteSession session = connect();
        EakteEntry folder = session.list(session.rootHref().orElseThrow()).get(10, TimeUnit.SECONDS).stream()
                .filter(e -> e.name().equals("Arbeitsvorrat")).findFirst().orElseThrow();
        EakteEntry entry = session.list(folder.href()).get(10, TimeUnit.SECONDS).stream()
                .filter(e -> e.name().equals("Vermerk Bergung.txt")).findFirst().orElseThrow();
        DocumentRef shown = EakteBrowser.documentRef(entry);

        assertThat(content.supports(shown)).isTrue();
        assertThat(content.supports(new DocumentRef("wiki", entry.href(), ""))).as("fremde Ablage").isFalse();
        DocumentContent.Content read = content.read(shown);
        assertThat(read.title()).isEqualTo("Vermerk Bergung.txt");
        assertThat(new String(read.bytes(), StandardCharsets.UTF_8)).contains("Bergung abgeschlossen");

        DocumentRef older = new DocumentRef(EakteBrowser.ORIGIN, entry.href(), "\"alt\"");
        assertThatThrownBy(() -> content.read(older)).isInstanceOf(IOException.class).hasMessageContaining("ETag");
    }

    /** Der Erlass als PDF in einer archivierten E-Mail: die Analyse liest die Anlage, nicht die E-Mail. */
    @Test
    void readsAnAttachmentOfAnArchivedMail() throws Exception {
        DocumentContent content = new EakteDocumentContent(sessions);
        EakteSession session = connect();
        EakteEntry folder = session.list(session.rootHref().orElseThrow()).get(10, TimeUnit.SECONDS).stream()
                .filter(e -> e.name().equals("Arbeitsvorrat")).findFirst().orElseThrow();
        EakteEntry vorgang = session.list(folder.href()).get(10, TimeUnit.SECONDS).stream()
                .filter(e -> e.name().equals("Vorgang 4711")).findFirst().orElseThrow();
        EakteEntry entry = session.list(vorgang.href()).get(10, TimeUnit.SECONDS).stream()
                .filter(e -> !e.folder()).findFirst().orElseThrow();
        DocumentContent.Content read = content.read(new DocumentRef(EakteBrowser.ORIGIN,
                entry.href() + EakteBrowser.PART + "0", entry.etag()));
        assertThat(read.title()).isEqualTo(com.aresstack.spaceharvester.deck.eakte.http.FakeOutlookMessage.ATTACHMENT);
        assertThat(read.mediaType()).isEqualTo("application/pdf");
        assertThat(read.bytes()).isEqualTo(com.aresstack.spaceharvester.deck.eakte.http.FakeOutlookMessage.PDF);
        assertThatThrownBy(() -> content.read(new DocumentRef(EakteBrowser.ORIGIN, entry.href() + EakteBrowser.PART
                + "9", entry.etag()))).isInstanceOf(IOException.class).hasMessageContaining("keine Anlage");
    }

    /** Der Export prüft PDF und Word; die Endung entscheidet, ohne Endung der Medientyp. */
    @Test
    void theExportTakesPdfAndWordDocumentsAndNothingElse() {
        String word = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";

        assertThat(EakteExports.document("Vermerk Nordkai.pdf", "")).isTrue();
        assertThat(EakteExports.document("Vermerk Nordkai.DOCX", "text/plain")).isTrue();
        assertThat(EakteExports.document("Vermerk 1998.doc", "")).as("wird als nicht unterstützt gemeldet").isTrue();
        assertThat(EakteExports.document("Anlage", "application/msword")).isTrue();
        assertThat(EakteExports.document("Anlage", word + "; name=x")).isTrue();
        assertThat(EakteExports.document("Liste.xlsx", "application/pdf")).as("die Endung entscheidet").isFalse();
        assertThat(EakteExports.document("Notiz.txt", word)).isFalse();
        assertThat(EakteExports.document("Anlage", "application/vnd.ms-excel")).isFalse();
        assertThat(EakteExports.document(null, null)).isFalse();
    }

    /**
     * Der Export über eine Mappe liest ein spätes Dokument lange nach der Auflistung: Die Kennung trägt das ETag von
     * unmittelbar vor dem Lesen, damit das Ergebnis der Analyse zu genau dem gelesenen Inhalt gehört.
     */
    @Test
    void aFolderExportIdentifiesADocumentByTheStateItRead() throws Exception {
        EakteSession session = connect();
        EakteEntry folder = session.list(session.rootHref().orElseThrow()).get(10, TimeUnit.SECONDS).stream()
                .filter(e -> e.name().equals("Arbeitsvorrat")).findFirst().orElseThrow();
        EakteEntry vorgang = session.list(folder.href()).get(10, TimeUnit.SECONDS).stream()
                .filter(e -> e.name().equals("Vorgang 4711")).findFirst().orElseThrow();
        List<DocumentRef> delivered = new ArrayList<>();
        AtomicInteger checkpoints = new AtomicInteger();

        EakteExports.folder(session, vorgang.href()).walk(new AnnotatedExports.Visitor() {
            @Override
            public void document(DocumentRef document, String path, DocumentContent.Content content) {
                delivered.add(document);
            }

            @Override
            public void failed(String path, String reason) {
                throw new AssertionError(path + ": " + reason);
            }

            @Override
            public void checkpoint() {
                // Der erste Halt liegt vor der Auflistung der Mappe, der zweite zwischen Auflistung und Lesen.
                if (checkpoints.incrementAndGet() == 2) {
                    fake.messageEtag("\"4711-2\"");
                }
            }
        });

        assertThat(delivered).singleElement().satisfies(document -> {
            assertThat(document.id()).endsWith(EakteBrowser.PART + "0");
            assertThat(document.version()).as("nicht das ETag der Auflistung").isEqualTo("\"4711-2\"");
        });
        assertThat(EakteDocumentContent.current(session, vorgang.href() + "gibt-es-nicht.pdf", ""))
                .as("ein verschwundenes Dokument").isEmpty();
    }

    @Test
    void theStoreNamesItselfForSentencesAboutTheWholeStore() {
        DocumentContent content = new EakteDocumentContent(sessions);
        assertThat(content.name(EakteBrowser.ORIGIN)).isEqualTo("E-Akte");
        assertThat(content.name("andere-ablage")).isEmpty();
    }

    @Test
    void theFolderOfADocumentEndsWithASlash() {
        assertThat(EakteDocumentContent.parent("/fsc/webdav/Ablage/Logbuch%202026.txt")).isEqualTo("/fsc/webdav/Ablage/");
        assertThat(EakteDocumentContent.parent("/datei.txt")).isEqualTo("/");
    }

    private EakteSession connect() throws Exception {
        fake = new FakeEakteServer();
        EakteSession session = sessions.open(new EakteProfile(fake.webdav(), fake.start(), FakeEakteServer.USER),
                FakeEakteServer.PASSWORD.toCharArray());
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (session.state() != EakteState.CONNECTED && System.nanoTime() < until) {
            if (session.state() == EakteState.FAILED) {
                throw new AssertionError(session.failure().orElse("Anmeldung gescheitert"));
            }
            Thread.onSpinWait();
            Thread.sleep(20);
        }
        assertThat(session.state()).isEqualTo(EakteState.CONNECTED);
        return session;
    }
}
