package ai.bluefox
import android.app.Instrumentation
import android.os.Bundle
import android.os.SystemClock.elapsedRealtimeNanos
import java.util.UUID

class CacheBench : Instrumentation() {
    override fun onCreate(args: Bundle?) { start() }
    override fun onStart() {
        val vault = Vault(targetContext)
        val target = LaunchTarget("test." + UUID.randomUUID(), "FakeActivity", "Sample", "a")
        try {
            check(!vault.trusted(target))
            vault.remember(target)
            check(Vault(targetContext).trusted(target))
            check(!vault.trusted(target.copy(pkg=target.pkg+"other")))
            check(!vault.trusted(target.copy(install="b")))
            check(!vault.trusted(target.copy(activity="Different")))
        } finally { vault.revoke(target.pkg) }
        check(!vault.trusted(target))
        val times = VoiceEngine(targetContext).use { v ->
            List(4) {
                val begin=elapsedRealtimeNanos()
                v.warmInput()
                (elapsedRealtimeNanos()-begin)/1000
            }
        }
        finish(-1,Bundle().apply { putString("result","grant isolation and revoke OK; cold/reuse us: $times") })
    }
}
