
package io.staffos.askdata;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Pattern;

/** 销售试点的金额口径。先识别完整的扣减关系，再识别独立金额，避免把被减项当成所问指标。 */
final class SalesWords {
	private static final String RETURNED = "(?:退款|退回(?:的)?(?:款项|款|金额))";
	private static final String RECEIVED = "(?:实收(?:金额|款)?|收款(?:金额|总额|合计)|(?:成功)?收到的?(?:款项|金额|款))";
	private static final Pattern GROSS = Pattern.compile("(?:未|不)(?:扣除|扣减|扣掉|扣)" + RETURNED + "|(?:入账|到账|收款|实收)金额[（(]未扣(?:减|除)?[）)]");
	private static final Pattern NET = Pattern
		.compile("(?:" + RECEIVED + ")?(?:已?扣(?:除|掉|减)|减去)" + RETURNED + "(?:后(?:的)?(?:净收入|收入|金额|实收金额|净额))?|净销售额|销售净值|净额");
	private static final Pattern PAID = Pattern.compile(RECEIVED);
	private static final Pattern REFUND = Pattern.compile(RETURNED + "|退给(?:顾客|买家|消费者)(?:的)?(?:金额|款项|多少钱)");

	private SalesWords() {
	}

	// 有多个独立口径时保留全部候选，由调用方要求澄清。按同一口径重复描述不重复计数。
	static Set<String> metrics(String text) {
		String rest = text.replaceAll("\\s+", "");
		var keys = new LinkedHashSet<String>();
		if (GROSS.matcher(rest).find()) {
			keys.add("paid");
			rest = GROSS.matcher(rest).replaceAll(" ");
		}
		if (NET.matcher(rest).find()) {
			keys.add("net");
			rest = NET.matcher(rest).replaceAll(" ");
		}
		if (PAID.matcher(rest).find()) {
			keys.add("paid");
		}
		if (REFUND.matcher(rest).find()) {
			keys.add("refund");
		}
		return keys;
	}

	// 失败、待处理、比例和笔数都不能拿成功金额代答。
	static boolean unsupported(String text) {
		return text.replaceAll("\\s+", "").matches(".*(未成功|失败|待收|未收|未退|待退|拒付|撤销|笔数|多少笔|几笔|多少单|订单数|退款率|占比|平均|人均|手续费|折扣|税费|扣除成本).*");
	}
}
