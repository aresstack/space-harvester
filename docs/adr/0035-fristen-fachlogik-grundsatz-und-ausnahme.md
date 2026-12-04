# ADR 0035: Fristen-Fachlogik nach Grundsatz und Ausnahme

- Status: **Angenommen** (23.11.2026), vom Architekten abgenommen. Vorgaben Angelos bindend.
- Bezüge: [ADR 0012](0012-core-als-gemeinsame-bibliothek.md) §4 (Abgrenzung), [ADR 0026](0026-anhaenge-und-enthaltene-dateien-als-dokumente.md)
  (Dokumenttext), ADR 0027 (Beobachter statt Abfragen), ADR 0028 (KI-Freigabe je Seite),
  [ADR 0032](0032-fachlogik-aus-aussagen.md) (Analyseschritte, `StepModel`). Ergebnismodell: Paket
  `application.extraction` (PR #1279, Strang „Extraktionsansicht für E-Akte-Dokumente“), ein Modell für beide
  Stränge. Keine neue Bibliothek.

## Vorgaben Angelos (23.11.2026, bindend)

1. **Grundsatz-Ausnahme-Prinzip**: Es gilt die gesetzliche Standardfrist, sofern sie nicht durch eine einschlägige
   Ausnahme verdrängt wird (Richtlinien, Dienstanweisungen, Erlasse, Einzelgenehmigungen). Die Ausnahmen sind
   zahlreich und verstreut; ihre Suche, Auswahl und Bewertung ist das eigentliche Problem, nicht die Fristberechnung.
2. **Drei Ergebniszustände**: *Standardfrist bestätigt* (Ausnahmenprüfung abgeschlossen, keine einschlägige),
   *Abweichende Frist bestätigt* (wirksame, einschlägige Ausnahme nachgewiesen), *Vorläufige Standardfrist*
   (Ausnahmen nicht vollständig geprüft). Keine gefundene Ausnahme heißt nicht, dass es keine gibt.
3. Eine besondere Vorschrift verdrängt nicht automatisch: geprüft werden Sachverhaltsbezug, Wirksamkeit zum
   maßgeblichen Zeitpunkt und Rechtswirkung.
4. **Schritt 1 ist die Anzeige**: Die Extraktion zeigt dem Nutzer die relevanten Informationen, vor allem die
   Merkmale, an denen Ausnahmen erkennbar sind. Die Regelanwendung prüft der Nutzer vorerst selbst.
5. Drei getrennte Bereiche: **Dokumentfakten**, **Rechtswissen**, **Prüfergebnisse**. Die KI mischt nie Gefundenes
   mit Recherchiertem.
6. Nichts erfinden: Fehlendes bleibt unbekannt; Erlassdatum ist nicht Entstehungsdatum; Antrag ist keine Genehmigung;
   Widersprüche bleiben sichtbar.

## Befund im Code (develop, 07e74afe)

| Baustein | Stelle | Verwendung |
| --- | --- | --- |
| `DocumentText` / `TikaDocumentText` | `application.assets`, `source` | `Extracted(text, truncated)`; Eingang, kein zweiter Parser |
| `StepModel` / `ChatStepModel` | `application.stepmodel`, `source.ai` | KI-Port der Analyseschritte (ADR 0032): Modellzeile je Schritt, Temperatur 0, abgeschnittene Antwort wirft |
| `ChatStatementExtractor` | `application.enrichment.statements` | nur die JSON-Reparaturanfrage wird als `StrictJsonAnswer` herausgelöst |
| `StatementValidator`, `TextSpan`, `GroundedText` | dito | Verankerung wird als `TextGrounding` herausgelöst |
| `KeywordSearch`, `RelevanceSearch` | `application.query`, `application.ranking` | Suche des Standardadapters für Rechtswissen |
| `PageSearchIndex` | `application.query` | Titel- und Metadatenindex (ohne Rechteprüfung); **nicht** als Rechtsquellenindex umgedeutet |
| `AiRelease.mayProcess(sourceId, pageId)` | `application.release` | KI-Freigabe je Dokument |
| `Jobs.submitInteractive`, `JobType` | `application.jobs` | Auftrag der Analyse |
| `StatementFeatures` | `nlp-parser` | Modalität und Verneinung; der Core hängt heute **nicht** von `nlp-parser` ab (siehe O4) |

`StatementChat` wird **nicht** genutzt: keine eigene Modellzeile, keine Wiederholung, abgeschnittene Antworten
unbemerkt. Kein Umbenennen, kein neuer Chat-Port; wird später vereinheitlicht, geht `StatementChat` in `StepModel` auf.

## Entscheidung

### 1. Ein Ergebnismodell, drei Bereiche
- **Dokumentfakten** = `application.extraction` aus #1279: `DocumentAnalysis` (mit `notes`, `processors` als
  `Processor(id, version)`), `AnalysisSection` je Sachverhalt mit stabiler `matterId`, `ExtractedField` (`origin`
  REGEX/AI/DERIVED, `status`, `verified`, `group`, Qualifier NONE/REQUESTED/GRANTED für Antrag/Genehmigung),
  `SourceReference`. Eine neuere Version eines Prozessors ersetzt dessen Felder (Muster ADR 0032).
  `DERIVED` heißt nur Normalisierung oder Rechnen auf Dokumentfakten, nie Regelanwendung.
- **Eine Konfliktregel** (`FieldMerge`, aus `InMemoryDocumentAnalyses.merge`): Identität = (matterId, Schlüssel,
  Gruppe, Qualifier); abweichende Werte derselben Identität werden beide CONFLICT. `ExtractionValidator` nutzt
  denselben Helfer.
- **Rechtswissen** = Port `LegalKnowledgeRepository` (Abschnitt 5).
- **Prüfergebnisse** = `DeadlineAssessment` in `application.deadlines` (Abschnitt 6), nie in `ExtractedField`.
- Abhängigkeiten (ArchUnit): `application.extraction` importiert nie `application.deadlines` oder Rechtswissen.
  Entscheidungen fallen nur im Core (`application.deadlines`); angezeigt wird in der Desktop-App, Command Deck ›
  E-Akte (`app.ui.deck`); dort keine Fristlogik.

### 2. Eingang
- E-Akte: Die App (Modul `command-deck`, WebDAV) liest die Bytes und gibt sie über den Core-Port
  `DocumentContent: DocumentRef → (Bytes, Medientyp)` weiter; der Core ruft `DocumentText.extract`. Kein WebDAV-
  oder E-Akte-Typ im Core. `DocumentRef` = (origin "eakte", href, ETag).
