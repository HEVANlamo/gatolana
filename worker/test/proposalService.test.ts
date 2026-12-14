import { Buffer } from 'node:buffer';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { describe, expect, it } from 'vitest';
import {
  Keypair,
  PublicKey,
  SystemProgram,
  TransactionMessage,
  VersionedTransaction,
  type AccountInfo,
} from '@solana/web3.js';
import {
  ACCOUNT_SIZE,
  ACCOUNT_TYPE_SIZE,
  AccountLayout,
  AccountState,
  AccountType,
  ExtensionType,
  LENGTH_SIZE,
  MintLayout,
  TOKEN_2022_PROGRAM_ID,
  TOKEN_PROGRAM_ID,
  TYPE_SIZE,
} from '@solana/spl-token';
import * as sqds from '@sqds/multisig';
import { Hono } from 'hono';
import app from '../src/index';
import {
  DEVICE_RUNNING_APP_HONEST_LABEL,
  ProposalService,
  SGT_GROUP_ADDRESS,
  SIGNING_KEY_ORIGIN_HONEST_LABEL,
  SeekerService,
  WRAPPED_SOL_MINT,
  createProposalRoutes,
  createReviewRoutes,
  createSeekerRoutes,
  inspectTokenMintAccount,
  type MarketQualityFetcher,
  type OwnedTokenAccountEntry,
  type ReviewWorkerEnv,
  type SolanaRpcAdapter,
} from '../src/routes/review';
import {
  DEFAULT_COINGECKO_ATTRIBUTION,
  PRICE_UNAVAILABLE_MESSAGE,
  type BuildVoteResponse,
  type HealthResponse,
  type MarketQualityInfo,
  type ProposalReviewResponse,
  type SeekerVerifyResponse,
  type TokenReviewResponse,
} from '../src/types';

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);
const TEST_VECTORS_DIR = path.resolve(__dirname, '../../test-vectors');

function readVectorBin(name: string): Buffer {
  return fs.readFileSync(path.join(TEST_VECTORS_DIR, `${name}.bin`));
}

function readVectorExpected<T = Record<string, unknown>>(name: string): T {
  return JSON.parse(
    fs.readFileSync(path.join(TEST_VECTORS_DIR, `${name}.expected.json`), 'utf8')
  ) as T;
}

function makeAccountInfo(data: Buffer, owner: PublicKey): AccountInfo<Buffer> {
  return {
    data,
    executable: false,
    lamports: 1_000_000_000,
    owner,
    rentEpoch: 0,
  };
}

function makeMockRpc(params: {
  accounts?: Map<string, AccountInfo<Buffer>>;
  tokenAccountsByProgram?: Map<string, OwnedTokenAccountEntry[]>;
  tokenAccountsByMint?: Map<string, OwnedTokenAccountEntry[]>;
  blockhash?: string;
}): SolanaRpcAdapter {
  const accounts = params.accounts ?? new Map<string, AccountInfo<Buffer>>();
  const byProg = params.tokenAccountsByProgram ?? new Map<string, OwnedTokenAccountEntry[]>();
  const byMint = params.tokenAccountsByMint ?? new Map<string, OwnedTokenAccountEntry[]>();
  const blockhash = params.blockhash ?? Keypair.generate().publicKey.toBase58();

  return {
    async getAccountInfo(pubkey: PublicKey) {
      return accounts.get(pubkey.toBase58()) ?? null;
    },
    async getMultipleAccountsInfo(pubkeys: PublicKey[]) {
      return pubkeys.map((k) => accounts.get(k.toBase58()) ?? null);
    },
    async getAddressLookupTable() {
      return null;
    },
    async getLatestBlockhash() {
      return { blockhash, lastValidBlockHeight: 310_000_000 };
    },
    async getTokenAccountsByOwner(owner: PublicKey, filter) {
      if ('programId' in filter) {
        return byProg.get(`${owner.toBase58()}:${filter.programId.toBase58()}`) ?? [];
      }
      return byMint.get(`${owner.toBase58()}:${filter.mint.toBase58()}`) ?? [];
    },
  };
}

function encodeTokenAccount(params: {
  mint: PublicKey;
  owner: PublicKey;
  amount: bigint;
}): Buffer {
  const buf = Buffer.alloc(AccountLayout.span, 0);
  AccountLayout.encode(
    {
      mint: params.mint,
      owner: params.owner,
      amount: params.amount,
      delegateOption: 0,
      delegate: PublicKey.default,
      state: AccountState.Initialized,
      isNativeOption: 0,
      isNative: 0n,
      delegatedAmount: 0n,
      closeAuthorityOption: 0,
      closeAuthority: PublicKey.default,
    },
    buf,
    0
  );
  return buf;
}

