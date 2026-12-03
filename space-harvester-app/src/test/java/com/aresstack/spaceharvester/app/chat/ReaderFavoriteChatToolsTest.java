package com.aresstack.spaceharvester.app.chat;

import static org.assertj.core.api.Assertions.assertThat;

import com.aresstack.spaceharvester.ai.AiChat;
import com.aresstack.spaceharvester.app.ui.Favorites;
import com.aresstack.spaceharvester.application.navigation.PageNavigation;
import com.aresstack.spaceharvester.application.sources.HarvestSource;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Der Chat öffnet Seiten in der Leseansicht und legt Favoriten im Ordner des Chats ab (Angelo 30.11.2026). */
class ReaderFavoriteChatToolsTest {

    private static final String CHAT = "7f3c2a10-5b1e-4c7a-9d2e-0a1b2c3d4e5f";

    @TempDir
    Path home;

    private final List<String> opened = new CopyOnWriteArrayList<>();

    private com.aresstack.spaceharvester.app.ui.AppContext context;

    @AfterEach
    void shutdown() {
        if (context != null) {
            context.shutdown();
        }
    }

    private Favorites favorites() {
        Path file = home.resolve("favorites.json");
        return new Favorites(() -> file);
    }

    private ReaderFavoriteChatTools.Host host(Favorites favorites) {
        return new ReaderFavoriteChatTools.Host() {
            @Override
            public PageNavigation.Position position(String sourceId, String pageId) {
                if (pageId.startsWith("unbekannt")) {
                    throw new IllegalStateException("nicht gefunden");
                }
                return new PageNavigation.Position(sourceId, "PROJ", "Projekt", List.of(),
                        new HarvestSource.PageNode(pageId, "Titel " + pageId, "PROJ", false));
            }

            @Override
            public void open(String sourceId, String pageId) {
                opened.add(sourceId + "/" + pageId);
            }

            @Override
            public Favorites favorites() {
                return favorites;
            }

            @Override
            public String sourceTitle(String sourceId) {
                return "Jira";
            }
        };
    }

    private static AiChat.ToolCall call(String name, String ref) {
        return new AiChat.ToolCall("c1", name, "{\"kennung\":\"" + ref + "\"}");
    }

    private ChatToolset tools(Favorites favorites, String chatId) {
        return ReaderFavoriteChatTools.with(new Empty(), host(favorites), () -> chatId);
    }

    @Test
    void bothToolsAreOfferedNextToTheOthers() {
        assertThat(tools(favorites(), CHAT).definitions()).extracting(AiChat.Tool::name)
                .containsExactly("basis", ReaderFavoriteChatTools.OPEN, ReaderFavoriteChatTools.FAVORITE);
    }

    @Test
    void theTurnOffersTheToolsAndFilesTheFavoriteUnderItsChat() throws Exception {
        Favorites favorites = favorites();
        ScriptedChat port = new ScriptedChat(List.of(
                (request, listener) -> listener.toolCalls("", List.of(
                        call(ReaderFavoriteChatTools.FAVORITE, "jira/PROJ-7"),
                        new AiChat.ToolCall("c2", ReaderFavoriteChatTools.OPEN, "{\"kennung\":\"jira/PROJ-7\"}"))),
                (request, listener) -> listener.completed("Abgelegt und geöffnet.")));
        TerminalMaskFixture.Events events = new TerminalMaskFixture.Events();
        context = TerminalMaskFixture.runtime(home.resolve("app"), "");
        ChatTurn turn = new ChatTurn(TerminalMaskFixture.workspace(context), port, "modell", null, List.of(),
                "Merk dir PROJ-7 und zeig es mir", null, "Test", events, Runnable::run)
                .withToolset(new Empty(), "System").readerAndFavorites(host(favorites), CHAT);

        turn.start();
        assertThat(events.done.await(30, TimeUnit.SECONDS)).isTrue();

        assertThat(events.failed).isNull();
        assertThat(TerminalMaskFixture.toolNames(port.requests.get(0)))
                .contains(ReaderFavoriteChatTools.OPEN, ReaderFavoriteChatTools.FAVORITE);
        assertThat(opened).containsExactly("jira/PROJ-7");
        assertThat(favorites.tree()).extracting(entry -> ((Favorites.Folder) entry).name()).containsExactly(CHAT);
        assertThat(events.completed).isEqualTo("Abgelegt und geöffnet.");
    }

    @Test
    void withoutHostNothingIsAdded() {
        Empty base = new Empty();
        assertThat(ReaderFavoriteChatTools.with(base, null, () -> CHAT)).isSameAs(base);
    }

    @Test
    void opensTheTicketInTheReadingView() {
        String result = tools(favorites(), CHAT).run(call(ReaderFavoriteChatTools.OPEN, "jira/PROJ-12"));

        assertThat(result).isEqualTo(ReaderFavoriteChatTools.OPENED);
        assertThat(opened).containsExactly("jira/PROJ-12");
    }

    @Test
    void anUnknownPageIsNotOpened() {
        ChatToolset tools = tools(favorites(), CHAT);

        assertThat(tools.run(call(ReaderFavoriteChatTools.OPEN, "jira/unbekannt-1")))
                .isEqualTo(ReaderFavoriteChatTools.UNKNOWN);
        assertThat(tools.run(call(ReaderFavoriteChatTools.OPEN, "ohne-schraegstrich")))
                .isEqualTo(ReaderFavoriteChatTools.NO_REF);
        assertThat(opened).isEmpty();
    }

