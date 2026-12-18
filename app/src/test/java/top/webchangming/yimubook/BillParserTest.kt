package top.webchangming.yimubook

import org.junit.Test
import org.junit.Assert.*

class BillParserTest {

    private val SMS = "com.android.mms"
    private val ALIPAY = "com.eg.android.AlipayGphone"
    private val WECHAT = "com.tencent.mm"

    @Test
    fun `平安银行信用卡消费 RMB 不被额度干扰`() {
        val t = "[6条]【平安银行】您尾号6116信用卡18日11:02消费RMB49.01，现可用额度37182.07"
        val p = BillParser.parse("平安银行", t, SMS)
        assertNotNull(p)
        assertEquals(49.01, p!!.amount, 0.001)
        assertEquals("expense", p.type)
        assertFalse("不应把额度当金额", p.raw.contains("37182.07"))
    }

    @Test
    fun `支付宝付款`() {
        val p = BillParser.parse("支付成功", "你已向拼多多支付 35.80元", ALIPAY)
        assertNotNull(p)
        assertEquals(35.80, p!!.amount, 0.001)
        assertEquals("expense", p.type)
        assertEquals("拼多多", p.merchant)
    }

    @Test
    fun `微信收款应判为收入而非支出`() {
        val p = BillParser.parse("微信支付", "微信支付收款 128.00元", WECHAT)
        assertNotNull(p)
        assertEquals(128.00, p!!.amount, 0.001)
        assertEquals("income", p.type)
    }

    @Test
    fun `招行短信取转出金额不取余额`() {
        val t = "【招商银行】您账户转出 238.00元，余额 10250.33元"
        val p = BillParser.parse("招商银行", t, SMS)
        assertNotNull(p)
        assertEquals(238.00, p!!.amount, 0.001)
        assertEquals("expense", p.type)
    }

    @Test
    fun `条数标记不当作金额`() {
        val t = "[12条]【建设银行】您尾号1234的储蓄卡8日9:15支出人民币120.50元"
        val p = BillParser.parse("建设银行", t, SMS)
        assertNotNull(p)
        assertEquals(120.50, p!!.amount, 0.001)
    }

    @Test
    fun `无金额返回null`() {
        assertNull(BillParser.parse("平安银行", "您有一笔新交易提醒", SMS))
    }

    @Test
    fun `拼多多走电商分类`() {
        val p = BillParser.parse("支付成功", "你已向拼多多支付 35.80元", ALIPAY)
        assertEquals("生活/日用", p!!.category)
    }
}