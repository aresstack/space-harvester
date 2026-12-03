package com.aresstack.spaceharvester.app.ui.controls;

import java.awt.Component;
import java.awt.Dimension;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.dnd.DragSource;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import javax.swing.AbstractButton;
import javax.swing.Icon;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;

/**
 * Die „Perlenkette“ (Angelo 28.11.2026): die Werkzeuge einer Seitenleiste als Knopfleiste und einzelne Kugeln
 * („Perlen“, im Code {@code pearl}), aufgereiht auf dem Trenner der Leiste; nach dem Vorbild der
 * Werkzeugfenster in IntelliJ): Jedes Symbol der Knopfleiste lässt sich mit der Maus herausziehen und steht dann als
 * eigene Kugel darunter; zurück auf die Leiste geschoben, gehört es wieder zu ihr. Kugeln lassen sich untereinander
 * umsortieren. Die Symbole einer Knopfleiste schalten nur um: Von ihnen ist höchstens eines offen. Jede Kugel öffnet
 * dagegen ihren eigenen Bereich, unabhängig von der Leiste und den anderen Kugeln; die offenen Bereiche teilen sich
 * die Höhe der Seitenleiste ({@link AreaStack}). Kugeln sind wie die Leiste leicht durchscheinend und nur unter der
 * Maus voll deckend.
 *
 * <p>Diese Klasse kennt nur Namen, Symbole und Plätze. Was ein Werkzeug zeigt, entscheidet der Aufrufer und hört
 * dafür auf {@link #onChange}.
 */
public final class PearlString {

    /** Abstand zwischen Knopfleiste und Kugeln und zwischen zwei Kugeln. */
    public static final int GAP = 4;

    private final SegmentedToggle rail;
    private final Column column = new Column();
    private final Map<String, Tool> tools = new LinkedHashMap<>();
    /** Kennung der Knopfleiste in der Reihenfolge der Gruppen ({@link #units}) und in {@link #placement}. */
    public static final String RAIL = "R";
    /** Vor der Nummer einer Kugel in {@link #placement}: Das Werkzeug gehört der Kette des anderen Rands. */
    public static final String GUEST = "*";

    /** Die Gruppen von oben nach unten: die Knopfleiste ({@link #RAIL}) und jede Kugel mit ihrem Namen. */
    private final List<String> units = new ArrayList<>(List.of(RAIL));
    private final Map<String, SegmentedToggle> views = new HashMap<>();
    /**
     * Gruppen, die mit der Gruppe vor ihnen ({@link #units}) zu einer Leiste gefügt sind (Angelo 28.11.2026: eine
     * Kugel auf einer anderen abgelegt): Sie stehen ohne Abstand untereinander, und von ihnen ist höchstens ein
     * Bereich offen.
     */
    private final Set<String> joined = new java.util.HashSet<>();
    /** Vor dem Eintrag einer Gruppe in {@link #placement}: Sie ist mit der davor gefügt. */
    public static final String JOINED = "+";
    private Runnable railYield = () -> { };
    private final Set<String> open = new LinkedHashSet<>();
    private final Set<String> kept = new java.util.HashSet<>();
    private final List<Runnable> listeners = new ArrayList<>();
    private BiConsumer<String, Boolean> attached = (name, wasOpen) -> { };
    private EdgeOverlay overlay;
    private BooleanSupplier sideways = () -> false;
    private BooleanSupplier railBusy = () -> false;
    /** Eigene Werkzeuge, die gerade als Kugel auf einer anderen Kette sitzen, und auf welcher. */
    private final Map<String, PearlString> away = new HashMap<>();
    /** Fremde Kugeln auf dieser Kette und die Kette, der ihr Werkzeug gehört. */
    private final Map<String, PearlString> guests = new HashMap<>();
    /** Welche Kette an einem Punkt der Tragfläche zuständig ist (links oder rechts); ohne Angabe diese. */
    private java.util.function.Function<Point, PearlString> sideAt = point -> this;
    private boolean railShown = true;
    /**
     * Je Gruppe die Höhe, auf der sie zuletzt saß oder losgelassen wurde, als Anteil der Länge: Dort bleibt sie.
     * Nur ihr offener Bereich schiebt sie mit (sie steht immer neben ihm), und die Reihenfolge der Kette gilt.
     */
    private final Map<String, Integer> seats = new LinkedHashMap<>();
    /** Ein Anteil der Länge in {@link #seats}: so fein, dass die Höhe auf das Pixel genau wiederkommt. */
    private static final int SEAT_SCALE = 1_000_000;
    private Runnable seatsChanged = () -> { };

    /** Meldet, wenn eine Gruppe auf einer neuen Höhe sitzt (zum Merken, {@link #seats()}). */
    public void onSeats(Runnable listener) {
        this.seatsChanged = listener;
    }

    /**
     * Die gemerkten Höhen zum Ablegen: je Gruppe ihre Kennung wie in {@link #placement} und ihr Anteil der Länge,
     * etwa {@code "R=250000,*0=750000"}.
     */
    public String seats() {
        StringBuilder text = new StringBuilder();
        for (Map.Entry<String, Integer> seat : seats.entrySet()) {
            String code = code(seat.getKey());
            if (code != null) {
                text.append(text.length() > 0 ? "," : "").append(code).append('=').append(seat.getValue());
            }
        }
        return text.toString();
    }

    /**
     * Setzt die Höhen aus {@link #seats()}: So sitzen Leiste und Kugeln schon beim Start zugeklappt dort, wo sie
     * aufgeklappt saßen. {@code other} ist die Kette des anderen Rands (für ihre Gäste hier). Unlesbares entfällt.
     */
    public void seats(String text, PearlString other) {
        seats.clear();
        if (text != null) {
            for (String part : text.split(",")) {
                String[] fields = part.trim().split("=");
                String unit = fields.length == 2 ? unit(fields[0], other) : null;
                try {
                    if (unit != null) {
                        seats.put(unit, Math.max(0, Math.min(SEAT_SCALE, Integer.parseInt(fields[1]))));
                    }
                } catch (NumberFormatException unreadable) {
                    // Ohne lesbare Höhe gilt die Verteilung nach der Reihenfolge.
                }
            }
        }
        column.revalidate();
    }

