package com.aresstack.askai.browser.render;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The NEUTRAL structured capture of one rendered page: container hierarchy, per-container text and
 * link statistics, geometry, visibility and computed colors — measured by the Java-21 sidecar,
 * interpreted exclusively by the Java-8 analysis. Container/link ids are valid ONLY within this
 * snapshot ({@link #snapshotId}/{@link #snapshotGeneration}); resolving them against a different
 * DOM state must be rejected as stale. The capture is bounded ({@link #captureTruncated} and
 * {@link #captureWarnings} report every applied limit) and internally consistent: geometry and
 * structure come from ONE DOM state, verified via {@link #documentFingerprint}.
 */
public final class RenderedPageDocument {

    public final String snapshotId;
    /** Monotonic per session; a new navigation or re-capture bumps it. */
    public final long snapshotGeneration;
    public final String pageUrl;
    public final String pageTitle;
    public final RenderedPageViewport viewport;
    public final RenderedPageFingerprint documentFingerprint;
    public final List<String> rootContainerIds;
    public final List<RenderedContainerDescriptor> containers;
    public final List<RenderedLinkDescriptor> links;
    public final boolean captureTruncated;
    public final List<String> captureWarnings;

    private final Map<String, RenderedContainerDescriptor> containersById;

    public RenderedPageDocument(String snapshotId, long snapshotGeneration, String pageUrl,
                                String pageTitle, RenderedPageViewport viewport,
                                RenderedPageFingerprint documentFingerprint,
                                List<String> rootContainerIds,
                                List<RenderedContainerDescriptor> containers,
                                List<RenderedLinkDescriptor> links, boolean captureTruncated,
                                List<String> captureWarnings) {
        this.snapshotId = snapshotId;
        this.snapshotGeneration = snapshotGeneration;
        this.pageUrl = pageUrl == null ? "" : pageUrl;
        this.pageTitle = pageTitle == null ? "" : pageTitle;
        this.viewport = viewport;
        this.documentFingerprint = documentFingerprint;
        this.rootContainerIds = Collections.unmodifiableList(rootContainerIds);
        this.containers = Collections.unmodifiableList(containers);
        this.links = Collections.unmodifiableList(links);
        this.captureTruncated = captureTruncated;
        this.captureWarnings = Collections.unmodifiableList(captureWarnings);
        Map<String, RenderedContainerDescriptor> byId =
                new LinkedHashMap<String, RenderedContainerDescriptor>();
        for (RenderedContainerDescriptor container : containers) {
            byId.put(container.containerId, container);
        }
        this.containersById = Collections.unmodifiableMap(byId);
    }

    /**
     * This page as the result page of a site's OWN search (an intranet portal, Angelo 28.11.2026): its hits are the
     * site's own pages, so a link to the page's own host or domain counts as a result target like an external one.
     * Links back to the search page itself (same address without query: pager, category tabs, the search form) stay
     * the engine's own; they are never hits. Neither are the site's own links in its page chrome (navigation, header,
     * footer, search form): start page, help and login are menus, not documents.
     */
    public RenderedPageDocument withOwnSiteAsResults() {
        String searchPath = withoutQuery(pageUrl);
        List<RenderedLinkDescriptor> mapped = new java.util.ArrayList<RenderedLinkDescriptor>(links.size());
        for (RenderedLinkDescriptor link : links) {
            String target = link.resolvedTargetUrl.isEmpty() ? link.rawHref : link.resolvedTargetUrl;
            boolean ownSite = link.domainClassification != com.aresstack.askai.browser.domain.DomainClassification
                    .EXTERNAL_DOMAIN;
            boolean menu = withoutQuery(target).equals(searchPath) || insidePageChrome(link.containerId);
            mapped.add(!ownSite || menu ? link : new RenderedLinkDescriptor(
                    link.linkId, link.containerId, link.rawHref, link.resolvedTargetUrl,
                    link.redirectResolutionStatus, link.visibleText, link.surroundingTextExcerpt,
                    link.nearestHeadingText, link.displayedDomainText,
                    com.aresstack.askai.browser.domain.DomainClassification.EXTERNAL_DOMAIN, link.visible,
                    link.boundingBox, link.insideHeading));
        }
        return new RenderedPageDocument(snapshotId, snapshotGeneration, pageUrl, pageTitle, viewport,
                documentFingerprint, rootContainerIds, containers, mapped, captureTruncated, captureWarnings);
    }

    /** Flags of the page chrome around the results: a site's own links there are menus. */
    private static final List<String> PAGE_CHROME = java.util.Arrays.asList("NAV", "HEADER", "FOOTER", "FORM");

    /** Whether the container or one of its ancestors is navigation, header, footer or a form. */
    private boolean insidePageChrome(String containerId) {
        java.util.Set<String> seen = new java.util.HashSet<String>();
        RenderedContainerDescriptor current = containersById.get(containerId);
        while (current != null && seen.add(current.containerId)) {
            for (String flag : current.semanticFlags) {
                if (PAGE_CHROME.contains(flag)) {
                    return true;
                }
            }
            current = containersById.get(current.parentContainerId);
        }
        return false;
    }

    private static String withoutQuery(String url) {
        String plain = url == null ? "" : url;
        for (char stop : new char[]{'?', '#'}) {
            int at = plain.indexOf(stop);
            if (at >= 0) {
                plain = plain.substring(0, at);
            }
        }
        return plain.endsWith("/") ? plain.substring(0, plain.length() - 1) : plain;
    }

    /** @return the container, or null when unknown IN THIS snapshot. */
    public RenderedContainerDescriptor container(String containerId) {
        return containersById.get(containerId);
    }

    /**
     * Guard against stale references: a (snapshotId, containerId) pair from ANOTHER snapshot must
     * never be resolved against this one.
     */
    public boolean owns(String snapshotId, String containerId) {
        return this.snapshotId.equals(snapshotId) && containersById.containsKey(containerId);
    }
}