function encodeToken2022MintWithGroupMember(params: {
  mint: PublicKey;
  group: PublicKey;
  memberNumber: bigint;
  decimals?: number;
}): Buffer {
  // TokenGroupMember TLV payload (TOKEN_GROUP_MEMBER_SIZE = 72 bytes):
  // mint (32) + group (32) + memberNumber (u64 LE = 8)
  const memberPayload = Buffer.alloc(72, 0);
  params.mint.toBuffer().copy(memberPayload, 0);
  params.group.toBuffer().copy(memberPayload, 32);
  memberPayload.writeBigUInt64LE(params.memberNumber, 64);

  const totalLen =
    ACCOUNT_SIZE + ACCOUNT_TYPE_SIZE + TYPE_SIZE + LENGTH_SIZE + memberPayload.length;
  const buf = Buffer.alloc(totalLen, 0);
  MintLayout.encode(
    {
      mintAuthorityOption: 0,
      mintAuthority: PublicKey.default,
      supply: 1n,
      decimals: params.decimals ?? 0,
      isInitialized: true,
      freezeAuthorityOption: 0,
      freezeAuthority: PublicKey.default,
    },
    buf,
    0
  );
  buf.writeUInt8(AccountType.Mint, ACCOUNT_SIZE);
  const offset = ACCOUNT_SIZE + ACCOUNT_TYPE_SIZE;
  buf.writeUInt16LE(ExtensionType.TokenGroupMember, offset); // tag = 23
  buf.writeUInt16LE(memberPayload.length, offset + TYPE_SIZE);
  memberPayload.copy(buf, offset + TYPE_SIZE + LENGTH_SIZE);
  return buf;
}

function makeMarketFetcher(
  prices: Record<string, Partial<MarketQualityInfo>>
): MarketQualityFetcher {
  return {
    async getMarketQualityMap(mints: string[]) {
      const out: Record<string, MarketQualityInfo> = {};
      for (const mint of mints) {
        const override = prices[mint];
        if (!override) continue;
        out[mint] = {
          mint,
          symbol: override.symbol ?? null,
          name: override.name ?? null,
          referencePriceUsd:
            override.referencePriceUsd !== undefined ? override.referencePriceUsd : null,
          priceStatusMessage:
            override.priceStatusMessage ??
            (override.referencePriceUsd !== undefined && override.referencePriceUsd !== null
              ? 'CoinGecko reference price'
              : PRICE_UNAVAILABLE_MESSAGE),
          priceChange24hPct: override.priceChange24hPct ?? null,
          largestPoolLiquidityUsd: override.largestPoolLiquidityUsd ?? null,
          poolAgeDays: override.poolAgeDays ?? null,
          poolCreatedAtIso: override.poolCreatedAtIso ?? null,
          volume24hUsd: override.volume24hUsd ?? null,
          top10HolderSharePct: override.top10HolderSharePct ?? null,
          recentTradeCount24h: override.recentTradeCount24h ?? null,
          dataTier: override.dataTier ?? 'keyless',
          sourceCluster: override.sourceCluster ?? 'mainnet-beta',
          fetchedAtIso: '2026-12-14T17:00:00.000Z',
          attribution: { ...DEFAULT_COINGECKO_ATTRIBUTION },
        };
      }
      return out;
    },
  };
}

describe('Token-2022 Inspector & P0 Mainnet Token Inspection (GET /v1/review/token/:mint)', () => {
  it('decodes test-vectors/token2022_trap_mint.bin extensions (tags 1, 6, 12) + authorities accurately', () => {
    const trapMintBin = readVectorBin('token2022_trap_mint');
    const expected = readVectorExpected<{
      mintAddress: string;
      mintAuthority: string;
      freezeAuthority: string;
      decimals: number;
    }>('token2022_trap_mint');

    const inspected = inspectTokenMintAccount(
      new PublicKey(expected.mintAddress),
      makeAccountInfo(trapMintBin, TOKEN_2022_PROGRAM_ID)
    );

    expect(inspected.tokenProgram).toBe('token-2022');
    expect(inspected.decimals).toBe(expected.decimals);

    const byKind = new Map(inspected.existingTokenPermissions.map((p) => [p.kind, p]));
    expect(byKind.get('MINT_AUTHORITY_ACTIVE')?.authorityAddress).toBe(expected.mintAuthority);
    expect(byKind.get('FREEZE_AUTHORITY_ACTIVE')?.authorityAddress).toBe(expected.freezeAuthority);

    const feePerm = byKind.get('TRANSFER_FEE_CONFIG');
    expect(feePerm?.scope).toBe('EXISTING_TOKEN_PERMISSION');
    expect(feePerm?.extensionTag).toBe(1);
    expect(feePerm?.transferFeeBps).toBe(500);
    expect(feePerm?.maximumFeeRaw).toBe('50000000');
    expect(feePerm?.severity).toBe('CRITICAL');

    const permDel = byKind.get('PERMANENT_DELEGATE');
    expect(permDel?.extensionTag).toBe(12);
    expect(permDel?.severity).toBe('CRITICAL');

    const defState = byKind.get('DEFAULT_ACCOUNT_STATE');
    expect(defState?.extensionTag).toBe(6);
    expect(defState?.severity).toBe('HIGH');
  });

  it('fuses Mainnet CoinGecko Market Quality with on-chain permissions & never coerces missing price to $0.00', async () => {
    const trapMintBin = readVectorBin('token2022_trap_mint');
    const expected = readVectorExpected<{ mintAddress: string }>('token2022_trap_mint');
    const untrackedMint = Keypair.generate().publicKey;

    const untrackedMintBuf = Buffer.alloc(MintLayout.span, 0);
    MintLayout.encode(
      {
        mintAuthorityOption: 0,
        mintAuthority: PublicKey.default,
        supply: 1_000_000n,
        decimals: 6,
        isInitialized: true,
        freezeAuthorityOption: 0,
        freezeAuthority: PublicKey.default,
      },
      untrackedMintBuf,
      0
    );

    const accounts = new Map<string, AccountInfo<Buffer>>([
      [expected.mintAddress, makeAccountInfo(trapMintBin, TOKEN_2022_PROGRAM_ID)],
      [untrackedMint.toBase58(), makeAccountInfo(untrackedMintBuf, TOKEN_PROGRAM_ID)],
    ]);

    const service = new ProposalService({
      getRpc: () => makeMockRpc({ accounts }),
      marketFetcher: makeMarketFetcher({
        [expected.mintAddress]: {
          symbol: 'TRAP',
          name: 'Trap Token',
          referencePriceUsd: 1.25,
          largestPoolLiquidityUsd: 4_500,
          poolAgeDays: 2,
          volume24hUsd: 800,
          top10HolderSharePct: 84.5,
          dataTier: 'pro',
        },
      }),
      marketDataTier: 'pro',
    });

    // Mainnet tracked token review
    const trackedRes = await service.reviewToken({
      mint: expected.mintAddress,
      cluster: 'mainnet-beta',
    });
    expect(trackedRes.ok).toBe(true);
    expect(trackedRes.cluster).toBe('mainnet-beta');
    expect(trackedRes.tokenProgram).toBe('token-2022');
    expect(trackedRes.marketQuality.referencePriceUsd).toBe(1.25);
    expect(trackedRes.marketQuality.top10HolderSharePct).toBe(84.5);
    expect(trackedRes.attribution.text).toBe('Data provided by CoinGecko');
    expect(trackedRes.existingTokenPermissions.length).toBeGreaterThanOrEqual(5);
    expect(trackedRes.warnings.some((w) => w.includes('Low pool liquidity'))).toBe(true);

    // Mainnet untracked token review -> NEVER $0.00!
    const untrackedRes = await service.reviewToken({
      mint: untrackedMint.toBase58(),
      cluster: 'mainnet-beta',
    });
    expect(untrackedRes.marketQuality.referencePriceUsd).toBeNull();
    expect(untrackedRes.marketQuality.priceStatusMessage).toBe(PRICE_UNAVAILABLE_MESSAGE);
    expect(untrackedRes.attribution.text).toBe('Data provided by CoinGecko');

    // Devnet demo mint review -> explicitly labeled Devnet demo, no fabricated Mainnet price
    const devnetDemoRes = await service.reviewToken({
      mint: expected.mintAddress,
      cluster: 'devnet',
    });
    expect(devnetDemoRes.cluster).toBe('devnet');
    expect(devnetDemoRes.marketQuality.sourceCluster).toBe('devnet');
    expect(devnetDemoRes.marketQuality.referencePriceUsd).toBeNull();
    expect(devnetDemoRes.warnings.some((w) => w.includes('Devnet demo mint'))).toBe(true);
  });
});

