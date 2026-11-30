package com.aresstack.spaceharvester.app.credentials;

import com.aresstack.enterpriseai.adyton.SecretUnavailableException;
import com.aresstack.enterpriseai.adyton.SecretVault;
import com.aresstack.enterpriseai.adyton.VaultEntry;
import com.aresstack.enterpriseai.adyton.VaultEntryDraft;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Auftrag 3b, point 7: after „Ja“ only the password of the entry changes, every other field stays (data invented). */
class KeePassLinkPasswordTest {

    /** An entry kept whole, as KeePass keeps it. */
    private record Kept(String user, String password, String location, Map<String, String> fields) {
    }

    private static final class WholeVault implements SecretVault {
        final Map<String, Kept> entries = new LinkedHashMap<>();
        int saves;

        @Override
        public List<VaultEntry> list() {
            return List.of();
        }

        @Override
        public VaultEntryDraft read(String title) throws SecretUnavailableException {
            Kept kept = entries.get(title);
            if (kept == null) {
                throw new SecretUnavailableException(SecretUnavailableException.Reason.NOT_FOUND, null, title);
            }
            return new VaultEntryDraft(title, kept.user(), kept.password().toCharArray(), kept.location(),
                    kept.fields());
        }

        @Override
        public void save(VaultEntryDraft entry) {
            saves++;
            entries.put(entry.title(), new Kept(entry.userName(), new String(entry.copyPassword()), entry.location(),
                    entry.fields()));
        }

        @Override
        public void create(VaultEntryDraft entry) {
            save(entry);
        }

        @Override
        public void remove(String title) {
            entries.remove(title);
        }
    }

    @Test
    void onlyThePasswordChanges() throws Exception {
        WholeVault vault = new WholeVault();
        vault.entries.put("Obstladen/Kasse", new Kept("kasse.login", "Birne.Kern", "https://obst.example/konto",
                Map.of("otp", "ERFUNDEN")));
        KeePassLink link = new KeePassLink(vault, () -> true);
        char[] fresh = "Qx7#Wv9+".toCharArray();

        link.changePassword("Obstladen/Kasse", fresh);

        assertThat(vault.saves).isOne();
        assertThat(vault.entries.get("Obstladen/Kasse")).isEqualTo(new Kept("kasse.login", "Qx7#Wv9+",
                "https://obst.example/konto", Map.of("otp", "ERFUNDEN")));
        try (VaultEntryDraft next = link.read("Obstladen/Kasse")) {
            assertThat(next.copyPassword()).as("the next read takes the new password").containsExactly(fresh);
        }
    }
}
