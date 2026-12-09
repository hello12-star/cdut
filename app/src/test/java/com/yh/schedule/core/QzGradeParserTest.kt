package com.yh.schedule.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 成绩表 → 课程附加信息（学分/性质/编号）解析的回归用例。
 *
 * 表头取自成理强智「成绩查询」结果表：
 * 序号/开课学期/课程编号/课程名称/课程性质/课程类别/学分/绩点/总评成绩/补考成绩/重修成绩/最终成绩
 */
class QzGradeParserTest {

    private val header = listOf(
        "序号", "开课学期", "课程编号", "课程名称", "课程性质",
        "课程类别", "学分", "绩点", "总评成绩", "补考成绩", "重修成绩", "最终成绩",
    )

    @Test
    fun `按表头提取 课程名到学分`() {
        val rows = listOf(
            header,
            listOf("1", "2026-2027-1", "10203040", "数据库原理", "必修",
                "专业基础", "3.0", "3.7", "88", "", "", "88"),
            listOf("2", "2026-2027-1", "10203041", "高等数学(一)", "必修",
                "公共基础", "5.0", "3.0", "80", "", "", "80"),
        )
        val map = QzGradeParser.parse(rows)
        assertEquals(2, map.size)
        assertEquals(3.0, map["数据库原理"]!!.credit, 1e-9)
        assertEquals(5.0, map["高等数学(一)"]!!.credit, 1e-9)
    }

    @Test
    fun `同时提取性质与编号`() {
        val rows = listOf(
            header,
            listOf("1", "2026-2027-1", "10203040", "数据库原理", "必修",
                "专业基础", "3.0", "3.7", "88", "", "", "88"),
        )
        val meta = QzGradeParser.parse(rows).getValue("数据库原理")
        assertEquals("必修", meta.nature)
        assertEquals("10203040", meta.code)
        assertEquals(3.0, meta.credit, 1e-9)
    }

    @Test
    fun `表头用科目代替课程名称也能定位`() {
        val rows = listOf(
            listOf("科目", "学分", "成绩"),
            listOf("大学英语", "3", "91"),
        )
        val map = QzGradeParser.parse(rows)
        assertEquals(3.0, map["大学英语"]!!.credit, 1e-9)
    }

    @Test
    fun `缺性质与编号列时字段留空不影响学分`() {
        val rows = listOf(
            listOf("序号", "课程名称", "学分", "成绩"),
            listOf("1", "大学英语", "3", "91"),
        )
        val meta = QzGradeParser.parse(rows).getValue("大学英语")
        assertEquals(3.0, meta.credit, 1e-9)
        assertEquals("", meta.nature)
        assertEquals("", meta.code)
    }

    @Test
    fun `全角括号与空白归一化`() {
        assertEquals("高等数学(一)", QzGradeParser.normalizeName("高等数学（一）"))
        assertEquals("马克思主义基本原理", QzGradeParser.normalizeName(" 马克思主义  基本原理 "))
        assertEquals("数据结构:C语言", QzGradeParser.normalizeName("数据结构：C语言"))
    }

    @Test
    fun `课表名与成绩表名括号差异可对上`() {
        val rows = listOf(
            header,
            listOf("1", "2026-2027-1", "10203041", "高等数学（一）", "必修",
                "公共基础", "5", "3.0", "80", "", "", "80"),
        )
        val map = QzGradeParser.parse(rows)
        assertTrue(map.containsKey(QzGradeParser.normalizeName("高等数学(一)")))
    }

    @Test
    fun `同名课程取最后一次出现`() {
        val rows = listOf(
            header,
            listOf("1", "2025-2026-1", "1", "体育", "", "", "1.0", "", "", "", "", ""),
            listOf("2", "2025-2026-2", "1", "体育", "", "", "1.0", "", "", "", "", ""),
        )
        val map = QzGradeParser.parse(rows)
        assertEquals(1, map.size)
        assertEquals(1.0, map["体育"]!!.credit, 1e-9)
    }

