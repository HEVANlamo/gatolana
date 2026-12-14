#!/usr/bin/env node
/**
 * Deterministic binary test-vector generator for Gatolana cross-language verification.
 * Uses official @sqds/multisig, @solana/web3.js, and @solana/spl-token serializers
 * and round-trip verifies every generated vector before writing to test-vectors/.
 */

import crypto from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';
import { createRequire } from 'node:module';
import { fileURLToPath } from 'node:url';

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);
const ROOT_DIR = path.resolve(__dirname, '..');
const OUT_DIR = path.join(ROOT_DIR, 'test-vectors');

const require = createRequire(new URL('../worker/package.json', import.meta.url));
const web3 = require('@solana/web3.js');
const splToken = require('@solana/spl-token');
const sqds = require('@sqds/multisig');

const {
  AddressLookupTableAccount,
  MessageV0,
  PublicKey,
  SystemProgram,
  Transaction,
  TransactionInstruction,
  TransactionMessage,
  VersionedTransaction,
} = web3;

const {
  AccountState,
  AccountType,
  ACCOUNT_SIZE,
  ACCOUNT_TYPE_SIZE,
  DefaultAccountStateLayout,
  ExtensionType,
  LENGTH_SIZE,
  MintLayout,
  PermanentDelegateLayout,
  TOKEN_2022_PROGRAM_ID,
  TYPE_SIZE,
  TransferFeeConfigLayout,
  createApproveInstruction,
  createTransferCheckedInstruction,
  getDefaultAccountState,
  getPermanentDelegate,
  getTransferFeeConfig,
  unpackMint,
} = splToken;

const { accounts: sqdsAccounts, types: sqdsTypes, PROGRAM_ID: SQDS_PROGRAM_ID } = sqds;
const { Multisig, Proposal, VaultTransaction } = sqdsAccounts;
const { Permission, Permissions } = sqdsTypes;

function sha256Hex(buf) {
  return crypto.createHash('sha256').update(buf).digest('hex');
}

function detBytes(label, length = 32) {
  const chunks = [];
  let counter = 0;
  while (Buffer.concat(chunks).length < length) {
    chunks.push(
      crypto
        .createHash('sha256')
        .update(`gatolana-test-vector:${label}:${counter++}`)
        .digest()
    );
  }
  return Buffer.concat(chunks).subarray(0, length);
}

function detPubkey(label) {
  return new PublicKey(detBytes(`pubkey:${label}`, 32));
}

function detSignature(label) {
  return detBytes(`sig:${label}`, 64);
}

function makeFakeAccountInfo(buf, owner = SQDS_PROGRAM_ID) {
  return {
    data: Buffer.from(buf),
    executable: false,
    lamports: 1_000_000_000,
    owner,
    rentEpoch: 0,
  };
}

function assertEq(actual, expected, msg) {
  if (actual !== expected) {
    throw new Error(`Assertion failed (${msg}): expected ${expected}, got ${actual}`);
  }
}

/**
 * Compile a list of TransactionInstructions into Squads VaultTransactionMessage
 * with deterministic key ordering matching Solana v0 compilation.
 */
function compileToVaultTransactionMessage(vaultPda, recentBlockhash, instructions, addressLookupTableAccounts = []) {
  const compiled = new TransactionMessage({
    payerKey: vaultPda,
    recentBlockhash,
    instructions,
  }).compileToV0Message(addressLookupTableAccounts);

  const header = compiled.header;
  const numSigners = header.numRequiredSignatures;
  const numWritableSigners = header.numRequiredSignatures - header.numReadonlySignedAccounts;
  const numWritableNonSigners =
    compiled.staticAccountKeys.length -
    header.numRequiredSignatures -
    header.numReadonlyUnsignedAccounts;

  return {
    numSigners,
    numWritableSigners,
    numWritableNonSigners,
    accountKeys: compiled.staticAccountKeys,
    instructions: compiled.compiledInstructions.map((ix) => ({
      programIdIndex: ix.programIdIndex,
      accountIndexes: Uint8Array.from(ix.accountKeyIndexes),
      data: Uint8Array.from(ix.data),
    })),
    addressTableLookups: compiled.addressTableLookups.map((lookup) => ({
      accountKey: lookup.accountKey,
      writableIndexes: Uint8Array.from(lookup.writableIndexes),
      readonlyIndexes: Uint8Array.from(lookup.readonlyIndexes),
    })),
  };
}

