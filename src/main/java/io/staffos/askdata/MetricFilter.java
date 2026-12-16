package io.staffos.askdata;

import static io.staffos.askdata.Store.check;

import io.staffos.askdata.DatasetModel.Group;
import io.staffos.askdata.Definitions.Condition;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/** 指标业务范围。每行只产生一次布尔判断，命中多个分支不会重复累计。 */
record MetricFilter(String mode, List<Condition> values, List<MetricFilter> groups) {
	static MetricFilter single(Condition condition) {
		return condition == null ? null : new MetricFilter("and", List.of(condition), List.of());
	}

	int bounds(int depth) {
		check(depth <= 3 && ("and".equals(mode) || "or".equals(mode)), "条件仅支持且、或，最多嵌套三层");
		check(values != null && groups != null && values.size() <= 12 && groups.size() <= 12 && values.size() + groups.size() > 0, "请检查条件组，最多 12 条条件");
		for (var c : values) {
			check(c != null && c.also()==null && c.field() != null && c.value() != null && c.field().length() <= 32 && c.value().length() <= 120, "请检查条件维度和筛选值");
		}
		int count = values.size();
		for (var group : groups) {
			check(group != null, "条件组不能为空");
			count += group.bounds(depth + 1);
			check(count <= 12, "最多 12 条条件");
		}
		return count;
	}

	void validate(List<String> dimensions, List<String> axes, List<Group> rows) {
		for (var c : values) {
			int i = dimensions.indexOf(c.field());
			check(i >= 0 && axes.contains(c.field()) && !c.value().isBlank(), "请使用基础指标支持的条件维度和完整值");
			check(rows.stream().anyMatch(g -> c.value().equals(g.dimensions().get(i))), "此条件在已发布数据中没有匹配值");
		}
		groups.forEach(child -> child.validate(dimensions, axes, rows));
		var parts = parts();
		check(parts.stream().distinct().count() == parts.size(), "同组条件重复，请移除重复项");
		check(rows.stream().anyMatch(g -> matches(dimensions, g)), "条件组合没有匹配记录，请检查且、或关系和维度值");
	}

	// 同一关系下忽略排列顺序，等值内容带长度，避免分隔符和括号造成误判。
	private List<String> parts() {
		var result = new ArrayList<String>();
		for (var c : values) {
			result.add(c.field().length() + ":" + c.field() + c.value().length() + ":" + c.value());
		}
		for (var group : groups) {
			if (mode.equals(group.mode())) {
				result.addAll(group.parts());
			} else {
				result.add(group.signature());
			}
		}
		return result;
	}

	String signature() {
		var items = parts();
		items.sort(String::compareTo);
		return items.size() == 1 ? items.get(0) : mode + items;
	}

	boolean visible(Predicate<Condition> allowed) {
		return values.stream().allMatch(allowed) && groups.stream().allMatch(g -> g.visible(allowed));
	}

	boolean compatible(List<Condition> filters) {
		return test(c -> filters.stream().allMatch(f -> !f.field().equals(c.field()) || f.value().equals(c.value())));
	}

	boolean matches(List<String> dimensions, Group row) {
		return test(c -> c.value().equals(row.dimensions().get(dimensions.indexOf(c.field()))));
	}

	boolean test(Predicate<Condition> matches) {
		boolean all = "and".equals(mode);
		for (var c : values) {
			if (matches.test(c) != all) {
				return !all;
			}
		}
		for (var group : groups) {
			if (group.test(matches) != all) {
				return !all;
			}
		}
		return all;
	}
}
