package top.webchangming.yimubook

import org.junit.Test
import org.junit.Assert.*

/**
 * 节点解析测试：模拟拼多多付款页的节点文本。
 */
class NodeParserTest {

    private val pdd = "com.xunmeng.pinduoduo"

    // 真实拼多多付款成功页的节点文本（顺序体现版面）
    private val pddPage = listOf(
        "支付成功",
        "¥14.30",
        "宜家孔金属板[厚1-2毫米]洞洞板 [8厘米*8厘米]-白",
        "实付款",
        "14.30",
        "查看订单",
        "继续购物"
    )

    @Test
    fun `金额取到14点30`() {
        assertEquals(14.30, NodeParser.extractAmount(pddPage)!!, 0.001)
    }

    @Test
    fun `商品名取到完整标题`() {
        val p = NodeParser.extractProduct(pddPage)
        assertTrue("应包含宜家孔金属板, 实际=$p", p.contains("宜家孔金属板"))
        assertTrue("应包含洞洞板, 实际=$p", p.contains("洞洞板"))
    }

    @Test
    fun `商户识别为拼多多`() {
        assertEquals("拼多多", NodeParser.extractMerchant(pddPage, pdd))
    }

    @Test
    fun `实付款优先于散落数字`() {
        val page = listOf("商品总价", "20.00", "实付款", "¥14.30", "优惠", "5.70")
        assertEquals(14.30, NodeParser.extractAmount(page)!!, 0.001)
    }

    @Test
    fun `完整解析`() {
        val r = NodeParser.parse(pdd, pddPage)
        assertNotNull(r)
        assertEquals(14.30, r!!.amount, 0.001)
        assertEquals("拼多多", r.merchant)
        assertEquals("expense", r.type)
        assertTrue(r.product.contains("宜家"))
    }

    @Test
    fun `无金额返回null`() {
        assertNull(NodeParser.parse(pdd, listOf("我的订单", "待发货")))
    }

    @Test
    fun `收款判为收入`() {
        val page = listOf("微信支付", "收款成功", "¥128.00")
        val r = NodeParser.parse("com.tencent.mm", page)
        assertNotNull(r)
        assertEquals("income", r!!.type)
    }

    @Test
    fun `支付宝商户`() {
        assertEquals("支付宝", NodeParser.extractMerchant(listOf("支付成功"), "com.eg.android.AlipayGphone"))
    }

    @Test
    fun `账户 尾号6116映射`() {
        assertEquals("平安银行信用卡", AccountMapper.resolve("", "平安银行 尾号6116"))
    }
}