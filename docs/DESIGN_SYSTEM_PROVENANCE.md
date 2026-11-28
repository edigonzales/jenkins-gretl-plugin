# Herkunft des Designsystems

Die neutrale Datenwerkstatt-Fassung 1.4 liegt in Revision `3b385385c9dd6a8378dc22c427a090231090dd00`. Ihr Repository steht unter MIT. Das GRETL-Plugin übernimmt die relevante Gestaltung aus `docs/DESIGN_SYSTEM.md` und `src/styles/tokens.css`. [Quellrevision und Lizenz](https://github.com/sogis/dateninfrastruktur-datenwerkstatt/tree/3b385385c9dd6a8378dc22c427a090231090dd00)

Die Jenkins-Ansichten erhalten einen eigenen CSS-Scope, eine eigene Marke und auf Job-, Formular- und Laufabläufe zugeschnittene Komponenten. Die Datenwerkstatt liefert Farbrollen, Geometrie, Schrift, Interaktion und Abstände. Der neutrale UI-Entwurf hat Vorrang bei Widersprüchen zu ergänzenden Mockups.

Die Datenwerkstatt bezieht SVG-Pfade aus Bootstrap Icons 1.13.1 unter MIT. P4 dokumentiert tatsächlich eingesetzte Icons und liefert ihren Lizenztext zusammen mit den Assets. Schriftquellen und Lizenzen stehen in [FONT_PROVENANCE.md](FONT_PROVENANCE.md). P0 enthält Gestaltungsregeln und Quellenangaben. Der Asseteinbau ist Teil von P4.