function buildVectors() {
  const FIXED_TIMESTAMP = 1735689600; // 2025-01-01T00:00:00Z
  const recentBlockhash = detPubkey('recent-blockhash').toBase58();

  // Deterministic identities
  const createKey = detPubkey('multisig-create-key');
  const [multisigPda, multisigBump] = sqds.getMultisigPda({ createKey });
  const [vaultPda, vaultBump] = sqds.getVaultPda({ multisigPda, index: 0 });
  const member0 = detPubkey('member-0-proposer');
  const member1 = detPubkey('member-1-judge');
  const cleanRecipient = detPubkey('clean-recipient');
  const attackerPubkey = detPubkey('attacker-delegate');

  // Token-2022 Trap Mint keys
  const trapMintPubkey = detPubkey('token2022-trap-mint');
  const trapMintAuthority = detPubkey('trap-mint-authority');
  const trapFreezeAuthority = detPubkey('trap-freeze-authority');
  const trapFeeConfigAuthority = detPubkey('trap-fee-config-authority');
  const trapWithdrawAuthority = detPubkey('trap-withdraw-authority');
  const trapPermanentDelegate = detPubkey('trap-permanent-delegate');

  const vaultTrapAta = splToken.getAssociatedTokenAddressSync(
    trapMintPubkey,
    vaultPda,
    true,
    TOKEN_2022_PROGRAM_ID
  );
  const attackerTrapAta = splToken.getAssociatedTokenAddressSync(
    trapMintPubkey,
    attackerPubkey,
    true,
    TOKEN_2022_PROGRAM_ID
  );

  const vectors = [];

  // ---------------------------------------------------------------------------
  // 1. multisig_2of2.bin
  // ---------------------------------------------------------------------------
  {
    const multisig = Multisig.fromArgs({
      createKey,
      configAuthority: PublicKey.default,
      threshold: 2,
      timeLock: 300,
      transactionIndex: 4,
      staleTransactionIndex: 1,
      rentCollector: null,
      bump: multisigBump,
      members: [
        {
          key: member0,
          permissions: Permissions.fromPermissions([
            Permission.Initiate,
            Permission.Vote,
            Permission.Execute,
          ]),
        },
        {
          key: member1,
          permissions: Permissions.fromPermissions([Permission.Vote, Permission.Execute]),
        },
      ],
    });
    const [buf] = multisig.serialize();
    const [decoded, bytesRead] = Multisig.fromAccountInfo(makeFakeAccountInfo(buf));
    assertEq(bytesRead, buf.length, 'multisig bytesRead');
    assertEq(decoded.threshold, 2, 'multisig threshold');
    assertEq(decoded.timeLock, 300, 'multisig timeLock');
    assertEq(decoded.members.length, 2, 'multisig members');
    assertEq(decoded.members[0].permissions.mask, 7, 'member0 mask');
    assertEq(decoded.members[1].permissions.mask, 6, 'member1 mask');

    vectors.push({
      name: 'multisig_2of2',
      binFile: 'multisig_2of2.bin',
      expectedFile: 'multisig_2of2.expected.json',
      bin: buf,
      expected: {
        accountType: 'Multisig',
        discriminatorHex: Buffer.from(sqdsAccounts.multisigDiscriminator).toString('hex'),
        multisigPdaDerived: multisigPda.toBase58(),
        createKey: createKey.toBase58(),
        configAuthority: PublicKey.default.toBase58(),
        threshold: 2,
        timeLock: 300,
        transactionIndex: '4',
        staleTransactionIndex: '1',
        rentCollector: null,
        bump: multisigBump,
        members: [
          {
            key: member0.toBase58(),
            permissionMask: 7,
            canInitiate: true,
            canVote: true,
            canExecute: true,
          },
          {
            key: member1.toBase58(),
            permissionMask: 6,
            canInitiate: false,
            canVote: true,
            canExecute: true,
          },
        ],
      },
    });
  }

  // ---------------------------------------------------------------------------
  // 2-4. proposal_active.bin, proposal_approved.bin, proposal_rejected.bin
  // ---------------------------------------------------------------------------
  const proposalConfigs = [
    {
      name: 'proposal_active',
      transactionIndex: 2,
      statusKind: 'Active',
      status: { __kind: 'Active', timestamp: FIXED_TIMESTAMP },
      approved: [member0],
      rejected: [],
      cancelled: [],
    },
    {
      name: 'proposal_approved',
      transactionIndex: 3,
      statusKind: 'Approved',
      status: { __kind: 'Approved', timestamp: FIXED_TIMESTAMP },
      approved: [member0, member1],
      rejected: [],
      cancelled: [],
    },
    {
      name: 'proposal_rejected',
      transactionIndex: 4,
      statusKind: 'Rejected',
      status: { __kind: 'Rejected', timestamp: FIXED_TIMESTAMP },
      approved: [member0],
      rejected: [member1],
      cancelled: [],
    },
  ];

  for (const cfg of proposalConfigs) {
    const [proposalPda, proposalBump] = sqds.getProposalPda({
      multisigPda,
      transactionIndex: BigInt(cfg.transactionIndex),
    });
    const proposal = Proposal.fromArgs({
      multisig: multisigPda,
      transactionIndex: cfg.transactionIndex,
      status: cfg.status,
      bump: proposalBump,
      approved: cfg.approved,
      rejected: cfg.rejected,
      cancelled: cfg.cancelled,
    });
    const [buf] = proposal.serialize();
    const [decoded, bytesRead] = Proposal.fromAccountInfo(makeFakeAccountInfo(buf));
    assertEq(bytesRead, buf.length, `${cfg.name} bytesRead`);
    assertEq(decoded.status.__kind, cfg.statusKind, `${cfg.name} status`);
    assertEq(decoded.approved.length, cfg.approved.length, `${cfg.name} approved len`);
    assertEq(decoded.rejected.length, cfg.rejected.length, `${cfg.name} rejected len`);

    vectors.push({
      name: cfg.name,
      binFile: `${cfg.name}.bin`,
      expectedFile: `${cfg.name}.expected.json`,
      bin: buf,
      expected: {
        accountType: 'Proposal',
        discriminatorHex: Buffer.from(sqdsAccounts.proposalDiscriminator).toString('hex'),
        proposalPdaDerived: proposalPda.toBase58(),
        multisig: multisigPda.toBase58(),
        transactionIndex: String(cfg.transactionIndex),
        status: cfg.statusKind.toUpperCase(),
        statusTimestampSec: FIXED_TIMESTAMP,
        bump: proposalBump,
        approved: cfg.approved.map((p) => p.toBase58()),
        rejected: cfg.rejected.map((p) => p.toBase58()),
        cancelled: cfg.cancelled.map((p) => p.toBase58()),
      },
    });
  }

  // ---------------------------------------------------------------------------
  // 5. vault_tx_clean.bin (SystemProgram.transfer 0.25 SOL, empty ephemeralSignerBumps)
  // ---------------------------------------------------------------------------
  {
    const txIndex = 3;
    const [vaultTxPda, vaultTxBump] = sqds.getTransactionPda({
      multisigPda,
      index: BigInt(txIndex),
    });
    const transferLamports = 250_000_000;
    const transferIx = SystemProgram.transfer({
      fromPubkey: vaultPda,
      toPubkey: cleanRecipient,
      lamports: transferLamports,
    });
    const vaultMsg = compileToVaultTransactionMessage(vaultPda, recentBlockhash, [transferIx]);
    const ephemeralSignerBumps = Uint8Array.from([]);
    const vaultTx = VaultTransaction.fromArgs({
      multisig: multisigPda,
      creator: member0,
      index: txIndex,
      bump: vaultTxBump,
      vaultIndex: 0,
      vaultBump,
      ephemeralSignerBumps,
      message: vaultMsg,
    });
    const [buf] = vaultTx.serialize();
    const [decoded, bytesRead] = VaultTransaction.fromAccountInfo(makeFakeAccountInfo(buf));
    assertEq(bytesRead, buf.length, 'vault_tx_clean bytesRead');
    assertEq(decoded.message.instructions.length, 1, 'vault_tx_clean ix count');

    // Header: 8 (disc) + 32 (multisig) + 32 (creator) + 8 (index) + 1 (bump) + 1 (vaultIndex) + 1 (vaultBump) + 4 (vec len) + 0 (bumps) = 87
    const messageOffset = 8 + 32 + 32 + 8 + 1 + 1 + 1 + 4 + ephemeralSignerBumps.length;

    vectors.push({
      name: 'vault_tx_clean',
      binFile: 'vault_tx_clean.bin',
      expectedFile: 'vault_tx_clean.expected.json',
      bin: buf,
      expected: {
        accountType: 'VaultTransaction',
        discriminatorHex: Buffer.from(sqdsAccounts.vaultTransactionDiscriminator).toString('hex'),
        vaultTransactionPdaDerived: vaultTxPda.toBase58(),
        multisig: multisigPda.toBase58(),
        creator: member0.toBase58(),
        index: String(txIndex),
        bump: vaultTxBump,
        vaultIndex: 0,
        vaultBump,
        vaultPdaDerived: vaultPda.toBase58(),
        ephemeralSignerBumps: [],
        messageOffset,
        message: {
          numSigners: vaultMsg.numSigners,
          numWritableSigners: vaultMsg.numWritableSigners,
          numWritableNonSigners: vaultMsg.numWritableNonSigners,
          accountKeys: vaultMsg.accountKeys.map((k) => k.toBase58()),
          instructions: vaultMsg.instructions.map((ix) => ({
            programIdIndex: ix.programIdIndex,
            programId: vaultMsg.accountKeys[ix.programIdIndex].toBase58(),
            accountIndexes: Array.from(ix.accountIndexes),
            dataHex: Buffer.from(ix.data).toString('hex'),
          })),
          addressTableLookups: [],
        },
        semanticSummary: {
          category: 'TRANSFER',
          lamports: String(transferLamports),
          from: vaultPda.toBase58(),
          to: cleanRecipient.toBase58(),
        },
      },
    });
  }

  // ---------------------------------------------------------------------------
  // 6. vault_tx_trap.bin (Token-2022 TransferChecked + Approve, ephemeralSignerBumps = [251])
  // ---------------------------------------------------------------------------
  {
    const txIndex = 2;
    const [vaultTxPda, vaultTxBump] = sqds.getTransactionPda({
      multisigPda,
      index: BigInt(txIndex),
    });

    const ixTransfer = createTransferCheckedInstruction(
      vaultTrapAta,
      trapMintPubkey,
      attackerTrapAta,
      vaultPda,
      1_000_000_000n, // 1000.000000 tokens
      6,
      [],
      TOKEN_2022_PROGRAM_ID
    );
    const ixApprove = createApproveInstruction(
      vaultTrapAta,
      attackerPubkey,
      vaultPda,
      5_000_000_000n,
      [],
      TOKEN_2022_PROGRAM_ID
    );

    const vaultMsg = compileToVaultTransactionMessage(vaultPda, recentBlockhash, [
      ixTransfer,
      ixApprove,
    ]);
    const ephemeralSignerBumps = Uint8Array.from([251]);
    const vaultTx = VaultTransaction.fromArgs({
      multisig: multisigPda,
      creator: member0,
      index: txIndex,
      bump: vaultTxBump,
      vaultIndex: 0,
      vaultBump,
      ephemeralSignerBumps,
      message: vaultMsg,
    });
    const [buf] = vaultTx.serialize();
    const [decoded, bytesRead] = VaultTransaction.fromAccountInfo(makeFakeAccountInfo(buf));
    assertEq(bytesRead, buf.length, 'vault_tx_trap bytesRead');
    assertEq(decoded.ephemeralSignerBumps.length, 1, 'vault_tx_trap ephemeral bumps len');
    assertEq(decoded.ephemeralSignerBumps[0], 251, 'vault_tx_trap ephemeral bump[0]');
    assertEq(decoded.message.instructions.length, 2, 'vault_tx_trap ix count');

    const messageOffset = 8 + 32 + 32 + 8 + 1 + 1 + 1 + 4 + ephemeralSignerBumps.length;

    vectors.push({
      name: 'vault_tx_trap',
      binFile: 'vault_tx_trap.bin',
      expectedFile: 'vault_tx_trap.expected.json',
      bin: buf,
      expected: {
        accountType: 'VaultTransaction',
        discriminatorHex: Buffer.from(sqdsAccounts.vaultTransactionDiscriminator).toString('hex'),
        vaultTransactionPdaDerived: vaultTxPda.toBase58(),
        multisig: multisigPda.toBase58(),
        creator: member0.toBase58(),
        index: String(txIndex),
        bump: vaultTxBump,
        vaultIndex: 0,
        vaultBump,
        vaultPdaDerived: vaultPda.toBase58(),
        ephemeralSignerBumps: [251],
        messageOffset,
        message: {
          numSigners: vaultMsg.numSigners,
          numWritableSigners: vaultMsg.numWritableSigners,
          numWritableNonSigners: vaultMsg.numWritableNonSigners,
          accountKeys: vaultMsg.accountKeys.map((k) => k.toBase58()),
          instructions: vaultMsg.instructions.map((ix) => ({
            programIdIndex: ix.programIdIndex,
            programId: vaultMsg.accountKeys[ix.programIdIndex].toBase58(),
            accountIndexes: Array.from(ix.accountIndexes),
            dataHex: Buffer.from(ix.data).toString('hex'),
          })),
          addressTableLookups: [],
        },
        semanticSummary: {
          category: 'MULTI_ACTION',
          mint: trapMintPubkey.toBase58(),
          tokenProgram: TOKEN_2022_PROGRAM_ID.toBase58(),
          transferRawAmount: '1000000000',
          decimals: 6,
          approveDelegate: attackerPubkey.toBase58(),
          approveRawAmount: '5000000000',
        },
      },
    });
  }

  // ---------------------------------------------------------------------------
  // 7. token2022_trap_mint.bin (82B Mint + padding to 165 + AccountType=1 + TLV tags 1, 12, 6)
  // ---------------------------------------------------------------------------
  {
    const extTransferFeeSize = TYPE_SIZE + LENGTH_SIZE + TransferFeeConfigLayout.span; // 4 + 108 = 112
    const extPermDelegateSize = TYPE_SIZE + LENGTH_SIZE + PermanentDelegateLayout.span; // 4 + 32 = 36
    const extDefaultStateSize = TYPE_SIZE + LENGTH_SIZE + DefaultAccountStateLayout.span; // 4 + 1 = 5

    const totalLen =
      ACCOUNT_SIZE +
      ACCOUNT_TYPE_SIZE +
      extTransferFeeSize +
      extPermDelegateSize +
      extDefaultStateSize;

    const buf = Buffer.alloc(totalLen, 0);

    MintLayout.encode(
      {
        mintAuthorityOption: 1,
        mintAuthority: trapMintAuthority,
        supply: 1_000_000_000_000n,
        decimals: 6,
        isInitialized: true,
        freezeAuthorityOption: 1,
        freezeAuthority: trapFreezeAuthority,
      },
      buf,
      0
    );

    // Byte 165 = AccountType.Mint (1)
    buf.writeUInt8(AccountType.Mint, ACCOUNT_SIZE);

    let offset = ACCOUNT_SIZE + ACCOUNT_TYPE_SIZE;

    // TLV 1: TransferFeeConfig (tag = 1)
    buf.writeUInt16LE(ExtensionType.TransferFeeConfig, offset);
    buf.writeUInt16LE(TransferFeeConfigLayout.span, offset + TYPE_SIZE);
    TransferFeeConfigLayout.encode(
      {
        transferFeeConfigAuthority: trapFeeConfigAuthority,
        withdrawWithheldAuthority: trapWithdrawAuthority,
        withheldAmount: 0n,
        olderTransferFee: {
          epoch: 10n,
          maximumFee: 50_000_000n,
          transferFeeBasisPoints: 500,
        },
        newerTransferFee: {
          epoch: 20n,
          maximumFee: 50_000_000n,
          transferFeeBasisPoints: 500,
        },
      },
      buf,
      offset + TYPE_SIZE + LENGTH_SIZE
    );
    offset += extTransferFeeSize;

    // TLV 2: PermanentDelegate (tag = 12)
    buf.writeUInt16LE(ExtensionType.PermanentDelegate, offset);
    buf.writeUInt16LE(PermanentDelegateLayout.span, offset + TYPE_SIZE);
    PermanentDelegateLayout.encode(
      { delegate: trapPermanentDelegate },
      buf,
      offset + TYPE_SIZE + LENGTH_SIZE
    );
    offset += extPermDelegateSize;

    // TLV 3: DefaultAccountState (tag = 6, Frozen = 2)
    buf.writeUInt16LE(ExtensionType.DefaultAccountState, offset);
    buf.writeUInt16LE(DefaultAccountStateLayout.span, offset + TYPE_SIZE);
    DefaultAccountStateLayout.encode(
      { state: AccountState.Frozen },
      buf,
      offset + TYPE_SIZE + LENGTH_SIZE
    );
    offset += extDefaultStateSize;
    assertEq(offset, totalLen, 'token2022 mint totalLen');

    // Round-trip verify with official @solana/spl-token unpackMint + extension readers
    const unpacked = unpackMint(
      trapMintPubkey,
      makeFakeAccountInfo(buf, TOKEN_2022_PROGRAM_ID),
      TOKEN_2022_PROGRAM_ID
    );
    assertEq(unpacked.decimals, 6, 'mint decimals');
    assertEq(unpacked.supply.toString(), '1000000000000', 'mint supply');
    assertEq(unpacked.mintAuthority?.toBase58(), trapMintAuthority.toBase58(), 'mintAuthority');
    assertEq(unpacked.freezeAuthority?.toBase58(), trapFreezeAuthority.toBase58(), 'freezeAuthority');

    const feeConfig = getTransferFeeConfig(unpacked);
    if (!feeConfig) throw new Error('getTransferFeeConfig returned null');
    assertEq(feeConfig.newerTransferFee.transferFeeBasisPoints, 500, 'transferFeeBasisPoints');
    assertEq(feeConfig.newerTransferFee.maximumFee.toString(), '50000000', 'maximumFee');

    const permDel = getPermanentDelegate(unpacked);
    if (!permDel) throw new Error('getPermanentDelegate returned null');
    assertEq(permDel.delegate.toBase58(), trapPermanentDelegate.toBase58(), 'permanentDelegate');

    const defState = getDefaultAccountState(unpacked);
    if (!defState) throw new Error('getDefaultAccountState returned null');
    assertEq(defState.state, AccountState.Frozen, 'defaultAccountState');

    vectors.push({
      name: 'token2022_trap_mint',
      binFile: 'token2022_trap_mint.bin',
      expectedFile: 'token2022_trap_mint.expected.json',
      bin: buf,
      expected: {
        accountType: 'Token2022Mint',
        mintAddress: trapMintPubkey.toBase58(),
        tokenProgram: TOKEN_2022_PROGRAM_ID.toBase58(),
        accountTypeOffset: ACCOUNT_SIZE,
        accountTypeByte: AccountType.Mint,
        tlvStartOffset: ACCOUNT_SIZE + ACCOUNT_TYPE_SIZE,
        mintAuthority: trapMintAuthority.toBase58(),
        freezeAuthority: trapFreezeAuthority.toBase58(),
        supply: '1000000000000',
        decimals: 6,
        isInitialized: true,
        extensions: [
          {
            tag: ExtensionType.TransferFeeConfig,
            name: 'TransferFeeConfig',
            byteLength: TransferFeeConfigLayout.span,
            transferFeeConfigAuthority: trapFeeConfigAuthority.toBase58(),
            withdrawWithheldAuthority: trapWithdrawAuthority.toBase58(),
            withheldAmount: '0',
            olderTransferFee: {
              epoch: '10',
              transferFeeBasisPoints: 500,
              maximumFee: '50000000',
            },
            newerTransferFee: {
              epoch: '20',
              transferFeeBasisPoints: 500,
              maximumFee: '50000000',
            },
          },
          {
            tag: ExtensionType.PermanentDelegate,
            name: 'PermanentDelegate',
            byteLength: PermanentDelegateLayout.span,
            delegate: trapPermanentDelegate.toBase58(),
          },
          {
            tag: ExtensionType.DefaultAccountState,
            name: 'DefaultAccountState',
            byteLength: DefaultAccountStateLayout.span,
            state: AccountState.Frozen,
            stateName: 'Frozen',
          },
        ],
      },
    });
  }

  // ---------------------------------------------------------------------------
  // 8. wire_legacy_tx.bin
  // ---------------------------------------------------------------------------
  {
    const payer = detPubkey('wire-legacy-payer');
    const recipient = detPubkey('wire-legacy-recipient');
    const tx = new Transaction({
      feePayer: payer,
      recentBlockhash,
    }).add(
      SystemProgram.transfer({
        fromPubkey: payer,
        toPubkey: recipient,
        lamports: 125_000_000,
      })
    );
    const sig = detSignature('wire-legacy-payer');
    tx.addSignature(payer, sig);

    const buf = tx.serialize({ requireAllSignatures: false, verifySignatures: false });
    const roundTrip = Transaction.from(buf);
    const compiled = roundTrip.compileMessage();
    assertEq(compiled.header.numRequiredSignatures, 1, 'legacy numRequiredSignatures');
    assertEq(compiled.instructions.length, 1, 'legacy ix count');

    vectors.push({
      name: 'wire_legacy_tx',
      binFile: 'wire_legacy_tx.bin',
      expectedFile: 'wire_legacy_tx.expected.json',
      bin: buf,
      expected: {
        wireFormat: 'legacy',
        signatureCount: 1,
        signaturesHex: [Buffer.from(sig).toString('hex')],
        messageOffset: 65,
        header: {
          numRequiredSignatures: compiled.header.numRequiredSignatures,
          numReadonlySignedAccounts: compiled.header.numReadonlySignedAccounts,
          numReadonlyUnsignedAccounts: compiled.header.numReadonlyUnsignedAccounts,
        },
        recentBlockhash: compiled.recentBlockhash,
        accountKeys: compiled.accountKeys.map((k) => k.toBase58()),
        instructions: compiled.instructions.map((ix) => ({
          programIdIndex: ix.programIdIndex,
          programId: compiled.accountKeys[ix.programIdIndex].toBase58(),
          accounts: ix.accounts,
          dataHex: Buffer.from(bs58Decode(ix.data)).toString('hex'),
        })),
      },
    });
  }

  // ---------------------------------------------------------------------------
  // 9. wire_v0_tx.bin (Versioned v0 wire tx with AddressLookupTableAccount lookup)
  // ---------------------------------------------------------------------------
  {
    const payer = detPubkey('wire-v0-payer');
    const altKey = detPubkey('wire-v0-alt-account');
    const altWritableAddr = detPubkey('wire-v0-alt-writable');
    const altReadonlyAddr = detPubkey('wire-v0-alt-readonly');
    const customProgram = detPubkey('wire-v0-custom-program');

    const altAccount = new AddressLookupTableAccount({
      key: altKey,
      state: {
        deactivationSlot: 18446744073709551615n,
        lastExtendedSlot: 100,
        lastExtendedSlotStartIndex: 0,
        authority: payer,
        addresses: [detPubkey('alt-unused-0'), altWritableAddr, altReadonlyAddr],
      },
    });

    const customIx = new TransactionInstruction({
      programId: customProgram,
      keys: [
        { pubkey: payer, isSigner: true, isWritable: true },
        { pubkey: altWritableAddr, isSigner: false, isWritable: true },
        { pubkey: altReadonlyAddr, isSigner: false, isWritable: false },
      ],
      data: Buffer.from('01020304aabbccdd', 'hex'),
    });

    const msgV0 = new TransactionMessage({
      payerKey: payer,
      recentBlockhash,
      instructions: [customIx],
    }).compileToV0Message([altAccount]);

    const vtx = new VersionedTransaction(msgV0, [detSignature('wire-v0-payer')]);
    const buf = Buffer.from(vtx.serialize());
    const roundTrip = VersionedTransaction.deserialize(buf);
    if (!(roundTrip.message instanceof MessageV0)) {
      throw new Error('wire_v0_tx did not round-trip as MessageV0');
    }
    assertEq(roundTrip.message.addressTableLookups.length, 1, 'v0 ALT lookup count');

    vectors.push({
      name: 'wire_v0_tx',
      binFile: 'wire_v0_tx.bin',
      expectedFile: 'wire_v0_tx.expected.json',
      bin: buf,
      expected: {
        wireFormat: 'v0',
        versionPrefixByteHex: '80',
        signatureCount: 1,
        signaturesHex: [Buffer.from(detSignature('wire-v0-payer')).toString('hex')],
        messageOffset: 65,
        header: {
          numRequiredSignatures: roundTrip.message.header.numRequiredSignatures,
          numReadonlySignedAccounts: roundTrip.message.header.numReadonlySignedAccounts,
          numReadonlyUnsignedAccounts: roundTrip.message.header.numReadonlyUnsignedAccounts,
        },
        recentBlockhash: roundTrip.message.recentBlockhash,
        staticAccountKeys: roundTrip.message.staticAccountKeys.map((k) => k.toBase58()),
        compiledInstructions: roundTrip.message.compiledInstructions.map((ix) => ({
          programIdIndex: ix.programIdIndex,
          accountKeyIndexes: ix.accountKeyIndexes,
          dataHex: Buffer.from(ix.data).toString('hex'),
        })),
        addressTableLookups: roundTrip.message.addressTableLookups.map((l) => ({
          accountKey: l.accountKey.toBase58(),
          writableIndexes: l.writableIndexes,
          readonlyIndexes: l.readonlyIndexes,
          resolvedWritableAddresses: [altWritableAddr.toBase58()],
          resolvedReadonlyAddresses: [altReadonlyAddr.toBase58()],
        })),
      },
    });
  }

  return vectors;
}

