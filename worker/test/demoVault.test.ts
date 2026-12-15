import { Buffer } from 'node:buffer';
import { readFileSync } from 'node:fs';
import { dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { describe, expect, it, vi } from 'vitest';
import {
  Keypair,
  SystemProgram,
  TransactionMessage,
  VersionedTransaction,
} from '@solana/web3.js';
import * as sqds from '@sqds/multisig';
import { Hono } from 'hono';
import {
  DEVNET_GENESIS_HASH,
  MAINNET_GENESIS_HASH,
  SHARED_TRAP_MINT_KV_KEY,
  DemoVaultError,
  DemoVaultService,
  InMemoryKvStore,
  buildDemoProposalSummaries,
  createDemoRoutes,
  parseProposerKeypair,
  type DemoSessionStatusWithDiagnostics,
  type DemoWorkerEnv,
  type DevnetProvisioningAdapter,
} from '../src/routes/demo';
import {
  DEFAULT_DEVNET_FALLBACK_RPC_URLS,
  DEFAULT_DEVNET_PRIMARY_RPC_URL,
  ResilientSolanaRpcPool,
  RpcPoolExhaustedError,
  resolveDevnetRpcUrls,
  sanitizeErrorText,
  sanitizeRpcHost,
} from '../src/services/rpcPool';
import type { ApiErrorResponse, DemoProvisionStage, DemoSessionStatus } from '../src/types';

const TEST_DIR = dirname(fileURLToPath(import.meta.url));
const WRANGLER_TOML_PATH = resolve(TEST_DIR, '../wrangler.toml');

function makeMockAdapter(overrides: Partial<DevnetProvisioningAdapter> = {}) {
  const proposerKeypair = Keypair.generate();
  const createKey = Keypair.generate().publicKey;
  const [multisigPda] = sqds.getMultisigPda({ createKey });
  const [vaultPda] = sqds.getVaultPda({ multisigPda, index: 0 });
  const trapMint = Keypair.generate().publicKey.toBase58();
  const vaultTrapAta = Keypair.generate().publicKey.toBase58();
  const trapRecipientAta = Keypair.generate().publicKey.toBase58();

  const adapter: DevnetProvisioningAdapter = {
    getProposerPublicKey: vi.fn(() => proposerKeypair.publicKey.toBase58()),
    getGenesisHash: vi.fn(async () => DEVNET_GENESIS_HASH),
    createMultisig2of2: vi.fn(async () => ({
      multisigPda: multisigPda.toBase58(),
      vaultPda: vaultPda.toBase58(),
      signature: 'sig_multisig_create_1',
    })),
    fundVaultAndJudge: vi.fn(async () => ({
      signatures: ['sig_fund_vault_and_judge_1'],
    })),
    ensureDemoAssets: vi.fn(async ({ existingTrapMint, trapRecipient }) => ({
      trapMint: existingTrapMint ?? trapMint,
      vaultTrapAta,
      trapRecipient,
      trapRecipientAta,
      signatures: ['sig_demo_assets_1'],
    })),
    createDemoProposals: vi.fn(async ({ multisigPda: ms }) => ({
      proposals: buildDemoProposalSummaries(ms),
      proposalASig: 'sig_prop_a_1',
      proposalBSig: 'sig_prop_b_1',
    })),
    activateDemoProposals: vi.fn(async () => ({
      signature: 'sig_activate_1',
    })),
    castProposerFirstVotes: vi.fn(async () => ({
      signature: 'sig_first_votes_1',
    })),
    verifyProposalsReady: vi.fn(async () => ({
      proposalAReady: true,
      proposalBReady: true,
    })),
    ...overrides,
  };

  return {
    adapter,
    proposerPubkey: proposerKeypair.publicKey.toBase58(),
    multisigPda: multisigPda.toBase58(),
    vaultPda: vaultPda.toBase58(),
    trapMint,
  };
}

describe('DemoVaultService — Devnet enforcement, state machine & recovery', () => {
  it('strictly enforces DEVNET_GENESIS_HASH and refuses Mainnet RPC', async () => {
    const kv = new InMemoryKvStore();
    const { adapter } = makeMockAdapter({
      getGenesisHash: vi.fn(async () => MAINNET_GENESIS_HASH),
    });
    const service = new DemoVaultService({ kv, adapter });
    const judgeWallet = Keypair.generate().publicKey.toBase58();

    await expect(
      service.createOrResumeSession({
        judgeWallet,
        cluster: 'devnet',
        clientIp: '203.0.113.10',
      })
    ).rejects.toMatchObject({
      statusCode: 403,
      code: 'DEVNET_ONLY_VIOLATION',
    });

    // Must never create multisig or touch funds when genesisHash is Mainnet
    expect(adapter.createMultisig2of2).not.toHaveBeenCalled();
    expect(adapter.fundVaultAndJudge).not.toHaveBeenCalled();
  });

  it('refuses cluster="mainnet-beta" before even querying RPC', async () => {
    const kv = new InMemoryKvStore();
    const { adapter } = makeMockAdapter();
    const service = new DemoVaultService({ kv, adapter });
    const judgeWallet = Keypair.generate().publicKey.toBase58();

    await expect(
      service.createOrResumeSession({
        judgeWallet,
        cluster: 'mainnet-beta',
        clientIp: '203.0.113.10',
      })
    ).rejects.toMatchObject({
      statusCode: 403,
      code: 'DEVNET_ONLY_VIOLATION',
    });

    expect(adapter.getGenesisHash).not.toHaveBeenCalled();
  });

  it('transitions through all 8 state-machine stages in exact order and only marks ready at READY_FOR_JUDGE', async () => {
    const kv = new InMemoryKvStore();
    const { adapter, multisigPda, vaultPda, proposerPubkey } = makeMockAdapter();
    const observedStages: Array<{ stage: DemoProvisionStage; ready: boolean }> = [];

    const service = new DemoVaultService({
      kv,
      adapter,
      generateSessionId: () => 'demo_exact_order',
      onStageChange: (stage, status) => {
        observedStages.push({ stage, ready: status.ready });
      },
    });

    const judgeWallet = Keypair.generate().publicKey.toBase58();
    const status = await service.createOrResumeSession({
      judgeWallet,
      cluster: 'devnet',
      clientIp: '203.0.113.11',
    });

    expect(observedStages.map((s) => s.stage)).toEqual([
      'SESSION_CREATED',
      'MULTISIG_CREATED',
      'VAULT_FUNDED',
      'DEMO_ASSETS_READY',
      'PROPOSALS_CREATED',
      'PROPOSALS_ACTIVATED',
      'FIRST_VOTES_CONFIRMED',
      'READY_FOR_JUDGE',
    ]);

    // Invariant: NEVER ready=true at any pre-final stage
    for (const entry of observedStages.slice(0, -1)) {
      expect(entry.ready).toBe(false);
    }
    expect(observedStages[observedStages.length - 1]).toEqual({
      stage: 'READY_FOR_JUDGE',
      ready: true,
    });

    expect(status.ok).toBe(true);
    expect(status.sessionId).toBe('demo_exact_order');
    expect(status.cluster).toBe('devnet');
    expect(status.judgeWallet).toBe(judgeWallet);
    expect(status.demoProposerWallet).toBe(proposerPubkey);
    expect(status.multisigPda).toBe(multisigPda);
    expect(status.vaultPda).toBe(vaultPda);
    expect(status.stage).toBe('READY_FOR_JUDGE');
    expect(status.ready).toBe(true);
    expect(status.proposals).toHaveLength(2);

    const [propA, propB] = status.proposals;
    expect(propA.label).toBe('PROPOSAL_A_TRAP');
    expect(propA.transactionIndex).toBe('1');
    expect(propA.recommendedAction).toBe('REJECT');
    // Amendment v1.1: QR carries strictly proposal identifiers only
    expect(propA.qrUri).toBe(
      `gatolana://proposal?multisig=${multisigPda}&index=1&cluster=devnet`
    );

    expect(propB.label).toBe('PROPOSAL_B_CLEAN');
    expect(propB.transactionIndex).toBe('2');
    expect(propB.recommendedAction).toBe('APPROVE_AND_EXECUTE');
    expect(propB.qrUri).toBe(
      `gatolana://proposal?multisig=${multisigPda}&index=2&cluster=devnet`
    );
  });

  it('recovers cleanly from mid-provisioning failure without re-creating multisig or re-funding', async () => {
    const kv = new InMemoryKvStore();
    let failActivation = true;
    const { adapter } = makeMockAdapter({
      activateDemoProposals: vi.fn(async () => {
        if (failActivation) {
          failActivation = false;
          throw new Error('Simulated Devnet RPC timeout during proposalActivate');
        }
        return { signature: 'sig_activate_recovered' };
      }),
    });

    const service = new DemoVaultService({
      kv,
      adapter,
      generateSessionId: () => 'demo_recoverable_1',
    });

    const judgeWallet = Keypair.generate().publicKey.toBase58();

    // First attempt fails at PROPOSALS_ACTIVATED
    const failed = await service.createOrResumeSession({
      judgeWallet,
      cluster: 'devnet',
      clientIp: '203.0.113.20',
    });

    expect(failed.stage).toBe('FAILED');
    expect(failed.ready).toBe(false);
    expect(failed.errorMessage).toContain('PROPOSALS_CREATED');
    expect(failed.multisigPda).toBeTruthy();
    expect(failed.proposals).toHaveLength(2);

    // Persisted status in KV must report ready=false
    const polled = await service.getSessionStatus('demo_recoverable_1');
    expect(polled?.stage).toBe('FAILED');
    expect(polled?.ready).toBe(false);

    // Resume via resumeSession — must skip already completed steps!
    const recovered = await service.resumeSession('demo_recoverable_1');
    expect(recovered.stage).toBe('READY_FOR_JUDGE');
    expect(recovered.ready).toBe(true);
    expect(recovered.errorMessage).toBeNull();

    // Crucial idempotency checks: earlier stages executed strictly ONCE
    expect(adapter.createMultisig2of2).toHaveBeenCalledTimes(1);
    expect(adapter.fundVaultAndJudge).toHaveBeenCalledTimes(1);
    expect(adapter.ensureDemoAssets).toHaveBeenCalledTimes(1);
    expect(adapter.createDemoProposals).toHaveBeenCalledTimes(1);
    // Failed step retried once (total 2), downstream steps executed once
    expect(adapter.activateDemoProposals).toHaveBeenCalledTimes(2);
    expect(adapter.castProposerFirstVotes).toHaveBeenCalledTimes(1);
    expect(adapter.verifyProposalsReady).toHaveBeenCalledTimes(1);
  });

  it('NEVER returns ready=true if on-chain proposal or first-vote verification fails', async () => {
    const kv = new InMemoryKvStore();
    let proposalBConfirmed = false;
    const { adapter } = makeMockAdapter({
      verifyProposalsReady: vi.fn(async () => ({
        proposalAReady: true,
        proposalBReady: proposalBConfirmed,
        reason: proposalBConfirmed ? undefined : 'Proposal #2 first vote not yet confirmed',
      })),
    });

    const service = new DemoVaultService({
      kv,
      adapter,
      generateSessionId: () => 'demo_gate_check',
    });
    const judgeWallet = Keypair.generate().publicKey.toBase58();

    const blocked = await service.createOrResumeSession({
      judgeWallet,
      cluster: 'devnet',
      clientIp: '203.0.113.30',
    });
    expect(blocked.ready).toBe(false);
    expect(blocked.stage).toBe('FAILED');
    expect(blocked.errorMessage).toContain('Proposal #2 first vote not yet confirmed');

    // Now on-chain confirmation settles -> resuming via POST /v1/demo/session completes without re-voting
    proposalBConfirmed = true;
    const ready = await service.createOrResumeSession({
      judgeWallet,
      cluster: 'devnet',
      clientIp: '203.0.113.30',
    });
    expect(ready.stage).toBe('READY_FOR_JUDGE');
    expect(ready.ready).toBe(true);
    expect(adapter.castProposerFirstVotes).toHaveBeenCalledTimes(1);
    expect(adapter.verifyProposalsReady).toHaveBeenCalledTimes(2);
  });

  it('reuses cached Devnet Token-2022 trap mint across different judge sessions', async () => {
    const kv = new InMemoryKvStore();
    const { adapter, trapMint } = makeMockAdapter();
    let seq = 0;
    const service = new DemoVaultService({
      kv,
      adapter,
      generateSessionId: () => `demo_reuse_${++seq}`,
    });

    await service.createOrResumeSession({
      judgeWallet: Keypair.generate().publicKey.toBase58(),
      clientIp: '203.0.113.41',
    });
    await service.createOrResumeSession({
      judgeWallet: Keypair.generate().publicKey.toBase58(),
      clientIp: '203.0.113.42',
    });

    expect(adapter.ensureDemoAssets).toHaveBeenNthCalledWith(
      1,
      expect.objectContaining({ existingTrapMint: null })
    );
    expect(adapter.ensureDemoAssets).toHaveBeenNthCalledWith(
      2,
      expect.objectContaining({ existingTrapMint: trapMint })
    );
  });

  it('enforces both IP and wallet rate limits via KV guard', async () => {
    const kv = new InMemoryKvStore();
    const { adapter } = makeMockAdapter();
    let seq = 0;
    const service = new DemoVaultService({
      kv,
      adapter,
      rateLimit: {
        windowSeconds: 3600,
        maxSessionsPerIp: 2,
        maxSessionsPerWallet: 1,
      },
      generateSessionId: () => `demo_rl_${++seq}`,
    });

    const wallet1 = Keypair.generate().publicKey.toBase58();
    const wallet2 = Keypair.generate().publicKey.toBase58();
    const wallet3 = Keypair.generate().publicKey.toBase58();

    // 2 distinct wallets from same IP succeed
    await service.createOrResumeSession({ judgeWallet: wallet1, clientIp: '198.51.100.5' });
    await service.createOrResumeSession({ judgeWallet: wallet2, clientIp: '198.51.100.5' });

    // 3rd distinct wallet from same IP is blocked by IP limit
    await expect(
      service.createOrResumeSession({ judgeWallet: wallet3, clientIp: '198.51.100.5' })
    ).rejects.toMatchObject({
      statusCode: 429,
      code: 'RATE_LIMITED',
      details: expect.objectContaining({ scope: 'ip' }),
    });

    // Same wallet1 forcing new session from a different IP is blocked by wallet limit
    await expect(
      service.createOrResumeSession({
        judgeWallet: wallet1,
        clientIp: '198.51.100.99',
        forceNew: true,
      })
    ).rejects.toMatchObject({
      statusCode: 429,
      code: 'RATE_LIMITED',
      details: expect.objectContaining({ scope: 'wallet' }),
    });
  });

  it('parses proposer secret key in JSON array and base64 formats without leaking secret on error', () => {
    const kp = Keypair.generate();
    const jsonSecret = JSON.stringify(Array.from(kp.secretKey));
    const b64Secret = Buffer.from(kp.secretKey).toString('base64');

    expect(parseProposerKeypair(jsonSecret).publicKey.toBase58()).toBe(kp.publicKey.toBase58());
    expect(parseProposerKeypair(b64Secret).publicKey.toBase58()).toBe(kp.publicKey.toBase58());

    const fakeBadSecret = 'SUPER_SECRET_NEVER_ECHO_12345';
    try {
      parseProposerKeypair(fakeBadSecret);
      expect.unreachable('Should have thrown DemoVaultError');
    } catch (err) {
      expect(err).toBeInstanceOf(DemoVaultError);
      expect((err as DemoVaultError).message).not.toContain(fakeBadSecret);
    }
  });
});

describe('Demo HTTP routes (/v1/demo/*)', () => {
  it('POST /v1/demo/session & GET /v1/demo/status/:sessionId enforce Devnet and support resume=true', async () => {
    const kv = new InMemoryKvStore();
    let failOnce = true;
    const { adapter } = makeMockAdapter({
      castProposerFirstVotes: vi.fn(async () => {
        if (failOnce) {
          failOnce = false;
          throw new Error('Transient Devnet blockhash expired');
        }
        return { signature: 'sig_vote_after_resume' };
      }),
    });

    const service = new DemoVaultService({
      kv,
      adapter,
      generateSessionId: () => 'demo_http_1',
    });

    const testApp = new Hono<{ Bindings: DemoWorkerEnv }>();
    testApp.route(
      '/v1/demo',
      createDemoRoutes({
        createService: () => service,
      })
    );

    const judgeWallet = Keypair.generate().publicKey.toBase58();

    // Mainnet refused -> 403
    const mainnetRes = await testApp.request('/v1/demo/session', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ judgeWallet, cluster: 'mainnet-beta' }),
    });
    expect(mainnetRes.status).toBe(403);
    const mainnetJson = (await mainnetRes.json()) as ApiErrorResponse;
    expect(mainnetJson.ok).toBe(false);
    expect(mainnetJson.error.code).toBe('DEVNET_ONLY_VIOLATION');

    // First Devnet session hits transient failure -> 202 with ready=false
    const firstRes = await testApp.request('/v1/demo/session', {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        'CF-Connecting-IP': '192.0.2.44',
      },
      body: JSON.stringify({ judgeWallet, cluster: 'devnet' }),
    });
    expect(firstRes.status).toBe(202);
    const firstBody = (await firstRes.json()) as DemoSessionStatus;
    expect(firstBody.ok).toBe(true);
    expect(firstBody.sessionId).toBe('demo_http_1');
    expect(firstBody.stage).toBe('FAILED');
    expect(firstBody.ready).toBe(false);

    // Poll with ?resume=true -> recovers to READY_FOR_JUDGE (200)
    const resumeRes = await testApp.request('/v1/demo/status/demo_http_1?resume=true');
    expect(resumeRes.status).toBe(200);
    const resumeBody = (await resumeRes.json()) as DemoSessionStatus;
    expect(resumeBody.stage).toBe('READY_FOR_JUDGE');
    expect(resumeBody.ready).toBe(true);
    expect(resumeBody.proposals).toHaveLength(2);

    // Unknown session -> 404
    const missingRes = await testApp.request('/v1/demo/status/demo_does_not_exist');
    expect(missingRes.status).toBe(404);
  });

  it('POST /v1/demo/session supports resumeSessionId and wallet+resume without duplicating multisig or SOL', async () => {
    const kv = new InMemoryKvStore();
    let failAssetsOnce = true;
    const mockDiagnostics = {
      activeRpcHost: 'devnet.rpcpool.com',
      poolSize: 3,
      failoverCount: 1,
      retryCount: 2,
      totalAttempts: 6,
      endpoints: [],
    };
    const { adapter } = makeMockAdapter({
      getRpcDiagnostics: vi.fn(() => mockDiagnostics),
      ensureDemoAssets: vi.fn(async ({ existingTrapMint, trapRecipient, onTrapMintResolved }) => {
        const mint = existingTrapMint ?? Keypair.generate().publicKey.toBase58();
        await onTrapMintResolved?.(mint);
        if (failAssetsOnce) {
          failAssetsOnce = false;
          throw new Error(
            'RPC 429 from https://secret-rpc.example.com/?api-key=DO_NOT_LEAK_KEY_999'
          );
        }
        return {
          trapMint: mint,
          vaultTrapAta: Keypair.generate().publicKey.toBase58(),
          trapRecipient,
          trapRecipientAta: Keypair.generate().publicKey.toBase58(),
          signatures: ['sig_assets_recovered'],
        };
      }),
    });

    const service = new DemoVaultService({
      kv,
      adapter,
      generateSessionId: () => 'demo_resume_by_id',
    });

    const testApp = new Hono<{ Bindings: DemoWorkerEnv }>();
    testApp.route(
      '/v1/demo',
      createDemoRoutes({
        createService: () => service,
      })
    );

    const judgeWallet = Keypair.generate().publicKey.toBase58();
    const otherWallet = Keypair.generate().publicKey.toBase58();

    // 1. Initial call fails at DEMO_ASSETS_READY after MULTISIG_CREATED and VAULT_FUNDED checkpoints
    const firstRes = await testApp.request('/v1/demo/session', {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        'CF-Connecting-IP': '198.51.100.77',
      },
      body: JSON.stringify({ judgeWallet, cluster: 'devnet' }),
    });
    expect(firstRes.status).toBe(202);
    expect(firstRes.headers.get('X-Gatolana-Rpc-Host')).toBe('devnet.rpcpool.com');
    const firstBody = (await firstRes.json()) as DemoSessionStatusWithDiagnostics;
    expect(firstBody.stage).toBe('FAILED');
    expect(firstBody.ready).toBe(false);
    expect(firstBody.lastCompletedStage).toBe('VAULT_FUNDED');
    expect(firstBody.errorMessage).not.toContain('DO_NOT_LEAK_KEY_999');
    expect(firstBody.rpcDiagnostics?.activeRpcHost).toBe('devnet.rpcpool.com');

    // Shared trap mint was already cached in KV under demo:shared_trap_mint_v2 via onTrapMintResolved
    const cachedMint = await kv.get(SHARED_TRAP_MINT_KV_KEY);
    expect(cachedMint).toBeTruthy();

    // 2. Resuming with another wallet's judgeWallet + this resumeSessionId is refused (403)
    const hijackRes = await testApp.request('/v1/demo/session', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        resumeSessionId: 'demo_resume_by_id',
        judgeWallet: otherWallet,
        cluster: 'devnet',
      }),
    });
    expect(hijackRes.status).toBe(403);

    // 3. Resume via POST /v1/demo/session with { resumeSessionId } skips completed stages cleanly
    const resumedRes = await testApp.request('/v1/demo/session', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ resumeSessionId: 'demo_resume_by_id', cluster: 'devnet' }),
    });
    expect(resumedRes.status).toBe(200);
    const resumedBody = (await resumedRes.json()) as DemoSessionStatusWithDiagnostics;
    expect(resumedBody.stage).toBe('READY_FOR_JUDGE');
    expect(resumedBody.ready).toBe(true);
    expect(resumedBody.lastCompletedStage).toBe('READY_FOR_JUDGE');
    expect(resumedBody.proposals).toHaveLength(2);

    // Multisig and SOL funding executed strictly ONCE (zero duplicate SOL!)
    expect(adapter.createMultisig2of2).toHaveBeenCalledTimes(1);
    expect(adapter.fundVaultAndJudge).toHaveBeenCalledTimes(1);
    expect(adapter.ensureDemoAssets).toHaveBeenCalledTimes(2);

    // 4. Subsequent POST with { judgeWallet, resume: true } returns the ready session idempotently
    const repeatRes = await testApp.request('/v1/demo/session', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ judgeWallet, resume: true, cluster: 'devnet' }),
    });
    expect(repeatRes.status).toBe(200);
    const repeatBody = (await repeatRes.json()) as DemoSessionStatusWithDiagnostics;
    expect(repeatBody.sessionId).toBe('demo_resume_by_id');
    expect(repeatBody.ready).toBe(true);
    expect(adapter.createMultisig2of2).toHaveBeenCalledTimes(1);
    expect(adapter.fundVaultAndJudge).toHaveBeenCalledTimes(1);
    expect(adapter.createDemoProposals).toHaveBeenCalledTimes(1);
  });

  it('POST /v1/demo/session supports { judgeWallet, resume: true } recovery from KV checkpoint', async () => {
    const kv = new InMemoryKvStore();
    let failProposalsOnce = true;
    const { adapter } = makeMockAdapter({
      createDemoProposals: vi.fn(async ({ multisigPda }) => {
        if (failProposalsOnce) {
          failProposalsOnce = false;
          throw new Error('503 Service Unavailable during proposalCreate');
        }
        return {
          proposals: buildDemoProposalSummaries(multisigPda),
          proposalASig: 'sig_a_recovered',
          proposalBSig: 'sig_b_recovered',
        };
      }),
    });

    const service = new DemoVaultService({
      kv,
      adapter,
      rateLimit: { maxSessionsPerIp: 1, maxSessionsPerWallet: 1, windowSeconds: 3600 },
      generateSessionId: () => 'demo_wallet_resume_1',
    });

    const testApp = new Hono<{ Bindings: DemoWorkerEnv }>();
    testApp.route('/v1/demo', createDemoRoutes({ createService: () => service }));

    const judgeWallet = Keypair.generate().publicKey.toBase58();

    const first = await testApp.request('/v1/demo/session', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', 'CF-Connecting-IP': '198.51.100.88' },
      body: JSON.stringify({ judgeWallet, cluster: 'devnet' }),
    });
    expect(first.status).toBe(202);
    const firstJson = (await first.json()) as DemoSessionStatusWithDiagnostics;
    expect(firstJson.stage).toBe('FAILED');
    expect(firstJson.lastCompletedStage).toBe('DEMO_ASSETS_READY');

    // Resume via { judgeWallet, resume: true } even when rate limit is 1/window!
    const resumed = await testApp.request('/v1/demo/session', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', 'CF-Connecting-IP': '198.51.100.88' },
      body: JSON.stringify({ judgeWallet, resume: true, cluster: 'devnet' }),
    });
    expect(resumed.status).toBe(200);
    const resumedJson = (await resumed.json()) as DemoSessionStatusWithDiagnostics;
    expect(resumedJson.stage).toBe('READY_FOR_JUDGE');
    expect(resumedJson.ready).toBe(true);
    expect(adapter.createMultisig2of2).toHaveBeenCalledTimes(1);
    expect(adapter.fundVaultAndJudge).toHaveBeenCalledTimes(1);
    expect(adapter.ensureDemoAssets).toHaveBeenCalledTimes(1);
    expect(adapter.createDemoProposals).toHaveBeenCalledTimes(2);
  });
});

