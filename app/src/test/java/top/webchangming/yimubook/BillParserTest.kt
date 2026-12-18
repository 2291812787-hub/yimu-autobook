package top.webchangming.yimubook

import org.junit.Test
import org.junit.Assert.*

class BillParserTest {

    @Test
    fun `平安银行信用卡消费 RMB`() {
        val t = "[6条]【平安银行】您尾号6116信用卡18日11:02消费RMB49.01，现可用额度37182.07"
        val p = BillParser.parse("平安银行", t, "com.android.mms")
        assertNotNull(p)
        assertEquals(49.01, p!!.amount, 0.001)
        assertEquals("expense", p.type)
    }

    @Test
    fun `支付宝付款`() {
        val p = BillParser.parse(
            "支付成功",
            "你已向拼多多支付 35.80元",
            "com.eg.android.AlipayGphone"
        )
        assertNotNull(p)
        assertEquals(35.80, p!!.amount, 0.001)
        assertEquals("expense", p.type)
    }

    @Test
    fun `微信转账收款`() {
        val p = BillParser.parse(
            "微信支付",
            "微信支付收款 128.00元",
            "com.tencent.mm"
        )
        assertNotNull(p)
        assertEquals(128.00, p!!.amount, 0.001)
        assertEquals("income", p.type)
    }

    @Test
    fun `招行短信扣款 不误取额度`() {
        val t = "【招商银行】您账户转出 238.00元，余额 10250.33元"
        val p = BillParser.parse("招商银行", t, "com.android.mms")
        assertNotNull(p)
        assertEquals(238.00, p!!.amount, 0.001)
    }

    @Test
    fun `无金额返回null`() {
        val p = BillParser.parse("平安银行", "您有一笔新交易提醒", "com.android.mms")
        assertNull(p)
    }
}