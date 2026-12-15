package app.gatolana.mobile.browser

import kotlinx.serialization.json.JsonPrimitive

/**
 * Generates the minimal, spec-compliant Wallet Standard + `window.solana` / `window.gatolana`
 * JavaScript provider injected into the hardened WebView.
 *
 * All privileged actions route strictly through `window.__gatolanaNative.postMessage(...)`
 * and resolve asynchronously via `window.__gatolanaOnNativeResponse(...)`.
 */
object SolanaProviderJs {

    const val NATIVE_BRIDGE_NAME = "__gatolanaNative"
    const val RESPONSE_CALLBACK_FN = "__gatolanaOnNativeResponse"
    const val PROVIDER_READY_FLAG = "__gatolanaProviderInjected"
    const val ROUTE_CHECK_METHOD = "__gatolana_route_check"
    const val ROUTE_OBSERVER_READY_FLAG = "__gatolanaRouteObserverInjected"

    val SPA_OBSERVER_HOSTS: List<String> = listOf(
        "pump.fun",
        "solscan.io",
        "jup.ag",
        "dexscreener.com",
        "birdeye.so",
        "geckoterminal.com",
        "gmgn.ai",
        "raydium.io",
        "rugcheck.xyz",
        "explorer.solana.com",
        "axiom.trade",
        "photon-sol.tinyastro.io",
        "solana.fm",
        "solanabeach.io",
        "meteora.ag",
        "orca.so",
        "bullx.io",
        "letsbonk.fun",
    )

    private fun escapeJsStringLiteral(value: String): String =
        JsonPrimitive(value).toString()
            .replace("\u2028", "\\u2028")
            .replace("\u2029", "\\u2029")

