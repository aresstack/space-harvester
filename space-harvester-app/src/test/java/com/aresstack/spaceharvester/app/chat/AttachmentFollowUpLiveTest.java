package com.aresstack.spaceharvester.app.chat;

import com.aresstack.spaceharvester.ai.AiChat;
import com.aresstack.spaceharvester.app.runtime.Workspace;
import com.aresstack.spaceharvester.app.settings.AppSettingsLoader;
import com.aresstack.spaceharvester.app.settings.Placeholders;
import com.aresstack.spaceharvester.app.ui.AppContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

import javax.swing.SwingUtilities;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Echttest zu Angelos Fall vom 01.12.2026 (leere Antwort mit finish_reason=STOP, wenn eine frühere KI-Antwort samt
 * zwei Mail-Anhängen erneut gesendet wird; danach scheitert jede Nachfrage), über den
 * OpenAI-kompatiblen Weg, dann eine Nachfrage „?“ im selben Chat. Läuft nur mit
 * {@code -PchatLiveOpenAi=http://localhost:11434/v1 -PchatLiveModel=…}; in der CI übersprungen.
 */
@EnabledIfSystemProperty(named = "chat.live.openAi", matches = "https?://.+")
class AttachmentFollowUpLiveTest {

    @TempDir
    Path home;

    private AppContext context;

    @AfterEach
    void shutdown() {
        if (context != null) {
            context.shutdown();
        }
    }

    @Test
    void aPastedAnswerWithTwoMailAttachmentsAndItsFollowUpBothGetAnAnswer() throws Exception {
        Workspace workspace = start();
        Path first = home.resolve("AW_ TICK-4711 Rollenaenderung- Erika Muster.eml");
        Path second = home.resolve("WG_ TICK-4711 Rollenaenderung- Erika Muster.eml");
        Files.writeString(first, mail("AW: TICK-4711 Rollenänderung", "Hallo Frau Muster,\n\ndie Azure-Kennung "
                + "erika@beispiel.onmicrosoft.com ist angelegt, aber noch nicht getestet. HCV-Zugriff ist vorhanden. "
                + "Der Datenhaus-Zugriff ist noch zu prüfen. Die Azure-Gruppenzuweisung folgt in den nächsten Tagen."));
        Files.writeString(second, mail("WG: TICK-4711 Rollenänderung", "Zugriff auf das Test-Cluster ist "
                + "eingerichtet, Konsole unter <https://konsole.beispiel.invalid/>. Vault unter "
                + "<https://vault.beispiel.invalid:8200/ui/>. Mails mit Zugangsdaten kommen teils nicht an."));
        List<Path> attached = List.of(first, second);
        String pasted = PASTED_ANSWER + "\n\n(Anhang: " + first.getFileName() + ")\n(Anhang: "
                + second.getFileName() + ")";
        String question = AttachmentChatTools.withMarks(pasted, attached);
        Events asked = ask(workspace, List.of(), question, attached);
        List<ChatRecord.Message> history = new ArrayList<>();
        history.add(ChatRecord.Message.user(question, System.currentTimeMillis(), null, null,
                attached.stream().map(Path::toString).toList()));
        if (asked.completed != null) {
            history.add(ChatRecord.Message.assistant(asked.completed, false, System.currentTimeMillis()));
        }
        Events followUp = ask(workspace, history, "?", attached);
        assertThat(asked.failed).as("eingefügte Antwort samt Anhängen").isNull();
        assertThat(followUp.failed).as("Nachfrage").isNull();
    }

    /**
     * Der Dienst meldet die erste Runde leer (nur Gedanken, finish_reason=STOP, wie bei Angelo); danach antwortet das
     * echte Modell auf den Hinweis des Clients, statt dass die Frage scheitert.
     */
    @Test
    void anEmptyFirstRoundOfTheServiceStillEndsWithARealAnswer() throws Exception {
        Workspace workspace = start();
        Path mail = home.resolve("AW_ TICK-4711 Rollenaenderung- Erika Muster.eml");
        Files.writeString(mail, mail("AW: TICK-4711 Rollenänderung", "Die Azure-Kennung ist angelegt, der "
                + "Datenhaus-Zugriff ist noch zu prüfen."));
        List<Path> attached = List.of(mail);
        String question = AttachmentChatTools.withMarks(PASTED_ANSWER, attached);
        java.util.concurrent.atomic.AtomicInteger requests = new java.util.concurrent.atomic.AtomicInteger();
        Events events = new Events();
        AiChat port = (request, listener) -> {
            if (requests.getAndIncrement() > 0) {
                return workspace.aiChat().stream(request, listener);
            }
            return workspace.aiChat().stream(request, new AiChat.Listener() {
                @Override
                public void delta(String text) {
                }

                @Override
                public void reasoning(String text) {
                    listener.reasoning(text);
                }

                @Override
                public void toolCalls(String text, List<AiChat.ToolCall> calls) {
                    listener.failed(new com.aresstack.spaceharvester.ai.AiChatException(
                            com.aresstack.spaceharvester.ai.AiChatException.Kind.EMPTY, 0,
                            "Die Antwort enthielt keinen Text (finish_reason=STOP).", null));
                }

                @Override
                public void completed(String text) {
                    toolCalls(text, List.of());
                }

                @Override
                public void failed(com.aresstack.spaceharvester.ai.AiChatException error) {
                    listener.failed(error);
                }

                @Override
                public void cancelled() {
                    listener.cancelled();
                }
            });
        };
        new ChatTurn(workspace, port, model(), null, List.of(), question, null, null, events, Runnable::run)
                .knowledgeByTools(null).attachments(new AttachmentChatTools(attached, null)).start();
        assertThat(events.done.await(20, TimeUnit.MINUTES)).isTrue();
        System.out.println("[live] Leere erste Runde, Anfragen: " + requests.get() + "\n[live] Aufrufe: "
                + events.calls + "\n[live] Antwort: " + events.completed + "\n[live] Fehler: " + events.failed);
        assertThat(requests.get()).isGreaterThan(1);
        assertThat(events.failed).isNull();
        assertThat(events.completed).isNotBlank();
    }

    /**
     * Angelos Fall vom 02.12.2026: Frage zu einem langen Dokument, das nicht ganz in eine Anfrage passt; das Modell liest
     * es per anhang_lesen, danach kam beim gpt-oss-120b-Dienst nur Denktext. Mit dem Budget der App (Kontextlänge aus
     * chat.live.context, Antwortreserve wie in der App) und der Denkstufe aus chat.live.effort.
     */
    @Test
    void aQuestionAboutALongDocumentGetsAnAnswerAfterReadingIt() throws Exception {
        Workspace workspace = start();
        Path doc = home.resolve("Druckaufbereitung.txt");
        StringBuilder text = new StringBuilder("Druckaufbereitung im Rechenzentrum Nord\n\n");
        int chapters = Integer.getInteger("chat.live.chapters", 400);
        for (int i = 1; i <= chapters; i++) {
            text.append("Kapitel ").append(i).append(": Der T-Lauf ").append(i).append(" sammelt die Druckdaten des ")
                    .append("Tages, prüft Formulare und Seitenzahlen und übergibt die Datei an den nächsten Schritt. ")
                    .append("Fehler landen in der Liste FEHL").append(i).append(".\n");
            if (i == chapters * 3 / 4) {
                text.append("Der Z-Lauf ist der Abschlusslauf der Druckaufbereitung: Er fasst alle T-Läufe zusammen ")
                        .append("und heißt im Betrieb „Nachtschicht Druck“.\n");
            }
        }
        Files.writeString(doc, text);
        List<Path> attached = List.of(doc);
        String question = AttachmentChatTools.withMarks("Wie hängen Z-Lauf und T-Lauf zusammen, und hat die "
                + "Druckaufbereitung einen besonderen Namen, also der Lauf?", attached);
        int context = Integer.getInteger("chat.live.context", 32768);
        Events events = new Events();
        List<String> rounds = new CopyOnWriteArrayList<>();
        AiChat port = (request, listener) -> {
            long chars = request.messages().stream().mapToLong(m -> m.text().length()).sum();
            StringBuffer thought = new StringBuffer();
            long started = System.nanoTime();
            return workspace.aiChat().stream(request, new AiChat.Listener() {
                @Override
                public void delta(String text) {
                    listener.delta(text);
                }

                @Override
                public void reasoning(String text) {
                    thought.append(text);
                    listener.reasoning(text);
                }

                @Override
                public void toolCalls(String text, List<AiChat.ToolCall> calls) {
                    rounds.add(line("Aufruf " + calls.stream().map(c -> c.name() + c.argumentsJson()).toList()));
                    listener.toolCalls(text, calls);
                }

                @Override
                public void completed(String text) {
                    rounds.add(line("Antwort " + text.length() + " Zeichen"));
                    listener.completed(text);
                }

                @Override
                public void failed(com.aresstack.spaceharvester.ai.AiChatException error) {
                    rounds.add(line("Fehler " + error.kind() + ": " + error.getMessage() + "\n      Gedanken-Ende: "
                            + thought.substring(Math.max(0, thought.length() - 600))));
                    listener.failed(error);
                }

                @Override
                public void cancelled() {
                    listener.cancelled();
                }

                private String line(String outcome) {
                    return request.messages().size() + " Nachrichten, " + chars + " Zeichen, Gedanken "
                            + thought.length() + " Zeichen, " + (System.nanoTime() - started) / 1_000_000_000L
                            + " s -> " + outcome;
                }
            });
        };
        new ChatTurn(workspace, port, model(), System.getProperty("chat.live.effort", "medium"), List.of(), question,
                null, null, events, Runnable::run)
                .budget(() -> com.aresstack.spaceharvester.app.runtime.ModelBudget.chat(context, null, null))
                .knowledgeByTools(null).attachments(new AttachmentChatTools(attached, null)).start();
        assertThat(events.done.await(30, TimeUnit.MINUTES)).isTrue();
        System.out.println("[live] Dokument " + text.length() + " Zeichen\n[live] Runden:\n    " + String.join(
                "\n    ", rounds) + "\n[live] Antwort: " + events.completed + "\n[live] Fehler: " + events.failed);
        assertThat(events.failed).isNull();
        assertThat(events.completed).containsIgnoringCase("Nachtschicht");
    }

    private static String mail(String subject, String body) {
        return "From: Service Desk <servicedesk@beispiel.invalid>\r\nTo: Erika Muster <erika@beispiel.invalid>\r\n"
                + "Subject: " + subject + "\r\nDate: Mon, 30 Nov 2026 10:00:00 +0100\r\nMIME-Version: 1.0\r\n"
                + "Content-Type: text/plain; charset=UTF-8\r\n\r\n" + body + "\r\n";
    }

    /** Angelos auslösende Nachricht vom 01.12.2026 im Aufbau, alle Namen und Adressen erfunden. */
    static final String PASTED_ANSWER = """
            **Zusammenfassung** \s
            Die beiden E‑Mails (WG_ TICK‑4711 Rollenänderung – Erika Muster und AW_ TICK‑4711 Rollenänderung – Erika Muster) dokumentieren den aktuellen Stand der Rollen‑/Zugriffsänderung (Ticket TICK‑4711). \s

            | Punkt | Status laut Mail | Quelle |
            |-------|------------------|--------|
            | **Azure‑Kennung** | Erika hat bereits eine Azure‑Kennung erhalten (z. B. *erika@beispiel.onmicrosoft.com*), die jedoch noch nicht getestet wurde. | [2] |
            | **HCV‑Zugriff** | Der Fachbereich bestätigt, dass HCV‑Zugriff bereits vorhanden ist. | [2] |
            | **Openshift‑Zugriff (Cluster XXX)** | Zugriff auf das Test‑Cluster *XXX* ist eingerichtet; URL zum OpenShift‑Console wird bereitgestellt. | [1] & [2] |
            | **Kafka‑Zugriff** | Links zu BS MONI+PROT (Elastic + Kibana) und damit zu Kafka‑UIs sind enthalten. | [1] & [2] |
            | **HashiCorp Vault** | Zugang über <https://XXX.net:XXX/ui/XXX/XXX> ist vorhanden. | [1] & [2] |
            | **Datenhaus‑Zugriff (XXX/FOKUS)** | Noch nicht explizit bestätigt; wird im Ticket als noch zu prüfen angegeben. | [2] |
            | **Azure‑Repos / Git‑Links** | Links zu Azure‑DevOps (Git‑Repos) und Azure‑Client‑Portal sind bereitgestellt. | [1] & [2] |
            | **Allgemeine Hinweis** | Es gibt wiederkehrende Probleme mit der Zustellung von Mails, die Zugangsdaten enthalten. Der Empfänger soll ggf. im Ticket melden, wenn die Mail nicht ankommt. | [1] |

            ---

            ### 1. Aktueller Stand der Rollenänderung (Ticket TICK‑4711)

            1. **Zugänge sind größtenteils eingerichtet** \s
               * HCV, Openshift (Cluster k000t) und Kafka‑UIs sind bereits aktiv. \s
               * Azure‑Kennung liegt vor, muss aber noch getestet werden. \s
               * HashiCorp Vault ist erreichbar.

            2. **Offene Punkte** \s
               * **Datenhaus‑Zugriff** (XXX/FOKUS) ist noch nicht bestätigt. \s
               * **Azure‑Gruppenzuweisung** soll in den nächsten Tagen erfolgen (laut Kommentar von Max Beispiel). \s
               * Der **Kafka‑Zugriff** ist über die BS MONI+PROT‑Instanz verfügbar, aber ein direkter Kafka‑Client‑Zugang wird nicht explizit erwähnt.

            3. **Kommunikations‑Hinweis** \s
               * Wiederholte Probleme mit der Zustellung von Mails, die Zugangsdaten enthalten, wurden erwähnt. Erika soll im Ticket vermerken, wenn sie die Zugangsdaten‑Mail nicht erhalten hat. \s

            ---

            ### 2. Empfohlene nächste Schritte für Erika

            | Schritt | Beschreibung | Hinweis |
            |--------|--------------|---------|
            | **Azure‑Kennung testen** | Mit der erhaltenen Kennung (*erika@beispiel.onmicrosoft.com*) in das Azure‑Portal (<https:/XXX.de/>) einloggen und prüfen, ob die zugewiesenen Gruppen sichtbar sind. | Siehe Mail [2] |
            | **Datenhaus‑Zugriff prüfen** | Im Ticket nachfragen, welche konkreten URLs/Endpunkte für XXXbenötigt werden. | Noch nicht bestätigt (Mail [2]) |
            | **Azure‑Gruppenzuweisung abwarten** | In den nächsten Tagen sollte die Azure‑Gruppenzuweisung automatisch erfolgen; ggf. im Ticket nachhaken, falls sie nicht sichtbar ist. | Hinweis in Mail [2] |
            | **Kafka‑Zugriff verifizieren** | Über die BS MONI+PROT‑URL (<https://XXX.net:XXX>) prüfen, ob Kafka‑Themen erreichbar sind. | Links in Mail [1] & [2] |
            | **Mail‑Zustellung prüfen** | Falls die ursprüngliche Mail mit den Zugangsdaten nicht im Postfach zu finden ist, im Ticket vermerken, dass die Zustellung fehlgeschlagen ist (vgl. Hinweis von Max Beispiel). | Mail [1] |

            ---

            ### 3. Fazit \s

            - **Ja, die Rollenänderung ist weitgehend umgesetzt.** Die wichtigsten Zugänge (HCV, Openshift, Kafka, Vault) sind bereits aktiv, und die Azure‑Kennung liegt vor. \s
            - **Noch zu erledigen** sind die abschließende Azure‑Gruppenzuweisung und die Klärung des Datenhaus‑Zugriffs. \s
            - **Empfohlen** wird, die bereits erhaltenen Zugangsdaten zu testen und bei fehlenden Komponenten im Ticket nachzufragen.

            *Alle Angaben basieren ausschließlich auf den beiden angehängten E‑Mails (WG_ TICK‑4711 Rollenänderung – Erika Muster [1] und AW_ TICK‑4711 Rollenänderung – Erika Muster [2]).*""";

    private Events ask(Workspace workspace, List<ChatRecord.Message> history, String question, List<Path> attached)
            throws Exception {
        Events events = new Events();
        AiChat port = new AiChat() {
            @Override
            public Task stream(Request request, Listener listener) {
                return workspace.aiChat().stream(request, listener);
            }
        };
        long started = System.nanoTime();
        new ChatTurn(workspace, port, model(), null, history, question, null, null, events, Runnable::run)
                .knowledgeByTools(null).attachments(new AttachmentChatTools(attached,
                        file -> "(Bildinhalt, abgelesen vom Vision-Modell test)\nLabor: Alpha (1 Instanz)   "
                                + "Fabrik: Beta (2 Knoten)")).start();
        assertThat(events.done.await(20, TimeUnit.MINUTES)).isTrue();
        System.out.println("[live] Frage: " + question + "\n[live] Aufrufe: "
                + events.calls + "\n[live] Gedanken: " + events.reasoning + "\n[live] Antwort: " + events.completed
                + "\n[live] Fehler: " + events.failed + "\n[live] " + (System.nanoTime() - started) / 1_000_000_000L
                + " s");
        return events;
    }

    private String model() {
        return System.getProperty("chat.live.model", "gpt-oss:20b");
    }

    private Workspace start() throws Exception {
        Path files = Files.createDirectories(home.resolve("handbuch"));
        Files.writeString(files.resolve("leer.md"), "# Leer\n\nNichts.\n");
        Path config = home.resolve("app.yml");
        Files.writeString(config, """
                space-harvester-app:
                  data-directory: %s
                space-harvester:
                  ai:
                    provider: openai-compatible
                    base-url: %s
                    api-key: test
                    chat-model: %s
                    context-tokens: %s
                    timeout: 10m
                  sources:
                    - id: handbuch
                      type: files
                      title: Handbuch
                      options:
                        directory: %s
                """.formatted(home.resolve("data"), System.getProperty("chat.live.openAi"), model(),
                System.getProperty("chat.live.context", "32768"), files));
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        CountDownLatch started = new CountDownLatch(1);
        SwingUtilities.invokeAndWait(() -> context.reload(started::countDown));
        assertThat(started.await(60, TimeUnit.SECONDS)).isTrue();
        return context.runtime().workspace();
    }

    private static final class Events implements ChatTurn.Listener {
        final CountDownLatch done = new CountDownLatch(1);
        final List<String> calls = new CopyOnWriteArrayList<>();
        final StringBuffer reasoning = new StringBuffer();
        volatile String completed;
        volatile String failed;

        @Override
        public void toolStarted(String key, String name, String what) {
            calls.add(what);
        }

        @Override
        public void reasoning(String text) {
            reasoning.append(text);
        }

        @Override
        public void context(ChatKnowledge.Context context) {
        }

        @Override
        public void delta(String text) {
        }

        @Override
        public void completed(String text) {
            completed = text;
            done.countDown();
        }

        @Override
        public void failed(String message) {
            failed = message;
            done.countDown();
        }

        @Override
        public void cancelled(String partial) {
            failed = "abgebrochen";
            done.countDown();
        }
    }
}