describe('Squads v4 Proposal Review Composition & Lifecycle (POST /v1/review/proposal)', () => {
  it('composes Proposal A (Token-2022 Trap) separating existing token permissions from proposal permission changes', async () => {
    const multisigBin = readVectorBin('multisig_2of2');
    const proposalBin = readVectorBin('proposal_active');
    const vaultTxTrapBin = readVectorBin('vault_tx_trap');
    const trapMintBin = readVectorBin('token2022_trap_mint');

    const msExp = readVectorExpected<{
      multisigPdaDerived: string;
      members: Array<{ key: string }>;
    }>('multisig_2of2');
    const propExp = readVectorExpected<{
      proposalPdaDerived: string;
      transactionIndex: string;
    }>('proposal_active');
    const txTrapExp = readVectorExpected<{
      vaultTransactionPdaDerived: string;
    }>('vault_tx_trap');
    const mintExp = readVectorExpected<{ mintAddress: string }>('token2022_trap_mint');

    const accounts = new Map<string, AccountInfo<Buffer>>([
      [msExp.multisigPdaDerived, makeAccountInfo(multisigBin, sqds.PROGRAM_ID)],
      [propExp.proposalPdaDerived, makeAccountInfo(proposalBin, sqds.PROGRAM_ID)],
      [txTrapExp.vaultTransactionPdaDerived, makeAccountInfo(vaultTxTrapBin, sqds.PROGRAM_ID)],
      [mintExp.mintAddress, makeAccountInfo(trapMintBin, TOKEN_2022_PROGRAM_ID)],
    ]);

    const service = new ProposalService({
      getRpc: () => makeMockRpc({ accounts }),
      marketFetcher: makeMarketFetcher({}),
    });

    const judgeWallet = msExp.members[1].key;
    const response = await service.reviewProposal({
      multisigPda: msExp.multisigPdaDerived,
      transactionIndex: propExp.transactionIndex,
      cluster: 'devnet',
      memberWallet: judgeWallet,
    });

    expect(response.ok).toBe(true);
    const { review } = response;
    expect(review.verifiedLocallyOnDevice).toBe(false);
    expect(review.isDevnetDemo).toBe(true);
    expect(review.category).toBe('MULTI_ACTION');
    expect(review.attribution.text).toBe('Data provided by CoinGecko');

    // Asset change: 1000 tokens outgoing, 5 distinct measurements uncollapsed, no fake $0.00
    expect(review.assetChanges).toHaveLength(1);
    const asset = review.assetChanges[0];
    expect(asset.mint).toBe(mintExp.mintAddress);
    expect(asset.direction).toBe('OUTGOING');
    expect(asset.requestedAmountUi).toBe('1000');
    expect(asset.minimumReceivedUi).toBeNull();
    expect(asset.simulatedReceivedUi).toBeNull();
    expect(asset.referenceUsdValue).toBeNull();
    expect(asset.confirmedReceivedUi).toBeNull();
    expect(asset.isDevnetDemoAsset).toBe(true);
    expect(asset.priceUnavailableReason).toBe(PRICE_UNAVAILABLE_MESSAGE);

    // Strict separation: Existing Token Permissions vs Proposal Permission Changes
    expect(review.existingTokenPermissions.every((p) => p.scope === 'EXISTING_TOKEN_PERMISSION')).toBe(true);
    expect(review.existingTokenPermissions.some((p) => p.kind === 'TRANSFER_FEE_CONFIG' && p.transferFeeBps === 500)).toBe(true);
    expect(review.existingTokenPermissions.some((p) => p.kind === 'PERMANENT_DELEGATE')).toBe(true);

    expect(review.proposalPermissionChanges).toHaveLength(1);
    expect(review.proposalPermissionChanges[0].scope).toBe('PROPOSAL_CHANGE');
    expect(review.proposalPermissionChanges[0].kind).toBe('TOKEN_APPROVE_DELEGATE');

    // Lifecycle check for Judge member
    expect(review.lifecycle.proposalStatus).toBe('ACTIVE');
    expect(review.lifecycle.executionState).toBe('NOT_APPROVED');
    expect(review.lifecycle.isStale).toBe(false);
    expect(review.lifecycle.hasVoted).toBe(false);
    expect(review.lifecycle.memberPermissions).toEqual({
      canInitiate: false,
      canVote: true,
      canExecute: true,
    });
  });

  it('composes Proposal B (Clean Devnet SOL Transfer) with Mainnet SOL market reference & no permission changes', async () => {
    const multisigBin = readVectorBin('multisig_2of2');
    const proposalApprovedBin = readVectorBin('proposal_approved');
    const vaultTxCleanBin = readVectorBin('vault_tx_clean');

    const msExp = readVectorExpected<{
      multisigPdaDerived: string;
      members: Array<{ key: string }>;
    }>('multisig_2of2');
    const propExp = readVectorExpected<{
      proposalPdaDerived: string;
      transactionIndex: string;
      statusTimestampSec: number;
    }>('proposal_approved');
    const txCleanExp = readVectorExpected<{
      vaultTransactionPdaDerived: string;
    }>('vault_tx_clean');

    const accounts = new Map<string, AccountInfo<Buffer>>([
      [msExp.multisigPdaDerived, makeAccountInfo(multisigBin, sqds.PROGRAM_ID)],
      [propExp.proposalPdaDerived, makeAccountInfo(proposalApprovedBin, sqds.PROGRAM_ID)],
      [txCleanExp.vaultTransactionPdaDerived, makeAccountInfo(vaultTxCleanBin, sqds.PROGRAM_ID)],
    ]);

    // Time AFTER 300s timelock elapsed
    const afterTimelock = new Date((propExp.statusTimestampSec + 600) * 1000);
    const service = new ProposalService({
      getRpc: () => makeMockRpc({ accounts }),
      marketFetcher: makeMarketFetcher({
        [WRAPPED_SOL_MINT]: {
          symbol: 'SOL',
          name: 'Solana',
          referencePriceUsd: 180,
          largestPoolLiquidityUsd: 250_000_000,
          poolAgeDays: 1000,
          volume24hUsd: 500_000_000,
          sourceCluster: 'mainnet-beta',
        },
      }),
      now: () => afterTimelock,
    });

    const response = await service.reviewProposal({
      multisigPda: msExp.multisigPdaDerived,
      transactionIndex: propExp.transactionIndex,
      cluster: 'devnet',
      memberWallet: msExp.members[1].key,
    });

    const { review } = response;
    expect(review.category).toBe('TRANSFER');
    expect(review.existingTokenPermissions).toHaveLength(0);
    expect(review.proposalPermissionChanges).toHaveLength(0);

    expect(review.assetChanges).toHaveLength(1);
    const solChange = review.assetChanges[0];
    expect(solChange.mint).toBe(WRAPPED_SOL_MINT);
    expect(solChange.symbol).toBe('SOL');
    expect(solChange.direction).toBe('OUTGOING');
    expect(solChange.requestedAmountUi).toBe('0.25');
    expect(solChange.referenceUsdValue).toBe(45); // 0.25 * $180
    expect(solChange.isDevnetDemoAsset).toBe(true);
    expect(solChange.marketReferenceCluster).toBe('mainnet-beta');

    // Approved + timelock elapsed -> EXECUTABLE
    expect(review.lifecycle.proposalStatus).toBe('APPROVED');
    expect(review.lifecycle.executionState).toBe('EXECUTABLE');
  });

  it('follows exact Squads v4 rule: stale proposal that was APPROVED before becoming stale remains EXECUTABLE', async () => {
    const createKey = Keypair.generate().publicKey;
    const [multisigPda, multisigBump] = sqds.getMultisigPda({ createKey });
    const [vaultPda, vaultBump] = sqds.getVaultPda({ multisigPda, index: 0 });
    const member0 = Keypair.generate().publicKey;
    const member1 = Keypair.generate().publicKey;
    const recipient = Keypair.generate().publicKey;

    // staleTransactionIndex = 5, proposal index = 2 (so 2 <= 5 => isStale = true!)
    const multisig = sqds.accounts.Multisig.fromArgs({
      createKey,
      configAuthority: PublicKey.default,
      threshold: 2,
      timeLock: 0,
      transactionIndex: 5,
      staleTransactionIndex: 5,
      rentCollector: null,
      bump: multisigBump,
      members: [
        {
          key: member0,
          permissions: sqds.types.Permissions.fromPermissions([
            sqds.types.Permission.Initiate,
            sqds.types.Permission.Vote,
            sqds.types.Permission.Execute,
          ]),
        },
        {
          key: member1,
          permissions: sqds.types.Permissions.fromPermissions([
            sqds.types.Permission.Vote,
            sqds.types.Permission.Execute,
          ]),
        },
      ],
    });

    const txIdx = 2n;
    const [proposalPda, proposalBump] = sqds.getProposalPda({
      multisigPda,
      transactionIndex: txIdx,
    });
    const [vaultTxPda, vaultTxBump] = sqds.getTransactionPda({
      multisigPda,
      index: txIdx,
    });

    const proposal = sqds.accounts.Proposal.fromArgs({
      multisig: multisigPda,
      transactionIndex: Number(txIdx),
      status: { __kind: 'Approved', timestamp: 1735689600 },
      bump: proposalBump,
      approved: [member0, member1],
      rejected: [],
      cancelled: [],
    });

    const compiled = new TransactionMessage({
      payerKey: vaultPda,
      recentBlockhash: Keypair.generate().publicKey.toBase58(),
      instructions: [
        SystemProgram.transfer({
          fromPubkey: vaultPda,
          toPubkey: recipient,
          lamports: 10_000_000,
        }),
      ],
    }).compileToV0Message();

    const vaultTx = sqds.accounts.VaultTransaction.fromArgs({
      multisig: multisigPda,
      creator: member0,
      index: Number(txIdx),
      bump: vaultTxBump,
      vaultIndex: 0,
      vaultBump,
      ephemeralSignerBumps: new Uint8Array(),
      message: {
        numSigners: compiled.header.numRequiredSignatures,
        numWritableSigners:
          compiled.header.numRequiredSignatures - compiled.header.numReadonlySignedAccounts,
        numWritableNonSigners:
          compiled.staticAccountKeys.length -
          compiled.header.numRequiredSignatures -
          compiled.header.numReadonlyUnsignedAccounts,
        accountKeys: compiled.staticAccountKeys,
        instructions: compiled.compiledInstructions.map((ix) => ({
          programIdIndex: ix.programIdIndex,
          accountIndexes: Uint8Array.from(ix.accountKeyIndexes),
          data: Uint8Array.from(ix.data),
        })),
        addressTableLookups: [],
      },
    });

    const accounts = new Map<string, AccountInfo<Buffer>>([
      [multisigPda.toBase58(), makeAccountInfo(multisig.serialize()[0], sqds.PROGRAM_ID)],
      [proposalPda.toBase58(), makeAccountInfo(proposal.serialize()[0], sqds.PROGRAM_ID)],
      [vaultTxPda.toBase58(), makeAccountInfo(vaultTx.serialize()[0], sqds.PROGRAM_ID)],
    ]);

    const service = new ProposalService({
      getRpc: () => makeMockRpc({ accounts }),
      marketFetcher: makeMarketFetcher({}),
    });

    const res = await service.reviewProposal({
      multisigPda: multisigPda.toBase58(),
      transactionIndex: '2',
      cluster: 'devnet',
      memberWallet: member1.toBase58(),
    });

    expect(res.review.lifecycle.isStale).toBe(true);
    expect(res.review.lifecycle.proposalStatus).toBe('APPROVED');
    expect(res.review.lifecycle.executionState).toBe('EXECUTABLE');
  });
});

