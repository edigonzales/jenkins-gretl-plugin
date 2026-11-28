# Herkunft des Designsystems

Die neutrale Datenwerkstatt-Fassung 1.4 liegt in Revision `3b385385c9dd6a8378dc22c427a090231090dd00`. Ihr Repository steht unter MIT. Das GRETL-Plugin übernimmt die relevante Gestaltung aus `docs/DESIGN_SYSTEM.md` und `src/styles/tokens.css`. [Quellrevision und Lizenz](https://github.com/sogis/dateninfrastruktur-datenwerkstatt/tree/3b385385c9dd6a8378dc22c427a090231090dd00)

Die Jenkins-Ansichten erhalten einen eigenen CSS-Scope, eine eigene Marke und auf Job-, Formular- und Laufabläufe zugeschnittene Komponenten. Die Datenwerkstatt liefert Farbrollen, Geometrie, Schrift, Interaktion und Abstände. Der neutrale UI-Entwurf hat Vorrang bei Widersprüchen zu ergänzenden Mockups.

Die Datenwerkstatt bezieht SVG-Pfade aus Bootstrap Icons 1.13.1 unter MIT. Verwendet wird der Pfad `collection` aus `src/ui/Icon.tsx` der gepinnten Datenwerkstatt-Revision. Das lokale [SVG](../src/main/webapp/img/collection.svg) enthält den Originalpfad mit einer neutralen Füllfarbe. Die [Bootstrap-Icons-Lizenz](../src/main/webapp/licenses/bootstrap-icons-1.13.1.txt) und die [Datenwerkstatt-Lizenz](../src/main/webapp/licenses/datenwerkstatt-MIT.txt) liegen im HPI. Schriftquellen stehen in [FONT_PROVENANCE.md](FONT_PROVENANCE.md).
