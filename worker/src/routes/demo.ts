/**
 * Per-Session Solana Devnet Demo Vault service & Hono sub-router.
 *
 * Mounted in `worker/src/index.ts` via:
 *   `app.route('/v1/demo', demoRoutes);`
 *
 * Endpoints:
 *   - POST /v1/demo/session            (Create or resume per-judge 2-of-2 Squads v4 Devnet Vault)
 *   - GET  /v1/demo/status/:sessionId  (Poll or resume recoverable state-machine progress)
 *
 * Architecture Amendment v1.1 guarantees:
 *   - Strictly verifies `genesisHash === DEVNET_GENESIS_HASH` and refuses Mainnet.
 *   - Enforces IP + wallet rate limits via Cloudflare KV (with in-memory fallback).
 *   - Persists recoverable state machine:
 *       SESSION_CREATED -> MULTISIG_CREATED -> VAULT_FUNDED -> DEMO_ASSETS_READY
 *       -> PROPOSALS_CREATED -> PROPOSALS_ACTIVATED -> FIRST_VOTES_CONFIRMED -> READY_FOR_JUDGE
 *   - NEVER reports `ready: true` until both proposals are Active and DemoProposer's
 *     first votes are confirmed on-chain.
 */

import { Buffer } from 'node:buffer';
import { Hono } from 'hono';
import {
  Keypair,
  PublicKey,
  SystemProgram,
  TransactionInstruction,
  TransactionMessage,
  VersionedTransaction,
} from '@solana/web3.js';
import {
  ExtensionType,
  TOKEN_2022_PROGRAM_ID,
  createApproveInstruction,
  createAssociatedTokenAccountIdempotentInstruction,
  createInitializeMintInstruction,
  createInitializePermanentDelegateInstruction,
  createInitializeTransferFeeConfigInstruction,
  createMintToInstruction,
  createTransferCheckedInstruction,
  getAssociatedTokenAddressSync,
  getMintLen,
  getPermanentDelegate,
  getTransferFeeConfig,
  unpackAccount,
  unpackMint,
} from '@solana/spl-token';
import * as sqds from '@sqds/multisig';
import {
  DEFAULT_DEVNET_PRIMARY_RPC_URL,
  ResilientSolanaRpcPool,
  sanitizeErrorText,
  type RpcPoolDiagnostics,
} from '../services/rpcPool';
import type {
  ApiErrorBody,
  ApiErrorResponse,
  CreateDemoSessionRequest,
  DemoProposalSummary,
  DemoProvisionStage,
  DemoSessionStatus,
  SolanaCluster,
  WorkerEnv,
} from '../types';

export const DEVNET_GENESIS_HASH = 'EtWTRABZaYq6iMfeYKouRu166VU2xqa1wcaWoxPkrZBG';
export const MAINNET_GENESIS_HASH = '5eykt4UsFv8P8NJdTREpY1vzqKqZKvdpKuc147Dw2N9d';
export const DEFAULT_DEVNET_RPC_URL = DEFAULT_DEVNET_PRIMARY_RPC_URL;
export const SHARED_TRAP_MINT_KV_KEY = 'demo:shared_trap_mint_v2';

export const DEMO_PROVISION_STAGES: readonly DemoProvisionStage[] = [
  'SESSION_CREATED',
  'MULTISIG_CREATED',
  'VAULT_FUNDED',
  'DEMO_ASSETS_READY',
  'PROPOSALS_CREATED',
  'PROPOSALS_ACTIVATED',
  'FIRST_VOTES_CONFIRMED',
  'READY_FOR_JUDGE',
] as const;

export const PROPOSAL_A_INDEX = 1n;
export const PROPOSAL_B_INDEX = 2n;

export const DEMO_TRAP_DECIMALS = 6;
export const DEMO_TRAP_TRANSFER_FEE_BPS = 500; // 5.00%
export const DEMO_TRAP_MAX_FEE_RAW = 50_000_000n; // 50 tokens
export const DEMO_TRAP_INITIAL_MINT_RAW = 2_000_000_000n; // 2,000 tokens
export const DEMO_TRAP_TRANSFER_RAW = 1_000_000_000n; // 1,000 tokens
export const DEMO_TRAP_APPROVE_RAW = 5_000_000_000n; // 5,000 tokens

export const DEMO_VAULT_FUND_LAMPORTS = 60_000_000; // 0.06 SOL
export const DEMO_JUDGE_MIN_BALANCE_LAMPORTS = 20_000_000; // 0.02 SOL
export const DEMO_JUDGE_TOPUP_LAMPORTS = 20_000_000; // 0.02 SOL
export const DEMO_CLEAN_TRANSFER_LAMPORTS = 50_000_000; // 0.05 SOL

export type DemoWorkerEnv = WorkerEnv & {
  SOLANA_DEVNET_RPC_FALLBACK_URLS?: string;
  DEMO_KV?: KVNamespace;
  GATOLANA_KV?: KVNamespace;
  DEMO_TRAP_MINT?: string;
};

export interface DemoRpcDiagnostics {
  activeRpcHost: string;
  poolSize: number;
  failoverCount: number;
  retryCount: number;
  totalAttempts: number;
}

export type DemoSessionStatusWithDiagnostics = DemoSessionStatus & {
  lastCompletedStage?: DemoProvisionStage;
  rpcDiagnostics?: DemoRpcDiagnostics;
};

export interface CreateOrResumeDemoSessionRequest extends Partial<CreateDemoSessionRequest> {
  resumeSessionId?: string;
  resume?: boolean;
  forceNew?: boolean;
}

export interface DemoKvStore {
  get(key: string): Promise<string | null>;
  put(key: string, value: string, options?: { expirationTtl?: number }): Promise<void>;
  delete?(key: string): Promise<void>;
}

interface MemoryKvEntry {
  value: string;
  expiresAtMs: number | null;
}

export class InMemoryKvStore implements DemoKvStore {
  private readonly store = new Map<string, MemoryKvEntry>();

  constructor(private readonly nowMs: () => number = () => Date.now()) {}

  async get(key: string): Promise<string | null> {
    const entry = this.store.get(key);
    if (!entry) return null;
    if (entry.expiresAtMs !== null && this.nowMs() >= entry.expiresAtMs) {
      this.store.delete(key);
      return null;
    }
    return entry.value;
  }

  async put(
    key: string,
    value: string,
    options?: { expirationTtl?: number }
  ): Promise<void> {
    const expiresAtMs =
      options?.expirationTtl !== undefined
        ? this.nowMs() + Math.max(1, options.expirationTtl) * 1000
        : null;
    this.store.set(key, { value, expiresAtMs });
  }

  async delete(key: string): Promise<void> {
    this.store.delete(key);
  }

  clear(): void {
    this.store.clear();
  }
}

const defaultFallbackKvStore = new InMemoryKvStore();

export function createDemoKvStore(env?: DemoWorkerEnv): DemoKvStore {
  const kv = env?.GATOLANA_KV ?? env?.DEMO_KV;
  if (kv) {
    return {
      get: (key) => kv.get(key),
      put: (key, value, options) => kv.put(key, value, options),
      delete: (key) => kv.delete(key),
    };
  }
  return defaultFallbackKvStore;
}

export class DemoVaultError extends Error {
  public readonly statusCode: number;
  public readonly code: string;
  public readonly retryable: boolean;
  public readonly details?: Record<string, string>;

  constructor(params: {
    statusCode: number;
    code: string;
    message: string;
    retryable?: boolean;
    details?: Record<string, string>;
  }) {
    super(params.message);
    this.name = 'DemoVaultError';
    this.statusCode = params.statusCode;
    this.code = params.code;
    this.retryable = params.retryable ?? false;
    this.details = params.details;
  }

  toApiErrorBody(): ApiErrorBody {
    return {
      code: this.code,
      message: this.message,
      retryable: this.retryable,
      ...(this.details ? { details: this.details } : {}),
    };
  }
}

export interface RateLimitConfig {
  windowSeconds: number;
  maxSessionsPerIp: number;
  maxSessionsPerWallet: number;
}