    /** Die Kennung einer Gruppe zum Merken: die Leiste, sonst die Nummer des Werkzeugs in seiner Kette. */
    private String code(String unit) {
        if (RAIL.equals(unit)) {
            return RAIL;
        }
        int number = guests.getOrDefault(unit, this).numbered().indexOf(unit);
        return number < 0 ? null : (guests.containsKey(unit) ? GUEST : "") + number;
    }

    private String unit(String code, PearlString other) {
        if (RAIL.equals(code)) {
            return RAIL;
        }
        boolean guest = code.startsWith(GUEST);
        PearlString origin = guest ? other : this;
        try {
            int number = Integer.parseInt(guest ? code.substring(GUEST.length()) : code);
            return origin == null || number < 0 || number >= origin.numbered().size() ? null
                    : origin.numbered().get(number);
        } catch (NumberFormatException unreadable) {
            return null;
        }
    }
    private boolean carrying;
    private java.util.function.Function<String, int[]> span = name -> null;
    private Runnable laidOut = () -> { };

    /** Ein Werkzeug: sein Name, sein Symbol und sein Tooltip, gleich wo es gerade steht. */
    private static final class Tool {
        private Icon icon;
        private String tip;
        private int count;
        private java.awt.Color tone;
        private String countTip;

        private Tool(Icon icon, String tip) {
            this.icon = icon;
            this.tip = tip;
        }
    }

    /** Die Werkzeuge stehen zunächst alle in {@code rail}. */
    public PearlString(SegmentedToggle rail) {
        this.rail = rail;
        // Mit der Leiste gefügte Kugeln: Wählt die Leiste etwas, gehen ihre Bereiche zu.
        rail.onSelect(chosen -> {
            if (closeMates(RAIL)) {
                changed();
            }
        });
        column.rebuild();
    }

    /** Meldet ein Werkzeug an; es steht am Ende der Knopfleiste. */
    public PearlString tool(String name, Icon icon, String tip) {
        tools.put(name, new Tool(icon, tip));
        rail.segment(name, icon);
        dress(rail, name);
        return this;
    }

    /**
     * Meldet ein Symbol als Werkzeug an, das schon in der Knopfleiste steht (etwa die Hälften eines Umschalters, den
     * sein Besitzer selbst gebaut hat): Es lässt sich danach wie jedes andere herausziehen.
     */
    public PearlString adopt(String name, Icon icon, String tip) {
        if (!rail.names().contains(name)) {
            return tool(name, icon, tip);
        }
        tools.put(name, new Tool(icon, tip));
        dress(rail, name);
        return this;
    }

    /**
     * Dieses Werkzeug bleibt in der Knopfleiste, weil sein Bereich der der Leiste selbst ist: Es zu ziehen verschiebt
     * die ganze Leiste, wie beim letzten Symbol.
     */
    public PearlString keep(String name) {
        kept.add(name);
        return this;
    }

    /**
     * Welche eigenen Werkzeuge die Knopfleiste gerade anbietet (etwa nur die der gezeigten Perspektive): Die anderen
     * stehen nicht in ihr und lassen sich nicht als Kugel wiederherstellen. Vorher holt der Aufrufer alle Kugeln
     * zurück ({@link #home}); ein Werkzeug, das noch Kugel ist, bleibt, wo es steht.
     */
    public void offer(java.util.function.Predicate<String> offered) {
        String chosen = rail.selected();
        int index = 0;
        for (String name : tools.keySet()) {
            boolean want = offered.test(name);
            if (want) {
                unoffered.remove(name);
            } else {
                unoffered.add(name);
            }
            if (pearl(name)) {
                continue;
            }
            boolean in = rail.names().contains(name);
            if (in && !want) {
                rail.remove(name);
            } else if (!in && want) {
                rail.segment(name, tools.get(name).icon, index);
                dress(rail, name);
            }
            if (want) {
                index++;
            }
        }
        if (chosen != null && rail.names().contains(chosen) && rail.selected() == null) {
            rail.show(chosen);
        }
        column.rebuild();
    }

    private final Set<String> unoffered = new java.util.HashSet<>();

    /**
     * Die Werkzeuge, nach denen {@link #placement} und {@link #seats} zählen: die gerade angebotenen in der
     * Reihenfolge ihrer Anmeldung. So bleibt die Nummer eines Werkzeugs dieselbe, gleich wie viele Werkzeuge anderer
     * Leisten vor ihm angemeldet wurden.
     */
    private List<String> numbered() {
        List<String> names = new ArrayList<>(tools.keySet());
        names.removeAll(unoffered);
        return names;
    }

    /** Ob dieses Symbol der Leiste sie nicht verlassen kann: das letzte oder ein festes ({@link #keep}). */
    private boolean stays(String name) {
        return rail.names().size() == 1 || kept.contains(name);
    }

    /** Symbol und Tooltip eines Werkzeugs, gleich ob es dieser Kette gehört oder hier zu Gast ist. */
    private Tool spec(String name) {
        return guests.getOrDefault(name, this).tools.get(name);
    }

    /** Die Kette, auf der dieses eigene Werkzeug gerade steht: diese oder die, auf die es verschoben wurde. */
    public PearlString host(String name) {
        return away.getOrDefault(name, this);
    }