    fun buildInjectionScript(
        initialPublicKeyBase58: String? = null,
        initialChain: String = "solana:devnet",
    ): String {
        val quotedPubkey = if (initialPublicKeyBase58.isNullOrBlank()) {
            "null"
        } else {
            escapeJsStringLiteral(initialPublicKeyBase58)
        }
        val quotedChain = escapeJsStringLiteral(initialChain)
        val quotedObserverHosts = SPA_OBSERVER_HOSTS.joinToString(
            prefix = "[",
            postfix = "]",
            separator = ",",
        ) { escapeJsStringLiteral(it) }

        return """
            (function () {
              'use strict';
              try {
              // Never inject into subframes/iframes (e.g., Cloudflare Turnstile or embedded widgets).
              try {
                if (window.top && window.top !== window) {
                  return;
                }
              } catch (_) {
                return;
              }

              // Strictly scope provider & observer to top-level HTTPS non-challenge documents.
              var locProto = '';
              var locPath = '';
              try {
                locProto = window.location && window.location.protocol ? String(window.location.protocol).toLowerCase() : '';
                locPath = window.location && window.location.pathname ? String(window.location.pathname).toLowerCase() : '';
              } catch (_) {}
              if (locProto !== 'https:') {
                return;
              }
              if (locPath.indexOf('/cdn-cgi/') === 0) {
                return;
              }

              var NATIVE_NAME = '$NATIVE_BRIDGE_NAME';
              var SPA_OBSERVER_HOSTS = $quotedObserverHosts;
              var ROUTED_QUERY_KEYS = Object.create(null);
              var routedKeyNames = ['mint', 'token', 'address', 'tx', 'signature', 'inputmint', 'outputmint', 'sell', 'buy', 'pair', 'pool'];
              for (var rki = 0; rki < routedKeyNames.length; rki++) {
                ROUTED_QUERY_KEYS[routedKeyNames[rki]] = true;
              }

              function isObservedSolanaHost() {
                try {
                  var host = (window.location && window.location.hostname ? String(window.location.hostname) : '').toLowerCase();
                  if (!host) return false;
                  for (var idx = 0; idx < SPA_OBSERVER_HOSTS.length; idx++) {
                    var allowed = SPA_OBSERVER_HOSTS[idx];
                    if (host === allowed || (host.length > allowed.length && host.slice(-(allowed.length + 1)) === '.' + allowed)) {
                      return true;
                    }
                  }
                } catch (_) {}
                return false;
              }

              function installSpaRouteObserver() {
                try {
                  if (!isObservedSolanaHost()) {
                    return;
                  }
                  if (window['$ROUTE_OBSERVER_READY_FLAG']) {
                    return;
                  }

                  var routeSeq = 0;
                  var lastSentKey = '';
                  var lastSentAt = 0;

                  function resolveHttpUrl(rawUrl, baseUrl) {
                    if (typeof rawUrl !== 'string' || !rawUrl) return null;
                    try {
                      var parsed = new URL(rawUrl, baseUrl || window.location.href);
                      if (parsed.protocol !== 'https:' && parsed.protocol !== 'http:') {
                        return null;
                      }
                      return parsed.href;
                    } catch (_) {
                      return null;
                    }
                  }

                  function normalizePathname(pathname) {
                    if (!pathname || pathname === '/') return '/';
                    var end = pathname.length;
                    while (end > 1 && pathname.charAt(end - 1) === '/') {
                      end--;
                    }
                    return pathname.slice(0, end);
                  }

                  function getPathKey(rawUrl, baseUrl) {
                    if (typeof rawUrl !== 'string' || !rawUrl) return null;
                    try {
                      var parsed = new URL(rawUrl, baseUrl || window.location.href);
                      if (parsed.protocol !== 'https:' && parsed.protocol !== 'http:') {
                        return null;
                      }
                      return parsed.origin + normalizePathname(parsed.pathname);
                    } catch (_) {
                      return null;
                    }
                  }

                  function getRouteKey(rawUrl, baseUrl) {
                    if (typeof rawUrl !== 'string' || !rawUrl) return null;
                    try {
                      var parsed = new URL(rawUrl, baseUrl || window.location.href);
                      if (parsed.protocol !== 'https:' && parsed.protocol !== 'http:') {
                        return null;
                      }
                      return parsed.origin + normalizePathname(parsed.pathname) + parsed.search;
                    } catch (_) {
                      return null;
                    }
                  }

                  function getRoutedQueryFingerprint(rawUrl, baseUrl) {
                    if (typeof rawUrl !== 'string' || !rawUrl) return '';
                    try {
                      var parsed = new URL(rawUrl, baseUrl || window.location.href);
                      if (!parsed.search) return '';
                      var pairs = [];
                      if (parsed.searchParams && typeof parsed.searchParams.forEach === 'function') {
                        parsed.searchParams.forEach(function (val, key) {
                          var lowerKey = String(key || '').toLowerCase();
                          if (ROUTED_QUERY_KEYS[lowerKey] && val) {
                            pairs.push(lowerKey + '=' + String(val));
                          }
                        });
                      }
                      if (pairs.length === 0) return '';
                      pairs.sort();
                      return pairs.join('&');
                    } catch (_) {
                      return '';
                    }
                  }

                  var lastObservedRouteKey = '';
                  try {
                    lastObservedRouteKey = getRouteKey(window.location.href, window.location.href) || '';
                  } catch (_) {}

                  function notifyRouteCandidate(rawUrl, trigger) {
                    try {
                      var bridge = window[NATIVE_NAME];
                      if (!bridge || typeof bridge.postMessage !== 'function') return;
                      var resolved = resolveHttpUrl(rawUrl, window.location.href);
                      if (!resolved) return;
                      var effectiveTrigger = trigger || 'spa';
                      var dedupKey = effectiveTrigger + '|' + resolved;
                      var now = Date.now();
                      if (dedupKey === lastSentKey && (now - lastSentAt) < 250) {
                        return;
                      }
                      lastSentKey = dedupKey;
                      lastSentAt = now;
                      bridge.postMessage(JSON.stringify({
                        id: '__route_' + (++routeSeq),
                        method: '$ROUTE_CHECK_METHOD',
                        params: {
                          url: resolved,
                          trigger: effectiveTrigger
                        }
                      }));
                    } catch (_) {}
                  }

                  // Bubble-phase click listener runs after React/Next.js delegated handlers so
                  // evt.defaultPrevented is accurate and SPA <Link> clicks flow through pushState.
                  try {
                    document.addEventListener('click', function (evt) {
                      try {
                        if (!evt || evt.defaultPrevented) return;
                        if (typeof evt.button === 'number' && evt.button !== 0) return;
                        if (evt.metaKey || evt.ctrlKey || evt.shiftKey || evt.altKey) return;
                        var target = evt.target;
                        var anchor = target && typeof target.closest === 'function'
                          ? target.closest('a[href]')
                          : (target && target.parentElement && typeof target.parentElement.closest === 'function'
                            ? target.parentElement.closest('a[href]')
                            : null);
                        if (!anchor) return;
                        if (typeof anchor.hasAttribute === 'function' && anchor.hasAttribute('download')) return;
                        var href = anchor.getAttribute('href');
                        if (!href || href.charAt(0) === '#') return;
                        var resolved = resolveHttpUrl(href, window.location.href);
                        if (!resolved) return;
                        var curKey = getRouteKey(window.location.href, window.location.href);
                        var nextKey = getRouteKey(resolved, window.location.href);
                        if (curKey && nextKey && nextKey === curKey) {
                          return;
                        }
                        notifyRouteCandidate(resolved, 'click');
                      } catch (_) {}
                    }, false);
                  } catch (_) {}

                  function wrapHistoryMethod(methodName) {
                    try {
                      var orig = history && history[methodName];
                      if (typeof orig !== 'function') return;
                      history[methodName] = function (state, unused, url) {
                        var prevHref = '';
                        try {
                          prevHref = window.location.href;
                        } catch (_) {}
                        var ret = orig.apply(this, arguments);
                        try {
                          var afterHref = '';
                          try {
                            afterHref = window.location.href;
                          } catch (_) {}
                          var candidate = null;
                          if (afterHref && afterHref !== prevHref) {
                            candidate = resolveHttpUrl(afterHref, prevHref);
                          } else if (url !== undefined && url !== null && String(url) !== '') {
                            candidate = resolveHttpUrl(String(url), prevHref);
                          } else {
                            candidate = resolveHttpUrl(afterHref || prevHref, prevHref);
                          }
                          if (candidate) {
                            var prevKey = getRouteKey(prevHref, prevHref);
                            var nextKey = getRouteKey(candidate, prevHref);
                            if (methodName === 'replaceState') {
                              var readyState = '';
                              try {
                                readyState = document && document.readyState ? String(document.readyState) : '';
                              } catch (_) {}
                              if (readyState === 'loading') {
                                if (nextKey) lastObservedRouteKey = nextKey;
                                return ret;
                              }
                              var prevPathKey = getPathKey(prevHref, prevHref);
                              var nextPathKey = getPathKey(candidate, prevHref);
                              var pathChanged = !!(nextPathKey && nextPathKey !== prevPathKey);
                              var routedQueryChanged = false;
                              if (!pathChanged && readyState === 'complete') {
                                var prevQueryFp = getRoutedQueryFingerprint(prevHref, prevHref);
                                var nextQueryFp = getRoutedQueryFingerprint(candidate, prevHref);
                                routedQueryChanged = !!(nextQueryFp && nextQueryFp !== prevQueryFp);
                              }
                              if (nextKey) {
                                lastObservedRouteKey = nextKey;
                              }
                              if (pathChanged || routedQueryChanged) {
                                notifyRouteCandidate(candidate, methodName);
                              }
                            } else if (nextKey && nextKey !== prevKey) {
                              lastObservedRouteKey = nextKey;
                              notifyRouteCandidate(candidate, methodName);
                            }
                          }
                        } catch (_) {}
                        return ret;
                      };
                    } catch (_) {}
                  }

                  wrapHistoryMethod('pushState');
                  wrapHistoryMethod('replaceState');

                  try {
                    window.addEventListener('popstate', function () {
                      try {
                        var href = window.location.href;
                        var nextKey = getRouteKey(href, href);
                        if (!nextKey || nextKey === lastObservedRouteKey) {
                          return;
                        }
                        lastObservedRouteKey = nextKey;
                        notifyRouteCandidate(href, 'popstate');
                      } catch (_) {}
                    });
                  } catch (_) {}

                  try {
                    Object.defineProperty(window, '$ROUTE_OBSERVER_READY_FLAG', {
                      value: true,
                      writable: false,
                      configurable: false
                    });
                  } catch (_) {
                    try { window['$ROUTE_OBSERVER_READY_FLAG'] = true; } catch (_) {}
                  }
                } catch (_) {}
              }

              try {
                installSpaRouteObserver();
              } catch (_) {}

              if (window['$PROVIDER_READY_FLAG']) {
                return;
              }

              var INITIAL_PUBKEY = $quotedPubkey;
              var ACTIVE_CHAIN = $quotedChain;
              var BASE58_ALPHABET = '123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz';
              var BASE58_MAP = Object.create(null);
              for (var i = 0; i < BASE58_ALPHABET.length; i++) {
                BASE58_MAP[BASE58_ALPHABET.charAt(i)] = i;
              }

              var nextRequestId = 1;
              var pending = new Map();

              function encodeBase64(bytes) {
                var arr = toUint8Array(bytes);
                if (arr.length === 0) return '';
                var binary = '';
                var chunk = 0x8000;
                for (var idx = 0; idx < arr.length; idx += chunk) {
                  var slice = arr.subarray(idx, idx + chunk);
                  binary += String.fromCharCode.apply(null, slice);
                }
                return btoa(binary);
              }

              function decodeBase64(b64) {
                var raw = String(b64 || '');
                if (!raw) return new Uint8Array(0);
                var binary = atob(raw);
                var out = new Uint8Array(binary.length);
                for (var idx = 0; idx < binary.length; idx++) {
                  out[idx] = binary.charCodeAt(idx);
                }
                return out;
              }

              function decodeBase58(str) {
                var input = String(str || '');
                if (input.length === 0) return new Uint8Array(0);
                var zeros = 0;
                while (zeros < input.length && input.charAt(zeros) === '1') {
                  zeros++;
                }
                var bytes = [];
                for (var i = zeros; i < input.length; i++) {
                  var value = BASE58_MAP[input.charAt(i)];
                  if (value === undefined) {
                    throw new Error('Invalid Base58 character');
                  }
                  var carry = value;
                  for (var j = 0; j < bytes.length; j++) {
                    carry += bytes[j] * 58;
                    bytes[j] = carry & 0xff;
                    carry >>= 8;
                  }
                  while (carry > 0) {
                    bytes.push(carry & 0xff);
                    carry >>= 8;
                  }
                }
                var out = new Uint8Array(zeros + bytes.length);
                for (var k = 0; k < bytes.length; k++) {
                  out[zeros + k] = bytes[bytes.length - 1 - k];
                }
                return out;
              }

              function toUint8Array(input) {
                if (!input) return new Uint8Array(0);
                if (input instanceof Uint8Array) return input;
                if (ArrayBuffer.isView(input)) {
                  return new Uint8Array(input.buffer, input.byteOffset, input.byteLength);
                }
                if (input instanceof ArrayBuffer) {
                  return new Uint8Array(input);
                }
                if (typeof input.serialize === 'function') {
                  var serialized = input.serialize({ requireAllSignatures: false, verifySignatures: false });
                  return toUint8Array(serialized);
                }
                if (typeof input.toBytes === 'function') {
                  return toUint8Array(input.toBytes());
                }
                if (Array.isArray(input)) {
                  return new Uint8Array(input);
                }
                if (typeof input === 'string') {
                  return new TextEncoder().encode(input);
                }
                throw new Error('Unsupported binary payload');
              }

              function createPublicKeyWrapper(base58) {
                var rawBytes = decodeBase58(base58);
                return {
                  toBase58: function () { return base58; },
                  toString: function () { return base58; },
                  toJSON: function () { return base58; },
                  toBytes: function () { return new Uint8Array(rawBytes); },
                  toBuffer: function () { return new Uint8Array(rawBytes); },
                  equals: function (other) {
                    return !!other && String(other.toString()) === base58;
                  }
                };
              }

              function wrapSignedTransaction(inputTx, signedBytes) {
                if (inputTx instanceof Uint8Array) {
                  return signedBytes;
                }
                try {
                  if (inputTx && inputTx.constructor) {
                    if (typeof inputTx.constructor.deserialize === 'function') {
                      return inputTx.constructor.deserialize(signedBytes);
                    }
                    if (typeof inputTx.constructor.from === 'function') {
                      return inputTx.constructor.from(signedBytes);
                    }
                  }
                } catch (_) {}
                return {
                  serialize: function () { return signedBytes; },
                  toBytes: function () { return signedBytes; },
                  raw: signedBytes
                };
              }

              function makeError(code, message) {
                var err = new Error(message || 'Wallet request failed');
                err.code = typeof code === 'number' ? code : -32603;
                return err;
              }

              function runSequential(items, worker) {
                var results = [];
                var chain = Promise.resolve();
                for (var idx = 0; idx < items.length; idx++) {
                  (function (item) {
                    chain = chain.then(function () {
                      return worker(item);
                    }).then(function (res) {
                      results.push(res);
                    });
                  })(items[idx]);
                }
                return chain.then(function () { return results; });
              }

              try {
                Object.defineProperty(window, '$RESPONSE_CALLBACK_FN', {
                  value: function (response) {
                    try {
                      if (!response || !response.id) return;
                      var entry = pending.get(String(response.id));
                      if (!entry) return;
                      pending.delete(String(response.id));
                      if (response.error) {
                        entry.reject(makeError(response.error.code, response.error.message));
                      } else {
                        entry.resolve(response.result || {});
                      }
                    } catch (_) {}
                  },
                  writable: false,
                  configurable: false
                });
              } catch (_) {}

              function callNative(method, params) {
                var bridge = window[NATIVE_NAME];
                if (!bridge || typeof bridge.postMessage !== 'function') {
                  return Promise.reject(makeError(-32603, 'Native wallet bridge unavailable'));
                }
                var id = String(nextRequestId++);
                return new Promise(function (resolve, reject) {
                  pending.set(id, { resolve: resolve, reject: reject });
                  try {
                    bridge.postMessage(JSON.stringify({
                      id: id,
                      method: method,
                      params: params || {}
                    }));
                  } catch (err) {
                    pending.delete(id);
                    reject(makeError(-32603, err && err.message ? err.message : 'Bridge call failed'));
                  }
                });
              }

              var listeners = Object.create(null);
              function emit(eventName, payload) {
                var list = listeners[eventName];
                if (!list || list.length === 0) return;
                list.slice().forEach(function (fn) {
                  try { fn(payload); } catch (_) {}
                });
              }

              var EMPTY_ACCOUNTS = Object.freeze([]);
              var STANDARD_FEATURES = Object.freeze([
                'solana:signMessage',
                'solana:signTransaction',
                'solana:signAndSendTransaction',
                'solana:signIn'
              ]);
              var STANDARD_WALLET_CHAINS = Object.freeze(
                [ACTIVE_CHAIN, 'solana:mainnet', 'solana:devnet'].filter(function (c, i, a) {
                  return typeof c === 'string' && c.length > 0 && a.indexOf(c) === i;
                })
              );

              function buildStandardAccounts(pubkey) {
                if (!pubkey) return EMPTY_ACCOUNTS;
                var account = Object.freeze({
                  address: pubkey.toBase58(),
                  publicKey: pubkey.toBytes(),
                  chains: STANDARD_WALLET_CHAINS,
                  features: STANDARD_FEATURES
                });
                return Object.freeze([account]);
              }

              var currentPubkey = null;
              var connected = false;
              if (INITIAL_PUBKEY) {
                try {
                  currentPubkey = createPublicKeyWrapper(INITIAL_PUBKEY);
                  connected = true;
                } catch (_) {
                  currentPubkey = null;
                  connected = false;
                }
              }
              var cachedStandardAccounts = buildStandardAccounts(currentPubkey);

              function currentAccounts() {
                return cachedStandardAccounts;
              }

              function setConnectedAddress(base58) {
                if (base58) {
                  currentPubkey = createPublicKeyWrapper(base58);
                  connected = true;
                  cachedStandardAccounts = buildStandardAccounts(currentPubkey);
                  emit('connect', currentPubkey);
                  emit('accountChanged', currentPubkey);
                  notifyStandardChange();
                } else {
                  currentPubkey = null;
                  connected = false;
                  cachedStandardAccounts = EMPTY_ACCOUNTS;
                  emit('disconnect', undefined);
                  notifyStandardChange();
                }
              }

              var provider = {
                isGatolana: true,
                isPhantom: false,
                get publicKey() {
                  return currentPubkey;
                },
                get isConnected() {
                  return connected;
                },
                on: function (eventName, listener) {
                  if (typeof listener !== 'function') return provider;
                  if (!listeners[eventName]) listeners[eventName] = [];
                  listeners[eventName].push(listener);
                  return provider;
                },
                off: function (eventName, listener) {
                  var list = listeners[eventName];
                  if (!list) return provider;
                  listeners[eventName] = list.filter(function (fn) { return fn !== listener; });
                  return provider;
                },
                removeListener: function (eventName, listener) {
                  return provider.off(eventName, listener);
                },
                once: function (eventName, listener) {
                  if (typeof listener !== 'function') return provider;
                  function wrapped(arg) {
                    provider.off(eventName, wrapped);
                    listener(arg);
                  }
                  return provider.on(eventName, wrapped);
                },
                connect: function (options) {
                  var opts = options && typeof options === 'object' ? options : {};
                  return callNative('connect', {
                    onlyIfTrusted: !!opts.onlyIfTrusted
                  }).then(function (result) {
                    if (!result || !result.publicKey) {
                      throw makeError(-32603, 'Missing publicKey in connect response');
                    }
                    setConnectedAddress(result.publicKey);
                    return { publicKey: currentPubkey };
                  });
                },
                disconnect: function () {
                  return callNative('disconnect', {}).then(function () {
                    setConnectedAddress(null);
                  });
                },
                signMessage: function (message, display) {
                  var messageBase64;
                  try {
                    messageBase64 = encodeBase64(toUint8Array(message));
                  } catch (e) {
                    return Promise.reject(makeError(-32602, e && e.message ? e.message : 'Invalid message payload'));
                  }
                  return callNative('signMessage', {
                    messageBase64: messageBase64,
                    display: display || 'utf8'
                  }).then(function (result) {
                    var sigBytes = decodeBase64(result.signatureBase64);
                    return {
                      signature: sigBytes,
                      publicKey: result.publicKey ? createPublicKeyWrapper(result.publicKey) : currentPubkey
                    };
                  });
                },
                signIn: function (input) {
                  var payload = input && typeof input === 'object' ? input : {};
                  return callNative('signIn', payload).then(function (result) {
                    if (!result || !result.address) {
                      throw makeError(-32603, 'Missing address in signIn response');
                    }
                    setConnectedAddress(result.address);
                    var pubkeyBytes = decodeBase64(result.publicKeyBase64);
                    if (!pubkeyBytes || pubkeyBytes.length === 0) {
                      try {
                        pubkeyBytes = decodeBase58(result.address);
                      } catch (_) {
                        pubkeyBytes = new Uint8Array(0);
                      }
                    }
                    return {
                      account: {
                        address: result.address,
                        publicKey: pubkeyBytes,
                        chains: STANDARD_WALLET_CHAINS,
                        features: STANDARD_FEATURES
                      },
                      signedMessage: decodeBase64(result.signedMessageBase64),
                      signature: decodeBase64(result.signatureBase64),
                      signatureType: 'ed25519'
                    };
                  });
                },
                signTransaction: function (transaction) {
                  var txBase64;
                  try {
                    txBase64 = encodeBase64(toUint8Array(transaction));
                  } catch (e) {
                    return Promise.reject(makeError(-32602, e && e.message ? e.message : 'Invalid transaction payload'));
                  }
                  return callNative('signTransaction', {
                    transactionBase64: txBase64
                  }).then(function (result) {
                    var signedBytes = decodeBase64(result.signedTransactionBase64);
                    return wrapSignedTransaction(transaction, signedBytes);
                  });
                },
                signAllTransactions: function (transactions) {
                  if (!Array.isArray(transactions)) {
                    return Promise.reject(makeError(-32602, 'transactions must be an array'));
                  }
                  if (transactions.length === 0) {
                    return Promise.resolve([]);
                  }
                  var encoded;
                  try {
                    encoded = transactions.map(function (tx) {
                      return encodeBase64(toUint8Array(tx));
                    });
                  } catch (e) {
                    return Promise.reject(makeError(-32602, e && e.message ? e.message : 'Invalid transaction payload'));
                  }
                  return callNative('signAllTransactions', {
                    transactionsBase64: encoded
                  }).then(function (result) {
                    var list = Array.isArray(result.signedTransactionsBase64)
                      ? result.signedTransactionsBase64
                      : [];
                    return list.map(function (b64, idx) {
                      return wrapSignedTransaction(transactions[idx], decodeBase64(b64));
                    });
                  });
                },
                signAndSendTransaction: function (transaction, options) {
                  var txBase64;
                  try {
                    txBase64 = encodeBase64(toUint8Array(transaction));
                  } catch (e) {
                    return Promise.reject(makeError(-32602, e && e.message ? e.message : 'Invalid transaction payload'));
                  }
                  return callNative('signAndSendTransaction', {
                    transactionBase64: txBase64,
                    options: options && typeof options === 'object' ? options : {}
                  }).then(function (result) {
                    return {
                      signature: String(result.signature || '')
                    };
                  });
                }
              };

              try {
                window.gatolana = provider;
              } catch (_) {}
              try {
                if (!window.solana) {
                  window.solana = provider;
                }
              } catch (_) {}

              // Wallet Standard (1.0.0) registration
              var standardListeners = [];
              function notifyStandardChange() {
                var accounts = currentAccounts();
                standardListeners.slice().forEach(function (fn) {
                  try { fn({ accounts: accounts }); } catch (_) {}
                });
              }

              var standardFeatures = Object.freeze({
                'standard:connect': Object.freeze({
                  version: '1.0.0',
                  connect: function (input) {
                    var silent = !!(input && input.silent);
                    return provider.connect({ onlyIfTrusted: silent }).then(function () {
                      return { accounts: currentAccounts() };
                    });
                  }
                }),
                'standard:disconnect': Object.freeze({
                  version: '1.0.0',
                  disconnect: function () {
                    return provider.disconnect();
                  }
                }),
                'standard:events': Object.freeze({
                  version: '1.0.0',
                  on: function (event, listener) {
                    if (event === 'change' && typeof listener === 'function') {
                      standardListeners.push(listener);
                      return function () {
                        standardListeners = standardListeners.filter(function (fn) { return fn !== listener; });
                      };
                    }
                    return function () {};
                  }
                }),
                'solana:signMessage': Object.freeze({
                  version: '1.0.0',
                  signMessage: function () {
                    var args = Array.prototype.slice.call(arguments);
                    return runSequential(args, function (req) {
                      var msg = req && req.message ? req.message : req;
                      var msgBytes;
                      try {
                        msgBytes = toUint8Array(msg);
                      } catch (e) {
                        return Promise.reject(makeError(-32602, e && e.message ? e.message : 'Invalid message payload'));
                      }
                      return provider.signMessage(msgBytes).then(function (res) {
                        return {
                          signedMessage: msgBytes,
                          signature: res.signature
                        };
                      });
                    });
                  }
                }),
                'solana:signIn': Object.freeze({
                  version: '1.0.0',
                  signIn: function () {
                    var args = Array.prototype.slice.call(arguments);
                    return runSequential(args, function (req) {
                      return provider.signIn(req || {});
                    });
                  }
                }),
                'solana:signTransaction': Object.freeze({
                  version: '1.0.0',
                  supportedTransactionVersions: Object.freeze(['legacy', 0]),
                  signTransaction: function () {
                    var args = Array.prototype.slice.call(arguments);
                    if (args.length === 0) {
                      return Promise.resolve([]);
                    }
                    var txs = args.map(function (req) {
                      return req && req.transaction ? req.transaction : req;
                    });
                    return provider.signAllTransactions(txs).then(function (signedList) {
                      return signedList.map(function (signedItem) {
                        return { signedTransaction: toUint8Array(signedItem) };
                      });
                    });
                  }
                }),
                'solana:signAndSendTransaction': Object.freeze({
                  version: '1.0.0',
                  supportedTransactionVersions: Object.freeze(['legacy', 0]),
                  signAndSendTransaction: function () {
                    var args = Array.prototype.slice.call(arguments);
                    return runSequential(args, function (req) {
                      var tx = req && req.transaction ? req.transaction : req;
                      return provider.signAndSendTransaction(tx, req && req.options).then(function (res) {
                        return { signature: decodeBase58(res.signature) };
                      });
                    });
                  }
                })
              });

              var standardWallet = Object.freeze({
                version: '1.0.0',
                name: 'Gatolana',
                icon: 'data:image/svg+xml;base64,PHN2ZyB4bWxucz0iaHR0cDovL3d3dy53My5vcmcvMjAwMC9zdmciIHdpZHRoPSIzMiIgaGVpZ2h0PSIzMiI+PHJlY3Qgd2lkdGg9IjMyIiBoZWlnaHQ9IjMyIiByeD0iOCIgZmlsbD0iIzBGMUVBRCIvPjwvc3ZnPg==',
                chains: STANDARD_WALLET_CHAINS,
                get accounts() {
                  return currentAccounts();
                },
                features: standardFeatures
              });

              function registerWalletStandard() {
                try {
                  var registerEvent = new CustomEvent('wallet-standard:register-wallet', {
                    detail: function (api) {
                      if (api && typeof api.register === 'function') {
                        api.register(standardWallet);
                      }
                    }
                  });
                  window.dispatchEvent(registerEvent);
                } catch (_) {}
              }

              try {
                window.addEventListener('wallet-standard:app-ready', function (event) {
                  try {
                    if (event && event.detail && typeof event.detail.register === 'function') {
                      event.detail.register(standardWallet);
                    }
                  } catch (_) {}
                });
              } catch (_) {}

              registerWalletStandard();

              // Lock ready flag only after provider and Wallet Standard setup succeed.
              try {
                Object.defineProperty(window, '$PROVIDER_READY_FLAG', {
                  value: true,
                  writable: false,
                  configurable: false
                });
              } catch (_) {
                try { window['$PROVIDER_READY_FLAG'] = true; } catch (_) {}
              }
              } catch (_) {}
            })();
        """.trimIndent()
    }
}
