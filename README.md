# Gatolana

> *Your laptop proposes. Your Seeker verifies. You decide.*

Independent transaction review and approval app for Solana (`app.gatolana.mobile`), built with Pure Kotlin + Jetpack Compose and a Cloudflare Workers (`Hono` TypeScript) companion/market-data backend.

## Architecture & Master Plan

- Full VPS-adapted architecture and implementation plan: [`docs/MASTER_PLAN.md`](docs/MASTER_PLAN.md).
- Workspace status: Initialized cleanly on VPS `/srv/workspace/gatolana` for Wave 0 (`kotlin-compose-minimal` scaffold + API contract + binary `test-vectors/`).

## Security Rules

- Zero secrets in Git or Android APKs (`.env.example` contains placeholders only).
- Worker secrets (`COINGECKO_API_KEY`, `DEMO_PROPOSER_SECRET_KEY`) must be set via `npx wrangler secret put`.
