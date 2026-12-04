package com.aresstack.spaceharvester.app.chat;

import com.aresstack.spaceharvester.ai.AiChat;
import com.aresstack.spaceharvester.app.ui.Favorites;
import com.aresstack.spaceharvester.application.navigation.PageNavigation;
import com.aresstack.spaceharvester.application.snapshot.PageKey;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Zwei Werkzeuge, mit denen der Chat in der App etwas für den Benutzer tut (Angelo 30.11.2026):
 *
 * <ul>
 *   <li>{@value #OPEN}: öffnet ein Ticket oder eine Seite in der Leseansicht – derselbe Weg wie ein Klick auf eine
 *   Quelle unter der Antwort. Die Leseansicht hat keine Reiter, also genau eine Seite je Aufruf.</li>
 *   <li>{@value #FAVORITE}: legt eine Seite als Favorit ab, immer im Favoritenordner, der wie die Kennung des Chats
 *   heißt. Gibt es ihn noch nicht, entsteht er beim ersten Ablegen; danach landet alles im selben Ordner. An der
 *   kryptischen Kennung erkennt man, dass die KI ihn angelegt hat. Ist die Seite schon irgendwo Favorit, bleibt sie,
 *   wo sie ist (wie der Korb der Recherche, {@link com.aresstack.spaceharvester.app.research.FavoritesBasket}).</li>
 * </ul>
 *
 * <p>Die KI kann nichts löschen, nichts verschieben und nichts umbenennen. Kein Werkzeug schickt Seitentext an das
 * Modell; die Antworten nennen nur, was geschehen ist.
 */
public final class ReaderFavoriteChatTools {

    public static final String OPEN = "in_leseansicht_oeffnen";
    public static final String FAVORITE = "favorit_ablegen";

    static final String OPEN_DESCRIPTION = "Öffnet ein Ticket oder eine Seite für den Benutzer in der Leseansicht der "
            + "App (eine Seite je Aufruf), jede in einem eigenen Reiter; ist sie schon offen, kommt ihr Reiter nach "
            + "vorn. Nutze es, wenn der Benutzer ein Ticket oder eine Seite sehen oder geöffnet haben möchte. Gib die "
            + "Kennung im Format Quelle/Seite an, wie sie die anderen Werkzeuge liefern.";
    static final String FAVORITE_DESCRIPTION = "Legt ein Ticket oder eine Seite in den Favoriten des Benutzers ab. "
            + "Alles, was du ablegst, landet von selbst im Favoritenordner dieses Chats; um den Ordner musst du dich "
            + "nicht kümmern. Löschen oder Verschieben kannst du nichts. Gib die Kennung im Format Quelle/Seite an, "
            + "wie sie die anderen Werkzeuge liefern.";
    static final String SCHEMA = "{\"type\":\"object\",\"properties\":{"
            + "\"kennung\":{\"type\":\"string\",\"description\":\"Kennung der Seite im Format Quelle/Seite\"}"
            + "},\"required\":[\"kennung\"]}";

    static final String NO_REF = "Gib im Feld kennung die Kennung der Seite im Format Quelle/Seite an.";
    static final String UNKNOWN = "Diese Kennung kann die App nicht öffnen. Suche die Seite zuerst mit einem der "
            + "anderen Werkzeuge und nimm deren Kennung.";
    static final String OPENED = "In der Leseansicht geöffnet.";
    static final String KEPT = "Als Favorit im Ordner dieses Chats abgelegt.";
    static final String ALREADY = "Die Seite ist schon ein Favorit des Benutzers; sie bleibt, wo sie ist.";
    static final String NO_CHAT = "Ablegen geht erst, wenn der Chat gespeichert ist.";

    static final String CANCELLED = "Abgebrochen.";

    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** Was die Werkzeuge von der App brauchen. */
    public interface Host {

        /**
         * Wo die Seite steht ({@code PageNavigation.position}); wirft, wenn es sie nicht gibt oder der Benutzer sie
         * nicht sehen darf.
         */
        PageNavigation.Position position(String sourceId, String pageId);

        /**
         * Öffnet die Seite in einem eigenen Reiter der Leseansicht (schon offen: dessen Reiter nach vorn); die App
         * wechselt dafür selbst auf den Oberflächen-Thread.
         */
        void open(String sourceId, String pageId);

        /** Die Favoriten des Benutzers. */
        Favorites favorites();

        /** Anzeigename einer Quelle für den Pfad des Favoriten. */
        String sourceTitle(String sourceId);
    }

    private ReaderFavoriteChatTools() {
    }

    /**
     * {@code base} samt {@value #OPEN} und {@value #FAVORITE}; ohne {@code host} unverändert.
     *
     * @param chatId die Kennung des Chats, nach der der Favoritenordner heißt
     */
    public static ChatToolset with(ChatToolset base, Host host, Supplier<String> chatId) {
        if (host == null) {
            return base;
        }
        Objects.requireNonNull(chatId, "chatId");
        // Stopp gilt auch, wenn die Seite gerade nachgeschlagen wird: danach wird nichts mehr geöffnet oder abgelegt.
        AtomicBoolean cancelled = new AtomicBoolean();
        return new ChatToolset() {
            @Override
            public List<AiChat.Tool> definitions() {
                List<AiChat.Tool> all = new ArrayList<>(base.definitions());
                all.add(new AiChat.Tool(OPEN, OPEN_DESCRIPTION, SCHEMA));
                all.add(new AiChat.Tool(FAVORITE, FAVORITE_DESCRIPTION, SCHEMA));
                return all;
            }

            @Override
            public String run(AiChat.ToolCall call) {
                return switch (call.name()) {
                    case OPEN -> cancelled.get() ? CANCELLED : open(call, host, cancelled);
                    case FAVORITE -> cancelled.get() ? CANCELLED : favorite(call, host, chatId.get(), cancelled);
                    default -> base.run(call);
                };
            }

            @Override
            public String describe(AiChat.ToolCall call) {
                return switch (call.name()) {
                    case OPEN -> "Öffnet " + shown(call) + " in der Leseansicht";
                    case FAVORITE -> "Legt " + shown(call) + " in den Favoriten ab";
                    default -> base.describe(call);
                };
            }

            @Override
            public String viewContext() {
                return base.viewContext();
            }

            @Override
            public String viewIdentity() {
                return base.viewIdentity();
            }

            @Override
            public void modelSelected(String model) {
                base.modelSelected(model);
            }

            @Override
            public void cancel() {
                cancelled.set(true);
                base.cancel();
            }

            @Override
            public void questionEnded() {
                base.questionEnded();
            }
        };
    }

    static String open(AiChat.ToolCall call, Host host, AtomicBoolean cancelled) {
        PageKey key = key(call);
        if (key == null) {
            return NO_REF;
        }
        if (located(host, key) == null) {
            return UNKNOWN;
        }
        if (cancelled.get()) {
            return CANCELLED;
        }
        host.open(key.sourceId(), key.pageId());
        return OPENED;
    }

    static String favorite(AiChat.ToolCall call, Host host, String chatId, AtomicBoolean cancelled) {
        PageKey key = key(call);
        if (key == null) {
            return NO_REF;
        }
        if (chatId == null || chatId.isBlank()) {
            return NO_CHAT;
        }
        PageNavigation.Position position = located(host, key);
        if (position == null || position.spaceKey() == null) {
            return UNKNOWN;
        }
        Favorites favorites = host.favorites();
        String title = position.page() == null ? null : position.page().title();
        Favorites.Favorite favorite = Favorites.Favorite.page(key.sourceId(), position.spaceKey(), key.pageId(), title,
                position, host.sourceTitle(key.sourceId()));
        if (cancelled.get()) {
            return CANCELLED;
        }
        // Prüfen und Ablegen in einem Schritt unter der Sperre der Favoriten: Ein gleichzeitiger Stern des Benutzers
        // kann nichts entfernen.
        return favorites.addToNamedFolder(favorite, chatId.strip()) ? KEPT : ALREADY;
    }

    private static PageNavigation.Position located(Host host, PageKey key) {
        try {
            return host.position(key.sourceId(), key.pageId());
        } catch (RuntimeException unknown) {
            ChatTools.diagnosis.accept("Seite für Leseansicht/Favorit nicht gefunden: "
                    + unknown.getClass().getSimpleName());
            return null;
        }
    }

    private static PageKey key(AiChat.ToolCall call) {
        return ChatTools.parse(argument(call));
    }

    private static String argument(AiChat.ToolCall call) {
        try {
            JsonNode arguments = JSON.readTree(call.argumentsJson() == null || call.argumentsJson().isBlank() ? "{}"
                    : call.argumentsJson());
            return arguments == null ? "" : arguments.path("kennung").asString("").strip();
        } catch (JacksonException e) {
            return "";
        }
    }

    /** Die Seite für die gelbe Blase: ihre Kennung bei der Quelle (etwa der Ticketschlüssel). */
    private static String shown(AiChat.ToolCall call) {
        PageKey key = key(call);
        return key == null ? "eine Seite" : "„" + key.pageId() + "“";
    }
}
