# Gatolana — Verified Solana Devnet On-Chain Evidence

All transactions below were executed live on **Solana Devnet** from `emulator-5554` running the rebuilt Gatolana APK (`app-universal-debug.apk`), using a fresh FakeWallet session and the deployed Cloudflare Worker (`https://gatolana-worker.hiehie3829.workers.dev`) backed by Helius Devnet RPC.

## Session Metadata
- **Fresh Judge Wallet (FakeWallet):** `HVnLimdLsh3nKmzGvBYsby6ZdXwsE5DtaVNABwvQVvhP`
- **Demo Session ID:** `demo_6459e20e19df416fe8`
- **Squads v4 2-of-2 Multisig PDA:** `34VHeqttMDbtGca5JouQjWXPhg17f5ggeYF2W8SAMp9K`
- **Active Worker RPC Host:** `devnet.helius-rpc.com` (`failoverCount: 0`)
- **Previous Tatum HTTP 429 Issue:** Resolved — Worker provisioned Multisig, Vault funding, Token-2022 demo assets, Proposals #1 and #2, activation, and first votes cleanly to `READY_FOR_JUDGE`.

## Verified On-Chain Transactions

### 1. Proposal #1 — High-Risk Token-2022 Transfer & Spender Approval (REJECTED)
- **Proposal PDA:** `BxaZqGwTUEkfCdQPmVi9UUjtLp9GTPfPvyCVHCKwNm5a`
- **Action Signed via MWA:** `REJECT`
- **On-Chain Status:** `CONFIRMED`
- **Signature:** `2Vo5kWKsirBCnuDwzjG4YPcf2XPopZtdS18HeCohqnad51s63Bx4UsThqf7KjQNmuR6xTjZAvKJQdcBqRHbzptCu`
- **Explorer:** https://explorer.solana.com/tx/2Vo5kWKsirBCnuDwzjG4YPcf2XPopZtdS18HeCohqnad51s63Bx4UsThqf7KjQNmuR6xTjZAvKJQdcBqRHbzptCu?cluster=devnet
- **Screenshots:** `qa/screenshots/after/05_proposal_a_top.png`, `06_fakewallet_sign_reject.png`, `07_proposal_a_rejected_confirmed.png`

### 2. Proposal #2 — Clean 0.05 SOL Transfer (APPROVED & EXECUTED)
- **Proposal PDA:** `8YapCDwfUN6JoP48ZUSfrvniZVVaqeKMo7iwecKAdouV`
- **Action Signed via MWA:** `APPROVE_AND_EXECUTE`
- **On-Chain Status:** `CONFIRMED`
- **Signature:** `fQsZTbTofbut55yzXE6Prdut1UVggX6scusw8ASkAiyQh9wU6MZGoib9nyKJtqhP7DdY12cGcjvFGbbwjHNunfb`
- **Explorer:** https://explorer.solana.com/tx/fQsZTbTofbut55yzXE6Prdut1UVggX6scusw8ASkAiyQh9wU6MZGoib9nyKJtqhP7DdY12cGcjvFGbbwjHNunfb?cluster=devnet
- **Screenshots:** `qa/screenshots/after/08_proposal_b_top.png`, `09_proposal_b_approved_confirmed.png`, `10_technical_after.png`

## Live CoinGecko Pro API Verification (Mainnet Reference)
- **WSOL:** `$54.76`, Liquidity `$1.60B`, 24h Vol `$1.66B`, Top 10 `60.05%`, `tier=pro`
- **USDC:** `$0.9996`, Liquidity `$291.30M`, 24h Vol `$469.46M`, Top 10 `39.02%`, 2 permissions (Mint + Freeze)
- **JUP:** `$0.1806`, Liquidity `$1.25M`, 24h Vol `$2.80M`, Top 10 `64.72%`, 0 elevated permissions
- **BONK:** `$0.00000176`, Liquidity `$170.38K`, 24h Vol `$266.42K`, Top 10 `40.34%`
- **PYUSD (Token-2022):** `$1.0014`, Liquidity `$15.90M`, 24h Vol `$16.61M`, Top 10 `83.35%`, 5 permissions including `Permanent delegate active`
- **Unlisted Mint (`9xQe...VFin`):** `referencePriceUsd = null`, message `Reference price unavailable — unable to estimate received value` (never `$0.00`).
