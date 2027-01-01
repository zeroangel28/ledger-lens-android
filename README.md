# Ledger Lens

**English** | [繁體中文](README.zh-TW.md)

Kotlin / Jetpack Compose Android companion for **Ledger Flex**. Import public keys over USB or Bluetooth, then view Bitcoin, Ethereum, TRON and Cardano mainnet holdings without keeping the device connected. Prices come exclusively from **Binance Spot**, denominated in USDT.

**Current version: 0.12.0.** See the [changelog](CHANGELOG.md) (Traditional Chinese). The portfolio chart offers 1W / 1M / 3M / 6M estimates. Opt-in one-hour price rise and fall notifications remain available. BTC/Cardano support new receiving addresses within an imported Ledger account. Supported sending assets: Native SegWit BTC, ETH, TRX, ADA, Ethereum USDT, TRON USDT and Cardano NIGHT. Private wallet keys and recovery phrases never leave Ledger. Physical Flex signing and address display over USB and BLE still need device validation; the supplied APK is a debug test build. This independent project is not affiliated with Ledger or Binance.

## Features

- Native BTC, ETH, TRX and ADA; indexed ERC-20, TRC-10, TRC-20 and Cardano native assets.
- Multiple named accounts, with a separate public-key import for each chain/account index.
- Traditional Chinese, Simplified Chinese and English; system, light and dark themes.
- Hide zero quantities, zero values or individual assets; reveal manually hidden assets. Visibility filters never change the total.
- Exact decimal arithmetic; tiny holdings are not hidden by display rounding.
- Explicit balance/price timestamps, incomplete-data notices and retained last-known data on network failures.
- The refresh button on the Portfolio tab updates prices and balances on every chain and can be used again after failures; provider rate limits still apply. The 30-second price updates do not scan holdings. Accounts that have never received a balance are queried once when the app opens, and balances from an earlier day are updated once on the first opening of the day. Preparing transfers and their first successful confirmation also refresh balances.
- Persistent 24-hour positive/negative Binance market cache; prices use batched requests every 30 seconds while foregrounded, plus manual refresh. Price updates remain independent of balance scans and transaction polling.
- Opt-in rise and fall alerts for positive held, canonically mapped Binance Spot assets; default ±3%, selectable ±5%. Foreground checks use existing fresh quotes; optional WorkManager background checks run about every 15 minutes. Includes a labelled test notification and system-notification settings shortcut.
- Historical estimate chart defaults to one month, with one week, three months and six months available. Uses fixed current quantities (including hidden holdings) times historical prices, missing prices valued at 0, date selection, accessible previous/next controls and a daily data table. This is an estimate, not actual historical holdings or investment profit/loss.
- Daily record of what the wallet really held: one encrypted entry per day with quantities, values and, in TWD mode, the rate of that day. Recording starts with v0.12.0. Days without a balance update stay empty, and incomplete days are labelled.
- Address book for recipients you have checked, and a warning when an address starts and ends like a known one but is not the same. Signing then needs a confirmation that the whole address was compared. No warning does not mean that an address is right: always compare it on the Ledger.
- Receive with QR, copy/share and optional on-device verification of the selected address. BTC and Cardano can derive new receiving addresses from the imported public key, with encrypted address-index persistence and previous/next address navigation. Original addresses remain valid. Send with paste/QR, exact amounts or maximum, automatic fee reserve, phone review, Ledger approval and local signature verification before automatic broadcast.
- Persisted pending/unknown/confirmed transaction history; network uncertainty never automatically causes another submission. Accounts with unresolved transfers cannot be removed or used to send again. A transfer that never reached the network stops blocking its account once its validity is over (TRON, Cardano) or while its nonce is still free (Ethereum); otherwise the user can unlock the account after 24 hours and a warning.
- Asset rows show their Binance Spot unit price. Unavailable balances/quotes display as unknown rather than zero; partial totals are labelled.
- Android Keystore AES-GCM encryption for public keys, cached holdings and API credentials; app backup disabled.
- Clearly marked, offline demo mode for previewing the interface.

## Changed in v0.12.0

- The chart page can switch between the estimate and a daily record of real holdings. The estimate is unchanged and stays the default.
- Recipients can be saved in an address book and picked when sending. The review page shows the name and the full address.
- Addresses that imitate a known one by their first and last characters are pointed out, with both shown in full. Signing and saving need a confirmation first.
- Balances from an earlier day are updated once when the app is first opened on a new day. A failed query is tried again after an hour at the earliest, when the app is opened again. This update never blocks sending; starting a transfer ends it.

## Changed in v0.11.2

