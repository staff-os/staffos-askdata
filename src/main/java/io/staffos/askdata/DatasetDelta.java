
package io.staffos.askdata;

import static io.staffos.askdata.Store.check;
import io.staffos.askdata.DatasetModel.Field;
import io.staffos.askdata.DatasetModel.Group;
import io.staffos.askdata.DatasetModel.Snapshot;
import io.staffos.askdata.DatasetModel.Spec;
import io.staffos.askdata.DatasetModel.Stat;
import io.staffos.askdata.Datasets.Head;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** 只比较两版已选输出的分组统计，按业务名对齐维度和度量。 */
final class DatasetDelta {
	private final Layout old;
	private final Layout next;

	DatasetDelta(Spec prior, Spec current) {
		old = new Layout(prior);
		next = new Layout(current);
	}

	private static Map<String, List<String>> fields(Spec spec, DatasetRelations relations) {
		var map = new HashMap<String, List<String>>();
		for (Field f : spec.fields()) {
			map.put(f.label(), List.of(relations.origin(f), f.column(), f.role(), f.numeric() ? f.op() : ""));
		}
		return map;
	}

	static String reason(Head prior, Spec next, Datasets.Checked checked) {
		if (!prior.active()) {
			return "上版已撤回，无法与在用快照比较。";
		}
		var original = prior.spec();
		var left = new DatasetRelations(original);
		var right = new DatasetRelations(next);
		if (!left.sources().equals(right.sources()) || !left.links().equals(right.links()) || !original.main().equals(next.main())) {
			return "来源、连接版本或关联方式变化，请先核对来源。";
		}
		if (!checked.changes().isEmpty() || !fields(original, left).equals(fields(next, right))
			|| !Objects.equals(Objects.requireNonNullElse(original.calculations(), List.of()), Objects.requireNonNullElse(next.calculations(), List.of()))) {
			return "字段、源列类型或计算口径变化，请分别核对两版定义。";
		}
		return "";
	}

	private static boolean different(BigDecimal a, BigDecimal b) {
		return a == null ? b != null : b == null || a.compareTo(b) != 0;
	}

	private static boolean changed(Stat a, Stat b) {
		return a.count() != b.count() || different(a.sum(), b.sum()) || different(a.min(), b.min()) || different(a.max(), b.max());
	}

	private static String difference(String before, String after) {
		return before == null || after == null ? null : new BigDecimal(after).subtract(new BigDecimal(before)).stripTrailingZeros().toPlainString();
	}

	private static Value value(Stat before, Stat after, String op) {
		var a = before == null ? null : before.result(op);
		var b = after == null ? null : after.result(op);
		return new Value(a, b, difference(a, b), before == null ? null : before.count(), after == null ? null : after.count());
	}

	private static List<String> key(Group g, List<Integer> positions) {
		return positions.stream().map(g.dimensions()::get).toList();
	}

	Report summary(Snapshot previous, Snapshot current, boolean canInspect) {
		Map<List<String>, Group> remaining = new HashMap<>();
		for (var g : previous.groups()) {
			remaining.put(g.dimensions(), g);
		}
		var axes = next.positions(old.dimensions);
		var amounts = old.amounts.stream().map(next.amounts::indexOf).toList();
		int added = 0;
		int modified = 0;
		for (var group : current.groups()) {
			var before = remaining.remove(key(group, axes));
			if (before == null) {
				added++;
				continue;
			}
			boolean change = before.rows() != group.rows();
			for (int i = 0; i < amounts.size() && !change; i++) {
				change = changed(before.values().get(i), group.values().get(amounts.get(i)));
			}
			if (change) {
				modified++;
			}
		}
		List<Measure> totals = new ArrayList<>();
		for (int i = 0; i < amounts.size(); i++) {
			var before = previous.summary().totals().get(i);
			var after = current.summary().totals().get(amounts.get(i));
			totals.add(new Measure(old.amounts.get(i), value(before, after, "sum")));
		}
		return new Report("", canInspect, added, remaining.size(), modified, current.groups().size() - added - modified, old.dimensions, totals);
	}

	private static Map<String, Group> collapse(Snapshot snapshot, int axis) {
		var result = new HashMap<String, Group>();
		for (var g : snapshot.groups()) {
			result.merge(g.dimensions().get(axis), g, Group::merge);
		}
		return result;
	}

	List<Line> lines(Snapshot previous, Snapshot current, Request request) {
		int axis = old.dimensions.indexOf(request.axis());
		int measure = old.amounts.indexOf(request.measure());
		check(axis >= 0 && measure >= 0 && request.op() != null && DatasetModel.OPS.contains(request.op()), "请重新选择已发布的分组维度、度量与汇总方式");
		int position = next.amounts.indexOf(request.measure());
		var before = collapse(previous, axis);
		var after = collapse(current, next.dimensions.indexOf(request.axis()));
		List<Line> result = new ArrayList<>();
		for (var pair : before.entrySet()) {
			Group a = pair.getValue();
			var b = after.remove(pair.getKey());
			var left = a.values().get(measure);
			var right = b == null ? null : b.values().get(position);
			String status;
			if (b == null) {
				status = "removed";
			} else if (a.rows() != b.rows() || changed(left, right)) {
				status = "changed";
			} else {
				status = "same";
			}
			result.add(new Line(status, pair.getKey(), a.rows(), b == null ? null : b.rows(), value(left, right, request.op())));
		}
		// 未发布的维度不透出名称，也不按新标签的字典序返回。
		for (var row : after.values()) {
			result.add(new Line("added", null, null, row.rows(), value(null, row.values().get(position), request.op())));
		}
		result.sort(Comparator.comparing(Line::status).thenComparing(Line::afterRows, Comparator.nullsLast(Comparator.reverseOrder())));
		return result;
	}

	private static final class Layout {
		final List<String> dimensions = new ArrayList<>();
		final List<String> amounts = new ArrayList<>();

		Layout(Spec spec) {
			for (var f : spec.outputs()) {
				(f.numeric() ? amounts : dimensions).add(f.label());
			}
		}

		List<Integer> positions(List<String> keys) {
			return keys.stream().map(dimensions::indexOf).toList();
		}
	}

	record Request(Datasets.Build dataset, String axis, String measure, String op) {
	}

	record Value(String before, String after, String difference, Integer validBefore, Integer validAfter) {
	}

	record Measure(String name, Value value) {
	}

	record Line(String status, String label, Integer beforeRows, Integer afterRows, Value value) {
	}

	record Report(String reason, boolean inspect, int added, int removed, int changed, int same, List<String> axes, List<Measure> totals) {
	}
}