- Bibliothek: `DocumentKey`, übersetzt durch genau einen Adapter nach `DocumentRef`; kein zweites Schlüsselschema.
- KI-Freigabe: Die E-Akte ist Quellen-ID `eakte`; `AiRelease.mayProcess("eakte", href)` wird unmittelbar vor jedem
  Senden im Auftrag geprüft. Ohne Freigabe nur Regex-Stufe mit Hinweis `AI_NOT_RELEASED` (getrennt von
  `AI_UNAVAILABLE`).

### 3. Extraktion in drei Stufen (`application.deadlines`, je Stufe eine `ExtractionStage`)
1. **Regex** (`IdentifierExtractor`): Fachmuster mit Rohschreibweise und normalisiertem Wert (Bewirtschafternummer,
   Objektkonto, Buchungsstelle, Geschäftszeichen, deutsche Daten, Abschnitt/Unterabschnitt, Vorschuss-/
   Verwahrungsbuch). Fristsätze nicht per bloßem Schlüsselwort, sondern mit Modalität und Verneinung
   aus dem Modul `nlp-lexicon` (O4).
   Versionskonvention wie `EnrichmentProcessor`. Sachverhalte werden an Abschnitts- und Kontogrenzen getrennt; ein
   Wert wird nie über Sachverhalte hinweg zugeordnet. Gemeinsame Normalisierer der Kennzeichen, damit Regex und KI
   keine falschen CONFLICTs erzeugen.
2. **KI** (`AiFactExtractor` über `ChatStepModel("deadline-facts", …)`): eigene Modellzeile „Fristen“
   (`ai.deadline-model`, `-max-tokens`, `-thinking`; nur vorhandene Nachdenk-Werte) in beiden Loadern,
   `ConfigurationParityTest`, `AiSettingsPanel` und `CONFIGURATION.md`. Strenges JSON über `StrictJsonAnswer`;
   jeder Wert mit wörtlichem Zitat. Schwerpunkt: Fristaussagen, Bedingungen, Ausnahmen, Antrag vs. Genehmigung,
   durchlaufende Gelder, Fristbezug (einzelne Zahlung / Konto), abweichende Buchungsreihenfolge, Verweise.
3. **Validierung** (`ExtractionValidator`): Zitat über `TextGrounding` im Abschnitt des Sachverhalts (größeres
   Fenster), sonst verworfen oder `verified=false`; Zusammenführung über `FieldMerge`.

**Nachtrag 03.12.2026, Regex-Stufe in Version 2** (Review der Extraktion an einem Erlass in Briefform, Freigabe
Angelos vom 03.12.2026 „Alles bauen, Pakete 1 bis 4“). Die Stufe besteht aus `IdentifierExtractor` (Felder und Sätze),
`DecreeLayout` (Kopf, Betreff, Bezüge, Sachverhalte), `AccountNumbers` (Kennzeichen), `FlowText` und `Negations`:
- **Lesetext.** Gelesen wird der Text ohne Silbentrennung am Zeilenende („Unter-“, neue Zeile, „abschnitt 5“).
  Fundstellen und die Grenzen der Sachverhalte gelten weiter im Originaltext.
- **Brief.** Mit einer Anrede am Anfang des Dokuments reicht der Kopf bis zur Anrede. Betreff und Bezug laufen über
  mehrere Zeilen und beginnen nie einen Sachverhalt, auch wenn ein Kennzeichen oder ein Buch darin steht. Ein Betreff
  ohne Beschriftung ist der Absatz direkt vor dem Bezug (abgeleitet), ein Datum darf allein in seiner Zeile stehen. Der
  Text nach der Anrede ist ein Sachverhalt, solange keine Überschrift und kein anderes Konto einen neuen beginnt. Ohne
  Anrede gilt die bisherige Trennung. Eine Überschrift ist nie die Fortsetzungszeile eines Satzes.
- **Kennzeichen.** Eine Nummer darf über das Zeilenende laufen, wenn sie erst damit ihre bekannte Stellenzahl
  erreicht (Bemerkung am Feld). Aufzählungen („Buchungsstelle A und B“) ergeben je Nummer ein Feld in eigener Gruppe
  `weitere-n` statt eines Widerspruchs. Abgeleitet mit Bemerkung: die Kontonummer hinter „Vorschusskonto“ oder
  „Verwahrungskonto“ (achtstellig Objektkonto, zehnstellig Buchungsstelle) und die Nummer in Klammern hinter
  „Abschnitt n“ und „Unterabschnitt n“. Abschnitt und Unterabschnitt auch aus dem Satz, der das Buch nennt.
- **Verneinung** am Teilsatz statt an der Zeile: „nicht um durchlaufende Gelder“ ist keine Angabe; eine Verneinung in
  einem anderen Teilsatz unterdrückt die Angabe nicht, steht aber als Bemerkung am Feld. „nicht …, sondern …“ ist
  keine verneinte Frist. Ein Komma trennt Teilsätze nur, wo ein Nebensatz beginnt oder endet oder eine Verneinung
  folgt; in einer Aufzählung („nicht um Vorschüsse, durchlaufende Gelder oder Sicherheiten“) reicht die Verneinung
  über das Komma. Im Zweifel gilt ein Begriff als verneint.
- **Frist-, Ausnahme- und Geltungssätze.** Ein Fristsatz braucht neben dem Signal ein Modalverb, einen
  „zu“-Infinitiv oder ein Regelverb in der Gegenwart („erfolgt“). Signale sind auch „so schnell wie möglich“ und „im
  Haushaltsjahr seiner Entstehung“; „innerhalb“ nur mit Zeiteinheit. Neu ohne KI: `frist.ausnahme` („ausgenommen“,
  „Ausnahme“, „abweichend von“) und `dokument.geltung-ende` („gilt bis“, „befristet bis“). Setzt das Dokument selbst
  verbindlich eine abweichende Frist („abweichend von Nr. 6 … spätestens bis zum …“), trägt die Ausnahme den Qualifier
  `GRANTED`; ob der Aussteller zuständig ist, prüft weiter der Evaluator. Verbindlich setzt nur ein Satz, der eine
  Frist regelt (Modalverb, „zu“-Infinitiv oder Regelverb in der Gegenwart); ein Bericht („wurden … ausgeglichen“) setzt
  nichts. Ein Möglichkeitswort (kann, darf, soll) setzt nichts, auch nicht vor einem Genehmigungswort („kann genehmigt
  werden“). „gilt nicht bis zum …“ nennt kein Ende der Geltung.
