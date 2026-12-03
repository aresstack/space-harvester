package com.aresstack.enterpriseai.ui.comic.bubble;

import com.aresstack.enterpriseai.ui.comic.theme.ThemeColor;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextArea;
import javax.swing.Timer;
import javax.swing.UIManager;
import javax.swing.border.EmptyBorder;
import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.awt.font.FontRenderContext;
import java.awt.geom.AffineTransform;
import java.awt.geom.Area;
import java.awt.geom.Ellipse2D;
import java.awt.geom.RoundRectangle2D;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * A reusable comic thought bubble with a rising-circle trail, a burst and a floating result summary. It
 * is theme-driven ({@link ThoughtBubbleTheme}) so the same drawing/animation renders as an amber
 * tool-activity bubble ({@link AgentActivityBubblePanel}) or a green assistant-thinking bubble
 * ({@link AssistantThinkingBubblePanel}) without duplicating any logic.
 *
 * <p>Direction rule: the rising circles always point toward the centre of the transcript — a left-side
 * bubble's circles rise to the right, a right-side bubble's to the left — and grow as they rise.</p>
 *
 * <p>With {@link ThoughtBubbleTheme#plain()} it renders instead as a plain card in the shape of the speech
 * bubbles, with a small turning gear before the title while running and a short fade on completion.</p>
 *
 * <p>Cheap to animate: while running, a plain card repaints only its gear (every {@value #GEAR_STEP_MILLIS} ms)
 * and a comic cloud only its connector strip; the cloud shape is built once per size.</p>
 */
public class AnimatedThoughtBubblePanel extends JPanel {

    public enum VisualState {
        RUNNING,
        BURSTING,
        FLOATING_RESULT,
        FINISHED
    }

    public enum ResultKind {
        SUCCESS,
        FAILURE,
        CANCELLED
    }

    /**
     * Optional sink for the finished summary. When set, the burst hands the decorated summary off to be
     * animated elsewhere (e.g. a transcript-wide overlay that rises to the top edge) instead of the
     * in-row float. The bubble then finishes immediately so its row can be removed.
     */
    public interface SummaryFloatHandler {
        void floatSummary(AnimatedThoughtBubblePanel source, String text, Color accent, Font font);
    }

    private static final int COMIC_CONNECTOR_SPACE = 58;
    private static final int ARC = 24;
    private static final int COMIC_CONTENT_PADDING = 17;
    /** Plain card: free strip as wide as a speech bubble's tail, so the card lines up with the bubbles. */
    private static final int PLAIN_CONNECTOR_SPACE = 16;
    /** Plain card: the same corner as the speech bubbles. */
    private static final int PLAIN_ARC = 22;
    private static final int PLAIN_CONTENT_PADDING = 12;
    /** Plain card: whole pixels of room behind the title, past the gear and its gap. */
    private static final int PLAIN_TITLE_SLACK = 2;
    /** Vertical gap of the BorderLayout between title, text and the south stack. */
    private static final int ROW_GAP = 5;
    private static final int COMIC_MINIMUM_HEIGHT = 104;
    private static final int DEFAULT_MAXIMUM_WIDTH = 600;
    private static final int TIMER_DELAY_MILLIS = 33;
    /** Plain card: frame interval of the turning gear while running — a calm step, never a full repaint. */
    static final int GEAR_STEP_MILLIS = 120;
    /** Plain card: degrees per step; with eight teeth 15 degrees reads as smooth turning. */
    private static final double GEAR_STEP_DEGREES = 15.0d;
    /** Plain card with an own symbol: how far it swings to each side, in degrees. */
    private static final double SYMBOL_SWING_DEGREES = 16.0d;
    /** Plain card with an own symbol: steps for one swing there and back. */
    private static final int SYMBOL_SWING_STEPS = 12;
    /**
     * Plain card with an own symbol: share of the icon square the symbol is drawn at, so that even at the widest swing
     * its rotated square stays inside the icon (a square turned by a fits into a square of side cos a + sin a).
     */
    private static final double SYMBOL_FIT_SHARE = 1.0d
            / (Math.cos(Math.toRadians(SYMBOL_SWING_DEGREES)) + Math.sin(Math.toRadians(SYMBOL_SWING_DEGREES)));
    /** Comic trail dots reach this far past the connector strip into the cloud (largest radius). */
    private static final int TRAIL_OVERHANG = 9;
    private static final long BURST_DURATION_MILLIS = 320L;
    private static final long FLOAT_DURATION_MILLIS = 1250L;
    private static final int FLOAT_DISTANCE = 54;

    private final BubbleSide side;
    private final ThoughtBubbleTheme theme;
    /** The plain card style of {@link ThoughtBubbleTheme#plain()} instead of the comic cloud. */
    private final boolean plain;
    private final int connectorSpace;
    private final int contentPadding;
    private final int minimumHeight;
    /** Plain card only: the turning gear before the title. */
    private final GearIcon gear;
    /** Comic cloud of the last size, so a running bubble does not rebuild four area unions every frame. */
    private Area cachedCloud;
    private int cachedCloudWidth = -1;
    private int cachedCloudHeight = -1;
    private final JLabel titleLabel;
    private final JTextArea explanationArea;
    private final Timer animationTimer;
    private final List<BurstParticle> burstParticles;

    private VisualState visualState;
    private long animationStartedAt;
    private long phaseStartedAt;
    private String resultSummary;
    private ResultKind resultKind;
    private Runnable completionListener;
    private int maximumBubbleWidth;
    private SummaryFloatHandler summaryFloatHandler;

    protected AnimatedThoughtBubblePanel(BubbleSide side, ThoughtBubbleTheme theme, String title,
                                         String explanation) {
        if (side == null) {
            throw new IllegalArgumentException("side must not be null");
        }
        if (theme == null) {
            throw new IllegalArgumentException("theme must not be null");
        }
        this.side = side;
        this.theme = theme;
        this.plain = theme.isPlain();
        this.connectorSpace = plain ? PLAIN_CONNECTOR_SPACE : COMIC_CONNECTOR_SPACE;
        this.contentPadding = plain ? PLAIN_CONTENT_PADDING : COMIC_CONTENT_PADDING;
        this.minimumHeight = plain ? 0 : COMIC_MINIMUM_HEIGHT;
        this.maximumBubbleWidth = DEFAULT_MAXIMUM_WIDTH;
        this.titleLabel = createTitleLabel(title);
        this.gear = plain ? new GearIcon() : null;
        this.explanationArea = createExplanationArea(explanation);
        this.burstParticles = createBurstParticles();
        this.visualState = VisualState.RUNNING;
        this.animationStartedAt = System.currentTimeMillis();
        this.phaseStartedAt = animationStartedAt;
        this.animationTimer = createAnimationTimer();
        buildUi();
        animationTimer.start();
    }

    public BubbleSide getSide() {
        return side;
    }

    public VisualState getVisualState() {
        return visualState;
    }

    public String getTitle() {
        return titleLabel.getText();
    }

    public String getExplanation() {
        return explanationArea.getText().replace(String.valueOf(INLINE_GAP), "");
    }

    /** Non-breaking (UAX #14: glue) space reserving room for the inline actions right after their anchor. */
    private static final char INLINE_GAP = '\u2007';
    /** Gap in pixels before, between and after the inline actions. */
    private static final int INLINE_SPACING = 4;
    private String inlineAnchor;
    private final List<JComponent> inlineActions = new ArrayList<JComponent>();

    /**
     * Small buttons INSIDE the text, right behind the first occurrence of {@code anchor} on the same line (e.g. a
     * retry and an open button behind "1 of them not loaded"): the text keeps room for them with non-breaking spaces,
     * so they wrap together with the anchor's last word. Without the anchor in the text the actions stay hidden;
     * {@code null} or no actions removes them.
     */
    public void setInlineActions(String anchor, List<? extends JComponent> actions) {
        for (JComponent action : inlineActions) {
            explanationArea.remove(action);
        }
        inlineActions.clear();
        inlineAnchor = anchor == null || anchor.isEmpty() ? null : anchor;
        if (inlineAnchor != null && actions != null) {
            for (JComponent action : actions) {
                inlineActions.add(action);
                explanationArea.add(action);
            }
        }
        applyExplanation(getExplanation());
        refreshLayout();
    }

    /** The inline actions as set (tests). */
    List<JComponent> inlineActions() {
        return java.util.Collections.unmodifiableList(inlineActions);
    }

    private String withInlineGap(String text) {
        if (inlineAnchor == null || inlineActions.isEmpty()) {
            return text;
        }
        int at = text.indexOf(inlineAnchor);
        if (at < 0) {
            return text;
        }
        FontMetrics metrics = explanationArea.getFontMetrics(explanationArea.getFont());
        int needed = INLINE_SPACING;
        for (JComponent action : inlineActions) {
            needed += action.getPreferredSize().width + INLINE_SPACING;
        }
        int gap = Math.max(1, metrics.charWidth(INLINE_GAP));
        int count = (needed + gap - 1) / gap;
        StringBuilder room = new StringBuilder();
        for (int i = 0; i < count; i++) {
            room.append(INLINE_GAP);
        }
        int end = at + inlineAnchor.length();
        return text.substring(0, end) + room + text.substring(end);
    }

    /** Puts the inline actions over the room behind their anchor, vertically centred on its line. */
    private void placeInlineActions() {
        if (inlineActions.isEmpty()) {
            return;
        }
        String text = explanationArea.getText();
        int at = text.indexOf(INLINE_GAP);
        java.awt.Rectangle line = null;
        if (at >= 0 && explanationArea.getWidth() > 0) {
            try {
                line = explanationArea.modelToView(at);
            } catch (javax.swing.text.BadLocationException outOfText) {
                line = null;
            }
        }
        int x = line == null ? 0 : line.x + INLINE_SPACING;
        for (JComponent action : inlineActions) {
            Dimension size = action.getPreferredSize();
            action.setVisible(line != null);
            if (line != null) {
                action.setBounds(x, line.y + (line.height - size.height) / 2, size.width, size.height);
                x += size.width + INLINE_SPACING;
            }
        }
    }

    @Override
    public void doLayout() {
        super.doLayout();
        placeInlineActions();
    }

    /**
     * A plain card's own symbol before the title instead of the turning gear, e.g. the icon of the tool at
     * work; it swings gently while the activity runs. {@code null} brings the gear back. A comic cloud has no
     * symbol and ignores this.
     */
    public void setActivitySymbol(ActivitySymbol symbol) {
        if (gear != null) {
            gear.symbol = symbol;
            gear.repaint();
        }
    }

    public String getResultSummary() {
        return resultSummary;
    }

    public boolean isAnimationRunning() {
        return animationTimer.isRunning();
    }

    public void updateActivity(String title, String explanation) {
        if (visualState != VisualState.RUNNING) {
            return;
        }
        titleLabel.setText(normalize(title));
        applyExplanation(explanation);
        refreshLayout();
    }

    /**
     * The machine-readable progress marker an activity update may carry at its end:
     * {@code [[bar:current/total]]} — stripped from the visible text and rendered as the comic
     * progress bar below it (e.g. visited pages vs. relevant links of a web search).
     */
    private static final java.util.regex.Pattern BAR_MARKER =
            java.util.regex.Pattern.compile("\\s*\\[\\[bar:(\\d+)/(\\d+)\\]\\]\\s*");

    private void applyExplanation(String explanation) {
        String text = normalize(explanation);
        int current = -1;
        int total = -1;
        java.util.regex.Matcher marker = BAR_MARKER.matcher(text);
        if (marker.find()) {
            try {
                current = Integer.parseInt(marker.group(1));
                total = Integer.parseInt(marker.group(2));
            } catch (NumberFormatException impossibleByPattern) {
                current = -1;
                total = -1;
            }
            text = marker.replaceAll(" ").trim();
        }
        explanationArea.setText(withInlineGap(text));
        // A plain card without text is just its title line: no empty text row below it.
        explanationArea.setVisible(!plain || !text.isEmpty());
        progressStrip.update(current, total);
    }

    /** Appends a streamed delta to the bubble body (used to stream thinking text live). */
    public void appendBodyText(String delta) {
        if (visualState != VisualState.RUNNING || delta == null || delta.isEmpty()) {
            return;
        }
        explanationArea.setText(explanationArea.getText() + delta);
        explanationArea.setVisible(true);
        refreshLayout();
    }

    public void completeSuccessfully(String summary, Runnable afterAnimation) {
        complete(ResultKind.SUCCESS, summary, afterAnimation);
    }

    public void completeWithFailure(String summary, Runnable afterAnimation) {
        complete(ResultKind.FAILURE, summary, afterAnimation);
    }

    public void cancel(String summary, Runnable afterAnimation) {
        complete(ResultKind.CANCELLED, summary, afterAnimation);
    }

    public void stopAnimation() {
        animationTimer.stop();
    }

    /** Route the finished summary to an external animator (e.g. a transcript overlay). */
    public void setSummaryFloatHandler(SummaryFloatHandler handler) {
        this.summaryFloatHandler = handler;
    }

    public void setMaximumBubbleWidth(int maximumBubbleWidth) {
        if (maximumBubbleWidth < 180) {
            throw new IllegalArgumentException("maximumBubbleWidth must be at least 180");
        }
        this.maximumBubbleWidth = maximumBubbleWidth;
        refreshLayout();
    }

    @Override
    public Dimension getPreferredSize() {
        // The REPORTED width comes from the natural text width against the configured maximum —
        // NEVER from the current layout width: feeding getWidth() into the reported width once made
        // an initially narrow layout measure narrow, report narrow, and stay narrow forever.
        int contentMaximumWidth = maximumBubbleWidth - connectorSpace - (contentPadding * 2);
        int naturalWidth = calculateNaturalTextWidth();
        int reportedContentWidth = Math.max(180, Math.min(contentMaximumWidth, naturalWidth));
        // The HEIGHT is measured at the width the transcript really laid us out at (when known):
        // that is what keeps the bar/link rows BELOW a wrapped second line instead of on top of it.
        int measureWidth = reportedContentWidth;
        if (getWidth() > 0) {
            measureWidth = Math.max(180,
                    Math.min(reportedContentWidth, getWidth() - connectorSpace - (contentPadding * 2)));
        }
        explanationArea.setSize(new Dimension(measureWidth, Short.MAX_VALUE));
        Dimension explanationSize = explanationArea.isVisible() ? explanationArea.getPreferredSize()
                : new Dimension(0, 0);
        Dimension titleSize = headerRow.getPreferredSize();
        // Exactly as BorderLayout lays out: a VISIBLE south stack costs its gap even while its bar is hidden
        // (height 0). Leaving that gap out once clipped the last text line by those pixels.
        int south = southStack.isVisible() ? southStack.getPreferredSize().height + ROW_GAP : 0;
        int width = Math.max(reportedContentWidth,
                titleSize.width + scaledTitleReserve() + (plain ? PLAIN_TITLE_SLACK : 0))
                + (contentPadding * 2)
                + connectorSpace;
        int height = contentPadding * 2 + titleSize.height + ROW_GAP + explanationSize.height + south;
        return new Dimension(Math.min(maximumBubbleWidth, width), Math.max(minimumHeight, height));
    }

    @Override
    protected void paintComponent(Graphics graphics) {
        Graphics2D copy = (Graphics2D) graphics.create();
        try {
            applyQualityHints(copy);
            if (visualState == VisualState.RUNNING) {
                paintRunningActivity(copy);
            } else if (visualState == VisualState.BURSTING) {
                paintBurst(copy);
            } else if (visualState == VisualState.FLOATING_RESULT) {
                paintFloatingResult(copy);
            }
        } finally {
            copy.dispose();
        }
        super.paintComponent(graphics);
    }

    private void buildUi() {
        setOpaque(false);
        setLayout(new BorderLayout(0, ROW_GAP));
        setBorder(createContentBorder());
        headerRow.setOpaque(false);
        // CENTER/EAST instead of a box with glue: the stamp is right-aligned however wide the
        // transcript really lays this bubble out. The title takes CENTER, not WEST: WEST hands it exactly
        // its width as measured at scale 1, and drawn on a scaled screen (125 %, 150 %, 200 %) the bold
        // glyphs come out a few pixels wider and the last letter was clipped. CENTER gives it the whole
        // header width, which the preferred size keeps wider than the title.
        headerRow.setLayout(new BorderLayout(6, 0));
        if (gear != null) {
            headerRow.add(gear, BorderLayout.WEST);
        }
        headerRow.add(titleLabel, BorderLayout.CENTER);
        add(headerRow, BorderLayout.NORTH);
        add(explanationArea, BorderLayout.CENTER);
        southStack.setOpaque(false);
        southStack.setLayout(new javax.swing.BoxLayout(southStack, javax.swing.BoxLayout.Y_AXIS));
        southStack.add(progressStrip);
        add(southStack, BorderLayout.SOUTH);
        // The transcript may lay this bubble out NARROWER than the width the preferred size was
        // computed for; re-measuring on the real width is what keeps the bar/link rows BELOW the
        // wrapped text instead of over it.
        //
        // Only a WIDTH change re-measures: the row measures this bubble with setSize(width, Short.MAX_VALUE)
        // and then lays it out at its real height, so every layout pass resizes it twice. Revalidating on
        // those height changes started the next layout pass, which resized it again: an endless layout and
        // repaint loop on the event thread for as long as the bubble was shown.
        addComponentListener(new java.awt.event.ComponentAdapter() {
            private int measuredWidth = -1;

            @Override
            public void componentResized(java.awt.event.ComponentEvent event) {
                if (getWidth() != measuredWidth) {
                    measuredWidth = getWidth();
                    revalidate();
                }
            }
        });
        applyExplanation(explanationArea.getText());
    }

    /** Everything below the explanation: the progress bar. */
    private final JPanel southStack = new JPanel();
    /** Title + (optional) the shared stacked time/date stamp, pushed to the bubble's right edge. */
    private final JPanel headerRow = new JPanel();
    private JLabel timestampLabel;

    /** Stamp this activity with its creation time — same format and tooltip as every other bubble. */
    public void setHeaderTimestamp(long epochMillis) {
        String full = BubbleTimestamps.tooltip(epochMillis);
        if (timestampLabel == null) {
            timestampLabel = new JLabel();
            Font base = titleLabel.getFont();
            timestampLabel.setFont(base.deriveFont(Font.PLAIN, Math.max(6f, base.getSize2D() * 0.5f)));
            headerRow.add(timestampLabel, BorderLayout.EAST);
        }
        timestampLabel.setForeground(withAlpha(theme.getForeground(), 190));
        timestampLabel.setText(BubbleTimestamps.stackedHtml(epochMillis));
        timestampLabel.setToolTipText(full);
        titleLabel.setToolTipText(full);
        refreshLayout();
    }

    /** The comic progress bar under the explanation — visible only while an update names a ratio. */
    private final ProgressBarStrip progressStrip = new ProgressBarStrip();

    private final class ProgressBarStrip extends JPanel {
        private int current = -1;
        private int total = -1;

        ProgressBarStrip() {
            setOpaque(false);
            setVisible(false);
        }

        void update(int current, int total) {
            this.current = current;
            this.total = total;
            boolean show = total > 0;
            if (show != isVisible()) {
                setVisible(show);
                revalidate();
            }
            repaint();
        }

        @Override
        public Dimension getPreferredSize() {
            return new Dimension(10, 18);
        }

        @Override
        protected void paintComponent(Graphics graphics) {
            super.paintComponent(graphics);
            if (total <= 0) {
                return;
            }
            Graphics2D copy = (Graphics2D) graphics.create();
            try {
                applyQualityHints(copy);
                int barHeight = 11;
                int y = (getHeight() - barHeight) / 2;
                // Room for the "5/16" caption riding at the bar's right end.
                copy.setFont(resolveResultFont().deriveFont(11f));
                FontMetrics metrics = copy.getFontMetrics();
                String caption = current + "/" + total;
                int captionWidth = metrics.stringWidth(caption);
                int trackWidth = Math.max(24, getWidth() - captionWidth - 12);
                double ratio = Math.max(0.0d, Math.min(1.0d, current / (double) total));

                RoundRectangle2D track = new RoundRectangle2D.Double(
                        1, y, trackWidth, barHeight, barHeight, barHeight);
                copy.setColor(withAlpha(theme.getAccent(), 55));
                copy.fill(track);
                int fillWidth = (int) Math.round(trackWidth * ratio);
                if (fillWidth > 0) {
                    java.awt.Shape oldClip = copy.getClip();
                    copy.clip(track);
                    copy.setColor(withAlpha(theme.getAccent(), 210));
                    copy.fill(new RoundRectangle2D.Double(1, y, fillWidth, barHeight,
                            barHeight, barHeight));
                    copy.setClip(oldClip);
                }
                // The bold comic outline is what makes it a drawn bar, not a widget.
                copy.setStroke(new BasicStroke(1.6f));
                copy.setColor(withAlpha(theme.getForeground(), 180));
                copy.draw(track);
                copy.setColor(theme.getForeground());
                copy.drawString(caption, trackWidth + 8,
                        y + barHeight - (barHeight - metrics.getAscent() + 2) / 2);
            } finally {
                copy.dispose();
            }
        }
    }

    private JLabel createTitleLabel(String title) {
        JLabel label = new JLabel(normalize(title));
        Font font = UIManager.getFont("Label.font");
        if (font == null) {
            font = new Font(Font.SANS_SERIF, Font.PLAIN, 12);
        }
        label.setFont(font.deriveFont(Font.BOLD, Math.max(12f, font.getSize2D())));
        label.setForeground(theme.getForeground());
        label.setOpaque(false);
        return label;
    }

    private JTextArea createExplanationArea(String explanation) {
        JTextArea area = new JTextArea(normalize(explanation));
        Font font = UIManager.getFont("TextArea.font");
        if (font == null) {
            font = new Font(Font.SANS_SERIF, Font.PLAIN, 13);
        }
        area.setFont(font.deriveFont(Font.PLAIN, Math.max(13f, font.getSize2D())));
        area.setForeground(theme.getForeground());
        area.setCaretColor(theme.getForeground());
        area.setSelectionColor(withAlpha(theme.getAccent(), 90));
        area.setSelectedTextColor(theme.getForeground());
        area.setOpaque(false);
        area.setEditable(false);
        area.setFocusable(true);
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        area.setBorder(null);
        return area;
    }

    private EmptyBorder createContentBorder() {
        // Reserve the connector margin on the transcript-centre side of the cloud (a left bubble keeps its
        // free strip on the right), so the rising thought-trail lives in that strip beside the cloud.
        int left = contentPadding + (side.pointsLeft() ? connectorSpace : 0);
        int right = contentPadding + (side.pointsRight() ? connectorSpace : 0);
        return new EmptyBorder(contentPadding, left, contentPadding, right);
    }

    private Timer createAnimationTimer() {
        return new Timer(plain ? GEAR_STEP_MILLIS : TIMER_DELAY_MILLIS, new ActionListener() {
            public void actionPerformed(ActionEvent event) {
                advanceAnimation(System.currentTimeMillis());
            }
        });
    }

    private void complete(ResultKind kind, String summary, Runnable afterAnimation) {
        if (visualState != VisualState.RUNNING) {
            return;
        }
        resultKind = kind == null ? ResultKind.SUCCESS : kind;
        resultSummary = normalize(summary);
        completionListener = afterAnimation;
        visualState = VisualState.BURSTING;
        phaseStartedAt = System.currentTimeMillis();
        headerRow.setVisible(false);
        explanationArea.setVisible(false);
        southStack.setVisible(false);
        animationTimer.setDelay(TIMER_DELAY_MILLIS);
        if (!animationTimer.isRunning()) {
            animationTimer.start();
        }
        repaint();
    }

    private void advanceAnimation(long now) {
        if (visualState == VisualState.RUNNING) {
            if (plain) {
                // Only the gear moves: repaint its own small rectangle, not the card with its text.
                gear.step();
            } else {
                // Only the trail moves: repaint the connector strip (plus the dots' overhang), not the cloud.
                int stripX = side.pointsRight() ? getWidth() - connectorSpace - TRAIL_OVERHANG : 0;
                repaint(stripX, 0, connectorSpace + TRAIL_OVERHANG, getHeight());
            }
            return;
        }
        if (visualState == VisualState.BURSTING
                && now - phaseStartedAt >= BURST_DURATION_MILLIS) {
            if (summaryFloatHandler != null) {
                // Hand the finished summary to the overlay (rises over everything to the top edge) while
                // the bubble still knows its own position, then finish so this row is removed.
                summaryFloatHandler.floatSummary(this, decorateSummary(resultSummary),
                        resolveResultAccent(), resolveResultFont());
                finishAnimation();
                return;
            }
            visualState = VisualState.FLOATING_RESULT;
            phaseStartedAt = now;
            repaint();
            return;
        }
        if (visualState == VisualState.FLOATING_RESULT
                && now - phaseStartedAt >= FLOAT_DURATION_MILLIS) {
            finishAnimation();
            return;
        }
        repaint();
    }

    private void finishAnimation() {
        visualState = VisualState.FINISHED;
        animationTimer.stop();
        repaint();
        Runnable listener = completionListener;
        completionListener = null;
        if (listener != null) {
            listener.run();
        }
    }

    private void paintRunningActivity(Graphics2D graphics) {
        if (plain) {
            RoundRectangle2D card = createCardShape();
            graphics.setColor(theme.getBackground());
            graphics.fill(card);
            paintCardOutline(graphics, card, 1.0f);
            return;
        }
        graphics.setColor(theme.getBackground());
        graphics.fill(createCloudShape(1.0d));
        paintActivityOutline(graphics, 1.0f);
        paintConnectorBubbles(graphics);
    }

    private void paintBurst(Graphics2D graphics) {
        double progress = phaseProgress(BURST_DURATION_MILLIS);
        if (plain) {
            // The plain card just fades out in the colour of the result; the summary floats as usual.
            float fade = (float) Math.max(0.0d, 1.0d - easeOut(progress));
            RoundRectangle2D card = createCardShape();
            Graphics2D cardGraphics = (Graphics2D) graphics.create();
            try {
                cardGraphics.setComposite(AlphaComposite.SrcOver.derive(fade));
                cardGraphics.setColor(resolveResultAccent());
                cardGraphics.fill(card);
                paintCardOutline(cardGraphics, card, fade);
            } finally {
                cardGraphics.dispose();
            }
            return;
        }
        double scale = 1.0d + (0.18d * easeOut(progress));
        float alpha = (float) Math.max(0.0d, 1.0d - progress);

        Graphics2D bubbleGraphics = (Graphics2D) graphics.create();
        try {
            bubbleGraphics.setComposite(AlphaComposite.SrcOver.derive(alpha));
            bubbleGraphics.setColor(resolveResultAccent());
            bubbleGraphics.fill(createCloudShape(scale));
            paintActivityOutline(bubbleGraphics, alpha);
        } finally {
            bubbleGraphics.dispose();
        }
        paintBurstParticles(graphics, progress);
    }

    private void paintFloatingResult(Graphics2D graphics) {
        double progress = phaseProgress(FLOAT_DURATION_MILLIS);
        double eased = easeOut(progress);
        float alpha = progress < 0.55d
                ? 1.0f
                : (float) Math.max(0.0d, 1.0d - ((progress - 0.55d) / 0.45d));
        int rise = (int) Math.round(FLOAT_DISTANCE * eased);

        Graphics2D resultGraphics = (Graphics2D) graphics.create();
        try {
            resultGraphics.setComposite(AlphaComposite.SrcOver.derive(alpha));
            resultGraphics.setFont(resolveResultFont());
            resultGraphics.setColor(resolveResultAccent());
            paintCenteredMultilineText(resultGraphics, decorateSummary(resultSummary), rise);
        } finally {
            resultGraphics.dispose();
        }
    }

    private void paintConnectorBubbles(Graphics2D graphics) {
        long elapsed = System.currentTimeMillis() - animationStartedAt;
        double cycle = (elapsed % 1200L) / 1200.0d;
        // The trail lives entirely inside the free connector strip beside the cloud (never over it) and flows
        // back toward the thinker: for a left-side (assistant) bubble that strip is on the right, so the dots
        // start at its outer bottom corner and rise up-and-inward toward the cloud edge — up and to the left,
        // higher on the bubble side. A right-side bubble mirrors it.
        int cloudEdge = side.pointsRight() ? getWidth() - connectorSpace : connectorSpace;
        int outward = side.pointsRight() ? 1 : -1;
        int baseY = Math.max(30, getHeight() - 22);

        for (int index = 0; index < 4; index++) {
            double progress = (cycle + (index * 0.24d)) % 1.0d;
            double eased = easeOut(progress);
            double radius = 3.0d + (5.0d * eased);
            // Offset shrinks as the dot rises: large near the outer edge at the bottom, small near the cloud
            // edge at the top — a diagonal up-and-inward (up-left for a left bubble), peaking at the cloud.
            double offset = 8.0d + (40.0d * (1.0d - eased));
            double x = cloudEdge + outward * offset;
            double y = baseY - (26.0d * eased) + Math.sin(progress * Math.PI) * 2.0d;
            float alpha = (float) (0.38d + (0.62d * (1.0d - progress)));

            graphics.setComposite(AlphaComposite.SrcOver.derive(alpha));
            graphics.setColor(theme.getAccent());
            graphics.fill(new Ellipse2D.Double(x - radius, y - radius, radius * 2.0d, radius * 2.0d));
        }
        graphics.setComposite(AlphaComposite.SrcOver);
    }

    private void paintBurstParticles(Graphics2D graphics, double progress) {
        int centerX = getBodyCenterX();
        int centerY = getHeight() / 2;
        float alpha = (float) Math.max(0.0d, 1.0d - progress);
        Color accent = resolveResultAccent();

        graphics.setComposite(AlphaComposite.SrcOver.derive(alpha));
        graphics.setColor(accent);
        for (int index = 0; index < burstParticles.size(); index++) {
            BurstParticle particle = burstParticles.get(index);
            double distance = particle.speed * easeOut(progress);
            double x = centerX + Math.cos(particle.angle) * distance;
            double y = centerY + Math.sin(particle.angle) * distance;
            double size = particle.size * (1.0d - (progress * 0.45d));
            graphics.fill(new Ellipse2D.Double(x - size, y - size, size * 2.0d, size * 2.0d));
        }
        graphics.setComposite(AlphaComposite.SrcOver);
    }

    private void paintActivityOutline(Graphics2D graphics, float alpha) {
        graphics.setComposite(AlphaComposite.SrcOver.derive(Math.min(alpha, 0.72f)));
        graphics.setStroke(new BasicStroke(1.2f));
        graphics.setColor(withAlpha(theme.getAccent(), 150));
        graphics.draw(createCloudShape(1.0d));
        graphics.setComposite(AlphaComposite.SrcOver);
    }

    private Area createCloudShape(double scale) {
        boolean unscaled = Math.abs(scale - 1.0d) < 0.0001d;
        if (unscaled && cachedCloud != null && cachedCloudWidth == getWidth() && cachedCloudHeight == getHeight()) {
            return cachedCloud;
        }
        int bodyX = side.pointsLeft() ? connectorSpace : 0;
        int bodyWidth = Math.max(1, getWidth() - connectorSpace);
        int bodyHeight = Math.max(1, getHeight());
        double centerX = bodyX + (bodyWidth / 2.0d);
        double centerY = bodyHeight / 2.0d;

        Area cloud = new Area(new RoundRectangle2D.Double(
                bodyX + 3,
                8,
                Math.max(1, bodyWidth - 6),
                Math.max(1, bodyHeight - 16),
                ARC,
                ARC));
        cloud.add(new Area(new Ellipse2D.Double(bodyX + bodyWidth * 0.08d, 1, bodyWidth * 0.30d, 36)));
        cloud.add(new Area(new Ellipse2D.Double(bodyX + bodyWidth * 0.34d, -3, bodyWidth * 0.34d, 42)));
        cloud.add(new Area(new Ellipse2D.Double(bodyX + bodyWidth * 0.65d, 3, bodyWidth * 0.25d, 34)));

        if (Math.abs(scale - 1.0d) < 0.0001d) {
            cachedCloud = cloud;
            cachedCloudWidth = getWidth();
            cachedCloudHeight = getHeight();
            return cloud;
        }
        AffineTransform transform = new AffineTransform();
        transform.translate(centerX, centerY);
        transform.scale(scale, scale);
        transform.translate(-centerX, -centerY);
        cloud.transform(transform);
        return cloud;
    }

    private void paintCardOutline(Graphics2D graphics, RoundRectangle2D card, float alpha) {
        graphics.setComposite(AlphaComposite.SrcOver.derive(Math.min(alpha, 0.72f)));
        graphics.setStroke(new BasicStroke(1.0f));
        graphics.setColor(withAlpha(theme.getAccent(), 150));
        graphics.draw(card);
        graphics.setComposite(AlphaComposite.SrcOver);
    }

    /** The plain card body: a rounded rectangle beside the free strip on the transcript-centre side. */
    private RoundRectangle2D createCardShape() {
        int bodyX = side.pointsLeft() ? connectorSpace : 0;
        int bodyWidth = Math.max(1, getWidth() - connectorSpace);
        return new RoundRectangle2D.Double(bodyX + 0.5d, 0.5d, Math.max(1, bodyWidth - 1),
                Math.max(1, getHeight() - 1), PLAIN_ARC, PLAIN_ARC);
    }

    /**
     * The small gear before the title of a plain card: it turns while the activity runs and shows that a
     * tool is at work. Each step repaints only this icon's rectangle.
     */
    private final class GearIcon extends JComponent {
        private int steps;
        private ActivitySymbol symbol;
        private java.awt.Shape shape;
        private int shapeSize = -1;

        GearIcon() {
            setOpaque(false);
            setName("activity.gear");
        }

        void step() {
            steps++;
            if (isShowing()) {
                repaint();
            }
        }

        private int gearSize() {
            Font font = titleLabel.getFont();
            int height = font == null ? 14 : titleLabel.getFontMetrics(font).getAscent();
            return Math.max(10, height);
        }

        @Override
        public Dimension getPreferredSize() {
            int size = gearSize();
            return new Dimension(size + 2, size);
        }

        @Override
        protected void paintComponent(Graphics graphics) {
            int size = gearSize();
            if (symbol == null && (shape == null || shapeSize != size)) {
                shape = createGear(size);
                shapeSize = size;
            }
            Graphics2D copy = (Graphics2D) graphics.create();
            try {
                applyQualityHints(copy);
                copy.translate(size / 2.0d, getHeight() / 2.0d);
                if (symbol != null) {
                    double phase = Math.PI * 2.0d * (steps % SYMBOL_SWING_STEPS) / SYMBOL_SWING_STEPS;
                    copy.rotate(Math.toRadians(SYMBOL_SWING_DEGREES * Math.sin(phase)));
                    symbol.paint(copy, (int) Math.floor(size * SYMBOL_FIT_SHARE), theme.getForeground());
                    return;
                }
                copy.rotate(Math.toRadians((steps * GEAR_STEP_DEGREES) % 360.0d));
                copy.setColor(theme.getForeground());
                copy.fill(shape);
            } finally {
                copy.dispose();
            }
        }

        /** A gear with eight teeth and a hole, centred on the origin; built once per size. */
        private java.awt.Shape createGear(int size) {
            double outer = size / 2.0d;
            double inner = outer * 0.72d;
            int teeth = 8;
            java.awt.geom.Path2D.Double path = new java.awt.geom.Path2D.Double();
            for (int index = 0; index < teeth * 4; index++) {
                double angle = Math.PI * 2.0d * index / (teeth * 4);
                double radius = (index % 4 == 1 || index % 4 == 2) ? outer : inner;
                double x = Math.cos(angle) * radius;
                double y = Math.sin(angle) * radius;
                if (index == 0) {
                    path.moveTo(x, y);
                } else {
                    path.lineTo(x, y);
                }
            }
            path.closePath();
            Area gearArea = new Area(path);
            double hole = outer * 0.32d;
            gearArea.subtract(new Area(new Ellipse2D.Double(-hole, -hole, hole * 2.0d, hole * 2.0d)));
            return gearArea;
        }
    }

    private void paintCenteredMultilineText(Graphics2D graphics, String text, int rise) {
        FontMetrics metrics = graphics.getFontMetrics();
        int bodyX = side.pointsLeft() ? connectorSpace : 0;
        int bodyWidth = getWidth() - connectorSpace;
        int maximumLineWidth = Math.max(80, bodyWidth - 24);
        List<String> lines = wrapText(text, metrics, maximumLineWidth);
        int lineHeight = metrics.getHeight();
        int blockHeight = lines.size() * lineHeight;
        int baseY = (getHeight() + blockHeight) / 2 - rise;

        for (int index = 0; index < lines.size(); index++) {
            String line = lines.get(index);
            int textWidth = metrics.stringWidth(line);
            int x = bodyX + (bodyWidth - textWidth) / 2;
            int y = baseY + (index * lineHeight);
            graphics.drawString(line, x, y);
        }
    }

    private List<String> wrapText(String text, FontMetrics metrics, int maximumWidth) {
        List<String> lines = new ArrayList<String>();
        String[] words = normalize(text).split("\\s+");
        StringBuilder current = new StringBuilder();
        for (int index = 0; index < words.length; index++) {
            String candidate = current.length() == 0
                    ? words[index]
                    : current.toString() + " " + words[index];
            if (current.length() > 0 && metrics.stringWidth(candidate) > maximumWidth) {
                lines.add(current.toString());
                current.setLength(0);
                current.append(words[index]);
            } else {
                current.setLength(0);
                current.append(candidate);
            }
        }
        if (current.length() > 0) {
            lines.add(current.toString());
        }
        if (lines.isEmpty()) {
            lines.add("");
        }
        return lines;
    }

    /**
     * How much wider the title may come out on a scaled screen than measured at scale 1. Hinting rounds
     * every glyph advance to whole pixels at the scale it draws at; the unhinted (fractional) advance is
     * what scaled drawing approaches, so the difference to the scale-1 width is the room the title needs.
     */
    private int scaledTitleReserve() {
        Font font = titleLabel.getFont();
        String text = titleLabel.getText();
        if (font == null || text == null || text.isEmpty()) {
            return 0;
        }
        FontRenderContext unhinted = new FontRenderContext(null, true, true);
        int scaled = (int) Math.ceil(font.getStringBounds(text, unhinted).getWidth());
        return Math.max(0, scaled - titleLabel.getFontMetrics(font).stringWidth(text));
    }

    private int calculateNaturalTextWidth() {
        FontMetrics explanationMetrics = explanationArea.getFontMetrics(explanationArea.getFont());
        FontMetrics titleMetrics = titleLabel.getFontMetrics(titleLabel.getFont());
        int maximum = titleMetrics.stringWidth(titleLabel.getText()) + scaledTitleReserve() + 12;
        String[] lines = explanationArea.getText().split("\\n", -1);
        for (int index = 0; index < lines.length; index++) {
            maximum = Math.max(maximum, explanationMetrics.stringWidth(lines[index]) + 12);
        }
        return maximum;
    }

    private List<BurstParticle> createBurstParticles() {
        Random random = new Random(0xA55A17L);
        List<BurstParticle> particles = new ArrayList<BurstParticle>();
        for (int index = 0; index < 18; index++) {
            double angle = (Math.PI * 2.0d * index / 18.0d) + ((random.nextDouble() - 0.5d) * 0.22d);
            double speed = 24.0d + (random.nextDouble() * 42.0d);
            double size = 2.5d + (random.nextDouble() * 4.5d);
            particles.add(new BurstParticle(angle, speed, size));
        }
        return particles;
    }

    private Font resolveResultFont() {
        Font font = UIManager.getFont("Label.font");
        if (font == null) {
            font = new Font(Font.SANS_SERIF, Font.PLAIN, 13);
        }
        return font.deriveFont(Font.BOLD, Math.max(13f, font.getSize2D() + 1f));
    }

    private Color resolveResultAccent() {
        return resultKind == ResultKind.FAILURE ? theme.getFailureAccent() : theme.getAccent();
    }

    /** Ohne Unicode-Symbole: Fehler und Abbruch tragen ein Wort, Erfolg zeigt die Akzentfarbe. */
    private String decorateSummary(String summary) {
        if (resultKind == ResultKind.FAILURE) {
            return "Fehler: " + summary;
        }
        if (resultKind == ResultKind.CANCELLED) {
            return "Abgebrochen: " + summary;
        }
        return summary;
    }

    private int getBodyCenterX() {
        int bodyX = side.pointsLeft() ? connectorSpace : 0;
        int bodyWidth = getWidth() - connectorSpace;
        return bodyX + (bodyWidth / 2);
    }

    private double phaseProgress(long durationMillis) {
        long elapsed = Math.max(0L, System.currentTimeMillis() - phaseStartedAt);
        return Math.min(1.0d, elapsed / (double) durationMillis);
    }

    private static double easeOut(double progress) {
        double inverse = 1.0d - progress;
        return 1.0d - (inverse * inverse * inverse);
    }

    private void refreshLayout() {
        revalidate();
        repaint();
    }

    private static void applyQualityHints(Graphics2D graphics) {
        graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,
                RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        graphics.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
    }

    private static Color withAlpha(Color color, int alpha) {
        return ThemeColor.withAlpha(color, alpha); // derived live: follows a theme switch of the base color
    }

    private static String normalize(String value) {
        return value == null ? "" : value;
    }

    private static final class BurstParticle {
        private final double angle;
        private final double speed;
        private final double size;

        private BurstParticle(double angle, double speed, double size) {
            this.angle = angle;
            this.speed = speed;
            this.size = size;
        }
    }
}