    /**
     * Die Ketten der beiden Fensterränder: {@code sideAt} sagt für einen Punkt der Tragfläche ({@link #carrier}),
     * welche dort zuständig ist. Eine Kugel, die auf der anderen Seite losgelassen wird, schnappt in deren Kette.
     */
    public void sides(java.util.function.Function<Point, PearlString> sideAt) {
        this.sideAt = sideAt;
    }

    /** Ob die Knopfleiste dieser Kette zu sehen ist (etwa nur in der Perspektive, zu der sie gehört). */
    public void rail(boolean shown) {
        if (railShown != shown) {
            railShown = shown;
            column.rebuild();
        }
    }

    private void dress(SegmentedToggle holder, String name) {
        AbstractButton button = holder.button(name);
        Tool tool = spec(name);
        button.setToolTipText(tool.tip);
        if (tool.count > 0) {
            holder.count(name, tool.count, tool.tone, tool.countTip, tool.tip);
        }
        Carry carry = new Carry(name);
        button.addMouseListener(carry);
        button.addMouseMotionListener(carry);
    }

    /** Die Knopfleiste mit den Kugeln darunter, als ein Teil für den Platz am Trenner oder am Fensterrand. */
    public JComponent column() {
        return column;
    }

    /** Die Fläche, über der ein Symbol beim Ziehen getragen wird. */
    public void carrier(EdgeOverlay overlay) {
        this.overlay = overlay;
    }

    /**
     * Wem eine Bewegung zur Seite gehört: Solange {@code sideways} gilt (die Leiste sitzt auf einem Trenner und zieht
     * ihn), löst nur eine Bewegung nach oben oder unten ein Symbol aus der Leiste. Solange {@code railBusy} gilt (der
     * Trenner wird gerade gezogen), wird nichts herausgelöst.
     */
    public void sideways(BooleanSupplier sideways, BooleanSupplier railBusy) {
        this.sideways = sideways;
        this.railBusy = railBusy;
    }

    /**
     * Wo der Bereich eines Werkzeugs entlang der Kette liegt: oberer und unterer Rand in der Spalte, oder
     * {@code null}, solange er nicht zu sehen ist. Eine Gruppe mit offenem Bereich steht immer neben ihm.
     */
    public void spans(java.util.function.Function<String, int[]> span) {
        this.span = span;
    }

    /** Meldet, wenn Leiste und Kugeln ihren Platz in der Spalte bekommen haben. */
    public void onLayout(Runnable laidOut) {
        this.laidOut = laidOut;
    }

    /** Ob gerade ein Symbol getragen wird. */
    public boolean carrying() {
        return carrying;
    }

    /** Jede Änderung: ein Werkzeug wurde Kugel oder kam zurück, wurde umsortiert, eine Kugel ging auf oder zu. */
    public void onChange(Runnable listener) {
        listeners.add(listener);
    }

    /** Eine Kugel kam zurück in die Leiste; {@code wasOpen} sagt, ob ihr Bereich dabei offen war. */
    public void onAttach(BiConsumer<String, Boolean> listener) {
        BiConsumer<String, Boolean> before = attached;
        this.attached = before.andThen(listener);
    }

    private void changed() {
        tell();
        // Auch wer ein Werkzeug hierher verliehen hat, erfährt davon: Sein Bereich geht hier auf und zu.
        for (PearlString origin : new LinkedHashSet<>(guests.values())) {
            origin.tell();
        }
    }

    private void tell() {
        column.rebuild();
        for (Runnable listener : List.copyOf(listeners)) {
            listener.run();
        }
    }

    /** Ob das Werkzeug als einzelne Kugel steht. */
    public boolean pearl(String name) {
        return views.containsKey(name) || away.containsKey(name);
    }

    /**
     * Die Gruppen von oben nach unten: {@link #RAIL} für die Knopfleiste, sonst der Name der Kugel. In dieser
     * Reihenfolge stehen auch ihre Bereiche untereinander (Angelo 28.11.2026: die oberste Kugel hat den oberen
     * Bereich); eine Kugel umzusortieren tauscht also die Plätze der Bereiche.
     */
    public List<String> units() {
        return List.copyOf(units);
    }

    /** Die Kugeln von oben nach unten. */
    public List<String> pearls() {
        List<String> result = new ArrayList<>(units);
        result.remove(RAIL);
        return result;
    }

    /** Die Kugeln, deren Bereich offen ist, von oben nach unten. */
    public List<String> openPearls() {
        List<String> result = pearls();
        result.retainAll(open);
        return result;
    }

    /** Ob der Bereich dieser Kugel offen ist, gleich auf welcher Kette sie sitzt. */
    public boolean open(String name) {
        return host(name).open.contains(name);
    }

    /** Öffnet oder schließt den Bereich einer Kugel; für ein Werkzeug in der Leiste geschieht nichts. */
    public void open(String name, boolean shown) {
        if (host(name) != this) {
            host(name).open(name, shown);
            return;
        }
        if (!views.containsKey(name) || open.contains(name) == shown) {
            return;
        }
        if (shown) {
            open.add(name);
            views.get(name).show(name);
            // In einer gefügten Leiste ist höchstens ein Bereich offen.
            closeMates(name);
        } else {
            open.remove(name);
            views.get(name).clear();
        }
        changed();
    }

    /**
     * Die Knopfleiste soll keine Wahl mehr zeigen, weil eine mit ihr gefügte Kugel ihren Bereich öffnet: Der
     * Aufrufer klappt den Bereich der Leiste zu.
     */
    public void onRailYield(Runnable yield) {
        this.railYield = yield;
    }

    /** Die Gruppen der Leiste, zu der diese Gruppe gefügt ist, von oben nach unten; allein nur sie selbst. */
    public List<String> run(String unit) {
        int at = units.indexOf(unit);
        if (at < 0) {
            return List.of();
        }
        int from = at;
        while (from > 0 && joined.contains(units.get(from))) {
            from--;
        }
        int to = at + 1;
        while (to < units.size() && joined.contains(units.get(to))) {
            to++;
        }
        return List.copyOf(units.subList(from, to));
    }

