/**
 * Proposal Review, Token-2022/SPL Inspection, Unsigned Squads Vote Builder,
 * and Seeker Mainnet SGT/SKR Verification services & Hono sub-routers.
 *
 * Mounted in `worker/src/index.ts`:
 *   - `app.route('/v1/review', reviewRoutes)`     -> GET /v1/review/token/:mint, POST /v1/review/proposal
 *   - `app.route('/v1/proposal', proposalRoutes)` -> POST /v1/proposal/build-vote
 *   - `app.route('/v1/seeker', seekerRoutes)`     -> GET /v1/seeker/verify
 *
 * Aligned with docs/MASTER_PLAN.md (Amendment v1.1), docs/API_CONTRACT.md, and worker/src/types.ts.
 */

import { Buffer } from 'node:buffer';
import { Hono } from 'hono';
import {
  AddressLookupTableAccount,
  Connection,
  PublicKey,
  SystemProgram,
  TransactionInstruction,
  TransactionMessage,
  VersionedTransaction,
  type AccountInfo,
} from '@solana/web3.js';
import {
  AccountState,
  ExtensionType,
  TOKEN_2022_PROGRAM_ID,
  TOKEN_PROGRAM_ID,
  getDefaultAccountState,
  getMetadataPointerState,
  getNonTransferable,
  getPermanentDelegate,
  getTokenGroupMemberState,
  getTokenGroupState,
  getTransferFeeConfig,
  getTransferHook,
  unpackAccount,
  unpackMint,
} from '@solana/spl-token';
import * as sqds from '@sqds/multisig';
import {
  DEFAULT_COINGECKO_ATTRIBUTION,
  PRICE_UNAVAILABLE_MESSAGE,
  type ApiErrorBody,
  type ApiErrorResponse,
  type AssetChangeItem,
  type BuildVoteRequest,
  type BuildVoteResponse,
  type ExecutionState,
  type MarketQualityInfo,
  type MemberPermissions,
  type NormalizedReviewModel,
  type PermissionItem,
  type ProposalLifecycleModel,
  type ProposalReviewRequest,
  type ProposalReviewResponse,
  type ProposalStatus,
  type RiskSeverity,
  type SeekerVerifyResponse,
  type SolanaCluster,
  type TokenReviewResponse,
  type TransactionCategory,
  type VoteAction,
  type WorkerEnv,
} from '../types';
import { type CacheableEnv } from '../services/cache';
import {
  createMarketDataProvider,
  toContractMarketQuality,
} from '../services/marketDataProvider';

export const DEFAULT_DEVNET_RPC = 'https://api.devnet.solana.com';
export const DEFAULT_MAINNET_RPC = 'https://solana-rpc.publicnode.com';
export const WRAPPED_SOL_MINT = 'So11111111111111111111111111111111111111112';
export const JUPITER_V6_PROGRAM_ID = 'JUP6LkbZbjS1jKKwapdHNy74zcZ3tLUZoi5QNyVTaV4';
export const MAX_SOLANA_TX_BYTES = 1232;

export const SGT_GROUP_ADDRESS = 'GT22s89nU4iWFkNXj1Bw6uYhJJWDRPpShHt4Bk8f99Te';
export const DEFAULT_SKR_MINT_ADDRESS = 'SKRbvo6Gf7GondiT3BbTfuRDPqLWei4j2Qy2NPGZhW3';

export const DEVICE_RUNNING_APP_HONEST_LABEL =
  'Reported only by Android client — not verifiable by RPC';
export const SIGNING_KEY_ORIGIN_HONEST_LABEL =
  'Unknown via RPC — requires wallet attestation';

export type ReviewWorkerEnv = WorkerEnv &
  CacheableEnv & {
    SKR_MINT_ADDRESS?: string;
  };

export class ServiceHttpError extends Error {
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
    this.name = 'ServiceHttpError';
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

export interface OwnedTokenAccountEntry {
  pubkey: PublicKey;
  account: AccountInfo<Buffer>;
}

export interface SolanaRpcAdapter {
  getAccountInfo(pubkey: PublicKey): Promise<AccountInfo<Buffer> | null>;
  getMultipleAccountsInfo(pubkeys: PublicKey[]): Promise<Array<AccountInfo<Buffer> | null>>;
  getAddressLookupTable(pubkey: PublicKey): Promise<AddressLookupTableAccount | null>;
  getLatestBlockhash(): Promise<{ blockhash: string; lastValidBlockHeight: number }>;
  getTokenAccountsByOwner(
    owner: PublicKey,
    filter: { programId: PublicKey } | { mint: PublicKey }
  ): Promise<OwnedTokenAccountEntry[]>;
}

export class Web3SolanaRpcAdapter implements SolanaRpcAdapter {
  private readonly connection: Connection;

  constructor(rpcUrl: string) {
    this.connection = new Connection(rpcUrl, 'confirmed');
  }

  async getAccountInfo(pubkey: PublicKey): Promise<AccountInfo<Buffer> | null> {
    return this.connection.getAccountInfo(pubkey, 'confirmed');
  }

  async getMultipleAccountsInfo(
    pubkeys: PublicKey[]
  ): Promise<Array<AccountInfo<Buffer> | null>> {
    if (pubkeys.length === 0) return [];
    return this.connection.getMultipleAccountsInfo(pubkeys, 'confirmed');
  }

  async getAddressLookupTable(
    pubkey: PublicKey
  ): Promise<AddressLookupTableAccount | null> {
    const res = await this.connection.getAddressLookupTable(pubkey);
    return res.value;
  }

  async getLatestBlockhash(): Promise<{ blockhash: string; lastValidBlockHeight: number }> {
    return this.connection.getLatestBlockhash('confirmed');
  }

