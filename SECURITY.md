# Security model

This experimental app is a watch-only client, not a signing wallet. No transaction-signing command, mnemonic parser, private wallet key export or private wallet key storage is implemented.

`SerializedTransport` enforces `ReadOnlyPolicy` at the APDU boundary. Permitted commands are Bitcoin `E1/00` (extended public key), Ethereum/TRON `E0/02` (public key/address), Cardano `D7/00` (version), `D7/10` (extended public key) and `D7/11` (address). APDU lengths and transport sequence numbers are checked. Ethereum/TRON public keys must match the returned device address; Cardano derived address is compared with the device result before display confirmation. Bitcoin requests on-device xpub display. This allowlist is tested, but it is not an independent security audit.

Portfolio data and provider keys use AES-GCM with an Android Keystore key and an atomic file. Encryption failure blocks overwrite rather than silently resetting the portfolio. HTTPS-only requests and disabled cleartext traffic limit accidental credential exposure. API error messages omit key-bearing request paths. Untrusted token symbols never establish Binance pricing identity.

Physical Flex USB/BLE interoperability and device approval/rejection/disconnection flows still require hardware testing. Bluetooth pairing and Ledger firmware provide their own trust boundary; phone-side code cannot prove firmware authenticity. Review device-displayed information before approving any import. Never enter a recovery phrase into this app.

Report a vulnerability privately to the repository owner through their GitHub profile contact details. Do not publish credentials or personal account xpubs in an issue. There is no claim of a formal audit or production certification.
