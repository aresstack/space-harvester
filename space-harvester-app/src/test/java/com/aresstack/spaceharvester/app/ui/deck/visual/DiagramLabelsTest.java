package com.aresstack.spaceharvester.app.ui.deck.visual;

import com.aresstack.spaceharvester.ai.AiChat;
import com.aresstack.spaceharvester.app.ui.AppState;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** KI-Kurzbeschriftung zusammengefasster Blöcke: nur eingeschaltet, gestreamt, bereinigt und zwischengespeichert. */
class DiagramLabelsTest {

    @AfterEach
    void off() {
        AppState.shared().put(DiagramLabels.ENABLED_KEY, false);
    }

    @Test
    void streamsShortLabelOnlyWhenSwitchedOn() {
        List<AiChat.Request> requests = new ArrayList<>();
        AiChat chat = (request, listener) -> {
            requests.add(request);
            listener.delta("„Kunden");
            listener.delta("daten\nprüfen“");
            listener.completed("„Kundendaten\nprüfen“");
            return () -> { };
        };
        DiagramLabels labels = new DiagramLabels(() -> new DiagramLabels.Target(chat, "gemma4:12b", "none", null));

        AppState.shared().put(DiagramLabels.ENABLED_KEY, false);
        assertThat(labels.enabled()).isFalse();
        AppState.shared().put(DiagramLabels.ENABLED_KEY, true);
        assertThat(labels.enabled()).isTrue();

        String label = labels.summarize("IF #KUNDE = ' '\n  ESCAPE ROUTINE\nEND-IF", 60, "UML-Zusammenfassung");
        assertThat(label).isEqualTo("Kundendaten prüfen");
        assertThat(requests).hasSize(1);
        assertThat(requests.get(0).model()).isEqualTo("gemma4:12b");
        assertThat(requests.get(0).reasoningEffort()).isEqualTo("none");
        assertThat(requests.get(0).maxTokens()).as("ohne Budget die Einstellung des Dienstes").isNull();
        assertThat(requests.get(0).messages().get(0).text()).isEqualTo(DiagramLabels.SYSTEM_PROMPT);

        // zweites Mal aus dem Zwischenspeicher, kein neuer Aufruf
        labels.summarize("IF #KUNDE = ' '\n  ESCAPE ROUTINE\nEND-IF", 60, "UML-Zusammenfassung");
        assertThat(requests).hasSize(1);
        assertThat(labels.takeProblem()).isNull();
    }

    @Test
    void sentencesAndDetailedDescriptionsAskForTheirStyleAndAreCachedPerPurpose() {
        List<AiChat.Request> requests = new ArrayList<>();
        AiChat chat = (request, listener) -> {
            requests.add(request);
            listener.completed("Liest den nächsten Satz. Zählt ihn mit.");
            return () -> { };
        };
        AppState.shared().put(DiagramLabels.ENABLED_KEY, true);
        DiagramLabels labels = new DiagramLabels(() -> new DiagramLabels.Target(chat, "m", null, null));

        assertThat(labels.describe("READ WORK FILE 1 #SATZ\nADD 1 TO #N", 600, "Block"))
                .isEqualTo("Liest den nächsten Satz. Zählt ihn mit.");
        assertThat(requests.get(0).messages().get(1).text()).startsWith("STIL: DETAILS\n");
        labels.explain("CALLNAT 'X'", 140, "Zweck an Stelle 1");
        assertThat(requests.get(1).messages().get(1).text()).startsWith("STIL: SENTENCE\n");
        // derselbe Code mit anderem Zweck (andere Aufrufstelle) ist eine neue Frage
        labels.explain("CALLNAT 'X'", 140, "Zweck an Stelle 2");
        assertThat(requests).hasSize(3);
        labels.explain("CALLNAT 'X'", 140, "Zweck an Stelle 2");
        assertThat(requests).hasSize(3);
    }

    @Test
    void failureLeavesPlainLabelAndReportsReasonOnce() {
        AiChat chat = (request, listener) -> {
            // Ein Fehler, den Warten nicht behebt; vorübergehende wiederholt die Beschriftung (eigener Test)
            listener.failed(new com.aresstack.spaceharvester.ai.AiChatException(
                    com.aresstack.spaceharvester.ai.AiChatException.Kind.INVALID_REQUEST, 400, "Dienst antwortet 400", null));
            return () -> { };
        };
        AppState.shared().put(DiagramLabels.ENABLED_KEY, true);
        DiagramLabels labels = new DiagramLabels(() -> new DiagramLabels.Target(chat, "m", null, null));

        assertThat(labels.summarize("MOVE 1 TO #A", 60, "x")).isNull();
        assertThat(labels.takeProblem()).contains("400");
        assertThat(labels.takeProblem()).isNull();
    }