    /** Schließt, was in der Leiste von {@code unit} sonst noch offen ist; sagt, ob eine Kugel zuging. */
    private boolean closeMates(String unit) {
        boolean closed = false;
        for (String mate : run(unit)) {
            if (mate.equals(unit)) {
                continue;
            }
            if (RAIL.equals(mate)) {
                if (rail.selected() != null) {
                    railYield.run();
                }
            } else if (open.remove(mate)) {
                views.get(mate).clear();
                closed = true;
            }
        }
        return closed;
    }

    /** Nimmt eine Gruppe aus der Reihenfolge; war sie der Anfang einer gefügten Leiste, ist es nun die nächste. */
    private void take(String unit) {
        int at = units.indexOf(unit);
        if (at < 0) {
            return;
        }
        if (!joined.remove(unit) && at + 1 < units.size() && joined.remove(units.get(at + 1))
                && seats.containsKey(unit)) {
            // Die Leiste bleibt, wo sie saß.
            seats.put(units.get(at + 1), seats.get(unit));
        }
        units.remove(at);
    }

    /** Stellt eine Gruppe an einen Platz; mitten in einer gefügten Leiste gehört sie zu ihr. */
    private void put(String unit, int index) {
        int at = Math.max(0, Math.min(units.size(), index));
        if (at < units.size() && joined.contains(units.get(at))) {
            joined.add(unit);
        }
        units.add(at, unit);
    }

    /**
     * Fügt die Gruppe {@code unit} (eine Kugel oder die Knopfleiste) mit der Gruppe {@code target} zu einer Leiste,
     * direkt unter ihr ({@code below}) oder über ihr. Sind danach mehrere Bereiche offen, bleibt der oberste.
     */
    public void join(String unit, String target, boolean below) {
        if (unit.equals(target) || !units.contains(unit) || !units.contains(target)) {
            return;
        }
        take(unit);
        int at = units.indexOf(target);
        if (below) {
            units.add(at + 1, unit);
            joined.add(unit);
        } else {
            units.add(at, unit);
            if (joined.contains(target)) {
                joined.add(unit);
            } else {
                joined.add(target);
                if (seats.containsKey(target)) {
                    seats.put(unit, seats.get(target));
                }
            }
        }
        keepTopOpen(unit);
        changed();
    }

    /** In der Leiste von {@code unit} bleibt der oberste offene Bereich, die anderen gehen zu. */
    private void keepTopOpen(String unit) {
        for (String mate : run(unit)) {
            if (RAIL.equals(mate) ? rail.selected() != null : open.contains(mate)) {
                closeMates(mate);
                return;
            }
        }
    }

    /**
     * Der Platz für eine frei abgelegte Gruppe {@code self} (oder ein neues Symbol, {@code null}), gezählt ohne sie:
     * nie mitten in einer gefügten Leiste, sondern hinter ihr, damit die Gruppe für sich bleibt.
     */
    private int apart(String self, int index) {
        List<String> rest = new ArrayList<>(units);
        Set<String> glued = new java.util.HashSet<>(joined);
        int at = self == null ? -1 : rest.indexOf(self);
        if (at >= 0) {
            // Wie take: War sie der Anfang einer Leiste, ist es nun die nächste.
            if (!glued.remove(self) && at + 1 < rest.size()) {
                glued.remove(rest.get(at + 1));
            }
            rest.remove(at);
        }
        int place = Math.max(0, Math.min(rest.size(), index));
        while (place < rest.size() && glued.contains(rest.get(place))) {
            place++;
        }
        return place;
    }

    /** Schließt die Bereiche aller Kugeln. */
    public void closePearls() {
        if (open.isEmpty()) {
            return;
        }
        for (String name : List.copyOf(open)) {
            views.get(name).clear();
        }
        open.clear();
        changed();
    }

    /**
     * Löst ein Werkzeug aus der Knopfleiste und stellt es als Kugel an Platz {@code index} der Gruppen
     * ({@link #units}; die Leiste zählt mit). War es das gewählte der Leiste, bleibt sein Bereich offen, nun als der
     * der Kugel; die Leiste zeigt dann keine Wahl mehr. Das letzte Symbol der Leiste bleibt in ihr: Allein ist sie
     * selbst schon eine Kugel und wechselt nur ihren Platz ({@link #order}).
     */
    public void detach(String name, int index) {
        if (!tools.containsKey(name) || pearl(name)) {
            return;
        }
        if (stays(name)) {
            order(RAIL, index);
            return;
        }

        boolean wasOpen = name.equals(rail.selected());
        rail.remove(name);
        place(name, index, wasOpen);
        changed();
    }

    private void place(String name, int index, boolean shown) {
        SegmentedToggle view = new SegmentedToggle();
        view.segment(name, spec(name).icon);
        view.vertical(true);
        if (!shown) {
            view.clear();
        }
        view.onSelect(chosen -> open(chosen, true));
        view.onAgain(chosen -> open(chosen, false));
        dress(view, name);
        views.put(name, view);
        put(name, index);
        if (shown) {
            open.add(name);
            closeMates(name);
        }
    }

    /**
     * Schiebt ein Werkzeug an Platz {@code index} der Knopfleiste: eine Kugel kommt zurück, ein Symbol der Leiste
     * wechselt nur seinen Platz.
     */
    public void attach(String name, int index) {
        if (!tools.containsKey(name) || away.containsKey(name)) {
            return;
        }
        if (!pearl(name)) {
            boolean chosen = name.equals(rail.selected());
            rail.remove(name);
            rail.segment(name, tools.get(name).icon, index);
            dress(rail, name);
            if (chosen) {
                rail.show(name);
            }
            changed();
            return;
        }
        boolean wasOpen = open.remove(name);
        take(name);
        views.remove(name);
        rail.segment(name, tools.get(name).icon, index);
        dress(rail, name);
        changed();
        attached.accept(name, wasOpen);
    }