describe('Unsigned Squads v4 Vote & Execute Builder (POST /v1/proposal/build-vote)', () => {
  it('combines APPROVE + EXECUTE when threshold met, timelock=0, canExecute, and <=1232 bytes; falls back when timelock>0', async () => {
    const createKey = Keypair.generate().publicKey;
    const [multisigPda, multisigBump] = sqds.getMultisigPda({ createKey });
    const [vaultPda, vaultBump] = sqds.getVaultPda({ multisigPda, index: 0 });
    const member0 = Keypair.generate().publicKey;
    const member1 = Keypair.generate().publicKey;
    const recipient = Keypair.generate().publicKey;

    const txIdx = 1n;
    const [proposalPda, proposalBump] = sqds.getProposalPda({
      multisigPda,
      transactionIndex: txIdx,
    });
    const [vaultTxPda, vaultTxBump] = sqds.getTransactionPda({
      multisigPda,
      index: txIdx,
    });

    const makeMultisigBuf = (timeLock: number) =>
      sqds.accounts.Multisig.fromArgs({
        createKey,
        configAuthority: PublicKey.default,
        threshold: 2,
        timeLock,
        transactionIndex: 1,
        staleTransactionIndex: 0,
        rentCollector: null,
        bump: multisigBump,
        members: [
          {
            key: member0,
            permissions: sqds.types.Permissions.fromPermissions([
              sqds.types.Permission.Initiate,
              sqds.types.Permission.Vote,
              sqds.types.Permission.Execute,
            ]),
          },
          {
            key: member1,
            permissions: sqds.types.Permissions.fromPermissions([
              sqds.types.Permission.Vote,
              sqds.types.Permission.Execute,
            ]),
          },
        ],
      }).serialize()[0];

    const proposalBuf = sqds.accounts.Proposal.fromArgs({
      multisig: multisigPda,
      transactionIndex: 1,
      status: { __kind: 'Active', timestamp: 1735689600 },
      bump: proposalBump,
      approved: [member0], // 1 of 2 already approved
      rejected: [],
      cancelled: [],
    }).serialize()[0];

    const compiled = new TransactionMessage({
      payerKey: vaultPda,
      recentBlockhash: Keypair.generate().publicKey.toBase58(),
      instructions: [
        SystemProgram.transfer({
          fromPubkey: vaultPda,
          toPubkey: recipient,
          lamports: 50_000_000,
        }),
      ],
    }).compileToV0Message();

    const vaultTxBuf = sqds.accounts.VaultTransaction.fromArgs({
      multisig: multisigPda,
      creator: member0,
      index: 1,
      bump: vaultTxBump,
      vaultIndex: 0,
      vaultBump,
      ephemeralSignerBumps: new Uint8Array(),
      message: {
        numSigners: compiled.header.numRequiredSignatures,
        numWritableSigners:
          compiled.header.numRequiredSignatures - compiled.header.numReadonlySignedAccounts,
        numWritableNonSigners:
          compiled.staticAccountKeys.length -
          compiled.header.numRequiredSignatures -
          compiled.header.numReadonlyUnsignedAccounts,
        accountKeys: compiled.staticAccountKeys,
        instructions: compiled.compiledInstructions.map((ix) => ({
          programIdIndex: ix.programIdIndex,
          accountIndexes: Uint8Array.from(ix.accountKeyIndexes),
          data: Uint8Array.from(ix.data),
        })),
        addressTableLookups: [],
      },
    }).serialize()[0];

    // Case 1: timeLock = 0 -> combines proposalApprove + vaultTransactionExecute
    const accountsNoLock = new Map<string, AccountInfo<Buffer>>([
      [multisigPda.toBase58(), makeAccountInfo(makeMultisigBuf(0), sqds.PROGRAM_ID)],
      [proposalPda.toBase58(), makeAccountInfo(proposalBuf, sqds.PROGRAM_ID)],
      [vaultTxPda.toBase58(), makeAccountInfo(vaultTxBuf, sqds.PROGRAM_ID)],
    ]);

    const serviceNoLock = new ProposalService({
      getRpc: () => makeMockRpc({ accounts: accountsNoLock }),
      marketFetcher: makeMarketFetcher({}),
    });

    const combined = await serviceNoLock.buildVoteTransaction({
      multisigPda: multisigPda.toBase58(),
      transactionIndex: '1',
      memberWallet: member1.toBase58(),
      action: 'APPROVE',
      includeExecute: true,
      cluster: 'devnet',
    });

    expect(combined.ok).toBe(true);
    expect(combined.includesExecute).toBe(true);
    expect(combined.serializedByteLength).toBeLessThanOrEqual(1232);

    const decodedTx = VersionedTransaction.deserialize(
      Buffer.from(combined.unsignedTransactionBase64, 'base64')
    );
    expect(decodedTx.message.compiledInstructions).toHaveLength(2);

    // Case 2: REJECT -> single instruction, includesExecute=false
    const rejectRes = await serviceNoLock.buildVoteTransaction({
      multisigPda: multisigPda.toBase58(),
      transactionIndex: '1',
      memberWallet: member1.toBase58(),
      action: 'REJECT',
      includeExecute: true,
      cluster: 'devnet',
    });
    expect(rejectRes.includesExecute).toBe(false);
    const decodedReject = VersionedTransaction.deserialize(
      Buffer.from(rejectRes.unsignedTransactionBase64, 'base64')
    );
    expect(decodedReject.message.compiledInstructions).toHaveLength(1);

    // Case 3: timeLock = 300 -> must NOT combine execute
    const accountsLocked = new Map<string, AccountInfo<Buffer>>([
      [multisigPda.toBase58(), makeAccountInfo(makeMultisigBuf(300), sqds.PROGRAM_ID)],
      [proposalPda.toBase58(), makeAccountInfo(proposalBuf, sqds.PROGRAM_ID)],
      [vaultTxPda.toBase58(), makeAccountInfo(vaultTxBuf, sqds.PROGRAM_ID)],
    ]);
    const serviceLocked = new ProposalService({
      getRpc: () => makeMockRpc({ accounts: accountsLocked }),
      marketFetcher: makeMarketFetcher({}),
    });
    const approveOnly = await serviceLocked.buildVoteTransaction({
      multisigPda: multisigPda.toBase58(),
      transactionIndex: '1',
      memberWallet: member1.toBase58(),
      action: 'APPROVE',
      includeExecute: true,
      cluster: 'devnet',
    });
    expect(approveOnly.includesExecute).toBe(false);
    const decodedApproveOnly = VersionedTransaction.deserialize(
      Buffer.from(approveOnly.unsignedTransactionBase64, 'base64')
    );
    expect(decodedApproveOnly.message.compiledInstructions).toHaveLength(1);
  });
});