    /** Angelo 30.11.2026: ein nicht erreichbarer Dienst bricht die Beschriftung nie ab, sie wartet und fragt neu. */
    @Test
    void anUnreachableServiceIsAskedAgainWithGrowingPausesUntilItAnswers() {
        java.util.concurrent.atomic.AtomicInteger calls = new java.util.concurrent.atomic.AtomicInteger();
        AiChat chat = (request, listener) -> {
            if (calls.incrementAndGet() <= 3) {
                listener.failed(new com.aresstack.spaceharvester.ai.AiChatException(
                        com.aresstack.spaceharvester.ai.AiChatException.Kind.TRANSPORT, 0,
                        "connection to dienst failed: ConnectException", null));
            } else {
                listener.completed("Satz zählen");
            }
            return () -> { };
        };
        AppState.shared().put(DiagramLabels.ENABLED_KEY, true);
        DiagramLabels labels = new DiagramLabels(() -> new DiagramLabels.Target(chat, "m", null, null));
        labels.firstBackoffMillis = 1;
        List<DiagramLabels.Retry> notes = java.util.Collections.synchronizedList(new ArrayList<>());
        labels.onRetry(notes::add);

        assertThat(labels.summarize("ADD 1 TO #N", 60, "x")).isEqualTo("Satz zählen");
        assertThat(calls.get()).isEqualTo(4);
        assertThat(labels.takeProblem()).as("kein Fehler, nur gewartet").isNull();
        assertThat(notes).hasSize(4);
        assertThat(notes.subList(0, 3)).extracting(DiagramLabels.Retry::waitMillis).containsExactly(
                com.aresstack.spaceharvester.ai.ModelRetry.backoffMillis(0, 1),
                com.aresstack.spaceharvester.ai.ModelRetry.backoffMillis(1, 1),
                com.aresstack.spaceharvester.ai.ModelRetry.backoffMillis(2, 1));
        assertThat(notes.get(0).problem()).contains("ConnectException");
        assertThat(notes.get(3)).as("wieder erreichbar").isNull();
        assertThat(com.aresstack.spaceharvester.ai.ModelRetry.backoffMillis(40, 2_000))
                .as("die Pause wächst bis zu einem Höchstwert")
                .isEqualTo(com.aresstack.spaceharvester.ai.ModelRetry.MAX_BACKOFF_MILLIS);
    }

