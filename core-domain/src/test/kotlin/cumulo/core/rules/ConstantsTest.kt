package cumulo.core.rules

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * `Constants` 的格式化出口。**持久化的每一个数值都要经过这里**，
 * 所以它的输出格式与幂等性不是"风格问题"，而是数据一致性的前提。
 */
class ConstantsTest {

    @Test
    fun `fmt6 固定 6 位小数`() {
        assertEquals("0.000000", Constants.fmt6(0.0))
        assertEquals("1.000000", Constants.fmt6(1.0))
        assertEquals("-2.500000", Constants.fmt6(-2.5))
        assertEquals("0.300000", Constants.fmt6(0.1 + 0.2), "二进制浮点尾差必须在输出端消失")
    }

    @Test
    fun `fmt6 总是 6 位，与量级无关`() {
        // 大数不得用科学计数法：科学计数法在 md 表格里会被读成文本而非数值，
        // 导入时直接报"不是数字"。
        val out = Constants.fmt6(1.0e12)
        assertEquals("1000000000000.000000", out)
        assertTrue(!out.contains("E") && !out.contains("e"), "禁止科学计数法：$out")
    }

    @Test
    fun `负零归一为正零`() {
        // 二进制浮点的符号在格式化前会被抹掉，否则同一个值写进 deltas 是 -0.000000、
        // 写进导出文件是 0.000000，两条路径 hash 不同，会被判成"历史被篡改"。
        assertEquals("0.000000", Constants.fmt6(-0.0))
        assertEquals(Constants.fmt6(0.0), Constants.fmt6(-0.0), "两种零必须给出同一串字节")
        assertTrue(!Constants.fmt6(-0.0).startsWith("-"), "不得输出 -0.000000")
    }

    @Test
    fun `quantize 是 fmt6 的 Double 版且幂等`() {
        // 折叠链路上每一步都要过 quantize；不幂等就意味着"折 N 次"与"折一次"结果不同。
        val x = 1.0 / 3.0
        val once = Constants.quantize(x)
        assertEquals(once, Constants.quantize(once), 0.0)
        assertEquals(Constants.fmt6(x).toDouble(), once, 0.0, "两条路径必须落在同一个网格点上")
        // 第 7 位小数是唯一被丢弃的精度
        assertEquals("0.333333", Constants.fmt6(once))
    }

    @Test
    fun `quantize 保留有效数字不被截断为整数`() {
        assertEquals(12345.678901, Constants.quantize(12345.678901234), 0.0)
        assertEquals(-0.000001, Constants.quantize(-0.000001234), 0.0)
    }

    @Test
    fun `LEVEL_STEP 是 100`() {
        // 改它会让全部历史数据的等级口径整体平移——一次导入就能让所有维度错一级。
        assertEquals(100.0, Constants.LEVEL_STEP)
        assertEquals(Constants.LEVEL_STEP, DimensionValue.STEP, "等级步长与成长模型必须同源")
    }

    @Test
    fun `系统闹钟预算为防御性上限`() {
        assertEquals(200, Constants.ALARM_HARD_CAP)
    }
}