- **Dokumentart.** Ein Text ohne Anrede, Geschäftszeichen, DOK-Kennung, Betreff und Bezug, aber mit Inhaltsverzeichnis
  oder Glossar am Anfang oder mit vielen Überschriften ohne ein einziges Konto, ist kein Einzelfall. Die Stufe bildet
  dann keine Sachverhalte und liefert `dokument.einordnung` = `rechtsquelle` (abgeleitet, Grund in der Bemerkung).
- **Prüfsatz.** `IdentifierExtractorTest` enthält erfundene Erlasse in Briefform, je Befund des Reviews einen Fall.

**Nachtrag 03.12.2026, Regex-Stufe in Version 3: Kontowort als Kontogrenze** (Urteil des Architekten vom 03.12.2026
zu einem Befund der Durchsicht von PR 1993). Zwei Konten, die nur hinter einem Kontowort im Fließtext stehen
(„Für das Vorschusskonto 0755 1234 …“, nächster Absatz „Für das Vorschusskonto 0755 1235 …“), sind zwei
Sachverhalte. Blieben sie einer, hingen Buch, Entstehungsjahr und Abschluss der Ausnahmeprüfung an einer gemeinsamen
Kennung. Die abgeleitete Lesung ist dabei nur ein Beleg für ein weiteres Konto, nie ein Anfang:
- **Nur die Fließtext-Regel.** Die achtstellige Nummer hinter einem Kontowort zählt als Objektkonto und trennt wie
  ein beschriftetes Kennzeichen im Fließtext: andere Nummer desselben Kennzeichens, neuer Absatz, Grenze am
  Absatzanfang. Beschriftete und abgeleitete Nummern zählen dabei gegeneinander, in beide Richtungen. Die Zeilenregel
  der wiederholten Beschriftung gilt für ein Kontowort nie, und es zählt dort auch nicht als frühere Beschriftung.
- **Nie ein Anfang.** Ein Kontowort beginnt nie den ersten Sachverhalt und beendet nie den Kopf. Erst die zweite,
  andere Nummer trennt; der erste Sachverhalt beginnt, wo er sonst beginnt, ohne Anrede und ohne offenen Sachverhalt
  rückwirkend am Absatz der ersten Nummer.
- **Nur das eigene Kennzeichen.** Eine abgeleitete Nummer hält nur Grenzen ihres eigenen Kennzeichens auf (zwei
  Kontonummern im selben Absatz). An den Grenzen der anderen Kennzeichen ändert sie nichts: Steht im neuen Absatz
  erst ein Kontowort und dann eine andere Bewirtschafternummer, trennt diese wie ohne das Kontowort, und das Konto
  vom Absatzanfang gehört zum neuen Sachverhalt.
- **Kein Trennen** bei gleicher Nummer, bei einer Aufzählung in einem Satz, bei zwei Nummern im selben Absatz (sie
  bleiben ein Widerspruch), bei einer verneinten Nennung und bei einer Nummer, die vorher irgendwo im Dokument hinter
  einer Beschriftung stand. Die ist ein Rückverweis; steht sie in einem Sachverhalt mit anderem Konto, bleibt der
  Widerspruch sichtbar und hält in der Liste „Was fehlt“ den Abschluss offen.
- **Verneinte Nennung: vorangestellt trennt nicht, nachgestellt trennt** (Urteil des Architekten vom 03.12.2026 zu
  einem Befund der Durchsicht von PR 2008). Steht die Verneinung in ihrem Teilsatz vor der Nennung („Dies gilt nicht
  für das Vorschusskonto 0755 1235“), ist das Konto nur ausgenommen und beginnt keinen Sachverhalt. Steht sie
  dahinter („Für das Vorschusskonto 0755 1235 gilt dies nicht“, „Für das Vorschusskonto 0755 1235 dürfen die Beträge
  nicht über das Ende des Haushaltsjahres hinaus bestehen“), nennt der Satz ein anderes Konto und sagt etwas über
  dieses Konto aus; es beginnt einen Sachverhalt. Grund: Eine zu viel gezogene Grenze sieht der Benutzer (eigener
  Sachverhalt, erscheint im Prüfpfad), eine fehlende schreibt die folgenden Angaben still dem falschen Konto zu. Im
  Zweifel wird deshalb getrennt, solange das Kontowort nie stärker wirkt als die Beschriftung.
- **Nie stärker als die Beschriftung.** Eine abgeleitete Lesung trennt nie stärker als die beschriftete desselben
  Kennzeichens. Buchungsstellen sind keine Grenze, also trennt auch die zehnstellige Nummer hinter einem Kontowort
  nicht. Ob Buchungsstellen Grenzen sein sollen, wäre eine eigene Frage für beide Formen.
- Die Felder bleiben abgeleitet mit ihrer Bemerkung. Extraktion und `IdentifierExtractor.parts` nutzen dieselben
  Grenzen, weil beide `DecreeLayout` lesen.

**Nachtrag 03.12.2026, Genehmigung in der Ich-Form** (Regex-Stufe Version 4, Validierung Version 3). Ein Erlass
genehmigt meist in der Ich-Form. `ApprovalWording.namesGrant` liest deshalb neben den Genehmigungswörtern auch
„genehmige ich“, „ich bewillige“, „gewähre ich“, „erteile ich“, „stimme ich … zu“, „willige ich … ein“, im Nebensatz
„zustimme“ und „einwillige“, dazu „bin ich … einverstanden“ und „erkläre ich mich … einverstanden“, jeweils auch in
der Wir-Form, sowie „keine Bedenken“, „keine Einwände“ und „keine Einwendungen“. Beide Stufen nutzen dieselbe Stelle:
Die Regex-Stufe setzt damit `GRANTED`, die Validierung bestätigt damit eine „genehmigt“-Angabe der KI.
- **Keine Entscheidung** ist die Grundform hinter einem Hilfsverb der Möglichkeit, Annahme, Zukunft oder Absicht
  („kann ich nicht zustimmen“, „können wir genehmigen“, „würden wir genehmigen“, „werden wir genehmigen“), der
  Nebensatz einer Bedingung oder Frage, auch mit Wörtern vor dem Subjekt („sofern ich zustimme“, „sofern auch ich
  zustimme“, „ob ich zustimme“, „sofern keine Bedenken bestehen“), und die Erklärung, um die der Satz den Empfänger
  erst bittet („Bitte bestätigen Sie, dass keine Bedenken bestehen“). Erklärt der Aussteller es selbst („Ich teile
  mit, dass keine Bedenken bestehen“), bleibt es eine Zustimmung.
