package com.aresstack.enterpriseai.proasteion.application.browser;

import com.aresstack.enterpriseai.astu.approval.ApprovalDecision;
import com.aresstack.enterpriseai.astu.approval.ApprovalPromptPort;
import com.aresstack.enterpriseai.astu.approval.ApprovalRequest;
import com.aresstack.enterpriseai.astu.chat.ChatConversationId;
import com.aresstack.enterpriseai.browser.api.BrowserAccessPolicy;
import com.aresstack.enterpriseai.browser.api.BrowserException;
import com.aresstack.enterpriseai.proasteion.application.config.BrowserAccessConfig;
import com.aresstack.enterpriseai.proasteion.application.config.BrowserProfile;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class BrowserAccessServiceTest {

    private final ChatConversationId chat = new ChatConversationId("chat-1");
    private final List<ApprovalRequest> asked = new ArrayList<ApprovalRequest>();
    private final List<String> allowed = new ArrayList<String>();
    private final List<String> blocked = new ArrayList<String>();

    private final BrowserPolicyStore store = new BrowserPolicyStore() {
        @Override
        public void allow(BrowserProfile profile, String host) {
            allowed.add(profile == BrowserProfile.INTERNAL ? "intern:" + host : host);
        }

        @Override
        public void block(BrowserProfile profile, String host) {
            blocked.add(profile == BrowserProfile.INTERNAL ? "intern:" + host : host);
        }
    };

    private BrowserAccessService service(BrowserAccessConfig config, final ApprovalDecision.Outcome answer) {
        ApprovalPromptPort prompt = (request, timeoutMillis) -> {
            asked.add(request);
            return ApprovalDecision.of(request, answer);
        };
        return new BrowserAccessService(() -> BrowserAccessService.policyOf(config), () -> prompt, store, 1000);
    }

    private static BrowserAccessConfig config(boolean allowByDefault, String allow, String block) {
        return new BrowserAccessConfig(allowByDefault, BrowserAccessConfig.split(allow),
                BrowserAccessConfig.split(block));
    }

    private void assertBlocked(BrowserAccessService service, String url) {
        try {
            service.admit(chat, url);
            fail("expected BLOCKED for " + url);
        } catch (BrowserException expected) {
            assertEquals(BrowserException.Kind.BLOCKED, expected.kind());
        }
    }

    @Test
    public void allowListPassesWithoutQuestion() throws Exception {
        service(config(false, "example.org", null), ApprovalDecision.Outcome.REJECTED)
                .admit(chat, "https://example.org/a");
        assertTrue(asked.isEmpty());
    }

    @Test
    public void blockListWinsEvenInAllowMode() {
        assertBlocked(service(config(true, "example.org", "example.org"), ApprovalDecision.Outcome.APPROVED),
                "https://example.org/");
        assertTrue(asked.isEmpty());
    }

    @Test
    public void unknownHostAsksWithAlwaysOptions() throws Exception {
        service(config(false, null, null), ApprovalDecision.Outcome.APPROVED).admit(chat, "https://new.example/x");
        assertEquals(1, asked.size());
        assertTrue(asked.get(0).offersAlways());
        assertEquals("new.example", asked.get(0).target().targetId());
        assertTrue(allowed.isEmpty());
    }

    @Test
    public void alwaysAllowPersistsExactHost() throws Exception {
        service(config(false, null, null), ApprovalDecision.Outcome.APPROVED_ALWAYS)
                .admit(chat, "https://WWW.New.Example/x");
        assertEquals(Collections.singletonList("www.new.example"), allowed);
    }

    /**
     * The question only comes in whitelist mode, where everything not allowed is forbidden anyway: it offers no
     * "always forbid", whose blacklist entry would not apply there and the next visit would ask again.
     */
    @Test
    public void theWhitelistQuestionOffersNoAlwaysForbidAndRemembersNoRefusal() {
        assertBlocked(service(config(false, null, null), ApprovalDecision.Outcome.REJECTED_ALWAYS),
                "https://bad.example/");
        assertTrue(asked.get(0).offersAlways());
        assertFalse(asked.get(0).offersAlwaysForbid());
        assertTrue("nothing goes into a list that does not apply", blocked.isEmpty());
    }

    @Test
    public void otherAnswersBlockWithoutPersisting() {
        for (ApprovalDecision.Outcome outcome : Arrays.asList(ApprovalDecision.Outcome.REJECTED,
                ApprovalDecision.Outcome.TIMEOUT, ApprovalDecision.Outcome.CANCELLED,
                ApprovalDecision.Outcome.UNAVAILABLE)) {
            assertBlocked(service(config(false, null, null), outcome), "https://x.example/");
        }
        assertTrue(allowed.isEmpty());
        assertTrue(blocked.isEmpty());
    }

    @Test
    public void allowModeAndNonHttpSchemesPass() throws Exception {
        service(config(true, null, null), ApprovalDecision.Outcome.REJECTED).admit(chat, "https://any.example/");
        service(config(false, null, null), ApprovalDecision.Outcome.REJECTED).admit(chat, "about:blank");
        assertTrue(asked.isEmpty());
        assertEquals(BrowserAccessPolicy.Mode.BLOCK_BY_DEFAULT,
                BrowserAccessService.policyOf(BrowserAccessConfig.defaults()).mode());
    }

    @Test
    public void theChatsActiveProfileDecidesAndAlwaysAnswersGoIntoItsList() throws Exception {
        final BrowserAccessConfig both = config(true, "", "").withInternal(config(false, "intranet.example", ""));
        final ChatConversationId internalChat = new ChatConversationId("chat-intern");
        ApprovalPromptPort prompt = (request, timeoutMillis) -> {
            asked.add(request);
            return ApprovalDecision.of(request, ApprovalDecision.Outcome.APPROVED_ALWAYS);
        };
        BrowserAccessService service = new BrowserAccessService(
                c -> internalChat.equals(c) ? BrowserProfile.INTERNAL : BrowserProfile.EXTERNAL,
                profile -> BrowserAccessService.policyOf(both.profile(profile)), () -> prompt, store, 1000);

        service.admit(chat, "https://public.example/");
        assertTrue("external profile allows by default", asked.isEmpty());
        service.admit(internalChat, "https://intranet.example/start");
        assertTrue("internal whitelist passes", asked.isEmpty());
        service.admit(internalChat, "https://other.example/");
        assertEquals(1, asked.size());
        assertEquals(java.util.Collections.singletonList("intern:other.example"), allowed);
    }

    /** Angelo 28.11.2026: only the list of the chosen mode applies; the other one stays stored but has no effect. */
    @Test
    public void onlyTheListOfTheChosenModeApplies() throws Exception {
        BrowserAccessConfig whitelistMode = config(false, "intranet.example", "intranet.example, other.example");
        assertEquals(BrowserAccessPolicy.Verdict.ALLOWED,
                BrowserAccessService.policyOf(whitelistMode).decide("https://intranet.example/"));
        assertEquals("not on the whitelist: asked, the stored blacklist does not apply",
                BrowserAccessPolicy.Verdict.UNKNOWN,
                BrowserAccessService.policyOf(whitelistMode).decide("https://other.example/"));

        BrowserAccessConfig blacklistMode = config(true, "bad.example", "bad.example");
        assertEquals(BrowserAccessPolicy.Verdict.BLOCKED,
                BrowserAccessService.policyOf(blacklistMode).decide("https://bad.example/"));
        assertEquals(BrowserAccessPolicy.Verdict.ALLOWED,
                BrowserAccessService.policyOf(blacklistMode).decide("https://public.example/"));
    }

    /** Angelo 30.11.2026: several pages opened together ask ONCE for all unknown sites, naming every address. */
    @Test
    public void severalPagesAskOnceForAllUnknownSites() {
        BrowserAccessService service = service(config(false, "intranet.example", null),
                ApprovalDecision.Outcome.APPROVED_ALWAYS);

        java.util.Map<String, BrowserException> decisions = service.admitAll(chat, Arrays.asList(
                "https://intranet.example/a", "https://one.example/x", "https://two.example/y",
                "https://one.example/z"));

        assertEquals(1, asked.size());
        assertFalse(asked.get(0).offersAlwaysForbid());
        String question = asked.get(0).target().description();
        assertTrue(question, question.startsWith("2 Websites möchten geöffnet werden"));
        assertTrue(question, question.contains("one.example: https://one.example/x, https://one.example/z")
                && question.contains("two.example: https://two.example/y"));
        assertFalse("the whitelisted site is not asked about", question.contains("intranet.example"));
        for (BrowserException refused : decisions.values()) {
            assertEquals(null, refused);
        }
        assertEquals(Arrays.asList("one.example", "two.example"), allowed);
    }

    @Test
    public void aRefusalOfTheOneQuestionRefusesAllItsSitesButNotTheAllowedOnes() {
        java.util.Map<String, BrowserException> decisions = service(config(false, "intranet.example", null),
                ApprovalDecision.Outcome.REJECTED).admitAll(chat, Arrays.asList("https://intranet.example/a",
                "https://one.example/x", "https://two.example/y"));

        assertEquals(1, asked.size());
        assertEquals(null, decisions.get("https://intranet.example/a"));
        assertEquals(BrowserException.Kind.BLOCKED, decisions.get("https://one.example/x").kind());
        assertEquals(BrowserException.Kind.BLOCKED, decisions.get("https://two.example/y").kind());
    }

    @Test
    public void refusesOnlyWhatTheBlockListRefusesAndNeverAsks() {
        // The blacklist applies in its mode (allow by default); a whitelist mode asks instead of refusing.
        BrowserAccessService service = service(config(true, "example.org", "blocked.example, *.blocked.example"),
                ApprovalDecision.Outcome.APPROVED);
        assertTrue(service.refuses(chat, "https://blocked.example/a"));
        assertTrue("a subdomain rule of the block list", service.refuses(chat, "https://www.blocked.example/a"));
        assertTrue("no host, nothing to admit", service.refuses(chat, "not a url"));
        assertFalse(service.refuses(chat, "https://example.org/a"));
        assertFalse("an unknown site is not refused", service.refuses(chat, "https://unknown.example/a"));
        assertFalse("whitelist mode: an unknown site is asked about only when it is opened",
                service(config(false, "example.org", "blocked.example"), ApprovalDecision.Outcome.APPROVED)
                        .refuses(chat, "https://unknown.example/a"));
        assertTrue(asked.isEmpty());
    }

    @Test
    public void theDelegatingGuardRefusesEverythingUntilThePolicyIsLoaded() {
        DelegatingBrowserAccessGuard guard = new DelegatingBrowserAccessGuard();
        assertTrue(guard.refuses(chat, "https://example.org/"));
        guard.delegateTo(service(config(true, null, "blocked.example"), ApprovalDecision.Outcome.REJECTED));
        assertFalse(guard.refuses(chat, "https://example.org/"));
        assertTrue(guard.refuses(chat, "https://blocked.example/"));
    }
}
