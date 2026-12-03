package com.aresstack.spaceharvester.application.deadlines;

import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** Steckbriefe im Arbeitsspeicher; nach einem Neustart weg, bis Paket 4c sie dauerhaft ablegt. */
public final class InMemoryLegalSourceProfiles implements LegalSourceProfiles {

    private final Map<String, LegalSourceProfile> profiles = new ConcurrentHashMap<>();

    @Override
    public Optional<LegalSourceProfile> profile(String sourceId, String pageId) {
        return Optional.ofNullable(profiles.get(key(sourceId, pageId)));
    }

    @Override
    public void save(LegalSourceProfile profile) {
        Objects.requireNonNull(profile, "profile");
        profiles.put(key(profile.sourceId(), profile.pageId()), profile);
    }

    private static String key(String sourceId, String pageId) {
        return Objects.requireNonNull(sourceId, "sourceId") + "\n" + Objects.requireNonNull(pageId, "pageId");
    }
}