describe('Seeker SGT & SKR Verification (GET /v1/seeker/verify)', () => {
  it('verifies valid TokenGroupMember SGT (GT22s...f99Te), reads SKR balance, and separates all 4 identity properties', async () => {
    const wallet = Keypair.generate().publicKey;
    const validSgtMint = Keypair.generate().publicKey;
    const skrMint = Keypair.generate().publicKey;
    const sgtTokenAccount = Keypair.generate().publicKey;
    const skrTokenAccount = Keypair.generate().publicKey;

    const sgtMintBuf = encodeToken2022MintWithGroupMember({
      mint: validSgtMint,
      group: new PublicKey(SGT_GROUP_ADDRESS),
      memberNumber: 1337n,
    });

    const skrMintBuf = Buffer.alloc(MintLayout.span, 0);
    MintLayout.encode(
      {
        mintAuthorityOption: 0,
        mintAuthority: PublicKey.default,
        supply: 1_000_000_000n,
        decimals: 6,
        isInitialized: true,
        freezeAuthorityOption: 0,
        freezeAuthority: PublicKey.default,
      },
      skrMintBuf,
      0
    );

    const accounts = new Map<string, AccountInfo<Buffer>>([
      [validSgtMint.toBase58(), makeAccountInfo(sgtMintBuf, TOKEN_2022_PROGRAM_ID)],
      [skrMint.toBase58(), makeAccountInfo(skrMintBuf, TOKEN_PROGRAM_ID)],
    ]);

    const tokenAccountsByProgram = new Map<string, OwnedTokenAccountEntry[]>([
      [
        `${wallet.toBase58()}:${TOKEN_2022_PROGRAM_ID.toBase58()}`,
        [
          {
            pubkey: sgtTokenAccount,
            account: makeAccountInfo(
              encodeTokenAccount({ mint: validSgtMint, owner: wallet, amount: 1n }),
              TOKEN_2022_PROGRAM_ID
            ),
          },
        ],
      ],
    ]);

    const tokenAccountsByMint = new Map<string, OwnedTokenAccountEntry[]>([
      [
        `${wallet.toBase58()}:${skrMint.toBase58()}`,
        [
          {
            pubkey: skrTokenAccount,
            account: makeAccountInfo(
              encodeTokenAccount({ mint: skrMint, owner: wallet, amount: 42_500_000n }),
              TOKEN_PROGRAM_ID
            ),
          },
        ],
      ],
    ]);

    const seekerService = new SeekerService({
      mainnetRpc: makeMockRpc({ accounts, tokenAccountsByProgram, tokenAccountsByMint }),
      skrMintAddress: skrMint.toBase58(),
    });

    const testApp = new Hono<{ Bindings: ReviewWorkerEnv }>();
    testApp.route(
      '/v1/seeker',
      createSeekerRoutes({
        createSeekerService: () => seekerService,
      })
    );

    const res = await testApp.request(
      `/v1/seeker/verify?wallet=${wallet.toBase58()}&mwaConnected=false`
    );
    expect(res.status).toBe(200);
    const json = (await res.json()) as SeekerVerifyResponse;
    expect(json.ok).toBe(true);
    expect(json.cluster).toBe('mainnet-beta');
    // Property 1: SGT ownership verified on-chain
    expect(json.ownsValidSgt).toBe(true);
    expect(json.sgtMint).toBe(validSgtMint.toBase58());
    expect(json.sgtGroupAddress).toBe(SGT_GROUP_ADDRESS);
    expect(json.skrBalanceUi).toBe('42.5');
    // Property 2: MWA connection stays strictly independent of SGT ownership
    expect(json.walletConnectedViaMwa).toBe(false);
    // Property 3: Device running app is never inferred from RPC
    expect(json.deviceRunningAppLabel).toBe(DEVICE_RUNNING_APP_HONEST_LABEL);
    // Property 4: Hardware key origin is never inferred from SGT ownership
    expect(json.signingKeyHardwareOrigin).toBe(SIGNING_KEY_ORIGIN_HONEST_LABEL);
  });

  it('rejects a spoofed TokenGroupMember belonging to a different group address', async () => {
    const wallet = Keypair.generate().publicKey;
    const spoofedMint = Keypair.generate().publicKey;
    const fakeGroup = Keypair.generate().publicKey;
    const tokenAccount = Keypair.generate().publicKey;

    const spoofedBuf = encodeToken2022MintWithGroupMember({
      mint: spoofedMint,
      group: fakeGroup,
      memberNumber: 1n,
    });

    const seekerService = new SeekerService({
      mainnetRpc: makeMockRpc({
        accounts: new Map([
          [spoofedMint.toBase58(), makeAccountInfo(spoofedBuf, TOKEN_2022_PROGRAM_ID)],
        ]),
        tokenAccountsByProgram: new Map([
          [
            `${wallet.toBase58()}:${TOKEN_2022_PROGRAM_ID.toBase58()}`,
            [
              {
                pubkey: tokenAccount,
                account: makeAccountInfo(
                  encodeTokenAccount({ mint: spoofedMint, owner: wallet, amount: 1n }),
                  TOKEN_2022_PROGRAM_ID
                ),
              },
            ],
          ],
        ]),
      }),
    });

    const result = await seekerService.verifyWallet({
      wallet: wallet.toBase58(),
      walletConnectedViaMwa: true,
    });
    expect(result.ownsValidSgt).toBe(false);
    expect(result.sgtMint).toBeNull();
    expect(result.walletConnectedViaMwa).toBe(true);
  });
});

