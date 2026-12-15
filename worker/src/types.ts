/**
 * Frozen Wave 0 shared API & domain contract for Gatolana Worker.
 * Synchronized 1:1 with docs/API_CONTRACT.md and app/src/main/java/app/gatolana/mobile/data/Models.kt.
 */

export type SolanaCluster = 'devnet' | 'mainnet-beta';

export type ProposalStatus =
  | 'DRAFT'
  | 'ACTIVE'
  | 'APPROVED'
  | 'REJECTED'
  | 'EXECUTED'
  | 'CANCELLED'
  | 'UNKNOWN';

export type ExecutionState =
  | 'NOT_APPROVED'
  | 'TIMELOCK_PENDING'
  | 'EXECUTABLE'
  | 'EXECUTED'
  | 'UNAVAILABLE';

export type SubmissionState =
  | 'IDLE'
  | 'AWAITING_WALLET'
  | 'SUBMITTED'
  | 'CONFIRMED'
  | 'USER_CANCELLED'
  | 'FAILED'
  | 'CONFIRMATION_UNKNOWN';

export interface MemberPermissions {
  canInitiate: boolean;
  canVote: boolean;
  canExecute: boolean;
}

export type TransactionCategory =
  | 'TRANSFER'
  | 'SWAP'
  | 'PERMISSION_CHANGE'
  | 'MULTI_ACTION'
  | 'UNKNOWN';

export type PermissionScope = 'EXISTING_TOKEN_PERMISSION' | 'PROPOSAL_CHANGE';

export type RiskSeverity = 'INFO' | 'LOW' | 'MEDIUM' | 'HIGH' | 'CRITICAL';

export type AssetChangeDirection =
  | 'OUTGOING'
  | 'INCOMING'
  | 'BURN'
  | 'CLOSE_ACCOUNT'
  | 'UNKNOWN';

export interface CoinGeckoAttribution {
  text: string;
  url: string;
}

export const DEFAULT_COINGECKO_ATTRIBUTION: CoinGeckoAttribution = {
  text: 'Data provided by CoinGecko',
  url: 'https://www.coingecko.com',
};

export const PRICE_UNAVAILABLE_MESSAGE =
  'Reference price unavailable — unable to estimate received value';

export interface AssetChangeItem {
  mint: string;
  symbol: string | null;
  decimals: number;
  direction: AssetChangeDirection;
  sourceAccount: string | null;
  destinationAccount: string | null;
  requestedAmountUi: string;
  minimumReceivedUi: string | null;
  simulatedReceivedUi: string | null;
  referenceUsdValue: number | null;
  confirmedReceivedUi: string | null;
  isDevnetDemoAsset: boolean;
  marketReferenceCluster: SolanaCluster | null;
  priceUnavailableReason: string | null;
}

export interface PermissionItem {
  scope: PermissionScope;
  kind: string;
  severity: RiskSeverity;
  title: string;
  detail: string;
  mint: string | null;
  authorityAddress: string | null;
  extensionTag: number | null;
  transferFeeBps: number | null;
  maximumFeeRaw: string | null;
}

export interface MarketQualityInfo {
  mint: string;
  symbol: string | null;
  name: string | null;
  referencePriceUsd: number | null;
  priceStatusMessage: string;
  priceChange24hPct: number | null;
  largestPoolLiquidityUsd: number | null;
  poolAgeDays: number | null;
  poolCreatedAtIso: string | null;
  volume24hUsd: number | null;
  top10HolderSharePct: number | null;
  recentTradeCount24h: number | null;
  dataTier: 'keyless' | 'pro';
  sourceCluster: SolanaCluster;
  fetchedAtIso: string;
  attribution: CoinGeckoAttribution;
}

export interface ProposalLifecycleModel {
  proposalStatus: ProposalStatus;
  executionState: ExecutionState;
  submissionState: SubmissionState;
  memberPermissions: MemberPermissions;
  isStale: boolean;
  hasVoted: boolean;
  threshold: number;
  approvalsCount: number;
  rejectionsCount: number;
  cancellationsCount: number;
  timeLockSeconds: number;
  unlockTimestampSec: number | null;
}

export interface NormalizedReviewModel {
  cluster: SolanaCluster;
  multisigPda: string;
  vaultPda: string;
  proposalPda: string;
  transactionIndex: string;
  category: TransactionCategory;
  headline: string;
  summary: string;
  verifiedLocallyOnDevice: boolean;
  lifecycle: ProposalLifecycleModel;
  assetChanges: AssetChangeItem[];
  marketQuality: MarketQualityInfo[];
  existingTokenPermissions: PermissionItem[];
  proposalPermissionChanges: PermissionItem[];
  programIds: string[];
  warnings: string[];
  isDevnetDemo: boolean;
  attribution: CoinGeckoAttribution;
}

