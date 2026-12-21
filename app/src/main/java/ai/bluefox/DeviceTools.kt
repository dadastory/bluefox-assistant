package ai.bluefox

import android.app.KeyguardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.BatteryManager
import android.os.Build
import com.google.adk.kt.tools.BaseTool
import com.google.adk.kt.tools.ToolContext
import com.google.adk.kt.types.FunctionDeclaration
import com.google.adk.kt.types.Schema
import com.google.adk.kt.types.Type
import java.time.ZonedDateTime
import java.time.format.DateTimeParseException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal class DeviceTools(
    val context: Context,
    val host: String,
    private val authorize: suspend (Op, String) -> Boolean,
    private val status: (String) -> Unit,
    private val checkOpen: suspend () -> Unit,
) {
    private val app = context.applicationContext
    suspend fun permit(op: Op, prompt: String, action: () -> String): String {
        val lock = app.getSystemService(KeyguardManager::class.java) ?: return context.getString(R.string.agent_lock_unknown)
        if (lock.isKeyguardLocked) return context.getString(R.string.agent_unlock)
        val allowed = withContext(Dispatchers.Main.immediate) {
            checkOpen()
            authorize(op, prompt)
        }
        checkOpen()
        if (!allowed) return context.getString(R.string.agent_declined)
        if (lock.isKeyguardLocked) return context.getString(R.string.agent_locked)
        return action()
    }

    fun tool(
        id: String,
        label: String,
        vararg fields: Pair<String, Type>,
        execute: suspend (Map<String, Any?>) -> String,
    ): BaseTool = object : BaseTool(id, label) {
        override fun declaration() = FunctionDeclaration(
            name, description, Schema(
                type = Type.OBJECT,
                properties = fields.associate { (key, type) -> key to Schema(type = type) },
                required = fields.map { it.first },
            )
        )

        override suspend fun run(context: ToolContext, args: Map<String, Any?>): Any {
            checkOpen()
            if (app.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked != false)
                return mapOf("result" to this@DeviceTools.context.getString(R.string.agent_locked))
            withContext(Dispatchers.Main.immediate) { status(label) }
            val result = try {
                require(args.keys == fields.map { it.first }.toSet())
                withContext(Dispatchers.IO) { execute(args) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: IllegalArgumentException) {
                this@DeviceTools.context.getString(R.string.agent_invalid_args)
            } catch (_: DateTimeParseException) {
                this@DeviceTools.context.getString(R.string.agent_invalid_time)
            } catch (_: SecurityException) {
                this@DeviceTools.context.getString(R.string.agent_permission)
            } catch (_: android.content.ActivityNotFoundException) {
                this@DeviceTools.context.getString(R.string.agent_no_handler)
            } catch (_: Exception) {
                this@DeviceTools.context.getString(R.string.agent_tool_error)
            }
            return mapOf("result" to result)
        }
    }

    fun Map<String, Any?>.string(key: String, limit: Int): String {
        val value = requireNotNull(this[key] as? String).trim()
        require(value.length in 1..limit && value.none {
            it.isISOControl() || it.category == CharCategory.FORMAT || it == '\u2028' || it == '\u2029'
        })
        return value
    }

    fun Map<String, Any?>.number(key: String, range: IntRange): Int {
        val n = requireNotNull(this[key] as? Number).toDouble()
        require(n.toInt().toDouble() == n && n.toInt() in range)
        return n.toInt()
    }

    fun launch(intent: Intent): String {
        app.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return context.getString(R.string.agent_launched)
    }

    fun all(): List<BaseTool> = listOf(
        tool("battery", context.getString(R.string.agent_battery)) {
            val battery = checkNotNull(app.getSystemService(BatteryManager::class.java))
            val level = battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            val percent = if (level in 0..100) context.getString(R.string.agent_percentage, level) else context.getString(R.string.agent_unknown)
            val charging = context.getString(
                if (battery.isCharging) R.string.agent_charging else R.string.agent_not_charging
            )
            context.getString(R.string.agent_battery_result, percent, charging)
        },
        tool("local_time", context.getString(R.string.agent_time)) {
            ZonedDateTime.now().withNano(0).toString()
        },
        tool("device_info", context.getString(R.string.agent_device)) {
            permit(Op.DEVICE, context.getString(R.string.agent_device_confirm, host)) {
                context.getString(R.string.agent_device_result, Build.BRAND, Build.MODEL, Build.VERSION.RELEASE)
            }
        },
        tool("open_app", context.getString(R.string.agent_open), "label" to Type.STRING) { args ->
            val label = args.string("label", 80)
            permit(Op.APP, context.getString(R.string.agent_open_confirm, label, host)) {
                val pm = app.packageManager
                val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                @Suppress("DEPRECATION")
                val matches = pm.queryIntentActivities(home, 0).filter {
                    it.activityInfo.exported && it.activityInfo.packageName != app.packageName &&
                        it.loadLabel(pm).toString().equals(label, ignoreCase = true)
                }
                val target = matches.singleOrNull()?.activityInfo
                    ?: return@permit context.getString(R.string.agent_no_match)
                launch(home.setComponent(ComponentName(target.packageName, target.name)))
            }
        },
    ) + clockTools() + calendarTools() + recordTools()
}
