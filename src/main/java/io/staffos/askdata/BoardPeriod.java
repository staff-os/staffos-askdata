
package io.staffos.askdata;

import static io.staffos.askdata.Store.check;
import io.staffos.askdata.Definitions.Condition;

/** 组件的实际执行范围必须同时满足原口径和全局日期区间。继续问数复用交集。 */
final class BoardPeriod {
	private BoardPeriod() {
	}

	static DialogueFilter intersect(String title, DialogueFilter period, DialogueFilter preset, Condition fixed) {
		String conflict = "所选区间与组件「" + title + "」没有共同日期";
		if (fixed != null) {
			var allowed = fixed.values().stream().filter(period::accepts).filter(v -> preset == null || preset.accepts(v)).toList();
			check(!allowed.isEmpty(), conflict);
			return allowed.size() == 1 ? new DialogueFilter(period.field(), allowed.get(0))
				: new DialogueFilter(period.field(), allowed.get(0), allowed.subList(1, allowed.size()), false);
		}
		if (preset == null) {
			return period;
		}
		if (preset.through() != null) {
			String start = preset.value().compareTo(period.value()) > 0 ? preset.value() : period.value();
			String end = preset.through().compareTo(period.through()) < 0 ? preset.through() : period.through();
			check(start.compareTo(end) <= 0, conflict);
			return new DialogueFilter(period.field(), start, null, false, end);
		}
		if (Boolean.TRUE.equals(preset.exclude())) {
			check(preset.values().noneMatch(period::accepts), "组件「" + title + "」排除了区间内的日期，请缩短区间或改用多选");
			return period;
		}
		var values = preset.values().filter(period::accepts).toList();
		check(!values.isEmpty(), conflict);
		return new DialogueFilter(period.field(), values.get(0), values.size() == 1 ? null : values.subList(1, values.size()), false);
	}
}
