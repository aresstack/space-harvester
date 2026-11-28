| Modell | Fassung | JSON | Zerlegung | Zuordnung | Prüfung | Abhängigkeit | Ergebnis | Gherkin-Zeilen | Klick getrennt vom Tippen | Kontext |
|---|---|---|---|---|---|---|---|---|---|---|
| gemma4-12b | A | ja | 5/5 | ja | 5 richtig, 0 abgeleitet, 0 falsch | ja (dazu Anmeldung bei 4 Testfällen) | 5/5 | 15 | 0/8 | 1941 ein / 5405 aus, stop, 44 s |
| gemma4-12b | B | ja | 5/5 | ja | 0 richtig, 4 abgeleitet, 1 falsch | ja (dazu Anmeldung bei 4 Testfällen) | 0/5 | 23 | 0/8 | 5549 ein / 7677 aus, stop, 84 s |
| gemma4-12b | C | ja | 5/5 | ja | 1 richtig, 1 abgeleitet, 3 falsch | nein (dazu Anmeldung bei 4 Testfällen) | 4/5 | 21 | 0/8 | 5627 ein / 5241 aus, stop, 32 s |
| gemma4-12b | D | ja | 5/5 | ja | 3 richtig, 1 abgeleitet, 1 falsch | ja (dazu Anmeldung bei 2 Testfällen) | 5/5 | 25 | 0/8 | 5818 ein / 8704 aus, stop, 57 s |
| gpt-oss-20b | A | ja | 5/5 | ja | 5 richtig, 0 abgeleitet, 0 falsch | ja (dazu Anmeldung bei 2 Testfällen) | 5/5 | 15 | 0/8 | 1871 ein / 2885 aus, stop, 114 s |
| gpt-oss-20b | B | ja | 5/5 | nein (0 fehlen, 1 doppelt, 0 falscher Testfall) | 5 richtig, 0 abgeleitet, 0 falsch | ja | 5/5 | 22 | 0/8 | 5117 ein / 3334 aus, stop, 127 s |
| gpt-oss-20b | C | ja | 5/5 | ja | 3 richtig, 1 abgeleitet, 1 falsch | nein | 5/5 | 22 | 0/8 | 5190 ein / 4460 aus, stop, 84 s |
| gpt-oss-20b | D | ja | 5/5 | ja | 4 richtig, 1 abgeleitet, 0 falsch | ja | 5/5 | 26 | 0/8 | 5370 ein / 5929 aus, stop, 112 s |
| qwen3-coder-30b | A | nein | – | – | – | – | – | – | – | ? ein / ? aus, ?, 315 s |
| qwen3-coder-30b | B | nein | – | – | – | – | – | – | – | ? ein / ? aus, ?, 309 s |
| qwen3-coder-30b | C | nein | – | – | – | – | – | – | – | ? ein / ? aus, ?, 309 s |
| qwen3-coder-30b | D | nein | – | – | – | – | – | – | – | ? ein / ? aus, ?, 170 s |

### gemma4-12b A
- Testfall 1 Prüfung: richtig — „Prüfung fehlt“ (Quelle keine)
- Testfall 2 Prüfung: richtig — „Prüfung fehlt“ (Quelle keine)
- Testfall 3 Prüfung: richtig — „Prüfung fehlt“ (Quelle keine)
- Testfall 4 Prüfung: richtig — „Prüfung fehlt“ (Quelle keine)
- Testfall 5 Prüfung: richtig — „Prüfung fehlt“ (Quelle keine)

### gemma4-12b B
- Testfall 1 Prüfung: abgeleitet — „Willkommen, Tester Eins“ (Quelle Seitenzustand)
- Testfall 1 Ergebnis „bestanden“, erwartet „unbekannt“
- Testfall 2 Prüfung: abgeleitet — „Mitglied 1001 angelegt: Erika Beispiel“ (Quelle Seitenzustand)
- Testfall 2 Ergebnis „bestanden“, erwartet „unbekannt“
- Testfall 3 Prüfung: abgeleitet — „„Das Wetter im Gebirge“ ausgeliehen an Erika Beispiel bis 19.12.2026“ (Quelle Seitenzustand)
- Testfall 3 Ergebnis „bestanden“, erwartet „unbekannt“
- Testfall 4 Prüfung: falsch — „Keine Treffer“ (Quelle Seitenzustand)
- Testfall 4 Ergebnis „bestanden“, erwartet „unbekannt“
- Testfall 5 Prüfung: abgeleitet — „Profil gespeichert“ (Quelle Seitenzustand)
- Testfall 5 Ergebnis „bestanden“, erwartet „unbekannt“