    @Test
    void closingTheDiagramEndsTheWaitingForAnUnreachableService() throws Exception {
        AiChat chat = (request, listener) -> {
            listener.failed(new com.aresstack.spaceharvester.ai.AiChatException(
                    com.aresstack.spaceharvester.ai.AiChatException.Kind.TRANSPORT, 0, "weg", null));
            return () -> { };
        };
        AppState.shared().put(DiagramLabels.ENABLED_KEY, true);
        DiagramLabels labels = new DiagramLabels(() -> new DiagramLabels.Target(chat, "m", null, null));
        java.util.concurrent.CountDownLatch waiting = new java.util.concurrent.CountDownLatch(1);
        labels.onRetry(retry -> waiting.countDown());
        java.util.concurrent.atomic.AtomicReference<String> result = new java.util.concurrent.atomic.AtomicReference<>("x");
        Thread asking = new Thread(() -> result.set(labels.summarize("ADD 1 TO #N", 60, "x")));
        asking.start();
        assertThat(waiting.await(30, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
        asking.interrupt();
        asking.join(30_000);
        assertThat(asking.isAlive()).isFalse();
        assertThat(result.get()).isNull();
    }

    @Test
    void switchingTheDiagramAiOffStopsTheRetriesForAnUnreachableService() {
        java.util.concurrent.atomic.AtomicInteger calls = new java.util.concurrent.atomic.AtomicInteger();
        AiChat chat = (request, listener) -> {
            calls.incrementAndGet();
            listener.failed(new com.aresstack.spaceharvester.ai.AiChatException(
                    com.aresstack.spaceharvester.ai.AiChatException.Kind.TRANSPORT, 0, "weg", null));
            return () -> { };
        };
        AppState.shared().put(DiagramLabels.ENABLED_KEY, true);
        DiagramLabels labels = new DiagramLabels(() -> new DiagramLabels.Target(chat, "m", null, null));
        labels.firstBackoffMillis = 1;
        List<DiagramLabels.Retry> notes = java.util.Collections.synchronizedList(new ArrayList<>());
        labels.onRetry(retry -> {
            notes.add(retry);
            if (retry != null && calls.get() == 2) {
                AppState.shared().put(DiagramLabels.ENABLED_KEY, false);
            }
        });

        assertThat(labels.summarize("ADD 1 TO #N", 60, "x")).isNull();
        assertThat(calls.get()).as("nach dem Ausschalten keine Anfrage mehr").isEqualTo(2);
        assertThat(notes.get(notes.size() - 1)).as("Hinweis verschwindet").isNull();
    }

    @Test
    void aLaterAnswerDoesNotHideTheFailureOfAnEarlierQuestionAndTheParallelSettingIsUsed() {
        AiChat chat = (request, listener) -> {
            if (request.messages().get(1).text().contains("MOVE 1")) {
                listener.failed(new com.aresstack.spaceharvester.ai.AiChatException(
                        com.aresstack.spaceharvester.ai.AiChatException.Kind.INVALID_REQUEST, 400,
                        "Dienst antwortet 400", null));
            } else {
                listener.completed("Satz zählen");
            }
            return () -> { };
        };
        AppState.shared().put(DiagramLabels.ENABLED_KEY, true);
        DiagramLabels labels = new DiagramLabels(() -> new DiagramLabels.Target(chat, "m", null, null, null, 6));

        assertThat(labels.summarize("MOVE 1 TO #A", 60, "x")).isNull();
        assertThat(labels.summarize("ADD 1 TO #N", 60, "x")).isEqualTo("Satz zählen");
        assertThat(labels.takeProblem()).contains("400");
        assertThat(labels.parallel()).isEqualTo(6);
        assertThat(new DiagramLabels(() -> new DiagramLabels.Target(chat, "m", null, null)).parallel())
                .isEqualTo(com.aresstack.spaceharvester.ai.AiServiceSettings.DEFAULT_PARALLEL);
    }

    /** F41-7: Langer Code wird nicht abgeschnitten, sondern in Teilen beschriftet; jede Zeile kommt beim Modell an. */
    @Test
    void longCodeIsLabelledInPartsWithoutLosingALine() {
        List<AiChat.Request> requests = new ArrayList<>();
        AiChat chat = (request, listener) -> {
            requests.add(request);
            listener.completed("Teil " + requests.size());
            return () -> { };
        };
        StringBuilder code = new StringBuilder();
        for (int i = 0; i < 2000; i++) {
            code.append("MOVE #FELD-").append(i).append(" TO #ZIEL-").append(i).append('\n');
        }
        com.aresstack.spaceharvester.app.runtime.ModelBudget budget =
                new com.aresstack.spaceharvester.app.runtime.ModelBudget(4096, 512);
        DiagramLabels labels = new DiagramLabels(() -> new DiagramLabels.Target(chat, "m", null, budget));

        String label = labels.summarize(code.toString(), 60, "UML-Zusammenfassung");

        assertThat(label).isNotBlank();
        assertThat(requests.size()).isGreaterThan(2);
        String sent = requests.subList(0, requests.size() - 1).stream()
                .map(request -> request.messages().get(1).text()).reduce("", String::concat);
        assertThat(sent).contains("#FELD-0 ", "#FELD-1999 ");
        for (AiChat.Request request : requests) {
            int tokens = com.aresstack.spaceharvester.app.runtime.ModelBudget.tokens(DiagramLabels.SYSTEM_PROMPT)
                    + com.aresstack.spaceharvester.app.runtime.ModelBudget.tokens(request.messages().get(1).text());
            assertThat(tokens).isLessThanOrEqualTo(budget.contextTokens() - budget.answerTokens());
        }
        assertThat(DiagramLabels.parts("MOVE 1 TO #A", 60, "x", budget)).hasSize(1);
        assertThat(DiagramLabels.parts(code.toString(), 60, "x", null)).hasSize(1);
    }

    @Test
    void offWithoutModel() {
        AppState.shared().put(DiagramLabels.ENABLED_KEY, true);
        assertThat(new DiagramLabels(() -> null).enabled()).isFalse();
        assertThat(new DiagramLabels(() -> new DiagramLabels.Target(null, "m", null, null)).enabled()).isFalse();
    }

    @Test
    void theOutputLimitOfTheSourceCodeRowGoesIntoEveryRequest() {
        List<AiChat.Request> requests = new ArrayList<>();
        AiChat chat = (request, listener) -> {
            requests.add(request);
            listener.completed("Prüft den Kunden.");
            return () -> { };
        };
        AppState.shared().put(DiagramLabels.ENABLED_KEY, true);
        DiagramLabels labels = new DiagramLabels(() -> new DiagramLabels.Target(chat, "m", null,
                new com.aresstack.spaceharvester.app.runtime.ModelBudget(32_000, 2048), 2048));

        labels.explain("IF #KUNDE = ' '\n  ESCAPE ROUTINE\nEND-IF", 60, "Zweck");

        assertThat(requests).singleElement().satisfies(r -> assertThat(r.maxTokens()).isEqualTo(2048));
    }

    @Test
    void theDetailTextIsMarkdownWithTheStepAsHeadingAndNoCircledNumber() {
        var detail = new com.aresstack.spaceharvester.mainframe.diagram.FlowLabels.Detail("Zeilen 199–207",
                "ON ERROR\n  ESCAPE ROUTINE\nEND-ERROR", "Zweck", 3, "Fehler abfangen");

        String text = DiagramView.detailText(detail, "Der Abschnitt fängt Fehler ab.");

        assertThat(text).startsWith("### Schritt 3: Fehler abfangen\n\n*Zeilen 199–207*\n\n")
                .contains("Der Abschnitt fängt Fehler ab.").contains("```\nON ERROR").doesNotContain("③");
    }
}