- **Unverändert:** Die Verneinung prüft der Aufrufer („stimme ich nicht zu“ ist keine Genehmigung). Steht im selben
  Satz ein Antragswort („Ihrem Antrag … stimme ich zu“), bleibt die Regex-Stufe wie beim Genehmigungswort bei „bitte
  prüfen“.
- **„Keine Bedenken“ verneint nichts.** Das Verneinungswort gehört dort zur Zustimmung. `Negations` liest es deshalb
  wie „nicht nur“ nicht als Verneinung; vorher stand an einer solchen Verlängerung die Bemerkung „verneint“. Was eine
  Verneinung ist, entscheidet jetzt an einer Stelle `Negations`, auch für `IdentifierExtractor.negated`.

**Nachtrag 03.12.2026, verneinte Abweichung** (Regex-Stufe Version 4, Validierung Version 3; Befund der
automatischen Durchsicht an der Validierung in Version 2). Ein Satz setzt die abweichende Frist nur selbst, wenn er
wirklich abweicht.
- **Verneint ist die Abweichung**, wenn eine Verneinung das Abweichungswort in seinem Teilsatz trifft: „Nicht
  abweichend von Nr. 6, sondern nach der allgemeinen Regel sind die Beträge bis zum … auszugleichen“, „Abweichend von
  Nr. 6 wird nicht verfahren; die Beträge sind bis zum … auszugleichen“. Die Ausnahme bleibt dann ohne Qualifier mit
  der Bemerkung „Abweichung verneint, bitte prüfen“, und die Validierung bestätigt dazu keine „genehmigt“-Angabe der
  KI.
- **Weiter gilt die Gegenüberstellung zweier Fristen:** Steht die Verneinung hinter dem Abweichungswort und verneint
  sie nur die bisherige Frist („abweichend von Nr. 6 nicht innerhalb …, sondern spätestens bis zum …“), setzt das
  Dokument die Frist hinter „sondern“ selbst. Ebenso, wenn die Abweichung erst hinter „sondern“ steht.
- **Wortliste:** „keineswegs“ und „keinesfalls“ sind Verneinungen (`GermanLexicon`, damit auch für die Satzmerkmale
  des Parsers).

