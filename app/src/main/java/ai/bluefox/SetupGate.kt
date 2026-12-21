package ai.bluefox

internal const val SETUP_VERSION = 1
internal data class SetupGate(val step: Int, val complete: Boolean)

internal fun setupGate(saved: Int, version: Int, voice: Boolean, model: Boolean): SetupGate {
    val step = saved.takeIf { it in 0..7 } ?: 0
    val allowed = when {
        !voice -> minOf(step, 2)
        !model -> minOf(step, 3)
        else -> step
    }
    return SetupGate(allowed, allowed == 7 && version == SETUP_VERSION && voice && model)
}

internal fun ScreenState.nextGate(): SetupGate {
    if (setupComplete || recording || busy || awake || speaking || error != null) return SetupGate(onboardingStep,setupComplete)
    if (onboardingStep >= 1 && wakeChoice !in wakeOptions) return SetupGate(1,false)
    return setupGate(minOf(onboardingStep+1,7),if (onboardingStep == 7) SETUP_VERSION else 0,enrolled,hasKey)
}
