package app.gatolana.mobile.security

import app.gatolana.mobile.data.RiskSeverity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DomainMessageAddressAnalyzerTest {

    companion object {
        private const val BONK_MINT = "DezXAZ8z7PnrnRJjz3wXBoRgixCa6xjnB7YaB1pPB263"
        private const val POOL_ADDR = "Czfq3xZZDmsdGdUyrNLtRhGc47cXcZtLG4crryfu44zE"

        // Mathematically verified 32-byte Base58 Solana addresses
        private const val KNOWN_WALLET = "GmZ9LmVj8SKsLFRLXdG21LZsHM8z7F8yWtioGAjFsHDB"
        private const val POISON_EXACT_4_4 = "GmZ922223333444455556666777788889999AAAAsHDB"
        private const val POISON_CASE_INSENSITIVE_4_4 = "gmz922223333444455556666777788889999AAAshdb"
        private const val UNRELATED_WALLET = "24ANjwxXG4s8qrqfxGTV7v8Q4qJjpqsodb8qawvevsmh"
    }

    // -------------------------------------------------------------------------
    // LocalDomainAnalyzer tests
    // -------------------------------------------------------------------------

    @Test
    fun taxonomyHasFiveClassificationsAndExactFourTrustLabels() {
        assertEquals(
            setOf(
                UrlClassification.NORMAL,
                UrlClassification.KNOWN_DOMAIN,
                UrlClassification.TOKEN_LINK,
                UrlClassification.SUSPICIOUS,
                UrlClassification.BLOCKLISTED,
            ),
            UrlClassification.entries.toSet(),
        )
        assertEquals(
            listOf("KNOWN DOMAIN", "UNKNOWN", "SUSPICIOUS", "BLOCKLISTED"),
            DomainTrustLabel.entries.map { it.label },
        )
    }

    @Test
    fun classifiesAllFifteenKnownWeb3DomainsWithoutClaimingSafe() {
        val expectedKnown = listOf(
            "jup.ag",
            "pump.fun",
            "raydium.io",
            "dexscreener.com",
            "solscan.io",
            "birdeye.so",
            "geckoterminal.com",
            "gmgn.ai",
            "rugcheck.xyz",
            "explorer.solana.com",
            "orca.so",
            "kamino.finance",
            "meteora.ag",
            "axiom.trade",
            "photon-sol.tinyastro.io",
        )
        assertEquals(expectedKnown.toSet(), LocalDomainAnalyzer.KNOWN_WEB3_DOMAINS)

        for (host in expectedKnown) {
            val result = LocalDomainAnalyzer.analyze("https://$host/")
            assertEquals("Expected KNOWN_DOMAIN for $host", UrlClassification.KNOWN_DOMAIN, result.classification)
            assertEquals("Expected KNOWN DOMAIN label for $host", DomainTrustLabel.KNOWN_DOMAIN, result.trustLabel)
            assertEquals("KNOWN DOMAIN", result.trustLabel.label)
            assertFalse("Should not pop warning sheet for $host", result.shouldShowWarningSheet)
            assertTrue(result.isKnownWeb3Domain)
            assertFalse(result.summary.contains("safe", ignoreCase = true))
        }

        // Known subdomains remain KNOWN_DOMAIN
        val sub = LocalDomainAnalyzer.analyze("https://station.jup.ag/stats")
        assertEquals(UrlClassification.KNOWN_DOMAIN, sub.classification)
        assertEquals(DomainTrustLabel.KNOWN_DOMAIN, sub.trustLabel)
    }

    @Test
    fun classifiesSupportedTokenLinksAsTokenLinkWithKnownDomainTrustLabel() {
        val tokenLinks = listOf(
            "https://pump.fun/coin/$BONK_MINT",
            "https://jup.ag/swap/SOL-$BONK_MINT",
            "https://gmgn.ai/sol/token/$BONK_MINT",
            "https://raydium.io/swap/?inputMint=sol&outputMint=$BONK_MINT",
            "https://rugcheck.xyz/tokens/$BONK_MINT",
            "https://explorer.solana.com/address/$BONK_MINT",
            "https://axiom.trade/meme/$POOL_ADDR",
            "https://photon-sol.tinyastro.io/en/lp/$POOL_ADDR",
        )

        for (url in tokenLinks) {
            val result = LocalDomainAnalyzer.analyze(url)
            assertEquals("Expected TOKEN_LINK for $url", UrlClassification.TOKEN_LINK, result.classification)
            assertEquals(DomainTrustLabel.KNOWN_DOMAIN, result.trustLabel)
            assertTrue(result.isTokenLink)
            assertFalse(result.shouldShowWarningSheet)
        }
    }

    @Test
    fun neverSpamsRegularWeb2OrNeutralSites() {
        val regularSites = listOf(
            "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
            "https://www.facebook.com/groups/solana",
            "https://www.bbc.com/news/technology",
            "https://www.reuters.com/technology/solana-airdrop-report",
            "https://github.com/solana-labs/solana",
            "https://my-coffee-journal.org/espresso",
            "https://airdrop-calendar.org/schedule",
        )

        for (url in regularSites) {
            val result = LocalDomainAnalyzer.analyze(url)
            assertEquals("Expected NORMAL for $url", UrlClassification.NORMAL, result.classification)
            assertEquals(DomainTrustLabel.UNKNOWN, result.trustLabel)
            assertFalse("Must not show warning sheet for $url", result.shouldShowWarningSheet)
        }
    }

    @Test
    fun detectsLookalikeAndTyposquatDomainsWithSpecificReasons() {
        val jupRewards = LocalDomainAnalyzer.analyze("https://jupiter-rewards.example/claim")
        assertEquals(UrlClassification.SUSPICIOUS, jupRewards.classification)
        assertEquals(DomainTrustLabel.SUSPICIOUS, jupRewards.trustLabel)
        assertTrue(jupRewards.shouldShowWarningSheet)
        assertEquals("jup.ag", jupRewards.resemblesKnownDomain)
        assertTrue(jupRewards.reasons.any { it.contains("This domain resembles jup.ag") })

        val typosquatRaydium = LocalDomainAnalyzer.analyze("https://rayduim.io/swap")
        assertEquals(UrlClassification.SUSPICIOUS, typosquatRaydium.classification)
        assertEquals("raydium.io", typosquatRaydium.resemblesKnownDomain)

        val typosquatSolscan = LocalDomainAnalyzer.analyze("https://solscam.io/token/$BONK_MINT")
        assertEquals(UrlClassification.SUSPICIOUS, typosquatSolscan.classification)
        assertEquals("solscan.io", typosquatSolscan.resemblesKnownDomain)

        val subdomainEmbed = LocalDomainAnalyzer.analyze("https://jup.ag.claim-portal.example/connect")
        assertEquals(UrlClassification.SUSPICIOUS, subdomainEmbed.classification)
        assertEquals("jup.ag", subdomainEmbed.resemblesKnownDomain)

        val atObfuscation = LocalDomainAnalyzer.analyze("https://jup.ag@evil-claim.example/")
        assertEquals(UrlClassification.SUSPICIOUS, atObfuscation.classification)
        assertTrue(atObfuscation.signals.any { it.code == "AUTHORITY_AT_OBFUSCATION" })

        val deceptiveCombo = LocalDomainAnalyzer.analyze("https://claim-airdrop-bonus.xyz/connect-wallet")
        assertEquals(UrlClassification.SUSPICIOUS, deceptiveCombo.classification)
        assertTrue(deceptiveCombo.shouldShowWarningSheet)
    }

    @Test
    fun distinguishesLegitimateIdnPunycodeFromHomoglyphAttack() {
        // Legitimate German IDN (münchen.de) must NOT be called suspicious or malicious
        val benignIdn = LocalDomainAnalyzer.analyze("https://xn--mnchen-3ya.de/news")
        assertTrue(benignIdn.isPunycode)
        assertEquals(UrlClassification.NORMAL, benignIdn.classification)
        assertEquals(DomainTrustLabel.UNKNOWN, benignIdn.trustLabel)
        assertFalse(benignIdn.shouldShowWarningSheet)

        // Cyrillic 'а' (U+0430) impersonating raydium.io MUST be flagged SUSPICIOUS
        val homoglyphIdn = LocalDomainAnalyzer.analyze("https://r\u0430ydium.io/swap")
        assertTrue(homoglyphIdn.isPunycode)
        assertEquals(UrlClassification.SUSPICIOUS, homoglyphIdn.classification)
        assertEquals(DomainTrustLabel.SUSPICIOUS, homoglyphIdn.trustLabel)
        assertEquals("raydium.io", homoglyphIdn.resemblesKnownDomain)
        assertTrue(homoglyphIdn.shouldShowWarningSheet)
    }

    @Test
    fun detectsBuiltInAndCustomBlocklistedDomainsAndExtractsHostnameOnly() {
        val builtIn = LocalDomainAnalyzer.analyze("https://drainer-demo.example/claim")
        assertEquals(UrlClassification.BLOCKLISTED, builtIn.classification)
        assertEquals(DomainTrustLabel.BLOCKLISTED, builtIn.trustLabel)
        assertEquals("BLOCKLISTED", builtIn.trustLabel.label)
        assertTrue(builtIn.shouldShowWarningSheet)

        val custom = LocalDomainAnalyzer.analyze(
            urlOrHost = "https://sub.bad-actor.example/path?token=secret",
            additionalBlocklist = setOf("bad-actor.example"),
        )
        assertEquals(UrlClassification.BLOCKLISTED, custom.classification)
        assertEquals(DomainTrustLabel.BLOCKLISTED, custom.trustLabel)

        // Privacy rule: extractHostnameOnly never leaks path, query, or fragment
        assertEquals(
            "jup.ag",
            LocalDomainAnalyzer.extractHostnameOnly("https://JUP.AG/swap/SOL-USDC?session=secret123#frag"),
        )
    }

    // -------------------------------------------------------------------------
    // MessageSafetyAnalyzer tests
    // -------------------------------------------------------------------------

    @Test
    fun classifiesReadableUtf8VsOpaqueBinaryAndHexBlindSigning() {
        val readable = MessageSafetyAnalyzer.analyzeText(
            messageText = "Confirm profile update for Demo App on Solana Devnet.",
            requestedOrigin = "https://jup.ag",
        )
        assertEquals(MessagePayloadKind.UTF8_READABLE, readable.payloadKind)
        assertFalse(readable.isBlindSigningRisk)
        assertFalse(readable.isDomainMismatch)
        assertEquals(RiskSeverity.INFO, readable.severity)

        val binaryBytes = byteArrayOf(0x01, 0x00, 0xFF.toByte(), 0xFE.toByte(), 0x7F, 0x03, 0x80.toByte(), 0x10)
        val binaryResult = MessageSafetyAnalyzer.analyze(
            messageBytes = binaryBytes,
            requestedOrigin = "https://unknown-site.example",
        )
        assertEquals(MessagePayloadKind.OPAQUE_BINARY, binaryResult.payloadKind)
        assertTrue(binaryResult.isBlindSigningRisk)
        assertEquals(RiskSeverity.HIGH, binaryResult.severity)
        assertNull(binaryResult.decodedUtf8)
        assertTrue(binaryResult.hexPreview.startsWith("0x0100fffe"))

        val opaqueHex = MessageSafetyAnalyzer.analyzeText(
            messageText = "0x9f8e7d6c5b4a3928171625344352617089abcdef01234567",
            requestedOrigin = "https://unknown-site.example",
        )
        assertEquals(MessagePayloadKind.OPAQUE_HEX, opaqueHex.payloadKind)
        assertTrue(opaqueHex.isBlindSigningRisk)
        assertEquals(RiskSeverity.HIGH, opaqueHex.severity)

        val emptyResult = MessageSafetyAnalyzer.analyze(ByteArray(0), requestedOrigin = "https://jup.ag")
        assertTrue(emptyResult.isBlindSigningRisk)
        assertEquals(RiskSeverity.HIGH, emptyResult.severity)
    }

    @Test
    fun parsesSiwsFieldsAndFlagsOriginDomainMismatch() {
        val siwsText = """
            jup.ag wants you to sign in with your Solana account:
            $KNOWN_WALLET

            Sign in to Jupiter Exchange.

            URI: https://jup.ag/login
            Version: 1
            Chain ID: mainnet
            Nonce: nonce-987654
            Issued At: 2026-12-15T12:00:00Z
            Expiration Time: 2026-12-15T18:00:00Z
            Resources:
            - https://jup.ag/terms
        """.trimIndent()

        // Matching origin -> clean SIWS
        val matched = MessageSafetyAnalyzer.analyzeText(
            messageText = siwsText,
            requestedOrigin = "https://jup.ag",
            nowEpochSec = 1_797_340_000L, // 2026-12-15T13:06:40Z (before expiration)
        )
        assertEquals(MessagePayloadKind.SIWS_STRUCTURED, matched.payloadKind)
        assertFalse(matched.isBlindSigningRisk)
        assertFalse(matched.isDomainMismatch)
        assertEquals(RiskSeverity.INFO, matched.severity)
        assertNotNull(matched.siws)
        assertEquals("jup.ag", matched.siws?.domain)
        assertEquals(KNOWN_WALLET, matched.siws?.address)
        assertEquals("Sign in to Jupiter Exchange.", matched.siws?.statement)
        assertEquals("nonce-987654", matched.siws?.nonce)
        assertEquals(listOf("https://jup.ag/terms"), matched.siws?.resources)

        // Mismatched origin -> CRITICAL SIWS_DOMAIN_MISMATCH
        val mismatched = MessageSafetyAnalyzer.analyzeText(
            messageText = siwsText,
            requestedOrigin = "https://jupiter-rewards.example/claim",
            nowEpochSec = 1_797_340_000L,
        )
        assertEquals(MessagePayloadKind.SIWS_STRUCTURED, mismatched.payloadKind)
        assertTrue(mismatched.isDomainMismatch)
        assertEquals(RiskSeverity.CRITICAL, mismatched.severity)
        assertTrue(mismatched.warnings.any { it.code == "SIWS_DOMAIN_MISMATCH" })
        assertTrue(mismatched.warnings.any { it.code == "SIWS_URI_MISMATCH" })
    }

    @Test
    fun analyzesStructuredSignInWithMissingNonceAndExpiration() {
        val structured = MessageSafetyAnalyzer.analyzeSignIn(
            requestedOrigin = "https://evil-phish.example",
            domain = "raydium.io",
            statement = "Authenticate session",
            uri = "https://raydium.io",
            nonce = null,
            expirationTime = "2026-01-01T00:00:00Z",
            nowEpochSec = 1_797_340_000L,
        )
        assertTrue(structured.isDomainMismatch)
        assertEquals(RiskSeverity.CRITICAL, structured.severity)
        assertTrue(structured.warnings.any { it.code == "SIWS_DOMAIN_MISMATCH" })
        assertTrue(structured.warnings.any { it.code == "SIWS_MISSING_NONCE" })
        assertTrue(structured.warnings.any { it.code == "SIWS_EXPIRED" })
    }

    // -------------------------------------------------------------------------
    // AddressSafetyAnalyzer tests
    // -------------------------------------------------------------------------

    @Test
    fun detectsExactAndCaseInsensitiveAddressPoisoningWhileAllowingExactAndNewAddresses() {
        val knownEntries = listOf(
            KnownAddressEntry(
                address = KNOWN_WALLET,
                label = "Treasury Wallet",
                relation = "own_wallet",
            ),
        )

        // 1. Exact known match is NOT poisoning
        val exact = AddressSafetyAnalyzer.analyzeWithEntries(KNOWN_WALLET, knownEntries)
        assertTrue(exact.isValidSolanaAddress)
        assertTrue(exact.isExactKnownMatch)
        assertFalse(exact.isPoisoningSuspected)
        assertEquals(RiskSeverity.INFO, exact.severity)

        // 2. Exact 4+4 prefix/suffix match differing in middle -> CRITICAL address poisoning
        val poisoned = AddressSafetyAnalyzer.analyzeWithEntries(POISON_EXACT_4_4, knownEntries)
        assertTrue(poisoned.isValidSolanaAddress)
        assertFalse(poisoned.isExactKnownMatch)
        assertTrue(poisoned.isPoisoningSuspected)
        assertEquals(RiskSeverity.CRITICAL, poisoned.severity)
        assertEquals(1, poisoned.poisoningMatches.size)
        assertEquals("GmZ9", poisoned.poisoningMatches.first().matchedPrefix)
        assertEquals("sHDB", poisoned.poisoningMatches.first().matchedSuffix)
        assertTrue(poisoned.poisoningMatches.first().exactCaseMatch)
        assertTrue(poisoned.warnings.any { it.code == "ADDRESS_POISONING_LOOKALIKE" })
        assertTrue(AddressSafetyAnalyzer.isLikelyAddressPoisoning(POISON_EXACT_4_4, KNOWN_WALLET))

        // 3. Case-insensitive 4+4 match differing in middle -> HIGH address poisoning
        val ciPoisoned = AddressSafetyAnalyzer.analyzeWithEntries(POISON_CASE_INSENSITIVE_4_4, knownEntries)
        assertTrue(ciPoisoned.isValidSolanaAddress)
        assertTrue(ciPoisoned.isPoisoningSuspected)
        assertEquals(RiskSeverity.HIGH, ciPoisoned.severity)
        assertFalse(ciPoisoned.poisoningMatches.first().exactCaseMatch)

        // 4. Unrelated new valid wallet is NOT flagged as poisoning or scam
        val unrelated = AddressSafetyAnalyzer.analyze(UNRELATED_WALLET, knownAddresses = listOf(KNOWN_WALLET))
        assertTrue(unrelated.isValidSolanaAddress)
        assertFalse(unrelated.isExactKnownMatch)
        assertFalse(unrelated.isPoisoningSuspected)
        assertEquals(RiskSeverity.INFO, unrelated.severity)

        // 5. Invalid address and burn address warnings
        val invalid = AddressSafetyAnalyzer.analyze("not-a-valid-solana-key", listOf(KNOWN_WALLET))
        assertFalse(invalid.isValidSolanaAddress)
        assertEquals(RiskSeverity.HIGH, invalid.severity)

        val burn = AddressSafetyAnalyzer.analyze("1nc1nerator11111111111111111111111111111111", listOf(KNOWN_WALLET))
        assertTrue(burn.isValidSolanaAddress)
        assertEquals(RiskSeverity.HIGH, burn.severity)
        assertTrue(burn.warnings.any { it.code == "NON_WALLET_PROGRAM_ADDRESS" })
    }
}
