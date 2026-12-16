# ProcureFlow design system

Generated with the `ui-ux-pro-max` skill, then reviewed and rewritten. The generated output is a
starting point; this file records what the frontend actually uses. Values live in
`frontend/src/styles/tokens.css`, which wins if the two ever differ.

## Direction
Light, calm enterprise fintech: minimalist grid with bento summaries, navy shell, teal actions, indigo
for committed money. Purposeful motion only. Tagline: "Smarter procurement. Controlled spending."

## Colour
| Role | Value | Use |
|---|---|---|
| Navy | `#0F172A` | Sidebar, login art, finance hero, toasts |
| Teal | `#0D9488` / ink `#0B6E66` | Primary action, "available" money, active navigation |
| Indigo | `#6366F1` / dark `#4F52D8` | "Committed" money, links, focus ring, Pending Finance |
| Canvas | `#F6F8FB` | Page background |
| Surface / line | `#FFFFFF` / `#E4E9F1` | Cards, tables, dialogs |
| Muted text | `#5B6B83` | Secondary text (above 4.5:1 on canvas) |
| Green / amber / red | `#16A34A` / `#D97706` / `#DC2626` | Approved, pending or high usage, rejected. Always with a text label |

## Type
IBM Plex Sans 400/500/600/700, self-hosted through `@fontsource/ibm-plex-sans` (OFL-1.1); no font CDN.
Money and counts use tabular numerals. Scale: 12, 13, 14, 15 (body), 17, 23-27, 32-44.

## Shape and depth
Spacing 4/8/12/16/24/32/48. Radius 8 (small), 10 (controls), 16 (cards), 20 (hero, login card).
Three shadows: resting, raised (hover), overlay (dialog, drawer, toast).

## Motion
CSS only. 120 ms press and colour, 200 ms hover and indicator, 420 ms page enter and meters.
Nothing waits for an animation: sign-in, submit and decisions act immediately.
`prefers-reduced-motion` collapses all of it.

## Layout
Sidebar 256 px (76 collapsed), content up to 1320 px. Grids collapse at 1100, 860 (drawer),
720 (tables become labelled cards) and 560 px.

## Components
- One primary button per view. Danger and success buttons only for decisions.
- Status is a badge with a dot and a word, never colour alone.
- Charts have a legend, a tooltip with exact rupee values and a screen-reader table.
- Icons: Lucide only, decorative ones hidden from assistive technology. No emoji.

## Skill recommendations: kept and rejected
Searches run: `--design-system` (two queries), `--domain style`, `color`, `typography`, `chart`, `ux`,
`product`, `--stack react`, plus `references/quick-reference.md`.

| Recommendation | Decision |
|---|---|
| IBM Plex Sans ("financial, trustworthy") | Kept, self-hosted |
| Minimalism and Swiss style, grid based | Kept, with soft radii and shadows instead of zero radius |
| Tabular figures, visible focus, 4.5:1 text, reduced motion, table-to-card on mobile | Kept |
| Dark Mode (OLED) with green accent | Rejected: the skill marks light mode "not recommended" for it, and it drops the product identity |
| "Enterprise Gateway" page pattern | Rejected: a marketing landing pattern, not an authenticated application |
| Fira Code / Fira Sans | Rejected: monospace headings read as a developer tool |
| Google Fonts CDN, GSAP stagger | Rejected: external requests and a dependency for what CSS does |
| Radar chart for budget comparison | Rejected: two series across departments read better as stacked bars |
