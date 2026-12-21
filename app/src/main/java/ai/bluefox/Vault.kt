package ai.bluefox

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.net.URI
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

val presets = linkedMapOf(
    "DeepSeek" to ("https://api.deepseek.com/v1" to "deepseek-flash"),
    "通义千问" to ("https://dashscope.aliyuncs.com/compatible-mode/v1" to "qwen-plus"),
    "智谱" to ("https://open.bigmodel.cn/api/paas/v4" to "glm-4-flash"),
    "Kimi" to ("https://api.moonshot.cn/v1" to "moonshot-v1-8k"),
    "OpenAI" to ("https://api.openai.com/v1" to "gpt-4o-mini"),
    "Gemini" to ("https://generativelanguage.googleapis.com/v1beta/openai" to "gemini-2.5-flash"),
    "自定义" to ("" to "")
)

fun endpointOf(input: String): String {
    val url = input.trim().trimEnd('/').removeSuffix("/chat/completions")
    val uri = URI(url)
    require(uri.scheme == "https" && !uri.host.isNullOrBlank() && uri.userInfo == null &&
        uri.query == null && uri.fragment == null && uri.port in -1..65535 && uri.port != 0)
    return url
}

data class ScreenState(
    val grants: Map<Op,Grant> = emptyMap(),
    val messages: List<Pair<Boolean,String>> = emptyList(), val busy: Boolean = false,
    val status: String = "", val listening: Boolean = false, val enrolled: Boolean = false,
    val processingVoice: Boolean = false,
    val trainingOffset: Int = -1, // -1 until microphone is ready; otherwise a display-text offset
    val enrollment: Int = 0, val recording: Boolean = false, val overlay: Boolean = false,
    val provider: String = "DeepSeek", val providers: List<String> = presets.keys.toList(),
    val endpoint: String = "", val model: String = "", val hasKey: Boolean = false,
    val confirmation: String? = null, val error: String? = null, val speaking: Boolean = false,
    val voiceEnabled: Boolean = false, val awake: Boolean = false,
    val language: String = "system", val english: Boolean = true,
    val level: Float = 0f, val voiceReplies: Boolean = true,
    val launchPrompt: String? = null, val trustedApps: Map<String,String> = emptyMap(),
    val partial: String = "", val paused: Boolean = false, val followUp: Boolean = false,
    val haptics: Boolean = true, val continuous: Boolean = false, val assistantDefault: Boolean = false,
    val onboardingStep: Int = 0, val setupComplete: Boolean = false,
    val wakeChoice: String = "小蓝小蓝", val wakeOptions: List<String> = emptyList(),
    val motion: Boolean = true, val orbEnabled: Boolean = false, val chatRequest: Int = 0
)

