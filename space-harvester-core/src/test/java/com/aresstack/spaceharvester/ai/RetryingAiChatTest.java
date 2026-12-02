package com.aresstack.spaceharvester.ai;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class RetryingAiChatTest {

    private static final AiChat.Request REQUEST = new AiChat.Request(List.of(AiChat.Message.user("Frage")), "modell",
            null);

    private static AiChatException transport() {
        return new AiChatException(AiChatException.Kind.TRANSPORT, 0, "SocketTimeoutException (Read timed out)", null);
    }

    @Test
    void transientFailuresAreRetriedWithGrowingPausesUntilAnAnswerComes() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        AiChat flaky = (request, listener) -> {
            if (calls.incrementAndGet() <= 4) {
                listener.failed(transport());
            } else {
                listener.delta("Antwort");
                listener.completed("Antwort");
            }
            return () -> { };
        };
        Recorder recorder = new Recorder();
        new RetryingAiChat(flaky, () -> 5).stream(REQUEST, recorder);

        assertThat(recorder.done.await(10, TimeUnit.SECONDS)).isTrue();
        assertThat(recorder.events).containsExactly(
                "retrying SocketTimeoutException (Read timed out) 5", "retrying null",
                "retrying SocketTimeoutException (Read timed out) 10", "retrying null",
                "retrying SocketTimeoutException (Read timed out) 20", "retrying null",
                "retrying SocketTimeoutException (Read timed out) 40", "retrying null",
                "delta Antwort", "completed Antwort");
    }

    @Test
    void thePauseNeverExceedsTheMaximumAndRetriesNeverStop() throws Exception {
        assertThat(ModelRetry.backoffMillis(30, 2_000)).isEqualTo(ModelRetry.MAX_BACKOFF_MILLIS);
        AtomicInteger calls = new AtomicInteger();
        CountDownLatch many = new CountDownLatch(50);
        AiChat down = (request, listener) -> {
            calls.incrementAndGet();
            many.countDown();
            listener.failed(transport());
            return () -> { };
        };
        Recorder recorder = new Recorder();
        AiChat.Task task = new RetryingAiChat(down, () -> 0).stream(REQUEST, recorder);
        assertThat(many.await(10, TimeUnit.SECONDS)).as("kein Höchstzahl an Versuchen").isTrue();
        assertThat(recorder.done.getCount()).isEqualTo(1);
        task.cancel();
        assertThat(recorder.done.await(10, TimeUnit.SECONDS)).isTrue();
        assertThat(recorder.events).last().isEqualTo("cancelled");
        assertThat(recorder.events).filteredOn(event -> event.startsWith("failed")).isEmpty();
    }

    @Test
    void textBeforeTheFailureIsWithdrawnBeforeTheNextAttempt() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        AiChat breaking = (request, listener) -> {
            if (calls.incrementAndGet() == 1) {
                listener.reasoning("denkt");
                listener.delta("Hal");
                listener.failed(transport());
            } else {
                listener.delta("Ganz");
                listener.completed("Ganz");
            }
            return () -> { };
        };
        Recorder recorder = new Recorder();
        new RetryingAiChat(breaking, () -> 1).stream(REQUEST, recorder);

        assertThat(recorder.done.await(10, TimeUnit.SECONDS)).isTrue();
        assertThat(recorder.events).containsExactly("reasoning denkt", "delta Hal", "restarted",
                "retrying SocketTimeoutException (Read timed out) 1", "retrying null", "delta Ganz", "completed Ganz");
    }

    @Test
    void otherFailuresEndAtOnce() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        AiChat rejecting = (request, listener) -> {
            calls.incrementAndGet();
            listener.failed(new AiChatException(AiChatException.Kind.INVALID_REQUEST, 400, "HTTP 400", null));
            return () -> { };
        };
        Recorder recorder = new Recorder();
        new RetryingAiChat(rejecting, () -> 1).stream(REQUEST, recorder);

        assertThat(recorder.done.await(10, TimeUnit.SECONDS)).isTrue();
        assertThat(recorder.events).containsExactly("failed HTTP 400");
        assertThat(calls.get()).isEqualTo(1);
    }

    @Test
    void cancellingDuringThePauseEndsWithCancelledAndNoFurtherAttempt() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        AiChat down = (request, listener) -> {
            calls.incrementAndGet();
            listener.failed(transport());
            return () -> { };
        };
        Recorder recorder = new Recorder();
        AiChat.Task task = new RetryingAiChat(down, () -> 60_000).stream(REQUEST, recorder);
        task.cancel();
        task.cancel();

        assertThat(recorder.done.await(10, TimeUnit.SECONDS)).isTrue();
        assertThat(recorder.events).containsExactly("retrying SocketTimeoutException (Read timed out) 30000",
                "cancelled");
        assertThat(calls.get()).isEqualTo(1);
    }

    @Test
    void cancellingARunningAttemptReachesTheService() throws Exception {
        CountDownLatch running = new CountDownLatch(1);
        AiChat slow = (request, listener) -> {
            running.countDown();
            return listener::cancelled;
        };
        Recorder recorder = new Recorder();
        AiChat.Task task = new RetryingAiChat(slow, () -> 1).stream(REQUEST, recorder);
        assertThat(running.await(10, TimeUnit.SECONDS)).isTrue();
        task.cancel();

        assertThat(recorder.done.await(10, TimeUnit.SECONDS)).isTrue();
        assertThat(recorder.events).containsExactly("cancelled");
    }

    @Test
    void toolCallsPassThrough() throws Exception {
        AiChat calling = (request, listener) -> {
            listener.toolCalls("", List.of(new AiChat.ToolCall("1", "suche", "{}")));
            return () -> { };
        };
        Recorder recorder = new Recorder();
        new RetryingAiChat(calling, () -> 1).stream(REQUEST, recorder);

        assertThat(recorder.done.await(10, TimeUnit.SECONDS)).isTrue();
        assertThat(recorder.events).containsExactly("toolCalls suche");
    }

    private static final class Recorder implements AiChat.Listener {

        final List<String> events = new CopyOnWriteArrayList<>();
        final CountDownLatch done = new CountDownLatch(1);

        @Override
        public void delta(String text) {
            events.add("delta " + text);
        }

        @Override
        public void completed(String text) {
            events.add("completed " + text);
            done.countDown();
        }

        @Override
        public void failed(AiChatException error) {
            events.add("failed " + error.getMessage());
            done.countDown();
        }

        @Override
        public void cancelled() {
            events.add("cancelled");
            done.countDown();
        }

        @Override
        public void toolCalls(String text, List<AiChat.ToolCall> calls) {
            events.add("toolCalls " + calls.get(0).name());
            done.countDown();
        }

        @Override
        public void reasoning(String text) {
            events.add("reasoning " + text);
        }

        @Override
        public void retrying(AiChat.Retry retry) {
            events.add(retry == null ? "retrying null" : "retrying " + retry.problem() + " " + retry.waitMillis());
        }

        @Override
        public void restarted() {
            events.add("restarted");
        }
    }
}