- An emptied Cardano account no longer keeps its old NIGHT amount. When addresses exist past the scan limit, a token that is no longer found shows as unknown instead of its old amount.
- A watched address that belongs to an imported Bitcoin or Cardano account is labelled and counted once, and its payments are listed once. Nothing is removed.
- TWD amounts say so when the exchange rate could not be renewed, and the home screen shows the time of the rate.
- In privacy mode, the review page covers the amount of a "maximum" transfer until it is asked for. Signing needs the amount to be shown first.
- NIGHT always has six decimals, whatever a provider reports.

## Changed in v0.11.1

- A transfer that never reached the network no longer blocks its account forever. TRON and Cardano transfers are given up once settled chain time is past their validity; an Ethereum account is unlocked while the nonce is unused, and the next transfer has to reuse it. Bitcoin and undecidable Ethereum transfers can be unlocked by the user after 24 hours, with a warning about paying twice. Unlocked transfers are looked up again before anything is sent.
- After sending, the app says whether the transaction was accepted, refused or left without a clear answer.
- TRON transfers count as confirmed once their block is settled, about a minute later than before, so the balance read afterwards is the new one. That reading also continues when the app is left.
- TRON addresses that were never activated show their TRC-20 tokens.
- Assets on the home screen use three lines, with the 24-hour change at the bottom.

## Changed in v0.11.0

- Accounts show their estimated value and native-coin balance, in the list and on the account page. Unknown balances are never shown as 0, and incomplete estimates are labelled.
- Large system fonts no longer break a number in the middle: amounts wrap before the unit or shrink. The send confirmation page is unchanged.
- The demo mode also covers Activity and Accounts, is labelled on every page, stores nothing and queries nothing. Adding an account leaves it automatically.
- The app says what to prepare before importing from Ledger, and uses plainer words in several explanations.
- A failed update shows one short explanation on the home screen: what failed, why, what is kept and how to retry. Provider messages are folded under "Technical details" on the other pages.

## Changed in v0.10.0

- TRON balances arrive in two steps: TRX, USDT and staked TRX first, then the names of other tokens in the background. An unfinished list is always labelled, and unread tokens are never shown as 0. TronGrid queries are spaced 0.6 s apart without a key and 0.25 s with one, so the first full reading of an address with hundreds of tokens can still take over ten minutes. Known names are kept, which makes later updates much faster.
- Updating balances no longer locks the app: you can connect Ledger, import, verify or remove accounts meanwhile. Only one Ledger operation runs at a time. Sending stays disabled until every balance update has finished, as before.
- Activity names the chains being queried, the time of the last check and the reason for a failure. Its refresh button covers the selected category only.
- Amounts and unit prices use thousands separators.

## Changed in v0.9.0

- Activity lists confirmed incoming payments on Bitcoin, TRON and Cardano next to transfers sent from the app; Ethereum receipts need an Alchemy key. Unverified tokens are folded away. Change, staking rewards, TRC-10 tokens and TRX sent from inside TRON contracts are not listed.
- Home shows the 24-hour change of current holdings and the share of each asset. Settings → Display swaps the gain and loss colors.
- Four tabs: Assets, Activity, Accounts, Settings. Send and Receive start from the home screen; assets are sorted by value; one button refreshes prices and balances.
- Sending is split into recipient, amount and review. Transactions have their own tab with explorer links.
- Settings are grouped into Security, Price alerts, Display, Data sources and Advanced.
- Address verification and signing reconnect to Ledger first, because opening a coin app drops the earlier session. This still needs a physical-device check.

## Added in v0.8.0

- **Import wizard**: choose several chains, follow one device step at a time, and get plain-language errors. The device session is reopened for every chain because switching Ledger apps drops USB/BLE. Balances load automatically afterwards.
- **Watched addresses**: view a public address without Ledger. They cannot send and are excluded from totals unless enabled in Settings. One BTC/ADA address may show only part of a wallet.
- **Staking, view only**: unclaimed Cardano rewards; staked, unstaking and unclaimed TRX. Delegated ADA is already in the normal balance and is not counted twice.
- **TWD total**: USDT/TWD last price from MAX, fallback BitoPro, requested only when TWD is selected. Unit prices and history remain in USDT.
- **App lock**: on by default when the phone has a screen lock; fingerprint, face or phone PIN. Grace period 0/1/5/30 minutes (default 5).
- **Connection test** in Settings. If the Ethereum token index is blocked, USDT, USDC, DAI, WBTC, LINK and PAXG are read directly on-chain.

## Coverage and data sources

