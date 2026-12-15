package app.gatolana.mobile.ui.components

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LaunchIntroPolicyTest {

    @Test
    fun coldLaunchFromLauncherWithNormalAnimationPlaysIntro() {
        assertTrue(
            LaunchIntroPolicy.shouldPlayLaunchIntro(
                hasSavedInstanceState = false,
                isMainLauncherIntent = true,
                hasPayloadExtra = false,
                isReturningFromWallet = false,
                animatorDurationScale = 1.0f,
            ),
        )

        assertTrue(
            LaunchIntroPolicy.shouldPlayLaunchIntro(
                hasSavedInstanceState = false,
                action = LaunchIntroPolicy.ACTION_MAIN,
                categories = setOf(LaunchIntroPolicy.CATEGORY_LAUNCHER),
                dataUri = null,
                extraKeys = emptySet(),
                hasPayloadExtra = false,
                isReturningFromWallet = false,
                animatorDurationScale = 1.0f,
            ),
        )
    }

    @Test
    fun coldLaunchWithReducedPositiveAnimatorScaleStillPlaysIntro() {
        assertTrue(
            LaunchIntroPolicy.shouldPlayLaunchIntro(
                hasSavedInstanceState = false,
                isMainLauncherIntent = true,
                hasPayloadExtra = false,
                isReturningFromWallet = false,
                animatorDurationScale = 0.5f,
            ),
        )
        assertTrue(
            LaunchIntroPolicy.shouldPlayLaunchIntro(
                hasSavedInstanceState = false,
                isMainLauncherIntent = true,
                hasPayloadExtra = false,
                isReturningFromWallet = false,
                animatorDurationScale = 1.5f,
            ),
        )
    }

    @Test
    fun coldLaunchWithBenignSystemLauncherExtrasPlaysIntro() {
        assertTrue(
            LaunchIntroPolicy.shouldPlayLaunchIntro(
                hasSavedInstanceState = false,
                action = LaunchIntroPolicy.ACTION_MAIN,
                categories = setOf(LaunchIntroPolicy.CATEGORY_LAUNCHER),
                extraKeys = setOf("profile", "sourceBounds", "android.intent.extra.USER"),
                hasPayloadExtra = false,
                isReturningFromWallet = false,
                animatorDurationScale = 1.0f,
            ),
        )
    }

    @Test
    fun recreatedActivityWithSavedInstanceStateSkipsIntro() {
        assertFalse(
            LaunchIntroPolicy.shouldPlayLaunchIntro(
                hasSavedInstanceState = true,
                isMainLauncherIntent = true,
                hasPayloadExtra = false,
                isReturningFromWallet = false,
                animatorDurationScale = 1.0f,
            ),
        )
        assertFalse(
            LaunchIntroPolicy.shouldPlayLaunchIntro(
                hasSavedInstanceState = true,
                action = LaunchIntroPolicy.ACTION_MAIN,
                categories = setOf(LaunchIntroPolicy.CATEGORY_LAUNCHER),
            ),
        )
    }

    @Test
    fun actionViewDeepLinksSkipIntro() {
        assertFalse(
            LaunchIntroPolicy.shouldPlayLaunchIntro(
                hasSavedInstanceState = false,
                action = LaunchIntroPolicy.ACTION_VIEW,
                categories = setOf("android.intent.category.BROWSABLE"),
                dataUri = "https://pump.fun/coin/So11111111111111111111111111111111111111112",
            ),
        )
        assertFalse(
            LaunchIntroPolicy.shouldPlayLaunchIntro(
                hasSavedInstanceState = false,
                action = LaunchIntroPolicy.ACTION_VIEW,
                categories = emptySet(),
                dataUri = "solana:9xQeWvG816bUx9EPjHmaT23yvVM2ZWbrrpZb9PusVFin?amount=0.1",
            ),
        )
        assertFalse(
            LaunchIntroPolicy.shouldPlayLaunchIntro(
                hasSavedInstanceState = false,
                action = LaunchIntroPolicy.ACTION_VIEW,
                categories = emptySet(),
                dataUri = "gatolana://review-tx?tx=AQAAAA==",
            ),
        )
    }

    @Test
    fun actionSendShareIntentSkipsIntro() {
        assertFalse(
            LaunchIntroPolicy.shouldPlayLaunchIntro(
                hasSavedInstanceState = false,
                action = LaunchIntroPolicy.ACTION_SEND,
                categories = emptySet(),
                extraKeys = setOf("android.intent.extra.TEXT"),
            ),
        )
    }

    @Test
    fun actionProcessTextSkipsIntro() {
        assertFalse(
            LaunchIntroPolicy.shouldPlayLaunchIntro(
                hasSavedInstanceState = false,
                action = LaunchIntroPolicy.ACTION_PROCESS_TEXT,
                categories = emptySet(),
                extraKeys = setOf("android.intent.extra.PROCESS_TEXT"),
            ),
        )
    }

    @Test
    fun gateHandoffIntentSkipsIntro() {
        assertFalse(
            LaunchIntroPolicy.shouldPlayLaunchIntro(
                hasSavedInstanceState = false,
                action = LaunchIntroPolicy.ACTION_OPEN_FROM_GATE,
                categories = emptySet(),
                extraKeys = setOf("extra_raw_input", "extra_route_type"),
            ),
        )
    }

    @Test
    fun mainActionWithoutLauncherCategoryOrNullActionSkipsIntro() {
        assertFalse(
            LaunchIntroPolicy.shouldPlayLaunchIntro(
                hasSavedInstanceState = false,
                action = LaunchIntroPolicy.ACTION_MAIN,
                categories = emptySet(),
            ),
        )
        assertFalse(
            LaunchIntroPolicy.shouldPlayLaunchIntro(
                hasSavedInstanceState = false,
                action = LaunchIntroPolicy.ACTION_MAIN,
                categories = setOf("android.intent.category.DEFAULT"),
            ),
        )
        assertFalse(
            LaunchIntroPolicy.shouldPlayLaunchIntro(
                hasSavedInstanceState = false,
                action = null,
                categories = setOf(LaunchIntroPolicy.CATEGORY_LAUNCHER),
            ),
        )
    }

    @Test
    fun launcherIntentWithDataUriOrPayloadExtraSkipsIntro() {
        assertFalse(
            LaunchIntroPolicy.shouldPlayLaunchIntro(
                hasSavedInstanceState = false,
                action = LaunchIntroPolicy.ACTION_MAIN,
                categories = setOf(LaunchIntroPolicy.CATEGORY_LAUNCHER),
                dataUri = "gatolana://proposal?multisig=abc&tx=1",
            ),
        )
        assertFalse(
            LaunchIntroPolicy.shouldPlayLaunchIntro(
                hasSavedInstanceState = false,
                isMainLauncherIntent = true,
                hasPayloadExtra = true,
                isReturningFromWallet = false,
                animatorDurationScale = 1.0f,
            ),
        )
    }

    @Test
    fun everyQrTxOrGatePayloadExtraKeySkipsIntro() {
        val payloadKeys = listOf(
            "extra_raw_input",
            "extra_route_type",
            "extra_multisig_pda",
            "extra_tx_index",
            "extra_mint",
            "extra_original_url",
            "android.intent.extra.TEXT",
            "android.intent.extra.PROCESS_TEXT",
            "qr_payload",
            "tx_payload",
            "transaction",
            "payload",
            "mint",
            "proposal",
            "url",
            "uri",
        )
        for (key in payloadKeys) {
            assertFalse(
                "Expected launch intro to be skipped for payload extra key '$key'",
                LaunchIntroPolicy.shouldPlayLaunchIntro(
                    hasSavedInstanceState = false,
                    action = LaunchIntroPolicy.ACTION_MAIN,
                    categories = setOf(LaunchIntroPolicy.CATEGORY_LAUNCHER),
                    extraKeys = setOf(key),
                ),
            )
        }
    }

    @Test
    fun returningFromWalletSessionSkipsIntro() {
        assertFalse(
            LaunchIntroPolicy.shouldPlayLaunchIntro(
                hasSavedInstanceState = false,
                isMainLauncherIntent = true,
                hasPayloadExtra = false,
                isReturningFromWallet = true,
                animatorDurationScale = 1.0f,
            ),
        )
        assertFalse(
            LaunchIntroPolicy.shouldPlayLaunchIntro(
                hasSavedInstanceState = false,
                action = LaunchIntroPolicy.ACTION_MAIN,
                categories = setOf(LaunchIntroPolicy.CATEGORY_LAUNCHER),
                isReturningFromWallet = true,
            ),
        )
    }

    @Test
    fun reducedMotionZeroNegativeOrNaNAnimatorScaleSkipsIntro() {
        for (scale in listOf(0f, -0.5f, -1f, Float.NaN)) {
            assertFalse(
                "Expected launch intro to be skipped for animatorDurationScale=$scale",
                LaunchIntroPolicy.shouldPlayLaunchIntro(
                    hasSavedInstanceState = false,
                    isMainLauncherIntent = true,
                    hasPayloadExtra = false,
                    isReturningFromWallet = false,
                    animatorDurationScale = scale,
                ),
            )
        }
    }

    @Test
    fun helperPredicatesBehaveCorrectly() {
        assertTrue(
            LaunchIntroPolicy.isMainLauncherIntent(
                LaunchIntroPolicy.ACTION_MAIN,
                setOf(LaunchIntroPolicy.CATEGORY_LAUNCHER),
            ),
        )
        assertFalse(
            LaunchIntroPolicy.isMainLauncherIntent(
                LaunchIntroPolicy.ACTION_VIEW,
                setOf(LaunchIntroPolicy.CATEGORY_LAUNCHER),
            ),
        )
        assertTrue(LaunchIntroPolicy.containsPayloadExtraKey(setOf("qr_payload")))
        assertFalse(LaunchIntroPolicy.containsPayloadExtraKey(setOf("profile")))
    }
}
