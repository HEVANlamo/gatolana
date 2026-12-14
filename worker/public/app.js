(function () {
  'use strict';

  const BASE58_PUBKEY_RE = /^[1-9A-HJ-NP-Za-km-z]{32,44}$/;
  const UINT64_RE = /^\d+$/;
  const PRICE_UNAVAILABLE_MSG =
    'Reference price unavailable — unable to estimate received value';

  const PROVISION_STAGES = [
    'SESSION_CREATED',
    'MULTISIG_CREATED',
    'VAULT_FUNDED',
    'DEMO_ASSETS_READY',
    'PROPOSALS_CREATED',
    'PROPOSALS_ACTIVATED',
    'FIRST_VOTES_CONFIRMED',
    'READY_FOR_JUDGE',
  ];

  const POLL_INTERVAL_MS = 6000;
  const DEMO_POLL_INTERVAL_MS = 2500;

  const state = {
    workerBaseUrl: resolveInitialWorkerBase(),
    connectedWalletName: null,
    connectedWalletPubkey: null,
    demoSession: null,
    demoPollTimer: null,
    activeProposal: null, // { multisigPda, transactionIndex, cluster, memberWallet, qrUri, label? }
    lastQrSvg: null,
    autoPoll: true,
    proposalPollTimer: null,
    proposalPollInFlight: false,
  };

  // DOM references
  const els = {
    healthBadge: document.getElementById('health-badge'),
    tierBadge: document.getElementById('tier-badge'),
    workerBaseInput: document.getElementById('worker-base-input'),
    workerConnectBtn: document.getElementById('worker-connect-btn'),

    judgeWalletInput: document.getElementById('judge-wallet-input'),
    connectWalletBtn: document.getElementById('connect-wallet-btn'),
    startDemoBtn: document.getElementById('start-demo-btn'),
    walletStatus: document.getElementById('wallet-status'),
    demoError: document.getElementById('demo-error'),
    demoSessionBox: document.getElementById('demo-session-box'),
    demoStageText: document.getElementById('demo-stage-text'),
    demoMultisigText: document.getElementById('demo-multisig-text'),
    demoStagePills: document.getElementById('demo-stage-pills'),
    demoProposalsContainer: document.getElementById('demo-proposals-container'),

    manualForm: document.getElementById('manual-proposal-form'),
    multisigInput: document.getElementById('multisig-input'),
    txIndexInput: document.getElementById('tx-index-input'),
    clusterSelect: document.getElementById('cluster-select'),
    memberWalletInput: document.getElementById('member-wallet-input'),
    clearProposalBtn: document.getElementById('clear-proposal-btn'),
    manualError: document.getElementById('manual-error'),

    qrClusterBadge: document.getElementById('qr-cluster-badge'),
    qrFrame: document.getElementById('qr-frame'),
    qrUriBox: document.getElementById('qr-uri-box'),
    qrActions: document.getElementById('qr-actions'),
    copyUriBtn: document.getElementById('copy-uri-btn'),
    downloadSvgBtn: document.getElementById('download-svg-btn'),
    explorerMultisigLink: document.getElementById('explorer-multisig-link'),

    pollMeta: document.getElementById('poll-meta'),
    togglePollBtn: document.getElementById('toggle-poll-btn'),
    refreshProposalBtn: document.getElementById('refresh-proposal-btn'),
    proposalError: document.getElementById('proposal-error'),
    proposalEmpty: document.getElementById('proposal-empty'),
    proposalStatusBody: document.getElementById('proposal-status-body'),

    tokenPreviewForm: document.getElementById('token-preview-form'),
    tokenMintInput: document.getElementById('token-mint-input'),
    tokenLookupBtn: document.getElementById('token-lookup-btn'),
    tokenError: document.getElementById('token-error'),
    tokenResult: document.getElementById('token-result'),
    marketAttributionLink: document.getElementById('market-attribution-link'),
  };

  function resolveInitialWorkerBase() {
    const params = new URLSearchParams(window.location.search);
    const paramBase = params.get('api');
    if (paramBase && /^https?:\/\//i.test(paramBase.trim())) {
      return paramBase.trim().replace(/\/+$/, '');
    }
    if (window.location.protocol === 'http:' || window.location.protocol === 'https:') {
      return window.location.origin.replace(/\/+$/, '');
    }
    return 'http://127.0.0.1:8787';
  }

  function escapeHtml(value) {
    return String(value == null ? '' : value).replace(/[&<>"']/g, (ch) => {
      switch (ch) {
        case '&': return '&amp;';
        case '<': return '&lt;';
        case '>': return '&gt;';
        case '"': return '&quot;';
        default: return '&#39;';
      }
    });
  }

  function shortAddr(addr) {
    if (!addr || addr.length < 12) return addr || '—';
    return `${addr.slice(0, 6)}…${addr.slice(-6)}`;
  }

  function isValidPubkey(value) {
    return BASE58_PUBKEY_RE.test(String(value || '').trim());
  }

  function explorerAddressUrl(address, cluster) {
    const suffix = cluster === 'mainnet-beta' ? '' : '?cluster=devnet';
    return `https://explorer.solana.com/address/${encodeURIComponent(address)}${suffix}`;
  }

  function buildCanonicalProposalUri(multisigPda, transactionIndex, cluster) {
    const normalizedCluster = cluster === 'mainnet-beta' ? 'mainnet-beta' : 'devnet';
    return `gatolana://proposal?multisig=${encodeURIComponent(multisigPda)}&index=${encodeURIComponent(
      String(transactionIndex)
    )}&cluster=${normalizedCluster}`;
  }

  function formatUsd(value) {
    if (typeof value !== 'number' || !Number.isFinite(value)) return null;
    if (value === 0) return '$0.00';
    if (Math.abs(value) < 0.01) return `$${value.toPrecision(4)}`;
    if (Math.abs(value) >= 1_000_000_000) return `$${(value / 1_000_000_000).toFixed(2)}B`;
    if (Math.abs(value) >= 1_000_000) return `$${(value / 1_000_000).toFixed(2)}M`;
    if (Math.abs(value) >= 1_000) {
      return `$${value.toLocaleString('en-US', { maximumFractionDigits: 2 })}`;
    }
    return `$${value.toFixed(4).replace(/0+$/, '').replace(/\.$/, '.00')}`;
  }

  function formatCompactUsd(value) {
    if (typeof value !== 'number' || !Number.isFinite(value)) return 'Unavailable';
    if (value >= 1_000_000_000) return `$${(value / 1_000_000_000).toFixed(2)}B`;
    if (value >= 1_000_000) return `$${(value / 1_000_000).toFixed(2)}M`;
    if (value >= 1_000) return `$${(value / 1_000).toFixed(1)}K`;
    return `$${value.toFixed(2)}`;
  }

  function formatPct(value) {
    if (typeof value !== 'number' || !Number.isFinite(value)) return 'Unavailable';
    const sign = value > 0 ? '+' : '';
    return `${sign}${value.toFixed(2)}%`;
  }

  function showNotice(el, message, variant) {
    if (!message) {
      el.hidden = true;
      el.textContent = '';
      return;
    }
    el.hidden = false;
    el.className = 'notice' + (variant ? ` notice-${variant}` : '');
    el.textContent = message;
  }

  async function apiFetch(path, options) {
    const base = state.workerBaseUrl.replace(/\/+$/, '');
    const url = `${base}${path}`;
    const response = await fetch(url, {
      ...options,
      headers: {
        Accept: 'application/json',
        ...(options && options.body ? { 'Content-Type': 'application/json' } : {}),
        ...((options && options.headers) || {}),
      },
    });
    const text = await response.text();
    let json = null;
    try {
      json = text ? JSON.parse(text) : null;
    } catch {
      json = null;
    }
    if (!response.ok || (json && json.ok === false)) {
      const errMsg =
        (json && json.error && json.error.message) ||
        `Worker request failed (${response.status} ${response.statusText})`;
      const err = new Error(errMsg);
      err.status = response.status;
      err.code = json && json.error ? json.error.code : 'HTTP_ERROR';
      throw err;
    }
    if (!json) {
      throw new Error('Worker returned an empty or non-JSON response.');
    }
    return json;
  }

  /* -----------------------------------------------------------------------
   * Worker Health Check
   * --------------------------------------------------------------------- */
  async function checkWorkerHealth() {
    els.healthBadge.className = 'badge';
    els.healthBadge.innerHTML = '<span class="dot"></span><span>Checking worker…</span>';
    try {
      const health = await apiFetch('/health', { method: 'GET' });
      els.healthBadge.className = 'badge badge-positive';
      els.healthBadge.innerHTML = `<span class="dot"></span><span>Worker online (${escapeHtml(
        health.version || '0.1.0'
      )})</span>`;

      const tier = health.marketDataTier === 'pro' ? 'Pro' : 'Keyless';
      els.tierBadge.className =
        health.marketDataTier === 'pro' ? 'badge badge-positive' : 'badge';
      els.tierBadge.textContent = `CoinGecko tier: ${tier}`;
    } catch (err) {
      els.healthBadge.className = 'badge badge-critical';
      els.healthBadge.innerHTML = '<span class="dot"></span><span>Worker unreachable</span>';
      els.tierBadge.className = 'badge';
      els.tierBadge.textContent = 'CoinGecko tier: —';
    }
  }

  /* -----------------------------------------------------------------------
   * Browser Wallet Detection (Read-Only Public Key)
   * --------------------------------------------------------------------- */
  function detectBrowserWallet() {
    if (window.phantom && window.phantom.solana && typeof window.phantom.solana.connect === 'function') {
      return { name: 'Phantom', provider: window.phantom.solana };
    }
    if (window.solflare && typeof window.solflare.connect === 'function') {
      return { name: 'Solflare', provider: window.solflare };
    }
    if (window.backpack && window.backpack.solana && typeof window.backpack.solana.connect === 'function') {
      return { name: 'Backpack', provider: window.backpack.solana };
    }
    if (window.solana && typeof window.solana.connect === 'function') {
      return { name: window.solana.isPhantom ? 'Phantom' : 'Solana Wallet', provider: window.solana };
    }
    return null;
  }

  async function handleConnectWallet() {
    const detected = detectBrowserWallet();
    if (!detected) {
      showNotice(
        els.walletStatus,
        'No injected browser wallet found (Phantom, Solflare, or Backpack). Paste your Seeker or FakeWallet Base58 public key above instead.',
        'warning'
      );
      return;
    }

    els.connectWalletBtn.disabled = true;
    try {
      const resp = await detected.provider.connect();
      const pubkeyObj = (resp && resp.publicKey) || detected.provider.publicKey;
      const pubkey = pubkeyObj ? pubkeyObj.toString() : '';
      if (!isValidPubkey(pubkey)) {
        throw new Error('Connected wallet did not return a valid Solana public key.');
      }
      state.connectedWalletName = detected.name;
      state.connectedWalletPubkey = pubkey;
      els.judgeWalletInput.value = pubkey;
      if (!els.memberWalletInput.value.trim()) {
        els.memberWalletInput.value = pubkey;
      }
      showNotice(
        els.walletStatus,
        `Connected ${detected.name} (read-only address): ${pubkey}`,
        'positive'
      );
    } catch (err) {
      showNotice(
        els.walletStatus,
        err && err.message ? err.message : 'Wallet connection was cancelled.',
        'warning'
      );
    } finally {
      els.connectWalletBtn.disabled = false;
    }
  }

  /* -----------------------------------------------------------------------
   * Per-Session Devnet Demo Vault
   * --------------------------------------------------------------------- */
  function stopDemoPolling() {
    if (state.demoPollTimer) {
      clearTimeout(state.demoPollTimer);
      state.demoPollTimer = null;
    }
  }

  function renderDemoSession(session) {
    state.demoSession = session;
    els.demoSessionBox.hidden = false;
    els.demoStageText.textContent = session.ready
      ? 'READY_FOR_JUDGE'
      : session.stage || 'SESSION_CREATED';

    if (session.multisigPda) {
      els.demoMultisigText.innerHTML = `<a href="${escapeHtml(
        explorerAddressUrl(session.multisigPda, 'devnet')
      )}" target="_blank" rel="noopener noreferrer">${escapeHtml(shortAddr(session.multisigPda))}</a>`;
    } else {
      els.demoMultisigText.textContent = 'Provisioning…';
    }

    // Stage progress pills
    const currentIdx = PROVISION_STAGES.indexOf(session.stage);
    const failed = session.stage === 'FAILED';
    els.demoStagePills.innerHTML = PROVISION_STAGES.map((stage, idx) => {
      let cls = 'stage-pill';
      if (failed && idx === Math.max(0, currentIdx)) {
        cls += ' failed';
      } else if (session.ready || (currentIdx >= 0 && idx < currentIdx)) {
        cls += ' done';
      } else if (idx === currentIdx) {
        cls += ' active';
      }
      return `<span class="${cls}">${escapeHtml(stage)}</span>`;
    }).join('');

    if (session.stage === 'FAILED' && session.errorMessage) {
      showNotice(els.demoError, `Provisioning failed: ${session.errorMessage}`, 'error');
    } else {
      showNotice(els.demoError, null);
    }

    // Proposals list
    const proposals = Array.isArray(session.proposals) ? session.proposals : [];
    if (!session.ready || proposals.length === 0) {
      els.demoProposalsContainer.innerHTML = session.stage === 'FAILED'
        ? ''
        : '<div class="notice">Waiting for Devnet Squads multisig, vault funding, and confirmed first votes before marking session ready…</div>';
      return;
    }

    els.demoProposalsContainer.innerHTML = proposals
      .map((p) => {
        const isSelected =
          state.activeProposal &&
          state.activeProposal.multisigPda === session.multisigPda &&
          String(state.activeProposal.transactionIndex) === String(p.transactionIndex);
        const recBadge =
          p.recommendedAction === 'REJECT'
            ? '<span class="badge badge-critical">Demo Scenario: Reject</span>'
            : '<span class="badge badge-positive">Demo Scenario: Approve + Execute</span>';

        return `
          <div class="proposal-item ${isSelected ? 'selected' : ''}">
            <div class="proposal-meta">
              <span class="proposal-title">#${escapeHtml(p.transactionIndex)} · ${escapeHtml(p.title)}</span>
              <span class="hint" style="margin:0;">
                <code>${escapeHtml(p.label)}</code> · Devnet Demo Asset · Proposal PDA:
                <a href="${escapeHtml(explorerAddressUrl(p.proposalPda, 'devnet'))}" target="_blank" rel="noopener noreferrer">${escapeHtml(shortAddr(p.proposalPda))}</a>
              </span>
              <div style="margin-top:4px;">${recBadge}</div>
            </div>
            <button
              type="button"
              class="btn btn-primary btn-sm"
              data-demo-proposal-index="${escapeHtml(p.transactionIndex)}"
            >Show QR &amp; Poll</button>
          </div>
        `;
      })
      .join('');

    els.demoProposalsContainer
      .querySelectorAll('[data-demo-proposal-index]')
      .forEach((btn) => {
        btn.addEventListener('click', () => {
          const idx = btn.getAttribute('data-demo-proposal-index');
          const found = proposals.find((item) => String(item.transactionIndex) === String(idx));
          if (!found || !session.multisigPda) return;
          selectProposal({
            multisigPda: session.multisigPda,
            transactionIndex: String(found.transactionIndex),
            cluster: 'devnet',
            memberWallet: session.judgeWallet || els.judgeWalletInput.value.trim() || null,
            qrUri: found.qrUri || buildCanonicalProposalUri(session.multisigPda, found.transactionIndex, 'devnet'),
            label: found.title,
          });
          renderDemoSession(session);
        });
      });
  }

  async function pollDemoSessionStatus(sessionId) {
    stopDemoPolling();
    try {
      const session = await apiFetch(`/v1/demo/status/${encodeURIComponent(sessionId)}`, {
        method: 'GET',
      });
      renderDemoSession(session);
      if (session.ready && session.multisigPda && session.proposals && session.proposals.length > 0) {
        if (!state.activeProposal) {
          const first = session.proposals[0];
          selectProposal({
            multisigPda: session.multisigPda,
            transactionIndex: String(first.transactionIndex),
            cluster: 'devnet',
            memberWallet: session.judgeWallet,
            qrUri: first.qrUri || buildCanonicalProposalUri(session.multisigPda, first.transactionIndex, 'devnet'),
            label: first.title,
          });
          renderDemoSession(session);
        }
        return;
      }
      if (session.stage !== 'FAILED') {
        state.demoPollTimer = setTimeout(() => pollDemoSessionStatus(sessionId), DEMO_POLL_INTERVAL_MS);
      }
    } catch (err) {
      showNotice(els.demoError, err.message || 'Failed to poll demo session status.', 'error');
    }
  }

  async function handleStartDemoSession() {
    const judgeWallet = els.judgeWalletInput.value.trim();
    if (!isValidPubkey(judgeWallet)) {
      showNotice(
        els.demoError,
        'Enter a valid Base58 Solana public key (32–44 characters) for the Judge / Reviewer wallet.',
        'error'
      );
      return;
    }

    stopDemoPolling();
    showNotice(els.demoError, null);
    els.startDemoBtn.disabled = true;
    els.startDemoBtn.textContent = 'Provisioning Devnet Vault…';

    try {
      const session = await apiFetch('/v1/demo/session', {
        method: 'POST',
        body: JSON.stringify({
          judgeWallet,
          cluster: 'devnet',
        }),
      });
      renderDemoSession(session);

      if (session.ready && session.multisigPda && session.proposals && session.proposals.length > 0) {
        const first = session.proposals[0];
        selectProposal({
          multisigPda: session.multisigPda,
          transactionIndex: String(first.transactionIndex),
          cluster: 'devnet',
          memberWallet: session.judgeWallet,
          qrUri: first.qrUri || buildCanonicalProposalUri(session.multisigPda, first.transactionIndex, 'devnet'),
          label: first.title,
        });
        renderDemoSession(session);
      } else if (session.stage !== 'FAILED' && session.sessionId) {
        state.demoPollTimer = setTimeout(
          () => pollDemoSessionStatus(session.sessionId),
          DEMO_POLL_INTERVAL_MS
        );
      }
    } catch (err) {
      showNotice(els.demoError, err.message || 'Unable to start Devnet Demo Session.', 'error');
    } finally {
      els.startDemoBtn.disabled = false;
      els.startDemoBtn.textContent = 'Start Devnet Demo Session';
    }
  }

  /* -----------------------------------------------------------------------
   * QR Code Rendering & Proposal Selection
   * --------------------------------------------------------------------- */
  function stopProposalPolling() {
    if (state.proposalPollTimer) {
      clearTimeout(state.proposalPollTimer);
      state.proposalPollTimer = null;
    }
  }

  function selectProposal(proposal) {
    const cluster = proposal.cluster === 'mainnet-beta' ? 'mainnet-beta' : 'devnet';
    const uri =
      proposal.qrUri ||
      buildCanonicalProposalUri(proposal.multisigPda, proposal.transactionIndex, cluster);

    state.activeProposal = {
      multisigPda: proposal.multisigPda,
      transactionIndex: String(proposal.transactionIndex),
      cluster,
      memberWallet: proposal.memberWallet || null,
      qrUri: uri,
      label: proposal.label || null,
    };

    // Keep manual inputs synchronized
    els.multisigInput.value = proposal.multisigPda;
    els.txIndexInput.value = String(proposal.transactionIndex);
    els.clusterSelect.value = cluster;
    if (proposal.memberWallet) {
      els.memberWalletInput.value = proposal.memberWallet;
    }

    // Render self-contained pure SVG QR code
    try {
      const svg = window.GatolanaQr.renderQrSvg(uri, {
        margin: 4,
        dark: '#111827',
        light: '#FFFFFF',
        label: `Squads v4 proposal ${proposal.transactionIndex} on ${cluster}`,
      });
      state.lastQrSvg = svg;
      els.qrFrame.innerHTML = svg;
    } catch (err) {
      state.lastQrSvg = null;
      els.qrFrame.innerHTML = `<div class="qr-placeholder">${escapeHtml(
        err.message || 'Unable to encode QR payload.'
      )}</div>`;
    }

    els.qrClusterBadge.className =
      cluster === 'devnet' ? 'badge badge-accent' : 'badge badge-warning';
    els.qrClusterBadge.textContent =
      cluster === 'devnet'
        ? `Devnet · Tx #${proposal.transactionIndex}`
        : `Mainnet · Tx #${proposal.transactionIndex}`;

    els.qrUriBox.textContent = uri;
    els.qrUriBox.hidden = false;
    els.qrActions.hidden = false;
    els.explorerMultisigLink.href = explorerAddressUrl(proposal.multisigPda, cluster);

    els.togglePollBtn.disabled = false;
    els.refreshProposalBtn.disabled = false;
    els.proposalEmpty.hidden = true;

    fetchAndRenderProposalStatus();
  }

  function clearActiveProposal() {
    stopProposalPolling();
    state.activeProposal = null;
    state.lastQrSvg = null;
    els.qrClusterBadge.className = 'badge';
    els.qrClusterBadge.textContent = 'No proposal';
    els.qrFrame.innerHTML =
      '<div class="qr-placeholder">Start a Devnet Demo Session or enter a Squads v4 Multisig PDA and Transaction Index to generate a scannable QR code.</div>';
    els.qrUriBox.hidden = true;
    els.qrActions.hidden = true;
    els.togglePollBtn.disabled = true;
    els.refreshProposalBtn.disabled = true;
    els.proposalStatusBody.hidden = true;
    els.proposalStatusBody.innerHTML = '';
    els.proposalEmpty.hidden = false;
    showNotice(els.proposalError, null);
    showNotice(els.manualError, null);
    els.pollMeta.textContent = 'Polls POST /v1/review/proposal while a proposal is selected.';
  }

  function handleManualSubmit(event) {
    event.preventDefault();
    const multisigPda = els.multisigInput.value.trim();
    const txIndexRaw = els.txIndexInput.value.trim();
    const cluster = els.clusterSelect.value === 'mainnet-beta' ? 'mainnet-beta' : 'devnet';
    const memberWallet = els.memberWalletInput.value.trim();

    if (!isValidPubkey(multisigPda)) {
      showNotice(els.manualError, 'Multisig PDA must be a valid Base58 Solana public key.', 'error');
      return;
    }
    if (!UINT64_RE.test(txIndexRaw) || BigInt(txIndexRaw) < 1n) {
      showNotice(els.manualError, 'Transaction index must be a positive unsigned integer.', 'error');
      return;
    }
    if (memberWallet && !isValidPubkey(memberWallet)) {
      showNotice(els.manualError, 'Optional member wallet must be a valid Base58 public key.', 'error');
      return;
    }

    showNotice(els.manualError, null);
    selectProposal({
      multisigPda,
      transactionIndex: txIndexRaw,
      cluster,
      memberWallet: memberWallet || null,
    });
  }

  /* -----------------------------------------------------------------------
   * Live Proposal Status Polling (POST /v1/review/proposal)
   * --------------------------------------------------------------------- */
  function statusBadgeClass(status) {
    switch (status) {
      case 'APPROVED':
      case 'EXECUTED':
        return 'badge badge-positive';
      case 'ACTIVE':
      case 'DRAFT':
        return 'badge badge-accent';
      case 'REJECTED':
      case 'CANCELLED':
        return 'badge badge-critical';
      default:
        return 'badge';
    }
  }

  function severityBadgeClass(severity) {
    switch (severity) {
      case 'CRITICAL':
      case 'HIGH':
        return 'badge badge-critical';
      case 'MEDIUM':
        return 'badge badge-warning';
      case 'LOW':
        return 'badge badge-accent';
      default:
        return 'badge';
    }
  }

  function renderProposalReview(review) {
    const lc = review.lifecycle || {};
    const mp = lc.memberPermissions || {};
    const assetChanges = Array.isArray(review.assetChanges) ? review.assetChanges : [];
    const existingPerms = Array.isArray(review.existingTokenPermissions)
      ? review.existingTokenPermissions
      : [];
    const proposalPerms = Array.isArray(review.proposalPermissionChanges)
      ? review.proposalPermissionChanges
      : [];
    const warnings = Array.isArray(review.warnings) ? review.warnings : [];

    const memberPermSummary = [
      mp.canInitiate ? 'Initiate' : null,
      mp.canVote ? 'Vote' : null,
      mp.canExecute ? 'Execute' : null,
    ]
      .filter(Boolean)
      .join(', ') || 'Read-only / not specified';

    const assetHtml =
      assetChanges.length === 0
        ? '<p class="item-detail">No token or SOL balance changes decoded.</p>'
        : `<ul class="list-clean">${assetChanges
            .map((a) => {
              const usdText =
                typeof a.referenceUsdValue === 'number'
                  ? `${formatUsd(a.referenceUsdValue)}${
                      a.marketReferenceCluster === 'mainnet-beta' && review.cluster === 'devnet'
                        ? ' (Mainnet ref)'
                        : ''
                    }`
                  : escapeHtml(a.priceUnavailableReason || PRICE_UNAVAILABLE_MSG);

              const labelTags = [
                `<span class="badge">${escapeHtml(a.direction)}</span>`,
                a.isDevnetDemoAsset
                  ? '<span class="badge badge-warning">Devnet demo asset</span>'
                  : '',
              ]
                .filter(Boolean)
                .join(' ');

              return `
                <li class="list-item">
                  <div class="list-item-header">
                    <strong>${escapeHtml(a.requestedAmountUi)} ${escapeHtml(a.symbol || shortAddr(a.mint))}</strong>
                    <div>${labelTags}</div>
                  </div>
                  <p class="item-detail">
                    Requested: <strong>${escapeHtml(a.requestedAmountUi)}</strong> ·
                    Min received: <strong>${escapeHtml(a.minimumReceivedUi ?? 'N/A')}</strong> ·
                    Simulated: <strong>${escapeHtml(a.simulatedReceivedUi ?? 'Unavailable')}</strong> ·
                    CoinGecko ref: <strong>${usdText}</strong> ·
                    Confirmed: <strong>${escapeHtml(a.confirmedReceivedUi ?? 'Pending')}</strong>
                  </p>
                  ${
                    a.destinationAccount
                      ? `<p class="item-detail mono">Destination: ${escapeHtml(a.destinationAccount)}</p>`
                      : ''
                  }
                </li>
              `;
            })
            .join('')}</ul>`;

    const renderPermList = (items, emptyText) => {
      if (items.length === 0) {
        return `<p class="item-detail">${escapeHtml(emptyText)}</p>`;
      }
      return `<ul class="list-clean">${items
        .map((p) => {
          const extInfo =
            p.extensionTag != null
              ? ` · Token-2022 ExtensionType=${escapeHtml(p.extensionTag)}`
              : '';
          const feeInfo =
            p.transferFeeBps != null
              ? ` · Fee=${(p.transferFeeBps / 100).toFixed(2)}%`
              : '';
          return `
            <li class="list-item">
              <div class="list-item-header">
                <strong>${escapeHtml(p.title)}</strong>
                <span class="${severityBadgeClass(p.severity)}">${escapeHtml(p.severity)}</span>
              </div>
              <p class="item-detail">${escapeHtml(p.detail)}${extInfo}${feeInfo}</p>
            </li>
          `;
        })
        .join('')}</ul>`;
    };

    const warningsHtml =
      warnings.length > 0
        ? `<div class="notice notice-warning">${warnings
            .map((w) => `<div>• ${escapeHtml(w)}</div>`)
            .join('')}</div>`
        : '';

    els.proposalStatusBody.innerHTML = `
      <div class="list-item-header" style="margin-bottom:8px;">
        <div>
          <strong style="font-size:15px;">${escapeHtml(review.headline || 'Squads v4 Proposal')}</strong>
          <div class="item-detail">${escapeHtml(review.summary || '')}</div>
        </div>
        <div class="btn-row">
          <span class="${statusBadgeClass(lc.proposalStatus)}">${escapeHtml(lc.proposalStatus || 'UNKNOWN')}</span>
          <span class="badge">${escapeHtml(review.category || 'UNKNOWN')}</span>
        </div>
      </div>

      <div class="kv-grid">
        <div class="metric-box">
          <div class="metric-label">Votes (Approve / Reject / Cancel)</div>
          <div class="metric-value">${escapeHtml(lc.approvalsCount ?? 0)} / ${escapeHtml(
            lc.threshold ?? '?'
          )} approved · ${escapeHtml(lc.rejectionsCount ?? 0)} rejected · ${escapeHtml(
      lc.cancellationsCount ?? 0
    )} cancelled</div>
        </div>
        <div class="metric-box">
          <div class="metric-label">Execution State</div>
          <div class="metric-value">${escapeHtml(lc.executionState || 'UNKNOWN')}${
            lc.isStale ? ' · STALE' : ''
          }${lc.timeLockSeconds ? ` · Timelock ${escapeHtml(lc.timeLockSeconds)}s` : ''}</div>
        </div>
        <div class="metric-box">
          <div class="metric-label">Proposal PDA</div>
          <div class="metric-value mono">
            <a href="${escapeHtml(
              explorerAddressUrl(review.proposalPda, review.cluster)
            )}" target="_blank" rel="noopener noreferrer">${escapeHtml(shortAddr(review.proposalPda))}</a>
          </div>
        </div>
        <div class="metric-box">
          <div class="metric-label">Member Permissions</div>
          <div class="metric-value">${escapeHtml(memberPermSummary)}</div>
        </div>
      </div>

      ${warningsHtml}

      <div class="section-heading">Asset Changes</div>
      ${assetHtml}

      <div class="section-heading">Changes in This Proposal (Proposal Permissions)</div>
      ${renderPermList(proposalPerms, 'No new delegates or authority changes decoded in this proposal.')}

      <div class="section-heading">Existing Token Permissions (On-Chain Mint)</div>
      ${renderPermList(existingPerms, 'No elevated SPL or Token-2022 mint permissions detected.')}
    `;
    els.proposalStatusBody.hidden = false;
  }

  async function fetchAndRenderProposalStatus() {
    if (!state.activeProposal || state.proposalPollInFlight) return;
    stopProposalPolling();
    state.proposalPollInFlight = true;
    els.refreshProposalBtn.disabled = true;

    const target = state.activeProposal;
    try {
      const payload = {
        multisigPda: target.multisigPda,
        transactionIndex: String(target.transactionIndex),
        cluster: target.cluster,
      };
      if (target.memberWallet) {
        payload.memberWallet = target.memberWallet;
      }

      const data = await apiFetch('/v1/review/proposal', {
        method: 'POST',
        body: JSON.stringify(payload),
      });

      if (
        !state.activeProposal ||
        state.activeProposal.multisigPda !== target.multisigPda ||
        state.activeProposal.transactionIndex !== target.transactionIndex
      ) {
        return;
      }

      showNotice(els.proposalError, null);
      renderProposalReview(data.review);
      els.pollMeta.textContent = `Last updated ${new Date().toLocaleTimeString()} · ${
        state.autoPoll ? 'Auto-polling every 6s' : 'Auto-poll paused'
      }`;
    } catch (err) {
      showNotice(
        els.proposalError,
        `Proposal status lookup failed: ${err.message}. You can still scan the QR on Android to decode directly from Solana RPC.`,
        'warning'
      );
      els.pollMeta.textContent = `Last attempt ${new Date().toLocaleTimeString()} (retry available)`;
    } finally {
      state.proposalPollInFlight = false;
      els.refreshProposalBtn.disabled = !state.activeProposal;
      if (state.activeProposal && state.autoPoll) {
        state.proposalPollTimer = setTimeout(fetchAndRenderProposalStatus, POLL_INTERVAL_MS);
      }
    }
  }

  /* -----------------------------------------------------------------------
   * CoinGecko Mainnet Token Preview Widget
   * --------------------------------------------------------------------- */
  function renderTokenPreview(review) {
    const mq = review.marketQuality;
    const priceDisplay =
      typeof mq.referencePriceUsd === 'number' && Number.isFinite(mq.referencePriceUsd)
        ? formatUsd(mq.referencePriceUsd)
        : escapeHtml(mq.priceStatusMessage || PRICE_UNAVAILABLE_MSG);

    const priceIsMissing = !(
      typeof mq.referencePriceUsd === 'number' && Number.isFinite(mq.referencePriceUsd)
    );

    const top10Display =
      typeof mq.top10HolderSharePct === 'number' && Number.isFinite(mq.top10HolderSharePct)
        ? `${mq.top10HolderSharePct.toFixed(2)}%`
        : mq.dataTier === 'pro'
        ? 'Unavailable'
        : 'Pro tier only';

    const poolAgeDisplay =
      typeof mq.poolAgeDays === 'number' && Number.isFinite(mq.poolAgeDays)
        ? `${mq.poolAgeDays.toFixed(1)} days`
        : 'Unavailable';

    const perms = Array.isArray(review.existingTokenPermissions)
      ? review.existingTokenPermissions
      : [];

    const permsHtml =
      perms.length > 0
        ? `<div class="section-heading">Existing On-Chain Mint Permissions (${escapeHtml(
            review.tokenProgram || 'unknown'
          )})</div>
           <ul class="list-clean">${perms
             .map(
               (p) => `<li class="list-item">
                 <div class="list-item-header">
                   <strong>${escapeHtml(p.title)}</strong>
                   <span class="${severityBadgeClass(p.severity)}">${escapeHtml(p.severity)}</span>
                 </div>
                 <p class="item-detail">${escapeHtml(p.detail)}</p>
               </li>`
             )
             .join('')}</ul>`
        : `<p class="hint">On-chain mint program: <code>${escapeHtml(
            review.tokenProgram || 'unknown'
          )}</code> · No elevated mint permissions flagged.</p>`;

    const attr = review.attribution || mq.attribution;
    if (attr && attr.url) {
      els.marketAttributionLink.href = attr.url;
      els.marketAttributionLink.textContent = attr.text || 'Data provided by CoinGecko';
    }

    els.tokenResult.innerHTML = `
      <div class="list-item-header" style="margin-top:10px;">
        <div>
          <strong>${escapeHtml(mq.name || mq.symbol || shortAddr(review.mint))}</strong>
          ${mq.symbol ? `<span class="badge" style="margin-left:6px;">${escapeHtml(mq.symbol)}</span>` : ''}
        </div>
        <span class="badge">${escapeHtml(mq.dataTier === 'pro' ? 'CoinGecko Pro' : 'CoinGecko Keyless')}</span>
      </div>

      <div class="kv-grid">
        <div class="metric-box">
          <div class="metric-label">Reference Price (Mainnet USD)</div>
          <div class="metric-value" style="${priceIsMissing ? 'color:var(--warning);font-size:12.5px;' : ''}">${priceDisplay}</div>
        </div>
        <div class="metric-box">
          <div class="metric-label">24h Price Change</div>
          <div class="metric-value">${escapeHtml(formatPct(mq.priceChange24hPct))}</div>
        </div>
        <div class="metric-box">
          <div class="metric-label">Largest Pool Liquidity</div>
          <div class="metric-value">${escapeHtml(formatCompactUsd(mq.largestPoolLiquidityUsd))}</div>
        </div>
        <div class="metric-box">
          <div class="metric-label">24h Volume</div>
          <div class="metric-value">${escapeHtml(formatCompactUsd(mq.volume24hUsd))}</div>
        </div>
        <div class="metric-box">
          <div class="metric-label">Pool Age</div>
          <div class="metric-value">${escapeHtml(poolAgeDisplay)}</div>
        </div>
        <div class="metric-box">
          <div class="metric-label">Top 10 Holder Share</div>
          <div class="metric-value">${escapeHtml(top10Display)}</div>
        </div>
      </div>

      ${permsHtml}
    `;
    els.tokenResult.hidden = false;
  }

  async function inspectMainnetToken(mint) {
    const cleaned = String(mint || '').trim();
    if (!isValidPubkey(cleaned)) {
      showNotice(els.tokenError, 'Enter a valid Solana Mainnet mint address (Base58).', 'error');
      return;
    }

    showNotice(els.tokenError, null);
    els.tokenLookupBtn.disabled = true;
    els.tokenLookupBtn.textContent = 'Loading…';

    try {
      const review = await apiFetch(
        `/v1/review/token/${encodeURIComponent(cleaned)}?cluster=mainnet-beta`,
        { method: 'GET' }
      );
      renderTokenPreview(review);
    } catch (primaryErr) {
      // Fallback to market-only endpoint if RPC token inspection is temporarily degraded
      try {
        const marketResp = await apiFetch(
          `/v1/market/tokens?mints=${encodeURIComponent(cleaned)}`,
          { method: 'GET' }
        );
        const mq = marketResp.tokens && marketResp.tokens[cleaned];
        if (!mq) throw primaryErr;
        renderTokenPreview({
          mint: cleaned,
          cluster: 'mainnet-beta',
          tokenProgram: 'unknown',
          existingTokenPermissions: [],
          marketQuality: mq,
          attribution: marketResp.attribution,
        });
      } catch (fallbackErr) {
        els.tokenResult.hidden = true;
        showNotice(
          els.tokenError,
          fallbackErr.message || 'Unable to load CoinGecko market quality for this mint.',
          'error'
        );
      }
    } finally {
      els.tokenLookupBtn.disabled = false;
      els.tokenLookupBtn.textContent = 'Inspect Token';
    }
  }

  /* -----------------------------------------------------------------------
   * Copy / Download & Event Listeners
   * --------------------------------------------------------------------- */
  async function handleCopyUri() {
    if (!state.activeProposal) return;
    const uri = state.activeProposal.qrUri;
    try {
      await navigator.clipboard.writeText(uri);
      els.copyUriBtn.textContent = 'Copied';
      setTimeout(() => {
        els.copyUriBtn.textContent = 'Copy URI';
      }, 1500);
    } catch {
      window.prompt('Copy Gatolana Proposal URI:', uri);
    }
  }

  function handleDownloadSvg() {
    if (!state.activeProposal || !state.lastQrSvg) return;
    const blob = new Blob([state.lastQrSvg], { type: 'image/svg+xml;charset=utf-8' });
    const url = URL.createObjectURL(blob);
    const link = document.createElement('a');
    link.href = url;
    link.download = `gatolana-proposal-${state.activeProposal.transactionIndex}.svg`;
    document.body.appendChild(link);
    link.click();
    link.remove();
    setTimeout(() => URL.revokeObjectURL(url), 1000);
  }

  function init() {
    els.workerBaseInput.value = state.workerBaseUrl;

    els.workerConnectBtn.addEventListener('click', () => {
      const next = els.workerBaseInput.value.trim().replace(/\/+$/, '');
      if (next && /^https?:\/\//i.test(next)) {
        state.workerBaseUrl = next;
      }
      checkWorkerHealth();
    });

    els.connectWalletBtn.addEventListener('click', handleConnectWallet);
    els.startDemoBtn.addEventListener('click', handleStartDemoSession);
    els.manualForm.addEventListener('submit', handleManualSubmit);
    els.clearProposalBtn.addEventListener('click', clearActiveProposal);
    els.copyUriBtn.addEventListener('click', handleCopyUri);
    els.downloadSvgBtn.addEventListener('click', handleDownloadSvg);

    els.refreshProposalBtn.addEventListener('click', () => {
      fetchAndRenderProposalStatus();
    });

    els.togglePollBtn.addEventListener('click', () => {
      state.autoPoll = !state.autoPoll;
      els.togglePollBtn.textContent = state.autoPoll ? 'Auto-poll: On' : 'Auto-poll: Off';
      if (state.autoPoll && state.activeProposal) {
        fetchAndRenderProposalStatus();
      } else {
        stopProposalPolling();
      }
    });

    els.tokenPreviewForm.addEventListener('submit', (e) => {
      e.preventDefault();
      inspectMainnetToken(els.tokenMintInput.value);
    });

    document.querySelectorAll('[data-mint]').forEach((chip) => {
      chip.addEventListener('click', () => {
        const mint = chip.getAttribute('data-mint');
        if (!mint) return;
        els.tokenMintInput.value = mint;
        inspectMainnetToken(mint);
      });
    });

    // Support direct query prefill: /?multisig=...&index=...&cluster=devnet (or &tx=...)
    const params = new URLSearchParams(window.location.search);
    const qMultisig = params.get('multisig');
    const qIndex = params.get('index') || params.get('tx') || params.get('transactionIndex');
    const qCluster = params.get('cluster') === 'mainnet-beta' ? 'mainnet-beta' : 'devnet';
    const qMember = params.get('member') || params.get('wallet');

    if (qMultisig && qIndex && isValidPubkey(qMultisig) && UINT64_RE.test(qIndex)) {
      selectProposal({
        multisigPda: qMultisig,
        transactionIndex: qIndex,
        cluster: qCluster,
        memberWallet: qMember && isValidPubkey(qMember) ? qMember : null,
      });
    }

    checkWorkerHealth();
    // Load default SOL Mainnet preview cleanly if running on http/https
    if (window.location.protocol === 'http:' || window.location.protocol === 'https:') {
      inspectMainnetToken(els.tokenMintInput.value);
    }
  }

  init();
})();