export const DEFAULT_RATE_LIMIT_CONFIG: RateLimitConfig = {
  windowSeconds: 3600,
  maxSessionsPerIp: 15,
  maxSessionsPerWallet: 3,
};

interface RateLimitCounter {
  count: number;
  windowStartMs: number;
}

export interface PersistedDemoSession {
  status: DemoSessionStatus;
  lastCompletedStage: DemoProvisionStage;
  trapMint: string | null;
  vaultTrapAta: string | null;
  trapRecipient: string;
  trapRecipientAta: string | null;
  cleanRecipient: string;
  proposalASig: string | null;
  proposalBSig: string | null;
  activationSig: string | null;
  firstVoteSig: string | null;
  attempts: number;
  rpcDiagnostics?: DemoRpcDiagnostics;
}

export interface MultisigProvisionResult {
  multisigPda: string;
  vaultPda: string;
  signature: string;
}

export interface FundVaultResult {
  signatures: string[];
}

export interface DemoAssetsResult {
  trapMint: string;
  vaultTrapAta: string;
  trapRecipient: string;
  trapRecipientAta: string;
  signatures: string[];
}

export interface ProposalsCreatedResult {
  proposals: DemoProposalSummary[];
  proposalASig: string;
  proposalBSig: string;
}

export interface VerificationResult {
  proposalAReady: boolean;
  proposalBReady: boolean;
  reason?: string;
}

export interface DevnetProvisioningAdapter {
  getProposerPublicKey(): string;
  getGenesisHash(): Promise<string>;
  getRpcDiagnostics?(): RpcPoolDiagnostics;
  createMultisig2of2(params: {
    judgeWallet: string;
  }): Promise<MultisigProvisionResult>;
  fundVaultAndJudge(params: {
    vaultPda: string;
    judgeWallet: string;
  }): Promise<FundVaultResult>;
  ensureDemoAssets(params: {
    vaultPda: string;
    existingTrapMint: string | null;
    trapRecipient: string;
    onTrapMintResolved?: (trapMint: string) => Promise<void>;
  }): Promise<DemoAssetsResult>;
  createDemoProposals(params: {
    multisigPda: string;
    vaultPda: string;
    trapMint: string;
    vaultTrapAta: string;
    trapRecipient: string;
    trapRecipientAta: string;
    cleanRecipient: string;
  }): Promise<ProposalsCreatedResult>;
  activateDemoProposals(params: {
    multisigPda: string;
    transactionIndexes: bigint[];
  }): Promise<{ signature: string }>;
  castProposerFirstVotes(params: {
    multisigPda: string;
    transactionIndexes: bigint[];
  }): Promise<{ signature: string }>;
  verifyProposalsReady(params: {
    multisigPda: string;
    proposerWallet: string;
    transactionIndexes: bigint[];
  }): Promise<VerificationResult>;
}

const BASE58_ALPHABET = '123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz';
const BASE58_MAP = new Map([...BASE58_ALPHABET].map((ch, i) => [ch, i]));

function decodeBase58Bytes(input: string): Uint8Array {
  const trimmed = input.trim();
  if (!trimmed) {
    throw new Error('Empty base58 input');
  }
  const bytes: number[] = [0];
  for (const ch of trimmed) {
    const val = BASE58_MAP.get(ch);
    if (val === undefined) {
      throw new Error(`Invalid base58 character: ${ch}`);
    }
    let carry = val;
    for (let i = 0; i < bytes.length; i++) {
      carry += bytes[i] * 58;
      bytes[i] = carry & 0xff;
      carry >>= 8;
    }
    while (carry > 0) {
      bytes.push(carry & 0xff);
      carry >>= 8;
    }
  }
  let leadingZeros = 0;
  for (const ch of trimmed) {
    if (ch === '1') leadingZeros++;
    else break;
  }
  const out = new Uint8Array(leadingZeros + bytes.length);
  for (let i = 0; i < bytes.length; i++) {
    out[leadingZeros + i] = bytes[bytes.length - 1 - i];
  }
  return out;
}

export function parseProposerKeypair(rawSecret: string | undefined): Keypair {
  const trimmed = rawSecret?.trim();
  if (!trimmed) {
    throw new DemoVaultError({
      statusCode: 503,
      code: 'PROVISIONING_FAILED',
      message:
        'Demo proposer signer is not configured on this worker. Configure DEMO_PROPOSER_SECRET_KEY via wrangler secret put.',
      retryable: false,
    });
  }

  try {
    if (trimmed.startsWith('[')) {
      const parsed = JSON.parse(trimmed) as unknown;
      if (!Array.isArray(parsed) || parsed.length !== 64) {
        throw new Error('JSON secret key must be a 64-byte integer array');
      }
      return Keypair.fromSecretKey(Uint8Array.from(parsed as number[]));
    }

    const base64Bytes = Buffer.from(trimmed, 'base64');
    if (
      base64Bytes.length === 64 &&
      base64Bytes.toString('base64').replace(/=+$/, '') === trimmed.replace(/=+$/, '')
    ) {
      return Keypair.fromSecretKey(Uint8Array.from(base64Bytes));
    }

    const b58Bytes = decodeBase58Bytes(trimmed);
    if (b58Bytes.length === 64) {
      return Keypair.fromSecretKey(b58Bytes);
    }
    throw new Error('Unsupported secret key length');
  } catch {
    throw new DemoVaultError({
      statusCode: 500,
      code: 'PROVISIONING_FAILED',
      message: 'DEMO_PROPOSER_SECRET_KEY has an invalid format.',
      retryable: false,
    });
  }
}

export function validatePublicKeyString(value: string, fieldName: string): PublicKey {
  const trimmed = typeof value === 'string' ? value.trim() : '';
  if (!trimmed) {
    throw new DemoVaultError({
      statusCode: 400,
      code: 'INVALID_REQUEST',
      message: `${fieldName} is required.`,
      details: { field: fieldName },
    });
  }
  try {
    return new PublicKey(trimmed);
  } catch {
    throw new DemoVaultError({
      statusCode: 400,
      code: 'INVALID_REQUEST',
      message: `${fieldName} must be a valid Base58 Solana public key.`,
      details: { field: fieldName },
    });
  }
}

export function buildProposalQrUri(
  multisigPda: string,
  transactionIndex: bigint | string,
  cluster: SolanaCluster = 'devnet'
): string {
  return `gatolana://proposal?multisig=${multisigPda}&index=${transactionIndex.toString()}&cluster=${cluster}`;
}

export function buildDemoProposalSummaries(multisigPda: string): DemoProposalSummary[] {
  const multisigKey = new PublicKey(multisigPda);
  const [proposalPdaA] = sqds.getProposalPda({
    multisigPda: multisigKey,
    transactionIndex: PROPOSAL_A_INDEX,
  });
  const [vaultTxPdaA] = sqds.getTransactionPda({
    multisigPda: multisigKey,
    index: PROPOSAL_A_INDEX,
  });
  const [proposalPdaB] = sqds.getProposalPda({
    multisigPda: multisigKey,
    transactionIndex: PROPOSAL_B_INDEX,
  });
  const [vaultTxPdaB] = sqds.getTransactionPda({
    multisigPda: multisigKey,
    index: PROPOSAL_B_INDEX,
  });

  return [
    {
      label: 'PROPOSAL_A_TRAP',
      title: 'Token-2022 Transfer & Delegate Trap',
      transactionIndex: PROPOSAL_A_INDEX.toString(),
      proposalPda: proposalPdaA.toBase58(),
      vaultTransactionPda: vaultTxPdaA.toBase58(),
      qrUri: buildProposalQrUri(multisigPda, PROPOSAL_A_INDEX, 'devnet'),
      recommendedAction: 'REJECT',
    },
    {
      label: 'PROPOSAL_B_CLEAN',
      title: 'Clean Devnet SOL Transfer',
      transactionIndex: PROPOSAL_B_INDEX.toString(),
      proposalPda: proposalPdaB.toBase58(),
      vaultTransactionPda: vaultTxPdaB.toBase58(),
      qrUri: buildProposalQrUri(multisigPda, PROPOSAL_B_INDEX, 'devnet'),
      recommendedAction: 'APPROVE_AND_EXECUTE',
    },
  ];
}

