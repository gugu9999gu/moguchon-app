package kr.co.moguchonforpet.app

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.Executors

/**
 * 관리자(blog.moguchonforpet.co.kr/admin/app-logo)에서 정한 기간별 아이콘·스플래시.
 * 실행할 때 서버 설정을 받아 저장해 두고, 지금 시각에 맞는 일정을 기기에서 고른다(오프라인에서도 동작).
 */
object AppConfig {
    private const val TAG = "AppConfig"
    private const val PREFS = "app_config"
    private val IMG_NAME = Regex("^[a-f0-9]{32}\\.(png|jpg|webp)$")
    private val io = Executors.newSingleThreadExecutor()

    data class Splash(val file: File, val bg: Int)
    data class Choice(val icon: String, val splash: Splash?)

    private fun splashDir(ctx: Context) = File(ctx.filesDir, "splash").apply { mkdirs() }

    /** 서버는 항상 Date.toISOString() 형식(UTC)으로 보낸다. minSdk 24 라 java.time 대신 SimpleDateFormat. */
    private fun parseIso(s: String): Long =
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
            .apply { timeZone = TimeZone.getTimeZone("UTC") }
            .parse(s)?.time ?: throw IllegalArgumentException(s)

    private fun fileName(url: String): String? = url.substringAfterLast('/').takeIf { IMG_NAME.matches(it) }

    /** 기간 안의 일정 중 시작이 가장 늦은 것 (서버 관리 화면과 같은 규칙). 일정에 스플래시가 없으면 기본 스플래시. */
    fun choose(ctx: Context, now: Long = System.currentTimeMillis()): Choice {
        val raw = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("config", null)
            ?: return Choice("default", null)
        return try {
            val cfg = JSONObject(raw)
            var best: JSONObject? = null
            var bestStart = Long.MIN_VALUE
            val list = cfg.optJSONArray("schedules") ?: JSONArray()
            for (i in 0 until list.length()) {
                val s = list.getJSONObject(i)
                val start = parseIso(s.getString("start"))
                if (start <= now && now < parseIso(s.getString("end")) && start >= bestStart) {
                    best = s
                    bestStart = start
                }
            }
            val splashJson = best?.optJSONObject("splash") ?: cfg.optJSONObject("defaultSplash")
            val splash = splashJson?.let { sj ->
                fileName(sj.getString("url"))?.let { File(splashDir(ctx), it) }?.takeIf { it.exists() }
                    ?.let { Splash(it, runCatching { Color.parseColor(sj.optString("bg", "#FFFFFF")) }.getOrDefault(Color.WHITE)) }
            }
            Choice(best?.optString("icon") ?: cfg.optString("defaultIcon", "default"), splash)
        } catch (e: Exception) {
            Log.w(TAG, "bad cached config", e)
            Choice("default", null)
        }
    }

    /** 서버 설정을 받아 저장하고, 앞으로 쓸 스플래시 이미지를 미리 내려받는다. 다음 실행부터 반영. */
    fun refresh(ctx: Context) {
        val app = ctx.applicationContext
        io.execute {
            try {
                val body = get(BuildConfig.CONFIG_URL)?.toString(Charsets.UTF_8) ?: return@execute
                val cfg = JSONObject(body)
                val urls = mutableSetOf<String>()
                cfg.optJSONObject("defaultSplash")?.optString("url")?.let(urls::add)
                val list = cfg.optJSONArray("schedules") ?: JSONArray()
                for (i in 0 until list.length()) list.getJSONObject(i).optJSONObject("splash")?.optString("url")?.let(urls::add)

                val dir = splashDir(app)
                val keep = mutableSetOf<String>()
                for (url in urls) {
                    val name = fileName(url) ?: continue
                    keep += name
                    val target = File(dir, name)
                    if (target.exists()) continue
                    val bytes = get(url) ?: continue
                    val tmp = File(dir, "$name.tmp")
                    tmp.writeBytes(bytes)
                    tmp.renameTo(target)
                }
                dir.listFiles()?.filter { it.name !in keep }?.forEach { it.delete() }
                app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("config", body).apply()
            } catch (e: Exception) {
                Log.w(TAG, "config refresh failed", e)
            }
        }
    }

    private fun get(url: String): ByteArray? {
        val conn = URL(url).openConnection() as HttpURLConnection
        return try {
            conn.connectTimeout = 5000
            conn.readTimeout = 10000
            if (conn.responseCode == 200) conn.inputStream.use { it.readBytes() } else null
        } finally {
            conn.disconnect()
        }
    }

    /**
     * 기본 아이콘 alias 는 nachocode 앱의 실행 화면 이름을 그대로 쓴다.
     * 이름이 바뀌면 업데이트 뒤 일부 런처(삼성 등)에서 홈 화면에 둔 아이콘이 사라진다.
     */
    const val DEFAULT_ALIAS = "com.nachocode.project.main.splash.FirstActivity"

    /** 매니페스트 activity-alias 이름 → 아이콘 key (branding/icons.json). 아이콘 alias 가 아니면 null */
    private fun keyOf(name: String): String? = when {
        name == DEFAULT_ALIAS -> "default"
        name.contains(".Icon_") -> name.substringAfterLast(".Icon_")
        else -> null
    }

    /**
     * 홈 화면 아이콘 전환: 매니페스트의 activity-alias "Icon_<key>" 중 하나만 켠다.
     * 화면을 떠날 때(onStop) 호출한다. 앱이 보이는 동안 바꾸면 일부 기기에서 앱이 닫힌다.
     */
    fun applyIcon(ctx: Context) {
        val pm = ctx.packageManager
        val aliases = runCatching {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(ctx.packageName, PackageManager.GET_ACTIVITIES or PackageManager.MATCH_DISABLED_COMPONENTS)
                .activities.orEmpty().map { it.name }.filter { keyOf(it) != null }
        }.getOrDefault(emptyList())
        if (aliases.isEmpty()) return
        val wanted = choose(ctx).icon.takeIf { key -> aliases.any { keyOf(it) == key } } ?: "default"

        fun enabled(name: String): Boolean = when (pm.getComponentEnabledSetting(ComponentName(ctx, name))) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
            PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> keyOf(name) == "default" // 매니페스트 기본값
            else -> false
        }
        if (aliases.all { enabled(it) == (keyOf(it) == wanted) }) return

        // 켤 것을 먼저 켜야 런처 아이콘이 잠깐이라도 사라지지 않는다
        for (name in aliases.sortedBy { keyOf(it) != wanted }) {
            pm.setComponentEnabledSetting(
                ComponentName(ctx, name),
                if (keyOf(name) == wanted) PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.DONT_KILL_APP,
            )
        }
    }
}
