package com.aresstack.spaceharvester.app.chat;

import com.aresstack.spaceharvester.app.runtime.Workspace;
import com.aresstack.spaceharvester.application.query.KeywordSearch;
import com.aresstack.spaceharvester.application.snapshot.PageKey;
import java.util.Set;

/** Für Tests anderer Pakete: die Chat-Werkzeuge mit einer freigegebenen Seite, ohne Bereich. */
public final class ChatToolsAccess {

    private ChatToolsAccess() {
    }

    private static ChatTools tools(Workspace workspace, PageKey granted) {
        return new ChatTools(workspace, null, granted == null ? Set.of() : Set.of(granted), new ChatTools.Sources() {
            @Override
            public int cite(ChatKnowledge.Excerpt excerpt, PageKey key) {
                return 1;
            }

            @Override
            public void delivered(String spaceKey, PageKey key) {
            }
        });
    }

    /** {@value ChatTools#READ} für eine freigegebene Seite. */
    public static String read(Workspace workspace, String sourceId, String pageId) {
        PageKey key = new PageKey(sourceId, pageId);
        return tools(workspace, key).read(ChatTools.ref(key), 0);
    }

    /** Der Hinweis der Suche auf nur lokal durchsuchte Quellen. */
    public static String localOnlyNote(Workspace workspace, KeywordSearch.Results results) {
        return tools(workspace, null).localOnlyNote(results);
    }
}