export class SolanaDevnetProvisioningAdapter implements DevnetProvisioningAdapter {
  private readonly rpcPool: ResilientSolanaRpcPool;
  private readonly proposer: Keypair;

  constructor(rpcPoolOrUrl: ResilientSolanaRpcPool | string, proposer: Keypair) {
    this.rpcPool =
      typeof rpcPoolOrUrl === 'string'
        ? new ResilientSolanaRpcPool({ urls: [rpcPoolOrUrl] })
        : rpcPoolOrUrl;
    this.proposer = proposer;
  }

  getProposerPublicKey(): string {
    return this.proposer.publicKey.toBase58();
  }

  getRpcDiagnostics(): RpcPoolDiagnostics {
    return this.rpcPool.getDiagnostics();
  }

  async getGenesisHash(): Promise<string> {
    return this.rpcPool.getGenesisHash();
  }

  private async sendAndConfirmInstructions(
    instructions: TransactionInstruction[],
    extraSigners: Keypair[] = []
  ): Promise<string> {
    const { blockhash, lastValidBlockHeight } =
      await this.rpcPool.getLatestBlockhash('confirmed');
    const messageV0 = new TransactionMessage({
      payerKey: this.proposer.publicKey,
      recentBlockhash: blockhash,
      instructions,
    }).compileToV0Message();

    const tx = new VersionedTransaction(messageV0);
    tx.sign([this.proposer, ...extraSigners]);

    const signature = await this.rpcPool.sendRawTransaction(tx.serialize(), {
      skipPreflight: false,
      preflightCommitment: 'confirmed',
      maxRetries: 2,
    });
    const confirmation = await this.rpcPool.confirmTransaction({
      signature,
      blockhash,
      lastValidBlockHeight,
      commitment: 'confirmed',
    });
    if (!confirmation.confirmed || confirmation.err) {
      throw new Error(
        `Transaction ${signature} failed on Devnet (rpc=${confirmation.rpcHost}): ${JSON.stringify(confirmation.err)}`
      );
    }
    return signature;
  }

  async createMultisig2of2(params: {
    judgeWallet: string;
  }): Promise<MultisigProvisionResult> {
    const judgePubkey = new PublicKey(params.judgeWallet);
    const createKey = Keypair.generate();
    const [multisigPda] = sqds.getMultisigPda({ createKey: createKey.publicKey });
    const [vaultPda] = sqds.getVaultPda({ multisigPda, index: 0 });
    const [programConfigPda] = sqds.getProgramConfigPda({});
    const programConfigInfo = await this.rpcPool.getAccountInfo(
      programConfigPda,
      'confirmed'
    );
    if (!programConfigInfo) {
      throw new Error(
        `Squads v4 ProgramConfig account ${programConfigPda.toBase58()} not found on Devnet`
      );
    }
    const [programConfig] = sqds.accounts.ProgramConfig.fromAccountInfo(programConfigInfo);

    const createIx = sqds.instructions.multisigCreateV2({
      treasury: programConfig.treasury,
      creator: this.proposer.publicKey,
      multisigPda,
      configAuthority: null,
      threshold: 2,
      timeLock: 0,
      createKey: createKey.publicKey,
      rentCollector: null,
      members: [
        {
          key: this.proposer.publicKey,
          permissions: sqds.types.Permissions.fromPermissions([
            sqds.types.Permission.Initiate,
            sqds.types.Permission.Vote,
            sqds.types.Permission.Execute,
          ]),
        },
        {
          key: judgePubkey,
          permissions: sqds.types.Permissions.fromPermissions([
            sqds.types.Permission.Vote,
            sqds.types.Permission.Execute,
          ]),
        },
      ],
      memo: 'Gatolana Per-Session Devnet Demo Vault',
    });

    const signature = await this.sendAndConfirmInstructions([createIx], [createKey]);
    return {
      multisigPda: multisigPda.toBase58(),
      vaultPda: vaultPda.toBase58(),
      signature,
    };
  }

  async fundVaultAndJudge(params: {
    vaultPda: string;
    judgeWallet: string;
  }): Promise<FundVaultResult> {
    const vaultPubkey = new PublicKey(params.vaultPda);
    const judgePubkey = new PublicKey(params.judgeWallet);
    const [vaultBalance, judgeBalance] = await Promise.all([
      this.rpcPool.getBalance(vaultPubkey, 'confirmed'),
      this.rpcPool.getBalance(judgePubkey, 'confirmed'),
    ]);

    const instructions: TransactionInstruction[] = [];
    if (vaultBalance < DEMO_VAULT_FUND_LAMPORTS) {
      instructions.push(
        SystemProgram.transfer({
          fromPubkey: this.proposer.publicKey,
          toPubkey: vaultPubkey,
          lamports: DEMO_VAULT_FUND_LAMPORTS - vaultBalance,
        })
      );
    }

    if (judgeBalance < DEMO_JUDGE_MIN_BALANCE_LAMPORTS) {
      instructions.push(
        SystemProgram.transfer({
          fromPubkey: this.proposer.publicKey,
          toPubkey: judgePubkey,
          lamports: DEMO_JUDGE_TOPUP_LAMPORTS,
        })
      );
    }

    if (instructions.length === 0) {
      return { signatures: [] };
    }

    try {
      const sig = await this.sendAndConfirmInstructions(instructions);
      return { signatures: [sig] };
    } catch (err) {
      const message = err instanceof Error ? err.message : String(err);
      if (/insufficient (?:lamports|funds)/i.test(message)) {
        const airdrop = await this.rpcPool.requestAirdrop(
          this.proposer.publicKey,
          500_000_000,
          { commitment: 'confirmed', confirm: true }
        );
        if (airdrop.ok) {
          const sig = await this.sendAndConfirmInstructions(instructions);
          return { signatures: [sig] };
        }
      }
      throw err;
    }
  }

  private async isReusableTrapMint(mintAddress: string): Promise<boolean> {
    try {
      const mintPubkey = new PublicKey(mintAddress);
      const info = await this.rpcPool.getAccountInfo(mintPubkey, 'confirmed');
      if (!info || !info.owner.equals(TOKEN_2022_PROGRAM_ID)) {
        return false;
      }
      const unpacked = unpackMint(mintPubkey, info, TOKEN_2022_PROGRAM_ID);
      if (!unpacked.mintAuthority?.equals(this.proposer.publicKey)) {
        return false;
      }
      const feeConfig = getTransferFeeConfig(unpacked);
      const permDelegate = getPermanentDelegate(unpacked);
      return Boolean(
        feeConfig &&
          feeConfig.newerTransferFee.transferFeeBasisPoints >= DEMO_TRAP_TRANSFER_FEE_BPS &&
          permDelegate
      );
    } catch {
      return false;
    }
  }

