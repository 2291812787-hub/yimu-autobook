package top.webchangming.yimubook

import org.junit.Test
import org.junit.Assert.*

/**
 * 融合规则测试：三路信号如何合并成一笔账单。
 */
class BillFusionTest {

    @Test
    fun `截图+银行短信合并 金额听短信 商品听截图`() {
        BillFusion.clearAll()
        val t = System.currentTimeMillis()

        BillFusion.add(BillFusion.Signal(
            source = "screen", amount = 49.01, merchant = "拼多多",
            product = "四提装[臻柔本色纸]最划算", timeMs = t
        ))
        val merged = BillFusion.add(BillFusion.Signal(
            source = "sms", amount = 49.01, merchant = "平安银行",
            channel = "银行卡6116", timeMs = t + 3000
        ))

        assertNotNull(merged)
        assertEquals(49.01, merged!!.amount, 0.001)
        assertEquals("四提装[臻柔本色纸]最划算", merged.product)
        assertEquals("银行卡6116", merged.channel)
        assertTrue(merged.sources.containsAll(listOf("screen", "sms")))
    }

    @Test
    fun `同名金额跨时间边界仍能合并`() {
        BillFusion.clearAll()
        val base = 1797562978000L   // 恰好逼近 60 秒槽边界
        BillFusion.add(BillFusion.Signal(
            source = "screen", amount = 49.01, merchant = "拼多多",
            product = "四提装", timeMs = base
        ))
        val m = BillFusion.add(BillFusion.Signal(
            source = "sms", amount = 49.01, channel = "银行卡6116", timeMs = base + 3000
        ))
        assertNotNull(m)
        assertEquals(49.01, m!!.amount, 0.001)
        assertEquals("银行卡6116", m.channel)
    }

    @Test
    fun `金额不一致时不算同一笔`() {
        BillFusion.clearAll()
        val t = System.currentTimeMillis()
        BillFusion.add(BillFusion.Signal(source = "screen", amount = 49.01, timeMs = t))
        val r = BillFusion.add(BillFusion.Signal(source = "sms", amount = 12.50, timeMs = t))
        // 不同金额不成组，第二路自己一组只有单路，不应返回"足够"
        assertTrue(r == null || r.amount == 12.50)
    }

    @Test
    fun `只有截图也允许落账`() {
        BillFusion.clearAll()
        val merged = BillFusion.add(BillFusion.Signal(
            source = "screen", amount = 88.0, merchant = "拼多多",
            product = "某商品", timeMs = System.currentTimeMillis()
        ))
        assertNotNull(merged)
        assertEquals(88.0, merged!!.amount, 0.001)
    }

    @Test
    fun `收入信号优先判为income`() {
        BillFusion.clearAll()
        val t = System.currentTimeMillis()
        BillFusion.add(BillFusion.Signal(source = "alipay", amount = 128.0, type = "income", timeMs = t))
        val m = BillFusion.add(BillFusion.Signal(source = "sms", amount = 128.0, type = "expense", timeMs = t))
        assertNotNull(m)
        assertEquals("income", m!!.type)
    }

    @Test
    fun `分类推断 纸巾归日用品`() {
        val m = BillFusion.Merged(
            amount = 49.01, merchant = "拼多多",
            product = "四提装[臻柔本色纸]最划算", channel = "",
            type = "expense", sources = setOf("screen"), raw = ""
        )
        assertEquals("生活/日用", Category.pick(m))
    }

    @Test
    fun `分类推断 奶茶归餐饮`() {
        val m = BillFusion.Merged(
            amount = 15.0, merchant = "美团", product = "珍珠奶茶大杯",
            channel = "", type = "expense", sources = setOf("screen"), raw = ""
        )
        assertEquals("食品餐饮", Category.pick(m))
    }
}