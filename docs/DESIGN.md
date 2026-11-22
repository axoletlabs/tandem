# Cupertino-dark, native Android

The reference is iOS inset-grouped utility and media UI, applied to native Compose. The memorable element is the movie art. Controls stay familiar and quiet.

Tokens: canvas #000000; grouped canvas #000000; group #1C1C1E; raised sheet #2C2C2E; secondary label #98989F; separator #38383A at hairline width; label #FFFFFF; accent #0A84FF. Error red is reserved for actionable failures, never decoration.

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

Detail: real landscape art without gradient overlays, poster and title below, one blue source action, synopsis/cast and episodes in inset groups. Player: black stage, white controls, blue timeline, no Material chrome. Together: one clean join group and room code, roster/request rows in grouped cards.

Review against brief: grouped cards are used only for actual lists/forms, not as a generic tile grid. The poster rails stay unboxed. No decorative status pills, tracked labels, gradients, glow, artificial hero copy or constant motion.