  async ensureDemoAssets(params: {
    vaultPda: string;
    existingTrapMint: string | null;
    trapRecipient: string;
    onTrapMintResolved?: (trapMint: string) => Promise<void>;
  }): Promise<DemoAssetsResult> {
    const vaultPubkey = new PublicKey(params.vaultPda);
    const trapRecipientPubkey = new PublicKey(params.trapRecipient);
    const signatures: string[] = [];

    let trapMintPubkey: PublicKey;
    if (params.existingTrapMint && (await this.isReusableTrapMint(params.existingTrapMint))) {
      trapMintPubkey = new PublicKey(params.existingTrapMint);
    } else {
      const mintKeypair = Keypair.generate();
      trapMintPubkey = mintKeypair.publicKey;
      const mintLen = getMintLen([
        ExtensionType.TransferFeeConfig,
        ExtensionType.PermanentDelegate,
      ]);
      const rentLamports = await this.rpcPool.getMinimumBalanceForRentExemption(mintLen);

      const createMintTxSig = await this.sendAndConfirmInstructions(
        [
          SystemProgram.createAccount({
            fromPubkey: this.proposer.publicKey,
            newAccountPubkey: trapMintPubkey,
            space: mintLen,
            lamports: rentLamports,
            programId: TOKEN_2022_PROGRAM_ID,
          }),
          createInitializeTransferFeeConfigInstruction(
            trapMintPubkey,
            this.proposer.publicKey,
            this.proposer.publicKey,
            DEMO_TRAP_TRANSFER_FEE_BPS,
            DEMO_TRAP_MAX_FEE_RAW,
            TOKEN_2022_PROGRAM_ID
          ),
          createInitializePermanentDelegateInstruction(
            trapMintPubkey,
            this.proposer.publicKey,
            TOKEN_2022_PROGRAM_ID
          ),
          createInitializeMintInstruction(
            trapMintPubkey,
            DEMO_TRAP_DECIMALS,
            this.proposer.publicKey,
            this.proposer.publicKey,
            TOKEN_2022_PROGRAM_ID
          ),
        ],
        [mintKeypair]
      );
      signatures.push(createMintTxSig);
      await params.onTrapMintResolved?.(trapMintPubkey.toBase58());
    }

    const vaultTrapAta = getAssociatedTokenAddressSync(
      trapMintPubkey,
      vaultPubkey,
      true,
      TOKEN_2022_PROGRAM_ID
    );
    const trapRecipientAta = getAssociatedTokenAddressSync(
      trapMintPubkey,
      trapRecipientPubkey,
      true,
      TOKEN_2022_PROGRAM_ID
    );

    const [vaultAtaInfo, recipientAtaInfo] = await this.rpcPool.getMultipleAccountsInfo(
      [vaultTrapAta, trapRecipientAta],
      'confirmed'
    );

    let vaultHasEnoughTokens = false;
    if (vaultAtaInfo && vaultAtaInfo.owner.equals(TOKEN_2022_PROGRAM_ID)) {
      try {
        const unpackedAta = unpackAccount(vaultTrapAta, vaultAtaInfo, TOKEN_2022_PROGRAM_ID);
        vaultHasEnoughTokens = unpackedAta.amount >= DEMO_TRAP_INITIAL_MINT_RAW;
      } catch {
        vaultHasEnoughTokens = false;
      }
    }

    const assetInstructions: TransactionInstruction[] = [];
    if (!vaultAtaInfo) {
      assetInstructions.push(
        createAssociatedTokenAccountIdempotentInstruction(
          this.proposer.publicKey,
          vaultTrapAta,
          vaultPubkey,
          trapMintPubkey,
          TOKEN_2022_PROGRAM_ID
        )
      );
    }
    if (!recipientAtaInfo) {
      assetInstructions.push(
        createAssociatedTokenAccountIdempotentInstruction(
          this.proposer.publicKey,
          trapRecipientAta,
          trapRecipientPubkey,
          trapMintPubkey,
          TOKEN_2022_PROGRAM_ID
        )
      );
    }
    if (!vaultHasEnoughTokens) {
      assetInstructions.push(
        createMintToInstruction(
          trapMintPubkey,
          vaultTrapAta,
          this.proposer.publicKey,
          DEMO_TRAP_INITIAL_MINT_RAW,
          [],
          TOKEN_2022_PROGRAM_ID
        )
      );
    }

    if (assetInstructions.length > 0) {
      const setupAtaAndMintSig = await this.sendAndConfirmInstructions(assetInstructions);
      signatures.push(setupAtaAndMintSig);
    }

    return {
      trapMint: trapMintPubkey.toBase58(),
      vaultTrapAta: vaultTrapAta.toBase58(),
      trapRecipient: trapRecipientPubkey.toBase58(),
      trapRecipientAta: trapRecipientAta.toBase58(),
      signatures,
    };
  }

  async createDemoProposals(params: {
    multisigPda: string;
    vaultPda: string;
    trapMint: string;
    vaultTrapAta: string;
    trapRecipient: string;
    trapRecipientAta: string;
    cleanRecipient: string;
  }): Promise<ProposalsCreatedResult> {
    const multisigPubkey = new PublicKey(params.multisigPda);
    const vaultPubkey = new PublicKey(params.vaultPda);
    const trapMintPubkey = new PublicKey(params.trapMint);
    const vaultTrapAtaPubkey = new PublicKey(params.vaultTrapAta);
    const trapRecipientPubkey = new PublicKey(params.trapRecipient);
    const trapRecipientAtaPubkey = new PublicKey(params.trapRecipientAta);
    const cleanRecipientPubkey = new PublicKey(params.cleanRecipient);

    const [proposalPdaA] = sqds.getProposalPda({
      multisigPda: multisigPubkey,
      transactionIndex: PROPOSAL_A_INDEX,
    });
    const [vaultTxPdaA] = sqds.getTransactionPda({
      multisigPda: multisigPubkey,
      index: PROPOSAL_A_INDEX,
    });
    const [proposalPdaB] = sqds.getProposalPda({
      multisigPda: multisigPubkey,
      transactionIndex: PROPOSAL_B_INDEX,
    });
    const [vaultTxPdaB] = sqds.getTransactionPda({
      multisigPda: multisigPubkey,
      index: PROPOSAL_B_INDEX,
    });

    const [existingPropA, existingTxA, existingPropB, existingTxB] =
      await this.rpcPool.getMultipleAccountsInfo(
        [proposalPdaA, vaultTxPdaA, proposalPdaB, vaultTxPdaB],
        'confirmed'
      );

    const needsProposalA = !existingPropA || !existingTxA;
    const needsProposalB = !existingPropB || !existingTxB;

    let innerBlockhash = '';
    if (needsProposalA || needsProposalB) {
      innerBlockhash = (await this.rpcPool.getLatestBlockhash('confirmed')).blockhash;
    }

    let proposalASig = 'already_exists_on_chain';
    if (needsProposalA) {
      // Proposal A (index 1): Token-2022 risk trap (TransferChecked + Approve delegate)
      const trapInnerMsg = new TransactionMessage({
        payerKey: vaultPubkey,
        recentBlockhash: innerBlockhash,
        instructions: [
          createTransferCheckedInstruction(
            vaultTrapAtaPubkey,
            trapMintPubkey,
            trapRecipientAtaPubkey,
            vaultPubkey,
            DEMO_TRAP_TRANSFER_RAW,
            DEMO_TRAP_DECIMALS,
            [],
            TOKEN_2022_PROGRAM_ID
          ),
          createApproveInstruction(
            vaultTrapAtaPubkey,
            trapRecipientPubkey,
            vaultPubkey,
            DEMO_TRAP_APPROVE_RAW,
            [],
            TOKEN_2022_PROGRAM_ID
          ),
        ],
      });

      const ixListA: TransactionInstruction[] = [];
      if (!existingTxA) {
        ixListA.push(
          sqds.instructions.vaultTransactionCreate({
            multisigPda: multisigPubkey,
            transactionIndex: PROPOSAL_A_INDEX,
            creator: this.proposer.publicKey,
            vaultIndex: 0,
            ephemeralSigners: 0,
            transactionMessage: trapInnerMsg,
            memo: 'Gatolana Demo Proposal A: Token-2022 Transfer & Delegate Trap',
          })
        );
      }
      if (!existingPropA) {
        ixListA.push(
          sqds.instructions.proposalCreate({
            multisigPda: multisigPubkey,
            creator: this.proposer.publicKey,
            transactionIndex: PROPOSAL_A_INDEX,
            isDraft: true,
          })
        );
      }
      proposalASig = await this.sendAndConfirmInstructions(ixListA);
    }

    let proposalBSig = 'already_exists_on_chain';
    if (needsProposalB) {
      // Proposal B (index 2): Clean Devnet SOL transfer
      const cleanInnerMsg = new TransactionMessage({
        payerKey: vaultPubkey,
        recentBlockhash: innerBlockhash,
        instructions: [
          SystemProgram.transfer({
            fromPubkey: vaultPubkey,
            toPubkey: cleanRecipientPubkey,
            lamports: DEMO_CLEAN_TRANSFER_LAMPORTS,
          }),
        ],
      });

      const ixListB: TransactionInstruction[] = [];
      if (!existingTxB) {
        ixListB.push(
          sqds.instructions.vaultTransactionCreate({
            multisigPda: multisigPubkey,
            transactionIndex: PROPOSAL_B_INDEX,
            creator: this.proposer.publicKey,
            vaultIndex: 0,
            ephemeralSigners: 0,
            transactionMessage: cleanInnerMsg,
            memo: 'Gatolana Demo Proposal B: Clean Devnet SOL Transfer',
          })
        );
      }
      if (!existingPropB) {
        ixListB.push(
          sqds.instructions.proposalCreate({
            multisigPda: multisigPubkey,
            creator: this.proposer.publicKey,
            transactionIndex: PROPOSAL_B_INDEX,
            isDraft: true,
          })
        );
      }
      proposalBSig = await this.sendAndConfirmInstructions(ixListB);
    }

    return {
      proposals: buildDemoProposalSummaries(params.multisigPda),
      proposalASig,
      proposalBSig,
    };
  }

