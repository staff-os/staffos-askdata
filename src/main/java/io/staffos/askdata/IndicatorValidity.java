package io.staffos.askdata;

import static io.staffos.askdata.Store.check;

import io.staffos.askdata.DatasetIndicators.Catalog;
import io.staffos.askdata.IndicatorMath.Plan;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

/** 北京时间，左闭右开。仅约束口径供数时间，试算仍使用原快照。 */
record IndicatorValidity(String start, String end) {
	static String now() {
		return LocalDateTime.now(ZoneId.of("Asia/Shanghai")).truncatedTo(ChronoUnit.MINUTES).toString();
	}

	private static boolean present(String value) {
		return value != null && !value.isEmpty();
	}

	private static boolean valid(String value) {
		if (!present(value)) {
			return true;
		}
		try {
			return value.length() == 16 && LocalDateTime.parse(value).toString().equals(value) && !value.startsWith("0000");
		} catch (DateTimeParseException ex) {
			return false;
		}
	}

	void bounds() {
		check(valid(start) && valid(end), "请按北京时间填写日期和时分");
		check(!present(start) || !present(end) || start.compareTo(end) < 0, "失效时间必须晚于生效时间");
	}

	static boolean future(Plan plan, String at) {
		var period = plan.rule().validity();
		return period != null && present(period.start()) && at.compareTo(period.start()) < 0;
	}

	static boolean active(Plan plan, String at) {
		var period = plan.rule().validity();
		return !future(plan, at) && (period == null || !present(period.end()) || at.compareTo(period.end()) < 0)
			&& plan.dependencies().stream().allMatch(p -> active(p, at));
	}

	static void validate(Plan plan, String at) {
		var period = plan.rule().validity();
		String from = future(plan, at) ? period.start() : at;
		String until = period == null ? null : period.end();
		check(!present(until) || at.compareTo(until) < 0, "失效时间已过，请延长有效期");
		for (var dep : plan.dependencies()) {
			var range = dep.rule().validity();
			check(active(dep, from), "「" + dep.rule().name() + "」在本指标生效时不可用，请调整有效期");
			check(range == null || !present(range.end()) || present(until) && until.compareTo(range.end()) <= 0, "有效期不能超过「" + dep.rule().name() + "」的失效时间");
		}
	}

	// 未来版替换排期时沿用此刻实际生效的版本。切换后不自动回退。
	static Catalog publish(Catalog prior, Plan next, String at) {
		var items = new ArrayList<>(prior.items());
		items.removeIf(p -> p.rule().code().equals(next.rule().code()));
		items.add(0, next);
		var current = effective(prior, at);
		var bridges = new ArrayList<Plan>();
		for (var item : items) {
			var old = current.find(item.rule().code());
			if (future(item, at) && old != null) {
				bridges.add(old);
			}
		}
		return new Catalog(next.id(), items, bridges);
	}

	static Catalog effective(Catalog registered, String at) {
		List<Plan> items = new ArrayList<>();
		for (var item : registered.items()) {
			if (active(item, at)) {
				items.add(item);
			} else if (future(item, at)) {
				registered.bridges().stream().filter(p -> p.rule().code().equals(item.rule().code()) && active(p, at)).findFirst().ifPresent(items::add);
			}
		}
		String id = registered.id();
		if (!items.equals(registered.items())) {
			id = Store.hash(id + ":" + items.stream().map(Plan::id).toList());
		}
		return new Catalog(id, items);
	}
}
