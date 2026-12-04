package com.aresstack.spaceharvester.app.ui;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.ref.WeakReference;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * Die Liste hält den Zuhörer stark, nur den Empfänger schwach: Solange das Fenster lebt, wird es benachrichtigt, auch
 * nach einer Speicherbereinigung; ein geschlossenes Fenster wird freigegeben, und der Zuhörer trägt sich aus.
 */
class WeakListenersTest {

    private static final class Window {
        final AtomicInteger told = new AtomicInteger();
    }

    private static void collect(WeakReference<?> reference) throws InterruptedException {
        for (int i = 0; i < 50 && reference.get() != null; i++) {
            System.gc();
            Thread.sleep(20);
        }
    }

    @Test
    void aLivingWindowIsToldAfterGarbageCollectionAndAClosedOneIsReleased() throws Exception {
        List<Runnable> shared = new CopyOnWriteArrayList<>();
        Window living = new Window();
        shared.add(WeakListeners.of(living, window -> window.told.incrementAndGet(), shared::remove));
        Window closed = new Window();
        shared.add(WeakListeners.of(closed, window -> window.told.incrementAndGet(), shared::remove));
        WeakReference<Window> gone = new WeakReference<>(closed);
        closed = null;

        collect(gone);
        shared.forEach(Runnable::run);

        assertThat(gone.get()).as("das geschlossene Fenster ist freigegeben").isNull();
        assertThat(living.told.get()).as("das lebende Fenster hört weiter zu").isEqualTo(1);
        assertThat(shared).as("der Zuhörer des geschlossenen Fensters hat sich ausgetragen").hasSize(1);
    }

    @Test
    void theConsumerFormBehavesTheSame() throws Exception {
        List<java.util.function.Consumer<String>> shared = new CopyOnWriteArrayList<>();
        Window living = new Window();
        shared.add(WeakListeners.consumer(living, (window, value) -> window.told.addAndGet(value.length()),
                shared::remove));
        Window closed = new Window();
        shared.add(WeakListeners.consumer(closed, (window, value) -> window.told.incrementAndGet(), shared::remove));
        WeakReference<Window> gone = new WeakReference<>(closed);
        closed = null;

        collect(gone);
        shared.forEach(listener -> listener.accept("abc"));

        assertThat(gone.get()).isNull();
        assertThat(living.told.get()).isEqualTo(3);
        assertThat(shared).hasSize(1);
    }
}