  async activateDemoProposals(params: {
    multisigPda: string;
    transactionIndexes: bigint[];
  }): Promise<{ signature: string }> {
    const multisigPubkey = new PublicKey(params.multisigPda);
    const proposalPdas = params.transactionIndexes.map(
      (transactionIndex) =>
        sqds.getProposalPda({ multisigPda: multisigPubkey, transactionIndex })[0]
    );
    const infos = await this.rpcPool.getMultipleAccountsInfo(proposalPdas, 'confirmed');

    const indexesToActivate = params.transactionIndexes.filter((_idx, i) => {
      const info = infos[i];
      if (!info) return true;
      try {
        const [proposal] = sqds.accounts.Proposal.fromAccountInfo(info);
        return proposal.status.__kind === 'Draft';
      } catch {
        return true;
      }
    });

    if (indexesToActivate.length === 0) {
      return { signature: 'already_activated_on_chain' };
    }

    const instructions = indexesToActivate.map((transactionIndex) =>
      sqds.instructions.proposalActivate({
        multisigPda: multisigPubkey,
        transactionIndex,
        member: this.proposer.publicKey,
      })
    );
    const signature = await this.sendAndConfirmInstructions(instructions);
    return { signature };
  }

  async castProposerFirstVotes(params: {
    multisigPda: string;
    transactionIndexes: bigint[];
  }): Promise<{ signature: string }> {
    const multisigPubkey = new PublicKey(params.multisigPda);
    const proposalPdas = params.transactionIndexes.map(
      (transactionIndex) =>
        sqds.getProposalPda({ multisigPda: multisigPubkey, transactionIndex })[0]
    );
    const infos = await this.rpcPool.getMultipleAccountsInfo(proposalPdas, 'confirmed');
    const proposerBase58 = this.proposer.publicKey.toBase58();

    const indexesNeedingVote = params.transactionIndexes.filter((_idx, i) => {
      const info = infos[i];
      if (!info) return true;
      try {
        const [proposal] = sqds.accounts.Proposal.fromAccountInfo(info);
        return !proposal.approved.some((pk) => pk.toBase58() === proposerBase58);
      } catch {
        return true;
      }
    });

    if (indexesNeedingVote.length === 0) {
      return { signature: 'already_voted_on_chain' };
    }

    const instructions = indexesNeedingVote.map((transactionIndex) =>
      sqds.instructions.proposalApprove({
        multisigPda: multisigPubkey,
        transactionIndex,
        member: this.proposer.publicKey,
        memo: 'DemoProposer first vote',
      })
    );
    const signature = await this.sendAndConfirmInstructions(instructions);
    return { signature };
  }

  async verifyProposalsReady(params: {
    multisigPda: string;
    proposerWallet: string;
    transactionIndexes: bigint[];
  }): Promise<VerificationResult> {
    const multisigPubkey = new PublicKey(params.multisigPda);
    const proposalPdas = params.transactionIndexes.map(
      (transactionIndex) =>
        sqds.getProposalPda({ multisigPda: multisigPubkey, transactionIndex })[0]
    );
    const vaultTxPdas = params.transactionIndexes.map(
      (index) => sqds.getTransactionPda({ multisigPda: multisigPubkey, index })[0]
    );

    const accounts = await this.rpcPool.getMultipleAccountsInfo(
      [...proposalPdas, ...vaultTxPdas],
      'confirmed'
    );

    const readyFlags: boolean[] = [];
    const reasons: string[] = [];

    for (let i = 0; i < params.transactionIndexes.length; i++) {
      const propInfo = accounts[i];
      const txInfo = accounts[params.transactionIndexes.length + i];
      const idxStr = params.transactionIndexes[i].toString();

      if (!propInfo || !txInfo) {
        readyFlags.push(false);
        reasons.push(`Proposal #${idxStr} or VaultTransaction account not found on Devnet`);
        continue;
      }

      const [proposal] = sqds.accounts.Proposal.fromAccountInfo(propInfo);
      const isActive = proposal.status.__kind === 'Active';
      const hasFirstVote = proposal.approved.some(
        (pk) => pk.toBase58() === params.proposerWallet
      );
      if (!isActive || !hasFirstVote) {
        readyFlags.push(false);
        reasons.push(
          `Proposal #${idxStr} status=${proposal.status.__kind}, proposerVoteConfirmed=${hasFirstVote}`
        );
      } else {
        readyFlags.push(true);
      }
    }

    return {
      proposalAReady: Boolean(readyFlags[0]),
      proposalBReady: Boolean(readyFlags[1]),
      ...(reasons.length > 0 ? { reason: reasons.join('; ') } : {}),
    };
  }
}

export interface DemoVaultServiceOptions {
  kv: DemoKvStore;
  adapter: DevnetProvisioningAdapter;
  rateLimit?: Partial<RateLimitConfig>;
  configuredTrapMint?: string;
  now?: () => Date;
  generateSessionId?: () => string;
  onStageChange?: (stage: DemoProvisionStage, status: DemoSessionStatus) => void;
}

const SESSION_KEY_PREFIX = 'demo:session:';
const WALLET_ACTIVE_SESSION_PREFIX = 'demo:wallet_session:';
const SESSION_TTL_SECONDS = 60 * 60 * 24; // 24 hours
const SHARED_TRAP_MINT_TTL_SECONDS = 60 * 60 * 24 * 30; // 30 days

function stageOrder(stage: DemoProvisionStage): number {
  const idx = DEMO_PROVISION_STAGES.indexOf(stage);
  return idx === -1 ? -1 : idx;
}

function defaultGenerateSessionId(): string {
  const bytes = new Uint8Array(9);
  crypto.getRandomValues(bytes);
  const hex = Array.from(bytes, (b) => b.toString(16).padStart(2, '0')).join('');
  return `demo_${hex}`;
}

export class DemoVaultService {
  private readonly kv: DemoKvStore;
  private readonly adapter: DevnetProvisioningAdapter;
  private readonly rateLimit: RateLimitConfig;
  private readonly configuredTrapMint: string | null;
  private readonly now: () => Date;
  private readonly generateSessionId: () => string;
  private readonly onStageChange?: (
    stage: DemoProvisionStage,
    status: DemoSessionStatus
  ) => void;

  constructor(options: DemoVaultServiceOptions) {
    this.kv = options.kv;
    this.adapter = options.adapter;
    this.rateLimit = {
      ...DEFAULT_RATE_LIMIT_CONFIG,
      ...(options.rateLimit ?? {}),
    };
    this.configuredTrapMint = options.configuredTrapMint?.trim() || null;
    this.now = options.now ?? (() => new Date());
    this.generateSessionId = options.generateSessionId ?? defaultGenerateSessionId;
    this.onStageChange = options.onStageChange;
  }