describe('KV Checkpoint Persistence & Shared Trap Mint v2', () => {
  it('persists a KV checkpoint after EVERY single stage and caches shared trap mint under demo:shared_trap_mint_v2', async () => {
    const kv = new InMemoryKvStore();
    const persistedStages: Array<{ stage: DemoProvisionStage; lastCompleted: DemoProvisionStage; ready: boolean }> = [];
    const originalPut = kv.put.bind(kv);
    vi.spyOn(kv, 'put').mockImplementation(async (key, value, options) => {
      if (key === 'demo:session:demo_kv_stages') {
        const parsed = JSON.parse(value) as {
          status: DemoSessionStatus;
          lastCompletedStage: DemoProvisionStage;
        };
        persistedStages.push({
          stage: parsed.status.stage,
          lastCompleted: parsed.lastCompletedStage,
          ready: parsed.status.ready,
        });
      }
      return originalPut(key, value, options);
    });

    const { adapter, trapMint } = makeMockAdapter();
    const service = new DemoVaultService({
      kv,
      adapter,
      generateSessionId: () => 'demo_kv_stages',
    });

    const status = await service.createOrResumeSession({
      judgeWallet: Keypair.generate().publicKey.toBase58(),
      cluster: 'devnet',
      clientIp: '203.0.113.55',
    });

    expect(status.ready).toBe(true);
    expect(persistedStages.map((e) => e.stage)).toEqual([
      'SESSION_CREATED',
      'MULTISIG_CREATED',
      'VAULT_FUNDED',
      'DEMO_ASSETS_READY',
      'PROPOSALS_CREATED',
      'PROPOSALS_ACTIVATED',
      'FIRST_VOTES_CONFIRMED',
      'READY_FOR_JUDGE',
    ]);
    expect(persistedStages.map((e) => e.lastCompleted)).toEqual([
      'SESSION_CREATED',
      'MULTISIG_CREATED',
      'VAULT_FUNDED',
      'DEMO_ASSETS_READY',
      'PROPOSALS_CREATED',
      'PROPOSALS_ACTIVATED',
      'FIRST_VOTES_CONFIRMED',
      'READY_FOR_JUDGE',
    ]);
    for (const preFinal of persistedStages.slice(0, -1)) {
      expect(preFinal.ready).toBe(false);
    }
    expect(persistedStages[persistedStages.length - 1].ready).toBe(true);

    expect(SHARED_TRAP_MINT_KV_KEY).toBe('demo:shared_trap_mint_v2');
    expect(await kv.get('demo:shared_trap_mint_v2')).toBe(trapMint);
  });

  it('refuses READY_FOR_JUDGE if Proposal A is not confirmed even when Proposal B is confirmed', async () => {
    const kv = new InMemoryKvStore();
    const { adapter } = makeMockAdapter({
      verifyProposalsReady: vi.fn(async () => ({
        proposalAReady: false,
        proposalBReady: true,
        reason: 'Proposal #1 status=Active, proposerVoteConfirmed=false',
      })),
    });

    const service = new DemoVaultService({
      kv,
      adapter,
      generateSessionId: () => 'demo_prop_a_unconfirmed',
    });

    const res = await service.createOrResumeSession({
      judgeWallet: Keypair.generate().publicKey.toBase58(),
      cluster: 'devnet',
      clientIp: '203.0.113.56',
    });
    expect(res.ready).toBe(false);
    expect(res.stage).toBe('FAILED');
    expect(res.lastCompletedStage).toBe('FIRST_VOTES_CONFIRMED');
  });
});

