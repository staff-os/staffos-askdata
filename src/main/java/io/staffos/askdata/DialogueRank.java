
package io.staffos.askdata;

import static io.staffos.askdata.Store.check;

import io.staffos.askdata.DatasetBoards.Display;
import java.math.BigDecimal;
import java.util.regex.Pattern;

/** 在字段与筛选值被识别后读取排名要求。排名只改变分组展示，不能改变参与聚合的记录。 */
final class DialogueRank {
	private static final String NUM = "([0-9]+|[一二两三四五六七八九十百]+)";
	private static final Pattern REQUEST = Pattern.compile("取消排名|从高到低|从低到高|升序|降序|(?i:top)|排名[前后]|[前后]|最[高低]的?");
	private static final Pattern COUNT = Pattern.compile("\\s*" + NUM + "\\s*(?:名|组|个|位)?");
	private static final String DIGITS = "零一二三四五六七八九";
	private Display display;
	private boolean changed;

	DialogueRank(DialogueParser.Intent previous) {
		display = previous == null ? null : previous.rank();
	}

	static boolean command(String word) {
		return word.matches("取消排名|从高到低|从低到高|升序|降序|(?:排名)?(?:[前后]|(?i:top)|最[高低]的?)\\s*" + NUM + "\\s*(名|组|个|位)?");
	}

	private BigDecimal number(String value) {
		String n = value.replace('两', '二');
		if (n.matches("[0-9]+")) {
			return new BigDecimal(n);
		}
		if ("一百".equals(n)) {
			return BigDecimal.valueOf(100);
		}
		check(n.matches("[一二三四五六七八九]|[一二三四五六七八九]?十[一二三四五六七八九]?"), "请使用 1 到 100 的整数指定排名");
		int ten = n.indexOf('十');
		if (ten < 0) {
			return BigDecimal.valueOf(DIGITS.indexOf(n));
		}
		int high = ten == 0 ? 1 : DIGITS.indexOf(n.charAt(0));
		int low = n.endsWith("十") ? 0 : DIGITS.indexOf(n.charAt(ten + 1));
		return BigDecimal.valueOf(high * 10L + low);
	}

	String extract(String text) {
		var matcher = REQUEST.matcher(text);
		int end = 0;
		StringBuilder rest = new StringBuilder();
		while (matcher.find(end)) {
			var key = matcher.group();
			var count = COUNT.matcher(text).region(matcher.end(), text.length());
			boolean clear = "取消排名".equals(key);
			boolean all = key.matches("从高到低|从低到高|升序|降序");
			if (!clear && !all && !count.lookingAt()) {
				// 没有指定组数的“最高、最低”继续按原有最大值和最小值口径处理。
				rest.append(text, end, matcher.end());
				end = matcher.end();
				continue;
			}
			check(!changed, "一次只能指定一种排名方式");
			changed = true;
			rest.append(text, end, matcher.start()).append(' ');
			if (clear) {
				check(display != null, "当前没有排名");
				display = null;
			} else {
				String order = key.matches("从低到高|升序|.*后|最低的?") ? "asc" : "desc";
				display = new Display(order, all ? null : number(count.group(1)));
				display.validate();
			}
			end = clear || all ? matcher.end() : count.end();
		}
		return rest.append(text.substring(end)).toString();
	}

	boolean changed() {
		return changed;
	}

	Display resolve(String group) {
		check(!changed || display == null || !group.isEmpty(), "排名需要分组，请使用“按维度统计度量前 3 名”");
		return group.isEmpty() ? null : display;
	}
}