| Chain | Imported path | Holdings source | Coverage |
|---|---|---|---|
| Bitcoin | `m/84'/0'/account'` | mempool.space, fallback Blockstream Esplora | Confirmed native SegWit receive/change addresses; transaction-history gap scan |
| Ethereum | `m/44'/60'/account'/0/0` | PublicNode + Blockscout | ETH and paginated ERC-20 balances; optional Alchemy token indexer |
| TRON | `m/44'/195'/account'/0/0` | TronGrid | Liquid TRX, TRC-10 and paginated TRC-20 balances |
| Cardano | `m/1852'/1815'/account'` | Blockfrost mainnet with a key, otherwise Koios | Shelley base address UTXO balances and native assets; derived payment-key ownership validation |

Cardano uses your **mainnet Blockfrost project key** when supplied; otherwise it uses public Koios queries. Existing keys continue using Blockfrost. Add a **TronGrid API key** in Settings to avoid strict keyless-query limits; keys or quotas do not guarantee provider availability. Ethereum uses `https://ethereum-rpc.publicnode.com` for balance RPC, and Blockscout for token indexing; an optional Alchemy key uses Alchemy for both. Keys are entered on the phone, encrypted locally and excluded from source control. No Binance key is needed.

The default scan/validation cap is 200 addresses per branch. Bitcoin stops after 20 consecutive unused addresses per branch; these limits can be adjusted in Settings. Cardano uses stake-linked discovery and rejects addresses whose payment key is outside the derived address set. An unregistered stake account falls back to scanning the first gap-sized set of base addresses. Accounts beyond the selected index, nonstandard paths, legacy/Taproot Bitcoin, Cardano enterprise/Byron addresses, NFT valuation and DeFi positions are outside this release. A capped or failed query is visibly marked; this is not a guarantee of finding every asset on every possible path.

## New receiving addresses

Open **Accounts → Receive → Generate new receiving address** for Bitcoin or Cardano. The public account key derives `account/0/index`; the original account identity and signing path stay intact. The chosen index is encrypted and saved before its address is displayed. QR, copy, share and Ledger verification use the selected historical or latest address.

Bitcoin checks confirmed and pending transaction history, skipping used candidate addresses; internet is required for generation. Provider failures stop generation. Cardano derives its next payment address offline with the original stake credential, without a holdings query or additional API calls; it does not promise the next index is unused in another wallet.

Generation stops at the configured unused-address gap or index 899. Use existing addresses until holdings discovery finds activity, rather than generating an unbounded unused sequence. Receive/change discovery and transfer UTXO selection include every issued receiving address, even beyond an earlier empty gap; the discovery cap expands as needed up to 1,000. Other wallets may need a larger gap setting to restore addresses, especially after app data is lost. App backup remains disabled.

Ethereum and TRON keep their imported account address. For another address, connect Ledger and import another account index using the existing account import flow. This app does not generate wallet seeds or software wallet keys.

## Prices

Public market endpoints: `https://data-api.binance.vision/api/v3/exchangeInfo?symbol=...&showPermissionSets=false` and `/api/v3/ticker/price?symbols=...`. Only holdings-related, verified Spot pairs against USDT are queried. Both available and missing-market results are encrypted and cached for 24 hours across restarts. Binance `api.binance.com` is a fallback for connectivity/server failures; restrictions and rate limits are respected. A delisted pair can be isolated from a failed batch. USDT itself is the unit of account (1 USDT).

Native coins are mapped by chain identity. Tokens use an explicit contract allowlist in `PriceMapping`, never an untrusted token ticker. The list includes Ethereum USDT/USDC/DAI/WBTC/LINK/PAXG/MATIC, TRON USDT and Cardano Midnight NIGHT. Cardano NIGHT matches its full policy ID plus asset name (`0691b2fecca1ac4f53cb6dfb00b7013e561d1f34403b957cbb5af1fa4e49474854`) to Binance `NIGHTUSDT` Spot. A missing pair or unknown token identity is valued at **0** and marked as having no price, even if the token's ticker resembles a listed asset. Add reviewed contract mappings to expand coverage. A network error retains cached prices and marks them stale instead of pretending that live prices are zero. No futures, CoinGecko or other price feed is used.

## Historical portfolio estimate

The portfolio chart values **current known positive quantities** using Binance Spot UTC daily closing prices. Today uses existing live quotes no more than 90 seconds old; no extra ticker requests are made. USDT is always worth 1 USDT. Past deposits, withdrawals, trades, fees and changes in quantity are not reconstructed. Unknown balances are excluded with a partial-data notice; hiding assets or applying row filters does not remove them from the chart.

