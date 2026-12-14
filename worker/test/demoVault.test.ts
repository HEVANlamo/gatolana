import { Buffer } from 'node:buffer';
import { describe, expect, it, vi } from 'vitest';
import { Keypair } from '@solana/web3.js';
import * as sqds from '@sqds/multisig';
import { Hono } from 'hono';
import {
  DEVNET_GENESIS_HASH,
  MAINNET_GENESIS_HASH,
  DemoVaultError,
  DemoVaultService,
  InMemoryKvStore,
  buildDemoProposalSummaries,
  createDemoRoutes,
  parseProposerKeypair,
  type DemoWorkerEnv,
  type DevnetProvisioningAdapter,
} from '../src/routes/demo';
import type { ApiErrorResponse, DemoProvisionStage, DemoSessionStatus } from '../src/types';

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
});