**Nachtrag 03.12.2026, Validierung in Version 2** (Ticket #1303 Punkt 2). Ein Zitat, das die Angabe verneint,
bestätigt sie nicht. Die Validierung liest dafür mit den Bausteinen der Regex-Stufe (`Negations`, `FlowText`,
`IdentifierExtractor`), damit beide Stufen denselben Satz gleich lesen:
- **Verlängerung, Ausnahme, Kategorie.** Geprüft wird am Teilsatz des Begriffs. Die Angabe gilt, sobald der Begriff
  einmal unverneint im Zitat steht; sonst bleibt sie mit der Bemerkung „Zitat verneint die Angabe“ unbestätigt. Hat die
  Regex-Stufe für eine Kategorie kein Muster oder steht der Begriff nicht im Zitat, zählt jede Verneinung im Zitat
  („Zitat enthält eine Verneinung, bitte prüfen“). Eine Fristaussage darf verneint sein, sie wird nicht geprüft.
- **Genehmigung.** Wie in der Regex-Stufe bestätigt ein Genehmigungswort in einem Zitat mit Verneinung nichts. Setzt
  das Dokument die abweichende Frist selbst, gilt die Angabe „genehmigt“ einer Ausnahme auch ohne Genehmigungswort
  als belegt, nach derselben Regel wie in der Regex-Stufe.
- Verworfen wird weiter nur, was nirgends im Text steht. Eine verneinte Angabe bleibt sichtbar und unbestätigt.

**`TextGrounding`** (neutrales Paket `application.text`, dorthin ziehen auch `TextSpan` und `GroundedText`; kein
drittes `TextSpan`). Aus `StatementValidator` herausgelöst ohne Verhaltensänderung (ground, squash, Wortfenster,
Ablehnungsgründe); `StatementValidator` behält seine Prüfungen und Fehlertexte.

```java
public final class TextGrounding {
    public sealed interface Result permits Grounded, Rejected {}
    public record Grounded(GroundedText text) implements Result {}
    public record Rejected(Reason reason) implements Result {}
    public enum Reason { MISSING, NOT_FOUND, AMBIGUOUS }

    /** hint: vermuteter Bereich oder null; window: Suchbereich im Text. */
    public static Result ground(String text, TextSpan hint, String quote, TextSpan window);
}
```

### 4. Auftrag
- Neuer `JobType.DOCUMENT_ANALYSIS`. Klick auf „Analysieren“ → `submitInteractive`; Automatik → BACKGROUND.
- Teile je Sachverhalt, parallel bis `ai.parallel` (je Teil gelesen), jeder Teil mit Wiederholung
  (`StepModel.retries()`, mindestens 2, wie bei `ChatUpdateSummaryModel`; gilt für **alle** Nutzer von `StepModel`,
  auch die Schritte aus ADR 0032), gestreamt. Jeder Fehler mit Grundcode in der
  Diagnose; das Ergebnis ist dann teilweise mit Hinweis.
- Zerlegung an Sachverhaltsgrenzen, mit Tabellen, nach dem Zeichenbudget der Modellzeile. Nie still auslassen:
  `TEXT_TRUNCATED` bzw. `CHUNKS_SKIPPED` mit Anzahl. `ParagraphText.split` ist ungeeignet (verliert Tabellen und
  alles nach dem 40. Absatz).
- Ergebnis per Beobachter (ADR 0027), nicht synchron.

### 5. Rechtswissen
- `LegalKnowledgeRepository` ist ein dünner Core-Port; Treffer mit Quelle, Fundstelle, Ausschnitt, Gültigkeit, Art
  (Norm, Erlass, Einzelgenehmigung), Herkunft. Zustand „nicht eingerichtet/leer“ abfragbar.
- Standardadapter über `KeywordSearch`/`RelevanceSearch`, begrenzt auf Quellen, die der Benutzer als Rechtsquellen
  markiert. Rechtsquellen sind normale Wissensquellen (z. B. files-Ordner mit öffentlichen Gesetzestexten);
  Gültigkeit und Art stehen in den Metadaten. Frühere Erlasse gehören dazu, unterschieden über Metadaten (O3 = ja).
- In-Memory nur als Test-Fake.

### 6. Prüfergebnisse
`DeadlineAssessment` ist versiegelt; nur `DeadlineRuleEvaluator` (deterministisch, seiteneffektfrei) erzeugt es.
- `StandardConfirmed` nur mit `ExceptionCheckClosure(closedBy, closedAt, catalogVersion, knowledgeGeneration,
  DocumentRef samt ETag, matterId)`. **Abgeschlossen wird nur durch ausdrückliche Bestätigung des Benutzers** (O2).
- `DeviationConfirmed` nur mit Beleg der Ausnahme: Sachverhaltsbezug, Wirksamkeit, Rechtswirkung, je nachgewiesen.
- `StandardProvisional` mit Gründen: `KNOWLEDGE_EMPTY`, `UNCHECKED_EXCEPTIONS`, `NO_ORIGIN_DATE`.
- Ohne Entstehungsdatum keine konkrete Frist, sondern die abstrakte Regel. Das Erlassdatum ist nie das
  Entstehungsdatum. Ein Antrag (REQUESTED) zählt nie als Genehmigung.
- Ablage im Core-Speicher je (DocumentRef samt ETag, matterId); veraltet bei Änderung von ETag, Katalogversion,
  Wissensgeneration oder Prozessorversion. Nie stillschweigend „bestätigt“ weiterführen.

### 7. Regelkatalog
`DeadlineRuleCatalog`: Regeln mit Rechtsgrundlage, belegtem Wortlaut, Quelle (URL, Abrufdatum), Gültigkeit,
Voraussetzungen, Ausschlussbedingungen, Art (STANDARD oder AUSNAHME mit verdrängter Regel), Version. Im Repo nur
Schema, Evaluator, öffentliche Normen und erfundene Testregeln. Nicht öffentliche Regeln und Erlasse sind
Benutzerdaten (Wissensquelle oder Core-Speicher), nie im Repo oder in der YAML.

Belegt: § 60 Abs. 1 Satz 2 BHO (https://www.gesetze-im-internet.de/bho/__60.html, abgerufen 23.11.2026): „Ein
Vorschuß ist bis zum Ende des zweiten auf seine Entstehung folgenden Haushaltsjahres endgültig zu buchen; Ausnahmen
bedürfen der Einwilligung des Bundesministeriums der Finanzen.“ Belegt ebenso Nr. 6 und Nr. 8 VO/VW-RiB (Stand
04/21, GMBl 2021 Nr. 57, S. 1246; https://www.verwaltungsvorschriften-im-internet.de/bsvwvbund_01092021_IIE4H10052010006003.htm
und https://zrb.bund.de/vorschriften/verwaltungsvorschriften-zur-bho; von Angelo am 23.11.2026 geschickt, Wortlaut
geprüft). Umgesetzt in `PublicDeadlineRules`: Grundsatz Nr. 6 bzw. Nr. 8 Satz 1; Ausnahmen Sockelbeträge,
durchlaufende Gelder, Sicherheiten, beschlagnahmte Gelder, unanbringliche Auszahlungen, Einwilligung/Zulassung des
BMF (nur mit nachgewiesener Genehmigung). Für § 60 BHO ist kein Datum der Fassung belegt; die Wirksamkeit bleibt dort
offen.

### 8. Abgrenzung
Im Core erlaubt (README, ADR 0012 §4, ADR 0032): Faktenextraktion, der deterministische `DeadlineRuleEvaluator`,
Suche über Wissensquellen mit den vorhandenen Anwendungsfällen. Eine Recherche-Steuerung (welche Quellen, welche
Anfragen) wird kein Orchestrator im Core.

### 9. Tests
Alles synthetisch: ein nachgebildeter Referenz-Erlass mit erfundenen Nummern; kein echter Inhalt im Repo. Abgedeckt:
Kennzeichen, Buchungsstelle vs. Objektkonto, durchlaufende Gelder, getrennte Fristaussagen, Bezug einzelne Zahlung,
abweichende Buchungsreihenfolge, kein Entstehungsdatum aus dem Erlassdatum, mehrere Sachverhalte, keine erfundenen
Fundstellen, leere Wissensbasis, ohne KI, ohne Freigabe, Versionen, Unvollständigkeit; dazu mehrdeutige Kennzeichen,
widersprüchliche Fristen, Verlängerungsantrag, genehmigte Ausnahme. KI-Stufe zusätzlich echt gegen Ollama über
Pyloros mit dem erfundenen Erlass.

## Pakete (kleine PRs auf develop)

| Paket | Inhalt | startet |
| --- | --- | --- |
| P0 Vertrag | nur Typen: `DeadlineFieldKeys` (Schlüssel/Gruppen aus 3), `ExtractionStage`, `LegalKnowledgeRepository` + Treffer + Zustand, `DeadlineAssessment` versiegelt mit Gründen, `TextGrounding`-Signatur, Normalisierer | nach #1279 |
| P1 | `TextGrounding` + `TextSpan`/`GroundedText` nach `application.text`, `StrictJsonAnswer` | sofort |
| P1b | `StepModel.retries()` für alle Nutzer, Test: gescheiterter Schritt wird wiederholt, Grund in der Diagnose | sofort |
| P1c | Modul `nlp-lexicon` (ohne Abhängigkeiten) mit Wortlisten Modalität/Verneinung; `StatementFeatures` delegiert, Verhalten gleich | sofort |
| P2 | Regex-Stufe + Sachverhaltstrennung | nach P0 |
| P3 | KI-Stufe + Modellzeile „Fristen“ + Validierung | nach P0 |
| P4 | Rechtswissen-Adapter über `KeywordSearch`/`RelevanceSearch` | nach P0 |
| P5 | Regelkatalog (§ 60 BHO) + Evaluator | nach P0 |
| P6 Anschluss | `JobType`, Freigabe je Dokument, `DocumentContent`, Provider-Registrierung, Beobachter | nach P0 |
| UI | Extraktionsansicht (Strang Extraktionsansicht, nur App), gegen Beispieldaten | nach #1279 |

## Offene Punkte
- O1: erledigt — Wortlaut Nr. 6/8 VO/VW-RiB belegt (23.11.2026).
- O2: entschieden — Abschluss nur durch ausdrückliche Bestätigung des Benutzers.
- O3: entschieden — frühere Erlasse in denselben Wissensquellen, über Metadaten.
- O4: entschieden — neues, abhängigkeitsfreies Modul `nlp-lexicon` mit den Wortlisten für Modalität und Verneinung;
  Core und `nlp-parser` hängen davon ab, nicht voneinander (P1c).

## Nachtrag 03.12.2026: annotierter Export

Angelo (03.12.2026): Das Ergebnis der Extraktion soll sich aus der E-Akte als dasselbe PDF mit Kommentaren und
Unterstreichungen exportieren lassen; Schlagworte wie „durchlaufende Gelder“ per Textmarker; was sich nicht anbringen
lässt oder offen ist, auf einer Analyseseite am Ende; gescannte PDFs ohne Text bekommen nur die Meldung, zuerst die
Texterkennung laufen zu lassen. Der Knopf funktioniert immer (er startet die Analyse selbst, als Auftrag); der
Rechtsklick auf eine Mappe startet einen Auftrag über alle PDFs darin. Die Exporte stehen dort, wo sie bestellt
wurden, nicht unter den Aufträgen.

- **Annotierer** (`document-export`, `PdfAnnotator`): PDFBox-Annotationen statt neu gesetztem PDF, das Original bleibt
  Seite für Seite erhalten. Belegte Angaben werden unterstrichen (grün ausdrücklich, orange abgeleitet, rot
  Widerspruch) und tragen den Kommentar „Bezeichnung: Wert (Stand)“; Schlagworte bekommen einen Textmarker (gelb,
  verneinte grau). Die Analyseseite am Ende nennt alle Angaben mit Sprung zur Stelle, die Angaben ohne Textstelle, die
  offenen Punkte, die Schlagworte und die Hinweise. Ein PDF ohne Text, mit Kennwort oder verschlüsselt wird nicht
  verändert; ein signiertes PDF bekommt den Hinweis, dass die Kopie die Signatur nicht mehr trägt. Die Fundstelle
  sucht `PassageLocator` (aus der Anzeige verschoben), die Lage auf der Seite liefert `PdfPageText` (ebenfalls aus der
  Anzeige verschoben): Anzeige und Export markieren dieselbe Stelle.
- **Schlagworte** (`DeadlineKeywords`): dieselben Begriffe und dieselbe Verneinungsprüfung wie die Regex-Stufe
  (`IdentifierExtractor`), keine zweite Wortliste.
- **Abbildung** (`AnnotationPlan`): `DocumentAnalysis` → Auftrag an den Annotierer. Nicht gefundene Felder,
  Widersprüche und von der KI genannte Werte ohne bestätigte Fundstelle stehen unter den offenen Punkten.
- **Auftrag** (`AnnotatedExports`): ein interaktiver Auftrag `DOCUMENT_ANALYSIS` je Bestellung (kein neuer Auftragstyp,
  keine neuen gespeicherten Felder). Er analysiert jedes Dokument, sofern kein fertiges Ergebnis vorliegt, und schreibt
  die Kopie „<Name> (annotiert).pdf“ in einen eigenen Ordner je Lauf (Zeit und Titel, bei gleichem Namen mit
  Nummer); ein Lauf über eine Mappe schreibt dazu
  „Zusammenfassung.pdf“ und lässt Dokumente ohne Befund aus. Die Freigabe je Dokument (ADR 0028) gilt unverändert. Die
  Läufe meldet der Dienst per Beobachter (ADR 0027); frühere Läufe liest er aus ihren Ordnern wieder ein.
- **Mehrfach vorkommende Auszüge**: Steht der Auszug einer Fundstelle mehrfach im Dokument, zählt `AnnotationPlan`
  aus dem Text der Analyse und dem Zeichenbereich der Fundstelle, die wievielte Stelle gemeint ist; der Annotierer
  unterstreicht genau diese, wenn das PDF den Auszug genauso oft führt. Sonst steht die Angabe ohne Unterstreichung
  auf der Analyseseite mit dem Satz, dass die Stelle nicht eindeutig ist. Geraten wird nie: Eine Unterstreichung an
  einer verneinten Wiederholung wäre ein falscher Beleg.
- **Stand je Dokument**: Auch der Lauf über eine Mappe liest jedes Dokument wie die Analyse eines einzelnen (Mappe,
  dann Inhalt); die Kennung trägt das ETag von unmittelbar vor dem Lesen, nicht das der Auflistung der Mappe.
- **E-Akte** (`EakteBrowser`, `EakteExports`, `EakteExportsView`): Knopf rechtsbündig in der Leiste mit der Lupe,
  Rechtsklick im Baum (Mappe: alle PDFs und Word-Dokumente samt Untermappen und Anlagen der E-Mails; E-Mail: ihre
  Anlagen dieser Art; E-Mails selbst werden nicht analysiert), Sicht „Exporte“ neben Vorschau, Extraktion und Text
  mit Stand je Lauf, Ergebnis je Dokument, Öffnen, Speichern unter, Ordner öffnen und Abbrechen.
- **Word-Dokumente** (`document-export`, `DocxAnnotator`; Angelo, 03.12.2026: „In einem Word-Dokument könnte man zum
  Beispiel auch Kommentare machen“): dieselbe Bedienung, derselbe Auftrag, die Kopie bleibt ein `.docx`. Jede belegte
  Angabe bekommt einen Word-Kommentar „Bezeichnung: Wert (Stand)“ genau über ihrer Textstelle und ist in der Farbe
  ihres Stands unterstrichen; Schlagworte sind hervorgehoben (gelb, verneinte hellgrau); die Analyse steht am Ende auf
  einer neuen Seite und springt per Textmarke zur Stelle. Eine Stelle mitten in einem Lauf teilt den Lauf, seine
  Formatierung bleibt; eine Unterstreichung oder Hervorhebung, die das Original schon hat, wird nicht ersetzt; die
  Kopie trägt keine Änderungsmarken. Gelesen wird der Fließtext samt Tabellen und Inhaltssteuerelementen, nicht Kopf-
  und Fußzeilen, Fußnoten und Textfelder. Die Wahl unter mehreren gleichen Auszügen und die Texte kommen aus derselben
  Quelle wie beim PDF.
- **Was es ist, sagt der Inhalt**: PDF, `.docx`, mit Kennwort verschlüsseltes Word-Dokument oder altes `.doc` erkennt
  der Auftrag am Inhalt, nicht am Namen. Ein verschlüsseltes Dokument wird nicht verändert. Ein altes `.doc` wird
  nicht übergangen, sondern mit dem Ergebnis „nicht unterstützt“ und dem Hinweis gemeldet, es als `.docx` zu
  speichern. Die E-Akte liefert dem Auftrag nur PDFs und Word-Dokumente (Endung, ohne Endung der Medientyp); andere
  Arten von Dateien stehen nicht im Ergebnis. E-Mails selbst bekommen keine Annotationen.
- **Offene Punkte sind die Liste „Was fehlt“** (nach Paket 4d): Die Analyseseite leitet die offenen Punkte nicht mehr
  selbst aus den Feldern ab. `AnnotationPlan.of(title, analysis, text, review)` übernimmt die offenen Einträge des
  Prüfergebnisses (`DeadlineReview`), erst die des Dokuments, dann je Sachverhalt mit dessen Namen davor, mit denselben
  Sätzen wie in der Extraktionsansicht. Der Auftrag prüft dafür frisch (`DeadlineReviews.review`), wie die Ansicht
  beim Öffnen. Ein Hinweis der Analyse, der schon als offener Punkt dasteht (`DeadlineReviewer.listed`), erscheint
  nicht noch einmal unter den Hinweisen. Scheitert die Prüfung, scheitert der Export dieses Dokuments mit dem Grund;
  eine Kopie ohne die offenen Punkte wäre irreführend.
- **Befund und Aufforderung** (UX-Manager, 03.12.2026): Ein Eintrag der Liste hat zwei Teile, den Befund als
  sachlichen Satz ohne Anrede (`WhatIsMissing.Entry.sentence`) und, wo der Benutzer etwas tun soll, die Aufforderung
  als eigenen Satz (`request`, etwa „Lege die Genehmigung ab.“). Extraktionsansicht und Chat zeigen beide
  (`full()`), der annotierte Export nur den Befund: Die Kopie geht an jemanden, dem die Anrede nicht gilt. Es bleibt
  eine Quelle der Sätze.
- **Der Satz zur KI-Freigabe nennt die Ablage** („Die E-Akte ist für die KI nicht freigegeben.“): Freigegeben wird die
  ganze Ablage, nicht das Dokument. Den Namen liefert die angeschlossene Ablage (`DocumentContent.name`), die
  Fristprüfung setzt ihn in den Satz; Ansicht und Export zeigen so denselben. Ohne Namen bleibt der Satz „für dieses
  Dokument“.
- **Anzeigewerte** (`ShownValues`): Buch, Kategorie und Datum stehen in Ansicht, Export und den Sätzen der
  Fristprüfung mit dem Wort für Menschen („Verwahrung“, „durchlaufende Gelder“, TT.MM.JJJJ), nie mit der
  gespeicherten Kennung. Der Name einer Kategorie kommt aus dem Regelkatalog (`PublicDeadlineRules.categoryName`).

## Nachtrag 03.12.2026: Regelauswertung und Liste „Was fehlt“ (Paket 4a)

Grundlage: Review der Extraktion (Befunde A1 bis A6, D3) und das Urteil des Architekten zu Paket 4. Nur Core; die
Oberfläche des Prüfpfads ist Paket 4d.

- **Verdrahtung**: `DeadlineAnalysisService` ruft nach den drei Stufen im selben Auftrag `DOCUMENT_ANALYSIS`
  (Phase „Regeln prüfen“) `DeadlineReviews.refresh`. Kein neuer Auftragstyp, keine neuen Felder am Auftrag.
- **Eine Stelle**: `DeadlineReviewer` ruft je Sachverhalt einmal `DeadlineRuleEvaluator` mit den belegten Fakten, den
  bestätigten Benutzerangaben und dem Abschluss und baut daraus `DeadlineReview` (Einordnung, was für das Dokument
  fehlt, je Sachverhalt Prüfergebnis, alle Kandidaten und die Liste `WhatIsMissing`). Deterministisch, ohne
  Seiteneffekte; gesucht und gespeichert wird dort nichts.
- **Liste „Was fehlt“** (`WhatIsMissing`): Eintrag mit Art (Angabe fehlt, Unterlage fehlt, Nachweis fehlt, Widerspruch,
  KI nicht gelaufen, Rechtsquellen leer), Satz, Fundstelle und genau einer Abhilfe (Eingabe, Unterlage, Freigabe,
  Einrichten, Stelle prüfen); erledigte Einträge mit Herkunft („Angabe von dir“, „liegt vor: …“). Die Sätze sind ein
  Vorschlag nach den Textregeln des UX-Managers und werden dort festgelegt.
- **D3**: `DeadlineRuleEvaluator.Result.candidates` enthält alle Ausnahmen, belegte und offene; neben einer
  nachgewiesenen Ausnahme fällt keine weg. A6 ohne eigene Erkennung: Eine Fristsetzung durch einen anderen Aussteller
  als das BMF bleibt ein offener Kandidat („Wirksam ist sie nur mit dessen Genehmigung“).
- **Benutzerangaben** (`UserInput`, Herkunft `ExtractionOrigin.USER`): Entstehungsjahr und Buch je Sachverhalt,
  Einordnung je Dokument. Schlüssel (Ablage, Dokument, Sachverhalt, Angabe) ohne ETag; eine neue Analyse verwirft sie
  nicht, zu einer anderen Fassung stehen sie als „zu bestätigen“ und zählen nicht. Das Entstehungsjahr kommt nie aus dem
  Erlassdatum.
- **Kennung des Sachverhalts** (`MatterKeys`): aus den normalisierten Kennzeichen (Bewirtschafternummer mit Objektkonto,
  sonst Buchungsstelle, sonst Haushaltsstelle). Befund am Code: `AnalysisSection.matterId` zählt die Sachverhalte der
  Reihe nach (`sachverhalt-1` …) und übersteht eine geänderte Zerlegung nicht; nur ohne belegtes Kennzeichen wird sie
  mit Vorsatz `pos:` verwendet.
- **Abschluss**: `DeadlineReviews.close` nur, wenn für Dokument und Sachverhalt nichts mehr offen ist; gilt nur für
  Dokumentstand, Katalogversion und Wissensstand. Ein abweichender Abschluss bleibt gespeichert und heißt veraltet.
- **Speicher-Port** `DeadlineReviewStore` mit `InMemoryDeadlineReviewStore`; die dauerhafte Ablage folgt mit 4c.
- **Rechtswissen**: bis 4b1 ist keine Quelle als Rechtsquelle markierbar; der Harvester gibt `NOT_CONFIGURED`, die
  Liste nennt das, und eine Standardfrist bleibt vorläufig.
- **Annotierter Export**: blieb in 4a unverändert (`AnnotationPlan.of(title, analysis, text)` mit der bisherigen
  Ableitung). Der Export ist heute schon sichtbar; mit der Liste stünden darin Punkte, die erst mit 4b1 (Rechtsquelle
  markieren) und 4d (Angaben eingeben) erledigt werden können, und Kandidaten aus einer Extraktion ohne Verneinung am
  Satz. Der Umbau auf die Liste kam als eigener PR nach 4d (siehe Nachtrag „annotierter Export“).
- **Fehler der Prüfung**: Wirft die Regelauswertung, bleibt die Analyse abgeschlossen; das Log nennt nur Quelle und
  Ausnahmeklasse.
- **Meldung**: `DeadlineReviews.observe`, nur bei geändertem Ergebnis (ADR 0027).

## Nachtrag 03.12.2026: Rechtsquelle markieren, Treffer in die Auswertung (Paket 4b1)

- **Markierung**: `SourceSettingsConfig.legalSource`, in der Datei `legal-source: true` (Standard aus, dann keine
  Zeile). In Einstellungen › Wissensquellen als Zeile „Rechtsquelle Ja/Nein“ wie „Im Wissensbaum anzeigen“ und „In
  globale Suche einbeziehen“. Rechtsquellen bleiben normale Wissensquellen ohne eigenen Index.
- **Suche**: `DeadlineReviews` fragt je Sachverhalt `SearchLegalKnowledge` (vorhandene Stichwortsuche, nur markierte
  Quellen) mit den normalisierten Kennzeichen (Bewirtschafternummer, Objektkonto, Buchungsstelle, Haushaltsstelle) und
  dem Buch, höchstens fünf Treffer. Ohne Kennzeichen wird nicht gesucht. Grenze: Die Stichwortsuche verknüpft Wörter
  mit ODER; gesucht wird darum nur die zusammengeschriebene Ziffernfolge. Eine Rechtsquelle, die das Kennzeichen mit
  Leerzeichen schreibt („9099 0000 11“), wird so nicht gefunden; einzelne Ziffernblöcke als Suchwörter brächten fast
  jedes Dokument als Treffer. Der Evaluator sucht nie selbst; die Treffer
  kommen über `Request.legalHits`.
- **Treffer**: immer ein offener Kandidat (`rechtsquelle:<Quelle>/<Dokument>`, alle drei Merkmale offen), nie ein
  Beleg. In der Liste „Was fehlt“: „Die Rechtsquelle „…“ nennt Kennzeichen dieses Sachverhalts. Prüfe, ob sie eine
  Ausnahme regelt.“ Solange er offen ist, geht kein Abschluss; erledigen lässt er sich erst mit dem bestätigten
  Steckbrief aus 4b2.
- **Vollständigkeit**: `LegalKnowledgeRepository.find` sagt, ob die Suche alle markierten Quellen ganz durchsucht hat.
  Laden Quellen noch, antworten sie nicht oder sind ihre Seiten nicht durchsuchbar, steht beim Sachverhalt „Die Suche
  in den Rechtsquellen ist nicht vollständig …“, und es geht kein Abschluss; ein leeres Ergebnis heißt dann nicht
  „nichts gefunden“.
- **Wissensstand**: je markierter Quelle Seitenzahl und ein Prüfwert über Seiten-ID und Inhalt jeder Seite. Kommt eine
  Quelle oder Seite hinzu oder ändert sich eine, ist ein Abschluss veraltet.

## Nachtrag 03.12.2026: dauerhafte Ablage der Fristprüfung (Paket 4c)

- **Ort**: `StoredDeadlineReviews` in der vorhandenen Anreicherungsablage (`EnrichmentStore`), kein PostgreSQL.
  Schlüssel `fristpruefung:<Ablage>` und Kennung des Dokuments; die Einträge berühren keine Seite einer Wissensquelle.
- **Inhalt**: `deadline-inputs` (Benutzerangaben und Abschlüsse, ohne ETag) und `deadline-analysis` (fertiges
  Analyseergebnis, Revision = ETag; eine neue Fassung ersetzt die alte).
- **Prüfergebnis**: wird nicht zurückgelesen, sondern aus Analyse, Angaben und Abschluss neu berechnet. Es ist
  deterministisch, und Prüfergebnisse erzeugt nur der Evaluator (ArchUnit). Damit gilt nach dem Neustart dasselbe
  Ergebnis wie vorher.
- **Verfall**: Ein anderes ETag ist ein anderes Dokument (Angaben „zu bestätigen“, Abschluss veraltet). Katalogversion
  und Wissensstand machen einen Abschluss veraltet. Eine Stufe in anderer Version als die gespeicherte macht das
  Ergebnis veraltet: Hinweis `OUTDATED` und Eintrag „Bitte analysiere das Dokument neu“, nie still weitergeführt.
- **KI-Freigabe** (ADR 0028): Ein gespeichertes Ergebnis mit Angaben der KI wird nur gezeigt, solange das Dokument
  freigegeben ist. Ein Entzug (`DeadlineAnalysisService.withdraw`) löscht auch die gespeicherten Ergebnisse der Ablage;
  Angaben und Abschlüsse des Benutzers bleiben.
- **Format**: JSON-Baum mit Schema-Angabe (`deadline-inputs/v1`, `deadline-analysis/v1`), nie gebundene Records.
  Unbekannte Felder werden überlesen, eine unlesbare Angabe fällt allein weg, ein unlesbarer Eintrag gilt als nicht
  vorhanden (#1737). Inhalte der Dokumente kommen nie ins Log, nur Ablage und Ausnahmeklasse.
- **Steckbriefe** (Paket 4b2, Nachtrag 03.12.): `StoredDeadlineReviews` ist auch `LegalSourceProfiles`. Schlüssel
  `fristpruefung-steckbrief:<Rechtsquelle>` und Seiten-ID, Eintrag `legal-source-profile` mit Schema
  `legal-source-profile/v1`: Fassung (leer = jede Fassung), Art, Aussteller, Datum, Geschäftszeichen, Gültigkeit (ISO,
  fehlend = unbekannt), Kennzeichen als Ziffern, Bestätigt von und am. Eine unbekannte Art gilt als unbekannt, ein
  unlesbares Datum als nicht angegeben.