  async getTokenAccountsByOwner(
    owner: PublicKey,
    filter: { programId: PublicKey } | { mint: PublicKey }
  ): Promise<OwnedTokenAccountEntry[]> {
    const res = await this.connection.getTokenAccountsByOwner(owner, filter, 'confirmed');
    return res.value.map((item) => ({
      pubkey: item.pubkey,
      account: item.account,
    }));
  }
}

export interface MarketQualityFetcher {
  getMarketQualityMap(mints: string[]): Promise<Record<string, MarketQualityInfo>>;
}

export function createDefaultMarketQualityFetcher(
  env?: ReviewWorkerEnv
): MarketQualityFetcher {
  const provider = createMarketDataProvider(env ?? {});
  return {
    async getMarketQualityMap(mints: string[]): Promise<Record<string, MarketQualityInfo>> {
      if (mints.length === 0) return {};
      const enriched = await provider.getTokensMarketQuality(mints, {
        includePoolDetails: false,
        includeTokenInfo: false,
      });
      const out: Record<string, MarketQualityInfo> = {};
      for (const [mint, info] of Object.entries(enriched)) {
        out[mint] = toContractMarketQuality(info);
      }
      return out;
    },
  };
}

export function createUnavailableMarketQuality(
  mint: string,
  sourceCluster: SolanaCluster,
  tier: 'keyless' | 'pro' = 'keyless',
  fetchedAtIso: string = new Date().toISOString()
): MarketQualityInfo {
  return {
    mint,
    symbol: mint === WRAPPED_SOL_MINT ? 'SOL' : null,
    name: mint === WRAPPED_SOL_MINT ? 'Wrapped SOL' : null,
    referencePriceUsd: null,
    priceStatusMessage: PRICE_UNAVAILABLE_MESSAGE,
    priceChange24hPct: null,
    largestPoolLiquidityUsd: null,
    poolAgeDays: null,
    poolCreatedAtIso: null,
    volume24hUsd: null,
    top10HolderSharePct: null,
    recentTradeCount24h: null,
    dataTier: tier,
    sourceCluster,
    fetchedAtIso,
    attribution: { ...DEFAULT_COINGECKO_ATTRIBUTION },
  };
}

export function formatRawTokenAmount(rawAmount: bigint, decimals: number): string {
  if (decimals <= 0) {
    return rawAmount.toString();
  }
  const negative = rawAmount < 0n;
  const abs = negative ? -rawAmount : rawAmount;
  const scale = 10n ** BigInt(decimals);
  const whole = abs / scale;
  const frac = abs % scale;
  if (frac === 0n) {
    return `${negative ? '-' : ''}${whole.toString()}`;
  }
  const fracPadded = frac.toString().padStart(decimals, '0').replace(/0+$/, '');
  return `${negative ? '-' : ''}${whole.toString()}.${fracPadded}`;
}

function parseSolanaPublicKey(value: string, fieldName: string): PublicKey {
  const trimmed = typeof value === 'string' ? value.trim() : '';
  if (!trimmed) {
    throw new ServiceHttpError({
      statusCode: 400,
      code: 'INVALID_REQUEST',
      message: `${fieldName} is required.`,
      details: { field: fieldName },
    });
  }
  try {
    return new PublicKey(trimmed);
  } catch {
    throw new ServiceHttpError({
      statusCode: 400,
      code: 'INVALID_REQUEST',
      message: `${fieldName} must be a valid Base58 Solana public key.`,
      details: { field: fieldName },
    });
  }
}

function parseClusterParam(
  raw: string | undefined,
  defaultCluster: SolanaCluster
): SolanaCluster {
  if (!raw || raw.trim().length === 0) {
    return defaultCluster;
  }
  const normalized = raw.trim().toLowerCase();
  if (normalized === 'devnet' || normalized === 'mainnet-beta') {
    return normalized;
  }
  throw new ServiceHttpError({
    statusCode: 400,
    code: 'INVALID_REQUEST',
    message: `Unsupported cluster '${raw}'. Expected 'devnet' or 'mainnet-beta'.`,
    details: { field: 'cluster' },
  });
}

function parseTransactionIndex(raw: string): bigint {
  const trimmed = typeof raw === 'string' ? raw.trim() : '';
  if (!/^\d+$/.test(trimmed)) {
    throw new ServiceHttpError({
      statusCode: 400,
      code: 'INVALID_REQUEST',
      message: 'transactionIndex must be a positive unsigned integer string.',
      details: { field: 'transactionIndex' },
    });
  }
  const value = BigInt(trimmed);
  if (value <= 0n) {
    throw new ServiceHttpError({
      statusCode: 400,
      code: 'INVALID_REQUEST',
      message: 'transactionIndex must be >= 1.',
      details: { field: 'transactionIndex' },
    });
  }
  return value;
}

function bignumToBigInt(value: number | { toString(): string }): bigint {
  return BigInt(typeof value === 'number' ? Math.trunc(value) : value.toString());
}

function bignumToNumber(value: number | { toString(): string }): number {
  return Number(bignumToBigInt(value));
}

export interface InspectedMintResult {
  mint: string;
  decimals: number | null;
  supplyRaw: string | null;
  tokenProgram: 'spl-token' | 'token-2022' | 'unknown';
  existingTokenPermissions: PermissionItem[];
  warnings: string[];
}

/**
 * Inspects an SPL Token or Token-2022 Mint account buffer.
 * Decodes standard Mint authorities + all 8 Master Plan ExtensionType TLV tags:
 *   1  TransferFeeConfig
 *   6  DefaultAccountState
 *   9  NonTransferable
 *   12 PermanentDelegate
 *   14 TransferHook
 *   18 MetadataPointer
 *   21 TokenGroup
 *   23 TokenGroupMember
 */
export function inspectTokenMintAccount(
  mintPubkey: PublicKey,
  accountInfo: AccountInfo<Buffer> | null
): InspectedMintResult {
  const mintAddress = mintPubkey.toBase58();

  if (mintAddress === WRAPPED_SOL_MINT && !accountInfo) {
    return {
      mint: mintAddress,
      decimals: 9,
      supplyRaw: null,
      tokenProgram: 'spl-token',
      existingTokenPermissions: [],
      warnings: [],
    };
  }

  if (!accountInfo) {
    return {
      mint: mintAddress,
      decimals: null,
      supplyRaw: null,
      tokenProgram: 'unknown',
      existingTokenPermissions: [],
      warnings: [`Mint account ${mintAddress} was not found on-chain.`],
    };
  }

  const isSpl = accountInfo.owner.equals(TOKEN_PROGRAM_ID);
  const isToken2022 = accountInfo.owner.equals(TOKEN_2022_PROGRAM_ID);

  if (!isSpl && !isToken2022) {
    return {
      mint: mintAddress,
      decimals: null,
      supplyRaw: null,
      tokenProgram: 'unknown',
      existingTokenPermissions: [],
      warnings: [
        `Account ${mintAddress} is owned by ${accountInfo.owner.toBase58()}, not SPL Token or Token-2022.`,
      ],
    };
  }

  const programId = isToken2022 ? TOKEN_2022_PROGRAM_ID : TOKEN_PROGRAM_ID;
  const tokenProgram: 'spl-token' | 'token-2022' = isToken2022 ? 'token-2022' : 'spl-token';
  const permissions: PermissionItem[] = [];
  const warnings: string[] = [];

  try {
    const unpacked = unpackMint(mintPubkey, accountInfo, programId);

    if (unpacked.mintAuthority) {
      const authority = unpacked.mintAuthority.toBase58();
      permissions.push({
        scope: 'EXISTING_TOKEN_PERMISSION',
        kind: 'MINT_AUTHORITY_ACTIVE',
        severity: 'MEDIUM',
        title: 'Mint authority active',
        detail: `Authority ${authority} can mint additional supply of this token.`,
        mint: mintAddress,
        authorityAddress: authority,
        extensionTag: null,
        transferFeeBps: null,
        maximumFeeRaw: null,
      });
      warnings.push('Mint authority is still active (supply can be diluted).');
    }

    if (unpacked.freezeAuthority) {
      const authority = unpacked.freezeAuthority.toBase58();
      permissions.push({
        scope: 'EXISTING_TOKEN_PERMISSION',
        kind: 'FREEZE_AUTHORITY_ACTIVE',
        severity: 'HIGH',
        title: 'Freeze authority active',
        detail: `Authority ${authority} can freeze token accounts holding this mint.`,
        mint: mintAddress,
        authorityAddress: authority,
        extensionTag: null,
        transferFeeBps: null,
        maximumFeeRaw: null,
      });
      warnings.push('Freeze authority is active (holder accounts can be frozen).');
    }

    if (isToken2022 && unpacked.tlvData.length > 0) {
      // Tag 1: TransferFeeConfig
      const transferFee = getTransferFeeConfig(unpacked);
      if (transferFee) {
        const bps = transferFee.newerTransferFee.transferFeeBasisPoints;
        const pct = (bps / 100).toFixed(2);
        const maxFeeRaw = transferFee.newerTransferFee.maximumFee.toString();
        const feeAuthority = transferFee.transferFeeConfigAuthority.equals(PublicKey.default)
          ? null
          : transferFee.transferFeeConfigAuthority.toBase58();
        const severity: RiskSeverity =
          bps >= 500 ? 'CRITICAL' : bps >= 100 ? 'HIGH' : bps > 0 ? 'MEDIUM' : 'INFO';

        permissions.push({
          scope: 'EXISTING_TOKEN_PERMISSION',
          kind: 'TRANSFER_FEE_CONFIG',
          severity,
          title: `Token-2022 transfer fee (${pct}%)`,
          detail: `Transfers incur a ${pct}% fee (${bps} bps), capped at ${formatRawTokenAmount(transferFee.newerTransferFee.maximumFee, unpacked.decimals)} tokens raw=${maxFeeRaw}.`,
          mint: mintAddress,
          authorityAddress: feeAuthority,
          extensionTag: ExtensionType.TransferFeeConfig, // 1
          transferFeeBps: bps,
          maximumFeeRaw: maxFeeRaw,
        });
        if (bps > 0) {
          warnings.push(`Token-2022 charges a ${pct}% transfer fee (${bps} bps).`);
        }
      }

      // Tag 6: DefaultAccountState
      const defaultState = getDefaultAccountState(unpacked);
      if (defaultState) {
        const isFrozen = defaultState.state === AccountState.Frozen;
        permissions.push({
          scope: 'EXISTING_TOKEN_PERMISSION',
          kind: 'DEFAULT_ACCOUNT_STATE',
          severity: isFrozen ? 'HIGH' : 'INFO',
          title: isFrozen
            ? 'Default account state is Frozen'
            : `Default account state (${AccountState[defaultState.state] ?? defaultState.state})`,
          detail: isFrozen
            ? 'Newly created token accounts start Frozen (state=2) until thawed by the freeze authority.'
            : `Default token account state is ${AccountState[defaultState.state] ?? defaultState.state}.`,
          mint: mintAddress,
          authorityAddress: unpacked.freezeAuthority?.toBase58() ?? null,
          extensionTag: ExtensionType.DefaultAccountState, // 6
          transferFeeBps: null,
          maximumFeeRaw: null,
        });
        if (isFrozen) {
          warnings.push('New token accounts for this mint default to Frozen (state=2).');
        }
      }

      // Tag 9: NonTransferable
      const nonTransferable = getNonTransferable(unpacked);
      if (nonTransferable) {
        permissions.push({
          scope: 'EXISTING_TOKEN_PERMISSION',
          kind: 'NON_TRANSFERABLE',
          severity: 'HIGH',
          title: 'Non-transferable token',
          detail: 'Tokens of this mint cannot be transferred out once received (soulbound).',
          mint: mintAddress,
          authorityAddress: null,
          extensionTag: ExtensionType.NonTransferable, // 9
          transferFeeBps: null,
          maximumFeeRaw: null,
        });
        warnings.push('Token-2022 NonTransferable extension is enabled (locked after receipt).');
      }

      // Tag 12: PermanentDelegate
      const permanentDelegate = getPermanentDelegate(unpacked);
      if (permanentDelegate && !permanentDelegate.delegate.equals(PublicKey.default)) {
        const delegateAddr = permanentDelegate.delegate.toBase58();
        permissions.push({
          scope: 'EXISTING_TOKEN_PERMISSION',
          kind: 'PERMANENT_DELEGATE',
          severity: 'CRITICAL',
          title: 'Permanent delegate active',
          detail: `Delegate ${delegateAddr} can transfer or burn tokens from any holder account without approval.`,
          mint: mintAddress,
          authorityAddress: delegateAddr,
          extensionTag: ExtensionType.PermanentDelegate, // 12
          transferFeeBps: null,
          maximumFeeRaw: null,
        });
        warnings.push(
          `PermanentDelegate active: ${delegateAddr} can seize or burn holder balances.`
        );
      }

      // Tag 14: TransferHook
      const transferHook = getTransferHook(unpacked);
      if (transferHook && !transferHook.programId.equals(PublicKey.default)) {
        const hookProgram = transferHook.programId.toBase58();
        permissions.push({
          scope: 'EXISTING_TOKEN_PERMISSION',
          kind: 'TRANSFER_HOOK',
          severity: 'HIGH',
          title: 'Transfer hook program enabled',
          detail: `External program ${hookProgram} is invoked on every transfer of this token.`,
          mint: mintAddress,
          authorityAddress: hookProgram,
          extensionTag: ExtensionType.TransferHook, // 14
          transferFeeBps: null,
          maximumFeeRaw: null,
        });
        warnings.push(`Token-2022 invokes external TransferHook program ${hookProgram}.`);
      }

      // Tag 18: MetadataPointer
      const metadataPointer = getMetadataPointerState(unpacked);
      if (metadataPointer) {
        const metadataAddr =
          metadataPointer.metadataAddress &&
          !metadataPointer.metadataAddress.equals(PublicKey.default)
            ? metadataPointer.metadataAddress.toBase58()
            : null;
        permissions.push({
          scope: 'EXISTING_TOKEN_PERMISSION',
          kind: 'METADATA_POINTER',
          severity: 'INFO',
          title: 'Token-2022 metadata pointer present',
          detail: metadataAddr
            ? `Metadata pointer references ${metadataAddr}.`
            : 'MetadataPointer extension is initialized.',
          mint: mintAddress,
          authorityAddress: metadataAddr,
          extensionTag: ExtensionType.MetadataPointer, // 18
          transferFeeBps: null,
          maximumFeeRaw: null,
        });
      }

      // Tag 21: TokenGroup
      const tokenGroup = getTokenGroupState(unpacked);
      if (tokenGroup) {
        const groupMintStr = tokenGroup.mint?.toBase58() ?? mintAddress;
        const sizeStr = tokenGroup.size?.toString() ?? '0';
        const maxSizeStr = tokenGroup.maxSize?.toString() ?? '0';
        permissions.push({
          scope: 'EXISTING_TOKEN_PERMISSION',
          kind: 'TOKEN_GROUP',
          severity: 'INFO',
          title: 'Token-2022 TokenGroup extension',
          detail: `Group mint ${groupMintStr} (size=${sizeStr}, maxSize=${maxSizeStr}).`,
          mint: mintAddress,
          authorityAddress: tokenGroup.updateAuthority?.toBase58() ?? null,
          extensionTag: ExtensionType.TokenGroup, // 21
          transferFeeBps: null,
          maximumFeeRaw: null,
        });
      }

      // Tag 23: TokenGroupMember
      const tokenGroupMember = getTokenGroupMemberState(unpacked);
      if (tokenGroupMember && tokenGroupMember.group) {
        const groupAddr = tokenGroupMember.group.toBase58();
        const memberNumStr = tokenGroupMember.memberNumber?.toString() ?? '0';
        const isSgt = groupAddr === SGT_GROUP_ADDRESS;
        permissions.push({
          scope: 'EXISTING_TOKEN_PERMISSION',
          kind: 'TOKEN_GROUP_MEMBER',
          severity: 'INFO',
          title: isSgt
            ? 'Seeker Genesis Token (SGT) group member'
            : 'Token-2022 TokenGroupMember extension',
          detail: `Member #${memberNumStr} of group ${groupAddr}.`,
          mint: mintAddress,
          authorityAddress: groupAddr,
          extensionTag: ExtensionType.TokenGroupMember, // 23
          transferFeeBps: null,
          maximumFeeRaw: null,
        });
      }
    }

    return {
      mint: mintAddress,
      decimals: unpacked.decimals,
      supplyRaw: unpacked.supply.toString(),
      tokenProgram,
      existingTokenPermissions: permissions,
      warnings,
    };
  } catch (err) {
    return {
      mint: mintAddress,
      decimals: null,
      supplyRaw: null,
      tokenProgram,
      existingTokenPermissions: [],
      warnings: [
        `Failed to unpack mint account ${mintAddress}: ${err instanceof Error ? err.message : String(err)}`,
      ],
    };
  }
}

const SPL_AUTHORITY_TYPES: Record<number, string> = {
  0: 'MintTokens',
  1: 'FreezeAccount',
  2: 'AccountOwner',
  3: 'CloseAccount',
  4: 'CloseMint',
  5: 'TransferFeeConfig',
  6: 'WithheldWithdraw',
  7: 'CloseAccountAuthority',
  8: 'InterestRate',
  9: 'PermanentDelegate',
  10: 'ConfidentialTransferMint',
  11: 'TransferHookProgramId',
  12: 'ConfidentialTransferFeeConfig',
  13: 'MetadataPointer',
  14: 'GroupPointer',
  15: 'GroupMemberPointer',
};

function readU32LE(data: Uint8Array, offset: number): number {
  const view = new DataView(data.buffer, data.byteOffset, data.byteLength);
  return view.getUint32(offset, true);
}

function readU64LE(data: Uint8Array, offset: number): bigint {
  const view = new DataView(data.buffer, data.byteOffset, data.byteLength);
  return view.getBigUint64(offset, true);
}

function extractMemberPermissions(
  multisig: sqds.accounts.Multisig,
  memberWallet?: string | null
): MemberPermissions {
  if (!memberWallet) {
    return { canInitiate: false, canVote: false, canExecute: false };
  }
  const found = multisig.members.find((m) => m.key.toBase58() === memberWallet);
  if (!found) {
    return { canInitiate: false, canVote: false, canExecute: false };
  }
  const mask = found.permissions.mask;
  return {
    canInitiate: (mask & sqds.types.Permission.Initiate) !== 0,
    canVote: (mask & sqds.types.Permission.Vote) !== 0,
    canExecute: (mask & sqds.types.Permission.Execute) !== 0,
  };
}

function mapSquadsProposalStatus(proposal: sqds.accounts.Proposal): {
  status: ProposalStatus;
  timestampSec: number | null;
} {
  const raw = proposal.status;
  switch (raw.__kind) {
    case 'Draft':
      return { status: 'DRAFT', timestampSec: bignumToNumber(raw.timestamp) };
    case 'Active':
      return { status: 'ACTIVE', timestampSec: bignumToNumber(raw.timestamp) };
    case 'Approved':
      return { status: 'APPROVED', timestampSec: bignumToNumber(raw.timestamp) };
    case 'Rejected':
      return { status: 'REJECTED', timestampSec: bignumToNumber(raw.timestamp) };
    case 'Executed':
      return { status: 'EXECUTED', timestampSec: bignumToNumber(raw.timestamp) };
    case 'Cancelled':
      return { status: 'CANCELLED', timestampSec: bignumToNumber(raw.timestamp) };
    default:
      return { status: 'UNKNOWN', timestampSec: null };
  }
}

export function computeProposalLifecycle(params: {
  multisig: sqds.accounts.Multisig;
  proposal: sqds.accounts.Proposal;
  transactionIndex: bigint;
  memberWallet?: string | null;
  nowSec?: number;
}): ProposalLifecycleModel {
  const { multisig, proposal, transactionIndex, memberWallet } = params;
  const nowSec = params.nowSec ?? Math.floor(Date.now() / 1000);

  const { status: proposalStatus, timestampSec } = mapSquadsProposalStatus(proposal);
  const memberPermissions = extractMemberPermissions(multisig, memberWallet);

  const staleIdx = bignumToBigInt(multisig.staleTransactionIndex);
  const isStale = transactionIndex <= staleIdx;

  const hasVoted = Boolean(
    memberWallet &&
      (proposal.approved.some((k) => k.toBase58() === memberWallet) ||
        proposal.rejected.some((k) => k.toBase58() === memberWallet) ||
        proposal.cancelled.some((k) => k.toBase58() === memberWallet))
  );

  const timeLockSeconds = multisig.timeLock;
  const unlockTimestampSec =
    proposalStatus === 'APPROVED' && timeLockSeconds > 0 && timestampSec !== null
      ? timestampSec + timeLockSeconds
      : null;

  // Squads v4 rule (Amendment v1.1 item 3):
  // Proposals that reached APPROVED before becoming stale remain executable.
  let executionState: ExecutionState;
  if (proposalStatus === 'EXECUTED') {
    executionState = 'EXECUTED';
  } else if (proposalStatus === 'APPROVED') {
    if (unlockTimestampSec !== null && nowSec < unlockTimestampSec) {
      executionState = 'TIMELOCK_PENDING';
    } else if (memberWallet && !memberPermissions.canExecute) {
      executionState = 'UNAVAILABLE';
    } else {
      executionState = 'EXECUTABLE';
    }
  } else if (proposalStatus === 'REJECTED' || proposalStatus === 'CANCELLED') {
    executionState = 'UNAVAILABLE';
  } else if (isStale) {
    executionState = 'UNAVAILABLE';
  } else {
    executionState = 'NOT_APPROVED';
  }

  return {
    proposalStatus,
    executionState,
    submissionState: 'IDLE',
    memberPermissions,
    isStale,
    hasVoted,
    threshold: multisig.threshold,
    approvalsCount: proposal.approved.length,
    rejectionsCount: proposal.rejected.length,
    cancellationsCount: proposal.cancelled.length,
    timeLockSeconds,
    unlockTimestampSec,
  };
}

interface DecodedTokenTransferPending {
  mint: string | null;
  decimals: number | null;
  rawAmount: bigint;
  direction: AssetChangeItem['direction'];
  sourceAccount: string | null;
  destinationAccount: string | null;
}

interface DecodedPermissionPending {
  item: PermissionItem;
  tokenAccountForMintLookup?: string;
}

export interface ProposalServiceOptions {
  getRpc: (cluster: SolanaCluster) => SolanaRpcAdapter;
  marketFetcher: MarketQualityFetcher;
  marketDataTier?: 'keyless' | 'pro';
  now?: () => Date;
}

export class ProposalService {
  private readonly getRpc: (cluster: SolanaCluster) => SolanaRpcAdapter;
  private readonly marketFetcher: MarketQualityFetcher;
  private readonly marketDataTier: 'keyless' | 'pro';
  private readonly now: () => Date;