    /**
     * Stellt eine Kugel oder die Knopfleiste ({@link #RAIL}) an Platz {@code index} der Gruppen ({@link #units}), gezählt
     * ohne sie selbst.
     */
    public void order(String unit, int index) {
        if (!units.contains(unit)) {
            return;
        }
        int before = units.indexOf(unit);
        Set<String> joinedBefore = new java.util.HashSet<>(joined);
        take(unit);
        put(unit, index);
        if (units.indexOf(unit) != before || !joined.equals(joinedBefore)) {
            if (!RAIL.equals(unit) && open.contains(unit)) {
                closeMates(unit);
            }
            changed();
        }
    }

    /** Der Knopf des Werkzeugs, in der Leiste oder als Kugel, gleich auf welcher Kette. */
    public AbstractButton button(String name) {
        return holder(name).button(name);
    }

    private SegmentedToggle holder(String name) {
        PearlString host = host(name);
        return host.views.getOrDefault(name, rail);
    }

    /**
     * Verschiebt ein Werkzeug von dieser Kette als Kugel an Platz {@code index} der Gruppen von {@code target}
     * (Angelo 28.11.2026: eine Kugel wandert vom linken an den rechten Rand und umgekehrt). Ein offener Bereich
     * bleibt offen und zieht mit um. Das letzte Symbol einer Knopfleiste bleibt in ihr.
     */
    public void move(String name, PearlString target, int index) {
        if (target == this) {
            if (views.containsKey(name)) {
                order(name, index);
            } else {
                detach(name, index);
            }
            return;
        }
        PearlString origin = guests.getOrDefault(name, this);
        boolean wasOpen;
        if (views.containsKey(name)) {
            wasOpen = open.remove(name);
            take(name);
            views.remove(name);
            guests.remove(name);
        } else if (tools.containsKey(name) && rail.names().contains(name) && !stays(name)) {
            wasOpen = name.equals(rail.selected());
            rail.remove(name);
        } else {
            return;
        }
        if (target == origin) {
            origin.away.remove(name);
        } else {
            origin.away.put(name, target);
            target.guests.put(name, origin);
        }
        target.place(name, index, wasOpen);
        changed();
        target.changed();
    }

    /** Holt ein eigenes Werkzeug zurück in die Knopfleiste, von welcher Kette auch immer, an seinen alten Platz. */
    public void home(String name) {
        if (!tools.containsKey(name) || !pearl(name)) {
            return;
        }
        if (away.containsKey(name)) {
            away.get(name).move(name, this, units.size());
        }
        int index = 0;
        for (String tool : tools.keySet()) {
            if (tool.equals(name)) {
                break;
            }
            if (rail.names().contains(tool)) {
                index++;
            }
        }
        attach(name, index);
    }

    /**
     * Eine Zahl am Symbol eines eigenen Werkzeugs ({@link SegmentedToggle#count}); sie wandert mit, wenn es Kugel
     * wird oder in die Leiste zurückkommt.
     */
    public void count(String name, int count, java.awt.Color tone, String tip, String idleTip) {
        Tool tool = tools.get(name);
        if (tool == null) {
            return;
        }
        tool.count = Math.max(0, count);
        tool.tone = tone;
        tool.countTip = tip;
        tool.tip = idleTip;
        holder(name).count(name, count, tone, tip, idleTip);
    }

    /** Die eigenen Werkzeuge in der Reihenfolge ihrer Anmeldung. */
    public List<String> tools() {
        return List.copyOf(tools.keySet());
    }

    /** Tauscht das Symbol eines Werkzeugs, gleich wo es steht. */
    public void icon(String name, Icon icon) {
        Tool tool = tools.get(name);
        if (tool != null) {
            tool.icon = icon;
            holder(name).icon(name, icon);
        }
    }

    /** Setzt den Tooltip eines Werkzeugs, gleich wo es steht. */
    public void tip(String name, String tip) {
        Tool tool = tools.get(name);
        if (tool != null) {
            tool.tip = tip;
            button(name).setToolTipText(tip);
        }
    }

    /**
     * Die Plätze zum Merken: die Gruppen von oben nach unten, {@link #RAIL} für die Knopfleiste und je Kugel die
     * Nummer des Werkzeugs (in der Reihenfolge der Anmeldung) und ob ihr Bereich offen ist, etwa {@code "2:1,R,0:0"};
     * leer ohne Kugeln.
     */
    public String placement() {
        if (views.isEmpty()) {
            return "";
        }
        StringBuilder text = new StringBuilder();
        for (String unit : units) {
            if (text.length() > 0) {
                text.append(',');
            }
            text.append(joined.contains(unit) ? JOINED : "");
            if (RAIL.equals(unit)) {
                text.append(RAIL);
            } else {
                // Gezählt wird in der Kette, der das Werkzeug gehört; ein Gast vom anderen Rand trägt das Zeichen
                // davor, damit er nicht mit einem eigenen Werkzeug derselben Nummer verwechselt wird.
                text.append(guests.containsKey(unit) ? GUEST : "")
                        .append(guests.getOrDefault(unit, this).numbered().indexOf(unit)).append(':')
                        .append(open.contains(unit) ? 1 : 0);
            }
        }
        return text.toString();
    }

    /** Stellt gemerkte Plätze ({@link #placement}) wieder her; Unlesbares wird übergangen. Meldet eine Änderung. */
    public void restore(String placement) {
        restore(placement, null);
    }