class Vault(context: Context) {
    private val launches = context.getSharedPreferences("trusted_launches", Context.MODE_PRIVATE)
    fun trustedApps() = launches.all.mapValues { (_,v) -> v.toString().substringAfter(':') }
    fun trusted(target: LaunchTarget) = launches.getString(target.pkg,null) == target.grant
    fun remember(target: LaunchTarget) { launches.edit().putString(target.pkg,target.grant).apply() }
    fun revoke(pkg: String) { launches.edit().remove(pkg).apply() }
    private val p = context.getSharedPreferences("assistant", Context.MODE_PRIVATE)
    private val key by lazy {
        val alias = "assistant-v1"
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        ks.getKey(alias, null) as? SecretKey ?: KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes("GCM").setEncryptionPaddings("NoPadding").setKeySize(256).build())
            generateKey()
        }
    }
    private fun seal(label: String, raw: String) = Cipher.getInstance("AES/GCM/NoPadding").run {
        init(Cipher.ENCRYPT_MODE, key)
        updateAAD(label.toByteArray())
        Base64.encodeToString(iv + doFinal(raw.toByteArray()), Base64.NO_WRAP)
    }
    private fun read(name: String, label: String): String {
        val bytes = Base64.decode(p.getString(name, null) ?: return "", Base64.NO_WRAP)
        return Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, bytes, 0, 12))
            updateAAD(label.toByteArray())
            doFinal(bytes, 12, bytes.size-12).decodeToString()
        }
    }
    fun config(name: String = p.getString("provider", null) ?: "DeepSeek"): ScreenState {
        val (url, model) = presets.getValue(name)
        val config = ScreenState(trustedApps=trustedApps(),provider=name, endpoint=p.getString("url:$name",url)!!,
            model=p.getString("model:$name",model)!!, hasKey=p.contains("key:$name"),
            enrolled=p.contains("voice"), voiceEnabled=p.getBoolean("tts",false),
            voiceReplies=p.getBoolean("voiceReplies",true), haptics=p.getBoolean("haptics",true),
            continuous=p.getBoolean("continuous",false), motion=p.getBoolean("foxMotion",true),
            orbEnabled=p.getBoolean("foxOrb",false))
        val voice = config.enrolled && runCatching {
            val v = profile()
            try { v.size == 192 && v.all { it.isFinite() } && v.any { it != 0f } }
            finally { v.fill(0f) }
        }.getOrDefault(false)
        val ready = config.hasKey && config.model.isNotBlank() && runCatching {
            endpointOf(config.endpoint) == config.endpoint && secret(config).isNotBlank()
        }.getOrDefault(false)
        val gate = setupGate(p.getInt("onboardingStep",0),p.getInt("setupVersion",0),voice,ready)
        if (gate.step != p.getInt("onboardingStep",0) || (!gate.complete && p.getInt("setupVersion",0) != 0))
            onboarding(gate.step,gate.complete)
        return config.copy(enrolled=voice,hasKey=ready,onboardingStep=gate.step,setupComplete=gate.complete)
    }
    fun phrase(english: Boolean): String {
        val id = p.getString(if (english) "wakeEn" else "wakeZh", if (english) null else p.getString("wakeChoice",null))
        return wakeOptions(english).firstOrNull { wakePreset(english,it).label == id } ?: wakeOptions(english).first()
    }
    fun secret(s: ScreenState) = read("key:${s.provider}", "${s.provider}:${s.endpoint}")
    fun select(name: String) { require(name in presets); p.edit().putString("provider",name).apply() }
    fun save(s: ScreenState, url: String, model: String, token: String) {
        val endpoint = endpointOf(url)
        require(model.isNotBlank() && token.none { it.isISOControl() })
        val name = s.provider
        val edit = p.edit().putString("url:$name",endpoint).putString("model:$name",model.trim())
        if (token.isNotBlank()) edit.putString("key:$name",seal("$name:$endpoint",token))
        else if (s.endpoint != endpoint) edit.remove("key:$name")
        edit.apply()
    }
    fun forget(name: String) { p.edit().remove("key:$name").apply() }
    fun onboarding(step: Int, complete: Boolean = false) {
        require(step in 0..7 && (!complete || step == 7))
        p.edit().putInt("onboardingStep",step).putInt("setupVersion",if (complete) SETUP_VERSION else 0).apply()
    }
    fun wakeChoice(english: Boolean, value: String) {
        require(value in wakeOptions(english))
        p.edit().putString(if (english) "wakeEn" else "wakeZh",wakePreset(english,value).label).apply()
    }
    fun orb(enabled: Boolean) { p.edit().putBoolean("foxOrb",enabled).apply() }
    fun motion(enabled: Boolean) { p.edit().putBoolean("foxMotion",enabled).apply() }
    fun haptics(enabled: Boolean) { p.edit().putBoolean("haptics",enabled).apply() }
    fun continuous(enabled: Boolean) { p.edit().putBoolean("continuous",enabled).apply() }
    fun voiceReplies(enabled: Boolean) { p.edit().putBoolean("voiceReplies",enabled).apply() }
    fun speech(enabled: Boolean) { p.edit().putBoolean("tts",enabled).apply() }
    fun voice(data: FloatArray?) {
        p.edit().putString("voice",data?.let { seal("voice", it.joinToString(",")) }).apply()
    }
    fun profile() = read("voice","voice").split(',').map { it.toFloat() }.toFloatArray()
}