function bs58Decode(str) {
  const ALPHABET = '123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz';
  const ALPHABET_MAP = new Map([...ALPHABET].map((c, i) => [c, i]));
  const bytes = [0];
  for (const ch of str) {
    const val = ALPHABET_MAP.get(ch);
    if (val === undefined) throw new Error(`Invalid base58 char: ${ch}`);
    let carry = val;
    for (let j = 0; j < bytes.length; j++) {
      carry += bytes[j] * 58;
      bytes[j] = carry & 0xff;
      carry >>= 8;
    }
    while (carry > 0) {
      bytes.push(carry & 0xff);
      carry >>= 8;
    }
  }
  for (const ch of str) {
    if (ch !== '1') break;
    bytes.push(0);
  }
  return Uint8Array.from(bytes.reverse());
}

function main() {
  fs.mkdirSync(OUT_DIR, { recursive: true });
  const vectors = buildVectors();

  const readPkgVersion = (pkg) =>
    JSON.parse(
      fs.readFileSync(path.join(ROOT_DIR, 'worker', 'node_modules', pkg, 'package.json'), 'utf8')
    ).version;

  const manifest = {
    schemaVersion: 1,
    generatedBy: 'scripts/generate-test-vectors.mjs',
    sdkVersions: {
      '@sqds/multisig': readPkgVersion('@sqds/multisig'),
      '@solana/web3.js': readPkgVersion('@solana/web3.js'),
      '@solana/spl-token': readPkgVersion('@solana/spl-token'),
    },
    vectors: [],
  };

  for (const v of vectors) {
    const binBuf = Buffer.from(v.bin);
    const expectedJson = JSON.stringify(v.expected, null, 2) + '\n';
    const expectedBuf = Buffer.from(expectedJson, 'utf8');

    fs.writeFileSync(path.join(OUT_DIR, v.binFile), binBuf);
    fs.writeFileSync(path.join(OUT_DIR, v.expectedFile), expectedBuf);

    manifest.vectors.push({
      name: v.name,
      binFile: v.binFile,
      expectedFile: v.expectedFile,
      byteLength: binBuf.length,
      sha256: sha256Hex(binBuf),
      expectedSha256: sha256Hex(expectedBuf),
    });
  }

  fs.writeFileSync(
    path.join(OUT_DIR, 'manifest.json'),
    JSON.stringify(manifest, null, 2) + '\n',
    'utf8'
  );

  console.log(`Generated ${manifest.vectors.length} deterministic test vectors in ${OUT_DIR}:`);
  for (const item of manifest.vectors) {
    console.log(`  - ${item.binFile} (${item.byteLength} bytes, sha256=${item.sha256.slice(0, 12)}...)`);
  }
}

main();