    /**
     * Wie {@link #restore(String)}; Einträge mit {@link #GUEST} davor meinen Werkzeuge von {@code other}, der Kette
     * des anderen Rands: Was dort noch in der Leiste steht, kommt als Kugel auf diese Kette.
     */
    public void restore(String placement, PearlString other) {
        if (placement == null || placement.isBlank()) {
            return;
        }
        boolean railSeen = false;
        for (String part : placement.split(",")) {
            String[] fields = part.trim().split(":");
            boolean glued = fields[0].startsWith(JOINED);
            if (glued) {
                fields[0] = fields[0].substring(JOINED.length());
            }
            if (RAIL.equals(fields[0])) {
                // Die Leiste steht hinter allem, was bis hierher Kugel wurde.
                take(RAIL);
                units.add(RAIL);
                if (glued && units.size() > 1) {
                    joined.add(RAIL);
                }
                railSeen = true;
                continue;
            }
            boolean guest = fields[0].startsWith(GUEST);
            PearlString origin = guest ? other : this;
            if (origin == null) {
                continue;
            }
            List<String> names = origin.numbered();
            try {
                int number = Integer.parseInt(guest ? fields[0].substring(GUEST.length()) : fields[0]);
                // Das letzte Symbol bleibt in der Leiste.
                if (number < 0 || number >= names.size() || origin.pearl(names.get(number))
                        || origin.stays(names.get(number)) || origin.unoffered.contains(names.get(number))) {
                    continue;
                }
                origin.move(names.get(number), this, units.size());
                if (glued && units.size() > 1 && units.get(units.size() - 1).equals(names.get(number))) {
                    joined.add(names.get(number));
                }
                // Gemerkt ist, ob der Bereich offen war; die Auswahl in der Leiste zählt hier nicht.
                open(names.get(number), fields.length > 1 && "1".equals(fields[1]));
            } catch (NumberFormatException unreadable) {
                // Ein unlesbarer Eintrag bleibt in der Leiste.
            }
        }
        if (!railSeen) {
            take(RAIL);
            units.add(0, RAIL);
        }
        // Auch wiederhergestellt ist in jeder gefügten Leiste höchstens ein Bereich offen: Die Leiste kann ihre Wahl
        // aus einer anderen Perspektive mitbringen, und eine Kugel ging auf, bevor ihre Leiste vollständig war.
        Set<String> seen = new java.util.HashSet<>();
        for (String unit : List.copyOf(units)) {
            if (seen.add(unit)) {
                seen.addAll(run(unit));
                keepTopOpen(unit);
            }
        }
        changed();
    }

    /**
     * Wohin ein an {@code point} (in der Spalte) losgelassenes Symbol gehört: Auf der Knopfleiste schnappt es in die
     * Leiste. Sonst wird es eine Kugel und steht nach seiner Höhe zwischen den anderen Gruppen: Über dem Bereich einer
     * anderen Gruppe losgelassen, tauscht es mit ihr den Platz.
     */
    void drop(String name, Point point) {
        settle(this, name, point);
    }

    /**
     * Wie {@link #drop}, für ein Symbol, das von der Kette {@code from} kommt (dieser oder der des anderen Rands):
     * In die Knopfleiste schnappt nur ein Werkzeug, das dieser Kette gehört; alles andere wird hier eine Kugel.
     */
    void settle(PearlString from, String name, Point point) {
        Rectangle bar = rail.getBounds();
        boolean here = from == this;
        boolean inRail = here && !views.containsKey(name);
        boolean alone = inRail && rail.names().size() == 1;
        // Ein festes Symbol sortiert sich in seiner Leiste um; daneben losgelassen, verschiebt es die ganze Leiste.
        boolean fixed = inRail && stays(name);
        boolean near = point.x >= -column.getWidth() && point.x <= 2 * column.getWidth();
        if (tools.containsKey(name) && railShown && !alone && near && point.y >= bar.y - GAP / 2
                && point.y < bar.y + bar.height + GAP / 2) {
            int height = bar.height / Math.max(1, rail.getComponentCount());
            // Die nächste Fuge zwischen zwei Symbolen der Leiste.
            int index = height <= 0 ? 0 : Math.round((point.y - bar.y) / (float) height);
            if (!here) {
                from.move(name, this, units.size());
            }
            attach(name, Math.max(0, index));
            return;
        }
        String self = !here ? null : views.containsKey(name) ? name : fixed ? RAIL : null;
        // Angelo 28.11.2026: Auf einer anderen Gruppe abgelegt (einer Kugel oder der Leiste, in die das Symbol nicht
        // gehört), fügen sich beide zu einer Leiste, in der höchstens ein Bereich offen ist.
        for (String unit : List.copyOf(units)) {
            Component other = RAIL.equals(unit) ? rail : views.get(unit);
            // Nur auf der Gruppe selbst: Daneben im Arbeitsbereich losgelassen, bleibt das Symbol für sich.
            if (!near || unit.equals(self) || other.getHeight() <= 0 || RAIL.equals(unit) && !railShown
                    || point.y < other.getY() || point.y >= other.getY() + other.getHeight()) {
                continue;
            }
            boolean below = point.y >= other.getY() + other.getHeight() / 2;
            if (!here) {
                from.move(name, this, units.size());
            } else if (self == null) {
                detach(name, units.size());
            }
            join(self != null ? self : name, unit, below);
            column.revalidate();
            return;
        }
        // Angelo 28.11.2026: Nur die Reihenfolge zählt. Getauscht wird erst, wenn das Symbol unter (oder über) der
        // Mitte einer anderen Gruppe losgelassen wird, sie also überspringt; sonst bleibt die Reihenfolge.
        int index = 0;
        for (String unit : units) {
            if (unit.equals(self)) {
                continue;
            }
            Component other = RAIL.equals(unit) ? rail : views.get(unit);
            if (other.getY() + other.getHeight() / 2 < point.y) {
                index++;
            }
        }
        // Die Gruppe bleibt auf der Höhe, auf der sie losgelassen wurde, und jede andere, wo sie gerade steht.
        if (column.getHeight() > 0) {
            for (String unit : units) {
                Component other = RAIL.equals(unit) ? rail : views.get(unit);
                if (!seats.containsKey(unit) && other.getHeight() > 0) {
                    seats.put(unit, (int) Math.round((other.getY() + other.getHeight() / 2)
                            * (double) SEAT_SCALE / column.getHeight()));
                }
            }
            int seat = (int) Math.round(point.y * (double) SEAT_SCALE / column.getHeight());
            seats.put(self != null ? self : name, Math.max(0, Math.min(SEAT_SCALE, seat)));
        }
        index = apart(self, index);
        if (!here) {
            from.move(name, this, index);
        } else if (self != null) {
            order(self, index);
        } else {
            detach(name, index);
        }
        // Erst jetzt melden: Eine Kugel vom anderen Rand ist erst nach dem Umzug hier bekannt und merkbar.
        seatsChanged.run();
        column.revalidate();
    }

