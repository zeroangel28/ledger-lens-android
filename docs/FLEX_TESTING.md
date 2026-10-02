# Physical Ledger Flex acceptance checklist

Hardware testing is still pending. Run with a real Flex and Android phone before calling this release production-ready. Use public test accounts; never disclose seeds or private keys in logs/issues.

1. Record Android version/phone model, Flex firmware and chain-app versions.
2. USB: use an OTG/data cable; grant/deny permission; verify reconnect after unplug, screen rotation and app restart. Unplug during an APDU and confirm a visible failure with no account saved.
3. BLE: grant/deny Android permissions; scan, pair and reconnect. Confirm notification setup/MTU exchange and multi-packet responses. Turn off Bluetooth mid-import and verify no partially imported account.
4. Open each chain app. Import indices 0 and 1, approve, then reject one request. Ensure rejection does not save an account. Reimporting the same public key/path is rejected.
5. BTC Native SegWit: compare account xpub and receive/change addresses with an independent trusted wallet. Verify a used zero-balance address does not terminate discovery. Check scan-cap warning.
6. ETH/TRON: compare displayed and locally derived addresses; verify multiple accounts and ERC-20/TRC-10/TRC-20 assets against explorers. Check empty/unactivated TRON accounts.
7. Cardano major 7/8: verify account xpub and first base address, device address display, multiple receive/change addresses and native asset quantities. Check Blockfrost key errors and unsupported firmware rejection.
8. Compare four native Spot USDT prices with Binance at their recorded timestamp. Unknown contracts must remain unpriced even if named USDT/BTC. Deny network access and confirm stale/error states preserve previous values.
9. Remove a token's entire balance and refresh: old token may remain with quantity 0 and respect zero filters. Hidden assets must remain in portfolio totals and be restorable.
10. Restart the app to confirm encrypted persistence of accounts, exact quantities, settings and API keys. Check that repository/APK contains no wallet-specific data or provider credentials.

The unit/emulator checks in `VALIDATION.md` do not substitute for these device checks.
