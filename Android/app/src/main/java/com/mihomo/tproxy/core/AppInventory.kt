package com.mihomo.tproxy.core

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import java.util.Locale

/** Represents an Android user profile (0 = owner, 999 = dual app, 10+ = work/clone). */
data class UserSpace(
    val userId: Int,
    val name: String,
    val displayLabel: String
)

/** One selectable app instance (distinguishes main profile vs dual/work clone by UID). */
data class AppInstance(
    val key: String,
    val pkg: String,
    val userId: Int,
    val userBadge: String,
    val label: String,
    val uid: Int,
    val system: Boolean
)

/**
 * Multi-user app discovery, UID resolution, and proxy-first smart sorting for per-app routing.
 *
 * Storage keys remain 100% backwards-compatible:
 * - Primary user (`userId == 0`): plain package name (`com.tencent.mm`)
 * - Secondary / clone / work users (`userId > 0`): `"$userId:$pkg"` (`999:com.tencent.mm`)
 */
object AppInventory {

    const val USER_UID_MULTIPLIER = 100_000

    private val USER_INFO_RE = Regex("""UserInfo\{(\d+):([^:}]+):""")
    private val PKG_UID_RE = Regex("""^package:(\S+)\s+uid:(\d+)\s*$""")
    private val PKG_ONLY_RE = Regex("""^package:(\S+)\s*$""")

    fun entryKey(pkg: String, userId: Int): String =
        if (userId <= 0) pkg else "$userId:$pkg"

    fun parseEntryKey(key: String): Pair<Int, String> {
        val idx = key.indexOf(':')
        if (idx > 0) {
            val uid = key.substring(0, idx).toIntOrNull()
            val pkg = key.substring(idx + 1).trim()
            if (uid != null && uid >= 0 && pkg.isNotBlank()) return uid to pkg
        }
        return 0 to key.trim()
    }

    fun parseUsers(output: String): List<UserSpace> {
        val result = mutableListOf<UserSpace>()
        val seen = HashSet<Int>()
        for (line in output.lineSequence()) {
            val m = USER_INFO_RE.find(line) ?: continue
            val id = m.groupValues[1].toIntOrNull() ?: continue
            if (!seen.add(id)) continue
            val name = m.groupValues[2].trim()
            val label = when {
                id == 0 -> ""
                id in 995..999 || name.contains("xspace", true) || name.contains("dual", true) ||
                    name.contains("clone", true) || name.contains("分身") || name.contains("双开") ->
                    "分身 · $id"
                name.contains("work", true) || name.contains("工作") || name.contains("island", true) ->
                    "工作资料 · $id"
                else -> "多开 · $id"
            }
            result += UserSpace(userId = id, name = name, displayLabel = label)
        }
        if (0 !in seen) {
            result.add(0, UserSpace(0, "Owner", ""))
        }
        return result.sortedBy { it.userId }
    }

    fun parsePackagesWithUid(output: String, userId: Int): Map<String, Int> {
        val map = LinkedHashMap<String, Int>()
        for (raw in output.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            val mUid = PKG_UID_RE.matchEntire(line)
            if (mUid != null) {
                val pkg = mUid.groupValues[1]
                val uid = mUid.groupValues[2].toIntOrNull() ?: continue
                map[pkg] = uid
                continue
            }
            val mOnly = PKG_ONLY_RE.matchEntire(line)
            if (mOnly != null) {
                map[mOnly.groupValues[1]] = -1
            }
        }
        return map
    }

    /** Loads apps from user 0 plus any clone/work users discovered via root `pm list users`. */
    fun loadAll(ctx: Context): List<AppInstance> {
        val pm = ctx.packageManager
        val selfPkg = ctx.packageName
        val primaryApps = runCatching {
            pm.getInstalledApplications(PackageManager.GET_META_DATA)
                .asSequence()
                .filter { it.packageName != selfPkg }
                .map { info ->
                    val label = runCatching { info.loadLabel(pm).toString().trim() }
                        .getOrDefault("").ifBlank { info.packageName }
                    AppInstance(
                        key = entryKey(info.packageName, 0),
                        pkg = info.packageName,
                        userId = 0,
                        userBadge = "",
                        label = label,
                        uid = info.uid,
                        system = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                    )
                }
                .distinctBy { it.pkg }
                .toList()
        }.getOrDefault(emptyList())

        val primaryByPkg = primaryApps.associateBy { it.pkg }
        val result = ArrayList<AppInstance>(primaryApps.size + 32)
        result += primaryApps

        val usersOut = runCatching { RootShell.exec("pm list users 2>/dev/null", 8).out }.getOrDefault("")
        val extraUsers = parseUsers(usersOut).filter { it.userId > 0 }
        for (user in extraUsers) {
            var pkgOut = runCatching {
                RootShell.exec("pm list packages --user ${user.userId} -U 2>/dev/null", 10).out
            }.getOrDefault("")
            if (pkgOut.isBlank()) {
                pkgOut = runCatching {
                    RootShell.exec("pm list packages --user ${user.userId} 2>/dev/null", 10).out
                }.getOrDefault("")
            }
            val pkgMap = parsePackagesWithUid(pkgOut, user.userId)
            for ((pkg, parsedUid) in pkgMap) {
                if (pkg == selfPkg) continue
                val base = primaryByPkg[pkg]
                val realUid = when {
                    parsedUid > 0 -> parsedUid
                    base != null && base.uid > 0 ->
                        user.userId * USER_UID_MULTIPLIER + (base.uid % USER_UID_MULTIPLIER)
                    else -> continue
                }
                val label = base?.label ?: pkg
                val isSystem = base?.system ?: (
                    pkg.startsWith("com.android.") || pkg.startsWith("android.") || pkg == "android"
                )
                result += AppInstance(
                    key = entryKey(pkg, user.userId),
                    pkg = pkg,
                    userId = user.userId,
                    userBadge = user.displayLabel,
                    label = label,
                    uid = realUid,
                    system = isSystem
                )
            }
        }
        return result
    }

