package com.liverec.desktop.core

/**
 * 日志导出前的凭据兜底扫描。
 *
 * ## 这条防线为什么必须存在
 *
 * 「凭据绝不进 `AppLog`」本来是写作时的纪律。日志只留在内存里的时候，
 * 违反这条纪律的后果有限 —— 最多是用户在设置页瞥一眼。
 * 但**日志落盘 + 分享出去之后，这条纪律的代价变成了「把会话 Cookie 发到微信群里」**。
 *
 * 纪律是人的自觉，扫描是代码。这里不赌自觉。
 *
 * ## 只报名字，绝不回显命中的内容
 *
 * 返回值是**规则名**（`SESSDATA`、`Cookie:` 之类），不是命中的那一串。
 * 回显的话，为了告诉用户「我发现了凭据」，我们反而把凭据打印到了界面上和日志里 ——
 * 那就成了一个用泄露来防泄露的笑话。
 *
 * ## 判据：一律要求「名字 + 赋值形状」
 *
 * **光提到名字不算。** 这条是被一次真实的误报逼出来的：一开始 `SESSDATA` 是
 * 「出现即命中」，而本项目真的会写 `SESSDATA 没设置` 这种日志 ——
 * 一条完全正常的日志被拦下，用户还没法绕过。
 *
 * 所以每个规则都要求 `名字=值` 或 `名字: 值` 的形状，另加一个值长度门槛。
 * 长度门槛是第二道保险：`token：已过期` 这种带中文说明的句子，
 * 即便冒号写对了也过不了长度那关。
 *
 * 两侧代价仍然是不对称的，但方向已经定死：
 *
 * - 漏了 → 真凭据被分享出去。严重，但上游还有「写日志时就别写凭据」这道防线；
 * - 误报 → 用户没法把日志发给别人，**而他没有任何办法绕过**。
 */
object LogSecrets {

    /**
     * HTTP 头形式。这两个名字后面必然跟着一整串 Cookie，
     * 所以只要有 `:` 或 `=` 就跟到，不需要长度门槛。
     */
    private val HEADER_FORMS = listOf(
        "Cookie 头" to Regex("""(?i)\bcookie\s*[:=]"""),
        "Set-Cookie" to Regex("""(?i)\bset-cookie\s*[:=]"""),
    )

    /**
     * 有名字的凭据：**必须带着一个够长的值**才算。
     *
     * 长度门槛是按各家的真实形状定的：会话 Cookie 和 JWT 都很长，
     * 而日志里提到它们时写的都是「没设置」「已过期」这类说明，长度不够。
     */
    private val ASSIGNED = listOf(
        "SESSDATA" to Regex("""(?i)\bSESSDATA\s*[=:]\s*\S{4,}"""),
        "bili_jct" to Regex("""(?i)\bbili_jct\s*[=:]\s*\S{4,}"""),
        "DedeUserID" to Regex("""(?i)\bDedeUserID\s*[=:]\s*\S{4,}"""),
        "acf_auth" to Regex("""(?i)\bacf_auth\s*[=:]\s*\S{4,}"""),
        "acf_ltkid" to Regex("""(?i)\bacf_ltkid\s*[=:]\s*\S{4,}"""),
        "acf_stk" to Regex("""(?i)\bacf_stk\s*[=:]\s*\S{4,}"""),
        "dy_did" to Regex("""(?i)\bdy_did\s*[=:]\s*\S{8,}"""),
        "passToken" to Regex("""(?i)\bpassToken\s*[=:]\s*\S{6,}"""),
        "web_st" to Regex("""(?i)\bweb_st\s*[=:]\s*\S{6,}"""),
        "web_ph" to Regex("""(?i)\bweb_ph\s*[=:]\s*\S{6,}"""),
        "udb_passdata" to Regex("""(?i)\budb_passdata\s*[=:]\s*\S{6,}"""),
        "udb_biztoken" to Regex("""(?i)\budb_biztoken\s*[=:]\s*\S{6,}"""),
        "udb_oar" to Regex("""(?i)\budb_oar\s*[=:]\s*\S{6,}"""),
        "web_session" to Regex("""(?i)\bweb_session\s*[=:]\s*\S{6,}"""),
        "sessionid" to Regex("""(?i)\bsessionid\s*[=:]\s*\S{6,}"""),
        "sessionid_ss" to Regex("""(?i)\bsessionid_ss\s*[=:]\s*\S{6,}"""),
        "sid_tt" to Regex("""(?i)\bsid_tt\s*[=:]\s*\S{6,}"""),
        "token" to Regex("""(?i)\b(access_?token|auth_?token|refresh_?token|token|ticket)\s*[=:]\s*\S{8,}"""),
        "signature" to Regex("""(?i)\b(signature|sign|secret|app_?secret)\s*[=:]\s*\S{8,}"""),
        "password" to Regex("""(?i)\b(password|passwd|pwd)\s*[=:]\s*\S{4,}"""),
        "did" to Regex("""(?i)\b(did|ttwid|msToken)\s*[=:]\s*\S{8,}"""),
    )

    /**
     * 扫一遍。返回命中的**规则名**，去重且保持稳定顺序；没有命中就是空列表。
     */
    fun findMarkers(text: String): List<String> {
        val hits = LinkedHashSet<String>()
        HEADER_FORMS.forEach { (name, regex) -> if (regex.containsMatchIn(text)) hits += name }
        ASSIGNED.forEach { (name, regex) -> if (regex.containsMatchIn(text)) hits += name }
        return hits.toList()
    }

    /** 命中时给用户看的一句话。同样只说名字。 */
    fun blockReason(markers: List<String>): String =
        "日志里检测到疑似凭据（${markers.joinToString("、")}），已阻止分享。" +
            "这通常意味着某处代码把凭据写进了日志 —— 请把这个情况反馈给开发者，不要分享这份日志。"
}