    @Test
    void favoritesLandInOneFolderNamedAfterTheChat() {
        Favorites favorites = favorites();
        ChatToolset tools = tools(favorites, CHAT);

        assertThat(tools.run(call(ReaderFavoriteChatTools.FAVORITE, "jira/PROJ-1")))
                .isEqualTo(ReaderFavoriteChatTools.KEPT);
        assertThat(tools.run(call(ReaderFavoriteChatTools.FAVORITE, "jira/PROJ-2")))
                .isEqualTo(ReaderFavoriteChatTools.KEPT);

        List<Favorites.Entry> tree = favorites.tree();
        assertThat(tree).hasSize(1);
        Favorites.Folder folder = (Favorites.Folder) tree.get(0);
        assertThat(folder.name()).isEqualTo(CHAT);
        assertThat(folder.favorites(false)).extracting(Favorites.Favorite::pageId).containsExactly("PROJ-1", "PROJ-2");
        assertThat(folder.favorites(false).get(0).title()).isEqualTo("Titel PROJ-1");
        assertThat(folder.favorites(false).get(0).spaceKey()).isEqualTo("PROJ");
    }

    @Test
    void anExistingChatFolderIsReusedAfterARestart() {
        tools(favorites(), CHAT).run(call(ReaderFavoriteChatTools.FAVORITE, "jira/PROJ-1"));

        Favorites again = favorites();
        tools(again, CHAT).run(call(ReaderFavoriteChatTools.FAVORITE, "jira/PROJ-2"));

        assertThat(again.tree()).hasSize(1);
        assertThat(again.favoritesIn(again.tree().get(0).id(), false)).hasSize(2);
    }

    @Test
    void anotherChatGetsItsOwnFolder() {
        Favorites favorites = favorites();
        tools(favorites, CHAT).run(call(ReaderFavoriteChatTools.FAVORITE, "jira/PROJ-1"));
        tools(favorites, "anderer-chat").run(call(ReaderFavoriteChatTools.FAVORITE, "jira/PROJ-2"));

        assertThat(favorites.tree()).extracting(entry -> ((Favorites.Folder) entry).name())
                .containsExactly(CHAT, "anderer-chat");
    }

    @Test
    void anExistingFavoriteStaysWhereItIsAndIsNeverRemoved() {
        Favorites favorites = favorites();
        String mine = favorites.createFolder("Meins", null);
        favorites.toggle(new Favorites.Favorite("jira", "PROJ", "PROJ-1", "Mein Ticket", List.of(), List.of()), mine);

        String result = tools(favorites, CHAT).run(call(ReaderFavoriteChatTools.FAVORITE, "jira/PROJ-1"));

        assertThat(result).isEqualTo(ReaderFavoriteChatTools.ALREADY);
        assertThat(favorites.favoritesIn(mine, false)).extracting(Favorites.Favorite::pageId)
                .containsExactly("PROJ-1");
        assertThat(favorites.tree()).hasSize(1);
    }

    @Test
    void anUnknownPageCreatesNoFolder() {
        Favorites favorites = favorites();

        String result = tools(favorites, CHAT).run(call(ReaderFavoriteChatTools.FAVORITE, "jira/unbekannt-1"));

        assertThat(result).isEqualTo(ReaderFavoriteChatTools.UNKNOWN);
        assertThat(favorites.tree()).isEmpty();
    }

    @Test
    void afterStopNothingIsOpenedOrFiled() {
        Favorites favorites = favorites();
        ChatToolset tools = tools(favorites, CHAT);
        tools.cancel();

        assertThat(tools.run(call(ReaderFavoriteChatTools.OPEN, "jira/PROJ-1")))
                .isEqualTo(ReaderFavoriteChatTools.CANCELLED);
        assertThat(tools.run(call(ReaderFavoriteChatTools.FAVORITE, "jira/PROJ-1")))
                .isEqualTo(ReaderFavoriteChatTools.CANCELLED);
        assertThat(opened).isEmpty();
        assertThat(favorites.tree()).isEmpty();
    }

    @Test
    void theYellowBubbleNamesTheTicket() {
        ChatToolset tools = tools(favorites(), CHAT);

        assertThat(tools.describe(call(ReaderFavoriteChatTools.OPEN, "jira/PROJ-12")))
                .isEqualTo("Öffnet „PROJ-12“ in der Leseansicht");
        assertThat(tools.describe(call(ReaderFavoriteChatTools.FAVORITE, "jira/PROJ-12")))
                .isEqualTo("Legt „PROJ-12“ in den Favoriten ab");
        assertThat(tools.describe(new AiChat.ToolCall("c2", "basis", "{}"))).isEqualTo("Basis");
    }

    @Test
    void otherCallsGoToTheBase() {
        assertThat(tools(favorites(), CHAT).run(new AiChat.ToolCall("c3", "basis", "{}"))).isEqualTo("aus der Basis");
    }

    private static final class Empty implements ChatToolset {
        @Override
        public List<AiChat.Tool> definitions() {
            return List.of(new AiChat.Tool("basis", "Basis", "{\"type\":\"object\"}"));
        }

        @Override
        public String run(AiChat.ToolCall call) {
            return "aus der Basis";
        }

        @Override
        public String describe(AiChat.ToolCall call) {
            return "Basis";
        }
    }
}