  private captureRpcDiagnostics(): DemoRpcDiagnostics | undefined {
    const diag = this.adapter.getRpcDiagnostics?.();
    if (!diag) return undefined;
    return {
      activeRpcHost: diag.activeRpcHost,
      poolSize: diag.poolSize,
      failoverCount: diag.failoverCount,
      retryCount: diag.retryCount,
      totalAttempts: diag.totalAttempts,
    };
  }

  private formatSessionResponse(
    record: PersistedDemoSession
  ): DemoSessionStatusWithDiagnostics {
    const ready =
      record.status.stage === 'READY_FOR_JUDGE' &&
      record.status.proposals.length >= 2;
    const rpcDiagnostics = this.captureRpcDiagnostics() ?? record.rpcDiagnostics;
    return {
      ...record.status,
      ready,
      lastCompletedStage: record.lastCompletedStage,
      ...(rpcDiagnostics ? { rpcDiagnostics } : {}),
    };
  }

  private async enforceDevnetGenesisHash(): Promise<void> {
    let genesisHash: string;
    try {
      genesisHash = (await this.adapter.getGenesisHash()).trim();
    } catch (err) {
      const safeMsg = sanitizeErrorText(err instanceof Error ? err.message : String(err));
      const diag = this.captureRpcDiagnostics();
      throw new DemoVaultError({
        statusCode: 503,
        code: 'RPC_UNAVAILABLE',
        message: `Unable to verify Solana Devnet genesis hash: ${safeMsg}`,
        retryable: true,
        ...(diag ? { details: { activeRpcHost: diag.activeRpcHost } } : {}),
      });
    }

    if (genesisHash !== DEVNET_GENESIS_HASH) {
      const detectedCluster =
        genesisHash === MAINNET_GENESIS_HASH ? 'mainnet-beta' : 'unknown';
      throw new DemoVaultError({
        statusCode: 403,
        code: 'DEVNET_ONLY_VIOLATION',
        message: `Demo Vault strictly requires Solana Devnet (${DEVNET_GENESIS_HASH}). Refusing RPC cluster '${detectedCluster}' (${genesisHash}).`,
        retryable: false,
        details: {
          expectedGenesisHash: DEVNET_GENESIS_HASH,
          observedGenesisHash: genesisHash,
          detectedCluster,
        },
      });
    }
  }

  private async checkAndIncrementRateLimit(
    scope: 'ip' | 'wallet',
    identifier: string,
    limit: number
  ): Promise<void> {
    const key = `demo:rl:${scope}:${identifier}`;
    const nowMs = this.now().getTime();
    const windowMs = this.rateLimit.windowSeconds * 1000;

    const raw = await this.kv.get(key);
    let counter: RateLimitCounter = { count: 0, windowStartMs: nowMs };
    if (raw) {
      try {
        const parsed = JSON.parse(raw) as RateLimitCounter;
        if (nowMs - parsed.windowStartMs < windowMs) {
          counter = parsed;
        }
      } catch {
        counter = { count: 0, windowStartMs: nowMs };
      }
    }

    if (counter.count >= limit) {
      const retryAfterSeconds = Math.max(
        1,
        Math.ceil((counter.windowStartMs + windowMs - nowMs) / 1000)
      );
      throw new DemoVaultError({
        statusCode: 429,
        code: 'RATE_LIMITED',
        message: `Rate limit exceeded for ${scope}. Please retry in ${retryAfterSeconds}s.`,
        retryable: true,
        details: {
          scope,
          retryAfterSeconds: String(retryAfterSeconds),
        },
      });
    }

    counter.count += 1;
    await this.kv.put(key, JSON.stringify(counter), {
      expirationTtl: this.rateLimit.windowSeconds,
    });
  }

  private async loadRecord(sessionId: string): Promise<PersistedDemoSession | null> {
    const raw = await this.kv.get(`${SESSION_KEY_PREFIX}${sessionId}`);
    if (!raw) return null;
    try {
      return JSON.parse(raw) as PersistedDemoSession;
    } catch {
      return null;
    }
  }

  private async saveRecord(record: PersistedDemoSession): Promise<void> {
    record.status.updatedAtIso = this.now().toISOString();
    // Enforce invariant: NEVER report ready=true unless stage === READY_FOR_JUDGE
    record.status.ready =
      record.status.stage === 'READY_FOR_JUDGE' &&
      record.status.proposals.length >= 2;

    const diag = this.captureRpcDiagnostics();
    if (diag) {
      record.rpcDiagnostics = diag;
    }

    await this.kv.put(
      `${SESSION_KEY_PREFIX}${record.status.sessionId}`,
      JSON.stringify(record),
      { expirationTtl: SESSION_TTL_SECONDS }
    );
    await this.kv.put(
      `${WALLET_ACTIVE_SESSION_PREFIX}${record.status.judgeWallet}`,
      record.status.sessionId,
      { expirationTtl: SESSION_TTL_SECONDS }
    );
    this.onStageChange?.(record.status.stage, { ...record.status });
  }

  async getSessionStatus(
    sessionId: string
  ): Promise<DemoSessionStatusWithDiagnostics | null> {
    const record = await this.loadRecord(sessionId);
    if (!record) return null;
    return this.formatSessionResponse(record);
  }

  async resumeSession(
    sessionId: string,
    options: { expectedJudgeWallet?: string } = {}
  ): Promise<DemoSessionStatusWithDiagnostics> {
    const trimmedId = sessionId.trim();
    const record = await this.loadRecord(trimmedId);
    if (!record) {
      throw new DemoVaultError({
        statusCode: 404,
        code: 'NOT_FOUND',
        message: `Demo session '${trimmedId}' was not found.`,
        retryable: false,
      });
    }

    if (
      options.expectedJudgeWallet &&
      record.status.judgeWallet !== options.expectedJudgeWallet
    ) {
      throw new DemoVaultError({
        statusCode: 403,
        code: 'INVALID_REQUEST',
        message: `Demo session '${trimmedId}' does not belong to the specified judgeWallet.`,
        retryable: false,
        details: { field: 'resumeSessionId' },
      });
    }

    if (record.status.stage === 'READY_FOR_JUDGE' && record.status.ready) {
      return this.formatSessionResponse(record);
    }

    await this.enforceDevnetGenesisHash();
    return this.advanceStateMachine(record);
  }

