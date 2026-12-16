
package io.staffos.askdata;

import static io.staffos.askdata.Store.check;
import io.staffos.askdata.DatasetModel.Group;
import io.staffos.askdata.IndicatorMath.Plan;
import io.staffos.askdata.IndicatorMath.Rule;
import io.staffos.askdata.IndicatorMath.Value;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 一次查询的取数时点。在分仓之前确定边界，避免用前一次盘点值填补缺报的仓库。 */
final class IndicatorMoments {
	private final List<String> dimensions;
	private final List<String> measures;
	private final Map<Plan, Point> points = new LinkedHashMap<>();

	IndicatorMoments(List<String> dimensions, List<String> measures) {
		this.dimensions = dimensions;
		this.measures = measures;
	}

	void select(Plan plan, List<Group> rows) {
		var rule = plan.rule();
		if (plan.right() != null) {
			plan.dependencies().forEach(child -> select(child, rows));
			return;
		}
		var base = plan.left() == null ? rule : plan.left().rule();
		if (!base.atTime() || points.containsKey(plan)) {
			return;
		}
		int axis = dimensions.indexOf(base.timeField());
		int column = measures.indexOf(base.left());
		check(axis >= 0 && column >= 0, "时点指标所需的时间或度量不可用");
		if ("avgAt".equals(base.op())) {
			var periods = periods(plan, rows, axis, column);
			points.put(plan, periods.point(rule, base));
			return;
		}
		int eligible = 0;
		int undated = 0;
		int selected = 0;
		int valid = 0;
		String cutoff = null;
		boolean first = "firstAt".equals(base.op());
		var scope = rule.scope();
		for (var row : rows) {
			if (scope != null && !scope.matches(dimensions, row)) {
				continue;
			}
			eligible += row.rows();
			String time = row.dimensions().get(axis);
			if (time == null) {
				undated += row.rows();
				continue;
			}
			if (cutoff == null || (first ? time.compareTo(cutoff) < 0 : time.compareTo(cutoff) > 0)) {
				cutoff = time;
				selected = 0;
				valid = 0;
			}
			if (time.equals(cutoff)) {
				selected += row.rows();
				valid += row.values().get(column).count();
			}
		}
		points.put(plan, new Point(rule.name(), base.timeField(), base.op(), cutoff, eligible, undated, selected, valid, null));
	}

	private IndicatorPeriods periods(Plan plan, List<Group> rows, int axis, int column) {
		var scope = plan.rule().scope();
		var result = new IndicatorPeriods();
		for (var row : rows) {
			if (scope == null || scope.matches(dimensions, row)) {
				result.include(row, axis, column);
			}
		}
		return result;
	}

	List<Point> evidence() {
		return points.isEmpty() ? null : List.copyOf(points.values());
	}

	Value balance(Plan plan, List<Group> rows, List<String> group) {
		if (points.isEmpty()) {
			return null;
		}
		var point = points.get(plan);
		if (point == null) {
			return null;
		}
		Rule base = plan.left() == null ? plan.rule() : plan.left().rule();
		var scope = plan.rule().scope();
		int axis = dimensions.indexOf(point.field());
		int column = measures.indexOf(base.left());
		if (point.periods() != null) {
			return periods(plan, rows, axis, column).average();
		}
		var result = DatasetModel.EMPTY;
		int count = 0;
		for (var row : rows) {
			String time = row.dimensions().get(axis);
			if (time == null || !group.contains(point.field()) && !time.equals(point.time())) {
				continue;
			}
			if (scope != null && !scope.matches(dimensions, row)) {
				continue;
			}
			count += row.rows();
			result = result.combine(row.values().get(column));
		}
		String note = "";
		if (count == 0) {
			note = point.eligible() == 0 ? "无匹配记录" : point.time() == null || group.contains(point.field()) ? "无有效时间" : "取数时点无记录";
		} else if (result.count() == 0) {
			note = "该时点数值全部为空";
		}
		return new Value(result.count() == 0 ? null : result.sum(), count, null, null, note, result, null);
	}

	record Point(String name, String field, String op, String time, int eligible, int undated, int selected, int valid,
		@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) IndicatorPeriods.Summary periods) {
	}
}