  constructor(options: ProposalServiceOptions) {
    this.getRpc = options.getRpc;
    this.marketFetcher = options.marketFetcher;
    this.marketDataTier = options.marketDataTier ?? 'keyless';
    this.now = options.now ?? (() => new Date());
  }

  /**
   * P0 Read-Only Token Inspection (`GET /v1/review/token/:mint?cluster=mainnet-beta|devnet`).
   * Fuses on-chain SPL/Token-2022 permissions with CoinGecko Market Quality.
   */
  async reviewToken(params: {
    mint: string;
    cluster?: SolanaCluster;
  }): Promise<TokenReviewResponse> {
    const cluster = params.cluster ?? 'mainnet-beta';
    const mintPubkey = parseSolanaPublicKey(params.mint, 'mint');
    const mintAddress = mintPubkey.toBase58();
    const rpc = this.getRpc(cluster);

    let accountInfo: AccountInfo<Buffer> | null = null;
    try {
      accountInfo = await rpc.getAccountInfo(mintPubkey);
    } catch (err) {
      throw new ServiceHttpError({
        statusCode: 503,
        code: 'RPC_UNAVAILABLE',
        message: `Solana ${cluster} RPC failed while fetching mint ${mintAddress}: ${err instanceof Error ? err.message : String(err)}`,
        retryable: true,
      });
    }

    const inspected = inspectTokenMintAccount(mintPubkey, accountInfo);
    const warnings = [...inspected.warnings];

    const isDevnetNativeSol = cluster === 'devnet' && mintAddress === WRAPPED_SOL_MINT;
    let marketQuality: MarketQualityInfo;

    if (cluster === 'devnet' && !isDevnetNativeSol) {
      // Devnet custom/demo mints are NEVER given fabricated Mainnet prices or $0.00.
      marketQuality = createUnavailableMarketQuality(
        mintAddress,
        'devnet',
        this.marketDataTier,
        this.now().toISOString()
      );
      warnings.push(
        'Devnet demo mint — has no real monetary value and is not tracked on Mainnet CoinGecko.'
      );
    } else {
      let marketMap: Record<string, MarketQualityInfo> = {};
      try {
        marketMap = await this.marketFetcher.getMarketQualityMap([mintAddress]);
      } catch {
        marketMap = {};
      }
      marketQuality =
        marketMap[mintAddress] ??
        createUnavailableMarketQuality(
          mintAddress,
          'mainnet-beta',
          this.marketDataTier,
          this.now().toISOString()
        );

      if (marketQuality.referencePriceUsd === null) {
        marketQuality = {
          ...marketQuality,
          priceStatusMessage: PRICE_UNAVAILABLE_MESSAGE,
        };
        warnings.push(PRICE_UNAVAILABLE_MESSAGE);
      }
      if (isDevnetNativeSol) {
        warnings.push(
          'Devnet SOL asset — displayed USD reference price is Mainnet-beta CoinGecko market data.'
        );
      }
    }

    if (
      marketQuality.largestPoolLiquidityUsd !== null &&
      marketQuality.largestPoolLiquidityUsd < 10_000
    ) {
      warnings.push(
        `Low pool liquidity ($${marketQuality.largestPoolLiquidityUsd.toFixed(0)} USD).`
      );
    }
    if (marketQuality.poolAgeDays !== null && marketQuality.poolAgeDays < 7) {
      warnings.push(`Newly created pool (${marketQuality.poolAgeDays.toFixed(1)} days old).`);
    }

    return {
      ok: true,
      mint: mintAddress,
      cluster,
      decimals: inspected.decimals,
      tokenProgram: inspected.tokenProgram,
      existingTokenPermissions: inspected.existingTokenPermissions,
      marketQuality: {
        ...marketQuality,
        attribution: { ...DEFAULT_COINGECKO_ATTRIBUTION },
      },
      warnings: Array.from(new Set(warnings)),
      attribution: { ...DEFAULT_COINGECKO_ATTRIBUTION },
    };
  }

