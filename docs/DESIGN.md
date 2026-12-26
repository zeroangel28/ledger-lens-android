# Interface decisions

Applied the installed `ui-ux-pro-max` skill to the Android Compose interface. Financial-dashboard palette guidance was used; marketing-page recommendations were discarded because this is a native watch-only portfolio app.

- Material 3 navigation separates portfolio, imported accounts and settings.
- Ink-blue brand color on cool neutral surfaces; the portfolio total sits on the one solid ink card. Green and amber are reserved for status (confirmed / working, pending / incomplete) and red for errors, so the brand color never reads as an outcome.
- `Theme.kt` sets every Material color role explicitly. An omitted role falls back to Material's purple baseline, which previously tinted switch tracks, sheets and the history card. Text pairs are at least 4.5:1 and control outlines at least 3:1 in both themes.
- Market moves use a separate red/green pair with a written plus or minus sign; Settings chooses which color means a gain (red by default, as in Taiwan). An unknown 24-hour change is left out instead of shown as 0%.
- Allocation is a ranked list of single-color bars with names and percentages. One hue stays readable for color-blind users with any number of coins; a multi-color strip would not.
- Activity mixes confirmed receipts with transfers sent from the app. Tokens outside the verified contract list are folded away, labelled, and shown with a neutral "?" badge. A failed or unavailable lookup is stated next to the list, never presented as an empty history.
- System fonts support Traditional Chinese, Simplified Chinese and English without downloading fonts.
- The total card names the USDT unit, Binance Spot source and update time. Unknown quotes, stale data and partial totals have text labels, not only colors.
- Portfolio assets open a detail sheet containing exact quantity, quote state, separate balance and quote times, and contract identity. Manual hiding is reversible from Settings.
- Empty onboarding has an explicit connection action and a clearly marked offline demo preview.
- USB/BLE permission prompts follow deliberate connection actions. Account import identifies the mainnet/path and requests device confirmation.
- Standard controls offer minimum 48 dp targets; primary actions are at least 52 dp tall. Lists scroll, chain/language/theme chips wrap, content is capped at 840 dp on wide screens.
- No decorative timed animation or motion-dependent content. Platform/Compose navigation animations respect platform animator settings.
- Visibility and amount privacy affect display only; totals and provider behavior are explained near their controls.

See `VALIDATION.md` for inspected emulator sizes, themes and text scaling. Low-level provider/transport diagnostic errors may remain in English; normal navigation and user instructions are translated.
