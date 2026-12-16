
package io.staffos.askdata;

import static io.staffos.askdata.Store.check;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** 日期区间在查询时固定边界，历史和看板不依赖系统时钟。 */
final class DialogueDates {
	private static final String DATE = "(\\d{4}(?:年\\d{1,2}月(?:\\d{1,2}日)?|-\\d{2}(?:-\\d{2})?))";
	private static final Pattern PERIOD = Pattern.compile(DATE + "(?:\\s*(?:至|到|~|～)\\s*" + DATE + ")?");

	private DialogueDates() {
	}

	static boolean temporal(String role) {
		return "day".equals(role) || "month".equals(role);
	}

	static boolean matches(String text) {
		return PERIOD.matcher(text).matches();
	}

	static DialogueFilter parse(String field, String role, String raw) {
		var m = PERIOD.matcher(raw);
		check(m.matches(), "请填写日期范围");
		String start = boundary(role, m.group(1), false);
		String end = boundary(role, m.group(2) == null ? m.group(1) : m.group(2), true);
		var filter = new DialogueFilter(field, start, null, false, end);
		validate(role, filter);
		return filter;
	}

	private static String boundary(String role, String value, boolean last) {
		check(temporal(role), "区间仅适用于日期或月份维度");
		try {
			String[] parts = value.split("[年月日-]");
			int year = Integer.parseInt(parts[0]);
			check(year >= 1000 && year <= 9999, "请填写四位年份（1000 至 9999）");
			var month = YearMonth.of(year, Integer.parseInt(parts[1]));
			if ("month".equals(role)) {
				check(parts.length == 2, "月份维度请使用年和月");
				return month.toString();
			}
			if (parts.length == 3) {
				return LocalDate.of(year, month.getMonthValue(), Integer.parseInt(parts[2])).toString();
			}
			return (last ? month.atEndOfMonth() : month.atDay(1)).toString();
		} catch (DateTimeException e) {
			throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "请检查日期是否存在");
		}
	}

	static void validate(String role, DialogueFilter f) {
		String format = "month".equals(role) ? "\\d{4}-\\d{2}" : "\\d{4}-\\d{2}-\\d{2}";
		check(f.value().matches(format) && f.through().matches(format), "请按字段粒度填写完整起止日期");
		boundary(role, f.value(), false);
		boundary(role, f.through(), true);
		check(f.value().compareTo(f.through()) <= 0, "开始日期不能晚于结束日期");
	}

	record Calendar(String role, String earliest, String latest) {
	}
}