describe('Well-Known, AssetLinks, Health, Legal & Review HTTP Routes', () => {
  it('serves /.well-known/assetlinks.json with ANDROID_APP_SHA256 and ANDROID_RELEASE_SHA256', async () => {
    const fp1 = 'AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99:AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99';
    const fp2 = '11:22:33:44:55:66:77:88:99:00:AA:BB:CC:DD:EE:FF:11:22:33:44:55:66:77:88:99:00:AA:BB:CC:DD:EE:FF';

    const res = await app.request(
      '/.well-known/assetlinks.json',
      {},
      {
        ANDROID_APP_SHA256: `${fp1.toLowerCase()}, ${fp2}`,
      }
    );
    expect(res.status).toBe(200);
    expect(res.headers.get('content-type')).toContain('application/json');

    const json = (await res.json()) as Array<{
      relation: string[];
      target: {
        namespace: string;
        package_name: string;
        sha256_cert_fingerprints: string[];
      };
    }>;

    expect(json).toHaveLength(1);
    expect(json[0].relation).toContain('delegate_permission/common.handle_all_urls');
    expect(json[0].target.namespace).toBe('android_app');
    expect(json[0].target.package_name).toBe('app.gatolana.mobile');
    expect(json[0].target.sha256_cert_fingerprints).toEqual([fp1, fp2]);

    // Fallback to ANDROID_RELEASE_SHA256 when ANDROID_APP_SHA256 is unset
    const fallbackRes = await app.request(
      '/.well-known/assetlinks.json',
      {},
      {
        ANDROID_RELEASE_SHA256: fp2,
      }
    );
    const fallbackJson = (await fallbackRes.json()) as typeof json;
    expect(fallbackJson[0].target.sha256_cert_fingerprints).toEqual([fp2]);
  });

  it('serves /health, /privacy, and /terms with accurate capability flags and CoinGecko attribution', async () => {
    const healthKeyless = await app.request('/health');
    expect(healthKeyless.status).toBe(200);
    const h1 = (await healthKeyless.json()) as HealthResponse;
    expect(h1.ok).toBe(true);
    expect(h1.marketDataTier).toBe('keyless');
    expect(h1.demoProposerConfigured).toBe(false);

    const healthPro = await app.request(
      '/health',
      {},
      {
        COINGECKO_API_KEY: 'test-pro-key-placeholder',
        DEMO_PROPOSER_SECRET_KEY: 'test-proposer-placeholder',
      }
    );
    const h2 = (await healthPro.json()) as HealthResponse;
    expect(h2.marketDataTier).toBe('pro');
    expect(h2.demoProposerConfigured).toBe(true);

    const privacyRes = await app.request('/privacy');
    expect(privacyRes.status).toBe(200);
    const privacyHtml = await privacyRes.text();
    expect(privacyHtml).toContain('Data provided by CoinGecko');
    expect(privacyHtml.toLowerCase()).toContain('non-custodial');

    const termsRes = await app.request('/terms');
    expect(termsRes.status).toBe(200);
    const termsHtml = await termsRes.text();
    expect(termsHtml).toContain('2-of-3');
    expect(termsHtml).toContain('Data provided by CoinGecko');
  });

  it('handles /v1/review/token/:mint, /v1/review/proposal, and /v1/proposal/build-vote HTTP routes cleanly', async () => {
    const trapMintBin = readVectorBin('token2022_trap_mint');
    const multisigBin = readVectorBin('multisig_2of2');
    const proposalBin = readVectorBin('proposal_active');
    const vaultTxTrapBin = readVectorBin('vault_tx_trap');

    const msExp = readVectorExpected<{
      multisigPdaDerived: string;
      members: Array<{ key: string }>;
    }>('multisig_2of2');
    const propExp = readVectorExpected<{
      proposalPdaDerived: string;
      transactionIndex: string;
    }>('proposal_active');
    const txTrapExp = readVectorExpected<{
      vaultTransactionPdaDerived: string;
    }>('vault_tx_trap');
    const mintExp = readVectorExpected<{ mintAddress: string }>('token2022_trap_mint');

    const accounts = new Map<string, AccountInfo<Buffer>>([
      [msExp.multisigPdaDerived, makeAccountInfo(multisigBin, sqds.PROGRAM_ID)],
      [propExp.proposalPdaDerived, makeAccountInfo(proposalBin, sqds.PROGRAM_ID)],
      [txTrapExp.vaultTransactionPdaDerived, makeAccountInfo(vaultTxTrapBin, sqds.PROGRAM_ID)],
      [mintExp.mintAddress, makeAccountInfo(trapMintBin, TOKEN_2022_PROGRAM_ID)],
    ]);

    const service = new ProposalService({
      getRpc: () => makeMockRpc({ accounts }),
      marketFetcher: makeMarketFetcher({}),
    });

    const testApp = new Hono<{ Bindings: ReviewWorkerEnv }>();
    testApp.route('/v1/review', createReviewRoutes({ createProposalService: () => service }));
    testApp.route('/v1/proposal', createProposalRoutes({ createProposalService: () => service }));

    const tokRes = await testApp.request(`/v1/review/token/${mintExp.mintAddress}`);
    expect(tokRes.status).toBe(200);
    const tokJson = (await tokRes.json()) as TokenReviewResponse;
    expect(tokJson.ok).toBe(true);
    expect(tokJson.cluster).toBe('mainnet-beta');

    const propRes = await testApp.request('/v1/review/proposal', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        multisigPda: msExp.multisigPdaDerived,
        transactionIndex: propExp.transactionIndex,
        cluster: 'devnet',
        memberWallet: msExp.members[1].key,
      }),
    });
    expect(propRes.status).toBe(200);
    const propJson = (await propRes.json()) as ProposalReviewResponse;
    expect(propJson.ok).toBe(true);
    expect(propJson.review.category).toBe('MULTI_ACTION');

    const voteRes = await testApp.request('/v1/proposal/build-vote', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        multisigPda: msExp.multisigPdaDerived,
        transactionIndex: propExp.transactionIndex,
        memberWallet: msExp.members[1].key,
        action: 'REJECT',
        cluster: 'devnet',
      }),
    });
    expect(voteRes.status).toBe(200);
    const voteJson = (await voteRes.json()) as BuildVoteResponse;
    expect(voteJson.ok).toBe(true);
    expect(voteJson.action).toBe('REJECT');
    expect(voteJson.includesExecute).toBe(false);
    expect(voteJson.serializedByteLength).toBeGreaterThan(0);
  });
});