  async createOrResumeSession(params: {
    judgeWallet?: string;
    resumeSessionId?: string;
    resume?: boolean;
    cluster?: SolanaCluster;
    clientIp: string;
    forceNew?: boolean;
  }): Promise<DemoSessionStatusWithDiagnostics> {
    const requestedCluster = params.cluster ?? 'devnet';
    if (requestedCluster !== 'devnet') {
      throw new DemoVaultError({
        statusCode: 403,
        code: 'DEVNET_ONLY_VIOLATION',
        message:
          'Demo Vault provisioning is restricted strictly to Solana Devnet. Mainnet demo sessions are refused.',
        retryable: false,
        details: { requestedCluster },
      });
    }

    const explicitResumeSessionId = params.resumeSessionId?.trim();
    if (explicitResumeSessionId) {
      const expectedJudgeWallet = params.judgeWallet?.trim()
        ? validatePublicKeyString(params.judgeWallet, 'judgeWallet').toBase58()
        : undefined;
      return this.resumeSession(explicitResumeSessionId, { expectedJudgeWallet });
    }

    const judgePubkey = validatePublicKeyString(params.judgeWallet ?? '', 'judgeWallet');
    const judgeWallet = judgePubkey.toBase58();
    const proposerWallet = this.adapter.getProposerPublicKey();

    if (judgeWallet === proposerWallet) {
      throw new DemoVaultError({
        statusCode: 400,
        code: 'INVALID_REQUEST',
        message:
          'judgeWallet cannot equal the worker DemoProposer wallet in a 2-of-2 Squads multisig.',
        retryable: false,
        details: { field: 'judgeWallet' },
      });
    }

    // Always verify RPC genesisHash before touching any state or spending SOL
    await this.enforceDevnetGenesisHash();

    // Check if an existing session for this judgeWallet can be returned or resumed
    const shouldAllowResume = params.resume === true || !params.forceNew;
    if (shouldAllowResume) {
      const existingSessionId = await this.kv.get(
        `${WALLET_ACTIVE_SESSION_PREFIX}${judgeWallet}`
      );
      if (existingSessionId) {
        const existingRecord = await this.loadRecord(existingSessionId);
        if (existingRecord && existingRecord.status.judgeWallet === judgeWallet) {
          if (
            existingRecord.status.stage === 'READY_FOR_JUDGE' &&
            existingRecord.status.ready
          ) {
            return this.formatSessionResponse(existingRecord);
          }
          // Resume interrupted/failed session from lastCompletedStage without double-counting rate limit
          return this.advanceStateMachine(existingRecord);
        }
      }
    }

    // Enforce IP + Wallet rate limits for newly provisioned sessions
    const normalizedIp = params.clientIp?.trim() || 'unknown';
    await this.checkAndIncrementRateLimit(
      'ip',
      normalizedIp,
      this.rateLimit.maxSessionsPerIp
    );
    await this.checkAndIncrementRateLimit(
      'wallet',
      judgeWallet,
      this.rateLimit.maxSessionsPerWallet
    );

    const createdAtIso = this.now().toISOString();
    const sessionId = this.generateSessionId();
    const [trapRecipientPda] = PublicKey.findProgramAddressSync(
      [Buffer.from('gatolana-demo-trap-recipient'), judgePubkey.toBuffer()],
      sqds.PROGRAM_ID
    );

    const record: PersistedDemoSession = {
      status: {
        ok: true,
        sessionId,
        cluster: 'devnet',
        judgeWallet,
        demoProposerWallet: proposerWallet,
        multisigPda: null,
        vaultPda: null,
        stage: 'SESSION_CREATED',
        ready: false,
        proposals: [],
        fundingSignatures: [],
        errorMessage: null,
        createdAtIso,
        updatedAtIso: createdAtIso,
      },
      lastCompletedStage: 'SESSION_CREATED',
      trapMint: this.configuredTrapMint,
      vaultTrapAta: null,
      trapRecipient: trapRecipientPda.toBase58(),
      trapRecipientAta: null,
      cleanRecipient: proposerWallet,
      proposalASig: null,
      proposalBSig: null,
      activationSig: null,
      firstVoteSig: null,
      attempts: 0,
    };

    await this.saveRecord(record);
    return this.advanceStateMachine(record);
  }

  private async advanceStateMachine(
    record: PersistedDemoSession
  ): Promise<DemoSessionStatusWithDiagnostics> {
    record.attempts += 1;
    record.status.errorMessage = null;

    const completed = () => stageOrder(record.lastCompletedStage);

    try {
      // 1. SESSION_CREATED -> MULTISIG_CREATED
      if (completed() < stageOrder('MULTISIG_CREATED')) {
        const res = await this.adapter.createMultisig2of2({
          judgeWallet: record.status.judgeWallet,
        });
        record.status.multisigPda = res.multisigPda;
        record.status.vaultPda = res.vaultPda;
        record.status.stage = 'MULTISIG_CREATED';
        record.status.ready = false;
        record.lastCompletedStage = 'MULTISIG_CREATED';
        await this.saveRecord(record);
      }

      // 2. MULTISIG_CREATED -> VAULT_FUNDED
      if (completed() < stageOrder('VAULT_FUNDED')) {
        if (!record.status.vaultPda) {
          throw new Error('Missing vaultPda during VAULT_FUNDED stage');
        }
        const res = await this.adapter.fundVaultAndJudge({
          vaultPda: record.status.vaultPda,
          judgeWallet: record.status.judgeWallet,
        });
        for (const sig of res.signatures) {
          if (!record.status.fundingSignatures.includes(sig)) {
            record.status.fundingSignatures.push(sig);
          }
        }
        record.status.stage = 'VAULT_FUNDED';
        record.status.ready = false;
        record.lastCompletedStage = 'VAULT_FUNDED';
        await this.saveRecord(record);
      }

      // 3. VAULT_FUNDED -> DEMO_ASSETS_READY
      if (completed() < stageOrder('DEMO_ASSETS_READY')) {
        if (!record.status.vaultPda) {
          throw new Error('Missing vaultPda during DEMO_ASSETS_READY stage');
        }
        const cachedMint =
          record.trapMint ??
          this.configuredTrapMint ??
          (await this.kv.get(SHARED_TRAP_MINT_KV_KEY));

        const res = await this.adapter.ensureDemoAssets({
          vaultPda: record.status.vaultPda,
          existingTrapMint: cachedMint,
          trapRecipient: record.trapRecipient,
          onTrapMintResolved: async (resolvedMint) => {
            record.trapMint = resolvedMint;
            await this.kv.put(SHARED_TRAP_MINT_KV_KEY, resolvedMint, {
              expirationTtl: SHARED_TRAP_MINT_TTL_SECONDS,
            });
          },
        });
        record.trapMint = res.trapMint;
        record.vaultTrapAta = res.vaultTrapAta;
        record.trapRecipient = res.trapRecipient;
        record.trapRecipientAta = res.trapRecipientAta;
        for (const sig of res.signatures) {
          if (!record.status.fundingSignatures.includes(sig)) {
            record.status.fundingSignatures.push(sig);
          }
        }
        await this.kv.put(SHARED_TRAP_MINT_KV_KEY, res.trapMint, {
          expirationTtl: SHARED_TRAP_MINT_TTL_SECONDS,
        });
        record.status.stage = 'DEMO_ASSETS_READY';
        record.status.ready = false;
        record.lastCompletedStage = 'DEMO_ASSETS_READY';
        await this.saveRecord(record);
      }

      // 4. DEMO_ASSETS_READY -> PROPOSALS_CREATED
      if (completed() < stageOrder('PROPOSALS_CREATED')) {
        if (
          !record.status.multisigPda ||
          !record.status.vaultPda ||
          !record.trapMint ||
          !record.vaultTrapAta ||
          !record.trapRecipientAta
        ) {
          throw new Error('Missing prerequisite accounts during PROPOSALS_CREATED stage');
        }
        const res = await this.adapter.createDemoProposals({
          multisigPda: record.status.multisigPda,
          vaultPda: record.status.vaultPda,
          trapMint: record.trapMint,
          vaultTrapAta: record.vaultTrapAta,
          trapRecipient: record.trapRecipient,
          trapRecipientAta: record.trapRecipientAta,
          cleanRecipient: record.cleanRecipient,
        });
        record.status.proposals = res.proposals;
        record.proposalASig = res.proposalASig;
        record.proposalBSig = res.proposalBSig;
        record.status.stage = 'PROPOSALS_CREATED';
        record.status.ready = false;
        record.lastCompletedStage = 'PROPOSALS_CREATED';
        await this.saveRecord(record);
      }

      // 5. PROPOSALS_CREATED -> PROPOSALS_ACTIVATED
      if (completed() < stageOrder('PROPOSALS_ACTIVATED')) {
        if (!record.status.multisigPda) {
          throw new Error('Missing multisigPda during PROPOSALS_ACTIVATED stage');
        }
        const res = await this.adapter.activateDemoProposals({
          multisigPda: record.status.multisigPda,
          transactionIndexes: [PROPOSAL_A_INDEX, PROPOSAL_B_INDEX],
        });
        record.activationSig = res.signature;
        record.status.stage = 'PROPOSALS_ACTIVATED';
        record.status.ready = false;
        record.lastCompletedStage = 'PROPOSALS_ACTIVATED';
        await this.saveRecord(record);
      }

      // 6. PROPOSALS_ACTIVATED -> FIRST_VOTES_CONFIRMED
      if (completed() < stageOrder('FIRST_VOTES_CONFIRMED')) {
        if (!record.status.multisigPda) {
          throw new Error('Missing multisigPda during FIRST_VOTES_CONFIRMED stage');
        }
        const res = await this.adapter.castProposerFirstVotes({
          multisigPda: record.status.multisigPda,
          transactionIndexes: [PROPOSAL_A_INDEX, PROPOSAL_B_INDEX],
        });
        record.firstVoteSig = res.signature;
        record.status.stage = 'FIRST_VOTES_CONFIRMED';
        record.status.ready = false;
        record.lastCompletedStage = 'FIRST_VOTES_CONFIRMED';
        await this.saveRecord(record);
      }

      // 7. FIRST_VOTES_CONFIRMED -> READY_FOR_JUDGE (Strict On-Chain Verification Gate!)
      if (completed() < stageOrder('READY_FOR_JUDGE')) {
        if (!record.status.multisigPda) {
          throw new Error('Missing multisigPda during READY_FOR_JUDGE verification');
        }
        const verification = await this.adapter.verifyProposalsReady({
          multisigPda: record.status.multisigPda,
          proposerWallet: record.status.demoProposerWallet,
          transactionIndexes: [PROPOSAL_A_INDEX, PROPOSAL_B_INDEX],
        });

        if (!verification.proposalAReady || !verification.proposalBReady) {
          throw new Error(
            verification.reason ||
              'Proposals and proposer first votes are not yet confirmed on-chain.'
          );
        }

        record.status.stage = 'READY_FOR_JUDGE';
        record.status.ready = true;
        record.status.errorMessage = null;
        record.lastCompletedStage = 'READY_FOR_JUDGE';
        await this.saveRecord(record);
      }

      return this.formatSessionResponse(record);
    } catch (err) {
      if (err instanceof DemoVaultError) {
        throw err;
      }
      const message = sanitizeErrorText(err instanceof Error ? err.message : String(err));
      record.status.stage = 'FAILED';
      record.status.ready = false;
      record.status.errorMessage = `Failed after ${record.lastCompletedStage}: ${message}`;
      await this.saveRecord(record);
      return this.formatSessionResponse(record);
    }
  }
}

