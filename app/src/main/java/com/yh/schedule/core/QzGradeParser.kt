package com.yh.schedule.core

import kotlinx.serialization.Serializable

/**
 * 成绩表能提供的课程附加信息，按归一化课程名索引。
 * 字段抓不到就留空 / 为 0，UI 层不渲染空字段，不编造。
 */
@Serializable
data class CourseMeta(
    val credit: Double = 0.0,
    /** 课程性质：必修 / 选修 / 公共基础 等 */
    val nature: String = "",
    /** 课程编号，如 10203040 */
    val code: String = "",
)

/**
 * 强智「成绩查询」表格 → 课程名 → 课程附加信息 映射。
 *
 * 成绩页列顺序各校/各学期可能不同，因此按表头关键词定位各列，
 * 「课程名称」「学分」定位不到直接返回空 map —— 宁可不显示，也不要拿错列的数字冒充；
 * 「课程性质」「课程编号」是附加字段，定位不到留空即可，不影响学分。
 * 课程名做归一化后再入 map：全角括号/空格差异在课表与成绩表之间很常见。
 */
object QzGradeParser {

    /** 课表名 → 成绩表名 匹配用的归一化：全角括号/冒号转半角，去空白 */
    fun normalizeName(name: String): String = name
        .replace("（", "(")
        .replace("）", ")")
        .replace("：", ":")
        .replace(Regex("\\s+"), "")
        .trim()

    fun parse(rows: List<List<String>>): Map<String, CourseMeta> {
        if (rows.isEmpty()) return emptyMap()
        val header = rows.first().map { it.trim() }
        // 列名里有「课程编号」，必须优先取名称，否则会把课程号当成课程
        val nameCol = header.indexOfFirst {
            it.contains("课程名称") || it.contains("科目")
        }.takeIf { it >= 0 }
            ?: header.indexOfFirst { it.contains("课程") && !it.contains("编号") && !it.contains("代码") }
        val creditCol = header.indexOfFirst { it.contains("学分") }
        if (nameCol < 0 || creditCol < 0) return emptyMap()
        // 附加列：定位不到就留空
        val natureCol = header.indexOfFirst { it.contains("课程性质") || it == "性质" }
        val codeCol = header.indexOfFirst { it.contains("课程编号") || it.contains("课程代码") }

        val out = LinkedHashMap<String, CourseMeta>()
        for (raw in rows.drop(1)) {
            val cells = raw.map { it.trim() }
            if (cells.all { it.isBlank() }) continue
            if (cells.joinToString("").contains("未查询到")) continue
            val name = cells.getOrNull(nameCol)?.takeIf { it.isNotBlank() } ?: continue
            // 0 学分是有效数据（如形势与政策 8 学时 0 学分），只跳过学分列解析不出数字的行
            val credit = cells.getOrNull(creditCol)?.toDoubleOrNull() ?: continue
            val nature = natureCol.takeIf { it >= 0 }
                ?.let { cells.getOrNull(it) }.orEmpty()
            val code = codeCol.takeIf { it >= 0 }
                ?.let { cells.getOrNull(it) }.orEmpty()
            out[normalizeName(name)] = CourseMeta(credit, nature, code)
        }
        return out
    }

    /** 3.0 → "3"、3.5 → "3.5"、0.5 → "0.5" */
    fun creditText(credit: Double): String =
        if (credit == credit.toLong().toDouble()) credit.toLong().toString() else credit.toString()

    /**
     * 课表课程名 → 映射查找。先精确匹配；选课结果的课程名可能带教学班后缀
     * （如「大学英语I(周一34-02)」），剥离「(数字-数字)」样式后缀后再匹配一次。
     */
    fun findMeta(map: Map<String, CourseMeta>, courseName: String): CourseMeta? {
        val key = normalizeName(courseName)
        map[key]?.let { return it }
        val stripClassSuffix = Regex("\\([^)]*\\d+-\\d+\\)$")
        map.keys.firstOrNull {
            stripClassSuffix.replace(it, "") == key ||
                    stripClassSuffix.replace(key, "") == it
        }?.let { return map[it] }
        return null
    }
}