describe('OnFinality Removal & wrangler.toml Devnet RPC Pool Configuration', () => {
  it('removes deprecated OnFinality & Tatum hosts from wrangler.toml and prioritizes secret RPC URLs cleanly', () => {
    const forbiddenHost = ['onfinality', 'io'].join('.');
    const forbiddenTatum = ['tatum', 'io'].join('.');
    const wranglerToml = readFileSync(WRANGLER_TOML_PATH, 'utf8');

    expect(wranglerToml.toLowerCase()).not.toContain(forbiddenHost);
    expect(wranglerToml.toLowerCase()).not.toContain(forbiddenTatum);
    expect(wranglerToml).not.toMatch(/^SOLANA_DEVNET_RPC_URL\s*=/m);
    expect(wranglerToml).not.toMatch(/^SOLANA_MAINNET_RPC_URL\s*=/m);
    expect(wranglerToml).toContain('SOLANA_DEVNET_RPC_SECRET_URL');
    expect(wranglerToml).toContain('SOLANA_MAINNET_RPC_SECRET_URL');
    expect(wranglerToml).toContain(
      'SOLANA_DEVNET_RPC_FALLBACK_URLS = "https://api.devnet.solana.com,https://devnet.rpcpool.com,https://api.zan.top/solana-devnet"'
    );

    const resolvedDefaults = resolveDevnetRpcUrls({});
    expect(resolvedDefaults[0]).toBe(DEFAULT_DEVNET_PRIMARY_RPC_URL);
    expect(resolvedDefaults).toEqual([
      'https://api.devnet.solana.com',
      'https://devnet.rpcpool.com',
      'https://api.zan.top/solana-devnet',
    ]);
    for (const url of [...DEFAULT_DEVNET_FALLBACK_RPC_URLS, ...resolvedDefaults]) {
      expect(url.toLowerCase()).not.toContain(forbiddenHost);
      expect(url.toLowerCase()).not.toContain(forbiddenTatum);
    }
  });

  it('orders and deduplicates secret primary + public + fallback RPC URLs cleanly', () => {
    const urls = resolveDevnetRpcUrls({
      SOLANA_DEVNET_RPC_SECRET_URL: 'https://secret-helius.example.com/?api-key=secret123',
      SOLANA_DEVNET_RPC_URL: 'https://custom-primary.example.com/?api-key=abc123',
      SOLANA_DEVNET_RPC_FALLBACK_URLS:
        'https://api.zan.top/solana-devnet, https://api.devnet.solana.com, https://api.zan.top/solana-devnet/',
    });
    expect(urls).toEqual([
      'https://secret-helius.example.com/?api-key=secret123',
      'https://custom-primary.example.com/?api-key=abc123',
      'https://api.zan.top/solana-devnet',
      'https://api.devnet.solana.com',
      'https://devnet.rpcpool.com',
    ]);
  });
});