    @Test
    fun `未查询到数据与空学分列都跳过_0学分为有效数据`() {
        val rows = listOf(
            header,
            listOf("未查询到数据！"),
            listOf("2", "2026-2027-1", "10203040", "数据库原理", "必修",
                "专业基础", "", "3.7", "88", "", "", "88"),
            listOf("3", "2026-2027-1", "10203041", "线性代数", "必修",
                "公共基础", "abc", "", "75", "", "", "75"),
            listOf("4", "2026-2027-1", "10203042", "军训", "", "",
                "0", "", "", "", "", ""),
            listOf("5", "2026-2027-1", "10203043", "大学物理", "必修",
                "公共基础", "4.0", "3.0", "85", "", "", "85"),
        )
        val map = QzGradeParser.parse(rows)
        // 军训 0 学分是教务登记的有效数据，保留
        assertEquals(2, map.size)
        assertEquals(4.0, map["大学物理"]!!.credit, 1e-9)
        assertEquals(0.0, map["军训"]!!.credit, 1e-9)
    }

    @Test
    fun `定位不到学分列返回空map`() {
        val rows = listOf(
            listOf("序号", "课程名称", "成绩"),
            listOf("1", "数据库原理", "88"),
        )
        assertTrue(QzGradeParser.parse(rows).isEmpty())
    }

    @Test
    fun `定位不到课程名列返回空map`() {
        val rows = listOf(
            listOf("序号", "学分", "成绩"),
            listOf("1", "3.0", "88"),
        )
        assertTrue(QzGradeParser.parse(rows).isEmpty())
    }

    @Test
    fun `课程编号列不会被误认为课程名`() {
        // 故意把「课程名称」列去掉，只有「课程编号」含课程二字 → 应返回空而不是拿编号当名字
        val rows = listOf(
            listOf("序号", "课程编号", "学分", "成绩"),
            listOf("1", "10203040", "3.0", "88"),
        )
        assertTrue(QzGradeParser.parse(rows).isEmpty())
    }

    @Test
    fun `编号列与名称列同时存在时各自取对`() {
        // 回归：编号在名称列之前，不能把编号当名称
        val rows = listOf(
            listOf("序号", "课程编号", "课程名称", "学分"),
            listOf("1", "10203040", "数据库原理", "3.0"),
        )
        val map = QzGradeParser.parse(rows)
        assertEquals("数据库原理", map.keys.single())
        assertEquals("10203040", map.getValue("数据库原理").code)
    }

    private val english = CourseMeta(credit = 2.0, nature = "通识必修课程", code = "2101017")

    @Test
    fun `findMeta 剥离教学班后缀匹配`() {
        // 选课结果名带教学班后缀，课表名不带
        val map = mapOf(QzGradeParser.normalizeName("大学英语I(周一34-02)") to english)
        val hit = QzGradeParser.findMeta(map, "大学英语I")
        assertEquals(2.0, hit!!.credit, 1e-9)
    }

    @Test
    fun `findMeta 精确命中优先`() {
        val map = mapOf(
            QzGradeParser.normalizeName("大学英语I") to english,
            QzGradeParser.normalizeName("大学英语I(周一34-02)") to english,
        )
        assertEquals(english, QzGradeParser.findMeta(map, "大学英语I"))
    }

    @Test
    fun `findMeta 查不到返回null`() {
        assertTrue(QzGradeParser.findMeta(emptyMap(), "大学英语I") == null)
        assertTrue(
            QzGradeParser.findMeta(mapOf("军事技能" to english), "大学英语I") == null,
        )
    }

    @Test
    fun `学分文本整数不带小数点`() {
        assertEquals("3", QzGradeParser.creditText(3.0))
        assertEquals("3.5", QzGradeParser.creditText(3.5))
        assertEquals("0.5", QzGradeParser.creditText(0.5))
    }
}

