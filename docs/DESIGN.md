# Cupertino-dark, native Android

The reference is iOS inset-grouped utility and media UI, applied to native Compose. The memorable element is the movie art. Controls stay familiar and quiet.

Tokens: canvas Night #0B0B0C; grouped canvas #0B0B0C; group #1C1C1E; raised sheet #2C2C2E; secondary label #98989F; separator #38383A at hairline width; label Mist #E6E6EA; accent Blue #409CFF, #337DCC while pressed. Error red is reserved for actionable failures, never decoration.

Canvas, label and accent are the brand kit's Night, Mist and Blue, the colours of the Weave mark. Blue is a light colour: it reads on dark surfaces (6.9:1 on Night) but Mist on Blue is 2.3:1, so anything filled with the accent, such as a primary button or a selected segment, carries Night on it, never the label colour. The graphite steps are not in the kit; they sit on the same Night-to-Mist line.

Inter is bundled for the SF-like proportions. Large left-aligned 34sp/700 page titles, 22sp/650 rail titles, 17sp rows, 15sp secondary and 12sp tab captions. Use natural sentence case, compact line lengths, real titles.

```
Discover             [room]
[Movies | Series]             optional filter
Popular movies
[poster] [poster] [poster clipped]
Popular series
[poster] [poster] [poster clipped]
--------------------------------
 Discover   Search   Together   Settings
```

Screen margins 20dp, rows at least 52dp, touch targets at least 48dp. Poster corners 12dp, inset groups 20dp with continuous-looking custom shape. Hairlines start at the label inset; rows in a group share one background. No enclosing card around catalog rails. Sheets rise from the bottom with a small handle and rounded upper corners. Context menus use compact dark grouped surfaces.

Detail: real landscape art without gradient overlays, poster and title below, one blue source action, synopsis/cast and episodes in inset groups. Player: black stage, light controls, blue timeline, no Material chrome. Together: one clean join group and room code, roster/request rows in grouped cards.

The logo is the Weave mark: a Mist and a Blue play triangle woven over and under, on Night. The launcher icon, the notification icon and the brand masters are rendered from the kit's SVGs by `scripts/generate-icon-assets.py KIT_DIRECTORY`, never redrawn. In the app the About and update sheets show the launcher tile, built from the same foreground and tile colour, and the tablet rail shows the bare mark.

Review against brief: grouped cards are used only for actual lists/forms, not as a generic tile grid. The poster rails stay unboxed. No decorative status pills, tracked labels, gradients, glow, artificial hero copy or constant motion.