    /** Ziehen an einem Symbol: Es wird als Abbild getragen und schnappt beim Loslassen an seinen Platz. */
    private final class Carry extends MouseAdapter {
        private final String name;
        private Point start;
        private SegmentedToggle ghost;

        private Carry(String name) {
            this.name = name;
        }

        @Override
        public void mousePressed(MouseEvent event) {
            start = SwingUtilities.isLeftMouseButton(event) ? event.getPoint() : null;
        }

        @Override
        public void mouseDragged(MouseEvent event) {
            if (start == null) {
                return;
            }
            if (ghost == null) {
                int dx = Math.abs(event.getX() - start.x);
                int dy = Math.abs(event.getY() - start.y);
                if (Math.max(dx, dy) <= DragSource.getDragThreshold() || railBusy.getAsBoolean()
                        || !pearl(name) && sideways.getAsBoolean() && dx >= dy) {
                    return;
                }
                carrying = true;
                ghost = new SegmentedToggle();
                ghost.segment(name, spec(name).icon);
                ghost.vertical(true);
                if (event.getComponent() instanceof AbstractButton button) {
                    button.getModel().setArmed(false);
                    button.getModel().setPressed(false);
                }
            }
            if (overlay != null) {
                overlay.carry(ghost, SwingUtilities.convertPoint(event.getComponent(), event.getPoint(), overlay));
            }
        }

        @Override
        public void mouseReleased(MouseEvent event) {
            boolean carried = ghost != null;
            start = null;
            ghost = null;
            if (!carried) {
                return;
            }
            carrying = false;
            if (overlay != null) {
                overlay.drop();
            }
            // Wo losgelassen wurde, entscheidet über den Rand: Die Kette dort nimmt das Symbol auf.
            PearlString target = overlay == null ? PearlString.this
                    : sideAt.apply(SwingUtilities.convertPoint(event.getComponent(), event.getPoint(), overlay));
            target.settle(PearlString.this, name,
                    SwingUtilities.convertPoint(event.getComponent(), event.getPoint(), target.column));
        }
    }

    /** Knopfleiste und Kugeln untereinander, waagerecht mittig; eine leere Leiste nimmt keinen Platz. */
    private final class Column extends JPanel implements DividerRail.Beads {

        @Override
        public List<int[]> rests() {
            List<int[]> rests = new ArrayList<>();
            for (Component part : parts()) {
                rests.add(new int[] {part.getY(), part.getY() + part.getHeight()});
            }
            rests.sort(java.util.Comparator.comparingInt(rest -> rest[0]));
            return rests;
        }

        /** Die Gruppe dieses Teils: die Knopfleiste oder der Name der Kugel. */
        private String unitOf(Component part) {
            for (String name : views.keySet()) {
                if (views.get(name) == part) {
                    return name;
                }
            }
            return RAIL;
        }

        /** Das Werkzeug, dessen Bereich zu diesem Teil gehört: das gewählte der Leiste oder das der Kugel. */
        private String toolOf(Component part) {
            if (part == rail) {
                return rail.selected();
            }
            for (String name : views.keySet()) {
                if (views.get(name) == part) {
                    return open.contains(name) ? name : null;
                }
            }
            return null;
        }

        private Column() {
            super(null);
            setOpaque(false);
        }

        private void rebuild() {
            removeAll();
            for (String unit : units) {
                add(RAIL.equals(unit) ? rail : views.get(unit));
            }
            revalidate();
            repaint();
        }

        private List<Component> parts() {
            List<Component> parts = new ArrayList<>();
            for (Component part : getComponents()) {
                if (part != rail || railShown && rail.getComponentCount() > 0) {
                    parts.add(part);
                }
            }
            return parts;
        }

        /**
         * Die sichtbaren Teile, je gefügter Leiste zusammen: Was mit der Gruppe davor gefügt ist, steht ohne Abstand
         * unter ihr, und die Enden dazwischen sind gerade.
         */
        private List<List<Component>> blocks() {
            List<Component> visible = parts();
            List<List<Component>> blocks = new ArrayList<>();
            List<Component> current = null;
            for (String unit : units) {
                Component part = RAIL.equals(unit) ? rail : views.get(unit);
                if (!joined.contains(unit)) {
                    current = null;
                }
                if (part == null || !visible.contains(part)) {
                    continue;
                }
                if (current == null) {
                    current = new ArrayList<>();
                    blocks.add(current);
                }
                current.add(part);
            }
            for (List<Component> block : blocks) {
                for (int index = 0; index < block.size(); index++) {
                    ((SegmentedToggle) block.get(index)).joins(index > 0, index < block.size() - 1);
                }
            }
            return blocks;
        }

        private static int heightOf(List<Component> block) {
            int height = 0;
            for (Component part : block) {
                height += part.getPreferredSize().height;
            }
            return height;
        }

