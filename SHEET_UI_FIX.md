# Sheet UI fix
Baseline: Summit-Translation-PageMenu.zip.
- Solid sheets reserve a fixed 69dp header and do not install the top blur on scrolling content. The existing glass list header remains unchanged.
- Notify Me now uses an opaque surface. Its primary actions own a stateful, opaque background and contrasting text in both tones, including when disabled. The existing global foreground recolorer must not overwrite this inverse text palette. No subscription eligibility or network logic changed.
- Downloads and Privacy Dashboard return to solid sheets. LiveSense retains its material but reserves a fixed header.
- No changes to translation, Edge JS, security policy, or detent/gesture engine.
Host source checks only; build and Android visual/gesture verification pending. Check LinguaSense language selectors, Notify Me selector and primary buttons (enabled and disabled) in both tones, Downloads/Privacy, LiveSense, history/bookmarks, and keyboard/scroll behavior at all sheet detents.