export function createDemoVaultService(env?: DemoWorkerEnv): DemoVaultService {
  const proposer = parseProposerKeypair(env?.DEMO_PROPOSER_SECRET_KEY);
  const rpcPool = ResilientSolanaRpcPool.fromDevnetEnv(env);
  const adapter = new SolanaDevnetProvisioningAdapter(rpcPool, proposer);
  const kv = createDemoKvStore(env);
  return new DemoVaultService({
    kv,
    adapter,
    configuredTrapMint: env?.DEMO_TRAP_MINT,
  });
}

export interface DemoRouteDependencies {
  createService?: (env: DemoWorkerEnv) => DemoVaultService;
}

function demoErrorResponse(
  code: string,
  message: string,
  retryable: boolean,
  details?: Record<string, string>
): ApiErrorResponse {
  return {
    ok: false,
    error: {
      code,
      message,
      retryable,
      ...(details ? { details } : {}),
    },
  };
}

function extractClientIp(headers: Headers): string {
  const cfIp = headers.get('cf-connecting-ip')?.trim();
  if (cfIp) return cfIp;
  const forwarded = headers.get('x-forwarded-for')?.split(',')[0]?.trim();
  if (forwarded) return forwarded;
  return 'unknown';
}

export function createDemoRoutes(
  deps: DemoRouteDependencies = {}
): Hono<{ Bindings: DemoWorkerEnv }> {
  const router = new Hono<{ Bindings: DemoWorkerEnv }>();
  const resolveService =
    deps.createService ?? ((env: DemoWorkerEnv) => createDemoVaultService(env));

  /**
   * POST /v1/demo/session
   * Supports:
   *   - { judgeWallet, cluster?: 'devnet', resume?: boolean, forceNew?: boolean }
   *   - { resumeSessionId, judgeWallet?, cluster?: 'devnet' }
   */
  router.post('/session', async (c) => {
    let payload: CreateOrResumeDemoSessionRequest;
    try {
      payload = (await c.req.json()) as CreateOrResumeDemoSessionRequest;
    } catch {
      return c.json(
        demoErrorResponse('INVALID_REQUEST', 'Request body must be valid JSON.', false),
        400
      );
    }

    const cluster = payload?.cluster ?? 'devnet';
    if (cluster !== 'devnet') {
      return c.json(
        demoErrorResponse(
          'DEVNET_ONLY_VIOLATION',
          'Demo Vault provisioning is restricted strictly to Solana Devnet. Mainnet demo sessions are refused.',
          false,
          { requestedCluster: String(cluster) }
        ),
        403
      );
    }

    const resumeSessionId =
      (typeof payload?.resumeSessionId === 'string' ? payload.resumeSessionId : undefined)
        ?.trim() ||
      c.req.query('resumeSessionId')?.trim() ||
      undefined;

    const judgeWallet =
      typeof payload?.judgeWallet === 'string' ? payload.judgeWallet.trim() : undefined;

    const queryResume = ['1', 'true'].includes(
      (c.req.query('resume') ?? '').trim().toLowerCase()
    );
    const resume = payload?.resume === true || queryResume;
    const forceNew = payload?.forceNew === true && !resume;

    if (!resumeSessionId && !judgeWallet) {
      return c.json(
        demoErrorResponse(
          'INVALID_REQUEST',
          'Either judgeWallet or resumeSessionId is required.',
          false,
          { field: 'judgeWallet' }
        ),
        400
      );
    }

    try {
      const service = resolveService(c.env ?? {});
      const status = await service.createOrResumeSession({
        judgeWallet,
        resumeSessionId,
        resume,
        forceNew,
        cluster: 'devnet',
        clientIp: extractClientIp(c.req.raw.headers),
      });
      c.header('Cache-Control', 'no-store');
      if (status.rpcDiagnostics?.activeRpcHost) {
        c.header('X-Gatolana-Rpc-Host', status.rpcDiagnostics.activeRpcHost);
      }
      return c.json(status, status.ready ? 200 : 202);
    } catch (err) {
      if (err instanceof DemoVaultError) {
        return c.json<ApiErrorResponse>(
          { ok: false, error: err.toApiErrorBody() },
          err.statusCode as 400 | 403 | 404 | 429 | 500 | 503
        );
      }
      return c.json(
        demoErrorResponse(
          'PROVISIONING_FAILED',
          sanitizeErrorText(
            err instanceof Error ? err.message : 'Unexpected Demo Vault error.'
          ),
          true
        ),
        500
      );
    }
  });

  /**
   * GET /v1/demo/status/:sessionId[?resume=true]
   */
  router.get('/status/:sessionId', async (c) => {
    const sessionId = (c.req.param('sessionId') ?? '').trim();
    if (!sessionId) {
      return c.json(
        demoErrorResponse('INVALID_REQUEST', 'Path parameter :sessionId is required.', false, {
          field: 'sessionId',
        }),
        400
      );
    }

    const shouldResume = ['1', 'true'].includes(
      (c.req.query('resume') ?? '').trim().toLowerCase()
    );

    try {
      const service = resolveService(c.env ?? {});
      const status = shouldResume
        ? await service.resumeSession(sessionId)
        : await service.getSessionStatus(sessionId);

      if (!status) {
        return c.json(
          demoErrorResponse('NOT_FOUND', `Demo session '${sessionId}' was not found.`, false, {
            sessionId,
          }),
          404
        );
      }

      c.header('Cache-Control', 'no-store');
      if (status.rpcDiagnostics?.activeRpcHost) {
        c.header('X-Gatolana-Rpc-Host', status.rpcDiagnostics.activeRpcHost);
      }
      return c.json(status, 200);
    } catch (err) {
      if (err instanceof DemoVaultError) {
        return c.json<ApiErrorResponse>(
          { ok: false, error: err.toApiErrorBody() },
          err.statusCode as 400 | 403 | 404 | 429 | 500 | 503
        );
      }
      return c.json(
        demoErrorResponse(
          'PROVISIONING_FAILED',
          sanitizeErrorText(
            err instanceof Error ? err.message : 'Unexpected Demo Vault status error.'
          ),
          true
        ),
        500
      );
    }
  });

  return router;
}

export const demoRoutes = createDemoRoutes();
export default demoRoutes;
