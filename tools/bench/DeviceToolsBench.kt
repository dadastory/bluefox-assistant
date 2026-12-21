package ai.bluefox

import android.app.Instrumentation
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.os.Bundle
import java.io.File
import java.util.UUID
import java.time.LocalDateTime
import java.time.ZoneId

/** Copy into the temporary debug source set only. No real tools or external Intents. */
class CacheBench : Instrumentation() {
    override fun onCreate(arguments: Bundle?) { start() }
    override fun onStart() {
        val name = "tools_test_${UUID.randomUUID()}"
        val root = File(targetContext.cacheDir,name)
        check(root.mkdir())
        val isolated = object : ContextWrapper(targetContext) {
            override fun getNoBackupFilesDir() = root
            override fun getSharedPreferences(key: String, mode: Int): SharedPreferences {
                check(key == "tool_policy")
                return targetContext.getSharedPreferences(name,mode)
            }
        }
        val report = Bundle()
        try {
            val legacy = File(root,"notes.txt")
            val sample = "Test Note\n临时笔记\n"
            legacy.writeText(sample)
            val id = isolated.withRecords(RecordKind.NOTE) {
                check(search("*").size==2)
                check(search("test").size==1)
                check(search("笔记").size==1)
                val id=search("test").single().id
                check(save(id,"Updated") == id)
                id
            }
            isolated.withRecords(RecordKind.TODO) {
                check(!delete(id) && search("*").isEmpty())
                val todo = checkNotNull(save(null,"Synthetic task"))
                check(setState(todo,"done") && active(todo)==null)
            }
            isolated.withRecords(RecordKind.REMINDER) {
                val plan=RecordSchedule(LocalDateTime.of(2035,5,1,8,0),ZoneId.of("Asia/Shanghai"),"daily")
                val rem=checkNotNull(save(null,"Synthetic reminder",plan))
                val pending=mutableListOf<Int>()
                restore { key,_ -> pending.add(key) }
                check(pending==listOf(rem) && setState(rem,"cancelled"))
                restore { _,_ -> error("cancelled reminder restored") }
            }
            isolated.withRecords(RecordKind.NOTE) { check(search("*").size==2 && delete(id)) }
            isolated.withRecords(RecordKind.NOTE) { check(search("*").size==1) }
            check(legacy.readText()==sample)
            val policy=ToolPolicy(isolated)
            for(op in Op.entries) {
                check(policy.read(op)==Grant.ASK)
                if(op.sensitive) {
                    check(runCatching { policy.choose(op,Grant.ALWAYS) }.isFailure)
                    check(runCatching { policy.choose(op,Grant.SESSION) }.isFailure)
                } else {
                    policy.choose(op,Grant.SESSION)
                    check(policy.read(op)==Grant.SESSION && ToolPolicy(isolated).read(op)==Grant.ASK)
                    policy.resetSession(); check(policy.read(op)==Grant.ASK)
                    policy.choose(op,Grant.ALWAYS);check(ToolPolicy(isolated).read(op)==Grant.ALWAYS)
                }
                policy.choose(op,Grant.DENY);check(ToolPolicy(isolated).read(op)==Grant.DENY)
            }
            val tools=DeviceTools(isolated,"example.invalid",{_,_->false},{},{}).all()
            check(tools.size==35 && tools.map { it.name }.distinct().size==35)
            check(tools.all { it.declaration()?.name==it.name })
            report.putString("result","${tools.size} tools; ${Op.entries.size} policies; migration, search, isolation, todo, reminder restore and cancellation OK")
        } finally {
            targetContext.deleteSharedPreferences(name)
            check(root.deleteRecursively())
        }
        finish(-1,report)
    }
}