  /**
   * Squads v4 Proposal Review (`POST /v1/review/proposal`).
   * Reads Multisig + Proposal + VaultTransaction + referenced Mints from RPC,
   * fuses CoinGecko Market Quality, and builds a NormalizedReviewModel.
   */
  async reviewProposal(req: ProposalReviewRequest): Promise<ProposalReviewResponse> {
    const cluster = parseClusterParam(req.cluster, 'devnet');
    const multisigPubkey = parseSolanaPublicKey(req.multisigPda, 'multisigPda');
    const txIndex = parseTransactionIndex(req.transactionIndex);
    const memberWallet = req.memberWallet
      ? parseSolanaPublicKey(req.memberWallet, 'memberWallet').toBase58()
      : null;

    const [proposalPda] = sqds.getProposalPda({
      multisigPda: multisigPubkey,
      transactionIndex: txIndex,
    });
    const [vaultTxPda] = sqds.getTransactionPda({
      multisigPda: multisigPubkey,
      index: txIndex,
    });

    const rpc = this.getRpc(cluster);
    let multisigInfo: AccountInfo<Buffer> | null;
    let proposalInfo: AccountInfo<Buffer> | null;
    let vaultTxInfo: AccountInfo<Buffer> | null;

    try {
      [multisigInfo, proposalInfo, vaultTxInfo] = await rpc.getMultipleAccountsInfo([
        multisigPubkey,
        proposalPda,
        vaultTxPda,
      ]);
    } catch (err) {
      throw new ServiceHttpError({
        statusCode: 503,
        code: 'RPC_UNAVAILABLE',
        message: `Solana ${cluster} RPC failed while loading Squads proposal accounts: ${err instanceof Error ? err.message : String(err)}`,
        retryable: true,
      });
    }

    if (!multisigInfo) {
      throw new ServiceHttpError({
        statusCode: 404,
        code: 'NOT_FOUND',
        message: `Squads Multisig account ${multisigPubkey.toBase58()} not found on ${cluster}.`,
      });
    }
    if (!proposalInfo) {
      throw new ServiceHttpError({
        statusCode: 404,
        code: 'NOT_FOUND',
        message: `Squads Proposal #${txIndex.toString()} (${proposalPda.toBase58()}) not found on ${cluster}.`,
      });
    }
    if (!vaultTxInfo) {
      throw new ServiceHttpError({
        statusCode: 404,
        code: 'NOT_FOUND',
        message: `Squads VaultTransaction #${txIndex.toString()} (${vaultTxPda.toBase58()}) not found on ${cluster}.`,
      });
    }

    const [multisig] = sqds.accounts.Multisig.fromAccountInfo(multisigInfo);
    const [proposal] = sqds.accounts.Proposal.fromAccountInfo(proposalInfo);
    const [vaultTx] = sqds.accounts.VaultTransaction.fromAccountInfo(vaultTxInfo);
    const [vaultPda] = sqds.getVaultPda({
      multisigPda: multisigPubkey,
      index: vaultTx.vaultIndex,
    });
    const vaultPdaStr = vaultPda.toBase58();

    // Resolve static keys + Address Lookup Table (ALT) keys in canonical v0 order
    const resolvedKeys: PublicKey[] = [...vaultTx.message.accountKeys];
    if (vaultTx.message.addressTableLookups.length > 0) {
      const writableAltKeys: PublicKey[] = [];
      const readonlyAltKeys: PublicKey[] = [];
      for (const lookup of vaultTx.message.addressTableLookups) {
        const alt = await rpc.getAddressLookupTable(lookup.accountKey);
        if (!alt) {
          throw new ServiceHttpError({
            statusCode: 503,
            code: 'RPC_UNAVAILABLE',
            message: `Address Lookup Table ${lookup.accountKey.toBase58()} could not be loaded.`,
            retryable: true,
          });
        }
        for (const idx of lookup.writableIndexes) {
          const addr = alt.state.addresses[idx];
          if (addr) writableAltKeys.push(addr);
        }
        for (const idx of lookup.readonlyIndexes) {
          const addr = alt.state.addresses[idx];
          if (addr) readonlyAltKeys.push(addr);
        }
      }
      resolvedKeys.push(...writableAltKeys, ...readonlyAltKeys);
    }

    const programIdSet = new Set<string>();
    const pendingTransfers: DecodedTokenTransferPending[] = [];
    const pendingPermissions: DecodedPermissionPending[] = [];
    const tokenAccountsToLookup = new Set<string>();
    const mintsToInspect = new Set<string>();
    let hasSwapProgram = false;

    for (const ix of vaultTx.message.instructions) {
      const programKey = resolvedKeys[ix.programIdIndex];
      if (!programKey) continue;
      const programIdStr = programKey.toBase58();
      programIdSet.add(programIdStr);

      const ixKeys = Array.from(ix.accountIndexes).map((idx) => resolvedKeys[idx] ?? null);
      const data = Uint8Array.from(ix.data);

      if (programIdStr === JUPITER_V6_PROGRAM_ID) {
        hasSwapProgram = true;
      }

      // SystemProgram.transfer (u32 LE opcode 2 + u64 LE lamports)
      if (programKey.equals(SystemProgram.programId) && data.length >= 12) {
        const opcode = readU32LE(data, 0);
        if (opcode === 2) {
          const lamports = readU64LE(data, 4);
          const source = ixKeys[0]?.toBase58() ?? null;
          const dest = ixKeys[1]?.toBase58() ?? null;
          const direction: AssetChangeItem['direction'] =
            source === vaultPdaStr
              ? 'OUTGOING'
              : dest === vaultPdaStr
                ? 'INCOMING'
                : 'UNKNOWN';
          pendingTransfers.push({
            mint: WRAPPED_SOL_MINT,
            decimals: 9,
            rawAmount: lamports,
            direction,
            sourceAccount: source,
            destinationAccount: dest,
          });
          mintsToInspect.add(WRAPPED_SOL_MINT);
        }
        continue;
      }

      // SPL Token / Token-2022 instructions
      if (
        (programKey.equals(TOKEN_PROGRAM_ID) || programKey.equals(TOKEN_2022_PROGRAM_ID)) &&
        data.length >= 1
      ) {
        const opcode = data[0];
        const isT22 = programKey.equals(TOKEN_2022_PROGRAM_ID);

        if (opcode === 3 && data.length >= 9) {
          // Transfer (source, dest, owner)
          const rawAmount = readU64LE(data, 1);
          const source = ixKeys[0]?.toBase58() ?? null;
          const dest = ixKeys[1]?.toBase58() ?? null;
          const owner = ixKeys[2]?.toBase58() ?? null;
          if (source) tokenAccountsToLookup.add(source);
          pendingTransfers.push({
            mint: null,
            decimals: null,
            rawAmount,
            direction: owner === vaultPdaStr ? 'OUTGOING' : 'UNKNOWN',
            sourceAccount: source,
            destinationAccount: dest,
          });
        } else if (opcode === 12 && data.length >= 10) {
          // TransferChecked (source, mint, dest, owner)
          const rawAmount = readU64LE(data, 1);
          const decimals = data[9];
          const source = ixKeys[0]?.toBase58() ?? null;
          const mint = ixKeys[1]?.toBase58() ?? null;
          const dest = ixKeys[2]?.toBase58() ?? null;
          const owner = ixKeys[3]?.toBase58() ?? null;
          if (mint) mintsToInspect.add(mint);
          pendingTransfers.push({
            mint,
            decimals,
            rawAmount,
            direction: owner === vaultPdaStr ? 'OUTGOING' : 'UNKNOWN',
            sourceAccount: source,
            destinationAccount: dest,
          });
        } else if (isT22 && opcode === 26 && data.length >= 19 && data[1] === 1) {
          // Token-2022 TransferFeeExtension::TransferCheckedWithFee
          const rawAmount = readU64LE(data, 2);
          const decimals = data[10];
          const source = ixKeys[0]?.toBase58() ?? null;
          const mint = ixKeys[1]?.toBase58() ?? null;
          const dest = ixKeys[2]?.toBase58() ?? null;
          const owner = ixKeys[3]?.toBase58() ?? null;
          if (mint) mintsToInspect.add(mint);
          pendingTransfers.push({
            mint,
            decimals,
            rawAmount,
            direction: owner === vaultPdaStr ? 'OUTGOING' : 'UNKNOWN',
            sourceAccount: source,
            destinationAccount: dest,
          });
        } else if (opcode === 4 && data.length >= 9) {
          // Approve (source, delegate, owner)
          const rawAmount = readU64LE(data, 1);
          const source = ixKeys[0]?.toBase58() ?? null;
          const delegate = ixKeys[1]?.toBase58() ?? null;
          if (source) tokenAccountsToLookup.add(source);
          pendingPermissions.push({
            tokenAccountForMintLookup: source ?? undefined,
            item: {
              scope: 'PROPOSAL_CHANGE',
              kind: 'TOKEN_APPROVE_DELEGATE',
              severity: 'HIGH',
              title: 'Grants token delegate spending approval',
              detail: `Authorizes delegate ${delegate ?? 'unknown'} to spend up to raw=${rawAmount.toString()} from token account ${source ?? 'unknown'}.`,
              mint: null,
              authorityAddress: delegate,
              extensionTag: null,
              transferFeeBps: null,
              maximumFeeRaw: null,
            },
          });
        } else if (opcode === 13 && data.length >= 10) {
          // ApproveChecked (source, mint, delegate, owner)
          const rawAmount = readU64LE(data, 1);
          const decimals = data[9];
          const source = ixKeys[0]?.toBase58() ?? null;
          const mint = ixKeys[1]?.toBase58() ?? null;
          const delegate = ixKeys[2]?.toBase58() ?? null;
          if (mint) mintsToInspect.add(mint);
          pendingPermissions.push({
            item: {
              scope: 'PROPOSAL_CHANGE',
              kind: 'TOKEN_APPROVE_DELEGATE',
              severity: 'HIGH',
              title: 'Grants token delegate spending approval',
              detail: `Authorizes delegate ${delegate ?? 'unknown'} to spend up to ${formatRawTokenAmount(rawAmount, decimals)} tokens from ${source ?? 'unknown'}.`,
              mint,
              authorityAddress: delegate,
              extensionTag: null,
              transferFeeBps: null,
              maximumFeeRaw: null,
            },
          });
        } else if (opcode === 6 && data.length >= 3) {
          // SetAuthority (account, currentAuthority)
          const authorityType = data[1];
          const hasNewAuthority = data[2] === 1 && data.length >= 35;
          const newAuthority = hasNewAuthority
            ? new PublicKey(data.slice(3, 35)).toBase58()
            : null;
          const targetAccount = ixKeys[0]?.toBase58() ?? null;
          const authName = SPL_AUTHORITY_TYPES[authorityType] ?? `Type(${authorityType})`;
          pendingPermissions.push({
            item: {
              scope: 'PROPOSAL_CHANGE',
              kind: 'SET_AUTHORITY',
              severity: 'CRITICAL',
              title: `Changes ${authName} authority`,
              detail: newAuthority
                ? `Reassigns ${authName} on ${targetAccount ?? 'account'} to ${newAuthority}.`
                : `Revokes ${authName} on ${targetAccount ?? 'account'}.`,
              mint: null,
              authorityAddress: newAuthority,
              extensionTag: null,
              transferFeeBps: null,
              maximumFeeRaw: null,
            },
          });
        } else if ((opcode === 8 && data.length >= 9) || (opcode === 15 && data.length >= 10)) {
          // Burn / BurnChecked
          const rawAmount = readU64LE(data, 1);
          const decimals = opcode === 15 ? data[9] : null;
          const source = ixKeys[0]?.toBase58() ?? null;
          const mint = ixKeys[1]?.toBase58() ?? null;
          if (mint) mintsToInspect.add(mint);
          pendingTransfers.push({
            mint,
            decimals,
            rawAmount,
            direction: 'BURN',
            sourceAccount: source,
            destinationAccount: null,
          });
        } else if (opcode === 9) {
          // CloseAccount (account, dest, owner)
          const source = ixKeys[0]?.toBase58() ?? null;
          const dest = ixKeys[1]?.toBase58() ?? null;
          if (source) tokenAccountsToLookup.add(source);
          pendingTransfers.push({
            mint: null,
            decimals: 0,
            rawAmount: 0n,
            direction: 'CLOSE_ACCOUNT',
            sourceAccount: source,
            destinationAccount: dest,
          });
        }
      }
    }

    // Resolve mints from SPL/Token-2022 token accounts when instruction omitted mint key
    const tokenAccountToMint = new Map<string, string>();
    const tokenAccountKeys = Array.from(tokenAccountsToLookup).map((k) => new PublicKey(k));
    if (tokenAccountKeys.length > 0) {
      const tokenAccountInfos = await rpc.getMultipleAccountsInfo(tokenAccountKeys);
      for (let i = 0; i < tokenAccountKeys.length; i++) {
        const info = tokenAccountInfos[i];
        const keyStr = tokenAccountKeys[i].toBase58();
        if (!info) continue;
        try {
          const programId = info.owner.equals(TOKEN_2022_PROGRAM_ID)
            ? TOKEN_2022_PROGRAM_ID
            : TOKEN_PROGRAM_ID;
          const unpacked = unpackAccount(tokenAccountKeys[i], info, programId);
          const mintStr = unpacked.mint.toBase58();
          tokenAccountToMint.set(keyStr, mintStr);
          mintsToInspect.add(mintStr);
        } catch {
          // Best-effort fallback: raw SPL token account mint is bytes [0..32]
          if (info.data.length >= 32) {
            const mintStr = new PublicKey(info.data.subarray(0, 32)).toBase58();
            tokenAccountToMint.set(keyStr, mintStr);
            mintsToInspect.add(mintStr);
          }
        }
      }
    }

    // Inspect all non-SOL mints on-chain for Existing Token Permissions
    const nonSolMints = Array.from(mintsToInspect).filter((m) => m !== WRAPPED_SOL_MINT);
    const inspectedMintMap = new Map<string, InspectedMintResult>();
    const existingTokenPermissions: PermissionItem[] = [];
    const warnings: string[] = [];

    if (nonSolMints.length > 0) {
      const mintPubkeys = nonSolMints.map((m) => new PublicKey(m));
      const mintInfos = await rpc.getMultipleAccountsInfo(mintPubkeys);
      for (let i = 0; i < mintPubkeys.length; i++) {
        const result = inspectTokenMintAccount(mintPubkeys[i], mintInfos[i]);
        inspectedMintMap.set(result.mint, result);
        existingTokenPermissions.push(...result.existingTokenPermissions);
        warnings.push(...result.warnings);
      }
    }

    // Fetch CoinGecko Market Quality cleanly separating Devnet demo mints from Mainnet reference prices
    const marketMintsToFetch = Array.from(mintsToInspect).filter((mint) => {
      if (cluster === 'mainnet-beta') return true;
      return mint === WRAPPED_SOL_MINT;
    });

    let fetchedMarketMap: Record<string, MarketQualityInfo> = {};
    if (marketMintsToFetch.length > 0) {
      try {
        fetchedMarketMap = await this.marketFetcher.getMarketQualityMap(marketMintsToFetch);
      } catch {
        fetchedMarketMap = {};
      }
    }

    const marketQualityList: MarketQualityInfo[] = [];
    const marketByMint = new Map<string, MarketQualityInfo>();
    const fetchedAtIso = this.now().toISOString();

    for (const mint of mintsToInspect) {
      const isDevnetCustomMint = cluster === 'devnet' && mint !== WRAPPED_SOL_MINT;
      let mq: MarketQualityInfo;
      if (isDevnetCustomMint) {
        mq = createUnavailableMarketQuality(mint, 'devnet', this.marketDataTier, fetchedAtIso);
      } else {
        mq =
          fetchedMarketMap[mint] ??
          createUnavailableMarketQuality(mint, 'mainnet-beta', this.marketDataTier, fetchedAtIso);
        if (mq.referencePriceUsd === null) {
          mq = { ...mq, priceStatusMessage: PRICE_UNAVAILABLE_MESSAGE };
        }
      }
      const normalizedMq: MarketQualityInfo = {
        ...mq,
        attribution: { ...DEFAULT_COINGECKO_ATTRIBUTION },
      };
      marketByMint.set(mint, normalizedMq);
      marketQualityList.push(normalizedMq);
    }

    // Finalize proposalPermissionChanges with resolved mints
    const proposalPermissionChanges: PermissionItem[] = pendingPermissions.map((entry) => {
      const resolvedMint =
        entry.item.mint ??
        (entry.tokenAccountForMintLookup
          ? (tokenAccountToMint.get(entry.tokenAccountForMintLookup) ?? null)
          : null);
      return {
        ...entry.item,
        mint: resolvedMint,
      };
    });

    // Finalize AssetChangeItems keeping all 5 distinct amount/value fields uncollapsed
    const assetChanges: AssetChangeItem[] = pendingTransfers.map((t) => {
      const resolvedMint =
        t.mint ??
        (t.sourceAccount ? (tokenAccountToMint.get(t.sourceAccount) ?? null) : null) ??
        'UNKNOWN_MINT';
      const inspectedMint = inspectedMintMap.get(resolvedMint);
      const decimals = t.decimals ?? inspectedMint?.decimals ?? (resolvedMint === WRAPPED_SOL_MINT ? 9 : 0);
      const requestedAmountUi = formatRawTokenAmount(t.rawAmount, decimals);

      const mq = marketByMint.get(resolvedMint);
      const isDevnetDemoAsset = cluster === 'devnet';
      const hasValidReferencePrice =
        mq !== undefined &&
        mq.referencePriceUsd !== null &&
        Number.isFinite(mq.referencePriceUsd) &&
        mq.referencePriceUsd > 0;

      const numericAmount = Number(requestedAmountUi);
      const referenceUsdValue =
        hasValidReferencePrice && Number.isFinite(numericAmount)
          ? Number((numericAmount * (mq.referencePriceUsd as number)).toFixed(4))
          : null;

      return {
        mint: resolvedMint,
        symbol:
          resolvedMint === WRAPPED_SOL_MINT
            ? 'SOL'
            : (mq?.symbol ?? (isDevnetDemoAsset ? 'DEVNET-DEMO' : null)),
        decimals,
        direction: t.direction,
        sourceAccount: t.sourceAccount,
        destinationAccount: t.destinationAccount,
        requestedAmountUi,
        minimumReceivedUi: null,
        simulatedReceivedUi: null,
        referenceUsdValue,
        confirmedReceivedUi: null,
        isDevnetDemoAsset,
        marketReferenceCluster: hasValidReferencePrice ? mq.sourceCluster : null,
        priceUnavailableReason: hasValidReferencePrice ? null : PRICE_UNAVAILABLE_MESSAGE,
      };
    });

    // Categorize transaction without ever labeling an outgoing transfer as -100% loss
    const hasOutgoing = assetChanges.some((a) => a.direction === 'OUTGOING');
    const hasIncoming = assetChanges.some((a) => a.direction === 'INCOMING');
    const hasAssetOps = assetChanges.length > 0;
    const hasPermOps = proposalPermissionChanges.length > 0;

    let category: TransactionCategory;
    if (hasAssetOps && hasPermOps) {
      category = 'MULTI_ACTION';
    } else if (hasPermOps) {
      category = 'PERMISSION_CHANGE';
    } else if (hasSwapProgram || (hasOutgoing && hasIncoming)) {
      category = 'SWAP';
    } else if (hasAssetOps) {
      category = 'TRANSFER';
    } else {
      category = 'UNKNOWN';
    }

    if (cluster === 'devnet') {
      warnings.unshift(
        'Solana Devnet proposal — assets are Devnet demonstration tokens. Any SOL/USDC USD figures reflect Mainnet-beta CoinGecko reference prices.'
      );
    }
    if (proposalPermissionChanges.length > 0) {
      warnings.push(
        `Proposal includes ${proposalPermissionChanges.length} permission change(s) — review delegate or authority targets carefully.`
      );
    }
    if (assetChanges.some((a) => a.referenceUsdValue === null)) {
      warnings.push(PRICE_UNAVAILABLE_MESSAGE);
    }

    const lifecycle = computeProposalLifecycle({
      multisig,
      proposal,
      transactionIndex: txIndex,
      memberWallet,
      nowSec: Math.floor(this.now().getTime() / 1000),
    });

    const headline = this.buildHeadline(category, assetChanges, proposalPermissionChanges);
    const summary = this.buildSummary(
      cluster,
      category,
      assetChanges,
      existingTokenPermissions,
      proposalPermissionChanges
    );

    const review: NormalizedReviewModel = {
      cluster,
      multisigPda: multisigPubkey.toBase58(),
      vaultPda: vaultPdaStr,
      proposalPda: proposalPda.toBase58(),
      transactionIndex: txIndex.toString(),
      category,
      headline,
      summary,
      verifiedLocallyOnDevice: false,
      lifecycle,
      assetChanges,
      marketQuality: marketQualityList,
      existingTokenPermissions,
      proposalPermissionChanges,
      programIds: Array.from(programIdSet),
      warnings: Array.from(new Set(warnings)),
      isDevnetDemo: cluster === 'devnet',
      attribution: { ...DEFAULT_COINGECKO_ATTRIBUTION },
    };

    return {
      ok: true,
      review,
    };
  }

