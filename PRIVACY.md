# Privacy

Ledger Lens stores only public account data, settings, cached balances/quotes and API credentials. It never requests a recovery phrase or wallet private key. Android Keystore creates an encryption key for local data; that key is unrelated to your wallet keys. Removing an account deletes its local watch-only record. Uninstalling removes the local app data.

Refreshing discloses account addresses to the relevant chain service: mempool.space/Blockstream, PublicNode, Blockscout (or Alchemy when configured), TronGrid or Koios/Blockfrost. Their servers see your IP address and requested addresses. Full account xpubs stay on the phone; Bitcoin/Cardano child addresses are derived locally. Binance receives requested market symbols, not wallet addresses. API keys go only to their corresponding provider via HTTPS. Cardano holdings-query timestamps are encrypted locally to enforce the 24-hour synchronization limit; price requests are independent.

The app has no analytics, advertisements, telemetry or app-operated server. Android USB/Bluetooth permission is requested for connecting to Ledger; Android 8–11 additionally requires location permission for BLE discovery. Scan results stay in memory. Amount masking hides numbers on screen but is not authentication or screenshot protection. Local encryption does not protect an unlocked/root-compromised device or clipboard contents after you copy an address.

Demo data is clearly labelled, not saved and does not trigger network queries. The public repository contains no personal wallet account or service credential. No recovery from cloud backup is provided because app backup is disabled.
