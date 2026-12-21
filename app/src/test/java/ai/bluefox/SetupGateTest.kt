package ai.bluefox

import org.junit.Assert.*
import org.junit.Test

class SetupGateTest {
    @Test fun upgradeAndInvalidProgressNeverSkipReview() {
        assertEquals(SetupGate(0,false),setupGate(0,0,true,true))
        for (step in listOf(-1,8,Int.MAX_VALUE)) assertEquals(SetupGate(0,false),setupGate(step,SETUP_VERSION,true,true))
        assertFalse(setupGate(7,0,true,true).complete)
    }
    @Test fun interruptedSetupResumesWithoutPromotingOrSkippingSteps() {
        for (step in 0..7) {
            assertEquals(SetupGate(step,false),setupGate(step,0,true,true))
            assertEquals(SetupGate(minOf(step,2),false),setupGate(step,0,false,true))
            assertEquals(SetupGate(minOf(step,3),false),setupGate(step,0,true,false))
        }
        assertFalse(setupGate(7,SETUP_VERSION+1,true,true).complete)
    }
    @Test fun bothRequiredEvenAfterCompletion() {
        assertEquals(SetupGate(2,false),setupGate(7,SETUP_VERSION,false,true))
        assertEquals(SetupGate(3,false),setupGate(7,SETUP_VERSION,true,false))
        assertEquals(SetupGate(7,true),setupGate(7,SETUP_VERSION,true,true))
    }
    @Test fun advanceOnlyOneStepAndConfirmSummary() {
        val s=ScreenState(wakeOptions=wakeOptions(false),enrolled=true,hasKey=true)
        for (i in 0..6) assertEquals(SetupGate(i+1,false),s.copy(onboardingStep=i).nextGate())
        assertTrue(s.copy(onboardingStep=7).nextGate().complete)
        assertFalse(s.copy(onboardingStep=7,recording=true).nextGate().complete)
        assertEquals(1,s.copy(onboardingStep=7,wakeChoice="unknown").nextGate().step)
        assertEquals(3,s.copy(onboardingStep=3,hasKey=false).nextGate().step)
    }
    @Test fun presetsStayInTheirOwnLanguage() {
        for (en in listOf(true,false)) {
            val options = wakeOptions(en)
            assertEquals(3,options.map { wakePreset(en,it).keywordsFile }.distinct().size)
            assertEquals(options.first(),wakePreset(en,wakeOptions(!en).last()).display)
        }
    }
}