describe('ResilientSolanaRpcPool — 429 immediate failover, retry, budget cap, sanitization & wrappers', () => {
  it('immediately fails over on HTTP 429 without retrying the rate-limited endpoint', async () => {
    const sleepCalls: number[] = [];
    const hitUrls: string[] = [];

    const mockFetch: typeof fetch = vi.fn(async (input) => {
      const url = String(input);
      hitUrls.push(url);
      if (url.includes('rpc-primary.example.com')) {
        return new Response('Too Many Requests', { status: 429 });
      }
      return new Response(
        JSON.stringify({
          jsonrpc: '2.0',
          id: 1,
          result: {
            context: { slot: 12345 },
            value: {
              blockhash: '11111111111111111111111111111111',
              lastValidBlockHeight: 999999,
            },
          },
        }),
        { status: 200, headers: { 'Content-Type': 'application/json' } }
      );
    }) as typeof fetch;

    const pool = new ResilientSolanaRpcPool({
      urls: [
        'https://rpc-primary.example.com/?api-key=SECRET_PRIMARY_KEY',
        'https://rpc-secondary.example.com/v2/SECRET_PATH_TOKEN',
      ],
      fetchFn: mockFetch,
      sleep: async (ms) => {
        sleepCalls.push(ms);
      },
      random: () => 0.5, // Deterministic +12.5% jitter -> 350+43=393ms, 900+112=1012ms
    });

    const bh = await pool.getLatestBlockhash('confirmed');
    expect(bh.blockhash).toBe('11111111111111111111111111111111');
    expect(bh.lastValidBlockHeight).toBe(999999);

    // Primary tried once on 429, then failed over immediately to secondary with zero retries
    expect(hitUrls).toEqual([
      'https://rpc-primary.example.com/?api-key=SECRET_PRIMARY_KEY',
      'https://rpc-secondary.example.com/v2/SECRET_PATH_TOKEN',
    ]);
    expect(sleepCalls).toHaveLength(0);

    const diag = pool.getDiagnostics();
    expect(diag.activeRpcHost).toBe('rpc-secondary.example.com');
    expect(diag.retryCount).toBe(0);
    expect(diag.failoverCount).toBe(1);
    expect(diag.totalAttempts).toBe(2);
    expect(JSON.stringify(diag)).not.toContain('SECRET_PRIMARY_KEY');
    expect(JSON.stringify(diag)).not.toContain('SECRET_PATH_TOKEN');

    // Subsequent call stays pinned to healthy secondary endpoint with 0 extra 429 hits
    hitUrls.length = 0;
    await pool.getLatestBlockhash('confirmed');
    expect(hitUrls).toEqual(['https://rpc-secondary.example.com/v2/SECRET_PATH_TOKEN']);
  });

  it('retries and fails over on HTTP 502/503/504, timeout, and JSON-RPC rate-limit errors', async () => {
    let ep1Calls = 0;
    let ep2Calls = 0;

    const mockFetch: typeof fetch = vi.fn(async (input) => {
      const url = String(input);
      if (url.includes('ep1.example.com')) {
        ep1Calls += 1;
        if (ep1Calls === 1) return new Response('Bad Gateway', { status: 502 });
        if (ep1Calls === 2) return new Response('Service Unavailable', { status: 503 });
        return new Response(
          JSON.stringify({
            jsonrpc: '2.0',
            id: 1,
            error: { code: -32005, message: 'Too many requests, rate limit exceeded' },
          }),
          { status: 200 }
        );
      }
      if (url.includes('ep2.example.com')) {
        ep2Calls += 1;
        if (ep2Calls === 1) throw new Error('Request timed out');
        return new Response('Gateway Timeout', { status: 504 });
      }
      return new Response(
        JSON.stringify({ jsonrpc: '2.0', id: 1, result: DEVNET_GENESIS_HASH }),
        { status: 200 }
      );
    }) as typeof fetch;

    const pool = new ResilientSolanaRpcPool({
      urls: [
        'https://ep1.example.com',
        'https://ep2.example.com',
        'https://ep3.example.com',
      ],
      fetchFn: mockFetch,
      sleep: async () => {},
      random: () => 0,
    });

    const genesis = await pool.getGenesisHash();
    expect(genesis).toBe(DEVNET_GENESIS_HASH);
    expect(ep1Calls).toBe(3);
    expect(ep2Calls).toBe(3);
    expect(pool.getActiveRpcHost()).toBe('ep3.example.com');
    expect(pool.getDiagnostics().failoverCount).toBe(2);
  });

  it('enforces overall wall-clock budget cap and scrubs secrets from exhausted error messages', async () => {
    let fakeNow = 10_000;
    const mockFetch: typeof fetch = vi.fn(async () => {
      fakeNow += 400;
      return new Response(
        'Overloaded at https://user:TOP_SECRET_PW@guarded.example.com/?api-key=TOP_SECRET_API_KEY',
        { status: 503 }
      );
    }) as typeof fetch;

    const pool = new ResilientSolanaRpcPool({
      urls: [
        'https://user:TOP_SECRET_PW@guarded.example.com/?api-key=TOP_SECRET_API_KEY',
        'https://backup.example.com/v2/TOP_SECRET_PATH',
      ],
      wallClockBudgetMs: 1_500,
      fetchFn: mockFetch,
      now: () => fakeNow,
      sleep: async (ms) => {
        fakeNow += ms;
      },
      random: () => 0,
    });

    await expect(pool.getBalance(Keypair.generate().publicKey)).rejects.toThrow(
      RpcPoolExhaustedError
    );

    try {
      await pool.getBalance(Keypair.generate().publicKey);
      expect.unreachable('Expected RpcPoolExhaustedError');
    } catch (err) {
      expect(err).toBeInstanceOf(RpcPoolExhaustedError);
      const exhausted = err as RpcPoolExhaustedError;
      expect(exhausted.budgetExceeded).toBe(true);
      expect(exhausted.message).toContain('guarded.example.com:');
      expect(exhausted.message).not.toContain('TOP_SECRET_PW');
      expect(exhausted.message).not.toContain('TOP_SECRET_API_KEY');
      expect(exhausted.message).not.toContain('TOP_SECRET_PATH');
      expect(JSON.stringify(exhausted.diagnostics)).not.toContain('TOP_SECRET');
    }

    expect(sanitizeRpcHost('https://u:p@my-node.example.com:8899/secret/path?api-key=xyz')).toBe(
      'my-node.example.com:8899'
    );
    expect(
      sanitizeErrorText('failed calling https://rpc.example.com/?api-key=ABC123 token=XYZ999')
    ).toBe('failed calling rpc.example.com token=[REDACTED]');
  });

  it('wraps sendRawTransaction (already-processed recovery), confirmTransaction, getAccountInfo, getBalance, and graceful requestAirdrop', async () => {
    const payer = Keypair.generate();
    const recipient = Keypair.generate();
    const msg = new TransactionMessage({
      payerKey: payer.publicKey,
      recentBlockhash: '11111111111111111111111111111111',
      instructions: [
        SystemProgram.transfer({
          fromPubkey: payer.publicKey,
          toPubkey: recipient.publicKey,
          lamports: 1_000,
        }),
      ],
    }).compileToV0Message();
    const signedTx = new VersionedTransaction(msg);
    signedTx.sign([payer]);
    const rawBytes = signedTx.serialize();

    let statusPolls = 0;
    let fakeNow = 50_000;

    const mockFetch: typeof fetch = vi.fn(async (_input, init) => {
      const body = JSON.parse(String(init?.body)) as { method: string; params: unknown[] };
      switch (body.method) {
        case 'sendTransaction':
          return new Response(
            JSON.stringify({
              jsonrpc: '2.0',
              id: 1,
              error: { code: -32002, message: 'This transaction has already been processed' },
            }),
            { status: 200 }
          );
        case 'getSignatureStatuses':
          statusPolls += 1;
          return new Response(
            JSON.stringify({
              jsonrpc: '2.0',
              id: 1,
              result: {
                context: { slot: 555 },
                value: [
                  statusPolls === 1
                    ? null
                    : { slot: 556, confirmations: 1, err: null, confirmationStatus: 'confirmed' },
                ],
              },
            }),
            { status: 200 }
          );
        case 'getAccountInfo':
          return new Response(
            JSON.stringify({
              jsonrpc: '2.0',
              id: 1,
              result: {
                context: { slot: 556 },
                value: {
                  data: [Buffer.from([1, 2, 3, 4]).toString('base64'), 'base64'],
                  executable: false,
                  lamports: 42_000,
                  owner: SystemProgram.programId.toBase58(),
                  rentEpoch: 0,
                },
              },
            }),
            { status: 200 }
          );
        case 'getBalance':
          return new Response(
            JSON.stringify({
              jsonrpc: '2.0',
              id: 1,
              result: { context: { slot: 556 }, value: 75_000_000 },
            }),
            { status: 200 }
          );
        case 'requestAirdrop':
          return new Response('Faucet rate limited', { status: 429 });
        default:
          throw new Error(`Unexpected RPC method: ${body.method}`);
      }
    }) as typeof fetch;

    const pool = new ResilientSolanaRpcPool({
      urls: ['https://rpc-ok.example.com'],
      fetchFn: mockFetch,
      confirmInitialDelayMs: 0,
      confirmPollIntervalMs: 100,
      now: () => fakeNow,
      sleep: async (ms) => {
        fakeNow += ms;
      },
      random: () => 0,
    });

    // sendRawTransaction recovers signature when transaction was already processed
    const recoveredSig = await pool.sendRawTransaction(rawBytes);
    expect(recoveredSig).toMatch(/^[1-9A-HJ-NP-Za-km-z]{64,90}$/);

    // confirmTransaction polls getSignatureStatuses until confirmed
    const confirmation = await pool.confirmTransaction({
      signature: recoveredSig,
      commitment: 'confirmed',
    });
    expect(confirmation.confirmed).toBe(true);
    expect(confirmation.err).toBeNull();
    expect(confirmation.confirmationStatus).toBe('confirmed');
    expect(statusPolls).toBe(2);

    // getAccountInfo decodes base64 Buffer and owner PublicKey
    const acct = await pool.getAccountInfo(payer.publicKey);
    expect(acct).not.toBeNull();
    expect(acct?.lamports).toBe(42_000);
    expect(acct?.owner.equals(SystemProgram.programId)).toBe(true);
    expect(Array.from(acct?.data ?? [])).toEqual([1, 2, 3, 4]);

    // getBalance returns lamports
    expect(await pool.getBalance(payer.publicKey)).toBe(75_000_000);

    // requestAirdrop degrades gracefully on Devnet faucet 429 without throwing
    const airdrop = await pool.requestAirdrop(payer.publicKey, 100_000_000);
    expect(airdrop.ok).toBe(false);
    expect(airdrop.signature).toBeNull();
    expect(airdrop.error).toBeTruthy();
    expect(airdrop.rpcHost).toBe('rpc-ok.example.com');
  });
});