export type DemoProvisionStage =
  | 'SESSION_CREATED'
  | 'MULTISIG_CREATED'
  | 'VAULT_FUNDED'
  | 'DEMO_ASSETS_READY'
  | 'PROPOSALS_CREATED'
  | 'PROPOSALS_ACTIVATED'
  | 'FIRST_VOTES_CONFIRMED'
  | 'READY_FOR_JUDGE'
  | 'FAILED';

export interface DemoProposalSummary {
  label: string;
  title: string;
  transactionIndex: string;
  proposalPda: string;
  vaultTransactionPda: string;
  qrUri: string;
  recommendedAction: 'REJECT' | 'APPROVE_AND_EXECUTE';
}

export interface DemoSessionStatus {
  ok: true;
  sessionId: string;
  cluster: SolanaCluster;
  judgeWallet: string;
  demoProposerWallet: string;
  multisigPda: string | null;
  vaultPda: string | null;
  stage: DemoProvisionStage;
  ready: boolean;
  proposals: DemoProposalSummary[];
  fundingSignatures: string[];
  errorMessage: string | null;
  createdAtIso: string;
  updatedAtIso: string;
}

export interface HealthResponse {
  ok: true;
  service: string;
  version: string;
  clusterDefault: SolanaCluster;
  marketDataTier: 'keyless' | 'pro';
  demoProposerConfigured: boolean;
  timestampIso: string;
}

export interface CreateDemoSessionRequest {
  judgeWallet: string;
  cluster?: SolanaCluster;
}

export interface TokenReviewResponse {
  ok: true;
  mint: string;
  cluster: SolanaCluster;
  decimals: number | null;
  tokenProgram: 'spl-token' | 'token-2022' | 'unknown';
  existingTokenPermissions: PermissionItem[];
  marketQuality: MarketQualityInfo;
  warnings: string[];
  attribution: CoinGeckoAttribution;
}

export interface ProposalReviewRequest {
  multisigPda: string;
  transactionIndex: string;
  cluster: SolanaCluster;
  memberWallet?: string | null;
}

export interface ProposalReviewResponse {
  ok: true;
  review: NormalizedReviewModel;
}

export interface MarketTokensResponse {
  ok: true;
  tier: 'keyless' | 'pro';
  tokens: Record<string, MarketQualityInfo>;
  attribution: CoinGeckoAttribution;
}

export type VoteAction = 'APPROVE' | 'REJECT' | 'CANCEL' | 'EXECUTE';

export interface BuildVoteRequest {
  multisigPda: string;
  transactionIndex: string;
  memberWallet: string;
  action: VoteAction;
  includeExecute?: boolean;
  cluster: SolanaCluster;
}

export interface BuildVoteResponse {
  ok: true;
  cluster: SolanaCluster;
  multisigPda: string;
  proposalPda: string;
  transactionIndex: string;
  action: VoteAction;
  includesExecute: boolean;
  unsignedTransactionBase64: string;
  serializedByteLength: number;
  recentBlockhash: string;
  lastValidBlockHeight: number;
}

export interface SeekerVerifyResponse {
  ok: true;
  wallet: string;
  cluster: SolanaCluster;
  ownsValidSgt: boolean;
  sgtMint: string | null;
  sgtGroupAddress: string;
  skrBalanceUi: string | null;
  walletConnectedViaMwa: boolean;
  deviceRunningAppLabel: string;
  signingKeyHardwareOrigin: string;
  checkedAtIso: string;
}

export interface ApiErrorBody {
  code: string;
  message: string;
  retryable: boolean;
  details?: Record<string, string>;
}

export interface ApiErrorResponse {
  ok: false;
  error: ApiErrorBody;
}

export interface WorkerEnv {
  SOLANA_DEVNET_RPC_SECRET_URL?: string;
  SOLANA_MAINNET_RPC_SECRET_URL?: string;
  SOLANA_DEVNET_RPC_URL?: string;
  SOLANA_MAINNET_RPC_URL?: string;
  COINGECKO_API_TIER?: string;
  COINGECKO_API_KEY?: string;
  DEMO_PROPOSER_SECRET_KEY?: string;
  ANDROID_RELEASE_SHA256?: string;
}
