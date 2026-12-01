# ADR 0019: Begriffsindex und Begriffsbeziehungen

- Status: **Angenommen, Begriffsindex und Beziehungen umgesetzt** (Strang B, 19.10.2026; Festlegung von Angelo, 19.10. 00:33).
  Ergänzt [ADR 0003](0003-lucene-cache.md) (Lucene-Cache) und [ADR 0014](0014-abgleich-berechtigung-suche-getrennt.md)
  Punkt 4 (Rechte je Seite).
- Umgesetzt (#119): Prozessor `terms`, Begriffsdokumente in `LuceneEnrichmentStore`, `TermQueries`
  (`harvester.terms()`), `PageTerms.read` für die Leseansicht, REST `GET /api/v1/terms`,
  `GET /api/v1/terms/occurrences`, `GET /api/v1/terms/snippet`.
- Umgesetzt (#120): `TermRelations` (`harvester.termRelations()`), `FileTermRelationStore` unter
  `<dataDirectory>/term-relations` (Server: `space-harvester.term-relations.directory`), REST
  `/api/v1/term-relations` (Punkt 5 und 7); Regelvorschläge aus Ausschreibungen `AcronymRelationRule`
  (`harvester.acronymRelationRule()`, `POST /api/v1/term-relations/rules/acronyms?sourceId=`).
- Umgesetzt (#122, Stufe 1): KI-Akronymauflösung `AcronymResolution` (Punkt 8).
- Bezüge: #119, #120, #122, #336, #339 (Oberfläche, Strang L); `AcronymProcessor`, `EntityProcessor`, `PageAcronyms`.

## Kontext

Space Harvester soll Akronyme und Bezeichner (Nomen, Nominalgruppen, Kennungen) über alle Quellen zeigen: global im
Hauptbereich „Begriffe“ (Akronyme | Bezeichner | Beziehungen | Fachglossar) und je Seite im Reiter „Begriffe“ der
Leseansicht. Erkannt wurde bisher je Seite in `acronyms` (Version 2, bis 5 000 Fundstellen) und `entities` (nur erste
Fundstelle, 500 Begriffe); beide Ergebnisse liegen als gespeichertes JSON in der Anreicherungsablage, nicht als
durchsuchbare Felder. Eine globale Sicht ginge so nur über einen Lauf über alle Seiten je Anfrage.

Angelo hat festgelegt: ein gemeinsamer Lucene-Index, der vorhandene `LuceneEnrichmentStore` wird erweitert, keine vier
physischen Indizes und keine zweite Begriffsdatenbank; Begriffe werden einmal je Seite beim Herunterladen oder
Aktualisieren ermittelt und mit Seiten-ID, Quell-ID, Revision, Prozessorversion und Fundstellen indexiert; der globale
Bereich aggregiert über alle berechtigten Seiten, die Leseansicht zeigt nur die aktuelle Seite. Manuelle Zuordnungen
und Sperrlisten überleben einen Neuaufbau des Caches.

## Entscheidung

1. **Ein Prozessor `terms` (Version 1) als einziger Eingang des Index.** Er sammelt Akronyme nach den Regeln von
   `AcronymProcessor` über den ganzen Text und die Begriffe aller Nominalgruppen deutscher Sätze wie `EntityProcessor`,
   gruppiert nach Art (`noun`, `acronym`, `identifier`) und Suchwert, mit **jeder** Fundstelle (Anfang, Ende in
   UTF-16 im projizierten Text). Dieselbe Stelle zählt einmal: Hat der Akronymprozessor sie, entfällt die gleich
   beginnende Nominalgruppe der Art `acronym`. Zwei echte Vorkommen bleiben zwei. `acronyms` und `entities` bleiben
   unverändert, damit `view=extended`, die Akronymmarkierung der Leseansicht (#115) und andere Verbraucher nichts
   umstellen müssen. Kosten: die deutsche Satzanalyse läuft zweimal je Seite; das ist lokal, deterministisch und ohne
   Netz.
2. **Suchwert statt Grundform.** `TermText.normalize`: NFC, Kleinbuchstaben, Leerraum zusammengefasst. Kein
   Lemmatisieren, kein Umlaut- oder Bindestrich-Falten: `Beleg` und `Belege` bleiben zwei Begriffe; Gleichsetzungen
   sind Beziehungen (#120), nie Indexfakten.
3. **Abgeleitete Begriffsdokumente in derselben Ablage**, nach dem Vorbild der Vektordokumente (#89): eines je Seite,
   Art und Suchwert, mit allen Fundstellen gepackt (je acht Bytes) und den Feldern Quelle, Art, Suchwert, Wörter des
   Suchwerts, Prozessorversion und Sortierschlüssel (`Suchwert U+0000 Art U+0000 Quelle U+0000 Seite`, als DocValues
   sortiert). Ein Dokument je Vorkommen wäre bei großen Seiten um Größenordnungen mehr Dokumente, ohne dass eine
   Abfrage je Vorkommen filtern müsste; die Positionsliste genügt, weil Fundstellen immer zu einer Seite gelesen
   werden. Die Dokumente entstehen und vergehen mit dem `terms`-Ergebnis: Neuberechnung ersetzt sie im selben
   Schreibvorgang, ein fehlgeschlagenes Ergebnis hinterlässt keine, Entfernen der Seite oder Quelle löscht sie.
   `find(PageKey)` sieht sie nie. Das Schema bleibt `enrichment-store/v2`: Ein vorhandener Index hat nur noch keine
   `terms`-Ergebnisse, und die berechnet der nächste Abgleich (`EnrichmentsAfterSync`) oder Abruf aus den gecachten
   Snapshots, ohne Confluence erneut zu fragen; Embeddings und andere Ergebnisse bleiben unberührt.
4. **Abfragen über `TermQueries`, Rechte wie die Suche.** Die Quellen bestimmt `metadata` auf Quelle oder Space wie
   `SearchScope` (mit `sourceId` 403, global still beschnitten). Danach zählt jede Seite nur, wenn sie im Cache liegt,
   der Aufrufer ihren Inhalt lesen darf (`AccessGuard.canRead`: Korpusfreigabe bei technischen Clients, Prüfung bei
   der Quelle bei delegierter Anmeldung) und ihr Ergebnis zur aktuellen Revision und Prozessorversion gehört. Zähler,
   Schreibweisen und Ausschreibungen entstehen nur aus sichtbaren Seiten; Cursor nennen nur Schlüssel, die der
   Aufrufer gesehen hat. Die Begriffsliste ist alphabetisch nach Suchwert, dann Art, und endet an einer
   Begriffsgrenze; nach 50 000 gelesenen Einträgen kommt der Rest im nächsten Stapel. Snippets entstehen nur auf Abruf
   aus dem gecachten Text und nur, wenn dessen `inputSha256` noch der des Eintrags ist; gespeichert wird kein Kontext.
   `spaceKey` filtert über die Kopfdaten des Caches, nicht im Index.
5. **Begriffsbeziehungen (#120) sind Nutzerdaten, kein Cache.** Bestätigte und manuelle Beziehungen sowie Sperren
   (`REJECTED`) liegen unter `<dataDirectory>/term-relations/` als Dateien (atomar ersetzt, mit Änderungsprotokoll),
   außerhalb von `<dataDirectory>/cache/`. Ein Neuaufbau oder Löschen des Caches berührt sie nicht; der Core bleibt
   bei Lucene und Dateien, ohne Datenbank. Herkunft (`MANUAL`, `RULE`, `AI`) und Prüfstatus (`PROPOSED`,
   `CONFIRMED`, `REJECTED`) sind getrennte Felder; Vorschläge aus #122 und #336 ersetzen nur unbestätigte Vorschläge
   ihrer eigenen Herkunft.
6. **Leseansicht und globale Sicht teilen den Datensatz.** `PageTerms.read(key, views, text)` liest dasselbe
   `terms`-Ergebnis für genau den angezeigten Text wie `PageAcronyms.read` und meldet `CURRENT`, `STALE`, `FAILED`
   oder `MISSING`. Positionen der globalen Fundstellen und der Leseansicht sind dieselben.
7. **Regeln der Beziehungen (#120).** Arten: `abbreviation` (gerichtet, Kurzform → Langform), `synonym`, `variant`
   (Schreibvariante), `related` (fachlich verwandt). Identität ist der Schlüssel aus normalisierten Endpunkten, Art und
   Geltungsbereich (global, Quelle oder Space); ungerichtete Arten ohne Reihenfolge. Eine Sperre gilt genau für
   diesen Schlüssel, nie für andere Bedeutungen derselben Abkürzung.
   - Manuell angelegt heißt `MANUAL` und `CONFIRMED`; Bestätigen ändert nur den Status, nie die Herkunft.
   - Ablehnen ist dauerhaft; Entfernen eines automatischen Eintrags lehnt ihn ab, damit der nächste Lauf ihn nicht
     wiederbringt; nur manuelle verschwinden ganz. Wiederherstellen macht aus der Sperre wieder einen Vorschlag
     (automatisch) oder eine bestätigte Beziehung (manuell). Jede Änderung trägt eine Revision; eine veraltete
     Revision ergibt 409.
   - Ein Vorschlagslauf (`propose`, für #122 und #336) gleicht in einem Schritt ab: neue Schlüssel werden
     `PROPOSED`, eigene Vorschläge bekommen neue Belege, abgelehnte und fremde Schlüssel bleiben unberührt, eigene
     unbestätigte, die er nicht mehr nennt, entfallen, eigene bestätigte werden nur als `evidenceStale` markiert.
     Unverändert belegte werden nicht neu geschrieben, damit ein Lauf je Abgleich weder Revisionen noch Protokoll
     aufbläht.
   - Die Akronym-Regel (`AcronymRelationRule`) startet der Core nach jeder Anreicherung einer Quelle selbst, als
     letzten Schritt des Auftrags `ENRICHMENT` (Phase „Folgeschritte“, nicht nach einem Abbruch); die App braucht
     dafür keinen Knopf. Der REST-Aufruf `POST …/rules/acronyms` bleibt für den Anstoß von Hand.
   - Lesen: Quelle oder Space braucht `metadata`; Belege zählen nur von Seiten mit Inhaltsrecht; ein automatischer
     Vorschlag ohne lesbaren Beleg ist verborgen, weil er aus deren Inhalt stammt. Ändern braucht `sync` auf den
     Geltungsbereich, global auf jede Quelle. Verborgenes gilt als unbekannt (404).
   - Suche darf über bestätigte Beziehungen außer `related` ausweiten (`expansions`), nie transitiv; ob die Suche das
     nutzt, entscheidet ADR 0013/0017.
8. **KI-Akronymauflösung (#122, Stufe 1).** `AcronymResolution` (`harvester.acronymResolution()`,
   `POST /api/v1/term-relations/refresh?sourceId=` → 202, Stand unter `…/refresh-jobs/{jobId}`) ist ein Vorschlagslauf
   je Quelle als Auftrag `ENRICHMENT` ohne Space (Phase „KI-Akronymauflösung“), kein eigener Auftragstyp.
   - Je Akronym höchstens 6 Fundstellen (2 je Seite) mit 160 Zeichen Kontext, nur aktuelle Seiten und nur aus dem Text
     mit passendem `inputSha256`; höchstens 200 Akronyme je Lauf (die mit den meisten Seiten), 20 je Anfrage. Akronyme
     über dem Budget behalten ihre Vorschläge.
   - Modell über den Port `AcronymExpansionModel`, umgesetzt mit `ChatAcronymExpansionModel` über
     `RemoteAi.acronymExpansions()` (Chat-Modell der wirksamen Konfiguration, eigene Frist 90 s). Version =
     Verfahren, Modell und Fingerabdruck der `base-url`, nie die Adresse. Ohne Modell `ai-unavailable` (503), ohne
     Freigabe der Quelle in `external-processing-sources` `external-processing-not-allowed` (409). Die Freigabe gilt
     bei Ausführung, nicht beim Einreihen: Sie wird vor jeder Anfrage erneut geprüft, und fällt sie oder das Modell
     während des Laufs weg, scheitert der Auftrag mit `ai-unavailable` ohne Abgleich (#425).
   - Die Antwort ist nicht vertrauenswürdig: Eine Ausschreibung zählt nur, wenn sie wörtlich in einer der genannten
     Fundstellen dieses Akronyms steht; Länge, Zeichen und Anzahl je Akronym sind begrenzt. Verschiedene Bedeutungen
     sind getrennte Vorschläge. Ergebnis nur `ai`/`proposed` über `propose`; Regel-, manuelle und bestätigte
     Beziehungen desselben Schlüssels haben Vorrang, Abgelehnte kommen nie wieder.
   - Scheitert eine Anfrage oder bricht der Auftrag ab, wird nichts abgeglichen. Ins Log kommen nur Quelle, Anzahlen
     und Ausnahmeklassen.
   - Ergebnis-Cache `ai-cache.json` neben der Beziehungsablage (Schema `term-relations-ai-cache/v1`): je Akronym ein
     SHA-256 über Verfahren, Quelle, Modellversion, Akronym und Lage samt Texthash der Fundstellen, dazu nur die Kennungen der
     Beziehungen aus der Antwort. Ein unveränderter Stand geht nicht noch einmal an das Modell. Keine Begriffe, kein
     Text, keine Antworten. Geschrieben erst nach dem Abgleich, atomar ersetzt (#430); scheitert das Schreiben, gilt der
     Lauf trotzdem. Eine unlesbare Antwort wird nicht gemerkt: Die Akronyme ihres Batches behalten ihre Vorschläge und werden beim
     nächsten Lauf erneut gefragt. Seit der Quelle im Fingerabdruck wird jedes Akronym einmal neu gefragt.
   - Läufe derselben Quelle gehen nacheinander; ein Akronym ohne lesbare Fundstelle wird nicht gefragt und behält seine
     Vorschläge. `…/refresh-jobs/{jobId}` kennt nur Aufträge der Akronymauflösung, und zwar
     seit dem letzten Start; ältere, abgeschlossene Läufe sind dort danach unbekannt (404).
   - Eine kaputte, unlesbare oder fremde Cache-Datei (anderes Schema, unerwartete Werte) wird verworfen: Der Start
     scheitert nicht, der Cache beginnt leer, der nächste Lauf fragt das Modell und schreibt die Datei neu. Ins Log
     kommt nur die Ausnahmeklasse. Ein neues Verfahren (`PROMPT_VERSION`) oder Modell ändert jeden Fingerabdruck und
     macht alte Einträge damit wirkungslos.
9. **Fachglossar (#122 Stufe 2)**: eigene Nutzerdaten (`application.glossary`), kein Index und kein zweiter
   Beziehungsspeicher. Ein Eintrag ist ein Begriff in einem Geltungsbereich (global, Quelle, Space; Kennung aus Suchwert
   und Geltungsbereich, darum keine Dubletten) mit Herkunft `manual`/`ai` getrennt vom Prüfstatus
   `proposed`/`confirmed`/`rejected`, Belegen als Fundstellen, `evidenceStale`, optionaler Erläuterung des Bearbeiters,
   Modell- und Promptfassung des Laufs, Zeitstempeln, Revision und Protokoll. Ablage `glossary/v1` unter
   `<dataDirectory>/glossary` (Server `space-harvester.glossary.directory`, Standard `data/glossary`), außerhalb des
   Caches, atomar ersetzt. REST unter `/api/v1/glossary`.
   - „Fachbegriffe ermitteln“ (`GlossaryClassification`, `POST /api/v1/glossary/classify?sourceId=&spaceKey=`) läuft
     nur auf ausdrücklichen Wunsch, nie beim Start, Abgleich, bei der Anreicherung oder beim Öffnen eines Reiters. Je
     Quelle ein abbrechbarer eigener Auftrag `GLOSSARY` (eingeplant wie ein Folgeauftrag, eigener Eintrag in der
     Auftragsliste der App mit Fortschritt in der Statusleiste; das Fenster bleibt bedienbar); ohne `sourceId` alle
     freigegebenen Quellen. Kandidaten sind Bezeichner und
     Akronyme des Begriffsindex im Umfang (aktuelle Revision, keine nachgeladenen Seiten), je Kandidat bis zu drei
     Fundstellen von verschiedenen Seiten mit 160 Zeichen Kontext. Das Chat-Modell (dasselbe wie für #122) wählt nur
     aus; Begriffe außerhalb der Anfrage fallen weg, Erläuterungen schreibt es keine. Budget je Lauf: 300 Kandidaten,
     600 000 Zeichen Eingabe; der Rest behält seinen Stand. Unveränderte Kandidaten beantwortet ein Ergebnis-Cache im
     Speicher.
   - Schutzregeln: Manuelle, bestätigte und abgelehnte Einträge gehen nicht an das Modell und ändert kein Lauf; eine
     Ablehnung hängt an Begriff und Geltungsbereich, gilt also über Neustarts und Modellwechsel. Nur ungeprüfte
     KI-Vorschläge ersetzt oder entfernt ein Lauf; ein bestätigter KI-Eintrag, den der Begriffsindex nicht mehr kennt,
     wird nur `evidenceStale`. Neue Vorschläge legt der Lauf nach jeder beantworteten Anfrage sofort an
     (`Glossary.proposeSome`, Teilergebnisse); entfernt oder als veraltet markiert wird erst im Abgleich nach der
     letzten Antwort. Abbruch, Modellfehler oder Sperre der Quelle lassen die bisherigen Einträge unverändert, die
     schon vorgeschlagenen bleiben. Jede Änderung meldet `Glossary.subscribe` (Beobachter), die App lädt das
     Fachglossar daraufhin neu. Ablehnungen lassen sich aufheben (`restore`). Das Glossar
     weitet keine Suche aus.
10. Synonymerkennung (#336) auf Knopfdruck, `Harvester.synonymDiscovery()` → `SynonymDiscovery`, REST
   `POST /api/v1/term-relations/refresh` mit `kind=synonyms` (`sourceId=*` alle Quellen, sonst die Quelle, mit
   `spaceKey` der Space; `maxJudgedPairs` je Lauf), in der App der Knopf „Synonyme vorschlagen“ im
   Synonym-Reiter. Nie beim Start, Suchen oder Öffnen einer Seite.
   - Nicht mehr nur auf Klick (SY1, Angelo 2026-11-17): `SynonymDiscovery.automatic(sourceId)` läuft je Quelle als
     eigener Auftrag `ENRICHMENT` (ohne Besitzer) als Folgeschritt nach der Anreicherung der Quelle
     (`EnrichmentsAfterSync`, neben der Akronymregel) und bei neuer KI-Freigabe einer Seite
     (`PageReleases.subscribe` → `releasesChanged`). Kein Zeitgeber. Höchstens ein wartender Lauf je Quelle; ohne
     Änderung kein Lauf (`SynonymCandidates.state`: SHA-256 über Schlüssel und Eingabe-Hash der Einträge, Freigabe
     und ob ein Embedding-Modell da ist). Ohne Modell oder Freigabe nur Regeln, kein Fehler. Der Abgleich lässt
     Bestätigtes und Abgelehntes stehen und zieht nicht mehr gestützte Vorschläge zurück. Schalter
     `space-harvester.terms.synonyms.automatic`, Standard an. Der Knopf bleibt.
   - Nur von Fachbegriffen aus (K3, Angelo 2026-11-21): `space-harvester.terms.synonyms.glossary-terms-only`,
     Standard aus. An: ein Kandidatenpaar zählt nur, wenn mindestens ein Begriff ein bestätigter Fachbegriff des
     Glossars ist (`Glossary.confirmedTerms`: Status bestätigt, nicht `TECHNISCH`, Geltungsbereich berührt den
     Umfang); diese Begriffe gehen beim Budget `max-terms` vor. Gilt für den automatischen Lauf und ist die
     Vorbelegung im Startdialog, dort je Lauf änderbar (`SynonymDiscovery.Request.glossaryTermsOnly`). Ist der
     Schalter an, gehen die Fachbegriffe in `SynonymCandidates.state` ein; ein neu bestätigter Fachbegriff löst den
     nächsten automatischen Lauf aus.
   - Vektor-Cache (SY2): `SynonymVectorCache`, dauerhaft als `term-relations/synonyms/vectors.json`
     (`FileSynonymVectorCache`), je Modellkennung und SHA-256 der Eingabe ein Vektor mit den Seiten der Eingabe; kein
     Begriff, kein Text. Vektoren aus dem Cache zählen nicht gegen `max-embedded-terms`, das Budget gilt nur für neue;
     bleiben Begriffe ohne Vektor, gilt der Lauf als unvollständig und der nächste Anlass macht weiter. Fällt eine
     Seite aus der KI-Freigabe (ADR 0028), fallen ihre Vektoren und der Stand der Quelle, und der Lauf zieht nicht mehr
     gestützte Vorschläge zurück; „Daten bereinigen“ leert Vektoren und Stand der Quelle. Der Stand je Quelle liegt in
     derselben Datei und übersteht einen Neustart; der Fingerabdruck enthält die Modellkennung, ein Modellwechsel löst
     einen Lauf aus. Nach einem vollständigen Lauf über eine ganze Quelle fallen ihre ungenutzten Vektoren weg
     (geänderte Seiten hinterlassen keine alten); entzieht die Konfiguration einer Quelle die Freigabe, nimmt
     `ReleaseRecomputation.Withdrawal` Vektoren und Stand zurück, außer für Seiten auf der Liste freigegebener Seiten.
   - Drei Stufen, alle begrenzt (`SynonymBudget`, Schlüssel `space-harvester.terms.synonyms.max-terms`,
     `max-embedded-terms`, `max-judged-pairs`, in Dienst und App dieselben; Laufzeit begrenzt `jobs.max-runtime`):
     A `SynonymCandidates` sammelt deterministisch aus dem Begriffsindex Kandidatenpaare (Schreibvarianten über
     Faltung ä→ae, ß→ss, Bindestriche, Groß/Klein → `VARIANT`; Textmuster „X, auch Y genannt“, „X (auch: Y)“ →
     `SYNONYM`; Begriffe mit derselben bestätigten Ausschreibung oder derselben bestätigten Synonymbeziehung in einem
     anderen Umfang → nur Kandidat). Gesammelt wird über das Schlüsselverzeichnis des Index (`TermIndex.eachKey`,
     in Lucene das Begriffsverzeichnis des Sortierfelds je Segment, zusammengeführt); gespeicherte Einträge liest ein
     Lauf nur für Seiten, deren Text er noch nicht kennt (welche Einträge keine Fundstellen haben, merkt er je Seite
     und Eingabe-Hash), und für die ersten vier Einträge der gewählten Begriffe (Angelo 2026-12-01: Hintergrundarbeit
     lastet die CPU nicht aus). Das Ergebnis ist dasselbe wie beim Lesen aller Einträge. B optional, nur mit
     Embedding-Modell und nur für Fundstellen freigegebener
     Quellen: die häufigsten Begriffe (`max-embedded-terms`) werden mit je einem Kontext eingebettet und per
     Zufallshyperebenen-LSH in Eimer sortiert; verglichen wird nur innerhalb eines Eimers (höchstens 200), keine
     vollständige paarweise Prüfung; ab Kosinus 0,80, höchstens drei Nachbarn. Ein solches Paar wird direkt ein
     Synonymvorschlag (`ai:synonyms`, `PROPOSED`): Angelo (2026-11-10) will nur das Embedding-Modell, kein
     Chat-Modell, das Synonyme erzeugt. C ist zuschaltbar (`max-judged-pairs` über 0, Standard 0) und prüft dann
     statt der unmittelbaren Übernahme: je Paar kurze
     Fundstellen (höchstens vier je Begriff, 120 Zeichen, nur freigegebene Quellen) an das Chat-Modell
     (`SynonymJudgmentModel`, `ChatSynonymJudgmentModel` über `RemoteAi.termCompletions()`), Urteil `synonym`,
     `variant`, `related`, `abbreviation`, `different`, `unclear` als JSON mit den Nummern der Belege. Die Antwort ist
     nicht vertrauenswürdig: nur gefragte Paare zählen, nur bekannte Urteile, Belege müssen auf beiden Seiten genannt
     sein; `abbreviation` gehört der Akronymauflösung und wird verworfen, `different`/`unclear` ergeben nichts.
     Regelkandidaten mit festem Typ (A) werden ohne Modell als `rule`/`proposed` abgeglichen; ohne Chat-Prüfung
     gelten Regeln und Embedding-Paare unmittelbar, ohne Embedding-Modell nur die Regeln, die Statuszeile sagt es.
   - Abgleich je Erzeuger: `propose` bekommt seit #336 die Menge der Beziehungsarten, die der Erzeuger liefert, und
     zieht nur Vorschläge gleicher Herkunft, gleichen Umfangs und dieser Arten zurück. Ein Synonymlauf (`ai`,
     {`SYNONYM`, `VARIANT`, `RELATED`}) ändert damit nie Akronymvorschläge (`ai`, {`ABBREVIATION`}), manuelle
     Beziehungen oder Entscheidungen; eine bestätigte oder abgelehnte Beziehung desselben Schlüssels wird nicht erneut
     vorgeschlagen und nicht gefragt. Keine transitive Bildung: jede Beziehung hat eine eigene Fundstelle, Umfänge
     (global, Quelle, Space) bleiben getrennt.
   - Cache `term-relations/synonyms/ai-cache.json` wie bei der Akronymauflösung: je Paar ein SHA-256 über Verfahren,
     Umfang, Modellversion, Begriffe und Fundstellen; ein unveränderter Stand geht nicht noch einmal an das Modell,
     eine unlesbare Antwort wird nicht gemerkt. Scheitert das Modell oder bricht der Auftrag ab, bleibt der Stand des
     letzten Laufs. Ins Log kommen nur Umfang, Anzahlen und Ausnahmeklassen.
   - Suche (#336, Teil 4): `SearchExpansion` in `application.query` macht aus bestätigten `SYNONYM`, `VARIANT` und
     `ABBREVIATION` zusätzliche Anfragen der Schlagwortsuche (`KeywordSearch`), je Quelle im Umfang der Beziehung
     (`TermRelations.expansions(caller, term, sourceId, spaceKey)`: global überall, Quelle in der Quelle und ihren
     Spaces, Space nur bei Suche in genau diesem Space; ohne Quelle nur globale), höchstens drei je Quelle, die ganze
     Anfrage zuerst, dann je Wort eines knappen Suchausdrucks; im Cache wird jede Erweiterung nur in ihrer Quelle
     gesucht. Nie `RELATED`, nie Vorschläge oder Abgelehntes, nicht transitiv; ein Fehler beim Nachschlagen lässt die
     Suche ohne Erweiterung laufen.

10. **Begriffe je Anhang und enthaltener Datei (ADR 0026, AP9b).** `terms` und `acronyms` rechnen auch je Abschnitt
    eines Dokuments (`documents()`), über `DocumentEnrichments` mit dessen Regel für „aktuell“ (Hash des Lesetextes,
    Ansicht `document-text/v1`, Prozessorversion; ein zweiter Lauf rechnet nichts) und nur für OK/PARTIAL. Ihre
    Begriffsdokumente liegen in derselben Ablage, markiert als Dokument, mit `DocumentKey#value()` als undurchsichtigem
    Schlüssel und Anhang, Teil und Abschnitt getrennt gespeichert; sie fallen mit Abschnitt, Teil, Anhang und Prozessor
    weg. `TermIndex.Filter` hat eine Herkunft (`TermOrigin`: `pages` als Vorgabe, `documents`, `all`): Alles, was aus
    Häufigkeiten folgt (Akronymregel, KI-Akronymauflösung, Fachglossar, Synonyme), liest weiter nur Seiten, damit ein
    großer Anhang nichts überschwemmt. `GET /api/v1/terms` und `/terms/occurrences` nehmen `origin`; Vorkommen in
    Dokumenten stehen getrennt (`documentOccurrences`, `documents`), Fundstellen nennen `attachmentId`, `partId` und
    `documentSection` als eigene Felder. Ein Dokument hat die Rechte seiner Seite; sein Stand zählt erst, wenn der Lauf
    über das Dokument durch ist, und ein Ausschnitt entsteht nur aus der am Stand vermerkten Extraktion.

## Grenzen

- Je Seite höchstens 50 000 Fundstellen und 10 000 Begriffe; `count` zählt weiter alles, eine Warnung nennt die
  Kürzung.
- Nominalgruppen nur aus Sätzen, die die Satzanalyse als deutsch erkennt; Akronyme aus jedem Text.
- Akronyme, Kennungen und Ausschreibungen erkennt seit `acronyms` 4 und `terms` 4 (Punkt-Akronyme in Abfragen seit `terms` 5) der `AcronymExtractor` des EAC,
  unverändert übernommen (`enterprise-ai-sources`, mit `AcronymForms`, `TermScanner`, `LongFormMatcher`): gemischte
  Schreibung (`GmbH`, `IoT`), Punkt-Akronyme (`U.S.A.`), Kennungen mit mehr als zwei Ziffern oder Unterstrich als
  eigene Art (Fakt `TECHNICAL_IDENTIFIER_CANDIDATE`, im Begriffsindex `identifier`), keine Akronyme in Versalzeilen,
  Code, Adressen, Linkzielen, Pfaden und Dateinamen, jede unterschiedliche Ausschreibung ein `ACRONYM_DEFINITION`.
  Ausschreibungen stehen nur in Klammern direkt daneben im selben Satz; ohne Klammer bleibt `RSL` →
  `Rückmeldeschlüssel` eine Beziehung aus #120 oder ein Vorschlag aus #122. Gewollt anders: die Schwellen
  (`AcronymSettings`: zehn Buchstaben, Versalzeile ab 60 % und drei Wörtern) sind fest, im EAC einstellbar; der
  Begriffsindex und die Leseansicht zeigen die erste Ausschreibung, die Fakten alle. Die Versionen nennen die
  Satzgrenzen (`4;sentences=opennlp-de`, ohne Satzmodell `splitter`; `terms` mit der ganzen Akronymversion,
  `6;acronyms=4;sentences=…`), ein Wechsel veraltet die Ergebnisse. Bezeichner (`noun`) ab `terms` 6: Ein
  Einzelwort ohne Artikel am Satz- oder Listenanfang zählt nicht, wenn es auf der Seite sonst nie großgeschrieben mitten
  im Satz steht und wie Verb, Partizip oder Adjektiv aussieht (`Erlaubt`, `Angeboten`, `Zentral`) oder nie ein Nomen
  ist (`Siehe`); Vorderglieder mit Ergänzungsstrich (`Bundes- und …`) zählen nicht; ein Genitiv-s (`Haushalts`,
  `Ansatzes`) fällt auf die Grundform, nur wenn diese selbst auf der Seite steht (ohne Wörterbuch wird nichts geraten). Der Begriffsindex sucht Akronyme unter der
  Suchform des EAC (`U.S.A.` und `USA` ein Eintrag `usa`). Weil Fakt-Kennungen positional sind, bleiben beim Sprung geprüfte Akronym-Fakten als veraltete Kopie
  stehen und dieselbe Aussage erscheint daneben ungeprüft unter neuer Kennung.
- Keine KI in Index und Abfragen; das Fachglossar (Punkt 7) nutzt sie auf Knopfdruck oder, nur mit
  `terms.glossary.automatic` (K4, Standard aus), im automatischen Lauf nach der Anreicherung (Nachtrag unten).

## Folgen

- Die App (#339) liest die globale Sicht über `harvester.terms()`, den Reiter je Seite über `PageTerms.read`.
- Eine spätere Änderung des Dokumentaufbaus hebt die Version des Prozessors `terms`; alte Einträge zählen dann nicht
  mehr und werden beim nächsten Lauf ersetzt.

## Nachtrag K4 (21.11.2026): Fachbegriffe automatisch nach der Anreicherung

- Schlüssel `space-harvester.terms.glossary.automatic`, Standard aus, in Server und App gleich gelesen
  (`TermSettings.GLOSSARY_AUTOMATIC`, `ConfigurationParityTest`), je Anlass gelesen, gilt ohne Neustart.
- Ist er an, startet `GlossaryClassification.automatic(sourceId)` nach der Anreicherung einer Quelle, in derselben
  Folgeliste wie Abkürzungsregel, Synonymlauf und Bildbeschreibung (`EnrichmentsAfterSync`). Kein Zeitgeber.
- Nur der automatische Lauf ist ein Hintergrundauftrag (`JobType.BACKGROUND`, Gruppe „Fachbegriffe erkennen“, ein
  Unterauftrag je Space mit analysierten Seiten, Eigentümer `Harvester.OWNER`). Der Knopf „Fachbegriffe ermitteln“
  bleibt ein normaler Auftrag mit Vorrang über denselben Code; ein Klick wird nie nachrangig.
- Die Automatik stößt nie Vorstufen an: Sie läuft über die vorhandenen Aussagenanalysen und nennt fehlende gelb
  (D4.1). Die Modellphase läuft nur über Seiten mit KI-Freigabe; ohne Chat-Modell oder Freigabe bleibt es bei
  Regelvorschlägen, die ausgelassene Phase meldet sich mit Grund, nie als Fehler.
- Ein zweiter Anlass, während für einen Space noch ein Lauf wartet oder läuft, startet für diesen Space nichts
  (`BackgroundJobs.running`). Nach einem Neustart setzen unterbrochene Unteraufträge nur bei eingeschalteter Automatik
  fort.

## Nachtrag (23.11.2026): Geprüfte Glossare übernehmen

- Angelo 23.11.2026: Ein fachlich abgesegnetes Glossar kommt direkt ins Fachglossar. Mitgeliefert ist „Anlage 1
  Glossar – Begriffe des Kassen- und Rechnungswesens“
  (<https://zrb.bund.de/fileadmin/downloads/vorschriften/vv-bho/rds_buchf_zv/Anlage_1_Glossar.pdf>), 146 Begriffe,
  Erläuterungen im Wortlaut der Quelle, als Ressource `geprueft-zrb-vv-bho-anlage-1-glossar.json` neben
  `ApprovedGlossary` (Schema `approved-glossary/v1`). Kein zweites Glossar: `Glossary#adopt` legt die Einträge über
  die vorhandene Logik an.
- Je Begriff ein Eintrag im globalen Geltungsbereich, `MANUAL`, `CONFIRMED`, Einordnung `FACHLICH` durch den
  Menschen (Grund `APPROVED_GLOSSARY`), Urheber `glossary:<id>`. Der Suchbegriff (`term`) lässt grammatische Zusätze
  und Abkürzungen des Wortlauts weg („Annahmebeauftragte (pl.)“ → „Annahmebeauftragte“); Wortlaut, Seite,
  Abkürzungen und weitere Schreibweisen stehen in der Ressource.
- Beim Start, idempotent, mit `space-harvester.terms.glossary.approved` (ohne Schlüssel an, in Server und App gleich
  gelesen, `TermSettings.GLOSSARY_APPROVED`, `ConfigurationParityTest`). Entscheidungen der Bearbeiter gehen vor: Ein
  abgelehnter Eintrag bleibt abgelehnt, ein entfernter kommt nicht wieder (Protokoll `remove`), eine eigene
  Erläuterung bleibt. Ein vorhandener Vorschlag desselben Begriffs wird bestätigt und behält seine Herkunft.
- Vorrang vor KI und Regel: Gibt es einen Begriff global von Hand bestätigt, legt ein Lauf in einer Quelle oder einem
  Space keinen neuen ungeprüften Eintrag desselben Begriffs an (zählt als `suppressed`). Vorhandene Einträge im
  Bereich bleiben, wie sie sind.
- Quelle je Eintrag: `ApprovedGlossary.reference` (Titel, URL, Wortlaut, Seite) für globale Einträge, deren Suchwert
  ein geprüftes Glossar nennt; REST liefert sie als `reference` am Eintrag. Synonyme und Abkürzungen aus dem Glossar
  („Der Begriff Kassenanordnung wird synonym verwendet.“) sind noch nicht als Begriffsbeziehungen angelegt.