  private buildHeadline(
    category: TransactionCategory,
    assetChanges: AssetChangeItem[],
    proposalPermissionChanges: PermissionItem[]
  ): string {
    if (category === 'MULTI_ACTION') {
      return `Transfer & ${proposalPermissionChanges.length} Permission Change(s)`;
    }
    if (category === 'PERMISSION_CHANGE') {
      return proposalPermissionChanges[0]?.title ?? 'Permission Change Proposal';
    }
    if (category === 'SWAP') {
      return 'Token Swap Proposal';
    }
    if (category === 'TRANSFER' && assetChanges.length > 0) {
      const first = assetChanges[0];
      const sym = first.symbol ?? first.mint.slice(0, 6);
      return `Transfer ${first.requestedAmountUi} ${sym}`;
    }
    return 'Squads Vault Proposal';
  }

  private buildSummary(
    cluster: SolanaCluster,
    category: TransactionCategory,
    assetChanges: AssetChangeItem[],
    existingTokenPermissions: PermissionItem[],
    proposalPermissionChanges: PermissionItem[]
  ): string {
    const parts: string[] = [];
    if (assetChanges.length > 0) {
      const first = assetChanges[0];
      const sym = first.symbol ?? first.mint.slice(0, 6);
      const usdPart =
        first.referenceUsdValue !== null
          ? ` (~$${first.referenceUsdValue.toFixed(2)} Mainnet ref)`
          : '';
      parts.push(`${first.direction.toLowerCase()} ${first.requestedAmountUi} ${sym}${usdPart}`);
    }
    if (proposalPermissionChanges.length > 0) {
      parts.push(`${proposalPermissionChanges.length} proposal permission change(s)`);
    }
    if (existingTokenPermissions.length > 0) {
      const highRiskCount = existingTokenPermissions.filter(
        (p) => p.severity === 'HIGH' || p.severity === 'CRITICAL'
      ).length;
      if (highRiskCount > 0) {
        parts.push(`${highRiskCount} high-risk existing token permission(s)`);
      }
    }
    const prefix = cluster === 'devnet' ? '[Devnet] ' : '[Mainnet] ';
    return `${prefix}${category}: ${parts.join('; ') || 'No decoded balance or permission changes.'}`;
  }