One query per unique held, allowlisted pair obtains up to six calendar months of complete daily candles, cached in a separate app-private public-market-data file for the UTC day. All four ranges slice that cache without network requests. Calendar months account for variable month lengths; the range includes its starting date and today. Dates on the chart are explicitly UTC. Sources: [Binance Spot kline documentation](https://developers.binance.com/docs/binance-spot-api-docs/rest-api/market-data-endpoints#klinecandlestick-data).

Absent/pre-listing daily prices, unsupported tokens and an unavailable current quote contribute **0**. The UI identifies missing-price dates; missing data can cause chart jumps. A provider failure retains available cached history, shows an error and backs off for at least five minutes or the provider's longer Retry-After. It never replaces successfully cached history with an invented zero-price series. The range-change percentage is unavailable when the starting value is zero. Daily data and date buttons provide alternatives to chart gestures. Privacy mode hides the chart, values and table. Historical reads never query chain holdings, touch Ledger, send wallet addresses to Binance or initiate transfers.

## Price movement alerts and testing

Settings → Price movement alerts → Send test notification verifies Android delivery without chain queries or transactions. Enable alerts to compare fresh Spot quotes with the minute-open price 60–61 minutes ago (`/api/v3/klines`, one 1m candle). This is an approximate one-hour return, not a 24-hour change or a rise from the hourly low. References cache for the current minute. Only positive, known holdings are monitored; hidden holdings still qualify, USDT as the unit of account does not. Duplicate accounts share a pair check. Both directions share those market queries, so adding fall alerts makes no additional API requests.

An initial qualifying rise or fall can notify. Each coin and direction has its own one-hour cooldown. A continuous rise or fall beyond that direction's threshold does not repeat: another same-direction alert needs an observed return inside that boundary and a new crossing, as well as the cooldown. A fall can notify immediately after a rise, and vice versa. Notifications show signed change (+ or −) and direction. Cooldowns/settings use a separate encrypted file, saved before delivery; upgrading from v0.3.0 preserves settings and rise history while adding fall monitoring. Background checks only read the portfolio and never query holdings or submit transactions. Provider failures/stale or absent references cannot trigger alerts. Android notification permission/channel and device power management control delivery; WorkManager periods are inexact and may be delayed. Force-stop can prevent checks until reopening. No constant foreground service is installed.

Background scheduling initializes at Application startup independently of any Activity/ViewModel. Updating existing unique periodic work retains its enqueue time; leaving the foreground also schedules one unique check after at least 30 seconds. The Settings screen now separates background attempts/successes/results from foreground checks, displays WorkManager and Android battery restriction status, and links to app/system battery settings. A user-requested background diagnostic sends a labelled **test** notification after at least one minute, only if the app has actually left the foreground; it makes no price or chain queries and never counts as a successful market check. [Background troubleshooting and Cardano refresh instructions](docs/BACKGROUND.zh-TW.md).

On Samsung, allowing notifications alone does not grant background execution: remove Ledger Lens from Sleeping/Deep sleeping apps and add it to Never sleeping apps, and allow unrestricted battery/background activity where available. [Samsung application management](https://developer.samsung.com/mobile/app-management.html). Android can still defer network/jobs during Doze; this is not an exact 15-minute guarantee. [Android Doze and standby](https://developer.android.com/training/monitoring-device-state/doze-standby).

The app currently supports **mainnet only**. Start with address/QR/device verification without moving funds, then use separately controlled small-value accounts for actual receive/send checks. Full Traditional Chinese instructions: [notifications, receiving addresses and transfers](docs/TESTING.zh-TW.md). Actual Flex and Samsung checks remain pending; local tests do not establish hardware approval or background delivery.

## Run

Requirements: Android Studio, JDK 17, Android SDK 35; phone Android 8.0/API 26 or later, USB host or Bluetooth LE.

1. Open this folder in Android Studio. Let it set the local SDK path, or add `sdk.dir=...` to ignored `local.properties`.
2. Build with `./gradlew testDebugUnitTest lintDebug assembleDebug` (Windows: `gradlew.bat`).
3. Install `app/build/outputs/apk/debug/app-debug.apk` on your phone.
4. Unlock Flex, install/open the selected chain's Ledger app, then choose **Connect Ledger**. Grant Android USB or Bluetooth permission when requested.
5. Choose a chain and account index, import the public key and confirm on the device. Repeat for additional chains/accounts. Cardano app major versions 7 and 8 are supported; unsupported versions fail explicitly.
6. Add provider keys if needed (especially TronGrid), save Settings, then tap refresh on the **Portfolio** tab to update prices and balances. Disconnecting Ledger does not prevent viewing or public chain queries.
7. Tap an asset for **Receive** or a supported asset for **Send**. Check the full address, amount, fee and total on the phone, then on Ledger. Broadcast acceptance is pending; success requires the first chain confirmation. NIGHT's attached minimum ADA is displayed separately from fees and is received by the recipient.

Account index starts at 0. Ethereum/TRON use the Ledger Live account path above, not every historical derivation convention. The app must never ask for a seed or private key.

## Verification

JVM tests cover public address vectors, USB/BLE framing, capability restrictions/revocation, decimal and QR rules, persisted market/transaction data, batched quotes, TTL and single-attempt submission. The offline engine tests transaction construction, fee reserves, ownership, token change and real cryptographic signature verification through official Ledger SDK adapters, including Cardano v7/v8. Android instrumentation checks the actual WebView engine, native bridge and translated receive/send UI. See [validation notes](docs/VALIDATION.md) and [Flex test checklist](docs/FLEX_TESTING.md).

The app UI/network/persistence/USB/BLE are Kotlin. Official LedgerJS and EMURGO WebAssembly codecs are bundled locally in an isolated WebView with network, file access and navigation disabled. Only build/validate/sign/address-verification operations are exposed. Ethereum USDT display metadata is bundled from Ledger's signed registry; TRON's canonical USDT identity is in the device token table. Transaction helpers run offline; native Kotlin explicitly queries and submits through the chain adapters. To rebuild the engine: Node 22+, `cd signing-engine`, `npm ci --ignore-scripts`, `npm run build`, `npm test`. The checked-in bundle allows ordinary Android builds without Node. See [third-party notices](THIRD_PARTY_NOTICES.md).

Source layout: `ledger/` transports and public-data commands; `crypto/` public address derivation; `data/` chain adapters, prices and encrypted storage; `model/` decimal portfolio model; `ui/` Compose interface and translations.

## Interface preview

Screens of v0.12.0 with offline **demo data**, not real balances, addresses or live market prices:

| Portfolio (dark) | Portfolio (light, Traditional Chinese) | Daily record |
|---|---|---|
| <img src="docs/screenshots/04-portfolio-dark-en.png" width="260" alt="Dark English demo portfolio" /> | <img src="docs/screenshots/02-portfolio-light-zh-TW.png" width="260" alt="Light Traditional Chinese demo portfolio" /> | <img src="docs/screenshots/13-daily-record-en.png" width="260" alt="Daily record of holdings; days without an update stay empty" /> |

| Address book while sending | Look-alike address warning |
|---|---|
| <img src="docs/screenshots/14-address-book-en.png" width="260" alt="Send page with saved recipients" /> | <img src="docs/screenshots/15-fake-address-en.png" width="260" alt="Review page warning about a look-alike address, with both addresses in full" /> |

## Protocol and API references

- [Ledger Bitcoin app protocol](https://github.com/LedgerHQ/app-bitcoin-new/blob/develop/doc/bitcoin.md)
- [Ledger Ethereum app](https://github.com/LedgerHQ/app-ethereum), [Ledger TRON app](https://github.com/LedgerHQ/app-tron)
- [Ledger Cardano APDU reference](https://github.com/LedgerHQ/app-cardano/blob/main/doc/apdu_reference.md)
- [Ledger Bluetooth transport](https://github.com/LedgerHQ/ledger-live/tree/develop/libs/ledgerjs/packages/hw-transport-web-ble)
- [BIP84 vectors](https://github.com/bitcoin/bips/blob/master/bip-0084.mediawiki), [Cardano public derivation vectors](https://github.com/input-output-hk/rust-cardano/blob/master/cardano/src/hdwallet.rs)
- [Binance Spot market-data-only endpoints](https://developers.binance.com/docs/binance-spot-api-docs/faqs/market_data_only)
- [Esplora API](https://github.com/Blockstream/esplora/blob/master/API.md), [Blockscout API](https://eth.blockscout.com/api-docs), [Alchemy token balances](https://www.alchemy.com/docs/data/token-api/token-api-endpoints/alchemy-get-token-balances)
- [TronGrid API](https://developers.tron.network/reference), [TronGrid limits](https://developers.tron.network/reference/rate-limits), [Blockfrost API](https://docs.blockfrost.io/), [Koios specifications](https://github.com/cardano-community/koios-artifacts/tree/main/specs)

See [privacy](PRIVACY.md), [security](SECURITY.md) and [UI design](docs/DESIGN.md). Licensed under MIT.
