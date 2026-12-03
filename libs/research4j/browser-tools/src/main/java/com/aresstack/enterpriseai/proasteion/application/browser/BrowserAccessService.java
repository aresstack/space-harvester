package com.aresstack.enterpriseai.proasteion.application.browser;

import com.aresstack.enterpriseai.astu.approval.ApprovalDecision;
import com.aresstack.enterpriseai.astu.approval.ApprovalPromptPort;
import com.aresstack.enterpriseai.astu.approval.ApprovalRequest;
import com.aresstack.enterpriseai.astu.approval.ApprovalTarget;
import com.aresstack.enterpriseai.astu.approval.ToolApprovalGate;
import com.aresstack.enterpriseai.astu.chat.ChatConversationId;
import com.aresstack.enterpriseai.browser.api.BrowserAccessGuard;
import com.aresstack.enterpriseai.browser.api.BrowserAccessPolicy;
import com.aresstack.enterpriseai.browser.api.BrowserException;
import com.aresstack.enterpriseai.proasteion.application.config.BrowserAccessConfig;
import com.aresstack.enterpriseai.proasteion.application.config.BrowserProfile;

import java.io.IOException;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Enforces the browser access policy of the chat's active profile (issue #141, Intern or Extern). Only the list of the
 * chosen mode applies (Angelo 28.11.2026): in blacklist mode everything passes except the block list; in whitelist mode
 * the allow list passes and the user is asked about any other host with three answers (once, always allow, cancel).
 * There is no "always forbid" there: everything not on the whitelist is forbidden anyway, and a refusal remembered in
 * the blacklist would not apply. "Always allow" is persisted for the exact host through the {@link BrowserPolicyStore}.
 * {@link #admit} may block the calling (tool) thread while the user decides; it never runs on the UI thread.
 */
public final class BrowserAccessService implements BrowserAccessGuard {

    /** Tool name shown in the approval question. */
    public static final String TOOL_NAME = "browser_navigate";

    private final Function<ChatConversationId, BrowserProfile> profiles;
    private final Function<BrowserProfile, BrowserAccessPolicy> policy;
    private final Supplier<ApprovalPromptPort> prompt;
    private final BrowserPolicyStore store;
    private final long timeoutMillis;

    public BrowserAccessService(Supplier<BrowserAccessPolicy> policy, Supplier<ApprovalPromptPort> prompt,
                                BrowserPolicyStore store) {
        this(policy, prompt, store, ToolApprovalGate.DEFAULT_TIMEOUT_MILLIS);
    }

    public BrowserAccessService(final Supplier<BrowserAccessPolicy> policy, Supplier<ApprovalPromptPort> prompt,
                                BrowserPolicyStore store, long timeoutMillis) {
        this(chat -> BrowserProfile.EXTERNAL, profile -> policy == null ? null : policy.get(), prompt, store,
                timeoutMillis);
        if (policy == null) {
            throw new IllegalArgumentException("policy must not be null");
        }
    }

    /**
     * @param profiles the active profile of a chat (per navigation)
     * @param policy   the current policy of a profile (per navigation, so saved settings apply at once)
     */
    public BrowserAccessService(Function<ChatConversationId, BrowserProfile> profiles,
                                Function<BrowserProfile, BrowserAccessPolicy> policy,
                                Supplier<ApprovalPromptPort> prompt, BrowserPolicyStore store, long timeoutMillis) {
        if (profiles == null || policy == null || prompt == null || store == null) {
            throw new IllegalArgumentException("profiles, policy, prompt and store must not be null");
        }
        this.profiles = profiles;
        this.policy = policy;
        this.prompt = prompt;
        this.store = store;
        this.timeoutMillis = timeoutMillis;
    }

    /**
     * The browser policy of a configuration snapshot. Only the list of the chosen mode applies (Angelo 28.11.2026):
     * allowing by default, the blacklist forbids; blocking by default, the whitelist allows and every other address is
     * asked. The other list stays stored (switching back brings it back) but does not apply.
     */
    public static BrowserAccessPolicy policyOf(BrowserAccessConfig config) {
        if (config == null) {
            return BrowserAccessPolicy.defaults();
        }
        java.util.List<String> none = java.util.Collections.<String>emptyList();
        return config.allowByDefault()
                ? new BrowserAccessPolicy(BrowserAccessPolicy.Mode.ALLOW_BY_DEFAULT, none, config.block())
                : new BrowserAccessPolicy(BrowserAccessPolicy.Mode.BLOCK_BY_DEFAULT, config.allow(), none);
    }

    @Override
    public void admit(ChatConversationId chat, String url) throws BrowserException {
        BrowserException refused = admitAll(chat, java.util.Collections.singletonList(url)).get(url);
        if (refused != null) {
            throw refused;
        }
    }

    /**
     * Several addresses opened together: what the policy allows passes, what it blocks is refused, and the user is
     * asked ONCE about all remaining sites with their addresses (Angelo 30.11.2026, {@code browser_open_many}).
     */
    @Override
    public java.util.Map<String, BrowserException> admitAll(ChatConversationId chat, java.util.List<String> urls) {
        BrowserProfile profile = profiles.apply(chat);
        if (profile == null) {
            profile = BrowserProfile.EXTERNAL;
        }
        BrowserAccessPolicy current = policy.apply(profile);
        if (current == null) {
            current = BrowserAccessPolicy.defaults();
        }
        java.util.Map<String, BrowserException> decisions = new java.util.LinkedHashMap<String, BrowserException>();
        java.util.Map<String, java.util.List<String>> unknown = new java.util.LinkedHashMap<String, java.util.List<String>>();
        for (String url : urls) {
            if (decisions.containsKey(url)) {
                continue;
            }
            BrowserAccessPolicy.Verdict verdict = current.decide(url);
            String host = BrowserAccessPolicy.hostOf(url);
            if (verdict == BrowserAccessPolicy.Verdict.ALLOWED) {
                decisions.put(url, null);
            } else if (verdict == BrowserAccessPolicy.Verdict.BLOCKED || host == null) {
                decisions.put(url, blocked(host == null ? String.valueOf(url) : host));
            } else {
                decisions.put(url, null); // decided below, together with the other unknown sites
                java.util.List<String> ofHost = unknown.get(host);
                if (ofHost == null) {
                    ofHost = new java.util.ArrayList<String>();
                    unknown.put(host, ofHost);
                }
                ofHost.add(url);
            }
        }
        if (unknown.isEmpty()) {
            return decisions;
        }
        ApprovalDecision.Outcome outcome = ask(profile, unknown);
        for (java.util.Map.Entry<String, java.util.List<String>> site : unknown.entrySet()) {
            if (outcome == ApprovalDecision.Outcome.APPROVED_ALWAYS) {
                rememberAllowed(profile, site.getKey());
            }
            boolean approved = outcome == ApprovalDecision.Outcome.APPROVED
                    || outcome == ApprovalDecision.Outcome.APPROVED_ALWAYS;
            for (String url : site.getValue()) {
                decisions.put(url, approved ? null : notApproved(site.getKey()));
            }
        }
        return decisions;
    }

    /** One question for all {@code unknown} sites (host → its addresses); anything but an approval refuses. */
    private ApprovalDecision.Outcome ask(BrowserProfile profile, java.util.Map<String, java.util.List<String>> unknown) {
        String hosts = String.join(", ", unknown.keySet());
        String description;
        if (unknown.size() == 1) {
            String host = unknown.keySet().iterator().next();
            java.util.List<String> addresses = unknown.get(host);
            description = host + " möchte geöffnet werden (Profil " + profile.label() + "): "
                    + (addresses.size() == 1 ? addresses.get(0) : String.join(", ", addresses));
        } else {
            StringBuilder text = new StringBuilder(unknown.size() + " Websites möchten geöffnet werden (Profil "
                    + profile.label() + "):");
            for (java.util.Map.Entry<String, java.util.List<String>> site : unknown.entrySet()) {
                text.append("\n- ").append(site.getKey()).append(": ").append(String.join(", ", site.getValue()));
            }
            description = text.toString();
        }
        ApprovalRequest request = new ApprovalRequest(TOOL_NAME,
                new ApprovalTarget("open", null, hosts, null, description), true, false);
        ApprovalPromptPort port = prompt.get();
        ApprovalDecision decision;
        try {
            decision = (port == null ? ApprovalPromptPort.unavailable() : port).ask(request, timeoutMillis);
        } catch (RuntimeException e) {
            decision = ApprovalDecision.of(request, ApprovalDecision.Outcome.UNAVAILABLE);
        }
        if (decision == null || !request.id().equals(decision.requestId())) {
            return ApprovalDecision.Outcome.REJECTED;
        }
        return decision.outcome();
    }

    @Override
    public boolean refuses(ChatConversationId chat, String url) {
        BrowserProfile profile = profiles.apply(chat);
        BrowserAccessPolicy current = policy.apply(profile == null ? BrowserProfile.EXTERNAL : profile);
        if (current == null) {
            current = BrowserAccessPolicy.defaults();
        }
        return BrowserAccessPolicy.hostOf(url) == null
                || current.decide(url) == BrowserAccessPolicy.Verdict.BLOCKED;
    }

    /** Persists the answer; a failed write still applies the answer to this call. */
    private void rememberAllowed(BrowserProfile profile, String host) {
        try {
            store.allow(profile, host);
        } catch (IOException | RuntimeException ignored) {
            // The decision holds for this navigation; the user can add the rule in Einstellungen > Browser.
        }
    }

    private static BrowserException blocked(String host) {
        return new BrowserException(BrowserException.Kind.BLOCKED,
                "Die Browser-Richtlinie sperrt " + host + " (Einstellungen → Browser).");
    }

    private static BrowserException notApproved(String host) {
        return new BrowserException(BrowserException.Kind.BLOCKED,
                host + " wurde nicht freigegeben (Einstellungen → Browser).");
    }
}