  /**
   * Builds an unsigned Squads v4 vote (and optionally combined execute) transaction.
   * Follows Master Plan Section 2.2:
   *   Only combines proposalApprove + vaultTransactionExecute when:
   *     1. action === 'APPROVE' and includeExecute === true
   *     2. this vote reaches multisig.threshold
   *     3. multisig.timeLock === 0
   *     4. member has Execute permission
   *     5. serialized VersionedTransaction byte length <= 1,232 bytes
   */
  async buildVoteTransaction(req: BuildVoteRequest): Promise<BuildVoteResponse> {
    const cluster = parseClusterParam(req.cluster, 'devnet');
    const multisigPubkey = parseSolanaPublicKey(req.multisigPda, 'multisigPda');
    const memberPubkey = parseSolanaPublicKey(req.memberWallet, 'memberWallet');
    const txIndex = parseTransactionIndex(req.transactionIndex);

    const allowedActions: VoteAction[] = ['APPROVE', 'REJECT', 'CANCEL', 'EXECUTE'];
    if (!allowedActions.includes(req.action)) {
      throw new ServiceHttpError({
        statusCode: 400,
        code: 'INVALID_REQUEST',
        message: `Unsupported action '${String(req.action)}'. Expected APPROVE, REJECT, CANCEL, or EXECUTE.`,
        details: { field: 'action' },
      });
    }

    const [proposalPda] = sqds.getProposalPda({
      multisigPda: multisigPubkey,
      transactionIndex: txIndex,
    });
    const [vaultTxPda] = sqds.getTransactionPda({
      multisigPda: multisigPubkey,
      index: txIndex,
    });

    const rpc = this.getRpc(cluster);
    const [multisigInfo, proposalInfo] = await rpc.getMultipleAccountsInfo([
      multisigPubkey,
      proposalPda,
    ]);
    if (!multisigInfo) {
      throw new ServiceHttpError({
        statusCode: 404,
        code: 'NOT_FOUND',
        message: `Multisig ${multisigPubkey.toBase58()} not found on ${cluster}.`,
      });
    }
    if (!proposalInfo) {
      throw new ServiceHttpError({
        statusCode: 404,
        code: 'NOT_FOUND',
        message: `Proposal #${txIndex.toString()} not found on ${cluster}.`,
      });
    }

    const [multisig] = sqds.accounts.Multisig.fromAccountInfo(multisigInfo);
    const [proposal] = sqds.accounts.Proposal.fromAccountInfo(proposalInfo);
    const memberPerms = extractMemberPermissions(multisig, memberPubkey.toBase58());
    const { status: proposalStatus } = mapSquadsProposalStatus(proposal);

    if (req.action === 'EXECUTE') {
      if (!memberPerms.canExecute) {
        throw new ServiceHttpError({
          statusCode: 403,
          code: 'INVALID_REQUEST',
          message: 'Wallet does not have Execute permission on this Squads multisig.',
        });
      }
    } else if (!memberPerms.canVote) {
      throw new ServiceHttpError({
        statusCode: 403,
        code: 'INVALID_REQUEST',
        message: 'Wallet does not have Vote permission on this Squads multisig.',
      });
    }

    const connectionLike = {
      getAccountInfo: (key: PublicKey) => rpc.getAccountInfo(key),
      getAddressLookupTable: async (key: PublicKey) => ({
        context: { slot: 0 },
        value: await rpc.getAddressLookupTable(key),
      }),
    } as unknown as Connection;

    const { blockhash, lastValidBlockHeight } = await rpc.getLatestBlockhash();

    const compileUnsigned = (
      instructions: TransactionInstruction[],
      alts: AddressLookupTableAccount[] = []
    ): Uint8Array => {
      const msg = new TransactionMessage({
        payerKey: memberPubkey,
        recentBlockhash: blockhash,
        instructions,
      }).compileToV0Message(alts);
      const tx = new VersionedTransaction(msg);
      return tx.serialize();
    };

    const primaryInstructions: TransactionInstruction[] = [];
    let primaryAlts: AddressLookupTableAccount[] = [];
    let includesExecute = false;

    if (req.action === 'APPROVE') {
      primaryInstructions.push(
        sqds.instructions.proposalApprove({
          multisigPda: multisigPubkey,
          transactionIndex: txIndex,
          member: memberPubkey,
        })
      );
    } else if (req.action === 'REJECT') {
      primaryInstructions.push(
        sqds.instructions.proposalReject({
          multisigPda: multisigPubkey,
          transactionIndex: txIndex,
          member: memberPubkey,
        })
      );
    } else if (req.action === 'CANCEL') {
      primaryInstructions.push(
        proposalStatus === 'APPROVED'
          ? sqds.instructions.proposalCancelV2({
              multisigPda: multisigPubkey,
              transactionIndex: txIndex,
              member: memberPubkey,
            })
          : sqds.instructions.proposalCancel({
              multisigPda: multisigPubkey,
              transactionIndex: txIndex,
              member: memberPubkey,
            })
      );
    } else {
      const execBuilt = await sqds.instructions.vaultTransactionExecute({
        connection: connectionLike,
        multisigPda: multisigPubkey,
        transactionIndex: txIndex,
        member: memberPubkey,
      });
      primaryInstructions.push(execBuilt.instruction);
      primaryAlts = execBuilt.lookupTableAccounts;
      includesExecute = true;
    }

    let finalBytes = compileUnsigned(primaryInstructions, primaryAlts);

    // Master Plan Section 2.2: Combine APPROVE + EXECUTE only when all 5 conditions hold
    if (req.action === 'APPROVE' && req.includeExecute) {
      const alreadyApproved = proposal.approved.some((k) => k.equals(memberPubkey));
      const approvalsAfterVote = proposal.approved.length + (alreadyApproved ? 0 : 1);
      const canCombine =
        approvalsAfterVote >= multisig.threshold &&
        multisig.timeLock === 0 &&
        memberPerms.canExecute;

      if (canCombine) {
        const vaultTxExists = await rpc.getAccountInfo(vaultTxPda);
        if (vaultTxExists) {
          const execBuilt = await sqds.instructions.vaultTransactionExecute({
            connection: connectionLike,
            multisigPda: multisigPubkey,
            transactionIndex: txIndex,
            member: memberPubkey,
          });
          const combinedBytes = compileUnsigned(
            [...primaryInstructions, execBuilt.instruction],
            execBuilt.lookupTableAccounts
          );
          if (combinedBytes.length <= MAX_SOLANA_TX_BYTES) {
            finalBytes = combinedBytes;
            includesExecute = true;
          }
        }
      }
    }

    return {
      ok: true,
      cluster,
      multisigPda: multisigPubkey.toBase58(),
      proposalPda: proposalPda.toBase58(),
      transactionIndex: txIndex.toString(),
      action: req.action,
      includesExecute,
      unsignedTransactionBase64: Buffer.from(finalBytes).toString('base64'),
      serializedByteLength: finalBytes.length,
      recentBlockhash: blockhash,
      lastValidBlockHeight,
    };
  }
}

export interface SeekerServiceOptions {
  mainnetRpc: SolanaRpcAdapter;
  skrMintAddress?: string;
  now?: () => Date;
}

/**
 * Mainnet read-only SGT (Seeker Genesis Token) and SKR balance lookup.
 * Explicitly separates all 4 identity properties per Amendment v1.1 / Section 2.4:
 *   1. ownsValidSgt              - Verified via Mainnet Token-2022 TokenGroupMember (tag 23) === GT22s...f99Te
 *   2. walletConnectedViaMwa     - Client-reported MWA session flag (never inferred from SGT)
 *   3. deviceRunningAppLabel     - Reported only by Android client, not verifiable via RPC
 *   4. signingKeyHardwareOrigin  - Unknown via RPC, requires wallet hardware attestation
 */
export class SeekerService {
  private readonly mainnetRpc: SolanaRpcAdapter;
  private readonly skrMintAddress: string;
  private readonly now: () => Date;