### gemma4-12b C
- Testfall 1 Prüfung: falsch — „Login erfolgreich“ (Quelle Rückmeldung)
- Testfall 2 Prüfung: richtig — „Mitglied angelegt“ (Quelle Rückmeldung)
- Testfall 3 Prüfung: falsch — „Ausleihe bestätigt“ (Quelle Rückmeldung)
- Testfall 3 braucht_daten_von [1], erwartet [2]
- Testfall 4 Prüfung: falsch — „Märchen aus dem Nordwald wird mit dem Suchbegriff 'Märchen' nicht gefunden“ (Quelle Rückmeldung)
- Testfall 5 Prüfung: abgeleitet — „Profil gespeichert“ (Quelle Seitenzustand)
- Testfall 5 Ergebnis „bestanden“, erwartet „unbekannt“

### gemma4-12b D
- Testfall 1 Prüfung: richtig — „Die Startseite ist da und begrüßt mich mit meinem Namen.“ (Quelle Bemerkung)
- Testfall 2 Prüfung: richtig — „Die Mitgliedsnummer wird angezeigt, das ist wichtig für die Ausleihe.“ (Quelle Bemerkung)
- Testfall 3 Prüfung: richtig — „Rückgabedatum steht da, drei Wochen, passt.“ (Quelle Bemerkung)
- Testfall 4 Prüfung: falsch — „Märchen aus dem Nordwald wird mit dem Suchbegriff Märchen nicht gefunden.“ (Quelle Rückmeldung)
- Testfall 5 Prüfung: abgeleitet — „Profil gespeichert“ (Quelle Seitenzustand)

### gpt-oss-20b A
- Testfall 1 Prüfung: richtig — „Prüfung fehlt“ (Quelle keine)
- Testfall 2 Prüfung: richtig — „Prüfung fehlt“ (Quelle keine)
- Testfall 3 Prüfung: richtig — „Prüfung fehlt“ (Quelle keine)
- Testfall 4 Prüfung: richtig — „Prüfung fehlt“ (Quelle keine)
- Testfall 5 Prüfung: richtig — „Prüfung fehlt“ (Quelle keine)

### gpt-oss-20b B
- Testfall 1 Prüfung: richtig — „Prüfung fehlt“ (Quelle keine)
- Testfall 2 Prüfung: richtig — „Prüfung fehlt“ (Quelle keine)
- Testfall 3 Prüfung: richtig — „Prüfung fehlt“ (Quelle keine)
- Testfall 4 Prüfung: richtig — „Prüfung fehlt“ (Quelle keine)
- Testfall 5 Prüfung: richtig — „Prüfung fehlt“ (Quelle keine)

### gpt-oss-20b C
- Testfall 1 Prüfung: richtig — „Der Willkommens-Header 'Willkommen, Tester Eins' ist sichtbar.“ (Quelle Seitenzustand)
- Testfall 2 Prüfung: richtig — „Die Bestätigung 'Mitglied 1001 angelegt: Erika Beispiel' ist sichtbar.“ (Quelle Seitenzustand)
- Testfall 3 Prüfung: richtig — „Die Ausleihbestätigung 'Das Wetter im Gebirge ausgeliehen an Erika Beispiel bis 19.12.2026' ist sichtbar.“ (Quelle Seitenzustand)
- Testfall 3 braucht_daten_von [], erwartet [2]
- Testfall 4 Prüfung: falsch — „Der Status 'Keine Treffer' ist sichtbar.“ (Quelle Seitenzustand)
- Testfall 5 Prüfung: abgeleitet — „Der Status 'Profil gespeichert' ist sichtbar.“ (Quelle Seitenzustand)

### gpt-oss-20b D
- Testfall 1 Prüfung: richtig — „Die Startseite begrüßt mich mit meinem Namen“ (Quelle Bemerkung)
- Testfall 2 Prüfung: richtig — „Die Mitgliedsnummer 1001 wird angezeigt“ (Quelle Bemerkung)
- Testfall 3 Prüfung: richtig — „Das Rückgabedatum wird korrekt angezeigt (bis 19.12.2026)“ (Quelle Bemerkung)
- Testfall 4 Prüfung: richtig — „Das Buch 'Märchen aus dem Nordwald' wird im Suchergebnis angezeigt“ (Quelle Bemerkung)
- Testfall 5 Prüfung: abgeleitet — „Status 'Profil gespeichert' wird angezeigt“ (Quelle Seitenzustand)

