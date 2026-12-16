
package io.staffos.askdata;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class SalesWordsTest {
	@ParameterizedTest
	@CsvSource({ "实收减去退款按区域,net,region", "华北扣除退款后的收入按渠道,net,channel", "退给买家的金额按区域和渠道,refund,both", "已退回的款项,refund,total", "入账金额（未扣除）,paid,total",
		"未扣退款的收款合计,paid,total", "华东不扣除退款的实收,paid,total", "实收扣减退回的款项,net,total", "按月统计成功收到的金额,paid,month", "销售净值按渠道,net,channel" })
	void expression(String text, String metric, String group) {
		var parsed = Sales.parse(text, null, List.of());
		assertEquals(metric, parsed.metric());
		assertEquals(group, parsed.group());
	}

	@ParameterizedTest
	@ValueSource(strings = { "最近完整周实收和退款", "扣除退款的净额和退回款项", "入账金额", "最近完整周收入", "销售额", "退款失败金额", "退款率", "退款多少笔", "未退款金额", "待收款总额", "平均退款", "扣除手续费的实收", "净额和收款总额",
		"退给买家的金额与销售净值" })
	void noAmount(String text) {
		assertNull(Sales.parse(text, null, List.of()));
	}

	@ParameterizedTest
	@ValueSource(strings = { "扣除退款后的实收金额", "不扣除退款的收款总额", "退回款项和实收金额" })
	void modelCannotChangeMeaning(String text) {
		assertFalse(Sales.consistent(text, new Sales.Plan("refund", "total", null, null)));
	}
}