  constructor(options: SeekerServiceOptions) {
    this.mainnetRpc = options.mainnetRpc;
    this.skrMintAddress = options.skrMintAddress?.trim() || DEFAULT_SKR_MINT_ADDRESS;
    this.now = options.now ?? (() => new Date());
  }

  async verifyWallet(params: {
    wallet: string;
    walletConnectedViaMwa?: boolean;
  }): Promise<SeekerVerifyResponse> {
    const walletPubkey = parseSolanaPublicKey(params.wallet, 'wallet');
    const walletAddress = walletPubkey.toBase58();

    let token2022Accounts: OwnedTokenAccountEntry[];
    try {
      token2022Accounts = await this.mainnetRpc.getTokenAccountsByOwner(walletPubkey, {
        programId: TOKEN_2022_PROGRAM_ID,
      });
    } catch (err) {
      throw new ServiceHttpError({
        statusCode: 503,
        code: 'RPC_UNAVAILABLE',
        message: `Mainnet RPC failed while verifying SGT holdings: ${err instanceof Error ? err.message : String(err)}`,
        retryable: true,
      });
    }

    // Extract candidate Token-2022 mints held with balance >= 1
    const candidateMints: PublicKey[] = [];
    const seenMints = new Set<string>();
    for (const entry of token2022Accounts) {
      try {
        const unpackedAcct = unpackAccount(
          entry.pubkey,
          entry.account,
          TOKEN_2022_PROGRAM_ID
        );
        if (unpackedAcct.amount >= 1n) {
          const mintStr = unpackedAcct.mint.toBase58();
          if (!seenMints.has(mintStr)) {
            seenMints.add(mintStr);
            candidateMints.push(unpackedAcct.mint);
          }
        }
      } catch {
        // Ignore malformed token accounts
      }
    }

    let ownsValidSgt = false;
    let sgtMint: string | null = null;

    if (candidateMints.length > 0) {
      const mintInfos = await this.mainnetRpc.getMultipleAccountsInfo(candidateMints);
      for (let i = 0; i < candidateMints.length; i++) {
        const info = mintInfos[i];
        const mintKey = candidateMints[i];
        if (!info || !info.owner.equals(TOKEN_2022_PROGRAM_ID)) continue;
        try {
          const unpackedMint = unpackMint(mintKey, info, TOKEN_2022_PROGRAM_ID);
          const groupMember = getTokenGroupMemberState(unpackedMint);
          if (
            groupMember?.group &&
            groupMember?.mint &&
            groupMember.group.toBase58() === SGT_GROUP_ADDRESS &&
            groupMember.mint.equals(mintKey)
          ) {
            ownsValidSgt = true;
            sgtMint = mintKey.toBase58();
            break;
          }
        } catch {
          // Ignore non-standard mint accounts
        }
      }
    }

    // Read-only SKR token balance lookup (best effort — never fails SGT verification)
    let skrBalanceUi: string | null = null;
    try {
      const skrMintPubkey = new PublicKey(this.skrMintAddress);
      const [skrAccounts, skrMintInfo] = await Promise.all([
        this.mainnetRpc.getTokenAccountsByOwner(walletPubkey, { mint: skrMintPubkey }),
        this.mainnetRpc.getAccountInfo(skrMintPubkey),
      ]);
      if (skrAccounts.length > 0) {
        let decimals = 6;
        if (skrMintInfo) {
          try {
            const prog = skrMintInfo.owner.equals(TOKEN_2022_PROGRAM_ID)
              ? TOKEN_2022_PROGRAM_ID
              : TOKEN_PROGRAM_ID;
            decimals = unpackMint(skrMintPubkey, skrMintInfo, prog).decimals;
          } catch {
            decimals = 6;
          }
        }
        let totalRaw = 0n;
        for (const entry of skrAccounts) {
          try {
            const prog = entry.account.owner.equals(TOKEN_2022_PROGRAM_ID)
              ? TOKEN_2022_PROGRAM_ID
              : TOKEN_PROGRAM_ID;
            totalRaw += unpackAccount(entry.pubkey, entry.account, prog).amount;
          } catch {
            // Skip malformed account
          }
        }
        skrBalanceUi = formatRawTokenAmount(totalRaw, decimals);
      }
    } catch {
      skrBalanceUi = null;
    }

    return {
      ok: true,
      wallet: walletAddress,
      cluster: 'mainnet-beta',
      ownsValidSgt,
      sgtMint,
      sgtGroupAddress: SGT_GROUP_ADDRESS,
      skrBalanceUi,
      walletConnectedViaMwa: Boolean(params.walletConnectedViaMwa),
      deviceRunningAppLabel: DEVICE_RUNNING_APP_HONEST_LABEL,
      signingKeyHardwareOrigin: SIGNING_KEY_ORIGIN_HONEST_LABEL,
      checkedAtIso: this.now().toISOString(),
    };
  }
}

export function createProposalService(env?: ReviewWorkerEnv): ProposalService {
  const devnetUrl =
    env?.SOLANA_DEVNET_RPC_SECRET_URL?.trim() ||
    env?.SOLANA_DEVNET_RPC_URL?.trim() ||
    DEFAULT_DEVNET_RPC;
  const mainnetUrl =
    env?.SOLANA_MAINNET_RPC_SECRET_URL?.trim() ||
    env?.SOLANA_MAINNET_RPC_URL?.trim() ||
    DEFAULT_MAINNET_RPC;
  const hasProKey = Boolean(env?.COINGECKO_API_KEY && env.COINGECKO_API_KEY.trim().length > 0);
  return new ProposalService({
    getRpc: (cluster) =>
      new Web3SolanaRpcAdapter(cluster === 'mainnet-beta' ? mainnetUrl : devnetUrl),
    marketFetcher: createDefaultMarketQualityFetcher(env),
    marketDataTier: hasProKey ? 'pro' : 'keyless',
  });
}

export function createSeekerService(env?: ReviewWorkerEnv): SeekerService {
  const mainnetUrl =
    env?.SOLANA_MAINNET_RPC_SECRET_URL?.trim() ||
    env?.SOLANA_MAINNET_RPC_URL?.trim() ||
    DEFAULT_MAINNET_RPC;
  return new SeekerService({
    mainnetRpc: new Web3SolanaRpcAdapter(mainnetUrl),
    skrMintAddress: env?.SKR_MINT_ADDRESS,
  });
}

function reviewErrorResponse(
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

export interface ReviewRouteDependencies {
  createProposalService?: (env: ReviewWorkerEnv) => ProposalService;
  createSeekerService?: (env: ReviewWorkerEnv) => SeekerService;
}

export function createReviewRoutes(
  deps: ReviewRouteDependencies = {}
): Hono<{ Bindings: ReviewWorkerEnv }> {
  const router = new Hono<{ Bindings: ReviewWorkerEnv }>();
  const resolveProposalService =
    deps.createProposalService ?? ((env: ReviewWorkerEnv) => createProposalService(env));

  /**
   * GET /v1/review/token/:mint[?cluster=mainnet-beta|devnet]
   */
  router.get('/token/:mint', async (c) => {
    const mint = (c.req.param('mint') ?? '').trim();
    const rawCluster = c.req.query('cluster');
    try {
      const cluster = parseClusterParam(rawCluster, 'mainnet-beta');
      const service = resolveProposalService(c.env ?? {});
      const result = await service.reviewToken({ mint, cluster });
      c.header('Cache-Control', 'public, max-age=30');
      return c.json(result, 200);
    } catch (err) {
      if (err instanceof ServiceHttpError) {
        return c.json<ApiErrorResponse>(
          { ok: false, error: err.toApiErrorBody() },
          err.statusCode as 400 | 403 | 404 | 500 | 503
        );
      }
      return c.json(
        reviewErrorResponse(
          'RPC_UNAVAILABLE',
          err instanceof Error ? err.message : 'Unexpected token review error.',
          true
        ),
        503
      );
    }
  });

  /**
   * POST /v1/review/proposal
   */
  router.post('/proposal', async (c) => {
    let payload: Partial<ProposalReviewRequest>;
    try {
      payload = (await c.req.json()) as Partial<ProposalReviewRequest>;
    } catch {
      return c.json(
        reviewErrorResponse('INVALID_REQUEST', 'Request body must be valid JSON.', false),
        400
      );
    }

    try {
      const service = resolveProposalService(c.env ?? {});
      const result = await service.reviewProposal({
        multisigPda: payload.multisigPda ?? '',
        transactionIndex:
          payload.transactionIndex !== undefined ? String(payload.transactionIndex) : '',
        cluster: (payload.cluster ?? 'devnet') as SolanaCluster,
        memberWallet: payload.memberWallet ?? null,
      });
      c.header('Cache-Control', 'no-store');
      return c.json(result, 200);
    } catch (err) {
      if (err instanceof ServiceHttpError) {
        return c.json<ApiErrorResponse>(
          { ok: false, error: err.toApiErrorBody() },
          err.statusCode as 400 | 403 | 404 | 500 | 503
        );
      }
      return c.json(
        reviewErrorResponse(
          'RPC_UNAVAILABLE',
          err instanceof Error ? err.message : 'Unexpected proposal review error.',
          true
        ),
        503
      );
    }
  });

  return router;
}

export function createProposalRoutes(
  deps: ReviewRouteDependencies = {}
): Hono<{ Bindings: ReviewWorkerEnv }> {
  const router = new Hono<{ Bindings: ReviewWorkerEnv }>();
  const resolveProposalService =
    deps.createProposalService ?? ((env: ReviewWorkerEnv) => createProposalService(env));

  /**
   * POST /v1/proposal/build-vote
   */
  router.post('/build-vote', async (c) => {
    let payload: Partial<BuildVoteRequest>;
    try {
      payload = (await c.req.json()) as Partial<BuildVoteRequest>;
    } catch {
      return c.json(
        reviewErrorResponse('INVALID_REQUEST', 'Request body must be valid JSON.', false),
        400
      );
    }

    try {
      const service = resolveProposalService(c.env ?? {});
      const result = await service.buildVoteTransaction({
        multisigPda: payload.multisigPda ?? '',
        transactionIndex:
          payload.transactionIndex !== undefined ? String(payload.transactionIndex) : '',
        memberWallet: payload.memberWallet ?? '',
        action: payload.action as VoteAction,
        includeExecute: Boolean(payload.includeExecute),
        cluster: (payload.cluster ?? 'devnet') as SolanaCluster,
      });
      c.header('Cache-Control', 'no-store');
      return c.json(result, 200);
    } catch (err) {
      if (err instanceof ServiceHttpError) {
        return c.json<ApiErrorResponse>(
          { ok: false, error: err.toApiErrorBody() },
          err.statusCode as 400 | 403 | 404 | 500 | 503
        );
      }
      return c.json(
        reviewErrorResponse(
          'RPC_UNAVAILABLE',
          err instanceof Error ? err.message : 'Unexpected vote builder error.',
          true
        ),
        503
      );
    }
  });

  return router;
}

export function createSeekerRoutes(
  deps: ReviewRouteDependencies = {}
): Hono<{ Bindings: ReviewWorkerEnv }> {
  const router = new Hono<{ Bindings: ReviewWorkerEnv }>();
  const resolveSeekerService =
    deps.createSeekerService ?? ((env: ReviewWorkerEnv) => createSeekerService(env));

  /**
   * GET /v1/seeker/verify?wallet=<Base58Pubkey>[&mwaConnected=true|false]
   */
  router.get('/verify', async (c) => {
    const wallet = (c.req.query('wallet') ?? '').trim();
    const mwaConnectedRaw = (c.req.query('mwaConnected') ?? '').trim().toLowerCase();
    const walletConnectedViaMwa = mwaConnectedRaw === 'true' || mwaConnectedRaw === '1';

    try {
      const service = resolveSeekerService(c.env ?? {});
      const result = await service.verifyWallet({
        wallet,
        walletConnectedViaMwa,
      });
      c.header('Cache-Control', 'public, max-age=60');
      return c.json(result, 200);
    } catch (err) {
      if (err instanceof ServiceHttpError) {
        return c.json<ApiErrorResponse>(
          { ok: false, error: err.toApiErrorBody() },
          err.statusCode as 400 | 403 | 404 | 500 | 503
        );
      }
      return c.json(
        reviewErrorResponse(
          'RPC_UNAVAILABLE',
          err instanceof Error ? err.message : 'Unexpected Seeker verification error.',
          true
        ),
        503
      );
    }
  });

  return router;
}

export const reviewRoutes = createReviewRoutes();
export const proposalRoutes = createProposalRoutes();
export const seekerRoutes = createSeekerRoutes();

export default reviewRoutes;