    /** Resolves mixed user-0 (`pkg`) and multi-user (`userId:pkg`) keys into real Linux UIDs. */
    fun resolveUids(ctx: Context, keys: Set<String>): Set<Int> {
        if (keys.isEmpty()) return emptySet()
        val pm = ctx.packageManager
        val uids = LinkedHashSet<Int>(keys.size)
        val extraByUser = LinkedHashMap<Int, MutableList<String>>()

        for (raw in keys) {
            val (userId, pkg) = parseEntryKey(raw)
            if (pkg.isBlank()) continue
            if (userId == 0) {
                runCatching { pm.getApplicationInfo(pkg, 0).uid }
                    .getOrNull()
                    ?.takeIf { it > 0 }
                    ?.let { uids += it }
            } else {
                extraByUser.getOrPut(userId) { mutableListOf() }.add(pkg)
            }
        }

        for ((userId, pkgs) in extraByUser) {
            val out = runCatching {
                RootShell.exec("pm list packages --user $userId -U 2>/dev/null", 10).out
            }.getOrDefault("")
            val pkgMap = parsePackagesWithUid(out, userId)
            for (pkg in pkgs) {
                val directUid = pkgMap[pkg]?.takeIf { it > 0 }
                if (directUid != null) {
                    uids += directUid
                    continue
                }
                val primaryUid = runCatching { pm.getApplicationInfo(pkg, 0).uid }.getOrNull()
                if (primaryUid != null && primaryUid > 0) {
                    uids += userId * USER_UID_MULTIPLIER + (primaryUid % USER_UID_MULTIPLIER)
                }
            }
        }
        return uids
    }

    // Proxy-likely apps floated near the top for convenient selection.
    private val PROXY_FIRST_EXACT = setOf(
        "com.openai.chatgpt",
        "com.anthropic.claude",
        "com.google.android.apps.bard",
        "ai.perplexity.app.android",
        "com.poe.android",
        "ai.x.grok",
        "com.microsoft.copilot",
        "notion.id",
        "com.twitter.android",
        "com.instagram.android",
        "com.facebook.katana",
        "com.facebook.orca",
        "com.whatsapp",
        "com.whatsapp.w4b",
        "com.discord",
        "com.reddit.frontpage",
        "jp.naver.line.android",
        "com.snapchat.android",
        "com.zhiliaoapp.musically",
        "com.ss.android.ugc.trill",
        "com.pinterest",
        "com.linkedin.android",
        "xyz.blueskyweb.app",
        "org.thoughtcrime.securesms",
        "com.google.android.youtube",
        "com.netflix.mediaclient",
        "com.spotify.music",
        "tv.twitch.android.app",
        "com.bstar.intl",
        "com.soundcloud.android",
        "com.android.vending",
        "com.google.android.gm",
        "com.google.android.apps.maps",
        "com.google.android.apps.docs",
        "com.google.android.apps.photos",
        "com.google.android.googlequicksearchbox",
        "com.github.android",
        "com.termux",
        "com.android.chrome",
        "org.mozilla.firefox",
        "com.microsoft.emmx",
        "com.brave.browser",
        "mark.via",
        "mark.via.gp",
        "com.kiwibrowser.browser",
        "com.binance.dev",
        "com.okinc.okex.gp",
        "com.bybit.app",
        "com.valvesoftware.android.steam.community"
    )

    private val PROXY_FIRST_PREFIXES = listOf(
        "org.telegram.",
        "nekox.messenger",
        "tw.nekomimi.nekogram",
        "com.google.android.apps.",
        "com.google.android.youtube"
    )

    private val DOMESTIC_COMMON_PREFIXES = listOf(
        "com.tencent.",
        "com.eg.android.AlipayGphone",
        "com.taobao.",
        "com.tmall.",
        "com.jingdong.",
        "com.xunmeng.pinduoduo",
        "com.sankuai.meituan",
        "com.ss.android.ugc.aweme",
        "com.smile.gifmaker",
        "tv.danmaku.bili",
        "com.xingin.xhs",
        "com.sina.weibo",
        "com.zhihu.",
        "com.netease.",
        "com.baidu.",
        "com.autonavi.",
        "com.sdu.didi.",
        "com.MobileTicket",
        "cn.wps.",
        "com.icbc",
        "com.chinamworld.",
        "com.android.bankabc",
        "cmb.pb",
        "com.cmbchina."
    )

    private fun priorityTier(app: AppInstance, selected: Set<String>): Int {
        if (selected.contains(app.key)) return 0
        if (app.system) return 4
        if (app.pkg in PROXY_FIRST_EXACT || PROXY_FIRST_PREFIXES.any { app.pkg.startsWith(it) }) return 1
        if (DOMESTIC_COMMON_PREFIXES.any { app.pkg.startsWith(it) }) return 3
        return 2
    }

    /**
     * Sorts apps with selected items pinned first, followed by proxy-likely international/AI/browser
     * apps, general user apps, domestic daily apps, and finally system apps. Clones stay adjacent
     * to their primary profile entry.
     */
    fun appPickerComparator(selected: Set<String>): Comparator<AppInstance> =
        compareBy<AppInstance> { priorityTier(it, selected) }
            .thenBy { it.label.lowercase(Locale.ROOT) }
            .thenBy { it.pkg }
            .thenBy { it.userId }
}
