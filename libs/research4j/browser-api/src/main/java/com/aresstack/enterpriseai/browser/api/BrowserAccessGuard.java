package com.aresstack.enterpriseai.browser.api;

import com.aresstack.enterpriseai.astu.chat.ChatConversationId;

/**
 * Decides whether a chat browser may open an address. Called before every navigation and again with the
 * final address after redirects. An implementation may block while it asks the user.
 */
public interface BrowserAccessGuard {

    /**
     * Returns normally when the address may be opened.
     *
     * @throws BrowserException of kind {@link BrowserException.Kind#BLOCKED} when it must not be opened
     */
    void admit(ChatConversationId chat, String url) throws BrowserException;

    /**
     * Whether the block list of the chat's policy refuses {@code url}, without asking anyone. Used where the chat
     * only sees addresses (search hits, the search engines a search visits): what is refused is left out, an
     * unknown address is asked about only when it is opened ({@link #admit}).
     */
    default boolean refuses(ChatConversationId chat, String url) {
        return false;
    }

    /**
     * Admits several addresses that are opened together ({@code browser_open_many}): an implementation that asks the
     * user asks ONCE for all unknown sites (Angelo 30.11.2026), not once per site. Returns, per address in the given
     * order, {@code null} when it may be opened, else the refusal. By default every address is admitted on its own.
     */
    default java.util.Map<String, BrowserException> admitAll(ChatConversationId chat, java.util.List<String> urls) {
        java.util.Map<String, BrowserException> decisions = new java.util.LinkedHashMap<String, BrowserException>();
        java.util.Map<String, BrowserException> byHost = new java.util.HashMap<String, BrowserException>();
        for (String url : urls) {
            if (decisions.containsKey(url)) {
                continue;
            }
            String host = BrowserAccessPolicy.hostOf(url);
            if (host != null && byHost.containsKey(host)) {
                decisions.put(url, byHost.get(host)); // one decision per site
                continue;
            }
            BrowserException refused = null;
            try {
                admit(chat, url);
            } catch (BrowserException e) {
                refused = e;
            }
            decisions.put(url, refused);
            if (host != null) {
                byHost.put(host, refused);
            }
        }
        return decisions;
    }

    /** A guard that admits every address. */
    static BrowserAccessGuard allowAll() {
        return (chat, url) -> { };
    }
}
