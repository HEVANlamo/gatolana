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

    fun buildInjectionScript(
        initialPublicKeyBase58: String? = null,
        initialChain: String = "solana:devnet",
    ): String {
        val quotedPubkey = if (initialPublicKeyBase58.isNullOrBlank()) {
            "null"
        } else {
            JsonPrimitive(initialPublicKeyBase58).toString()
        }
        val quotedChain = JsonPrimitive(initialChain).toString()
        val quotedObserverHosts = SPA_OBSERVER_HOSTS.joinToString(
            prefix = "[",
            postfix = "]",
            separator = ",",
        ) { JsonPrimitive(it).toString() }

        return """
            (function () {
              'use strict';
              try {
              var NATIVE_NAME = '$NATIVE_BRIDGE_NAME';
              var SPA_OBSERVER_HOSTS = $quotedObserverHosts;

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
                  try {
                    Object.defineProperty(window, '$ROUTE_OBSERVER_READY_FLAG', {
                      value: true,
                      writable: false,
                      configurable: false
                    });
                  } catch (_) {
                    try { window['$ROUTE_OBSERVER_READY_FLAG'] = true; } catch (_) {}
                  }

                  var routeSeq = 0;
                  var lastSentUrl = '';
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

                  function getRouteKey(rawUrl, baseUrl) {
                    if (typeof rawUrl !== 'string' || !rawUrl) return null;
                    try {
                      var parsed = new URL(rawUrl, baseUrl || window.location.href);
                      if (parsed.protocol !== 'https:' && parsed.protocol !== 'http:') {
                        return null;
                      }
                      return parsed.origin + parsed.pathname + parsed.search;
                    } catch (_) {
                      return null;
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
                      var now = Date.now();
                      if (resolved === lastSentUrl && (now - lastSentAt) < 250) {
                        return;
                      }
                      lastSentUrl = resolved;
                      lastSentAt = now;
                      bridge.postMessage(JSON.stringify({
                        id: '__route_' + (++routeSeq),
                        method: '$ROUTE_CHECK_METHOD',
                        params: {
                          url: resolved,
                          trigger: trigger || 'spa'
                        }
                      }));
                    } catch (_) {}
                  }

                  try {
                    document.addEventListener('click', function (evt) {
                      try {
                        if (!evt || evt.defaultPrevented) return;
                        var target = evt.target;
                        var anchor = target && typeof target.closest === 'function'
                          ? target.closest('a[href]')
                          : (target && target.parentElement && typeof target.parentElement.closest === 'function'
                            ? target.parentElement.closest('a[href]')
                            : null);
                        if (!anchor) return;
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
                    }, true);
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
                            if (nextKey && nextKey !== prevKey) {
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
                } catch (_) {}
              }

              try {
                installSpaRouteObserver();
              } catch (_) {}

              if (window['$PROVIDER_READY_FLAG']) {
                return;
              }
              try {
                Object.defineProperty(window, '$PROVIDER_READY_FLAG', {
                  value: true,
                  writable: false,
                  configurable: false
                });
              } catch (_) {
                try { window['$PROVIDER_READY_FLAG'] = true; } catch (_) {}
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
                var binary = '';
                var chunk = 0x8000;
                for (var idx = 0; idx < arr.length; idx += chunk) {
                  var slice = arr.subarray(idx, idx + chunk);
                  binary += String.fromCharCode.apply(null, slice);
                }
                return btoa(binary);
              }

              function decodeBase64(b64) {
                var binary = atob(String(b64 || ''));
                var out = new Uint8Array(binary.length);
                for (var idx = 0; idx < binary.length; idx++) {
                  out[idx] = binary.charCodeAt(idx);
                }
                return out;
              }

              function encodeBase58(bytes) {
                var src = toUint8Array(bytes);
                if (src.length === 0) return '';
                var digits = [0];
                for (var i = 0; i < src.length; i++) {
                  var carry = src[i];
                  for (var j = 0; j < digits.length; j++) {
                    carry += digits[j] << 8;
                    digits[j] = carry % 58;
                    carry = (carry / 58) | 0;
                  }
                  while (carry > 0) {
                    digits.push(carry % 58);
                    carry = (carry / 58) | 0;
                  }
                }
                var out = '';
                for (var k = 0; k < src.length && src[k] === 0; k++) {
                  out += '1';
                }
                for (var q = digits.length - 1; q >= 0; q--) {
                  out += BASE58_ALPHABET.charAt(digits[q]);
                }
                return out;
              }

              function decodeBase58(str) {
                var input = String(str || '');
                if (input.length === 0) return new Uint8Array(0);
                var bytes = [0];
                for (var i = 0; i < input.length; i++) {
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
                for (var k = 0; k < input.length && input.charAt(k) === '1'; k++) {
                  bytes.push(0);
                }
                return new Uint8Array(bytes.reverse());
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

              var currentPubkey = INITIAL_PUBKEY ? createPublicKeyWrapper(INITIAL_PUBKEY) : null;
              var connected = !!INITIAL_PUBKEY;

              function setConnectedAddress(base58) {
                if (base58) {
                  currentPubkey = createPublicKeyWrapper(base58);
                  connected = true;
                  emit('connect', currentPubkey);
                  emit('accountChanged', currentPubkey);
                  notifyStandardChange();
                } else {
                  currentPubkey = null;
                  connected = false;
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
                  var messageBytes = toUint8Array(message);
                  return callNative('signMessage', {
                    messageBase64: encodeBase64(messageBytes),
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
                    if (result.address) {
                      setConnectedAddress(result.address);
                    }
                    return {
                      account: {
                        address: result.address,
                        publicKey: decodeBase64(result.publicKeyBase64),
                        chains: [ACTIVE_CHAIN],
                        features: ['solana:signMessage', 'solana:signTransaction', 'solana:signAndSendTransaction']
                      },
                      signedMessage: decodeBase64(result.signedMessageBase64),
                      signature: decodeBase64(result.signatureBase64),
                      signatureType: 'ed25519'
                    };
                  });
                },
                signTransaction: function (transaction) {
                  var txBytes = toUint8Array(transaction);
                  return callNative('signTransaction', {
                    transactionBase64: encodeBase64(txBytes)
                  }).then(function (result) {
                    var signedBytes = decodeBase64(result.signedTransactionBase64);
                    return wrapSignedTransaction(transaction, signedBytes);
                  });
                },
                signAllTransactions: function (transactions) {
                  if (!Array.isArray(transactions)) {
                    return Promise.reject(makeError(-32602, 'transactions must be an array'));
                  }
                  var encoded = transactions.map(function (tx) {
                    return encodeBase64(toUint8Array(tx));
                  });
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
                  var txBytes = toUint8Array(transaction);
                  return callNative('signAndSendTransaction', {
                    transactionBase64: encodeBase64(txBytes),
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
              function currentAccounts() {
                if (!currentPubkey) return [];
                var addr = currentPubkey.toBase58();
                return [{
                  address: addr,
                  publicKey: currentPubkey.toBytes(),
                  chains: [ACTIVE_CHAIN, 'solana:mainnet', 'solana:devnet'],
                  features: [
                    'solana:signMessage',
                    'solana:signTransaction',
                    'solana:signAndSendTransaction',
                    'solana:signIn'
                  ]
                }];
              }
              function notifyStandardChange() {
                var accounts = currentAccounts();
                standardListeners.slice().forEach(function (fn) {
                  try { fn({ accounts: accounts }); } catch (_) {}
                });
              }

              var standardWallet = {
                version: '1.0.0',
                name: 'Gatolana',
                icon: 'data:image/svg+xml;base64,PHN2ZyB4bWxucz0iaHR0cDovL3d3dy53My5vcmcvMjAwMC9zdmciIHdpZHRoPSIzMiIgaGVpZ2h0PSIzMiI+PHJlY3Qgd2lkdGg9IjMyIiBoZWlnaHQ9IjMyIiByeD0iOCIgZmlsbD0iIzBGMUVBRCIvPjwvc3ZnPg==',
                chains: ['solana:devnet', 'solana:mainnet'],
                get accounts() {
                  return currentAccounts();
                },
                features: {
                  'standard:connect': {
                    version: '1.0.0',
                    connect: function (input) {
                      var silent = !!(input && input.silent);
                      return provider.connect({ onlyIfTrusted: silent }).then(function () {
                        return { accounts: currentAccounts() };
                      });
                    }
                  },
                  'standard:disconnect': {
                    version: '1.0.0',
                    disconnect: function () {
                      return provider.disconnect();
                    }
                  },
                  'standard:events': {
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
                  },
                  'solana:signMessage': {
                    version: '1.0.0',
                    signMessage: function () {
                      var args = Array.prototype.slice.call(arguments);
                      var tasks = args.map(function (req) {
                        var msg = req && req.message ? req.message : req;
                        return provider.signMessage(msg).then(function (res) {
                          return {
                            signedMessage: toUint8Array(msg),
                            signature: res.signature
                          };
                        });
                      });
                      return Promise.all(tasks);
                    }
                  },
                  'solana:signIn': {
                    version: '1.0.0',
                    signIn: function () {
                      var args = Array.prototype.slice.call(arguments);
                      var tasks = args.map(function (req) {
                        return provider.signIn(req || {});
                      });
                      return Promise.all(tasks);
                    }
                  },
                  'solana:signTransaction': {
                    version: '1.0.0',
                    supportedTransactionVersions: ['legacy', 0],
                    signTransaction: function () {
                      var args = Array.prototype.slice.call(arguments);
                      var txs = args.map(function (req) {
                        return req && req.transaction ? req.transaction : req;
                      });
                      return provider.signAllTransactions(txs).then(function (signedList) {
                        return signedList.map(function (signedItem) {
                          return { signedTransaction: toUint8Array(signedItem) };
                        });
                      });
                    }
                  },
                  'solana:signAndSendTransaction': {
                    version: '1.0.0',
                    supportedTransactionVersions: ['legacy', 0],
                    signAndSendTransaction: function () {
                      var args = Array.prototype.slice.call(arguments);
                      var tasks = args.map(function (req) {
                        var tx = req && req.transaction ? req.transaction : req;
                        return provider.signAndSendTransaction(tx, req && req.options).then(function (res) {
                          return { signature: decodeBase58(res.signature) };
                        });
                      });
                      return Promise.all(tasks);
                    }
                  }
                }
              };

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
              } catch (_) {}
            })();
        """.trimIndent()
    }
}
