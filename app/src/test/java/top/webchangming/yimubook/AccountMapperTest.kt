package top.webchangming.yimubook

import org.junit.Test
import org.junit.Assert.*

class AccountMapperTest {

    private val raw = "【平安银行】您尾号6116信用卡18日11:02消费RMB49.01"

    @Test
    fun `尾号6116映射到平安银行信用卡`() {
        assertEquals("平安银行信用卡", AccountMapper.resolve("银行卡6116", raw))
    }

    @Test
    fun `只有尾号也能映射`() {
        assertEquals("平安银行信用卡", AccountMapper.resolve("", raw))
    }

    @Test
    fun `支付宝直接命中账本账户`() {
        assertEquals("支付宝", AccountMapper.resolve("支付宝", "支付宝消费"))
    }

    @Test
    fun `花呗识别为信贷账户`() {
        assertEquals("花呗", AccountMapper.resolve("", "花呗消费 30元"))
    }

    @Test
    fun `微信映射到微信钱包`() {
        assertEquals("微信钱包", AccountMapper.resolve("", "微信支付 收款"))
    }

    @Test
    fun `账本里没有的银行返回空 不乱填`() {
        // 建设银行不在一木账本里，宁可不填也不能写错账户
        assertEquals("", AccountMapper.resolve("银行卡", "【建设银行】支出 50元"))
    }

    @Test
    fun `全无线索返回空`() {
        assertEquals("", AccountMapper.resolve("", "某笔不明消费"))
    }

    @Test
    fun `短信尾号提取为账户`() {
        val acc = NoticeExtractor.extractAccount(raw, "com.android.mms")
        assertEquals("银行卡6116", acc)
    }
}