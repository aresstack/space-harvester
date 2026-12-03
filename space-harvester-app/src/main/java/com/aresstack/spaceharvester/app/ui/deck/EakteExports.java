package com.aresstack.spaceharvester.app.ui.deck;

import com.aresstack.spaceharvester.app.ui.content.viewer.MailMessage;
import com.aresstack.spaceharvester.application.deadlines.AnnotatedExports;
import com.aresstack.spaceharvester.application.extraction.DocumentContent;
import com.aresstack.spaceharvester.application.extraction.DocumentRef;
import com.aresstack.spaceharvester.application.jobs.JobCancelledException;
import com.aresstack.spaceharvester.deck.eakte.EakteEntry;
import com.aresstack.spaceharvester.deck.eakte.EakteSession;
import com.aresstack.spaceharvester.deck.eakte.EakteSessions;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.CancellationException;

/**
 * Liefert dem annotierten Export ({@link AnnotatedExports}) die PDFs aus der E-Akte (Angelo, 03.12.2026): ein
 * einzelnes Dokument, alle PDFs einer Mappe samt ihren Untermappen oder die PDF-Anlagen einer E-Mail. E-Mails selbst
 * werden nicht analysiert, nur ihre PDF-Anlagen. Liest nur ({@code PROPFIND}, {@code GET}), im Auftrag und nie auf dem
 * Swing-Thread. Was sich nicht lesen lässt, steht mit seinem Grund im Ergebnis des Laufs, die übrigen Dokumente laufen
 * weiter; nur wenn schon die bestellte Mappe nicht lesbar ist, scheitert der Lauf.
 */
final class EakteExports {

    private static final String PDF = ".pdf";
    private static final String PDF_TYPE = "application/pdf";
    /** Grund im Ergebnis, wenn ein Dokument zwischen der Auflistung seiner Mappe und dem Lesen verschwunden ist. */
    static final String GONE = "Das Dokument liegt nicht mehr in der Mappe";
    private static final Comparator<EakteEntry> ORDER =
            Comparator.comparing((EakteEntry entry) -> entry.folder()).thenComparing(EakteEntry::name);

    private EakteExports() {
    }

    /** Ob der Eintrag ein PDF ist: nach der Endung, ohne Endung nach dem Medientyp. */
    static boolean pdf(String name, String mediaType) {
        String lower = name == null ? "" : name.strip().toLowerCase(Locale.ROOT);
        int dot = lower.lastIndexOf('.');
        if (dot >= 0 && dot < lower.length() - 1) {
            return lower.endsWith(PDF);
        }
        return mediaType != null && mediaType.strip().toLowerCase(Locale.ROOT).startsWith(PDF_TYPE);
    }

    /** Ob der Eintrag eine E-Mail ist, deren Anlagen der Export durchsieht. */
    static boolean mail(EakteEntry entry) {
        return !entry.folder() && !entry.href().contains(EakteBrowser.PART)
                && MailMessage.supports(entry.name(), entry.contentType());
    }

    /** Genau dieses Dokument (auch eine Anlage einer E-Mail), gelesen über die Ablage der Analyse. */
    static AnnotatedExports.Documents single(DocumentContent content, EakteEntry entry) {
        DocumentRef document = EakteBrowser.documentRef(entry);
        return visitor -> visitor.document(document, entry.name(), content.read(document));
    }

    /** Die PDF-Anlagen dieser E-Mail. */
    static AnnotatedExports.Documents mail(EakteSession session, EakteEntry mail) {
        return visitor -> {
            visitor.checkpoint();
            EakteDocumentContent.Current current = EakteDocumentContent.current(session, mail.href(), "")
                    .orElseThrow(() -> new java.io.IOException(GONE));
            attachments(current.entry(), "", current.bytes(), visitor);
        };
    }

    /** Alle PDFs der Mappe {@code href} und ihrer Untermappen, dazu die PDF-Anlagen ihrer E-Mails. */
    static AnnotatedExports.Documents folder(EakteSession session, String href) {
        return visitor -> walk(session, href, "", visitor, true);
    }

    private static void walk(EakteSession session, String href, String prefix, AnnotatedExports.Visitor visitor,
                             boolean ordered) throws Exception {
        visitor.checkpoint();
        List<EakteEntry> entries;
        try {
            entries = EakteDocumentContent.await(session.list(href));
        } catch (Exception e) {
            if (ordered || stops(e)) {
                throw e; // die bestellte Mappe selbst ist nicht lesbar: Der Lauf scheitert mit diesem Grund
            }
            visitor.failed(prefix, EakteSessions.describe(e));
            return;
        }
        for (EakteEntry entry : entries.stream().sorted(ORDER).toList()) {
            String path = prefix + entry.name();
            if (entry.folder()) {
                walk(session, entry.href(), path + "/", visitor, false);
            } else if (pdf(entry.name(), entry.contentType())) {
                visitor.checkpoint();
                EakteDocumentContent.Current current = read(session, entry, path, visitor);
                if (current != null) {
                    // Die Kennung trägt das ETag von unmittelbar vor dem Lesen, nicht das der Auflistung von vorhin:
                    // Das Ergebnis der Analyse gehört genau zu dem Inhalt, der gelesen wurde.
                    EakteEntry read = current.entry();
                    visitor.document(EakteBrowser.documentRef(read), path,
                            new DocumentContent.Content(read.name(), read.contentType(), current.bytes()));
                }
            } else if (mail(entry)) {
                visitor.checkpoint();
                EakteDocumentContent.Current current = read(session, entry, path, visitor);
                if (current != null) {
                    try {
                        attachments(current.entry(), path + "/", current.bytes(), visitor);
                    } catch (java.io.IOException e) {
                        visitor.failed(path, EakteSessions.describe(e));
                    }
                }
            }
        }
    }

    /**
     * Der Eintrag mit seinem Inhalt und dem ETag, das die Mappe unmittelbar vor dem Lesen führt; {@code null}, wenn er
     * sich nicht lesen ließ (steht dann im Ergebnis).
     */
    private static EakteDocumentContent.Current read(EakteSession session, EakteEntry entry, String path,
                                                     AnnotatedExports.Visitor visitor) throws Exception {
        try {
            Optional<EakteDocumentContent.Current> current =
                    EakteDocumentContent.current(session, entry.href(), "");
            if (current.isEmpty()) {
                visitor.failed(path, GONE);
            }
            return current.orElse(null);
        } catch (Exception e) {
            if (stops(e)) {
                throw e;
            }
            visitor.failed(path, EakteSessions.describe(e));
            return null;
        }
    }

    /** Jede PDF-Anlage der E-Mail als eigenes Dokument: Kennung der E-Mail plus Nummer der Anlage. */
    private static void attachments(EakteEntry mail, String prefix, byte[] bytes, AnnotatedExports.Visitor visitor)
            throws java.io.IOException {
        for (MailMessage.Attachment attachment : MailMessage.read(mail.name(), bytes).attachments()) {
            if (!pdf(attachment.name(), attachment.mediaType())) {
                continue;
            }
            visitor.checkpoint();
            visitor.document(new DocumentRef(EakteBrowser.ORIGIN, mail.href() + EakteBrowser.PART + attachment.index(),
                    mail.etag()), prefix + attachment.name(), new DocumentContent.Content(attachment.name(),
                    attachment.mediaType(), attachment.data()));
        }
    }

    /** Abbruch und Unterbrechung beenden den Lauf, statt als Fehler eines Dokuments zu zählen. */
    private static boolean stops(Exception e) {
        return e instanceof JobCancelledException || e instanceof CancellationException
                || e instanceof InterruptedException;
    }
}
