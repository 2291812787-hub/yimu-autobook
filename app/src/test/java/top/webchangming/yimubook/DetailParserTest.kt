package top.webchangming.yimubook

import org.junit.Test
import org.junit.Assert.*

/**
 * 用真实页面数据测：微信零钱明细页（用户截图实录）。
 */
class DetailParserTest {

    private val wx = listOf(
        "零钱明细",
        "温州市鹿城区府学停车场",
        "-30.00",
        "当前状态", "支付成功",
        "支付时间", "2026年12月18日 17:11:33",
        "商品", "浙CF15999",
        "商户全称", "温州市鹿城区府学停车场",
        "收单机构", "银联商务支付股份有限公司",
        "支付方式", "零钱",
        "交易单号", "4500000620202612187872741174"
    )

    @Test
    fun `微信零钱明细 金额30`() {
        val d = DetailParser.parse("com.tencent.mm", wx)
        assertNotNull(d)
        assertEquals(30.00, d!!.amount, 0.001)
    }

    @Test
    fun `微信零钱明细 商户与商品`() {
        val d = DetailParser.parse("com.tencent.mm", wx)!!
        assertEquals("温州市鹿城区府学停车场", d.merchant)
        assertEquals("浙CF15999", d.product)
    }

    @Test
    fun `微信零钱明细 渠道零钱`() {
        val d = DetailParser.parse("com.tencent.mm", wx)!!
        assertEquals("零钱", d.channel)
        assertEquals("支付成功", d.status)
    }

    @Test
    fun `交易单号可用于去重`() {
        val d = DetailParser.parse("com.tencent.mm", wx)!!
        assertEquals("4500000620202612187872741174", d.tradeNo)
    }

    @Test
    fun `能识别为账单详情页`() {
        assertTrue(DetailParser.looksLikeDetail(wx))
    }

    @Test
    fun `普通聊天页不算详情页`() {
        assertFalse(DetailParser.looksLikeDetail(listOf("微信", "张三", "在吗", "好的")))
    }

    @Test
    fun `拼多多价格页 负号金额优先`() {
        val pdd = listOf("订单已支付", "¥4.11", "实木环磁力配空凤 植物约5-6cm", "实付款", "4.11")
        val d = DetailParser.parse("com.xunmeng.pinduoduo", pdd)
        assertNotNull(d)
        assertEquals(4.11, d!!.amount, 0.001)
    }

    @Test
    fun `零钱映射到微信钱包`() {
        assertEquals("微信钱包", AccountMapper.resolve("零钱", "零钱 支付成功"))
    }

    @Test
    fun `商品标题不会被误判成商户`() {
        val d = DetailParser.parse("com.tencent.mm", wx)!!
        assertNotEquals(d.product, d.merchant)
    }
}