        /** Stellt die Teile einer Leiste ohne Abstand untereinander, ab {@code top}. */
        private void seat(List<Component> block, int top) {
            int y = top;
            for (Component part : block) {
                Dimension size = part.getPreferredSize();
                part.setBounds((getWidth() - size.width + 1) / 2, y, size.width, size.height);
                y += size.height;
            }
        }

        @Override
        public Dimension getPreferredSize() {
            int width = 0;
            int height = 0;
            List<List<Component>> blocks = blocks();
            for (List<Component> block : blocks) {
                for (Component part : block) {
                    width = Math.max(width, part.getPreferredSize().width);
                }
                height += heightOf(block);
            }
            return new Dimension(width, height + GAP * Math.max(0, blocks.size() - 1));
        }

        @Override
        public void doLayout() {
            rail.setBounds(0, 0, 0, 0);
            // Gestreckt über die Länge eines Trenners (oder zugeklappt über dieselbe Länge am Fensterrand).
            boolean stretched = getHeight() > getPreferredSize().height;
            List<List<Component>> blocks = blocks();
            if (!stretched) {
                int y = 0;
                for (List<Component> block : blocks) {
                    seat(block, y);
                    y += heightOf(block) + GAP;
                }
                laidOut.run();
                return;
            }
            // Angelo 28.11.2026: Keine vorgegebene Höhe. Jede Leiste oder Kugel bleibt, wo sie zuletzt saß (oder
            // losgelassen wurde); nur zwei Dinge gelten: Mit offenem Bereich steht sie neben diesem Bereich (ein
            // Trenner schiebt sie also mit, und sie bleibt dort, wenn der Trenner zurückgeht), und alle stehen in der
            // Reihenfolge der Kette untereinander. Was noch nie saß, beginnt mittig an seinem Bereich oder teilt
            // sich die Länge in der Reihenfolge der Kette.
            int count = blocks.size();
            // Angelo 30.11.2026: Ist die Knopfleiste nicht unterteilt (keine Kugel auf dieser Kette), steht sie immer
            // mittig, auch nachdem die letzte Kugel zurückgeschoben wurde. Ihre Höhe wird dabei gemerkt, damit sie
            // beim nächsten Herauslösen einer Kugel von der Mitte aus weitergeht.
            if (count == 1 && blocks.get(0).size() == 1 && blocks.get(0).get(0) == rail) {
                int height = heightOf(blocks.get(0));
                seat(blocks.get(0), (getHeight() - height) / 2);
                int middle = SEAT_SCALE / 2;
                Integer seat = seats.put(RAIL, middle);
                if (seat == null || seat != middle) {
                    seatsChanged.run();
                }
                laidOut.run();
                return;
            }
            int[] tops = new int[count];
            int[] heights = new int[count];
            boolean[] beside = new boolean[count];
            boolean moved = false;
            for (int index = 0; index < count; index++) {
                List<Component> block = blocks.get(index);
                String unit = unitOf(block.get(0));
                int[] area = null;
                for (Component part : block) {
                    String tool = toolOf(part);
                    area = tool == null ? null : span.apply(tool);
                    if (area != null) {
                        break;
                    }
                }
                heights[index] = heightOf(block);
                Integer seat = seats.get(unit);
                int middle = seat != null ? (int) Math.round(seat * (double) getHeight() / SEAT_SCALE)
                        : area != null ? (area[0] + area[1]) / 2 : (2 * index + 1) * getHeight() / (2 * count);
                if (area != null) {
                    int low = area[0] + heights[index] / 2;
                    int high = area[1] - (heights[index] + 1) / 2;
                    middle = low > high ? (area[0] + area[1]) / 2 : Math.max(low, Math.min(high, middle));
                    int kept = (int) Math.round(middle * (double) SEAT_SCALE / getHeight());
                    // Nur merken, wenn der Bereich das Teil wirklich verschoben hat (oder es noch nie saß).
                    if (seat == null || Math.round(seat * (double) getHeight() / SEAT_SCALE) != middle) {
                        seats.put(unit, kept);
                        moved = true;
                    }
                    beside[index] = true;
                }
                tops[index] = middle - heights[index] / 2;
            }
            // Erst die Teile mit offenem Bereich untereinander, dann jedes andere in die Lücke zwischen seinen
            // Nachbarn: So bleibt die Reihenfolge der Kette, ohne dass ein Teil von seinem Bereich wegrückt.
            // Dabei bleibt über jedem Platz für die Teile ohne offenen Bereich, die vor ihm stehen.
            int free = 0;
            for (int index = 0; index < count; index++) {
                if (beside[index]) {
                    tops[index] = Math.max(free, tops[index]);
                    free = tops[index] + heights[index] + GAP;
                } else {
                    free += heights[index] + GAP;
                }
            }
            free = 0;
            for (int index = 0; index < count; index++) {
                if (!beside[index]) {
                    // Platz bis zum nächsten Teil mit offenem Bereich, abzüglich der Teile dazwischen.
                    int limit = getHeight() + GAP;
                    int needed = 0;
                    for (int next = index; next < count; next++) {
                        if (beside[next]) {
                            limit = tops[next];
                            break;
                        }
                        needed += heights[next] + GAP;
                    }
                    tops[index] = Math.max(free, Math.min(limit - needed, tops[index]));
                }
                free = tops[index] + heights[index] + GAP;
            }
            for (int index = 0; index < count; index++) {
                seat(blocks.get(index), tops[index]);
            }
            if (moved) {
                seatsChanged.run();
            }
            laidOut.run();
        }

        /** Zwischen den Teilen fängt die Spalte keine Maus: Dort liegt der Trenner. */
        @Override
        public boolean contains(int x, int y) {
            for (Component part : getComponents()) {
                if (part.getBounds().contains(x, y)) {
                    return true;
                }
            }
            return false;
        }
    }
}
